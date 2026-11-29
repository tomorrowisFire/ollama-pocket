"""Exact application editor capacity only; no guest model, workflow execution, API or paid surfaces."""
import argparse,json,re,shlex,time,subprocess
from pathlib import Path
import onhand_qa_session as qa
import onhand_virtual_eval as q

SER="emulator-5554"
EXPECTED_SOURCE = "eba7fc037cd8f7627565748ac71f10f5e468ff30"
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

def field(nodes,text):
    match=[qa.rect_of(n) for n in nodes if n.get("package")==q.PACKAGE and n.get("class")=="android.widget.EditText" and
           n.get("enabled")=="true" and n.get("text")==text]
    if len(match)!=1 or match[0] is None:return None
    x1,y1,x2,y2=match[0];return ((x1+x2)//2,(y1+y2)//2)

def hide_keyboard():
    state=shell("dumpsys","input_method")
    if "mInputShown=true" in state or "mIsInputViewShown=true" in state:
        shell("input","keyevent","KEYCODE_BACK")


def probe():
    result={"status":"BLOCKED","steps":[],"scope":"Offline 10/11 local workflow editor capacity; no workflow or AI executed."}
    stage="safe_disposable_device"
    def seen(f,why):
        n,_=qa.wait_ui(SER,f,tries=10)
        need(n is not None,why)
        return n
    def locate(title,f,up_first=False):
        for up in (up_first,not up_first):
            last=None
            for _ in range(9):
                n=qa.ui_nodes(SER)
                if not qa.own_text(n,title):break
                a=f(n)
                if a is not None:return a
                vs=[qa.rect_of(x) for x in n if x.get("package")==q.PACKAGE and x.get("scrollable")=="true" and
                    x.get("class")=="android.widget.ScrollView"]
                rs=[x for x in vs if x and x[3]-x[1]>=130]
                if len(rs)!=1:break
                key=tuple((x.get("text"),x.get("content-desc"),x.get("bounds")) for x in n if x.get("package")==q.PACKAGE)
                if key==last:break
                last=key
                x1,y1,x2,y2=rs[0];x=x1+(x2-x1)*9//10;h=y2-y1
                t,b=y1+h*2//10,y1+h*8//10
                start,end=(t,b) if up else (b,t)
                shell("input","swipe",str(x),str(start),str(x),str(end),"350")
                time.sleep(.4)
        return None
    def tap(title,label,up=False):
        pt=locate(title,lambda n:qa.only_control(n,label),up)
        need(pt is not None,"own_action_missing")
        qa.tap(SER,pt)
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
        stage="ten_exact_synthetic_rows"
        p=locate(WORKFLOW,lambda z:field(z,FIELD),True)
        need(p is not None,"blank_plan_field_missing")
        qa.tap(SER,p)
        shell(synthetic_input_command(1,10),timeout=32)
        seen(lambda z:field(z,exact_plan(10)) is not None,"ten_exact_raw_rows_not_typed")
        hide_keyboard()
        tap(WORKFLOW,EDITOR,True)
        seen(lambda z:qa.own_text(z,EDITOR) and qa.own_text(z,"Step 1 of 10") and field(z,"QAstep01"),"exact_step_one_absent")
        result["steps"].append("The real editor accepted all ten synthetic rows and displayed Step 1 of 10.")
        stage="step_ten_and_add_disabled"
        for i in range(2,11):
            tap(EDITOR,"Next step")
            need(locate(EDITOR,lambda z:True if qa.own_text(z,f"Step {i} of 10") and field(z,f"QAstep{i:02d}") else None,True),"known_step_order_missing")
        def add_disabled(nodes):
            buttons=[x for x in nodes if x.get("package")==q.PACKAGE and
                     x.get("text")=="Add step after this" and qa.rect_of(x)]
            return True if len(buttons)==1 and buttons[0].get("enabled")=="false" else None
        need(locate(EDITOR,add_disabled) is True,"add_not_disabled_at_cap")
        result["steps"].append("Steps 2–10 retained exact order; Add step was disabled at ten.")
        stage="raw_eleventh_rejected_by_editor"
        shell("input","keyevent","KEYCODE_BACK")
        seen(lambda z:qa.own_text(z,WORKFLOW),"back_to_plan_missing")
        p=locate(WORKFLOW,lambda z:field(z,exact_plan(10)),True)
        need(p is not None,"ten_raw_rows_changed_on_exit")
        qa.tap(SER,p)
        shell("input","keycombination","KEYCODE_CTRL_LEFT","KEYCODE_MOVE_END")
        shell(synthetic_input_command(11,11,initial_newline=True))
        seen(lambda z:field(z,exact_plan(11)) is not None,"eleventh_exact_raw_row_not_typed")
        hide_keyboard()
        tap(WORKFLOW,EDITOR,True)
        proof={"editor":False,"scope_correct":False,"raw_kept":False,"exact_explanation":False}
        def known(z):
            proof["editor"]|=qa.own_text(z,EDITOR) and not qa.own_text(z,WORKFLOW)
            proof["scope_correct"]|=qa.own_text(z,WORKFLOW)
            proof["raw_kept"]|=field(z,exact_plan(11)) is not None
            proof["exact_explanation"]|=qa.own_text(z,"Invalid plan or changed saved plan. Enter 1–10 lines of prompt | verifier.")
            return proof["editor"] or (proof["raw_kept"] and proof["exact_explanation"])
        qa.wait_ui(SER,known,tries=8)
        result["eleven"]=proof
        need(not proof["editor"] and proof["raw_kept"] and proof["scope_correct"],"eleven_raw_plan_outcome_not_proven")
        result["steps"].append("Eleven raw rows to the real editor remained unaccepted and were not changed in the original field.")
        stage="own_persistent_notice"
        msg="Invalid plan or changed saved plan. Enter 1–10 lines of prompt | verifier."
        def own_inline(z):
            return qa.own_text(z,WORKFLOW) and any(a.get("package")==q.PACKAGE and
                a.get("class")=="android.widget.TextView" and a.get("text")==msg and qa.rect_of(a) for a in z)
        seen(own_inline,"own_notice_not_observed")
        time.sleep(5)
        seen(own_inline,"own_notice_not_persistent")
        result["steps"].append("The same app-owned validation notice remained visibly attached to the workflow pane after five seconds.")
        stage="correction_clears_notice"
        p=locate(WORKFLOW,lambda z:field(z,exact_plan(11)),True)
        need(p is not None,"original_eleven_draft_missing_before_correction")
        qa.tap(SER,p)
        shell("input","keycombination","KEYCODE_CTRL_LEFT","KEYCODE_MOVE_END")
        shell("input","keyevent",*(["KEYCODE_DEL"]*(len(row(11))+1)))
        seen(lambda z:field(z,exact_plan(10)) is not None,"exact_correction_not_applied")
        hide_keyboard()
        locate(WORKFLOW,lambda z:qa.only_control(z,EDITOR),True)
        seen(lambda z:qa.own_text(z,WORKFLOW) and qa.only_control(z,EDITOR) and not own_inline(z),"stale_notice_not_cleared")
        tap(WORKFLOW,EDITOR,True)
        seen(lambda z:qa.own_text(z,EDITOR) and qa.own_text(z,"Step 1 of 10") and field(z,"QAstep01"),"corrected_plan_not_reopened")
        result["steps"].append("Removing only row eleven cleared the notice and reopened the exact ten-step plan.")
        result["status"]="PASS"
    except (ValueError,OSError,subprocess.SubprocessError) as e:
        result.update(status="PARTIAL" if result["steps"] else "BLOCKED",stage=stage,
                      reason=str(e) if isinstance(e,ValueError) and re.fullmatch(r"[a-z0-9_]{1,85}",str(e)) else type(e).__name__)
    return result

if __name__=="__main__":
    parser=argparse.ArgumentParser()
    for k in ("target","apk_dir","out"):parser.add_argument(k,type=Path)
    a=parser.parse_args();t=qa.read_target(a.target)
    need(t["commit"]==EXPECTED_SOURCE,"wrong_apk_identity")
    a.out.mkdir(exist_ok=False,parents=True)
    smoke=a.out/"smoke";smoke.mkdir()
    if q.smoke(argparse.Namespace(**qa.bind(t),apk=a.apk_dir/t["apk_name"],out=smoke,
               execute_smoke=True,disposable_offline=True))!=0:raise SystemExit(1)
    receipt=json.loads((smoke/"smoke.json").read_text())
    need(receipt.get("checks",{}).get("installed_apk_sha256")==t["apk_sha256"],"wrong_installed_apk")
    p=probe()
    q.write_json(a.out/"editor-boundary.json",{**qa.bind(t),**p})
    raise SystemExit(p["status"]!="PASS")
