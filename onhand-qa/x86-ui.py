"""Actual signed APK, same Android guest as separately staged genuine x86 Rllama.
No proof about the APK's built-in ARM process, no user data, no real device.
"""
import argparse, hashlib, http.client, json, re, subprocess, sys, time
from pathlib import Path
import xml.etree.ElementTree as ET
import onhand_qa_session as qa
import onhand_virtual_eval as q
from stale_preview_probe import verify_stale_preview
from ocr_preview_probe import verify_ocr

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
        items=list(cur.iter("node"))
        if any(n.get("content-desc")=="Edit question" or n.get("text")==PROMPT for n in items):break
        if not actions.issubset({label(n) for n in items}):continue
        lines=[]
        for item in items:
            if item.get("package")!=q.PACKAGE or item.get("class")!="android.widget.TextView":continue
            text=item.get("text","").strip()
            if text.startswith("OnHand AI\n"):text=text.split("\n",1)[1].strip()
            if text not in ("","OnHand AI","Generating…") and text not in actions:lines.append(text)
        combined="\n".join(lines)
        if combined and combined!=PROMPT and 0<len(combined)<=20000:
            return {"sha256":hashlib.sha256(combined.encode()).hexdigest(),"visible_chars":len(combined)}
    return None

def bounded_chat_control(serial):
    """Independent /api/chat control on the exact same disposable x86 local daemon."""
    verify(serial)
    tags,_=qa.local_inventory(serial)
    if tags!={MODEL}:return {"status":"NO_FIXTURE"}
    p=q.adb("-s",serial,"forward","tcp:0","tcp:11434")
    if not re.fullmatch(r"[0-9]{4,5}",p) or not 1024<=int(p)<65536:return {"status":"NO_FORWARD"}
    conn=http.client.HTTPConnection("127.0.0.1",int(p),timeout=25)
    try:
        payload=json.dumps({"model":MODEL,"messages":[{"role":"user","content":PROMPT}],
                            "stream":False,"options":{"num_predict":12,"temperature":0}})
        conn.request("POST","/api/chat",payload,headers={"Content-Type":"application/json","Connection":"close"})
        r=conn.getresponse()
        data=r.read(8193)
        if len(data)>8192:return {"status":"OVERSIZE","http":r.status}
        if r.status!=200:return {"status":"HTTP_ERROR","http":r.status}
        v=json.loads(data)
        ok=v.get("done") is True and (v.get("eval_count") or 0)>0 and bool(v.get("message",{}).get("content","").strip())
        return {"status":"PASS" if ok else "NO_COMPLETE_ANSWER","http":r.status}
    except (OSError,ValueError,http.client.HTTPException) as e:
        return {"status":type(e).__name__}
    finally:
        conn.close()
        q.adb("-s",serial,"forward","--remove","tcp:"+p)

def bounded_screen_classes(nodes):
    strings=[n.get("text","") for n in nodes if n.get("package")==q.PACKAGE]
    kinds={
      "stream_incomplete":"The response stream ended without a completion signal.",
      "draft_restored":"The question is restored to the input box.",
      "app_save_failed":"The completed turn could not be saved.",
      "generation_pending":"Generating…",
      "low_memory":"Not enough available memory", "local_failure":"Local generation failed"
    }
    return {"recognized_status":[k for k,x in kinds.items() if any(x in s for s in strings)],
            "model_visible":qa.own_text(nodes,MODEL),
            "draft_restored_to_composer":qa.composer(nodes,PROMPT) is not None,
            "has_completed_regenerate_control":qa.only_control(nodes,"Regenerate") is not None}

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
        stage="android_scoped_ocr"
        receipt["ocr"],after_ocr=verify_ocr(serial,home,Path(__file__).with_name("fixtures"),qa,verify)
        if after_ocr is None:
            verify(serial)
            q.adb("-s",serial,"shell","am","force-stop",q.PACKAGE)
            if q.launch_explicit(serial)["status"]!="PASS":raise ValueError("could not safely re-open after isolated OCR test")
            after_ocr,_=qa.wait_ui(serial,home_ready,tries=12)
        if after_ocr is None:raise ValueError("expected selected chat model not restored after isolated OCR test")
        home=after_ocr
        stage="actual_ui_send"
        qa.tap(serial,qa.composer(home))
        q.adb("-s",serial,"shell","input","text","Once%supon%sa%stime.")
        typed,_=qa.wait_ui(serial,lambda ns:qa.composer(ns,PROMPT) is not None and qa.only_control(ns,"Send") is not None)
        if typed is None:raise ValueError("actual compose or send control missing")
        qa.tap(serial,qa.only_control(typed,"Send"))
        receipt["steps"].append("typed exact synthetic prompt and actuated actual Send control")
        stage="actual_completed_visible_reply"
        end=time.monotonic()+92
        observed=None
        while time.monotonic()<end:
            try:
                last=qa.ui_nodes(serial)
                receipt["bounded_screen_observation"]=bounded_screen_classes(last)
                observed=completed_visible_answer(last)
            except (OSError,ValueError,ET.ParseError,subprocess.SubprocessError):
                pass
            if observed:break
            if receipt.get("bounded_screen_observation",{}).get("draft_restored_to_composer"):break
            time.sleep(1)
        receipt["local_chat"]={"status":"PARTIAL"}
        if not observed:
            receipt["same_guest_http_chat_control"]=bounded_chat_control(serial)
            receipt["local_chat"]["reason"]="actual_completed_reply_not_observed"
        else:
            receipt["response"]=observed
            receipt["steps"].append("actual Send resulted in new visible reply with completed-turn Regenerate, Copy and Read actions")
        stage="cold_app_restore"
        q.adb("-s",serial,"shell","am","force-stop",q.PACKAGE)
        if q.launch_explicit(serial)["status"]!="PASS":raise ValueError("cold relaunch failed")
        again,_=qa.wait_ui(serial,lambda ns:model_header(ns) and (qa.composer(ns) is not None or qa.composer(ns,PROMPT) is not None),tries=12)
        if again is None:raise ValueError("cold app did not restore the verified model route")
        if observed and completed_visible_answer(again)==observed:
            receipt["steps"].append("same completed reply fingerprint and controls visible after actual force-stop and cold launch")
            receipt["local_chat"]={"status":"PASS"}
        elif observed:
            receipt["local_chat"]["reason"]="completed_reply_not_verified_after_restart"
        stage="stale_attachment_after_synthetic_model_removal"
        if qa.composer(again,PROMPT) is not None:
            qa.tap(serial,qa.composer(again,PROMPT))
            q.adb("-s",serial,"shell","input","keyevent","KEYCODE_MOVE_END",*(["KEYCODE_DEL"]*len(PROMPT)))
            again,_=qa.wait_ui(serial,home_ready,tries=8)
        if again is None or not home_ready(again):raise ValueError("unexpected compose after cold model view")
        receipt["stale_attachment"]=verify_stale_preview(serial,out,again,qa,verify)
        if all(receipt.get(k,{}).get("status")=="PASS" for k in ("local_chat","ocr","stale_attachment")):
            receipt["status"]="PASS"
        else:
            receipt.update(status="PARTIAL",failure_stage="one_or_more_independent_checks_incomplete")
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
