"""Synthetic-only TalkBack focus evidence, never product cases or speech output."""
import json
import re
import subprocess
import sys
import time
from pathlib import Path
from talkback_guest_identity import STOCK, check

SERIAL="emulator-5554"
COMPANION="dot.qa.syntheticfocus"
OUT=Path(sys.argv[2])
OUT.parent.mkdir(parents=True,exist_ok=True)

def adb(*args,timeout=15):
    return subprocess.run(["adb","-s",SERIAL,*args],capture_output=True,check=True,
                          text=True,timeout=timeout).stdout.strip()
def sh(*a,timeout=15):return adb("shell",*a,timeout=timeout)
def setting(key):return sh("settings","get","secure",key)
def restore(key,value):
    if value=="null":sh("settings","delete","secure",key)
    else:sh("settings","put","secure",key,value)
def is_bound(dump, component):
    # AOSP AccessibilityUserState prints braces and then a separately headed Enabled list.
    sections=re.findall(r"(?ims)^[ \t]*Bound services:[ \t]*(.*?)(?=^[ \t]*Enabled services:)",dump)
    package, cls=component.split("/",1)
    full=package+cls if cls.startswith(".") else cls
    short=full.removeprefix(package) if full.startswith(package+".") else full
    identity=re.compile(r"(?<![\w.])"+re.escape(package)+"/(?:"+re.escape(full)+"|"+re.escape(short)+r")(?![\w.$])")
    return len(sections)==1 and len(sections[0])<=8000 and bool(identity.search(sections[0]))
def after_enable(component):
    for _ in range(15):
        if is_bound(sh("dumpsys","accessibility"),component):return True
        time.sleep(.6)
    return False
def instrument(on):
    s=sh("am","instrument","-w","-e","talkback","1" if on else "0",
         COMPANION+"/.FocusProbe",timeout=32)
    values=re.findall(r"(?m)^INSTRUMENTATION_RESULT: probe_status=(\w+)\s*$",s)
    return values[0] if len(values)==1 else "NOT_OBSERVED"

r={"status":"NOT_RUN","scope":"Synthetic control only. No OnHand APK, speech recording, or product rating."}
phase="isolated"
installed=False
prior={}
try:
    # One platform guest owned by this CI job only. Avoid even installing companion if provenance differs.
    devices=[line.split()[0] for line in adb("devices").splitlines()[1:] if len(line.split())>=2 and line.split()[1]=="device"]
    if devices!=[SERIAL] or sh("getprop","ro.kernel.qemu")!="1":
        raise ValueError("wrong_guest")
    offline=[sh("settings","get","global",k) for k in ["airplane_mode_on","wifi_on","mobile_data"]]==["1","0","0"]
    phase="system_identity"
    prior={"enabled_accessibility_services":setting("enabled_accessibility_services"),
           "accessibility_enabled":setting("accessibility_enabled")}
    if prior["accessibility_enabled"] not in ("0","null"):
        raise ValueError("unexpected_accessibility_on")
    state=check(system_listing=sh("pm","list","packages","-s",STOCK),
                installed_paths=sh("pm","path",STOCK),
                services=sh("cmd","package","query-services","--components","-a",
                    "android.accessibilityservice.AccessibilityService","-p",STOCK),
                settings_value=prior["enabled_accessibility_services"],offline=offline)
    r["identity"]=state.status
    if state.status!="PREFLIGHT_ONLY" or not state.component:
        raise ValueError("stock_service_not_verified")
    phase="known_control_without_talkback"
    if COMPANION in sh("pm","list","packages",COMPANION):
        raise ValueError("existing_companion_found")
    if "Success" not in adb("install",sys.argv[1],timeout=25):
        raise ValueError("companion_install_failed")
    installed=True
    r["without_service"]=instrument(False)
    if r["without_service"]!="NO_EVENT_CONTROL":
        raise ValueError("negative_control_not_observed")
    phase="enable_builtin_in_fresh_guest"
    changed=True
    try:
        sh("settings","put","secure","enabled_accessibility_services",state.component)
        sh("settings","put","secure","accessibility_enabled","1")
        r["bound_stock_service"]=after_enable(state.component)
        if not r["bound_stock_service"]:
            raise ValueError("stock_service_not_witnessed_bound")
        phase="known_touch_exploration"
        r["with_service"]=instrument(True)
        if r["with_service"]=="ACTUAL_TOUCH_FOCUS_EVENT":
            r["status"]="FOCUS_CONTROL_OBSERVED"
    finally:
        if changed:
            for key,value in prior.items():restore(key,value)
            r["settings_restored"]=all(setting(k)==v for k,v in prior.items())
            if not r["settings_restored"]:r["status"]="NOT_RUN"
except (ValueError,subprocess.SubprocessError,OSError) as e:
    r["phase"]=phase
    r["reason"]=str(e) if isinstance(e,ValueError) and re.fullmatch(r"[a-z_]{1,70}",str(e)) else type(e).__name__
finally:
    if installed:
        try:r["companion_uninstalled"]="Success" in adb("uninstall",COMPANION,timeout=20)
        except (subprocess.SubprocessError,OSError):r["companion_uninstalled"]=False
        if not r["companion_uninstalled"]:r["status"]="NOT_RUN"
    OUT.write_text(json.dumps(r,indent=2)+"\n")
