"""Exact R052 app-owned offline MainActivity UI: no direct chat requests."""
import argparse
import json
import os
from pathlib import Path
import re
import shlex
import subprocess
import time
import onhand_qa_session as qa
import onhand_virtual_eval as q
from android_binding import NATIVE,owned_fingerprint
from forward_adapter import Hold,must
from pin_context_fixture import SOURCE_SHA,sha
from prepare_request_observer import DEEP,ORDINARY
from run_pair import SER,guest,shell
from ui_fixture_import import fixture
from workflow_x86 import field,hide_keyboard,observe_workflow_status,ordinary_completed_reply

APP="79f920069ecd5f5ab37a13c35130d8fce06eda1d"
ARM="647bfed4952e089972123b902f79b04a1a72f50c9ca31b49bb88997c9f08ea03"
WORKFLOW="Local workflow"
SPEC=DEEP+" | @minchars:1"
ROWS={
 "request":r'onhand_r16_request kind=(deep|ordinary) truncate=(default|explicit_false|explicit_true) status=([1-5]\d{2})(?:\s|$)',
 "context":r'onhand_r16_context kind=(deep|ordinary) active=([1-9]\d{0,5})(?:\s|$)',
 "terminal":r'onhand_r16_terminal kind=(deep|ordinary) prompt_count=([1-9]\d{0,3}) generated=(\d{1,4}) reason=(stop|length|other)(?:\s|$)',
}

def parse(raw,kind):
    must(type(raw) is str and len(raw)<=2_000_000 and kind in ("deep","ordinary"),"LOG_SCOPE")
    rows={k:[] for k in ROWS}
    for s in raw.splitlines():
        if len(s)>1024:continue
        for k,pattern in ROWS.items():
            m=re.search(pattern,s)
            if m and m.group(1)==kind:rows[k].append(list(m.groups()[1:]))
    must(all(len(x)<=1 for x in rows.values()),"AMBIGUOUS_MARKER")
    result={}
    if rows["request"]:
        mode,code=rows["request"][0];result.update(mode=mode,http=int(code))
    if rows["context"]:result["active"]=int(rows["context"][0][0])
    if rows["terminal"]:
        p,n,r=rows["terminal"][0];result.update(prompt_count=int(p),generated=int(n),stop=r)
    return result

def seen(f,why,tries=16):
    n,_=qa.wait_ui(SER,f,tries=tries)
    must(n is not None,why)
    return n

def scroll_box(ns):
    own=[n for n in ns if n.get("package")==q.PACKAGE]
    rs={qa.rect_of(n) for n in own if n.get("scrollable")=="true" and n.get("class","").endswith("ScrollView")}
    return min((r for r in rs if r and r[2]-r[0]>=160 and r[3]-r[1]>=150),
               key=lambda r:((r[2]-r[0])*(r[3]-r[1]),r),default=None)

def locate(title,f,*,up_first=False,already_scoped=False,read=None,swipe=None,sleep=time.sleep):
    # A scroll can move the heading away. Latch the exact on-screen title
    # for this one operation; never reuse from another screen or app package.
    if read is None:read=lambda:qa.ui_nodes(SER)
    if swipe is None:swipe=lambda x,y,z:shell("input","swipe",str(x),str(y),str(x),str(z),"330",timeout=8)
    scoped=already_scoped
    for up in (up_first,not up_first):
        last=None
        for _ in range(10):
            ns=read()
            own=[n for n in ns if n.get("package")==q.PACKAGE]
            if not own:return None
            if qa.own_text(ns,title):scoped=True
            if not scoped:return None
            out=f(ns)
            if out is not None and out is not False:return out
            box=scroll_box(ns)
            if box is None:break
            key=tuple((n.get("text"),n.get("content-desc"),n.get("bounds")) for n in own)
            if key==last:break
            last=key
            x1,y1,x2,y2=box;x=x1+4*(x2-x1)//5
            top=y1+(y2-y1)//5;bottom=y2-(y2-y1)//5
            swipe(x,top if up else bottom,bottom if up else top)
            sleep(.38)
    return None

def button(title,label,reason,*,already_scoped=False):
    p=locate(title,lambda n:qa.only_control(n,label),already_scoped=already_scoped)
    must(p,reason)
    qa.tap(SER,p)

def open_workflow():
    n=seen(lambda z:qa.only_control(z,"Chat tools"),"WORKBENCH_MISSING")
    qa.tap(SER,qa.only_control(n,"Chat tools"))
    button("AI workbench","Automation · Build local workflows and review AI conference reports.","WORKBENCH_AUTOMATION")
    n=seen(lambda z:qa.android_picker_choice(z,"Automation",WORKFLOW)[0] is not None,"WORKFLOW_CHOICE")
    qa.tap(SER,qa.android_picker_choice(n,"Automation",WORKFLOW)[0])
    seen(lambda z:qa.own_text(z,WORKFLOW),"WORKFLOW_SCREEN")

def input_chunks(s):
    must(s in (SPEC,ORDINARY),"SYNTHETIC_INPUT_ONLY")
    if s==ORDINARY:return (ORDINARY,)
    parts=(DEEP.removesuffix(" pebble"*160),)+(" pebble"*8,)*20+(" | @minchars:1",)
    must("".join(parts)==s and all(1<=len(i)<=64 for i in parts),"PLAN_CHUNKS")
    return parts

def shell_text(s,write=shell):
    for part in input_chunks(s):
        write("input text "+shlex.quote(part.replace(" ","%s")),timeout=25)

PLAN_HINT="Prompt | verifier (one step per line)"

def plan_field_state(ns):
    own=[n for n in ns if n.get("package")==q.PACKAGE and n.get("class")=="android.widget.EditText"
         and n.get("enabled")=="true"]
    if len(own)!=1:return "PLAN_NOT_VISIBLE"
    v=own[0].get("text") or ""
    if v in ("",PLAN_HINT):return "PLAN_EMPTY"
    if v==SPEC:return "PLAN_EXACT"
    if SPEC.startswith(v):return "PLAN_PREFIX_ONLY"
    return "PLAN_NONEXACT"

def confirm_plan_readback():
    # The soft keyboard can push the long multiline edit control out of the viewport.
    hide_keyboard()
    final="PLAN_NOT_VISIBLE"
    def review(ns):
        nonlocal final
        state=plan_field_state(ns)
        if state=="PLAN_EXACT":return True
        if state!="PLAN_NOT_VISIBLE":final=state
        return None
    must(locate(WORKFLOW,review,already_scoped=True,up_first=True) is True,final)

def consent(n):
    if not qa.own_text(n,"Start new run"):return None
    own=[x for x in n if x.get("package")==q.PACKAGE]
    if not any(SPEC in (x.get("text") or "") for x in own):return None
    out=[x for x in own if x.get("resource-id")=="android:id/button1" and x.get("clickable")=="true"
         and x.get("enabled")=="true" and (x.get("text") or "").casefold()=="ok"]
    if len(out)!=1:return None
    r=qa.rect_of(out[0]);return ((r[0]+r[2])//2,(r[1]+r[3])//2) if r else None

def blocked(ns):
    r=[u for u in observe_workflow_status(ns,q.PACKAGE)
       if u["state"]=="Blocked" and u["complete_steps"]==0 and u.get("recorded_attempts")==1]
    return r[0] if len(r)==1 else None

def allowed_bundle(closure,check,apk):
    return (closure.get("source_apk")==ARM and closure.get("cpu_only_x86_probe")==apk
            and isinstance(closure.get("non_native_entries_identical"),int) and closure["non_native_entries_identical"]>=200
            and set(closure.get("native_digest",{}))==NATIVE
            and apk!=ARM and re.fullmatch(r"[0-9a-f]{64}",apk) and check.get("installed_apk_sha256")==apk
            and check.get("apk_abis")==["x86_64"])

def offline(read=shell):
    # Read-only check; the pinned guest launcher already configures the radio state.
    return [read("settings","get","global",key).strip()
            for key in ("airplane_mode_on","wifi_on","mobile_data")]==["1","0","0"]

def owned_lines():
    pid=shell("pidof",q.PACKAGE).strip()
    must(re.fullmatch(r"[1-9][0-9]{0,7}",pid),"OWNED_PID")
    return q.adb("-s",SER,"logcat","--pid="+pid,"-b","main","-d","-v","raw","-s",
                 "AIinPocket:I","*:S",timeout=10)

def main(a):
    r={"status":"HELD","scope":"Owned synthetic R052 Android app UI, isolated x86 derivative; no product install."}
    stage="PINS"
    try:
        proof=json.loads(a.fixture_receipt.read_text())
        m=Path(os.environ["ONHAND_QA_MODEL_FIXTURE"]); h=sha(m)
        must(proof.get("source")==SOURCE_SHA and proof.get("derived")==h and h!=SOURCE_SHA and proof.get("size_unchanged") is True
             and (proof.get("context_before"),proof.get("context_after"),proof.get("rewritten_field_bytes"))==(8192,128,4),"FIXTURE_CLOSURE")
        sdk=Path(os.environ["ANDROID_HOME"]);cl=json.loads(a.closure.read_text());apk=q.sha256(a.apk)
        stage="INSTALL"
        with guest(sdk):
            out=a.out/"smoke";out.mkdir()
            must(q.smoke(argparse.Namespace(commit=APP,apk_sha256=apk,apk=a.apk,out=out,execute_smoke=True,disposable_offline=True))==0,"INSTALL")
            must(allowed_bundle(cl,json.loads((out/"smoke.json").read_text()).get("checks",{}),apk),"IDENTITY")
            stage="OWNED_MODEL"
            tag=fixture(m,h)
            stamp=lambda:owned_fingerprint(q.adb,SER,q.PACKAGE,lambda:qa.local_inventory(SER)[0]=={tag})
            owned=stamp()
            n=seen(lambda z:qa.only_control(z,qa.APP_HOME),"HOME")
            qa.tap(SER,qa.only_control(n,qa.APP_HOME))
            stage="UI_CONSENT"
            open_workflow()
            valid={"Model: "+tag,"Model: "+tag.removesuffix(":latest")}
            must(locate(WORKFLOW,lambda z:any(n.get("package")==q.PACKAGE and (n.get("text") or "").strip() in valid for n in z)),
                 "MODEL_NOT_SELECTED")
            p=locate(WORKFLOW,lambda z:field(z,PLAN_HINT))
            must(p,"PLAN_FIELD");qa.tap(SER,p)
            seen(lambda z:any(n.get("package")==q.PACKAGE and n.get("class")=="android.widget.EditText"
                                and n.get("focused")=="true" and (n.get("text") or "") in ("",PLAN_HINT)
                                for n in z),"PLAN_FOCUS")
            shell_text(SPEC)
            confirm_plan_readback()
            button(WORKFLOW,"Start new run","START_NEW_RUN_CONTROL",already_scoped=True)
            n=seen(consent,"CONFIRMATION");qa.tap(SER,consent(n))
            stage="DEEP_BLOCKED"
            n=seen(blocked,"NOT_BLOCKED",tries=45)
            final=blocked(n)
            d=parse(owned_lines(),"deep")
            must(d=={"mode":"explicit_false","http":400,"active":128} and stamp()==owned and offline(),"DEEP_MARKER")
            r["deep"]=d;r["zero_verified_steps"]=True;r["only_one_attempt"]=True
            stage="COLD_RETAINED"
            q.adb("-s",SER,"shell","am","force-stop",q.PACKAGE)
            must(q.launch_explicit(SER).get("status")=="PASS" and offline(),"COLD_APP")
            n=seen(lambda z:qa.own_text(z,"Test advertisement") or qa.only_control(z,"Chat tools"),"COLD_HOME")
            qa.close_known_startup_dialog(SER,n)
            open_workflow()
            cold=locate(WORKFLOW,blocked,already_scoped=True)
            must(cold is not None,"COLD_BLOCKED")
            must(cold==final,"COLD_RESULT_CHANGED")
            r["cold_preserved"]=True
            stage="ORDINARY"
            # Back returns from the workflow dialog; default local chat remains selected.
            shell("input","keyevent","KEYCODE_BACK")
            n=seen(lambda z:qa.composer(z) is not None,"ORDINARY_COMPOSER")
            qa.tap(SER,qa.composer(n));shell_text(ORDINARY)
            n=seen(lambda z:qa.composer(z,ORDINARY) is not None and qa.only_control(z,"Send") is not None,"ORDINARY_SEND")
            qa.tap(SER,qa.only_control(n,"Send"))
            seen(ordinary_completed_reply,"ORDINARY_COMPLETED",tries=55)
            observed=parse(owned_lines(),"ordinary")
            must(observed.get("mode")=="default" and observed.get("http")==200 and observed.get("active")==128
                 and observed.get("stop") in ("stop","length") and 0<observed.get("prompt_count",0)<=128 and offline(),"ORDINARY_WITNESS")
            stamp()
            r.update(status="MEASURED",ordinary=observed,app_parent=APP,arm_parent=ARM,
                     derivative_sha256=apk,fixture_sha256=h,source_fixture_sha256=SOURCE_SHA)
    except (Hold,OSError,TypeError,ValueError,KeyError,subprocess.SubprocessError) as e:
        r.update(stage=stage,reason=str(e) if isinstance(e,Hold) and re.fullmatch(r"[A-Z_]{1,50}",str(e)) else type(e).__name__)
    q.write_json(a.out/"r16-deep-ui.json",r)
    return r["status"]!="MEASURED"

if __name__=="__main__":
    p=argparse.ArgumentParser()
    for n in ("closure","apk","fixture_receipt","out"):p.add_argument(n,type=Path)
    a=p.parse_args();a.out.mkdir(exist_ok=False,parents=True)
    raise SystemExit(main(a))
