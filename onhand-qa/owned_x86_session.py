"""Actual in-app engine lifetime witness for exact emulator-only CPU ABI derivative."""
import argparse,http.client,json,re,time,subprocess,hashlib,xml.etree.ElementTree as ET
from pathlib import Path
import onhand_virtual_eval as q
import onhand_qa_session as qa

def need(c,msg):
    if not c:raise ValueError(msg)

SYNTHETIC_FRAGMENT = qa.SYNTHETIC_TEXT
PLAIN = "Once upon a time."
ORIGINAL_SIGNED = "46dbd0203e1609237d43a212f19d3de608102449ae52e2c2f1015e3c033a17d6"
PROMPTS=(PLAIN,"The little dog opened a door.","At night a small bird found a blue box.")
BRANCH_PROMPT=PROMPTS[1]+" ALT"

def completed_visible_answer(nodes):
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
            if combined and combined not in (*PROMPTS,SYNTHETIC_FRAGMENT) and 0<len(combined)<=20000:
                valid.append((rect[1]+rect[3],{"sha256":hashlib.sha256(combined.encode()).hexdigest(),"visible_chars":len(combined)}))
                break
    valid.sort(key=lambda x:x[0],reverse=True)
    return valid[0][1] if valid and (len(valid)==1 or valid[0][0]>valid[1][0]) else None


def edit_action(nodes, phrase):
    own=[n for n in nodes if n.get("package")==q.PACKAGE]
    parent={child:node for node in own for child in node if child.tag=="node"}
    pts=[]
    for n in own:
        if n.get("class")!="android.widget.TextView" or n.get("text")!=phrase:continue
        container=parent.get(n)
        if container is None:continue
        pt=qa.only_control(list(container.iter("node")),"Edit question")
        if pt:pts.append(pt)
    return pts[0] if len(pts)==1 else None


def find_original_edit(serial, is_current_chat, phrase, proof):
    # The preceding cold history scan can leave the viewport at the oldest row.
    proof.update({"latest_taps":0,"toward_latest":0,"toward_older":0,"samples":0})
    for attempt in range(24):
        ns=qa.ui_nodes(serial)
        if not is_current_chat(ns):return None
        proof["samples"]+=1
        point=edit_action(ns,phrase)
        if point:return point
        if attempt==0:
            latest=qa.only_control(ns,"Jump to latest reply")
            if latest:
                qa.tap(serial,latest);proof["latest_taps"]+=1
                time.sleep(.35)
                continue
        r=transcript_scroll_point(ns)
        if r is None:return None
        x1,y1,x2,y2=r;x=x1+(x2-x1)*9//10
        high=y1+(y2-y1)*2//10;low=y1+(y2-y1)*8//10
        # Without an explicit latest jump, cover the path toward newer rows first.
        newer=not proof["latest_taps"] and attempt<10
        start,end=(low,high) if newer else (high,low)
        proof["toward_latest" if newer else "toward_older"]+=1
        q.adb("-s",serial,"shell","input","swipe",str(x),str(start),str(x),str(end),"330",timeout=8)
        time.sleep(.3)
    return None


def user_messages(nodes):
    own=[n for n in nodes if n.get("package")==q.PACKAGE]
    parent={child:node for node in own for child in node if child.tag=="node"}
    found=set()
    for node in own:
        text=node.get("text","")
        if text not in (*PROMPTS,BRANCH_PROMPT) or node.get("class")!="android.widget.TextView":continue
        wrapper=parent.get(node)
        if wrapper is not None and sum(1 for x in wrapper.iter("node") if x.get("package")==q.PACKAGE and
            x.get("content-desc")=="Edit question" and x.get("enabled")=="true")==1:
            found.add(text)
    return found


def history_prompt_scan(serial, is_current_chat, expected, n=30):
    found=set()
    for _ in range(n):
        ns=qa.ui_nodes(serial)
        if not is_current_chat(ns):return found
        found.update(user_messages(ns))
        if set(expected).issubset(found):return found
        bounds=transcript_scroll_point(ns)
        if bounds is None:return found
        x1,y1,x2,y2=bounds; x=x1+(x2-x1)*9//10
        q.adb("-s",serial,"shell","input","swipe",str(x),str(y1+(y2-y1)*2//10),
              str(x),str(y1+(y2-y1)*8//10),"320",timeout=7)
        time.sleep(.35)
    return found


def branch_history_scan(serial, is_current_chat, wanted, proof, cap=45):
    # Compare the entire bounded transcript from latest to stable top, not only 14 snapshots.
    # Expose just synthetic row ordinals and bounded counts, not transcript or input text.
    all_rows=(*PROMPTS,BRANCH_PROMPT)
    found=set()
    raw=set()
    prior=None
    stagnant=0
    proof.update({"samples":0,"scrolls":0,"jumped_latest":False,"top_stable":False})
    def finish(reason):
        proof["end"]=reason
        proof["exact_user_ordinals"]=[i for i,p in enumerate(all_rows,1) if p in found]
        proof["raw_text_ordinals"]=[i for i,p in enumerate(all_rows,1) if p in raw]
        return found
    for _ in range(cap):
        ns=qa.ui_nodes(serial)
        if not is_current_chat(ns):return finish("transcript_not_observable")
        proof["samples"]+=1
        stable_rows=[n for n in ns if n.get("package")==q.PACKAGE and n.get("class")=="android.widget.TextView"]
        raw.update(n.get("text") for n in stable_rows if n.get("text") in all_rows)
        found.update(user_messages(ns))
        if any(item not in wanted for item in found):return finish("unexpected_exact_row")
        if proof["samples"]==1:
            latest=qa.only_control(ns,"Jump to latest reply")
            if latest:
                qa.tap(serial,latest); proof["jumped_latest"]=True
                time.sleep(.4)
                continue
        bounds=transcript_scroll_point(ns)
        if bounds is None:return finish("no_exact_scroll_view")
        x1,y1,x2,y2=bounds
        # Track only in memory whether app text rectangles moved between swipes.
        sig=tuple((n.get("text"), n.get("bounds")) for n in stable_rows if (dimensions:=qa.rect_of(n)) and
                  dimensions[1]<y2 and dimensions[3]>y1)
        stagnant=stagnant+1 if sig and sig==prior else 0
        prior=sig
        if stagnant>=3:
            proof["top_stable"]=True
            return finish("stable_top")
        x=x1+(x2-x1)*9//10
        q.adb("-s",serial,"shell","input","swipe",str(x),str(y1+(y2-y1)*1//10),
              str(x),str(y1+(y2-y1)*9//10),"350",timeout=8)
        proof["scrolls"]+=1
        time.sleep(.4)
    return finish("scan_bound_exceeded")


def failure_only_actual_owned_control(serial, tag, verify_offline):
    """Separate, actual loopback health check after the UI attempt did not complete."""
    verify_offline()
    need(re.fullmatch(r"imported-\d{10,15}(?::latest)?",tag) is not None,"not sole fixture format")
    tags,_=qa.local_inventory(serial)
    need(tags=={tag} and qa.model_diag(serial).get("app_ollama_service_present") is True,"not the exact isolated app-owned fixture")
    host_port=q.adb("-s",serial,"forward","tcp:0","tcp:11434")
    need(re.fullmatch(r"[0-9]{4,5}",host_port) and 1024<=int(host_port)<=65535,"unexpected local forward")
    conn=http.client.HTTPConnection("127.0.0.1",int(host_port),timeout=24)
    try:
        payload=json.dumps({"model":tag,"messages":[{"role":"user","content":"Once upon a time."}],
                            "stream":True,"options":{"num_predict":12,"temperature":0}})
        conn.request("POST","/api/chat",payload,headers={"Content-Type":"application/json","Connection":"close"})
        resp=conn.getresponse()
        if resp.status==200:
            frames=0;parts=0;used=0;done=False
            while frames<65 and used<65536:
                line=resp.readline(min(8193,65537-used))
                if not line:break
                used+=len(line);frames+=1
                if len(line)>8192:return {"http":200,"category":"frame_cap","control_only":True}
                o=json.loads(line)
                piece=o.get("message",{}).get("content","")
                if isinstance(piece,str) and piece:parts+=1
                if o.get("done") is True:
                    done=True;break
            return {"http":200,"category":"exact_bounded_stream" if done and parts else "incomplete_stream",
                "frames":frames,"answer_token_frames":parts,"done":done,"control_only":True}
        limit=resp.read(8193)
        if len(limit)>8192:return {"http":resp.status,"category":"bounded_body_exceeded"}
        o=json.loads(limit)
        msg=o.get("error","")
        category=next((key for key,pattern in (
             ("missing_runner",r"no such file|runner not found|executable file not found"),
             ("failed_runner",r"runner.*(?:terminated|exited|error|crashed|failed)"),
             ("blocked_permissions",r"permission denied|operation not permitted"),
             ("loader_dependency",r"cannot link executable|library.*not found"),
             ("insufficient_memory",r"allocate|requires more system memory|out of memory"),
             ("missing_model",r"model.*not found"),
        ) if isinstance(msg,str) and re.search(pattern,msg,re.I)),None)
        ok=resp.status==200 and o.get("done") is True and 0<(o.get("eval_count") or 0)<=12 and bool(o.get("message",{}).get("content","").strip())
        return {"http":resp.status,"category":"bounded_reply" if ok else (category or "unclassified_reply"),"control_only":True}
    except (OSError,ValueError,http.client.HTTPException,AttributeError,TypeError) as e:
        return {"category":type(e).__name__,"control_only":True}
    finally:
        conn.close();q.adb("-s",serial,"forward","--remove","tcp:"+host_port)

def transcript_scroll_point(nodes):
    # Only the signed app's normal chat ScrollView directly above empty composer.
    editor=qa.composer(nodes)
    if editor is None or not qa.own_text(nodes,"Normal chat") or qa.only_control(nodes,qa.APP_HOME) is None:
        return None
    candidates=[]
    for n in nodes:
        if n.get("package")!=q.PACKAGE or n.get("class")!="android.widget.ScrollView" or n.get("scrollable")!="true":
            continue
        rect=qa.rect_of(n)
        if not rect:continue
        x1,y1,x2,y2=rect
        if (x2-x1)<160 or (y2-y1)<170 or y2>=editor[1] or not x1<editor[0]<x2:
            continue
        if any(x.get("package")==q.PACKAGE and x.get("class")=="android.widget.TextView" and
                20<=len(x.get("text",""))<=20000 for x in n.iter("node")):
            candidates.append(rect)
    return candidates[0] if len(candidates)==1 else None


def read_completed_transcript(serial, is_current_chat, receipt, phase, expected=None, exclude=()):
    gestures=0
    evidence={"bounded_own_chat_scrolls":0,"actual_latest_button_taps":0}
    receipt[phase+"_navigation"]=evidence
    for i in range(27):
        try:
            ns=qa.ui_nodes(serial)
            if is_current_chat(ns):
                answer=completed_visible_answer(ns)
                if answer is not None and answer["sha256"] not in exclude and (expected is None or answer==expected):
                    return answer
                is_pending=qa.only_control(ns,"Stop") is not None
                if not is_pending and qa.composer(ns) is not None and gestures<7:
                    latest=qa.only_control(ns,"Jump to latest reply")
                    bounds=transcript_scroll_point(ns)
                    if latest is not None and evidence["actual_latest_button_taps"]==0:
                        qa.tap(serial,latest);evidence["actual_latest_button_taps"]+=1;gestures+=1
                    elif bounds is not None:
                        x1,y1,x2,y2=bounds
                        x=x1+(x2-x1)*9//10
                        q.adb("-s",serial,"shell","input","swipe",str(x),str(y1+(y2-y1)*8//10),
                              str(x),str(y1+(y2-y1)*2//10),"390",timeout=7)
                        evidence["bounded_own_chat_scrolls"]+=1;gestures+=1
        except (OSError,ValueError,ET.ParseError,subprocess.SubprocessError):
            pass
        if i<26:time.sleep(.6)
    return None


def actual_generating_stop(nodes):
    # The exact local Send action was already bound before polling; the app
    # owns one active labeled Stop. Android can omit disabled edit controls
    # in accessibility dumps, so don't use one as a precondition.
    if any(n.get("package")==q.PACKAGE and "API manager" in (n.get("text"),n.get("content-desc"))
        for n in nodes):return None
    return qa.only_control(nodes,"Stop")

def actual_owned_answer(serial, only_tag, verify_offline, receipt):
    def seen(f, reason, tries=9):
        nodes,_=qa.wait_ui(serial,f,tries=tries)
        need(nodes is not None,reason)
        return nodes
    def selected(ns):
        return any(n.get("package")==q.PACKAGE and (n.get("text")==only_tag or n.get("content-desc","").startswith(only_tag+" · ")) for n in ns)
    def reviewed(ns):
        records=[n for n in ns if n.get("package")==q.PACKAGE and n.get("class")=="android.widget.EditText" and SYNTHETIC_FRAGMENT in n.get("text","")]
        return len(records)==1
    def staged(ns):return qa.composer(ns,PLAIN) is not None
    verify_offline()
    home=seen(lambda ns:selected(ns) and reviewed(ns) and qa.only_control(ns,"Attach file") is not None,"exact reviewed file, active imported model or Attach absent")
    receipt["reviewed_file_in_actual_input"]=True
    qa.tap(serial,qa.only_control(home,"Attach file"))
    choice="Remove last inserted excerpt"
    menu=seen(lambda ns:qa.android_picker_choice(ns,"Attach file",choice)[0] is not None,"explicit Remove attachment menu absent")
    qa.tap(serial,qa.android_picker_choice(menu,"Attach file",choice)[0])
    message="Remove the last unchanged excerpt from this draft? Other draft text and saved conversations will remain."
    approved=seen(lambda ns:qa.own_text(ns,choice) and qa.own_text(ns,message) and
        (qa.only_control(ns,"OK") or qa.only_control(ns,"Ok")) is not None,"exact synthetic excerpt removal confirmation absent")
    qa.tap(serial,qa.only_control(approved,"OK") or qa.only_control(approved,"Ok"))
    home=seen(lambda ns:selected(ns) and not reviewed(ns) and qa.composer(ns) is not None,"explicit removal did not show empty own composer")
    receipt["explicit_file_excerpt_removed"]=True
    def correct_chat(ns):
        return selected(ns) and qa.own_text(ns,"Normal chat") and qa.only_control(ns,qa.APP_HOME) is not None
    def empty_chat(ns):
        return correct_chat(ns) and qa.composer(ns) is not None
    receipt["completed_turns"]=[]
    previous=set()
    for index, phrase in enumerate(PROMPTS,1):
        verify_offline()
        empty=seen(empty_chat,"plain composer before next turn absent")
        qa.tap(serial,qa.composer(empty))
        q.adb("-s",serial,"shell","input","text",phrase.replace(" ","%s"))
        prompt=seen(lambda ns:correct_chat(ns) and qa.composer(ns,phrase) and qa.only_control(ns,"Send"),
                    "exact plain synthetic question or Send absent")
        qa.tap(serial,qa.only_control(prompt,"Send"))
        witness=read_completed_transcript(serial,empty_chat,receipt,f"turn_{index}_send",exclude=previous)
        need(witness is not None,"actual completed assistant answer distinct from previous not observed")
        previous.add(witness["sha256"])
        receipt["completed_turns"].append({"turn":index,"prompt_sha256":hashlib.sha256(phrase.encode()).hexdigest(),"visible_reply":witness})
    verify_offline()
    pid_before=q.adb("-s",serial,"shell","pidof",q.PACKAGE)
    need(re.fullmatch(r"[1-9]\d{0,6}",pid_before) is not None,"cold launch requires exact prior process")
    q.adb("-s",serial,"shell","am","force-stop",q.PACKAGE)
    need(q.launch_explicit(serial)["status"]=="PASS","cold launch failed")
    pid_after=q.adb("-s",serial,"shell","pidof",q.PACKAGE)
    need(re.fullmatch(r"[1-9]\d{0,6}",pid_after) is not None and pid_after!=pid_before,"cold launch did not create new app process")
    receipt["cold_verified_new_process"]=True
    cold=read_completed_transcript(serial,empty_chat,receipt,"after_restart",expected=witness)
    need(cold is not None,"actual cold view did not reproduce answer digest")
    receipt["after_cold"]=cold
    found=history_prompt_scan(serial,empty_chat,PROMPTS)
    receipt["cold_exact_user_rows"]=[i for i,p in enumerate(PROMPTS,1) if p in found]
    need(set(PROMPTS).issubset(found),"three known completed user rows not confirmed cold")
    receipt["three_turn_cold_proof"]="PASS"
    receipt["followup"]={"status":"INCOMPLETE"}
    nav={};receipt["followup"]["original_edit_navigation"]=nav
    ep=find_original_edit(serial,empty_chat,PROMPTS[1],nav)
    need(ep is not None,"branch_original_second_edit_missing")
    qa.tap(serial,ep)
    branch_notice="A new local conversation will use the history before this question. The original conversation and later answers are kept."
    edit=seen(lambda z:qa.own_text(z,"Edit question") and qa.own_text(z,branch_notice) and qa.composer(z,PROMPTS[1]),"branch_exact_orig_sheet_missing")
    qa.tap(serial,qa.composer(edit,PROMPTS[1]))
    q.adb("-s",serial,"shell","input","keyevent","KEYCODE_MOVE_END",timeout=8)
    q.adb("-s",serial,"shell","input","text","%sALT",timeout=8)
    edited=seen(lambda z:qa.own_text(z,"Edit question") and qa.composer(z,BRANCH_PROMPT)
               and (qa.only_control(z,"Create branch") or qa.only_control(z,"CREATE BRANCH")),"branch_exact_edit_or_create_missing")
    verify_offline()
    qa.tap(serial,qa.only_control(edited,"Create branch") or qa.only_control(edited,"CREATE BRANCH"))
    receipt["followup"]["real_branch_explicitly_created"]=True
    branch=read_completed_transcript(serial,empty_chat,receipt,"branch_answer",exclude=previous)
    need(branch is not None,"branch_exact_reply_not_seen")
    receipt["followup"]["branch_answer"]=branch
    before_switch={};receipt["followup"]["branch_visible_row_scan"]=before_switch
    seen_branch=branch_history_scan(serial,empty_chat,{PLAIN,BRANCH_PROMPT},before_switch)
    need(set(seen_branch)=={PLAIN,BRANCH_PROMPT} and before_switch["top_stable"],"branch_incorrect_prompt_set")
    receipt["followup"]["branch_keeps_only_preceding_turn"]=True
    parent_title=PLAIN
    branch_title="Branch · "+BRANCH_PROMPT
    def switch(title):
        menu="Open chat history and menu"
        n=seen(lambda z:empty_chat(z) and qa.only_control(z,menu),"branch_menu_not_visible")
        qa.tap(serial,qa.only_control(n,menu))
        n=seen(lambda z:qa.only_control(z,parent_title) and qa.only_control(z,branch_title),"branch_two_exact_titles_missing")
        receipt["followup"]["two_distinct_drawer_rows"]=True
        qa.tap(serial,qa.only_control(n,title))
    switch(parent_title)
    original=read_completed_transcript(serial,empty_chat,receipt,"branch_parent_back",expected=witness)
    need(original==witness,"branch_parent_original_reply_missing")
    parent_scan={};receipt["followup"]["parent_visible_row_scan"]=parent_scan
    old_rows=branch_history_scan(serial,empty_chat,set(PROMPTS),parent_scan)
    need(set(old_rows)==set(PROMPTS) and parent_scan["top_stable"],"branch_parent_original_rows_changed")
    receipt["followup"]["parent_keeps_original_three_and_answer"]=True
    pid0=q.adb("-s",serial,"shell","pidof",q.PACKAGE)
    need(re.fullmatch(r"[1-9]\d{0,6}",pid0),"branch_prior_pid_invalid")
    q.adb("-s",serial,"shell","am","force-stop",q.PACKAGE)
    need(q.launch_explicit(serial)["status"]=="PASS","branch_cold_launch_failed")
    pid1=q.adb("-s",serial,"shell","pidof",q.PACKAGE)
    need(re.fullmatch(r"[1-9]\d{0,6}",pid1) and pid1!=pid0,"branch_no_fresh_pid")
    parent_cold=read_completed_transcript(serial,empty_chat,receipt,"branch_parent_cold",expected=witness)
    need(parent_cold==witness,"branch_original_reply_missing_cold")
    switch(branch_title)
    branch_cold=read_completed_transcript(serial,empty_chat,receipt,"branch_fork_cold",expected=branch)
    need(branch_cold==branch,"branch_reply_missing_cold")
    after_cold={};receipt["followup"]["branch_cold_row_scan"]=after_cold
    branch_inputs=branch_history_scan(serial,empty_chat,{PLAIN,BRANCH_PROMPT},after_cold)
    need(set(branch_inputs)=={PLAIN,BRANCH_PROMPT} and after_cold["top_stable"],"branch_inputs_wrong_cold")
    receipt["followup"]["actual_new_process_two_histories_preserved"]=True
    receipt["followup"]["status"]="PASS"
    receipt["status"]="PASS"
    verify_offline()

def main():
    p=argparse.ArgumentParser()
    p.add_argument("parent",type=Path);p.add_argument("apk",type=Path);p.add_argument("out",type=Path)
    a=p.parse_args()
    t=json.loads(a.parent.read_text())
    pin=t["source_apk"];probe=t["cpu_only_x86_probe"]
    out=a.out;out.mkdir(parents=True,exist_ok=False)
    rec={"status":"BLOCKED","scope":"CPU-only signed emulator derivative, no external daemon, not official ARM APK",
         "same_non_native_source_apk":pin,"signed_x86_derivative_sha256":probe,"steps":[]}
    serial="emulator-5554";stage="initial_exact_device"
    def shell(*args):return q.adb("-s",serial,"shell",*args,timeout=8)
    try:
        need(pin==ORIGINAL_SIGNED,"parent signed build not exact")
        need(q.sha256(a.apk)==probe and re.fullmatch("[0-9a-f]{64}",probe),"exact isolated apk identity not checked")
        need(shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.product.cpu.abi")=="x86_64","not exact emulator host")
        need([shell("settings","get","global", k) for k in ("airplane_mode_on","wifi_on","mobile_data")]==["1","0","0"],"verified offline must precede launch")
        tags,prior=qa.local_inventory(serial)
        need(tags is None,"unexpected prior daemon")
        rec["steps"].append("owned guest started offline without any reachable local daemon")
        stage="install_signed_qa_only"
        smoke=out/"smoke";smoke.mkdir()
        scope=argparse.Namespace(commit="b47dbc4c21d74e843e8e35d48963e45212cd1d6d",apk_sha256=probe,
                                 apk=a.apk,out=smoke,execute_smoke=True,disposable_offline=True)
        need(q.smoke(scope)==0,"signed x86 app install or start failed")
        report=json.loads((smoke/"smoke.json").read_text())
        need(report["checks"]["installed_apk_sha256"]==probe and report["checks"]["apk_abis"]==["x86_64"],"exact installed x86 ABI/probe hash absent")
        stage="owned_local_loopback_boot"
        deadline=time.monotonic()+40
        while time.monotonic()<deadline:
            tags,reason=qa.local_inventory(serial)
            if tags==set() and qa.model_diag(serial).get("app_ollama_service_present") is True:break
            if tags:raise ValueError("unexpected pre-existing model tags")
            time.sleep(1.2)
        else:raise ValueError("no app-owned live empty engine inventory")
        rec["steps"].append("signed app starts its own x86 engine service and reaches its empty loopback inventory")
        stage="own_model_import_and_document_interaction"
        nodes,_=qa.wait_ui(serial,lambda ns:qa.only_control(ns,"Open chat history and menu") is not None or qa.own_text(ns,"Test advertisement"))
        if nodes is not None:qa.close_known_startup_dialog(serial,nodes)
        rec["model_and_doc"]=qa.model_document_seed(serial,out)
        need(len(rec["model_and_doc"].get("steps",[]))==5 and not rec["model_and_doc"].get("failure_stage"),"real import and explicit own TXT input not verified")
        tags,state=qa.local_inventory(serial)
        need(tags is not None and len(tags)==1 and qa.model_diag(serial).get("app_ollama_service_present") is True,"actual sole app-owned imported model absent")
        imported=next(iter(tags))
        need(re.fullmatch(r"imported-\d{10,15}(?::latest)?",imported),"non-fixture tag not allowed")
        stage="actual_app_owned_cpu_inference_and_cold_restore"
        rec["actual_response"]={"status":"INCOMPLETE"}
        def verify_offline():
            need([shell("settings","get","global", k) for k in ("airplane_mode_on","wifi_on","mobile_data")]==["1","0","0"],"offline no longer verified")
        try:actual_owned_answer(serial, imported, verify_offline, rec["actual_response"])
        except ValueError as e:
            steps={"exact reviewed file, active imported model or Send absent":"pre_send_model_or_draft",
                   "exact reviewed file, active imported model or Attach absent":"pre_send_reviewed_attach",
                   "explicit Remove attachment menu absent":"explicit_remove_menu",
                   "explicit removal did not show empty own composer":"explicit_remove_effect",
                   "exact plain synthetic question or Send absent":"plain_prompt_control",
                   "actual completed assistant answer distinct from previous not observed":"assistant_completion",
                   "three known completed user rows not confirmed cold":"cold_transcript_user_rows",
                   "exact original user edit action absent":"exact_edit_selector",
                   "matching original question edit sheet not observed":"original_edit_sheet",
                   "edited synthetic field or Cancel not observed":"edited_partial_and_cancel",
                   "original completed reply not observed after edit cancel":"after_edit_cancel_digest",
                   "ordinary draft absent after canceled edit":"stop_idle_after_edit_cancel",
                   "known stop-test text not witnessed":"stop_exact_input",
                   "known stop-test Send not witnessed":"stop_exact_send",
                   "stop test cold launch failed":"stop_cold_launch",
                   "exact active Stop was not observed":"stop_running_not_observed",
                   "actual stopped draft was not restored":"stop_draft_return",
                   "stopped draft not recovered across actual cold":"cold_draft_return",
                   "cold launch failed":"cold_launch",
                   "actual cold view did not reproduce answer digest":"cold_answer",
                   "offline no longer verified":"offline_lock"}
            rec["actual_response"]["failure_at"]=steps.get(str(e),str(e) if re.fullmatch(r"branch_[a-z_]{1,50}",str(e)) else "other_bounded_precondition")
            if rec["actual_response"]["failure_at"]=="assistant_completion":
                try:
                    ns=qa.ui_nodes(serial)
                    own=[n.get("text","") for n in ns if n.get("package")==q.PACKAGE]
                    labels={"restored_prompt":"The question is restored to the input box.",
                        "incomplete_stream":"The response stream ended without a completion signal.",
                        "save_failed":"The completed turn could not be saved.",
                        "waiting":"Generating…","loader_problem":"error while loading","permission":"permission denied"}
                    rec["actual_response"]["ui_categories"]=[k for k,v in labels.items() if any(v.casefold() in text.casefold() for text in own)]
                    own_nodes=[n for n in ns if n.get("package")==q.PACKAGE]
                    rec["actual_response"]["owned_ui_snapshot_flags"]={
                        "prompt_remains_in_input":qa.composer(ns,PLAIN) is not None,
                        "prompt_was_rendered_in_own_text_view":any(n.get("class")=="android.widget.TextView" and n.get("text")==PLAIN for n in own_nodes),
                        "empty_composer":qa.composer(ns) is not None,
                        "send_enabled":qa.only_control(ns,"Send") is not None,
                        "stop_enabled":qa.only_control(ns,"Stop") is not None,
                        "regenerate_exists":any(n.get("content-desc")=="Regenerate" for n in own_nodes),
                        "copy_answer_exists":any(n.get("content-desc")=="Copy answer" for n in own_nodes),
                        "home":qa.only_control(ns,qa.APP_HOME) is not None}
                    if rec["actual_response"]["owned_ui_snapshot_flags"]["home"] and qa.own_text(ns,"Normal chat"):
                        try:
                            p=out/"owned-send-synthetic-ui.png"
                            qa.bounded_screen(serial,p)
                            if p.is_file():rec["actual_response"]["synthetic_screenshot"]=qa.evidence(p,out)
                        except (OSError,ValueError,subprocess.SubprocessError):pass
                    rec["actual_response"]["native_before_control"]=qa.native_engine_receipt(serial)
                    rec["actual_response"]["backend_control"]=failure_only_actual_owned_control(serial,imported,verify_offline)
                    rec["actual_response"]["native_after_control"]=qa.native_engine_receipt(serial)
                except (ValueError,OSError,subprocess.SubprocessError,ET.ParseError) as diagnose:
                    rec["actual_response"]["diagnostic_failure"]=type(diagnose).__name__
            raise
        rec["status"]="PASS"
    except (ValueError,OSError,AssertionError,subprocess.SubprocessError,KeyError,ET.ParseError) as e:
        rec.update(status="PARTIAL" if rec["steps"] else "BLOCKED",failure_stage=stage,reason=type(e).__name__)
    (out/"owned-engine.json").write_text(json.dumps(rec,indent=2)+"\n")
    return 0 if rec["status"]=="PASS" else 1
if __name__=="__main__":raise SystemExit(main())
