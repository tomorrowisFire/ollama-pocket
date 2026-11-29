"""Limited local workflow draft/sample check. Does not run a model, network, or workflow steps."""
import subprocess, time, xml.etree.ElementTree as ET
import onhand_qa_session as qa
import onhand_virtual_eval as q

PROMPT="Reply with READY only."
EXAMPLE= "Load example (replace editor)"
FIELD="Sample answer (up to 4000 UTF-16 units)"
EDITOR="Step-by-step editor"

def probe(serial):
    receipt={"status":"BLOCKED","steps":[],"scope":"Exact owned app sample verifier only, no workflow execution or product score"}
    stage="offline_foreground"
    def shell(*a):return q.adb("-s",serial,"shell",*a,timeout=8)
    def need(c,s):
        if not c:raise ValueError(s)
    def seen(f):
        n,_=qa.wait_ui(serial,f,tries=9)
        need(n is not None,"known_ui_not_found")
        return n
    def tap(name):
        n=seen(lambda nodes:qa.only_control(nodes,name) is not None)
        qa.tap(serial,qa.only_control(n,name))
    def locate(title, finder, *, upward_first=False):
        # Confirmation leaves the underlying ScrollView at the example button,
        # below the visual editor. Searching toward the bottom only misses it.
        for direction in (("up","down") if upward_first else ("down","up")):
            prior=None
            for _ in range(9):
                ns=qa.ui_nodes(serial)
                if not qa.own_text(ns,title):break
                value=finder(ns)
                if value is not None:return value
                views=[qa.rect_of(n) for n in ns if n.get("package")==q.PACKAGE
                       and n.get("scrollable")=="true" and n.get("class")=="android.widget.ScrollView"]
                views=[r for r in views if r and r[3]-r[1]>=130]
                if len(views)!=1:break
                signature=tuple((n.get("text"),n.get("content-desc"),n.get("bounds")) for n in ns
                                if n.get("package")==q.PACKAGE)
                if signature==prior:break
                prior=signature
                x1,y1,x2,y2=views[0]; x=x1+(x2-x1)*9//10; h=y2-y1
                high,low=y1+h*2//10,y1+h*8//10
                y0,yend=(high,low) if direction=="up" else (low,high)
                shell("input","swipe",str(x),str(y0),str(x),str(yend),"375")
                time.sleep(.35)
        return None
    def tap_inside(title,name,*,upward_first=False):
        pt=locate(title,lambda ns:qa.only_control(ns,name),upward_first=upward_first)
        need(pt is not None,"known_own_scroll_action_not_visible")
        qa.tap(serial,pt)
    def result_visible(name):
        return locate(EDITOR,lambda ns:True if qa.own_text(ns,name) else None)
    def point_of_field(nodes,want):
        fields=[qa.rect_of(n) for n in nodes if n.get("package")==q.PACKAGE and
                 n.get("class")=="android.widget.EditText" and n.get("enabled")=="true" and n.get("text")==want]
        if len(fields)!=1 or fields[0] is None:return None
        a,b,c,d=fields[0];return ((a+c)//2,(b+d)//2)
    def enter(old,new):
        pt=locate(EDITOR,lambda ns:point_of_field(ns,old),upward_first=(old!=FIELD))
        need(pt is not None,"known_sample_editor_missing")
        qa.tap(serial,pt)
        if old!=FIELD:shell("input","keyevent","KEYCODE_MOVE_END",*(["KEYCODE_DEL"]*len(old)))
        shell("input","text",new)
        seen(lambda ns:point_of_field(ns,new) is not None)
        # Back would dismiss the dialog on guests where a soft keyboard did not open.
        ime=shell("dumpsys","input_method")
        if "mInputShown=true" in ime or "mIsInputViewShown=true" in ime:
            shell("input","keyevent","KEYCODE_BACK")
        tap_inside(EDITOR,"Check sample")
    try:
        need(serial=="emulator-5554" and shell("getprop","ro.kernel.qemu")=="1","not_exact_guest")
        need([shell("settings","get","global",k) for k in ("airplane_mode_on","wifi_on","mobile_data")]==["1","0","0"],"not_offline")
        tags,_=qa.local_inventory(serial);need(not tags,"unexpected_model")
        ns=seen(lambda n:qa.own_text(n,"Test advertisement") or qa.only_control(n,"Chat tools"))
        qa.close_known_startup_dialog(serial,ns)
        tap("Chat tools")
        stage="actual_workbench_local_workflow"
        tap_inside("AI workbench","Automation · Build local workflows and review AI conference reports.")
        n=seen(lambda ns:qa.android_picker_choice(ns,"Automation","Local workflow")[0] is not None)
        qa.tap(serial,qa.android_picker_choice(n,"Automation","Local workflow")[0])
        stage="actual_workflow_panel"
        seen(lambda ns:qa.own_text(ns,"Local workflow"))
        receipt["steps"].append("Actual local workflow panel opened without a model")
        stage="locate_example_action"
        tap_inside("Local workflow",EXAMPLE)
        stage="actual_example_review_modal"
        def example_modal(ns):
            own=[n.get("text","") for n in ns if n.get("package")==q.PACKAGE]
            return qa.own_text(ns,EXAMPLE) and any(PROMPT in x for x in own) and (qa.only_control(ns,"OK") or qa.only_control(ns,"Ok"))
        n=seen(example_modal)
        receipt["steps"].append("Exact sample plan visible in own confirmation")
        qa.tap(serial,qa.only_control(n,"OK") or qa.only_control(n,"Ok"))
        stage="return_to_workflow_and_reviewed_example"
        seen(lambda ns:qa.own_text(ns,"Local workflow"))
        tap_inside("Local workflow",EDITOR,upward_first=True)
        stage="editor_first_fixture_prompt"
        seen(lambda ns:qa.own_text(ns,EDITOR) and point_of_field(ns,PROMPT))
        receipt["steps"].append("Built-in example copied only after explicit confirmation; first prompt correct")
        stage="exact_match_and_mismatch_sample"
        enter(FIELD,"WRONG")
        need(result_visible("Condition did not match.") is True,"expected_mismatch_result_not_observed")
        receipt["steps"].append("Wrong exact-match sample rejected in actual editor")
        enter("WRONG","READY")
        need(result_visible("Condition matched. No step was executed.") is True,"expected_match_result_not_observed")
        receipt["steps"].append("Exact matching synthetic sample accepted without running a workflow step")
        stage="actual_match_with_truncation_is_rejected"
        truncated="Simulate truncated output"
        tap_inside(EDITOR,truncated,upward_first=True)
        checked=locate(EDITOR,lambda ns:True if any(n.get("package")==q.PACKAGE and
           n.get("text")==truncated and n.get("class")=="android.widget.CheckBox" and
           n.get("checked")=="true" for n in ns) else None,upward_first=True)
        need(checked is True,"actual_truncated_option_not_checked")
        tap_inside(EDITOR,"Check sample")
        need(result_visible("Truncated output cannot pass.") is True,"expected_truncation_guard_not_observed")
        step1=locate(EDITOR,lambda ns:True if qa.own_text(ns,"Step 1 of 2") else None,upward_first=True)
        need(step1 is True,"sample_check_did_not_leave_current_step")
        receipt["steps"].append("With truncation checked, the same otherwise exact sample was rejected and editor remained on step 1")
        stage="switch_editor_step_without_sample_carryover"
        tap_inside(EDITOR,"Next step")
        step2_prompt="Return a JSON object with a result field summarizing the prior output."
        second=locate(EDITOR,lambda ns:point_of_field(ns,step2_prompt),upward_first=True)
        need(second is not None,"actual_second_step_known_prompt_not_observed")
        second_sample=locate(EDITOR,lambda ns:point_of_field(ns,FIELD))
        need(second_sample is not None,"sample_not_cleared_for_new_step")
        reset=locate(EDITOR,lambda ns:True if any(n.get("package")==q.PACKAGE and
            n.get("text")==truncated and n.get("class")=="android.widget.CheckBox" and
            n.get("checked")=="false" for n in ns) else None)
        need(reset is True,"truncation_marker_not_reset_for_new_step")
        receipt["steps"].append("Explicit navigation to step 2 opened the correct rule and did not carry over the previous sample or truncation checkbox")
        receipt["status"]="PASS"
    except (ValueError, OSError, subprocess.SubprocessError, ET.ParseError) as exc:
        receipt.update(status="PARTIAL" if receipt["steps"] else "BLOCKED",failure_stage=stage,reason=type(exc).__name__)
        try:
            ns=qa.ui_nodes(serial);own=[n.get("text","") for n in ns if n.get("package")==q.PACKAGE]
            labels={"workbench":"AI workbench","workflow":"Local workflow","example":EXAMPLE,"editor":EDITOR,"first_prompt":PROMPT}
            receipt["observed_labels"]={k:any(v.casefold() in x.casefold() for x in own) for k,v in labels.items()}
            receipt["observed_actions"]={"load_example":qa.only_control(ns,EXAMPLE) is not None,"apply":qa.only_control(ns,"Apply to draft") is not None,
                "confirm_ok":bool(qa.only_control(ns,"OK") or qa.only_control(ns,"Ok"))}
        except (ValueError,OSError,subprocess.SubprocessError,ET.ParseError):pass
    return receipt

if __name__=="__main__":
    import argparse,json
    from pathlib import Path
    p=argparse.ArgumentParser()
    for k in ("target","apk_dir","out"):p.add_argument(k,type=Path)
    a=p.parse_args();t=qa.read_target(a.target)
    if t["commit"]!="b47dbc4c21d74e843e8e35d48963e45212cd1d6d" or t["apk_sha256"]!="46dbd0203e1609237d43a212f19d3de608102449ae52e2c2f1015e3c033a17d6":
        raise ValueError("exact signed r043 target required")
    a.out.mkdir(parents=True,exist_ok=False)
    base=a.out/"smoke";base.mkdir()
    opts=argparse.Namespace(commit=t["commit"],apk_sha256=t["apk_sha256"],apk=a.apk_dir/t["apk_name"],
        out=base,execute_smoke=True,disposable_offline=True)
    if q.smoke(opts)!=0:raise SystemExit(1)
    raw=json.loads((base/"smoke.json").read_text())
    if raw.get("checks",{}).get("installed_apk_sha256")!=t["apk_sha256"]:raise SystemExit(1)
    report=probe("emulator-5554")
    q.write_json(a.out/"workflow-sample.json",{**qa.bind(t),**report})
    raise SystemExit(0 if report["status"]=="PASS" else 1)

