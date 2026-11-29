"""One H subcase: real enlarged-text chat interactions on a fresh offline emulator.
This does not exercise a screen reader, pixel clipping, color contrast or production APK release.
"""
from decimal import Decimal, InvalidOperation
from pathlib import Path
import argparse
import json
import re
import subprocess
import struct
import xml.etree.ElementTree as ET
import onhand_virtual_eval as q
import onhand_qa_session as qa

SERIAL = "emulator-5554"
TARGET = "833b2c4ffeaabc6087c95c820450923891a1d0c5"
APK = "ae698f1a2ec0beb35e6cffd34ed0430186ec3763d93ff785e53edd0536929c93"
DRAFT = "OnHandLargeTextFixture31"
SCALE = "1.26"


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


def viewport_controls(tree, draft):
    # The accessible action is named differently when the automatic tablet
    # sidebar is already visible. Both the panel and header can expose Close menu.
    def actionable(label):
        out=[]
        for n in tree:
            if n.get("package")!=q.PACKAGE or label not in (n.get("text"),n.get("content-desc")):
                continue
            if n.get("enabled")!="true" or n.get("clickable")!="true":continue
            r=qa.rect_of(n)
            if r and r[0]<r[2] and r[1]<r[3]:
                out.append(((r[0]+r[2])//2,(r[1]+r[3])//2))
        return out
    editor=qa.composer(tree,draft)
    attach=qa.only_control(tree,"Attach file")
    send=qa.only_control(tree,"Send")
    more=qa.only_control(tree,"Chat tools")
    open_menu=actionable("Open chat history and menu")
    close_menu=actionable("Close menu")
    menu=[pt for pt in open_menu+close_menu if pt not in (editor,attach,send,more)]
    layout={"exact_unsent_draft":editor is not None,"attachment_action":attach is not None,
      "send_action":send is not None,"chat_tools_action":more is not None,
      "open_menu_action_count":len(open_menu),"close_menu_action_count":len(close_menu),
      "distinct_mandatory_controls":bool(menu) and all(pt is not None for pt in (editor,attach,send,more))
       and len({editor,attach,send,more})==4}
    return layout


def normal_chat_control_height(tree):
    rows=[qa.rect_of(n) for n in tree if n.get("package")==q.PACKAGE and n.get("text")=="Normal chat"]
    if len(rows)!=1 or not rows[0]:return None
    return rows[0][3]-rows[0][1]


def only_override(text, key):
    # Android uses exact, untranslated wm shell protocol; no guest content included.
    pattern={"size":r"^Override size: ([1-9]\d{1,3}x[1-9]\d{1,3})$",
             "density":r"^Override density: ([1-9]\d{1,3})$"}[key]
    matches=re.findall(pattern,text,re.MULTILINE)
    if len(matches)>1:raise ValueError("ambiguous display override")
    return matches[0] if matches else None


def current_display(text, key):
    v=only_override(text,key)
    if v is not None:return v
    pattern={"size":r"^Physical size: ([1-9]\d{1,3}x[1-9]\d{1,3})$",
             "density":r"^Physical density: ([1-9]\d{1,3})$"}[key]
    matches=re.findall(pattern,text,re.MULTILINE)
    if len(matches)!=1:raise ValueError("unknown display protocol")
    return matches[0]


def scenario(serial, out, smoke):
    result = {"status":"BLOCKED", "checks":[], "scope":"Exact signed Android offline; large text with typed draft and navigation. Includes additional width/height overrides, not sensor rotation, split-screen, TalkBack or full UX score."}
    stage = "identity"
    changed = False
    original = None
    restore_size = restore_density = False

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
        stage = "exact_phone_display"
        need(only_override(shell("wm","size"),"size") is None and only_override(shell("wm","density"),"density") is None,"unexpected existing display overrides")
        restore_density=True
        shell("wm","density","160")
        restore_size=True
        shell("wm","size","360x720")
        need(current_display(shell("wm","size"),"size")=="360x720" and current_display(shell("wm","density"),"density")=="160",
             "fixed 360dp emulator viewport unavailable")
        result["guest_profiles"]=["360dp@160dpi"]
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
        result["checks"].append("Android system setting 1.26 confirmed and exact app composer, menu and attachment exposed distinct usable locations")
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
        stage = "fixed_600dp_while_large_text"
        pid_before=shell("pidof",q.PACKAGE)
        need(re.fullmatch(r"[1-9]\d{0,6}",pid_before) is not None,"unambiguous prior own process required")
        shell("wm","size","600x900")
        actual_size=current_display(shell("wm","size"),"size")
        dpi=current_display(shell("wm","density"),"density")
        scale_is_126=scaled(shell("settings","get","system","font_scale"),SCALE)
        result["fixed600_device"]={"size":actual_size,"density":dpi,"exact_system_font":scale_is_126}
        need(actual_size=="600x900" and dpi=="160" and scale_is_126,"fixed_display_profile_not_applied")
        result["guest_profiles"].append("600dp@160dpi")
        stage = "fixed_600dp_observe_same_draft_and_controls"
        nodes,why=qa.wait_ui(serial,lambda ns:real_visible_controls(ns,DRAFT),tries=12)
        same=shell("pidof",q.PACKAGE)==pid_before
        result["resize_stayed_in_original_process"]=same
        if nodes is None:
            try:
                visible=qa.ui_nodes(serial)
                signature=["Open chat history and menu","Attach file","Send"]
                result["fixed600_control_flags"]={label:qa.only_control(visible,label) is not None for label in signature}
                result["fixed600_control_flags"]["exact_draft"]=qa.composer(visible,DRAFT) is not None
                result["fixed600_control_flags"]["empty_composer"]=qa.composer(visible) is not None
                result["fixed600_control_flags"]["normal_mode"]=qa.own_text(visible,"Normal chat")
                result["fixed600_control_flags"]["home"]=qa.only_control(visible,qa.APP_HOME) is not None
                if result["fixed600_control_flags"]["normal_mode"]:
                    path=Path(out)/"large-text-wide.png"
                    qa.bounded_screen(serial,path)
                    if path.is_file():result["wide_screenshot"]=qa.evidence(path,Path(out))
            except (OSError,ValueError,subprocess.SubprocessError,ET.ParseError):pass
            result["fixed600_wait_status"]=why
            raise ValueError("same_draft_or_control_not_observed")
        try:
            path=Path(out)/"large-text-wide.png"
            qa.bounded_screen(serial,path)
            if path.is_file():result["wide_screenshot"]=qa.evidence(path,Path(out))
        except (OSError,ValueError,subprocess.SubprocessError):
            result["wide_screenshot_status"]="not_captured"
        result["checks"].append("same actual draft and named controls visible at 600dp with 126% configured")
        result["expanded_viewport_cases"]=[]
        for label, size in (("portrait-720","720x1080"),("portrait-840","840x1180"),
                            ("portrait-1024","1024x1366"),("landscape-shaped-1024","1024x600"),
                            ("returned-phone-360","360x720")):
            stage=label
            shell("wm","size",size)
            need(current_display(shell("wm","size"),"size")==size and
                 current_display(shell("wm","density"),"density")=="160" and
                 scaled(shell("settings","get","system","font_scale"),SCALE),
                 "viewport_override_exact_profile_not_applied")
            def ready(ns):
                return qa.own_text(ns,"Normal chat") and viewport_controls(ns,DRAFT)["distinct_mandatory_controls"]
            nodes,_=qa.wait_ui(serial,ready,tries=6)
            current=nodes if nodes is not None else qa.ui_nodes(serial)
            case={"profile":label,"guest_size":size,"configured_font_126":True,
                  "exact_unsent_draft_and_named_controls":nodes is not None,
                  "same_app_process":shell("pidof",q.PACKAGE)==pid_before,
                  "verified_normal_home":qa.own_text(current,"Normal chat"),
                  "actual_empty_composer":qa.composer(current) is not None,
                  "controls":viewport_controls(current,DRAFT)}
            result["expanded_viewport_cases"].append(case)
            if case["verified_normal_home"]:
                try:
                    path=Path(out)/("viewport-"+label+".png")
                    qa.bounded_screen(serial,path)
                    if path.is_file():
                        with path.open("rb") as fh: hdr=fh.read(24)
                        if len(hdr)==24 and hdr[12:16]==b"IHDR":
                            case["framebuffer_pixels"]=list(struct.unpack(">II",hdr[16:24]))
                            case["screenshot"]=qa.evidence(path,Path(out))
                except (ValueError,OSError,ET.ParseError,subprocess.SubprocessError):pass
        all_profiles_pass=all(case["exact_unsent_draft_and_named_controls"] for case in result["expanded_viewport_cases"])
        if all_profiles_pass:
            result["checks"].append("same synthetic draft and named controls present through five further exact viewport profiles")
        stage = "force_stop_does_not_persist_model_free_draft"
        pid_after_resize=shell("pidof",q.PACKAGE)
        shell("am","force-stop",q.PACKAGE)
        need(q.launch_explicit(serial).get("status")=="PASS","cold signed app launch failed")
        result["fresh_process_after_stop"]=shell("pidof",q.PACKAGE)!=pid_after_resize
        cold=wait(lambda ns:qa.composer(ns) is not None and real_visible_controls(ns) is not None,
                  "cold setup did not reopen a fresh unnamed model-free composer")
        need(qa.composer(cold,DRAFT) is None,"model-free text unexpectedly carried beyond process lifespan")
        result["checks"].append("actual force-stopped process relaunch did not keep the unnamed model-free draft")
        result["model_free_draft_volatile_only"]=True
        if all_profiles_pass:
            result["status"]="PASS"
        else:
            result.update(status="PARTIAL",failure_stage="expanded_named_viewport_matrix")
    except (ValueError, OSError, subprocess.SubprocessError, ET.ParseError) as exc:
        # Only release fixed classifier labels from this controlled guest.
        known={"fixed_display_profile_not_applied","same_draft_or_control_not_observed",
               "viewport_override_exact_profile_not_applied","viewport_same_draft_or_control_not_observed"}
        result.update(status="PARTIAL" if result["checks"] else "BLOCKED", failure_stage=stage,
            reason=str(exc) if isinstance(exc,ValueError) and str(exc) in known else type(exc).__name__)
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
        if restore_size or restore_density:
            try:
                for key,was_changed in (("size",restore_size),("density",restore_density)):
                    if was_changed:shell("wm",key,"reset")
                result["display_restored"]=all(only_override(shell("wm",key),key) is None for key in ("size","density"))
            except (OSError,ValueError,subprocess.SubprocessError):
                result["display_restored"]=False
            if not result["display_restored"]:
                result.update(status="PARTIAL",failure_stage="restore_original_disposable_display")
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
