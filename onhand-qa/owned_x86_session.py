"""Actual in-app engine lifetime witness for exact emulator-only CPU ABI derivative."""
import argparse,json,re,time,subprocess,hashlib,xml.etree.ElementTree as ET
from pathlib import Path
import onhand_virtual_eval as q
import onhand_qa_session as qa

def need(c,msg):
    if not c:raise ValueError(msg)

SYNTHETIC_FRAGMENT = qa.SYNTHETIC_TEXT
ORIGINAL_SIGNED = "46dbd0203e1609237d43a212f19d3de608102449ae52e2c2f1015e3c033a17d6"
def completed_visible_answer(nodes):
    """Read only the actual own-package completed assistant bubble, never raw prefs."""
    own=[n for n in nodes if n.get("package")==q.PACKAGE]
    parent={child:node for node in own for child in node if child.tag=="node"}
    markers=[n for n in own if n.get("content-desc")=="Regenerate" and n.get("enabled")=="true"]
    if len(markers)!=1 or qa.composer(own) is None:return None
    actions={"Regenerate","Read aloud","Copy answer"}
    def label(n):
        return n.get("content-desc") or n.get("text","")
    cur=markers[0]
    for _ in range(5):
        cur=parent.get(cur)
        if cur is None:break
        items=[n for n in cur.iter("node") if n.get("package")==q.PACKAGE]
        if any(n.get("content-desc")=="Edit question" for n in items):break
        if not actions.issubset({label(n) for n in items}):continue
        lines=[]
        for item in items:
            if item.get("package")!=q.PACKAGE or item.get("class")!="android.widget.TextView":continue
            text=item.get("text","").strip()
            if text.startswith("OnHand AI\n"):text=text.split("\n",1)[1].strip()
            if text not in ("","OnHand AI","Generating…") and text not in actions:lines.append(text)
        combined="\n".join(lines)
        if combined and combined!=SYNTHETIC_FRAGMENT and 0<len(combined)<=20000:
            return {"sha256":hashlib.sha256(combined.encode()).hexdigest(),"visible_chars":len(combined)}
    return None


def actual_owned_answer(serial, only_tag, verify_offline, receipt):
    def seen(f, reason, tries=9):
        nodes,_=qa.wait_ui(serial,f,tries=tries)
        need(nodes is not None,reason)
        return nodes
    def selected(ns):
        return any(n.get("package")==q.PACKAGE and (n.get("text")==only_tag or n.get("content-desc","").startswith(only_tag+" · ")) for n in ns)
    def staged(ns):
        records=[n for n in ns if n.get("package")==q.PACKAGE and n.get("class")=="android.widget.EditText" and SYNTHETIC_FRAGMENT in n.get("text","")]
        return len(records)==1
    verify_offline()
    home=seen(lambda ns:selected(ns) and staged(ns) and qa.only_control(ns,"Send") is not None,"exact reviewed file, active imported model or Send absent")
    receipt["reviewed_file_in_actual_input"]=True
    qa.tap(serial,qa.only_control(home,"Send"))
    reply=seen(lambda ns:selected(ns) and completed_visible_answer(ns) is not None and not staged(ns),"actual completed assistant answer not observed",tries=19)
    witness=completed_visible_answer(reply)
    receipt["visible_reply"]=witness
    verify_offline()
    q.adb("-s",serial,"shell","am","force-stop",q.PACKAGE)
    need(q.launch_explicit(serial)["status"]=="PASS","cold launch failed")
    cold=seen(lambda ns:selected(ns) and completed_visible_answer(ns)==witness and not staged(ns),"actual cold view did not reproduce answer digest",tries=12)
    receipt["after_cold"]=completed_visible_answer(cold)
    verify_offline()
    receipt["status"]="PASS"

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
                   "actual completed assistant answer not observed":"assistant_completion",
                   "cold launch failed":"cold_launch",
                   "actual cold view did not reproduce answer digest":"cold_answer",
                   "offline no longer verified":"offline_lock"}
            rec["actual_response"]["failure_at"]=steps.get(str(e),"other_bounded_precondition")
            raise
        rec["status"]="PASS"
    except (ValueError,OSError,AssertionError,subprocess.SubprocessError,KeyError,ET.ParseError) as e:
        rec.update(status="PARTIAL" if rec["steps"] else "BLOCKED",failure_stage=stage,reason=type(e).__name__)
    (out/"owned-engine.json").write_text(json.dumps(rec,indent=2)+"\n")
    return 0 if rec["status"]=="PASS" else 1
if __name__=="__main__":raise SystemExit(main())
