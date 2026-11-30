"""Actual reviewed Knowledge UI only, with exact synthetic local source; never a reward flow."""
import argparse,json,os,re,shlex,subprocess
from pathlib import Path
from r21_fixture import TITLE,TEXT,QUERY,QUESTION,chunks,reviewed
from ui_r16 import button,fixture,guest,locate,offline,owned_fingerprint,owned_lines,seen
from ui_r16 import q,qa,SER
from workflow_x86 import field,hide_keyboard
from pin_context_fixture import SOURCE_SHA
from run_pair import shell
from android_binding import NATIVE
from forward_adapter import Hold,must

APP="f4dfbcc95e1fd2f4fb9aaccb10517449f47bf6b3"
SCOPE="Owned R054a Android reviewed Knowledge input-fit guidance and successful control; no document-batch UI, ads, or physical device."
SCREEN="Knowledge library"
CARD=SCREEN+" · Search private sources and review evidence-linked answers."
NOTICE="AI answer: citation IDs indicate only that an excerpt was supplied. They do not prove a claim, factual accuracy, or OCR accuracy."
FAILED="This model cannot read the full reviewed input. No answer was completed. Shorten the input or use a model that can read more text at once."
ROWS={
    "request":r'onhand_r21_request kind=knowledge truncate=(default|explicit_false|explicit_true) status=([1-5][0-9]{2})(?:\s|$)',
    "context":r'onhand_r21_context kind=knowledge active=([1-9][0-9]{0,5})(?:\s|$)',
    "render":r'onhand_r21_render_count render_count=([1-9][0-9]{0,3})(?:\s|$)',
    "terminal":r'onhand_r21_terminal kind=knowledge prompt_count=([1-9][0-9]{0,3}) generated=([0-9]{1,4}) reason=(stop|length|other)(?:\s|$)'
}
def observation(raw):
    must(type(raw) is str and len(raw)<=2_000_000,"LOG_BOUNDS")
    rows={k:[m.groups() for ln in raw.splitlines() if len(ln)<=1024 and (m:=re.search(p,ln))]
          for k,p in ROWS.items()}
    must(all(len(x)<=1 for x in rows.values()) and all(len(rows[k])==1 for k in ("request","context","render")),
         "WIRE_AMBIGUOUS")
    mode,http=rows["request"][0]
    out={"truncate":mode,"http":int(http),"active":int(rows["context"][0][0]),"render":int(rows["render"][0][0])}
    if rows["terminal"]:
        inp,outp,reason=rows["terminal"][0]
        out.update(evaluated=int(inp),generated=int(outp),terminal=reason)
    return out
def at(n):
    return [x for x in n if x.get("package")==q.PACKAGE]
def has_value(n,s):
    return any((x.get("text") or "")==s for x in at(n))
def value(s):
    return lambda ns:has_value(ns,s)
def review_id(ns):
    matches={m.group(1) for x in at(ns) if (m:=re.fullmatch(r"Source ID: ([A-Za-z0-9_-]{1,64})",x.get("text") or ""))}
    return next(iter(matches)) if len(matches)==1 else None
def saved_source(ns,source_id):
    return qa.only_control(ns,TITLE+" · "+source_id)
def click(label,code):
    button(SCREEN,label,code,already_scoped=True)
def open_knowledge():
    n=seen(lambda ns:qa.only_control(ns,"Chat tools"),"CHAT_TOOLS")
    qa.tap(SER,qa.only_control(n,"Chat tools"))
    button("AI workbench",CARD,"KNOWLEDGE_CARD")
    seen(lambda ns:qa.own_text(ns,SCREEN),"KNOWLEDGE_SCREEN")
def readback(s):
    return locate(SCREEN,lambda n:field(n,s),already_scoped=True,up_first=True)
def type_reviewed(hint,s):
    p=readback(hint)
    must(p,"MISSING_OWNED_INPUT")
    qa.tap(SER,p)
    seen(lambda n:any(x.get("class")=="android.widget.EditText" and x.get("focused")=="true" and x.get("text") in ("",hint) for x in at(n)),"FIELD_NOT_FOCUSED")
    for part in chunks(s):
        shell("input text "+shlex.quote(part.replace(" ","%s")),timeout=18)
    hide_keyboard()
    must(readback(s),"INPUT_READBACK")
def add_source():
    must(locate(SCREEN,value("No sources saved.")),"EXPECTED_EMPTY_LIBRARY")
    click("Add text snapshot","ADD")
    type_reviewed("Title",TITLE);type_reviewed("Source text",TEXT)
    click("Review exact snapshot","REVIEW_SOURCE")
    must(locate(SCREEN,value(TEXT),already_scoped=True),"SNAPSHOT_NOT_EXACT")
    source_id=locate(SCREEN,review_id,already_scoped=True,up_first=True)
    must(source_id,"REVIEW_SOURCE_ID")
    click("Save","SAVE_SOURCE")
    seen(value("Saved and verified."),"SAVE_NOT_VERIFIED")
    must(locate(SCREEN,lambda n:saved_source(n,source_id),already_scoped=True,up_first=True),"SOURCE_NOT_SAVED")
    return source_id
def ask(tag,source_id):
    click("Ask using knowledge","ASK")
    valid={"Model: "+tag,"Model: "+tag.removesuffix(":latest")}
    must(locate(SCREEN,lambda n:any(x.get("text") in valid for x in at(n)),already_scoped=True,up_first=True),"WRONG_MODEL")
    type_reviewed("Exact query (up to 120 UTF-16 units)",QUERY)
    type_reviewed("Question",QUESTION)
    click("Review exact snapshot","REVIEW_QUESTION")
    must(locate(SCREEN,value(reviewed(source_id)),already_scoped=True),"EXACT_QUESTION_NOT_REVIEWED")
    click("Generate local answer","GENERATE")
def build_identity(c,apk,check,arm):
    return c.get("source_apk")==arm and c.get("cpu_only_x86_probe")==apk and apk!=arm and (
        type(c.get("non_native_entries_identical")) is int and c["non_native_entries_identical"]>=200
        and set(c.get("native_digest",{}))==NATIVE and check.get("installed_apk_sha256")==apk and check.get("apk_abis")==["x86_64"])
def wire_matches(w,ctx):
    if w.get("active")!=ctx or w.get("truncate")!="explicit_false" or not 129<=w.get("render",0)<=1536:return False
    if ctx==128:return w.get("http")==400 and "terminal" not in w
    return (w.get("http")==200 and w.get("terminal")=="stop" and 1<=w.get("generated",0)<512 and w.get("evaluated")==w["render"])
def answer_ui(n):
    ns=at(n)
    return any("Known citation IDs: K1" in (x.get("text") or "") for x in ns) and qa.own_text(n,NOTICE)
def import_owned_fixture(path,hash_,*,run_import=fixture,snapshot=None,pause=None,tap=None,close=None):
    # Both observations and inputs are limited to exact controls on this wiped app.
    if snapshot is None:snapshot=lambda:qa.ui_nodes(SER)
    if pause is None:
        from time import sleep as pause
    if tap is None:tap=lambda point:qa.tap(SER,point)
    if close is None:close=lambda nodes:qa.close_known_startup_dialog(SER,nodes)
    try:return run_import(path,hash_)
    except Hold as err:
        if str(err)!="CHAT_MENU":raise
    clicked=False
    for attempt in range(8):
        nodes=snapshot()
        owned=at(nodes)
        if qa.only_control(owned,"Open chat history and menu"):
            return run_import(path,hash_)
        if not clicked:
            if has_value(owned,"Test advertisement"):
                clicked=close(owned)
            elif has_value(owned,qa.LOCALES["en"][4]) and (home:=qa.only_control(owned,qa.APP_HOME)):
                tap(home);clicked=True
        if attempt<7:pause(.65)
    raise Hold("CHAT_MENU_KNOWN_CONTROL_NOT_STABLE" if clicked else "CHAT_MENU_NO_OWNED_RECOVERY")

def control(a,model,hash_,ctx,apk,arm,c,metrics):
    sdk=Path(os.environ["ANDROID_HOME"])
    with guest(sdk):
        d=a.out/f"smoke-{ctx}";d.mkdir()
        must(q.smoke(argparse.Namespace(commit=APP,apk_sha256=apk,apk=a.apk,out=d,execute_smoke=True,disposable_offline=True))==0,"INSTALL")
        must(build_identity(c,apk,json.loads((d/"smoke.json").read_text()).get("checks",{}),arm),"APK_IDENTITY")
        tag=import_owned_fixture(model,hash_)
        stamp=lambda:owned_fingerprint(q.adb,SER,q.PACKAGE,lambda:qa.local_inventory(SER)[0]=={tag})
        start=stamp()
        n=seen(lambda z:qa.only_control(z,qa.APP_HOME),"HOME")
        qa.tap(SER,qa.only_control(n,qa.APP_HOME))
        must(offline(),"NOT_OFFLINE")
        open_knowledge();source_id=add_source();ask(tag,source_id)
        result,_=qa.wait_ui(SER,(lambda n:has_value(n,FAILED)) if ctx==128 else (lambda n:qa.own_text(n,NOTICE)),tries=56)
        w=observation(owned_lines())
        metrics["wire"]=w
        must(wire_matches(w,ctx),"WIRE_DID_NOT_MATCH")
        must(result is not None and stamp()==start and offline(),"TERMINAL_UI")
        if ctx==128:
            must(not qa.own_text(result,NOTICE) and locate(SCREEN,lambda n:qa.only_control(n,"Generate local answer"),already_scoped=True),"NOT_RETURNED_TO_REVIEW")
        else:
            must(locate(SCREEN,answer_ui,already_scoped=True,up_first=True),"KNOWN_CITATION_NOT_SHOWN")
        metrics["correct_ui"]=True
        q.adb("-s",SER,"shell","am","force-stop",q.PACKAGE)
        must(q.launch_explicit(SER).get("status")=="PASS" and offline(),"COLD_APP")
        n=seen(lambda z:qa.own_text(z,"Test advertisement") or qa.only_control(z,"Chat tools"),"COLD_HOME")
        qa.close_known_startup_dialog(SER,n)
        open_knowledge()
        must(locate(SCREEN,lambda n:saved_source(n,source_id),already_scoped=True) and
             not qa.own_text(qa.ui_nodes(SER),NOTICE),"COLD_SOURCE_STATE")
        metrics["cold_source_only"]=True
def run(a):
    r={"scope":SCOPE,"status":"HELD"};stage="PINS"
    try:
        target=json.loads(a.target.read_text());arm=target["apk_sha256"]
        must(target.get("commit")==APP and re.fullmatch(r"[a-f0-9]{64}",arm),"TARGET")
        orig=Path(os.environ["ONHAND_QA_MODEL_FIXTURE"]);low=Path(os.environ["ONHAND_QA_LOW_FIXTURE"])
        proof=json.loads(Path(os.environ["ONHAND_QA_LOW_CLOSURE"]).read_text())
        a0=q.sha256(orig);l0=q.sha256(low);apk=q.sha256(a.apk);c=json.loads(a.closure.read_text())
        must(a0==SOURCE_SHA and a0!=l0 and (proof.get("source"),proof.get("derived"))==(a0,l0)
             and (proof.get("context_before"),proof.get("context_after"),proof.get("rewritten_field_bytes"))==(8192,128,4),"FIXTURE")
        arms=[];r["observations"]=arms
        for ctx,f,h in ((128,low,l0),(2048,orig,a0)):
            stage="LOW_UI" if ctx==128 else "FULL_UI"
            row={"fixture_capacity":ctx};arms.append(row)
            control(a,f,h,ctx,apk,arm,c,row)
        must(arms[0]["wire"]["render"]==arms[1]["wire"]["render"] or
             abs(arms[0]["wire"]["render"]-arms[1]["wire"]["render"])<=12,"DISPARATE_TOKENIZATION")
        r.update(status="MEASURED",app_parent=APP,arm_parent=arm,derivative_sha256=apk,model_sha256=a0)
    except (Hold,OSError,KeyError,TypeError,ValueError,subprocess.SubprocessError) as err:
        r.update(stage=stage,reason=str(err) if isinstance(err,Hold) and re.fullmatch(r"[A-Z_]{1,50}",str(err)) else type(err).__name__)
    q.write_json(a.out/"r23-knowledge-guidance.json",r)
    return r["status"]!="MEASURED"
if __name__=="__main__":
    p=argparse.ArgumentParser()
    for n in ("target","closure","apk","out"):p.add_argument(n,type=Path)
    a=p.parse_args();a.out.mkdir(exist_ok=False,parents=True);raise SystemExit(run(a))
