"""Exact r048 Android workflow editor sample match/mismatch/truncation. No model, provider, paid surfaces or run button."""
import argparse,json,re,shlex,time,subprocess
from pathlib import Path
import onhand_qa_session as qa
import onhand_virtual_eval as q

SER="emulator-5554"
EXACT=("c4ea7690bef6f3183e9cfc5d05c2d2f8f4c16c46","54ed893b93847e4f0afc10db240e713c44b1c368dcb921c848c61994db3fff21")
WORKFLOW="Local workflow"
EDITOR="Step-by-step editor"
FIELD="Prompt | verifier (one step per line)"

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

def probe():
    result={"status":"BLOCKED","steps":[],"scope":"Only exact signed workflow condition sample in native offline editor, no workflow or AI execution."}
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
        need([shell("settings","get","global",k) for k in ("airplane_mode_on","wifi_on","mobile_data")]==["1","0","0"],"not_offline")
        tags,_=qa.local_inventory(SER)
        need(not tags,"unexpected_local_model")
        n=seen(lambda z:qa.own_text(z,"Test advertisement") or qa.only_control(z,"Chat tools"),"startup_not_observed")
        qa.close_known_startup_dialog(SER,n)
        n=seen(lambda z:qa.only_control(z,"Chat tools"),"workbench_action_missing")
        qa.tap(SER,qa.only_control(n,"Chat tools"))
        tap("AI workbench","Automation · Build local workflows and review AI conference reports.")
        n=seen(lambda z:qa.android_picker_choice(z,"Automation",WORKFLOW)[0] is not None,"workflow_choice_missing")
        qa.tap(SER,qa.android_picker_choice(n,"Automation",WORKFLOW)[0])
        seen(lambda z:qa.own_text(z,WORKFLOW),"workflow_not_displayed")
        def step(index,ordinal,verify=True):
            if locate(EDITOR,lambda z:True if qa.own_text(z,f"Step {index} of 3") and
                      field(z,f"QAstep{ordinal:02d}") else None,True) is not True:return None
            if not verify:return True
            return locate(EDITOR,lambda z:True if field(z,f"result{ordinal:02d}") else None)
        def draft_nodes(ns,ordered,require_raw=False):
            if not qa.own_text(ns,WORKFLOW):return None
            desired=expected_plan(ordered,require_raw)
            out=[n for n in ns if n.get("package")==q.PACKAGE and
                 n.get("class")=="android.widget.EditText" and n.get("text")==desired]
            return True if len(out)==1 else None

        stage="original_three_workflow_draft"
        start=locate(WORKFLOW,lambda z:field(z,FIELD),True)
        need(start is not None,"blank_plan_field_missing")
        qa.tap(SER,start)
        shell(synthetic_input_command(1,3),timeout=20)
        seen(lambda z:draft_nodes(z,[1,2,3],True),"raw_exact_seed_failed")
        hide_keyboard()
        stage="open_exact_workflow_sample_editor"
        tap(WORKFLOW,EDITOR,True)
        need(step(1,1) is True,"first_prompt_pair_missing")
        sample_hint="Sample answer (up to 4000 UTF-16 units)"
        def set_sample(value,prior=""):
            target=locate(EDITOR,lambda n:field(n,prior or sample_hint))
            need(target is not None,"sample_field_missing")
            qa.tap(SER,target)
            if prior:
                shell("input","keyevent","KEYCODE_MOVE_END")
                shell("input","keyevent",*[str(67)]*len(prior))
            shell("input","text",value)
            need(locate(EDITOR,lambda n:field(n,value)) is not None,"sample_value_readback_failed")
            hide_keyboard()
        mismatch="nomatch00"
        checked="result01"
        stage="mismatch_does_not_pass"
        set_sample(mismatch)
        tap(EDITOR,"Check sample")
        need(locate(EDITOR,lambda n:True if qa.own_text(n,"Condition did not match.") else None) is True,"mismatch_false_accept")
        result["steps"].append("Native editor rejected a synthetic nonmatching answer.")
        stage="matching_is_sample_only"
        set_sample(checked,mismatch)
        tap(EDITOR,"Check sample")
        need(locate(EDITOR,lambda n:True if qa.own_text(n,"Condition matched. No step was executed.") else None) is True,"match_not_verified")
        result["steps"].append("Native answer match was explicitly a sample, with no step execution.")
        stage="matching_but_truncated_is_rejected"
        tap(EDITOR,"Simulate truncated output")
        need(locate(EDITOR,lambda n:True if any(x.get("package")==q.PACKAGE and x.get("text")=="Simulate truncated output" and x.get("checked")=="true" for x in n) else None) is True,"truncate_flag_not_set")
        tap(EDITOR,"Check sample")
        need(locate(EDITOR,lambda n:True if qa.own_text(n,"Truncated output cannot pass.") else None) is True,"truncated_match_false_accept")
        result["steps"].append("The same otherwise matching answer was rejected when marked truncated.")
        stage="cancel_preserves_original"
        tap(EDITOR,"Cancel")
        need(locate(WORKFLOW,lambda z:draft_nodes(z,[1,2,3],True),True) is True,"sample_editor_cancel_changed_draft")
        result["steps"].append("Closing sample editor did not change any original draft row.")
        result["status"]="PASS"
    except (ValueError,OSError,subprocess.SubprocessError) as e:
        result.update(status="PARTIAL" if result["steps"] else "BLOCKED",stage=stage,
                      reason=str(e) if isinstance(e,ValueError) and re.fullmatch(r"[a-z0-9_]{1,85}",str(e)) else type(e).__name__)
    return result

if __name__=="__main__":
    parser=argparse.ArgumentParser()
    for k in ("target","apk_dir","out"):parser.add_argument(k,type=Path)
    a=parser.parse_args();t=qa.read_target(a.target)
    need((t["commit"],t["apk_sha256"])==EXACT,"wrong_apk_identity")
    a.out.mkdir(exist_ok=False,parents=True)
    smoke=a.out/"smoke";smoke.mkdir()
    if q.smoke(argparse.Namespace(**qa.bind(t),apk=a.apk_dir/t["apk_name"],out=smoke,
               execute_smoke=True,disposable_offline=True))!=0:raise SystemExit(1)
    receipt=json.loads((smoke/"smoke.json").read_text())
    need(receipt.get("checks",{}).get("installed_apk_sha256")==EXACT[1],"wrong_installed_apk")
    p=probe()
    q.write_json(a.out/"exact-sample-check.json",{**qa.bind(t),**p})
    raise SystemExit(p["status"]!="PASS")
