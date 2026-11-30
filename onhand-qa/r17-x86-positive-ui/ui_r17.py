"""Actual R052 approved-fixture success path, relative to exact R16d low-window witness."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
from ui_r16 import (APP,ARM,WORKFLOW,PLAN_HINT,SPEC,allowed_bundle,button,
                    confirm_plan_readback,consent,field,fixture,guest,locate,must,
                    offline,open_workflow,owned_fingerprint,owned_lines,parse,
                    q,qa,SER,seen,sha,shell_text)
from forward_adapter import Hold
from pin_context_fixture import SOURCE_SHA
from workflow_x86 import observe_workflow_status

SCOPE="Actual owned R052 Android workflow at original pinned fixture capacity; no physical or production install."
RENDER=r'onhand_r17_render_count render_count=([1-9][0-9]{0,3})(?:\s|$)'

def proof(raw):
    p=parse(raw,"deep")
    n=[int(m.group(1)) for line in raw.splitlines() if len(line)<=1024 and (m:=re.search(RENDER,line))]
    must(len(n)==1 and 129<=n[0]<=1536,"RENDER_COUNT")
    must(p.get("mode")=="explicit_false" and p.get("http")==200 and p.get("active")==2048,"POSITIVE_TRANSPORT")
    must(p.get("prompt_count")==n[0] and 0<p.get("generated",0)<=512 and p.get("stop") in ("stop","length"),
         "COUNT_OR_TERMINAL")
    p["render_count"]=n[0]
    return p

def completed(ns):
    rows=[x for x in observe_workflow_status(ns,q.PACKAGE)
          if x["state"]=="Completed" and x["complete_steps"]==1 and x.get("recorded_attempts")==1]
    if len(rows)!=1:return None
    x=rows[0]
    return x if x.get("reported_tokens",0)>0 and x.get("unmetered_attempts")==0 else None

def admitted(p):
    return p.get("stop")=="stop" and 1<=p.get("generated",0)<512

def run(a):
    r={"scope":SCOPE,"status":"HELD"}
    stage="PINS"
    try:
        p=Path(os.environ["ONHAND_QA_MODEL_FIXTURE"]);h=sha(p)
        must(h==SOURCE_SHA,"ORIGINAL_MODEL")
        sdk=Path(os.environ["ANDROID_HOME"]);cl=json.loads(a.closure.read_text());apk=q.sha256(a.apk)
        stage="INSTALL"
        with guest(sdk):
            d=a.out/"smoke";d.mkdir()
            must(q.smoke(argparse.Namespace(commit=APP,apk_sha256=apk,apk=a.apk,out=d,execute_smoke=True,disposable_offline=True))==0,"INSTALL")
            must(allowed_bundle(cl,json.loads((d/"smoke.json").read_text()).get("checks",{}),apk),"IDENTITY")
            stage="OWNED_MODEL"
            tag=fixture(p,h)
            stamp=lambda:owned_fingerprint(q.adb,SER,q.PACKAGE,lambda:qa.local_inventory(SER)[0]=={tag})
            own=stamp()
            n=seen(lambda z:qa.only_control(z,qa.APP_HOME),"HOME")
            qa.tap(SER,qa.only_control(n,qa.APP_HOME))
            stage="CONSENT"
            open_workflow()
            valid={"Model: "+tag,"Model: "+tag.removesuffix(":latest")}
            must(locate(WORKFLOW,lambda z:any(n.get("package")==q.PACKAGE and (n.get("text") or "").strip() in valid for n in z)),"MODEL_NOT_SELECTED")
            pt=locate(WORKFLOW,lambda z:field(z,PLAN_HINT))
            must(pt,"PLAN_FIELD");qa.tap(SER,pt)
            seen(lambda z:any(n.get("package")==q.PACKAGE and n.get("class")=="android.widget.EditText"
                              and n.get("focused")=="true" and (n.get("text") or "") in ("",PLAN_HINT) for n in z),"PLAN_FOCUS")
            shell_text(SPEC);confirm_plan_readback()
            button(WORKFLOW,"Start new run","START_NEW_RUN_CONTROL",already_scoped=True)
            n=seen(consent,"EXACT_CONSENT");qa.tap(SER,consent(n))
            stage="POSITIVE"
            n,_=qa.wait_ui(SER,completed,tries=55)
            wire=proof(owned_lines())
            r["wire"]=wire
            must(admitted(wire),"FIRST_OUTPUT_TRUNCATED")
            must(n is not None and stamp()==own and offline(),"WORKFLOW_NOT_COMPLETED")
            done=completed(n)
            must(done["reported_tokens"]==wire["generated"],"APP_TOKEN_DISAGREEMENT")
            r["verified_steps"]=1;r["attempts"]=1
            stage="COLD"
            q.adb("-s",SER,"shell","am","force-stop",q.PACKAGE)
            must(q.launch_explicit(SER).get("status")=="PASS" and offline(),"COLD_APP")
            n=seen(lambda z:qa.own_text(z,"Test advertisement") or qa.only_control(z,"Chat tools"),"COLD_HOME")
            qa.close_known_startup_dialog(SER,n)
            open_workflow()
            cold=locate(WORKFLOW,completed,already_scoped=True)
            must(cold==done,"COLD_RESULT_CHANGED")
            r.update(status="MEASURED",cold_preserved=True,app_parent=APP,arm_parent=ARM,derivative_sha256=apk,fixture_sha256=h)
    except (Hold,OSError,TypeError,ValueError,KeyError,subprocess.SubprocessError) as e:
        r.update(stage=stage,reason=str(e) if isinstance(e,Hold) and re.fullmatch(r"[A-Z_]{1,50}",str(e)) else type(e).__name__)
    q.write_json(a.out/"r17-positive-ui.json",r)
    return r["status"]!="MEASURED"
if __name__=="__main__":
    p=argparse.ArgumentParser()
    for n in ("closure","apk","out"):p.add_argument(n,type=Path)
    a=p.parse_args();a.out.mkdir(exist_ok=False,parents=True)
    raise SystemExit(run(a))
