#!/usr/bin/env python3
"""Provisioning companion for the isolated QA workflow.

Uses an exact successful public build, never the QA source tree as app identity.
Review packets are requests, not completed independent evaluations.
"""
import argparse
import json
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

import onhand_virtual_eval as q

TASKS = {
    "A": "Complete three local turns, edit/retry, cancel and recover; verify saved turns and draft.",
    "B": "Analyze synthetic TXT, Office, PDF/OCR and ZIP files with known ground truth; verify range and omissions.",
    "C": "Generate and copy code, verify outputs in an isolated fixture harness; identify unexecuted code honestly.",
    "D": "Run a reviewed ten-step workflow; exercise pause, bounded retry, cancel and recovery.",
    "E": "Test approved synthetic provider calls and authorization/stream/error paths; without test endpoint or credentials mark NOT_RUN.",
    "F": "Run synthetic speech/recognition/playback and cancellation; report actual language and timing evidence or NOT_RUN.",
    "G": "Use an authorized small synthetic local model; verify inference, model selection and cancellation; no physical GPU/RPC claims.",
    "H": "Inspect phone/tablet layout, landscape, IME, focus and visible controls using actual screenshots and UI interaction.",
    "I": "Exercise KO/EN/JA/zh-Hans/zh-Hant screens and error messages; record actual clipping and translation evidence.",
    "J": "Inspect isolated recovery, permissions, offline behavior and approved data flows; no production credentials or personal data."
}

def run(*args, timeout=90):
    return subprocess.run(args, check=True, capture_output=True, text=True, timeout=timeout).stdout

def read_target(path):
    data = json.loads(path.read_text(encoding="utf-8"))
    if (data.get("schema") != 1 or not q.match(data.get("commit"),40)
            or not q.match(data.get("apk_sha256"),64)
            or type(data.get("run_id")) is not int or data["run_id"] < 1
            or type(data.get("artifact_id")) is not int or data["artifact_id"] < 1
            or not re.fullmatch(r"[A-Za-z0-9_.-]+\.apk",data.get("apk_name",""))
            or not re.fullmatch(r"[A-Za-z0-9_.-]+",data.get("artifact_name",""))):
        raise ValueError("Invalid immutable build target")
    return data

def acquire(t, repo, out):
    if repo != "tomorrowisFire/ollama-pocket":
        raise ValueError("Wrong source repository")
    meta = json.loads(run("gh","api",f"repos/{repo}/actions/artifacts/{t['artifact_id']}"))
    workflow = meta.get("workflow_run",{})
    if (meta.get("id") != t["artifact_id"] or meta.get("name") != t["artifact_name"]
            or meta.get("expired") is not False or workflow.get("id") != t["run_id"]
            or workflow.get("head_sha") != t["commit"]):
        raise ValueError("Artifact identity mismatch")
    receipt = json.loads(run("gh","api",f"repos/{repo}/actions/runs/{t['run_id']}"))
    if receipt.get("head_sha") != t["commit"] or receipt.get("conclusion") != "success":
        raise ValueError("Build not verified")
    out.mkdir(parents=True,exist_ok=False)
    run("gh","run","download",str(t["run_id"]),"--repo",repo,"--name",t["artifact_name"],
        "--dir",str(out),timeout=240)
    apk = out/t["apk_name"]
    if not apk.is_file() or q.sha256(apk) != t["apk_sha256"]:
        raise ValueError("Exact APK digest mismatch")
    print("Exact public APK verified:", t["commit"],t["apk_sha256"])

def bind(t):
    return {k:t[k] for k in ("commit","apk_sha256")}

def evidence(path, root):
    return {"path":str(path.relative_to(root)),"sha256":q.sha256(path)}

def capture_ui(serial, out):
    """Collect observations, not a screenshot quality verdict."""
    observations = []
    for name, width, height, dpi in (("phone",1080,2160,440),("tablet",1600,2560,320),
                                    ("landscape",2160,1080,320)):
        try:
            q.adb("-s",serial,"shell","wm","size",f"{width}x{height}")
            q.adb("-s",serial,"shell","wm","density",str(dpi))
            launch=q.launch_explicit(serial)
            if launch["status"] != "PASS":
                raise ValueError("Profile launcher was not confirmed")
            size=q.adb("-s",serial,"shell","wm","size")
            density=q.adb("-s",serial,"shell","wm","density")
            if f"Override size: {width}x{height}" not in size.splitlines() or f"Override density: {dpi}" not in density.splitlines():
                raise ValueError("Profile override was not confirmed")
            time.sleep(0.8)
            image=q.adb("-s",serial,"exec-out","screencap","-p",binary=True)
            if not image.startswith(b"\x89PNG\r\n\x1a\n") or len(image)>20*1024*1024:
                raise ValueError("Screenshot unavailable")
            path=out/f"{name}.png"
            with path.open("xb") as f:
                f.write(image)
            # The screenshot may be blank if Android enforces secure-window policy.
            # Never disable FLAG_SECURE or assign a visual PASS from process liveness.
            observations.append({"profile":name,"requested_pixels":[width,height],
                                 "requested_density":dpi,"activity_manager":launch,
                                 "process_present":bool(q.adb("-s",serial,"shell","pidof",q.PACKAGE)),
                                 "screenshot":evidence(path,out),"visual_assessment":"NOT_RUN",
                                 "profile_override_verified":True,
                                 "image_distinct": all(old.get("screenshot",{}).get("sha256") != q.sha256(path)
                                                       for old in observations)})
        except (OSError,ValueError,subprocess.SubprocessError) as exc:
            observations.append({"profile":name,"status":"BLOCKED","reason":type(exc).__name__})
    try:
        q.adb("-s",serial,"shell","wm","size","reset")
        q.adb("-s",serial,"shell","wm","density","reset")
    except (OSError,subprocess.SubprocessError):
        pass
    return observations

def ui_nodes(serial):
    # Foreground offline app only. Do not export complete XML trees or arbitrary visible text.
    remote = "/data/local/tmp/onhand-virtual-ui.xml"
    q.adb("-s",serial,"shell","uiautomator","dump",remote,timeout=20)
    try:
        data=q.adb("-s",serial,"exec-out","cat",remote,binary=True,timeout=12)
        if len(data)>512*1024 or b"<!DOCTYPE" in data or b"<!ENTITY" in data:
            raise ValueError("UI tree limit")
        return list(ET.fromstring(data).iter("node"))
    finally:
        q.adb("-s",serial,"shell","rm","-f",remote)

def only_control(nodes, description):
    matches=[n for n in nodes if n.get("package")==q.PACKAGE and
             description in (n.get("text"),n.get("content-desc")) and
             n.get("enabled")=="true" and n.get("clickable")=="true"]
    if len(matches)!=1:
        return None
    rect=re.fullmatch(r"\[(\d{1,5}),(\d{1,5})\]\[(\d{1,5}),(\d{1,5})\]",matches[0].get("bounds",""))
    if not rect:
        return None
    x1,y1,x2,y2=map(int,rect.groups())
    return ((x1+x2)//2,(y1+y2)//2) if x1<x2 and y1<y2 else None

def close_known_startup_dialog(serial, nodes):
    app = [n for n in nodes if n.get("package") == q.PACKAGE]
    # Normal debug first-run dialog. Do not change settings or suppress ads.
    if not any(n.get("text") == "Test advertisement" for n in app):
        return False
    point = only_control(app, "CLOSE") or only_control(app, "Close")
    if point is None:
        return False
    q.adb("-s",serial,"shell","input","tap",str(point[0]),str(point[1]))
    return True

def wait_ui(serial, predicate, tries=5):
    last_error=None
    for attempt in range(tries):
        try:
            nodes=ui_nodes(serial)
            if predicate(nodes):
                return nodes,None
            last_error="control_or_app_not_visible"
        except (OSError, ValueError, subprocess.SubprocessError, ET.ParseError) as e:
            last_error=type(e).__name__
        if attempt + 1 < tries:
            time.sleep(0.65)
    return None,last_error

def functional_seed(serial):
    steps=[]
    stage="home_census"
    def failed(reason):
        return {"status":"PARTIAL" if steps else "BLOCKED","failure_stage":stage,
                "reason":reason,"steps":steps}
    def actual_home(nodes):
        return (only_control(nodes, "Open chat history and menu") is not None or
                any(n.get("package")==q.PACKAGE and n.get("text")=="Test advertisement" for n in nodes))
    try:
        initial,reason=wait_ui(serial,actual_home)
        if initial is None:
            return failed(reason)
        steps.append({"case":"home or known debug dialog exposes own-package controls","status":"PASS"})
        stage="dismiss_known_debug_dialog"
        if close_known_startup_dialog(serial,initial):
            initial,reason=wait_ui(serial,lambda nodes:only_control(nodes,"Open chat history and menu") is not None)
            if initial is None:
                return failed(reason)
            steps.append({"case":"closed actual test advertisement with its own Close button","status":"PASS"})
        stage="open_drawer"
        menu=only_control(initial,"Open chat history and menu")
        if menu is None:
            return failed("unique_home_menu_not_visible")
        q.adb("-s",serial,"shell","input","tap",str(menu[0]),str(menu[1]))
        stage="drawer_settings"
        screen,reason=wait_ui(serial,lambda nodes:only_control(nodes,"Settings") is not None)
        if screen is None:
            return failed(reason)
        settings=only_control(screen,"Settings")
        steps.append({"case":"actual tap opens menu and exposes Settings","status":"PASS"})
        stage="read_settings"
        q.adb("-s",serial,"shell","input","tap",str(settings[0]),str(settings[1]))
        def heading(nodes):
            return any(n.get("package")==q.PACKAGE and n.get("text") in
                       ("App language","Customize the interface and inference.") for n in nodes)
        final,reason=wait_ui(serial,heading)
        if final is None:
            return failed(reason)
        steps.append({"case":"actual tap opens settings and exposes a settings heading","status":"PASS"})
        return {"status":"PARTIAL","steps":steps,
                "scope":"Only actual H/I navigation subcases; no feature score or full coverage."}
    except (OSError, ValueError, subprocess.SubprocessError, ET.ParseError) as e:
        return failed(type(e).__name__)

def execute(t, apk_dir, out):
    out.mkdir(parents=True,exist_ok=False)
    smoke_dir=out/"smoke"
    smoke_dir.mkdir()
    args=argparse.Namespace(commit=t["commit"],apk_sha256=t["apk_sha256"],
                            apk=apk_dir/t["apk_name"],out=smoke_dir,
                            execute_smoke=True,disposable_offline=True)
    code=q.smoke(args)
    smoke_path=smoke_dir/"smoke.json"
    smoke=json.loads(smoke_path.read_text(encoding="utf-8"))
    ev=[evidence(smoke_path,out)]
    screenshot=smoke_dir/"launch.png"
    if screenshot.is_file():
        ev.append(evidence(screenshot,out))
    observations=[]
    functional={"status":"NOT_RUN","steps":[]}
    if code==0 and smoke.get("status")=="PASS":
        devices=[line.split()[0] for line in q.adb("devices").splitlines()[1:]
                 if len(line.split())>=2 and line.split()[1]=="device"]
        if len(devices)==1 and re.fullmatch(r"emulator-[0-9]+",devices[0]):
            functional=functional_seed(devices[0])
            observations=capture_ui(devices[0],out)
    q.write_json(out/"functional-seed.json",{**bind(t),**functional})
    q.write_json(out/"ui-observations.json",{"scope":"Automated screen capture only; not independent visual evaluation","observations":observations})
    identity=bind(t)
    reviews={}
    packet_dir=out/"review-packets"
    packet_dir.mkdir()
    for rid,domain in q.DOMAINS.items():
        # No scores, target threshold or other reviewer output in a review packet.
        q.write_json(packet_dir/f"{rid}.json",{**identity,"reviewer":rid,"domain":domain,
            "rubric":q.RUBRIC,"scenario":TASKS[rid],"evidence_inputs":ev,
            "ui_observations":"ui-observations.json","required":"Independent executed task observations; untested criteria null/NOT_RUN",
            "review_status":"NOT_RUN","note":"This packet is not a review or an agent execution."})
        reviews[rid]={**identity,"domain":domain,"status":"NOT_RUN","mode":"UNAVAILABLE",
                      "environment":"ANDROID_EMULATOR","coverage":"NONE","session_id":None,
                      "scores":None,"evidence":[],"defects":[]}
    manifest={"schema":1,**identity,"smoke":{**identity,"status":smoke["status"],
        "environment":"ANDROID_EMULATOR","evidence":ev},"reviews":reviews,"defect_register":{}}
    q.write_json(out/"manifest.json",manifest)
    q.write_json(out/"gate.json",q.gate(manifest,out))
    print("Review packets prepared:",len(reviews),"independent reviews executed: 0")
    return code

def main():
    parser=argparse.ArgumentParser()
    sub=parser.add_subparsers(dest="command",required=True)
    a=sub.add_parser("acquire")
    a.add_argument("--target",type=Path,required=True)
    a.add_argument("--repo",required=True)
    a.add_argument("--out",type=Path,required=True)
    b=sub.add_parser("execute")
    b.add_argument("--target",type=Path,required=True)
    b.add_argument("--apk-dir",type=Path,required=True)
    b.add_argument("--out",type=Path,required=True)
    args=parser.parse_args()
    t=read_target(args.target)
    if args.command=="acquire":
        acquire(t,args.repo,args.out)
        return 0
    return execute(t,args.apk_dir,args.out)

if __name__=="__main__":
    raise SystemExit(main())
