"""Exact r050 private native workflow: same synthetic R05 input, distinguish cold verified truncation retry."""
import argparse,hashlib,json,os,re,shlex,time,subprocess
from pathlib import Path
import onhand_qa_session as qa
import onhand_virtual_eval as q
from stage_marker import extract as extract_transport_marker

SER="emulator-5554"
EXACT=("085a00e8f060acf11d2c4309b58bddf08df797d8","bb5dd7f9464ba48fd0ded576f2722b84ab363f3dda68b7bdef9442d80d52d1e1")
WORKFLOW="Local workflow"
EDITOR="Step-by-step editor"
FIELD="Prompt | verifier (one step per line)"
CONTROL_PROMPT="Once upon a time."

def need(value,reason):
    if not value:raise ValueError(reason)

def shell(*args,timeout=12):
    return q.adb("-s",SER,"shell",*args,timeout=timeout)

def row(i):
    need(type(i) is int and 1<=i<=11,"invalid_synthetic_ordinal")
    return f"QAstep{i:02d}|result{i:02d}"

def synthetic_input_command(a,b,*,initial_newline=False):
    need(type(a) is int and type(b) is int and 1<=a<=b<=11,"invalid_synthetic_range")
    chunks=[]
    for i in range(a,b+1):
        if initial_newline or i>a:chunks.append("input keyevent KEYCODE_ENTER")
        chunks.append("input text "+shlex.quote(row(i)))
    return " && ".join(chunks)

def exact_plan(n):
    return "\n".join(row(i) for i in range(1,n+1))

def expected_plan(ordered, raw=False):
    need(len(ordered)==3 and sorted(ordered)==[1,2,3],"invalid_owned_order")
    if raw:
        return "\n".join(row(i) for i in ordered)
    # WorkflowPlanEditor.line on the pinned build serializes same semantics
    # as "prompt | @contains:value", not the shorthand typed on entry.
    return "\n".join(f"QAstep{i:02d} | @contains:result{i:02d}" for i in ordered)

def field(nodes,text):
    match=[qa.rect_of(n) for n in nodes if n.get("package")==q.PACKAGE and n.get("class")=="android.widget.EditText" and
           n.get("enabled")=="true" and n.get("text")==text]
    if len(match)!=1 or match[0] is None:return None
    x1,y1,x2,y2=match[0];return ((x1+x2)//2,(y1+y2)//2)

def hide_keyboard():
    state=shell("dumpsys","input_method")
    if "mInputShown=true" in state or "mIsInputViewShown=true" in state:
        shell("input","keyevent","KEYCODE_BACK")


def editor_dialog_button(nodes, label):
    # Android AlertDialog text can be rendered uppercase in accessibility.
    # Require exact app package, editor title, stable native Android slot and label.
    ids={"Cancel":"android:id/button2","Apply to draft":"android:id/button1"}
    if label not in ids or not qa.own_text(nodes,EDITOR):
        return None
    matches=[]
    for n in nodes:
        displayed=" ".join((n.get("text") or "").split()).casefold()
        if (n.get("package")!=q.PACKAGE or n.get("class")!="android.widget.Button" or
            n.get("resource-id")!=ids[label] or n.get("enabled")!="true" or n.get("clickable")!="true" or
            displayed!=label.casefold()):
            continue
        r=qa.rect_of(n)
        if r is not None:matches.append(((r[0]+r[2])//2,(r[1]+r[3])//2))
    return matches[0] if len(matches)==1 else None

# These exact English strings are tracked in the signed parent's res/values/.
# Only scope labels, enums and bounded counters leave the disposable guest.
STATES=("Queued","Running","Verifying","Retry pending","Paused","Blocked","Completed","Cancelled")
REASONS={
    "The output did not pass the configured verifier.":"verify_failed",
    "The model stopped at its output length limit.":"truncated",
    "The permitted attempt limit was reached.":"attempt_limit",
    "The local inference request failed or timed out. Review before resuming.":"transport",
    "The engine reported an invalid output token count.":"invalid_tokens",
    "The original 30-minute time limit was reached.":"time_limit",
    "The local Ollama server must be running.":"server_off",
    "Stopped for safety because the device became very hot.":"thermal",
    "Stopped due to Android low-memory warning.":"memory",
}
STATE_RE=re.compile(r"^("+"|".join(map(re.escape,STATES))+r") · ([0-9]{1,2})/([0-9]{1,2}) · ([0-3])/3(?:\n|$)")
STATS_RE=re.compile(r"^Elapsed: [0-9]{1,4} s · Recorded attempts: ([0-9]{1,2}) · Reported output tokens: ([0-9]{1,7}) · Unmetered attempts: ([0-9]{1,2})$",re.M)

def observe_workflow_status(nodes, package):
    records=[]
    for n in nodes:
        if n.get("package")!=package or n.get("class")!="android.widget.TextView":
            continue
        raw=(n.get("text") or "").replace("\r\n","\n")
        if len(raw)>32768:continue
        m=STATE_RE.match(raw)
        if not m:continue
        state,done,total,curr=m.groups()
        done,total,curr=map(int,(done,total,curr))
        # Exact one-step scenario only, never treat other app surfaces as evidence.
        if total!=1 or done not in (0,1):continue
        row={"state":state,"complete_steps":done,"total_steps":total,"current_attempts":curr,
             "reasons":[REASONS[line] for line in raw.splitlines()[:8] if line in REASONS]}
        s=STATS_RE.search(raw)
        if s:
            attempts,tokens,unmetered=map(int,s.groups())
            if 0<=unmetered<=attempts<=3:
                row.update(recorded_attempts=attempts,reported_tokens=tokens,unmetered_attempts=unmetered)
        if row not in records:records.append(row)
    return records

POS_STATES="Queued|Running|Verifying|Retry pending|Paused|Blocked|Completed|Cancelled"
POS_END_TEXT="Step passed its configured structural check."
POS_JOURNAL_HEADER=re.compile(r"^[^\n]{1,120} · ("+POS_STATES+r")$")
POS_COUNTERS=re.compile(r"^Completed ([01])/1 · Step attempts ([0-3]) · Total attempts ([0-3])$")
POS_STATS=re.compile(r"^Elapsed: ([0-9]{1,4}) s · Recorded attempts: ([1-3]) · Reported output tokens: ([0-9]{1,4}) · Unmetered attempts: ([0-3])$",re.M)
POS_START_RE=re.compile(r"^Completed · 1/1 · 0/3(?:\n|$)")

def summary_only(own_view_text):
    if len(own_view_text)>32768 or not POS_START_RE.match(own_view_text):return None
    m=POS_STATS.search(own_view_text)
    if m is None or POS_END_TEXT not in own_view_text.splitlines()[:6]:return None
    elapsed,attempts,tokens,unmetered=map(int,m.groups())
    if elapsed>1800 or not 0<tokens<=(attempts-unmetered)*512:return None
    return {"status":"Completed","steps":1,"attempts":attempts,"tokens":tokens,
            "unmetered_attempts":unmetered,"duration_seconds":elapsed}

def journal_chain(own_view_text,total_attempts):
    """Preserve only exact owned status enums/counters and retry reason."""
    if type(total_attempts) is not int or not 1<=total_attempts<=3 or len(own_view_text)>32768:return None
    lines=own_view_text.splitlines()
    events=[]
    for ix,line in enumerate(lines[:-1]):
        h=POS_JOURNAL_HEADER.fullmatch(line)
        if h is None:continue
        n=POS_COUNTERS.fullmatch(lines[ix+1])
        if n is None:return None
        done,attempt,total=map(int,n.groups())
        tail=lines[ix+2] if ix+2<len(lines) else ""
        reason="verified_structural" if tail==POS_END_TEXT else REASONS.get(tail)
        if not attempt<=total<=total_attempts:return None
        events.append((h[1],done,attempt,total,reason))
    if not 4<=len(events)<=24 or events[0]!=("Queued",0,0,0,None):return None
    if events[-3:]!=[("Running",0,total_attempts,total_attempts,None),
                     ("Verifying",0,total_attempts,total_attempts,None),
                     ("Completed",1,0,total_attempts,"verified_structural")]:return None
    if [r[2] for r in events if r[0]=="Running"]!=list(range(1,total_attempts+1)):return None
    if [r[3] for r in events]!=sorted(r[3] for r in events):return None
    if any(r[1]!=0 or r[0] in ("Completed","Blocked","Cancelled") for r in events[:-1]):return None
    path=[("Queued",0,0,0,None),("Running",0,1,1,None),
          ("Verifying",0,1,1,None),("Retry pending",0,1,1,"truncated"),
          ("Running",0,2,2,None),("Verifying",0,2,2,None),
          ("Completed",1,0,2,"verified_structural")]
    return {"events":[{"state":s,"completed_steps":d,"attempt":a,"recorded":t,"reason":r}
                      for s,d,a,t,r in events],
            "required_truncation_then_verified_retry":events==path,
            "completed_steps":1,"final_attempt":total_attempts,"reason":"verified_structural"}


def ordinary_completed_reply(nodes):
    """Select newest visible own-package completed footer by exact associated row."""
    own=[n for n in nodes if n.get("package")==q.PACKAGE]
    parent={child:node for node in own for child in node if child.tag=="node"}
    if qa.composer(own) is None or qa.only_control(own,"Stop") is not None:return None
    markers=[n for n in own if n.get("content-desc")=="Regenerate" and n.get("enabled")=="true" and n.get("clickable")=="true"]
    actions={"Regenerate","Read aloud","Copy answer"}
    def label(n):return n.get("content-desc") or n.get("text","")
    valid=[]
    for marker in markers:
        rect=qa.rect_of(marker)
        if not rect or rect[2]<=rect[0] or rect[3]<=rect[1]:continue
        cur=marker
        for _ in range(5):
            cur=parent.get(cur)
            if cur is None:break
            items=[n for n in cur.iter("node") if n.get("package")==q.PACKAGE]
            if sum(label(n)=="Regenerate" for n in items)!=1 or any(label(n)=="Edit question" for n in items):break
            if not actions.issubset({label(n) for n in items}):continue
            lines=[]
            for item in items:
                if item.get("class")!="android.widget.TextView":continue
                text=item.get("text","").strip()
                if text.startswith("OnHand AI\n"):text=text.split("\n",1)[1].strip()
                if text not in ("","OnHand AI","Generating…") and text not in actions:lines.append(text)
            combined="\n".join(lines)
            if combined and combined not in (CONTROL_PROMPT,) and 0<len(combined)<=20000:
                valid.append((rect[1]+rect[3],{"sha256":hashlib.sha256(combined.encode()).hexdigest(),"visible_chars":len(combined)}))
                break
    valid.sort(key=lambda x:x[0],reverse=True)
    return valid[0][1] if valid and (len(valid)==1 or valid[0][0]>valid[1][0]) else None

def blocked_journal(own_view_text, total_attempts):
    """Return bounded owned event enums, never chronology timestamps or text."""
    if not 1<=total_attempts<=3 or len(own_view_text)>32768:return None
    lines=own_view_text.splitlines()
    events=[]
    for ix,line in enumerate(lines[:-1]):
        m=POS_JOURNAL_HEADER.fullmatch(line)
        if m is None:continue
        n=POS_COUNTERS.fullmatch(lines[ix+1])
        if n is None:return None
        done,attempt,used=map(int,n.groups())
        if done!=0 or not attempt<=used<=total_attempts:return None
        possible=lines[ix+2] if ix+2<len(lines) else ""
        reason=REASONS.get(possible)
        events.append({"state":m[1],"attempt":attempt,"recorded":used,"reason":reason})
    if not 2<=len(events)<=24 or events[0]!={"state":"Queued","attempt":0,"recorded":0,"reason":None}:return None
    if events[-1]["state"]!="Blocked" or events[-1]["recorded"]!=total_attempts or events[-1]["reason"] is None:return None
    if [e["recorded"] for e in events]!=sorted(e["recorded"] for e in events):return None
    if [e["attempt"] for e in events if e["state"]=="Running"]!=list(range(1,total_attempts+1)):return None
    return events

def probe():
    result={"status":"BLOCKED","steps":[],"scope":"One owned offline workflow attempt with a structural minimum; captures exact persisted status history even when blocked; no workflow grade."}
    stage="safe_disposable_device"
    def seen(f,why):
        n,_=qa.wait_ui(SER,f,tries=10)
        need(n is not None,why)
        return n
    controls=("Step-by-step editor","Next step","Move up","Cancel","Apply to draft")
    last_probe=[]
    def locate(title,f,up_first=False):
        # Exact owned controls only. Some Android hierarchies expose both an outer
        # root and a nested scroll view, or drop the sheet title while scrolling.
        # Retain scope only after seeing its exact title, never navigate blind.
        was_scoped=False
        for up in (up_first,not up_first):
            last=None
            for _ in range(14):
                n=qa.ui_nodes(SER)
                if qa.own_text(n,title):was_scoped=True
                if not was_scoped:break
                a=f(n)
                if a is not None:return a
                own=[x for x in n if x.get("package")==q.PACKAGE]
                rs=[qa.rect_of(x) for x in own if x.get("scrollable")=="true" and
                    x.get("class","").endswith("ScrollView")]
                rs=sorted({r for r in rs if r and r[3]-r[1]>=130},key=lambda r:(r[2]-r[0])*(r[3]-r[1]))
                last_probe.append({"scope":title,"own_scrollers":len(rs),"known_actions":[{
                    "label":v,"seen":sum(v in (x.get("text"),x.get("content-desc")) for x in own),
                    "enabled":qa.only_control(n,v) is not None} for v in controls]})
                if not rs:break
                key=tuple((x.get("text"),x.get("content-desc"),x.get("bounds")) for x in own)
                if key==last:break
                last=key
                x1,y1,x2,y2=rs[0];x=x1+(x2-x1)*8//10;h=y2-y1
                t,b=y1+h*2//10,y1+h*8//10
                start,end=(t,b) if up else (b,t)
                shell("input","swipe",str(x),str(start),str(x),str(end),"330")
                time.sleep(.35)
        return None
    def tap(title,label,up=False):
        last_probe.clear()
        if title==EDITOR and label in ("Cancel","Apply to draft"):
            pt=locate(title,lambda n:editor_dialog_button(n,label),up)
        else:
            pt=locate(title,lambda n:qa.only_control(n,label),up)
        if pt is None:result["lookup"]={"expected_owned_label":label,"known_controls":last_probe[-5:]}
        need(pt is not None,"own_action_missing")
        qa.tap(SER,pt)
        time.sleep(.25)
    try:
        need(shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.product.cpu.abi")=="x86_64","wrong_guest")
        def is_offline():
            return [shell("settings","get","global",k) for k in ("airplane_mode_on","wifi_on","mobile_data")]==["1","0","0"]
        need(is_offline(),"not_offline")
        n=seen(lambda z:qa.own_text(z,"Test advertisement") or qa.only_control(z,"Open chat history and menu"),"startup_not_observed")
        qa.close_known_startup_dialog(SER,n)
        stage="initial_app_owned_loopback"
        tags,state=qa.local_inventory(SER)
        need(not tags,"non_fixture_model_present")
        if tags is None:
            stage="explicit_own_server_start"
            result["server_start"]=qa.settings_engine_seed(SER)
            need(result["server_start"].get("status")=="PASS","explicit_app_owned_start_held")
        stage="initial_app_owned_loopback"
        for _ in range(10):
            tags,state=qa.local_inventory(SER)
            diag=qa.model_diag(SER)
            if tags==set() and diag.get("app_ollama_service_present") is True:break
            need(not tags,"non_fixture_model_present")
            time.sleep(2)
        else:
            result["engine_witness"]=qa.native_engine_receipt(SER)
            raise ValueError("actual_app_owned_engine_missing")
        result["steps"].append("The checked emulator-only x86 test derivative starts with an empty app-owned local runtime inventory while fully offline.")
        stage="import_only_pinned_public_fixture"
        path=Path(os.environ.get("ONHAND_QA_MODEL_FIXTURE","__no_pinned_fixture__"))
        need(path.is_file() and path.name==qa.MODEL_FIXTURE_NAME and 0<path.stat().st_size<=2_000_000 and q.sha256(path)==qa.MODEL_FIXTURE_SHA,"fixture_hash_failed")
        dev_path="/sdcard/Download/"+qa.MODEL_FIXTURE_NAME
        q.adb("-s",SER,"push",str(path),dev_path)
        need(shell("sha256sum",dev_path).split()[:1]==[qa.MODEL_FIXTURE_SHA],"guest_fixture_hash_failed")
        n=seen(lambda z:qa.only_control(z,"Open chat history and menu"),"menu_action_missing")
        qa.tap(SER,qa.only_control(n,"Open chat history and menu"))
        n=seen(lambda z:qa.only_control(z,"Models"),"model_menu_missing")
        qa.tap(SER,qa.only_control(n,"Models"))
        seen(lambda z:qa.own_text(z,"Models"),"models_page_missing")
        imp=qa.import_control(SER)
        need(imp is not None,"local_import_control_missing")
        qa.tap(SER,imp)
        passed,why=qa.local_picker_file(SER,qa.MODEL_FIXTURE_NAME)
        need(passed,"pinned_model_not_selected_locally")
        for _ in range(20):
            tags,state=qa.local_inventory(SER)
            if tags and len(tags)==1:break
            time.sleep(2)
        need(tags and len(tags)==1,"sole_model_import_not_confirmed")
        only_model=next(iter(tags))
        need(re.fullmatch(r"imported-\d{10,15}(?::latest)?",only_model),"unexpected_model_tag")
        result["steps"].append("The approved micro-model was imported by the real Android picker and was the only local tag.")
        def open_workflow():
            n=seen(lambda z:qa.only_control(z,"Chat tools"),"workbench_action_missing")
            qa.tap(SER,qa.only_control(n,"Chat tools"))
            tap("AI workbench","Automation · Build local workflows and review AI conference reports.")
            n=seen(lambda z:qa.android_picker_choice(z,"Automation",WORKFLOW)[0] is not None,"workflow_choice_missing")
            qa.tap(SER,qa.android_picker_choice(n,"Automation",WORKFLOW)[0])
            seen(lambda z:qa.own_text(z,WORKFLOW),"workflow_not_displayed")
        n=seen(lambda z:qa.only_control(z,qa.APP_HOME),"return_to_chat_missing")
        qa.tap(SER,qa.only_control(n,qa.APP_HOME))
        stage="actual_one_step_plan_and_explicit_consent"
        open_workflow()
        def selected(ns):
            return any(x.get("package")==q.PACKAGE and (x.get("text") or "").strip() in
                         {"Model: "+only_model,"Model: "+only_model.removesuffix(":latest")} for x in ns)
        need(locate(WORKFLOW,lambda z:True if selected(z) else None,True) is True,"workflow_model_not_exactly_selected")
        need(is_offline(),"offline_state_changed")
        spec=CONTROL_PROMPT+" | @minchars:1"
        start=locate(WORKFLOW,lambda z:field(z,FIELD),True)
        need(start is not None,"blank_plan_field_missing")
        qa.tap(SER,start)
        shell("input text "+shlex.quote(spec.replace(" ","%s")))
        seen(lambda z:field(z,spec),"exact_synthetic_plan_not_read_back")
        hide_keyboard()
        tap(WORKFLOW,"Start new run")
        def confirmation(ns):
            if not qa.own_text(ns,"Start new run"):return None
            if not any(x.get("package")==q.PACKAGE and spec in (x.get("text") or "") for x in ns):return None
            candidates=[x for x in ns if x.get("package")==q.PACKAGE and x.get("resource-id")=="android:id/button1"
                        and x.get("clickable")=="true" and x.get("enabled")=="true" and (x.get("text") or "").casefold()=="ok"]
            if len(candidates)!=1:return None
            b=qa.rect_of(candidates[0])
            return ((b[0]+b[2])//2,(b[1]+b[3])//2) if b else None
        n=seen(lambda z:confirmation(z),"own_exact_consent_not_observed")
        qa.tap(SER,confirmation(n))
        result["confirmation_control_tapped"]=True
        status_rows=[]
        observation={"workflow_snapshots":0,"snapshots_with_status":0,"seen_status":status_rows}
        result["owned_workflow_observation"]=observation
        def terminal(ns):
            if not qa.own_text(ns,WORKFLOW):return None
            observation["workflow_snapshots"]+=1
            rows=observe_workflow_status(ns,q.PACKAGE)
            observation["snapshots_with_status"]+=int(bool(rows))
            for row in rows:
                if row not in status_rows and len(status_rows)<16:
                    status_rows.append(row)
            rows=[]
            for node in ns:
                if node.get("package")!=q.PACKAGE or node.get("class")!="android.widget.TextView":continue
                summary=summary_only(node.get("text") or "")
                if summary is not None:rows.append(summary)
            if len(rows)==1:return rows[0]
            return None
        stage="observe_one_step_real_positive_terminal"
        result["terminal"]=None
        deadline=time.monotonic()+210
        for _ in range(10):
            need(is_offline(),"offline_state_changed")
            result["terminal"]=locate(WORKFLOW,terminal)
            if result["terminal"] or time.monotonic()>=deadline:break
            # A visible different terminal means the original gate did not pass.
            # Preserve the enum and counters instead of polling the same result.
            if any(row["state"] in ("Blocked","Cancelled","Completed") for row in status_rows):break
            time.sleep(3)
        if is_offline():
            # Read the current owned PID while still running; no full logcat, raw line or PID is exported.
            pid=shell("pidof",q.PACKAGE).strip()
            if re.fullmatch(r"[1-9][0-9]{0,7}",pid):
                only=q.adb("-s",SER,"logcat","--pid="+pid,"-b","main","-d","-v","raw","-s",
                           "OnHandWorkflowQA:D","*:S",timeout=8)
                result["transport_marker"]=extract_transport_marker(only)
        if result["terminal"] is None and is_offline():
            tags,inventory_code=qa.local_inventory(SER)
            observation["expected_model_still_only_tag"]=tags=={only_model}
            observation["inventory_http_status"]=inventory_code
            observation["service_after_attempt"]=qa.model_diag(SER)["app_ollama_service_present"]
            observation["native_engine_categories"]=qa.native_engine_receipt(SER)
        if result["terminal"] is None:
            stage="owned_blocked_journal_and_cold_observation"
            negatives=[x for x in status_rows if x["state"]=="Blocked" and x["complete_steps"]==0 and
                       type(x.get("recorded_attempts")) is int and 1<=x["recorded_attempts"]<=3]
            need(len(negatives)==1 and is_offline(),"exact_owned_blocked_summary_not_observed")
            final=negatives[0]
            tap(WORKFLOW,"Run event log")
            def failure_events(nodes):
                if not qa.own_text(nodes,"Run event log"):return None
                found=[]
                for node in nodes:
                    if node.get("package")!=q.PACKAGE or node.get("class")!="android.widget.TextView":continue
                    events=blocked_journal(node.get("text") or "",final["recorded_attempts"])
                    if events and events[-1]["reason"] in final["reasons"]:found.append(events)
                return found[0] if len(found)==1 else None
            n=seen(failure_events,"owned_blocked_journal_not_observed")
            result["failure_journal"]=failure_events(n)
            result["steps"].append("The app-owned event log supplied the bounded ordered statuses and actionable failure codes.")
            q.adb("-s",SER,"shell","am","force-stop",q.PACKAGE)
            need(q.launch_explicit(SER).get("status")=="PASS" and is_offline(),"cold_launch_not_confirmed")
            n=seen(lambda z:qa.own_text(z,"Test advertisement") or qa.only_control(z,"Chat tools"),"cold_home_not_visible")
            qa.close_known_startup_dialog(SER,n)
            open_workflow()
            def cold_blocked(nodes):
                if not qa.own_text(nodes,WORKFLOW):return None
                matches=[r for r in observe_workflow_status(nodes,q.PACKAGE) if r==final]
                return len(matches)==1 or None
            need(locate(WORKFLOW,cold_blocked) is True,"cold_exact_blocked_summary_not_observed")
            tap(WORKFLOW,"Run event log")
            n=seen(failure_events,"cold_exact_blocked_journal_not_observed")
            need(failure_events(n)==result["failure_journal"] and is_offline(),"cold_blocked_journal_mismatch")
            result["ordered_failure_cold_verified"]=True
            result.update(status="PARTIAL",stage=stage,reason="owned_journal_confirmed_without_verified_workflow_result")
            return result
        stage="durable_workflow_journal_order"
        tap(WORKFLOW,"Run event log")
        def actual_journal(nodes):
            if not qa.own_text(nodes,"Run event log"):return None
            summarized=[]
            for n in nodes:
                if n.get("package")!=q.PACKAGE or n.get("class")!="android.widget.TextView":continue
                v=journal_chain(n.get("text") or "",result["terminal"]["attempts"])
                if v is not None:summarized.append(v)
            return summarized[0] if len(summarized)==1 else None
        n=seen(actual_journal,"exact_positive_journal_not_observed")
        result["workflow_journal"]=actual_journal(n)
        result["steps"].append("Real local inference produced metered output, passed the one-character structural check, and persisted the complete ordered journal.")
        stage="cold_persisted_positive_result"
        q.adb("-s",SER,"shell","am","force-stop",q.PACKAGE)
        need(q.launch_explicit(SER).get("status")=="PASS" and is_offline(),"cold_launch_not_confirmed")
        n=seen(lambda z:qa.own_text(z,"Test advertisement") or qa.only_control(z,"Chat tools"),"cold_home_not_visible")
        qa.close_known_startup_dialog(SER,n)
        open_workflow()
        need(locate(WORKFLOW,terminal)==result["terminal"] and is_offline(),"positive_result_not_reproduced_after_cold")
        tap(WORKFLOW,"Run event log")
        n=seen(actual_journal,"positive_journal_not_reproduced_after_cold")
        need(actual_journal(n)==result["workflow_journal"] and is_offline(),"cold_positive_journal_mismatch")
        result["steps"].append("The exact positive outcome, attempt and token counters and ordered journal remained after app restart.")
        result["positive_cold_verified"]=True
        journal=result["workflow_journal"]
        terminal_result=result["terminal"]
        matched=journal["required_truncation_then_verified_retry"] and terminal_result["attempts"]==2 and terminal_result["unmetered_attempts"]==0 and 512<terminal_result["tokens"]<=1024
        result["matched_r05_retry_condition"]=matched
        if matched:result["status"]="PASS"
        else:result.update(status="PARTIAL",reason="cold_verified_workflow_without_exact_truncation_retry_proof")
    except (ValueError,OSError,subprocess.SubprocessError) as e:
        result.update(status="PARTIAL" if result["steps"] else "BLOCKED",stage=stage,
                      reason=str(e) if isinstance(e,ValueError) and re.fullmatch(r"[a-z0-9_]{1,85}",str(e)) else type(e).__name__)
    return result

if __name__=="__main__":
    p=argparse.ArgumentParser()
    for n in ("closure","apk","out"):p.add_argument(n,type=Path)
    a=p.parse_args()
    att=json.loads(a.closure.read_text())
    probe_hash=att.get("cpu_only_x86_probe","")
    need(att.get("source_apk")==EXACT[1] and type(att.get("non_native_entries_identical")) is int and
         att["non_native_entries_identical"]>=200 and re.fullmatch("[0-9a-f]{64}",probe_hash) and
         probe_hash!=EXACT[1] and q.sha256(a.apk)==probe_hash and set(att.get("native_digest",{}))==
        {"lib/x86_64/libollama.so","lib/x86_64/libllama-server.so","lib/x86_64/libc++_shared.so","lib/x86_64/libdeviceprobe.so"},
        "wrong_lab_apk_closure")
    a.out.mkdir(exist_ok=False,parents=True)
    smoke=a.out/"smoke";smoke.mkdir()
    if q.smoke(argparse.Namespace(commit=EXACT[0],apk_sha256=probe_hash,apk=a.apk,out=smoke,
               execute_smoke=True,disposable_offline=True))!=0:raise SystemExit(1)
    receipt=json.loads((smoke/"smoke.json").read_text())
    need(receipt.get("checks",{}).get("installed_apk_sha256")==probe_hash and receipt["checks"]["apk_abis"]==["x86_64"],
        "wrong_installed_lab_apk")
    result=probe()
    # The new experiment can localize a failure, never treat that as the workflow passing.
    marker=result.get("transport_marker")
    fail=result.get("failure_journal",[])
    seen_retry=any(e.get("state")=="Retry pending" and e.get("attempt")==1 and e.get("reason")=="truncated" for e in fail)
    seen_second=any(e.get("state")=="Running" and e.get("attempt")==2 for e in fail)
    matched_failure=(result.get("ordered_failure_cold_verified") is True and seen_retry and seen_second
                     and bool(fail) and fail[-1].get("attempt")==2 and fail[-1].get("reason")=="transport")
    matched_pos=result.get("matched_r05_retry_condition") is True and result.get("positive_cold_verified") is True
    result["diagnostic_status"]="PASS" if marker and (matched_failure or matched_pos) else "HELD"
    q.write_json(a.out/"exact-native-workflow-x86.json",{
        "parent_software_commit":EXACT[0],"parent_arm_apk_sha256":EXACT[1],"installed_test_derivative_sha256":probe_hash,
        "hardware":"disposable offline Android API 35 x86_64 derivative, not signed ARM product or physical Android",
        "same_non_native_content_count":att["non_native_entries_identical"],**result})
    raise SystemExit(result["diagnostic_status"]!="PASS")
