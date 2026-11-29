"""Limited local workflow draft/sample check. Does not run a model, network, or workflow steps."""
import subprocess, xml.etree.ElementTree as ET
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
    def tap_inside(title,name):
        def point(ns):
            return qa.only_control(ns,name) if qa.own_text(ns,title) else None
        _,p=qa.scroll_to_own(serial,name,max_swipes=6,matcher=point)
        need(p is not None,"known_own_scroll_action_not_visible")
        qa.tap(serial,p)
    def point_of_field(nodes,want):
        fields=[qa.rect_of(n) for n in nodes if n.get("package")==q.PACKAGE and
                 n.get("class")=="android.widget.EditText" and n.get("enabled")=="true" and n.get("text")==want]
        if len(fields)!=1 or fields[0] is None:return None
        a,b,c,d=fields[0];return ((a+c)//2,(b+d)//2)
    def enter(old,new):
        _,pt=qa.scroll_to_own(serial,FIELD,max_swipes=6,matcher=lambda ns:point_of_field(ns,old) if qa.own_text(ns,EDITOR) else None)
        need(pt is not None,"known_sample_editor_missing")
        qa.tap(serial,pt)
        if old!=FIELD:shell("input","keyevent","KEYCODE_MOVE_END",*(["KEYCODE_DEL"]*len(old)))
        shell("input","text",new)
        seen(lambda ns:point_of_field(ns,new) is not None)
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
        tap_inside("Local workflow",EDITOR)
        stage="editor_first_fixture_prompt"
        seen(lambda ns:qa.own_text(ns,EDITOR) and point_of_field(ns,PROMPT))
        receipt["steps"].append("Built-in example copied only after explicit confirmation; first prompt correct")
        stage="exact_match_and_mismatch_sample"
        enter(FIELD,"WRONG")
        seen(lambda ns:qa.own_text(ns,"Condition did not match."))
        receipt["steps"].append("Wrong exact-match sample rejected in actual editor")
        enter("WRONG","READY")
        seen(lambda ns:qa.own_text(ns,"Condition matched. No step was executed."))
        receipt["steps"].append("Exact matching synthetic sample accepted without running a workflow step")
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
