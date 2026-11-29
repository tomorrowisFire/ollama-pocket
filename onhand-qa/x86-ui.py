"""Actual signed APK, same Android guest as separately staged genuine x86 Rllama.
No proof about the APK's built-in ARM process, no user data, no real device.
"""
import argparse, hashlib, json, re, subprocess, sys, time
from pathlib import Path
import xml.etree.ElementTree as ET
import onhand_qa_session as qa
import onhand_virtual_eval as q

MODEL = "onhand-synthetic-stories:latest"
PROMPT = "Once upon a time."
SAMPLE = "OnHand exact attached TXT. Desk count is 17. Synthetic only."

def verify(serial):
    if serial != "emulator-5554":
        raise ValueError("literal disposable emulator required")
    def guest(*a):
        return q.adb("-s",serial,"shell",*a,timeout=8)
    assert guest("getprop","ro.kernel.qemu")=="1"
    assert guest("getprop","ro.product.cpu.abi")=="x86_64"
    assert [guest("settings","get","global",k) for k in ("airplane_mode_on","wifi_on","mobile_data")]==["1","0","0"]

def read_synthetic_preferences(serial,diagnostics):
    # DEBUG APK on the exact disposable offline Android guest only. Never save raw results.
    verify(serial)
    name="shared_prefs/MainActivity.xml"
    cap=200000
    def bounded(*command):
        proc=subprocess.run(["adb","-s",serial,"exec-out","run-as",q.PACKAGE,*command],
                            capture_output=True,check=True,timeout=8)
        if len(proc.stdout)>cap or proc.stderr:raise ValueError("unexpected preferences stream")
        return proc.stdout
    try: raw=bounded("head","-c",str(cap+1),name)
    except (OSError,subprocess.SubprocessError):
        diagnostics["preference_format"]="not_observable"
        return None
    if raw.startswith(b"ABX\x00"):
        diagnostics["preference_format"]="android_binary_xml"
        # Platform converter: output to stdout only, with no in-place flag or application write.
        converted=subprocess.run(["adb","-s",serial,"shell","-T","/system/bin/abx2xml","-","-"],
                                 input=raw,capture_output=True,check=True,timeout=8)
        if len(converted.stdout)>cap or converted.stderr:raise ValueError("unexpected converted preferences stream")
        raw=converted.stdout
    elif raw.lstrip().startswith((b"<?xml",b"<map")):
        diagnostics["preference_format"]="text_xml"
    else:
        diagnostics["preference_format"]="pending_or_non_xml"
        return None
    if b"<!DOCTYPE" in raw.upper() or b"<!ENTITY" in raw.upper():
        raise ValueError("unsupported DTD")
    try:
        doc=ET.fromstring(raw)
    except ET.ParseError:
        diagnostics["preference_parse"]="not_ready"
        return None
    if doc.tag!="map":raise ValueError("unexpected preferences root")
    diagnostics["preference_parse"]="map_ok"
    return doc

def saved_answer(serial,diagnostics):
    root=read_synthetic_preferences(serial,diagnostics)
    if root is None:return None
    matched=[]
    for node in root.iter("string"):
        if not re.fullmatch(r"chat_v4_"+re.escape(MODEL)+r"_[0-9]{1,20}",node.get("name","")):continue
        data=json.loads(node.text)
        if not isinstance(data,list) or len(data)!=2 or not all(isinstance(m,dict) for m in data):continue
        if (data[0].get("role"),data[0].get("content"))!=("user",PROMPT):continue
        if data[1].get("role")!="assistant":continue
        answer=data[1].get("content")
        if isinstance(answer,str) and answer.strip() and len(answer)<=20000:matched.append(answer)
    return matched[0] if len(matched)==1 else None

def begin(serial, out, target, apk_dir):
    receipt={"status":"BLOCKED","steps":[],"scope":"Exact signed app UI with a synthetic same-source x86 QA daemon, not app-owned ARM native validation",**qa.bind(target)}
    stage="verified_offline_engine"
    try:
        verify(serial)
        tags,state=qa.local_inventory(serial)
        if tags!={MODEL}:raise ValueError("exact singleton synthetic native backend inventory not observed")
        stage="install_exact_signed_app"
        member=apk_dir/target["apk_name"]
        smoke=out/"smoke";smoke.mkdir()
        args=argparse.Namespace(commit=target["commit"],apk_sha256=target["apk_sha256"],apk=member,
          out=smoke,execute_smoke=True,disposable_offline=True)
        if q.smoke(args)!=0:raise ValueError("exact original app identity/launch smoke failed")
        runtime=json.loads((smoke/"smoke.json").read_text())
        if runtime.get("checks",{}).get("installed_apk_sha256")!=target["apk_sha256"]:raise ValueError("exact guest installed hash missing")
        receipt["steps"].append("signed APK installed and launched in verified offline Android")
        stage="actual_local_model_header"
        verify(serial)
        tags,diagnostic=qa.local_inventory(serial)
        receipt["post_install_loopback"]={"exact_inventory":tags=={MODEL},"status":diagnostic}
        if tags!={MODEL}:raise ValueError("verified loopback no longer available after installation")
        first,why=qa.wait_ui(serial,lambda ns:qa.only_control(ns,"Open chat history and menu") is not None or
            qa.own_text(ns,"Test advertisement"),tries=8)
        if first is None:raise ValueError("verified home or known exact test dialog missing")
        receipt["sample_debug_dialog_closed"]=qa.close_known_startup_dialog(serial,first)
        def model_header(ns):
            return any(n.get("package")==q.PACKAGE and
                (n.get("text")==MODEL or n.get("content-desc","").startswith(MODEL+" · ")) for n in ns)
        def home_ready(ns):
            return model_header(ns) and qa.composer(ns) is not None
        home,why=qa.wait_ui(serial,home_ready,tries=5)
        if home is None:
            stage="actual_manual_refresh"
            before,why=qa.wait_ui(serial,lambda ns:qa.composer(ns) is not None and
                any(n.get("package")==q.PACKAGE and n.get("content-desc","").startswith("Models · ") for n in ns),tries=5)
            receipt["discovery_initial"]={"chat_no_model_visible":before is not None,"condition":why}
            if before is None:raise ValueError("expected local chat view not visible")
            header=next((qa.rect_of(n) for n in before if n.get("package")==q.PACKAGE and
                n.get("content-desc","").startswith("Models · ") and n.get("clickable")=="true"),None)
            if header is None:raise ValueError("exact local model setup action missing")
            qa.tap(serial,((header[0]+header[2])//2,(header[1]+header[3])//2))
            models,why=qa.wait_ui(serial,lambda ns:qa.own_text(ns,"Models") and qa.only_control(ns,"Refresh") is not None,tries=7)
            receipt["models_refresh"]={"exact_control":models is not None,"condition":why}
            if models is None:raise ValueError("actual Models refresh unavailable")
            qa.tap(serial,qa.only_control(models,"Refresh"))
            models,why=qa.wait_ui(serial,lambda ns:any(n.get("package")==q.PACKAGE and
              (MODEL in n.get("text","") or MODEL in n.get("content-desc","")) for n in ns),tries=6)
            receipt["models_refresh"]["tag_visible"]=models is not None
            if models is None:raise ValueError("guest loopback had the tag but app Models did not expose it after refresh")
            home_link=qa.only_control(models,qa.APP_HOME)
            if home_link is None:raise ValueError("exact Home action missing")
            qa.tap(serial,home_link)
            home,why=qa.wait_ui(serial,home_ready,tries=7)
            receipt["models_refresh"]["chat_tag"]=home is not None
        if home is None:raise ValueError("same-source synthetic model not shown in actual app")
        receipt["steps"].append("app discovers and selects the sole local synthetic model")
        stage="actual_ui_send"
        qa.tap(serial,qa.composer(home))
        q.adb("-s",serial,"shell","input","text","Once%supon%sa%stime.")
        typed,_=qa.wait_ui(serial,lambda ns:qa.composer(ns,PROMPT) is not None and qa.only_control(ns,"Send") is not None)
        if typed is None:raise ValueError("actual compose or send control missing")
        qa.tap(serial,qa.only_control(typed,"Send"))
        receipt["steps"].append("typed exact synthetic prompt and actuated actual Send control")
        observations=receipt["storage_observations"]={}
        stage="actual_saved_response"
        deadline=time.monotonic()+95
        answer=None
        while time.monotonic()<deadline:
            answer=saved_answer(serial,observations)
            if answer:break
            time.sleep(2)
        if not answer:raise ValueError("app did not persist a genuine local reply")
        receipt["response"]={"chars":len(answer),"sha256":hashlib.sha256(answer.encode()).hexdigest()}
        token=answer.strip()[:28]
        if not token or token in PROMPT:raise ValueError("reply witness not distinguishable from typed prompt")
        def visible_reply(ns):
            return any(n.get("package")==q.PACKAGE and token in n.get("text","") for n in ns)
        shown,_=qa.wait_ui(serial,visible_reply)
        if shown is None:raise ValueError("saved answer not observed in app display")
        receipt["steps"].append("actual in-app Send produces nonblank model reply, visibly displayed and persisted")
        stage="cold_app_restore"
        q.adb("-s",serial,"shell","am","force-stop",q.PACKAGE)
        if q.launch_explicit(serial)["status"]!="PASS":raise ValueError("cold relaunch failed")
        again,_=qa.wait_ui(serial,visible_reply,tries=8)
        if again is None or saved_answer(serial,observations)!=answer:raise ValueError("local response not retained after cold start")
        receipt["steps"].append("same reply retained in app UI and local storage after actual restart")
        receipt["status"]="PASS"
    except (AssertionError,OSError,ValueError,ET.ParseError,KeyError,TypeError,subprocess.SubprocessError) as exc:
        receipt.update(status="PARTIAL" if receipt["steps"] else "BLOCKED",failure_stage=stage,reason=type(exc).__name__)
    (out/"app-ui-receipt.json").write_text(json.dumps(receipt,indent=2)+"\n")
    if receipt["status"]!="PASS":
        raise SystemExit(1)

if __name__=="__main__":
    assert len(sys.argv)==4
    target=qa.read_target(Path(sys.argv[1]))
    out=Path(sys.argv[3]);out.mkdir(exist_ok=False)
    begin("emulator-5554",out,target,Path(sys.argv[2]))
