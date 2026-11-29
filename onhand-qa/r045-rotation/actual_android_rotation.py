"""Actual Android window-manager rotation with an exact signed candidate and synthetic draft."""
import argparse
from pathlib import Path
import json
import re
import struct
import subprocess
import time
import onhand_qa_session as qa
import onhand_virtual_eval as q

S="emulator-5554"
EXACT=("cb53ce974f1bc6f75d94114e3f81164a8e322b37","41610d7c1adabbc9a6a77341c26033240b6289ae6bedb6759719c9f9b3b81712")
DRAFT="OnHandRotationFixture37"
MORE="More44"


def need(test,error):
    if not test:raise ValueError(error)


def shell(*args):
    return q.adb("-s",S,"shell",*args,timeout=12)


def offline():
    need(q.devices()==[S] if hasattr(q,"devices") else
         [x.split()[0] for x in q.adb("devices").splitlines()[1:] if len(x.split())>=2 and x.split()[1]=="device"]==[S],
         "single_guest_required")
    need(shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.product.cpu.abi")=="x86_64","wrong_guest")
    need([shell("settings","get","global",k) for k in ("airplane_mode_on","wifi_on","mobile_data")]==["1","0","0"],"guest_not_offline")


def png_dims(data):
    if (not 24<=len(data)<=6_000_000 or data[:8]!=b"\x89PNG\r\n\x1a\n"
            or data[8:16]!=b"\x00\x00\x00\rIHDR"):
        raise ValueError("unsupported_screen_shape")
    w,h=struct.unpack(">II",data[16:24])
    need(240<=w<=2400 and 240<=h<=2400,"unsafe_screen_shape")
    return w,h


def screen_dimensions():
    return png_dims(q.adb("-s",S,"exec-out","screencap","-p",binary=True,timeout=12))


def parse_rotation(s):
    if s=="free":return ("free",)
    m=re.fullmatch(r"lock ([0-3])",s)
    if m:return ("lock",m.group(1))
    raise ValueError("unknown_rotation_protocol")


def stable_shape(shape):
    consecutive=0
    for _ in range(16):
        consecutive=consecutive+1 if screen_dimensions()==shape else 0
        if consecutive>=2:return True
        time.sleep(.55)
    return False


def named_controls(nodes,draft=None):
    ed=qa.composer(nodes,draft)
    attach=qa.only_control(nodes,"Attach file")
    send=None if draft is None else qa.only_control(nodes,"Send")
    expected=[ed,attach] if draft is None else [ed,attach,send]
    return (ed if qa.own_text(nodes,"Normal chat") and None not in expected and len(set(expected))==len(expected)
            else None)


def scenario():
    proof={"status":"BLOCKED","steps":[],"scope":"Actual WM system rotation of exact APK with test text only; no hardware sensors, screen reader, or product-wide UX."}
    stage="offline_start"
    original=None
    size_changed=False
    density_changed=False
    def seen(f,why):
        n,_=qa.wait_ui(S,f,tries=10)
        need(n is not None,why)
        return n
    try:
        offline()
        need("Override" not in shell("wm","size") and "Override" not in shell("wm","density"),"preexisting_display_override")
        original=parse_rotation(shell("wm","user-rotation"))
        shell("wm","user-rotation","lock","0")
        density_changed=True
        shell("wm","density","160")
        size_changed=True
        shell("wm","size","360x720")
        need(stable_shape((360,720)),"native_portrait_shape_unobserved")
        stage="type_portrait"
        home=seen(lambda n:named_controls(n) or qa.own_text(n,"Test advertisement"),"normal_or_test_dialog_unseen")
        qa.close_known_startup_dialog(S,home)
        n=seen(named_controls,"portrait_input_unavailable")
        qa.tap(S,named_controls(n))
        shell("input","text",DRAFT)
        seen(lambda n:named_controls(n,DRAFT),"portrait_draft_unobserved")
        shell("input","keyevent","KEYCODE_BACK")
        seen(lambda n:named_controls(n,DRAFT),"draft_missing_after_keyboard_dismiss")
        proof["steps"].append({"portrait":[360,720],"draft_present":True})
        stage="rotate_to_landscape"
        offline()
        before=shell("pidof",q.PACKAGE)
        need(re.fullmatch(r"[1-9]\d{0,6}",before) is not None,"unambiguous_pid_required")
        shell("wm","user-rotation","lock","1")
        need(stable_shape((720,360)),"native_landscape_shape_unobserved")
        need(shell("wm","size").endswith("Override size: 360x720"),"portrait_override_changed")
        stage="landscape_draft_and_actions"
        n=seen(lambda z:named_controls(z,DRAFT),"landscape_existing_draft_or_actions_missing")
        proof["steps"].append({"landscape":[720,360],"draft_unchanged":True,
                               "same_pid":shell("pidof",q.PACKAGE)==before})
        qa.tap(S,named_controls(n,DRAFT))
        shell("input","keyevent","KEYCODE_MOVE_END")
        shell("input","text",MORE)
        updated=DRAFT+MORE
        seen(lambda z:named_controls(z,updated),"landscape_draft_edit_missing")
        shell("input","keyevent","KEYCODE_BACK")
        seen(lambda z:named_controls(z,updated),"landscape_draft_missing_after_keyboard_dismiss")
        stage="rotate_back"
        shell("wm","user-rotation","lock","0")
        need(stable_shape((360,720)),"return_portrait_shape_unobserved")
        seen(lambda z:named_controls(z,updated),"return_portrait_updated_draft_missing")
        proof["steps"].append({"portrait_return":[360,720],"landscape_edit_persisted":True})
        offline()
        proof["status"]="PASS"
    except (ValueError,OSError,subprocess.SubprocessError) as e:
        proof["status"]="PARTIAL" if proof["steps"] else "BLOCKED"
        proof["stage"]=stage
        proof["reason"]=str(e) if isinstance(e,ValueError) and re.fullmatch(r"[a-z_]{1,85}",str(e)) else type(e).__name__
    finally:
        cleanup=[]
        for flag,cmd in [(size_changed,("wm","size","reset")),(density_changed,("wm","density","reset")),
                         (original is not None,("wm","user-rotation",*(original or ()) ))]:
            if flag:
                try:shell(*cmd)
                except Exception as e:cleanup.append(type(e).__name__)
        if cleanup:
            proof["cleanup_status"]="FAILED"
            if proof["status"]=="PASS":proof["status"]="PARTIAL"
    return proof


if __name__=="__main__":
    p=argparse.ArgumentParser()
    for n in ("target","apk_dir","out"):p.add_argument(n,type=Path)
    o=p.parse_args();t=qa.read_target(o.target)
    need((t["commit"],t["apk_sha256"])==EXACT,"wrong_candidate_identity")
    o.out.mkdir(exist_ok=False,parents=True)
    sm=o.out/"smoke";sm.mkdir()
    args=argparse.Namespace(**qa.bind(t),apk=o.apk_dir/t["apk_name"],out=sm,execute_smoke=True,disposable_offline=True)
    if q.smoke(args)!=0:raise SystemExit(1)
    receipt=json.loads((sm/"smoke.json").read_text())
    need(receipt.get("checks",{}).get("installed_apk_sha256")==EXACT[1],"installed_apk_digest_mismatch")
    result=scenario();q.write_json(o.out/"rotation.json",{**qa.bind(t),**result})
    raise SystemExit(result["status"]!="PASS")
