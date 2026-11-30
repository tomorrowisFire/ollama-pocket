"""Actual isolated R052 length-limit/retry UI sequence with strict journal witness."""
import argparse,json,os,re,shlex,subprocess
from pathlib import Path
from ui_r16 import (APP,ARM,WORKFLOW,PLAN_HINT,allowed_bundle,button,field,fixture,guest,
                    locate,must,offline,open_workflow,owned_fingerprint,owned_lines,parse,
                    q,qa,SER,seen,shell,hide_keyboard)
from forward_adapter import Hold
from pin_context_fixture import SOURCE_SHA
from workflow_x86 import observe_workflow_status,journal_chain
from r18_fixture import SPEC

SCOPE="Actual owned R052 Android UI with scripted synthetic terminal frames; no native generation claim."
LOG="Run event log"
RENDER=r'onhand_r18_render_count kind=(deep|ordinary) render_count=([1-9][0-9]{0,3})(?:\s|$)'

def metric(raw,kind):
    p=parse(raw,kind)
    counts=[int(m.group(2)) for line in raw.splitlines() if len(line)<=1024
            and (m:=re.search(RENDER,line)) and m.group(1)==kind]
    must(len(counts)==1 and 1<=counts[0]<=512,"RENDER_WITNESS")
    must((p.get("mode"),p.get("http"),p.get("active"))==("explicit_false",200,2048),"WIRE")
    must(p.get("prompt_count")==counts[0] and 1<=p.get("generated",0)<=512 and p.get("stop") in ("stop","length"),"COUNT_OR_TERMINAL")
    return p|{"render_count":counts[0]}

def fixture_witness(raw):
    names=[m.group(1) for line in raw.splitlines() if len(line)<=1024
           and (m:=re.search(r'onhand_r19_fixture_only kind=(deep|ordinary)(?:\s|$)',line))]
    return names==["deep","ordinary"]

def consent(ns):
    if not qa.own_text(ns,"Start new run"):return None
    own=[x for x in ns if x.get("package")==q.PACKAGE]
    if not any(SPEC in (x.get("text") or "") for x in own):return None
    out=[x for x in own if x.get("resource-id")=="android:id/button1"
         and x.get("clickable")=="true" and x.get("enabled")=="true" and (x.get("text") or "").casefold()=="ok"]
    if len(out)!=1:return None
    r=qa.rect_of(out[0]);return ((r[0]+r[2])//2,(r[1]+r[3])//2) if r else None

def terminal(ns):
    rows=[x for x in observe_workflow_status(ns,q.PACKAGE)
          if x["state"] in ("Completed","Blocked","Paused","Cancelled") and x.get("recorded_attempts",0)>=1]
    return rows[0] if len(rows)==1 else None

def journal(ns):
    if not qa.own_text(ns,LOG):return None
    found=[p for x in ns if x.get("package")==q.PACKAGE and (p:=journal_chain(x.get("text",""),2)) is not None]
    return found[0] if len(found)==1 and found[0]["required_truncation_then_verified_retry"] else None

def run(a):
    r={"scope":SCOPE,"status":"HELD","response_mode":"SCRIPTED_TEST_ONLY"}
    stage="PINS"
    try:
        model=Path(os.environ["ONHAND_QA_MODEL_FIXTURE"]);h=q.sha256(model)
        must(h==SOURCE_SHA,"ORIGINAL_MODEL")
        sdk=Path(os.environ["ANDROID_HOME"]);cl=json.loads(a.closure.read_text());apk=q.sha256(a.apk)
        stage="INSTALL"
        with guest(sdk):
            d=a.out/"smoke";d.mkdir()
            must(q.smoke(argparse.Namespace(commit=APP,apk_sha256=apk,apk=a.apk,out=d,execute_smoke=True,disposable_offline=True))==0,"INSTALL")
            must(allowed_bundle(cl,json.loads((d/"smoke.json").read_text()).get("checks",{}),apk),"IDENTITY")
            stage="OWNED_MODEL"
            tag=fixture(model,h)
            stamp=lambda:owned_fingerprint(q.adb,SER,q.PACKAGE,lambda:qa.local_inventory(SER)[0]=={tag})
            own=stamp()
            n=seen(lambda z:qa.only_control(z,qa.APP_HOME),"HOME")
            qa.tap(SER,qa.only_control(n,qa.APP_HOME))
            stage="CONSENT"
            open_workflow()
            valid={"Model: "+tag,"Model: "+tag.removesuffix(":latest")}
            must(locate(WORKFLOW,lambda z:any(n.get("package")==q.PACKAGE and (n.get("text") or "").strip() in valid for n in z)),"MODEL_NOT_SELECTED")
            pt=locate(WORKFLOW,lambda z:field(z,PLAN_HINT));must(pt,"PLAN_FIELD");qa.tap(SER,pt)
            seen(lambda z:any(n.get("package")==q.PACKAGE and n.get("class")=="android.widget.EditText" and n.get("focused")=="true"
                              and (n.get("text") or "") in ("",PLAN_HINT) for n in z),"PLAN_FOCUS")
            for pos in range(0,len(SPEC),48):
                shell("input text "+shlex.quote(SPEC[pos:pos+48].replace(" ","%s")),timeout=25)
            hide_keyboard()
            must(locate(WORKFLOW,lambda z:field(z,SPEC),already_scoped=True,up_first=True) is not None,"PLAN_EXACT")
            button(WORKFLOW,"Start new run","START_NEW_RUN_CONTROL",already_scoped=True)
            n=seen(consent,"EXACT_CONSENT");qa.tap(SER,consent(n))
            stage="LENGTH"
            n,_=qa.wait_ui(SER,terminal,tries=65)
            raw=owned_lines();f=metric(raw,"deep")
            r["first"]=f
            must((f["stop"],f["generated"])==("length",512),"FIRST_DID_NOT_REACH_CAP")
            stage="RETRY"
            k=metric(raw,"ordinary");r["retry"]=k
            must(k["stop"]=="stop" and k["generated"]<512 and k["render_count"]>f["render_count"],"RETRY_DID_NOT_STOP")
            must(n is not None and stamp()==own and offline(),"UI_OR_ENGINE")
            done=terminal(n)
            must(done["state"]=="Completed" and done.get("complete_steps")==1 and done["recorded_attempts"]==2
                 and done.get("unmetered_attempts")==0 and done.get("reported_tokens")==512+k["generated"],"UI_METER")
            must(fixture_witness(raw),"MISSING_CONTROLLED_WITNESS")
            r["controlled_arms"]=2
            stage="JOURNAL"
            button(WORKFLOW,LOG,"JOURNAL_CONTROL",already_scoped=True)
            n=seen(journal,"EXACT_RETRY_JOURNAL")
            path=journal(n)
            r["journal"]=path
            stage="COLD"
            q.adb("-s",SER,"shell","am","force-stop",q.PACKAGE)
            must(q.launch_explicit(SER).get("status")=="PASS" and offline(),"COLD_APP")
            n=seen(lambda z:qa.own_text(z,"Test advertisement") or qa.only_control(z,"Chat tools"),"COLD_HOME")
            qa.close_known_startup_dialog(SER,n)
            open_workflow()
            must(locate(WORKFLOW,terminal,already_scoped=True)==done,"COLD_RESULT_CHANGED")
            button(WORKFLOW,LOG,"COLD_JOURNAL_CONTROL",already_scoped=True)
            n=seen(journal,"COLD_JOURNAL")
            must(journal(n)==path,"COLD_JOURNAL_CHANGED")
            r.update(status="MEASURED",cold_preserved=True,app_parent=APP,arm_parent=ARM,derivative_sha256=apk,fixture_sha256=h)
    except (Hold,OSError,TypeError,ValueError,KeyError,subprocess.SubprocessError) as e:
        r.update(stage=stage,reason=str(e) if isinstance(e,Hold) and re.fullmatch(r"[A-Z_]{1,50}",str(e)) else type(e).__name__)
    q.write_json(a.out/"r19-synthetic-ui.json",r)
    return r["status"]!="MEASURED"
if __name__=="__main__":
    p=argparse.ArgumentParser()
    for n in ("closure","apk","out"):p.add_argument(n,type=Path)
    a=p.parse_args();a.out.mkdir(exist_ok=False,parents=True)
    raise SystemExit(run(a))
