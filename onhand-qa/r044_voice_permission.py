"""Exact QA candidate, disposable offline UI consent states only. No audio is recorded."""
import argparse,json,re,subprocess,xml.etree.ElementTree as ET
from pathlib import Path
import onhand_virtual_eval as q
import onhand_qa_session as qa

TARGET="833b2c4ffeaabc6087c95c820450923891a1d0c5"
APK="ae698f1a2ec0beb35e6cffd34ed0430186ec3763d93ff785e53edd0536929c93"
DRAFT="OnHandVoiceConsentDraft7"
ANDROID_PERMISSION={"com.android.permissioncontroller","com.google.android.permissioncontroller"}
VOICE_OPTIONS="Voice input"
REVIEW="Review/edit each recognized turn before sending (recommended)"
BARGE="Experimental hands-free interruption (wired headset only; speak again after playback stops)."
SERIAL="emulator-5554"
def system_permission_button(nodes,name):
    rows=[]
    for n in nodes:
        pkg=n.get("package","")
        if pkg not in ANDROID_PERMISSION or n.get("resource-id")!=pkg+":id/"+name:continue
        if n.get("clickable")!="true" or n.get("enabled")!="true":continue
        box=qa.rect_of(n)
        if box and box[2]>box[0] and box[3]>box[1]:rows.append(((box[0]+box[2])//2,(box[1]+box[3])//2))
    msg=any(n.get("package") in ANDROID_PERMISSION and "onhand ai" in n.get("text","").casefold() and
            ("record audio" in n.get("text","").casefold() or "microphone" in n.get("text","").casefold()) for n in nodes)
    return rows[0] if msg and len(rows)==1 else None

def permission_state(serial):
    text=q.adb("-s",serial,"shell","dumpsys","package",q.PACKAGE,timeout=8)
    seq=re.findall(r"^\s*android\.permission\.RECORD_AUDIO:\s+granted=(true|false)\b",text,re.M)
    if len(seq)!=1:raise ValueError("known_permission_state_missing")
    return seq[0]=="true"

def scenario():
    serial=SERIAL
    r={"status":"BLOCKED","steps":[],"scope":"Exact signed app offline microphone permission UI and cancellation; no recording, STT, playback, audio run or product score."}
    def shell(*args):return q.adb("-s",serial,"shell",*args,timeout=8)
    def need(v,k):
        if not v:raise ValueError(k)
    def see(f,k):
        n,_=qa.wait_ui(serial,f,tries=8)
        need(n is not None,k)
        return n
    started=False;stage="exact_offline_fresh_permission"
    allowed=False
    def offline():
        need(shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.product.cpu.abi")=="x86_64","isolated_emulator_required")
        need([shell("settings","get","global",k) for k in ("airplane_mode_on","wifi_on","mobile_data")]==["1","0","0"],"offline_required")
    try:
        offline()
        need(not permission_state(serial),"new_qa_profile_must_not_have_microphone_permission")
        started=True
        home=see(lambda ns:qa.own_text(ns,"Test advertisement") or qa.only_control(ns,"Voice"),"home_absent")
        qa.close_known_startup_dialog(serial,home)
        home=see(lambda ns:qa.own_text(ns,"Normal chat") and qa.composer(ns) is not None and qa.only_control(ns,"Voice"),"voice_button_absent")
        qa.tap(serial,qa.composer(home))
        shell("input","text",DRAFT)
        ns=see(lambda z:qa.composer(z,DRAFT) is not None,"exact_synthetic_draft_absent")
        # Leave the app draft in place before invoking the voice options.
        shell("input","keyevent","KEYCODE_BACK")
        ns=see(lambda z:qa.composer(z,DRAFT) and qa.only_control(z,"Voice"),"draft_and_voice_button_absent")
        stage="android_microphone_denial"
        qa.tap(serial,qa.only_control(ns,"Voice"))
        deny="permission_deny_button"
        request=see(lambda z:system_permission_button(z,deny),"exact_runtime_audio_permission_dialog_absent")
        qa.tap(serial,system_permission_button(request,deny))
        ns=see(lambda z:qa.composer(z,DRAFT) and qa.only_control(z,"Voice") and not qa.own_text(z,VOICE_OPTIONS),"draft_cleared_or_options_opened_after_denial")
        need(not permission_state(serial),"permission_changed_despite_deny")
        r["steps"].append("Actual Android microphone request denied; no app voice option started and exact draft remained")
        stage="android_microphone_allow_foreground_only"
        qa.tap(serial,qa.only_control(ns,"Voice"))
        grant="permission_allow_foreground_only_button"
        request=see(lambda z:system_permission_button(z,grant),"exact_foreground_permission_action_absent")
        qa.tap(serial,system_permission_button(request,grant))
        allowed=True
        ns=see(lambda z:qa.composer(z,DRAFT) and qa.only_control(z,"Voice") and not qa.own_text(z,VOICE_OPTIONS),"draft_or_normal_home_absent_after_grant")
        need(permission_state(serial),"foreground_grant_not_observed")
        stage="explicit_voice_options_and_safe_defaults"
        qa.tap(serial,qa.only_control(ns,"Voice"))
        def defaults(z):
            a=[(n.get("text"),n.get("checked")) for n in z if n.get("package")==q.PACKAGE and n.get("class")=="android.widget.CheckBox"]
            return qa.own_text(z,VOICE_OPTIONS) and (REVIEW,"true") in a and (BARGE,"false") in a
        def locate(z):
            if not qa.own_text(z,VOICE_OPTIONS):return None
            return True if defaults(z) else None
        z,_=qa.scroll_to_own(serial,VOICE_OPTIONS,max_swipes=5,matcher=locate)
        need(z is not None and defaults(z),"review_and_handsfree_defaults_not_both_visible")
        cancel=see(lambda z:qa.own_text(z,VOICE_OPTIONS) and (qa.only_control(z,"Cancel") or qa.only_control(z,"CANCEL")),"exact_cancel_absent")
        qa.tap(serial,qa.only_control(cancel,"Cancel") or qa.only_control(cancel,"CANCEL"))
        see(lambda z:qa.composer(z,DRAFT) and qa.only_control(z,"Voice") and not qa.own_text(z,VOICE_OPTIONS),"draft_lost_across_voice_cancel")
        r["steps"].append("After foreground grant, explicit Voice tap displayed review enabled and hands-free interruption off; Cancel left draft unchanged")
        offline()
        r["status"]="PASS"
    except (ValueError,OSError,ET.ParseError,subprocess.SubprocessError) as ex:
        r.update(status="PARTIAL" if r["steps"] else "BLOCKED",failure_stage=stage,reason=str(ex) if isinstance(ex,ValueError) and re.fullmatch(r"[a-z_]+",str(ex)) else type(ex).__name__)
    finally:
        if started:
            try:
                if allowed or permission_state(serial):shell("pm","revoke",q.PACKAGE,"android.permission.RECORD_AUDIO")
                r["ephemeral_permission_restored_to_denied"]=not permission_state(serial)
            except (OSError,ValueError,subprocess.SubprocessError):r["ephemeral_permission_restored_to_denied"]=False
            if not r["ephemeral_permission_restored_to_denied"]:r.update(status="PARTIAL",failure_stage="permission_restoration")
    return r

if __name__=="__main__":
    p=argparse.ArgumentParser()
    for field in ("target","apk_dir","out"):p.add_argument(field,type=Path)
    a=p.parse_args();t=qa.read_target(a.target)
    if t["commit"]!=TARGET or t["apk_sha256"]!=APK:raise ValueError("signed r044 required")
    a.out.mkdir(parents=True,exist_ok=False)
    s=a.out/"smoke";s.mkdir()
    x=argparse.Namespace(commit=TARGET,apk_sha256=APK,apk=a.apk_dir/t["apk_name"],
        out=s,execute_smoke=True,disposable_offline=True)
    if q.smoke(x)!=0:raise SystemExit(1)
    smoke=json.loads((s/"smoke.json").read_text())
    if smoke.get("checks",{}).get("installed_apk_sha256")!=APK:raise SystemExit(1)
    r=scenario()
    q.write_json(a.out/"voice-permission.json",{**qa.bind(t),**r})
    raise SystemExit(r["status"]!="PASS")
