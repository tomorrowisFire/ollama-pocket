"""One H subcase: real enlarged-text chat interactions on a fresh offline emulator.
This does not exercise a screen reader, pixel clipping, color contrast or production APK release.
"""
from decimal import Decimal, InvalidOperation
from pathlib import Path
import argparse
import json
import re
import subprocess
import xml.etree.ElementTree as ET
import onhand_virtual_eval as q
import onhand_qa_session as qa

SERIAL = "emulator-5554"
TARGET = "b47dbc4c21d74e843e8e35d48963e45212cd1d6d"
APK = "46dbd0203e1609237d43a212f19d3de608102449ae52e2c2f1015e3c033a17d6"
DRAFT = "OnHandLargeTextFixture31"
SCALE = "1.5"


def scaled(value, target):
    try:
        return Decimal(value) == Decimal(target)
    except (InvalidOperation, ValueError, TypeError):
        return False


def real_visible_controls(tree, draft=None):
    editor = qa.composer(tree, draft)
    labels = ("Open chat history and menu", "Attach file") + (("Send",) if draft is not None else ())
    buttons = [qa.only_control(tree, label) for label in labels]
    if editor is None or any(point is None for point in buttons) or len(set(buttons + [editor])) != len(labels) + 1:
        return None
    return editor


def normal_chat_control_height(tree):
    rows=[qa.rect_of(n) for n in tree if n.get("package")==q.PACKAGE and n.get("text")=="Normal chat"]
    if len(rows)!=1 or not rows[0]:return None
    return rows[0][3]-rows[0][1]


def scenario(serial, out, smoke):
    result = {"status":"BLOCKED", "checks":[], "scope":"Exact signed Android offline; large text with typed draft and navigation. No TalkBack or full UX score."}
    stage = "identity"
    changed = False
    original = None

    def shell(*args):
        return q.adb("-s", serial, "shell", *args, timeout=10)

    def need(ok, why):
        if not ok:
            raise ValueError(why)

    def wait(predicate, why):
        nodes, _ = qa.wait_ui(serial, predicate, tries=10)
        need(nodes is not None, why)
        return nodes

    def restart():
        shell("am", "force-stop", q.PACKAGE)
        need(q.launch_explicit(serial).get("status") == "PASS", "could not restart the exact app")
        home = wait(lambda ns: real_visible_controls(ns) or qa.own_text(ns, "Test advertisement"), "app Home did not appear")
        if qa.close_known_startup_dialog(serial, home):
            home = wait(real_visible_controls, "no verified Home after sample dialog")
        return home

    try:
        need(serial == SERIAL, "wrong serial")
        devices = [x.split()[0] for x in q.adb("devices").splitlines()[1:] if len(x.split()) >= 2 and x.split()[1] == "device"]
        need(devices == [SERIAL], "not exact single emulator")
        need(shell("getprop", "ro.kernel.qemu") == "1" and shell("getprop", "ro.product.cpu.abi") == "x86_64", "wrong guest")
        need([shell("settings", "get", "global", key) for key in ("airplane_mode_on", "wifi_on", "mobile_data")] == ["1","0","0"], "not offline")
        need(smoke.get("commit") == TARGET and smoke.get("status") == "PASS" and smoke.get("checks", {}).get("installed_apk_sha256") == APK, "exact installed app not verified")
        stage = "verified_original_scale"
        original = shell("settings", "get", "system", "font_scale")
        need(original == "null" or (re.fullmatch(r"\d{1,2}(?:\.\d{1,6})?",original) and scaled(original,"1")), "guest not default-scale")
        baseline=restart()
        result["normal_chat_bounds_height_baseline_px"]=normal_chat_control_height(baseline)
        stage = "system_large_text_and_actual_app"
        changed = True
        shell("settings","put","system","font_scale",SCALE)
        need(scaled(shell("settings","get","system","font_scale"),SCALE), "large system setting did not take")
        home = restart()
        result["normal_chat_bounds_height_large_px"]=normal_chat_control_height(home)
        editor = real_visible_controls(home)
        need(editor is not None,"visible named composer actions unavailable")
        result["checks"].append("Android system setting 1.5 confirmed and exact app composer, menu and attachment exposed distinct usable locations")
        stage = "actual_keyboard_and_return"
        qa.tap(serial,editor)
        shell("input","text",DRAFT)
        wait(lambda ns: qa.composer(ns,DRAFT) is not None and any(n.get("package")==q.PACKAGE and
            n.get("class")=="android.widget.EditText" and n.get("text")==DRAFT and n.get("focused")=="true" for n in ns),
            "focused real composer did not show synthetic draft")
        shell("input","keyevent","KEYCODE_BACK")
        typed = wait(lambda ns: real_visible_controls(ns,DRAFT), "typed draft or controls lost after keyboard dismissal")
        qa.tap(serial,qa.only_control(typed,"Open chat history and menu"))
        drawer = wait(lambda ns:qa.only_control(ns,"Settings"), "labeled Settings drawer item not operable")
        qa.tap(serial,qa.only_control(drawer,"Settings"))
        settings = wait(lambda ns:qa.own_text(ns,"Settings") and qa.only_control(ns,qa.APP_HOME), "Settings did not open")
        qa.tap(serial,qa.only_control(settings,qa.APP_HOME))
        wait(lambda ns:real_visible_controls(ns,DRAFT),"existing synthetic draft or named controls did not survive return")
        result["checks"].append("actual typed draft and enabled Send remained after Back and opening Settings then same Home")
        try:
            path=Path(out)/"large-text-home.png"
            qa.bounded_screen(serial,path)
            if path.is_file():
                result["screenshot"]=qa.evidence(path,Path(out))
        except (OSError,ValueError,subprocess.SubprocessError):
            result["screenshot_status"]="not_captured"
        result["status"]="PASS"
    except (ValueError, OSError, subprocess.SubprocessError, ET.ParseError) as exc:
        result.update(status="PARTIAL" if result["checks"] else "BLOCKED", failure_stage=stage, reason=type(exc).__name__)
    finally:
        if changed:
            try:
                if original == "null":
                    shell("settings","delete","system","font_scale")
                else:
                    shell("settings","put","system","font_scale",original)
                result["system_setting_restored"]=(shell("settings","get","system","font_scale")==original)
            except (OSError, ValueError, subprocess.SubprocessError):
                result["system_setting_restored"]=False
            if not result["system_setting_restored"]:
                result.update(status="PARTIAL",failure_stage="restore_original_disposable_system_font")
    return result

def main():
    p=argparse.ArgumentParser()
    for key in ("target","apk_dir","out"):p.add_argument(key,type=Path)
    args=p.parse_args()
    t=qa.read_target(args.target)
    if t["commit"]!=TARGET or t["apk_sha256"]!=APK:
        raise ValueError("test intent does not match the original signed candidate")
    args.out.mkdir(parents=True,exist_ok=False)
    base=args.out/"smoke";base.mkdir()
    opts=argparse.Namespace(commit=TARGET,apk_sha256=APK,apk=args.apk_dir/t["apk_name"],out=base,execute_smoke=True,disposable_offline=True)
    if q.smoke(opts)!=0:return 1
    smoke=json.loads((base/"smoke.json").read_text())
    result=scenario(SERIAL,args.out,smoke)
    q.write_json(args.out/"large-text.json",{**qa.bind(t),**result})
    return 0 if result["status"]=="PASS" else 1

if __name__=="__main__":raise SystemExit(main())
