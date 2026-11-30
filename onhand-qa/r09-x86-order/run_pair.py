"""Only approved synthetic native comparison. No regular workflows, server error body, or screenshot upload."""
import argparse
from contextlib import contextmanager
import json
import os
from pathlib import Path
import re
import subprocess
import time
import onhand_qa_session as qa
import onhand_virtual_eval as q
from android_binding import ARM,PARENT,TOY,TWO_CORES,owned_fingerprint,verify_identity
from forward_adapter import Hold,lane,pair,must,SAFE_TAG
from payload_recipe import approved_pair

SER="emulator-5554"
def shell(*args,timeout=12):
    return q.adb("-s",SER,"shell",*args,timeout=timeout)
def establish_offline(shell_fn, sleep_fn=time.sleep):
    """Mirror the proven R08 disposable guest setup, then independently read back all flags."""
    shell_fn("cmd","connectivity","airplane-mode","enable")
    shell_fn("svc","wifi","disable")
    shell_fn("svc","data","disable")
    keys=("airplane_mode_on","wifi_on","mobile_data")
    for _ in range(30):
        state=tuple(shell_fn("settings","get","global",key) for key in keys)
        if state==("1","0","0"):
            return
        # Only change the verified wiped emulator's settings, after real radio disables.
        # An unset mobile-data preference does not consistently converge on fresh API 35.
        shell_fn("svc","wifi","disable")
        shell_fn("svc","data","disable")
        if state[1]=="null":
            shell_fn("settings","put","global","wifi_on","0")
        shell_fn("settings","put","global","mobile_data","0")
        sleep_fn(2)
    keys_readback=tuple(shell_fn("settings","get","global",key) for key in keys)
    if keys_readback!=("1","0","0"):
        stage=("OFFLINE_AIRPLANE_READBACK","OFFLINE_WIFI_READBACK","OFFLINE_DATA_READBACK")
        raise Hold(next(code for got,want,code in zip(keys_readback,("1","0","0"),stage) if got!=want))

def only_device():
    return [line.split()[0] for line in q.adb("devices",timeout=8).splitlines()[1:]
            if len(line.split())>=2 and line.split()[1]=="device"]

@contextmanager
def guest(sdk):
    must(not only_device(),"PREEXISTING_DEVICE")
    emu=sdk/"emulator"/"emulator"
    with subprocess.Popen([str(emu),"-avd","OnHandQa35","-port","5554","-wipe-data",
         "-no-snapshot","-no-window","-gpu","swiftshader_indirect","-noaudio","-no-boot-anim",
         "-camera-back","none","-camera-front","none","-memory","4096","-cores","2"],
         stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,start_new_session=True) as child:
        try:
            deadline=time.monotonic()+400
            while time.monotonic()<deadline:
                must(child.poll() is None,"EMU_EXIT")
                try:
                    if only_device()==[SER] and shell("getprop","sys.boot_completed",timeout=5)=="1":
                        break
                except (OSError,subprocess.SubprocessError): pass
                time.sleep(4)
            else:
                raise Hold("EMU_BOOT_TIMEOUT")
            shell("input","keyevent","KEYCODE_WAKEUP")
            shell("wm","dismiss-keyguard")
            for _ in range(36):
                if "Service phone: found" in shell("service","check","phone",timeout=5):
                    break
                time.sleep(2)
            else:
                raise Hold("PHONE_SERVICE")
            establish_offline(shell)
            must(only_device()==[SER],"DEVICE_AMBIGUOUS")
            yield
        finally:
            if child.poll() is None:
                child.terminate()
                try: child.wait(timeout=18)
                except subprocess.TimeoutExpired:
                    child.kill()
                    child.wait(timeout=8)
            for _ in range(12):
                if not only_device():break
                time.sleep(1)
            else: raise Hold("DEVICE_TEARDOWN")

def fixture(path):
    must(path.is_file() and path.name==qa.MODEL_FIXTURE_NAME and 0<path.stat().st_size<=2_000_000
         and q.sha256(path)==TOY and qa.MODEL_FIXTURE_SHA==TOY,"FIXTURE_FILE")
    # Preserve the setup proven in r08, with no positive chat or workflow after import.
    def seen(pred,code):
        nodes,_=qa.wait_ui(SER,pred,tries=10)
        must(nodes is not None,code)
        return nodes
    n=seen(lambda z:qa.own_text(z,"Test advertisement") or qa.only_control(z,"Open chat history and menu"),
           "STARTUP")
    qa.close_known_startup_dialog(SER,n)
    tags,_=qa.local_inventory(SER)
    must(not tags,"INITIAL_MODEL_PRESENT")
    if tags is None:
        start=qa.settings_engine_seed(SER)
        must(start.get("status")=="PASS","OWNED_START")
    for _ in range(10):
        tags,_=qa.local_inventory(SER)
        if tags==set() and qa.model_diag(SER).get("app_ollama_service_present") is True:
            break
        must(not tags,"INITIAL_MODEL_PRESENT")
        time.sleep(2)
    else:
        raise Hold("OWNED_INVENTORY")
    remote="/sdcard/Download/"+qa.MODEL_FIXTURE_NAME
    q.adb("-s",SER,"push",str(path),remote,timeout=20)
    must(shell("sha256sum",remote).split()[:1]==[TOY],"FIXTURE_GUEST_HASH")
    n=seen(lambda z:qa.only_control(z,"Open chat history and menu"),"CHAT_MENU")
    qa.tap(SER,qa.only_control(n,"Open chat history and menu"))
    n=seen(lambda z:qa.only_control(z,"Models"),"MODEL_MENU")
    qa.tap(SER,qa.only_control(n,"Models"))
    seen(lambda z:qa.own_text(z,"Models"),"MODEL_PAGE")
    imp=qa.import_control(SER)
    must(imp is not None,"MODEL_IMPORT_CONTROL")
    qa.tap(SER,imp)
    ok,_=qa.local_picker_file(SER,qa.MODEL_FIXTURE_NAME)
    must(ok,"MODEL_PICKER")
    for _ in range(20):
        tags,_=qa.local_inventory(SER)
        if tags:
            must(len(tags)==1,"MODEL_SET")
            tag=next(iter(tags))
            must(SAFE_TAG.fullmatch(tag),"MODEL_NAME")
            return tag
        time.sleep(2)
    raise Hold("MODEL_NOT_IMPORTED")

def main(a):
    stage="PINS"
    report={"status":"HELD","comparison":"UNVERIFIED","scope":"Synthetic direct offline Android comparison, not application workflow repair."}
    try:
        closure=json.loads(a.closure.read_text())
        apk=q.sha256(a.apk)
        sdk=Path(os.environ["ANDROID_HOME"])
        path=Path(os.environ["ONHAND_QA_MODEL_FIXTURE"])
        must(closure.get("source_apk")==ARM and closure.get("cpu_only_x86_probe")==apk,"PROVENANCE")
        first,retry=approved_pair()
        observations=[]
        for kind in ("COLD_RETRY","NEW_PAIR"):
            stage=kind
            with guest(sdk):
                target=a.out/kind
                target.mkdir()
                must(q.smoke(argparse.Namespace(commit=PARENT,apk_sha256=apk,apk=a.apk,out=target,
                      execute_smoke=True,disposable_offline=True))==0,"INSTALL")
                att=json.loads((target/"smoke.json").read_text())
                verify_identity(closure,att.get("checks",{}),apk,q.sha256(path))
                tag=fixture(path)
                observations.append(lane(q.adb,SER,kind,first,retry,tag,TWO_CORES,
                    lambda:owned_fingerprint(q.adb,SER,q.PACKAGE,
                                             lambda:qa.local_inventory(SER)[0]=={tag})))
        stage="ASSESSMENT"
        assessment=pair(*observations)
        category=assessment["result"]
        report.update(status="HELD" if "HOLD" in category else "MEASURED",comparison=category,
                      rates=assessment,installed_test_derivative_sha256=apk,
                      parent_arm_apk_sha256=ARM,source_commit=PARENT,fixture_sha256=TOY,
                      offline_x86_api35=True,independent_boots=True,direct_threads=TWO_CORES)
    except (Hold,OSError,ValueError,TypeError,KeyError,subprocess.SubprocessError) as exc:
        fixed=str(exc) if isinstance(exc,Hold) and re.fullmatch(r"[A-Z_]{1,50}",str(exc)) else type(exc).__name__
        report.update(stage=stage,reason=fixed)
    q.write_json(a.out/"r09-comparison.json",report)
    return report["status"]!="MEASURED"

if __name__=="__main__":
    parser=argparse.ArgumentParser()
    for key in ("closure","apk","out"):
        parser.add_argument(key,type=Path)
    args=parser.parse_args()
    args.out.mkdir(exist_ok=False,parents=True)
    raise SystemExit(main(args))
