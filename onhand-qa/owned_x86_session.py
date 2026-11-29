"""Actual in-app engine lifetime witness for exact emulator-only CPU ABI derivative."""
import argparse,json,re,time,subprocess,hashlib
from pathlib import Path
import onhand_virtual_eval as q
import onhand_qa_session as qa

def need(c,msg):
    if not c:raise ValueError(msg)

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
        rec["status"]="PASS" if rec["model_and_doc"].get("status")=="PASS" else "PARTIAL"
    except (ValueError,OSError,AssertionError,subprocess.SubprocessError,KeyError) as e:
        rec.update(status="PARTIAL" if rec["steps"] else "BLOCKED",failure_stage=stage,reason=type(e).__name__)
    (out/"owned-engine.json").write_text(json.dumps(rec,indent=2)+"\n")
    return 0 if rec["status"]=="PASS" else 1
if __name__=="__main__":raise SystemExit(main())
