"""R056 owned offline QA: an empty saved-session browser never grants or starts analysis."""
import argparse
import json
import os
import re
import subprocess
import time
from pathlib import Path

from forward_adapter import Hold, must
from pin_context_fixture import SOURCE_SHA
import r23_knowledge_guidance as prior
from r25_korean_label_split import APP, ARM, no_inference_yet
from ui_r16 import SER, button, guest, locate, offline, owned_fingerprint, q, qa, seen

SCOPE = "Exact R056 offline empty saved-session reader; no restores, paid flows or generation."
DEEP = "Deep chat"
NORMAL = "Normal chat"
NEW = "Open deep analysis"
SAVED = "Saved analysis sessions"
SCREEN = "Long / multiple documents"
START = "Start local analysis"
RESTORE = "Restore saved session"
EMPTY = "No saved sessions"

def control_enabled(owned_nodes, title, enabled):
    controls = [x for x in owned_nodes if x.get("class") == "android.widget.Button" and
                title in (x.get("text"), x.get("content-desc"))]
    return len(controls) == 1 and controls[0].get("enabled") == ("true" if enabled else "false")

def state(n, title, enabled):
    return control_enabled(prior.at(n), title, enabled)

def mode_selected(nodes, title):
    buttons=[x for x in nodes if x.get("class")=="android.widget.Button" and
             title in (x.get("text"),x.get("content-desc"))]
    return len(buttons)==1 and buttons[0].get("selected")=="true"
def deep_page(n):
    return mode_selected(prior.at(n),DEEP) or state(n,NEW,False) or state(n,SAVED,True)
def enter(cold=False):
    n=seen(lambda z: deep_page(z) or (state(z,DEEP,True) and mode_selected(prior.at(z),NORMAL)),
           "DEEP_MODE_CONTROL",tries=24)
    if not deep_page(n):
        qa.tap(SER,qa.only_control(n,DEEP))
        try:
            seen(deep_page,"DEEP_ENTRY_FIRST",tries=10)
        except Hold:
            if not cold:raise
            # First post-activity tap may land during foreground recreation. Repeat only if
            # accessible state still explicitly shows normal mode selected and Deep enabled.
            n=seen(lambda z: deep_page(z) or (state(z,DEEP,True) and mode_selected(prior.at(z),NORMAL)),
                   "COLD_MODE_RECHECK",tries=16)
            if not deep_page(n):qa.tap(SER,qa.only_control(n,DEEP))
    must(seen(deep_page,"DEEP_MODE_AFTER_TAP",tries=24),"DEEP_PAGE")
    must(locate(DEEP,lambda z: deep_page(z) and state(z,NEW,False),already_scoped=True),
         "DEEP_NEW_LOCK")
    must(locate(DEEP,lambda z: deep_page(z) and state(z,SAVED,True),already_scoped=True),
         "DEEP_READ_READY")
    button(DEEP,SAVED,"DEEP_SAVED_ENTRY",already_scoped=True)
    must(seen(lambda z: qa.own_text(z, SCREEN) and state(z, START, False), "SAVED_ENTRY_START_DISABLED", tries=24),
         "SAVED_ENTRY")
    button(SCREEN, RESTORE, "SAVED_RESTORE_CHOOSER", already_scoped=True)
    must(locate(SCREEN, lambda z: prior.has_value(z, EMPTY), already_scoped=True), "SAVED_EMPTY")
    must(seen(lambda z: state(z, START, False), "EMPTY_START_DISABLED", tries=24), "EMPTY_FENCE")
    must(no_inference_yet() and offline(), "EMPTY_NO_REQUEST")
    button(SCREEN, "Close", "SAVED_CLOSE", already_scoped=True)
    must(locate(DEEP,lambda z:deep_page(z) and state(z,NEW,False),already_scoped=True),
         "EMPTY_GRANT_UNCHANGED")

def fresh_runtime(old, fingerprint, sleeper=time.sleep):
    for attempt in range(12):
        try:
            current = fingerprint()
        except Hold as exc:
            if str(exc) not in {"OWNED_APP_PID", "OWNED_SERVICE", "OWNED_RUNNER_PID"}:
                raise
        else:
            must(current[0] == old[0], "COLD_GUEST_CHANGED")
            if all(new != prior for new, prior in zip(current[1], old[1], strict=True)):
                return current
        if attempt < 11:
            sleeper(1)
    raise Hold("COLD_PROCESS_IDENTITY")

def drive(a, receipt):
    target = json.loads(a.target.read_text())
    must(target["commit"] == APP and target["apk_sha256"] == ARM, "TARGET")
    model = Path(os.environ["ONHAND_QA_MODEL_FIXTURE"])
    must(q.sha256(model) == SOURCE_SHA, "FIXTURE")
    apk = q.sha256(a.apk)
    with guest(Path(os.environ["ANDROID_HOME"])):
        scratch = a.out / "smoke"
        scratch.mkdir()
        must(q.smoke(argparse.Namespace(commit=APP, apk_sha256=apk, apk=a.apk, out=scratch,
                                        execute_smoke=True, disposable_offline=True)) == 0, "INSTALL")
        closure = json.loads(a.closure.read_text())
        smoke = json.loads((scratch / "smoke.json").read_text())
        must(prior.build_identity(closure, apk, smoke.get("checks", {}), ARM), "APK_IDENTITY")
        tag = prior.import_owned_fixture(model, SOURCE_SHA)
        fingerprint = lambda: owned_fingerprint(q.adb, SER, q.PACKAGE, lambda: qa.local_inventory(SER)[0] == {tag})
        before = fingerprint()
        n = seen(lambda z: qa.only_control(z, qa.APP_HOME), "HOME", tries=24)
        qa.tap(SER, qa.only_control(n, qa.APP_HOME))
        must(offline(), "OFFLINE")
        enter()
        must(fingerprint() == before, "NO_MODEL_MUTATION")
        receipt["initial_empty_no_grant"] = True
        q.adb("-s", SER, "shell", "am", "force-stop", q.PACKAGE)
        must(q.launch_explicit(SER).get("status") == "PASS" and offline(), "COLD_APP")
        n = seen(lambda z: prior.has_value(z, "Test Ad") or state(z, DEEP, True), "COLD_HOME", tries=24)
        if prior.has_value(n, "Test Ad"):
            dismiss = qa.only_control(n, "Close")
            must(dismiss, "COLD_STARTUP_DISMISS")
            qa.tap(SER, dismiss)
        # A force-stop should replace app and runner PIDs while keeping the same guest.
        # Measure stability inside the new process, never compare it for equality to the old pair.
        cold_before = fresh_runtime(before, fingerprint)
        must(no_inference_yet(), "COLD_STARTUP_REQUEST")
        enter(cold=True)
        must(fingerprint() == cold_before, "COLD_RUNTIME_MUTATION")
        must(no_inference_yet(), "COLD_INFERENCE_REQUEST")
        receipt.update(status="MEASURED", cold_empty_no_grant=True, product_sha=APP)

def run(a):
    r = {"scope": SCOPE, "status": "HELD"}
    try:
        drive(a, r)
    except (Hold, OSError, KeyError, TypeError, ValueError, subprocess.SubprocessError) as e:
        r["reason"] = str(e) if isinstance(e, Hold) and re.fullmatch(r"[A-Z_]{1,50}", str(e)) else type(e).__name__
    q.write_json(a.out / "r26-empty-saved-fence.json", r)
    return r["status"] != "MEASURED"

if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    for name in ("target", "closure", "apk", "out"):
        parser.add_argument(name, type=Path)
    a = parser.parse_args()
    a.out.mkdir(exist_ok=False, parents=True)
    raise SystemExit(run(a))
