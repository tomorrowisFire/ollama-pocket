"""Read exact finite native error category for a single owned reviewed document fixture."""
import argparse,http.client,json,os,re,subprocess
from pathlib import Path
from copy import deepcopy
import onhand_qa_session as qa
import onhand_virtual_eval as q
from ui_r16 import guest,fixture,SER
from pin_context_fixture import SOURCE_SHA
from android_binding import NATIVE,owned_fingerprint
from forward_adapter import Hold,forward,must,SAFE_TAG
from r13_probe import ask,capacity
from r14_probe import prompt_count
from r15_eval import measure
from r20_document_wire import fixture_prompt
from typed_error_contract import classify

APP="f38a4b86514c490ef4fa72597fa7b351ec95687d"
ARM="19b36b94abdc6446dcbf7c5eb95627f5c1af6b4141e7a75e85a7fe677d11bdfd"
SCOPE="Owned R053 native document-template error class comparison; no GUI, user document, ad grant, or production."
def identity(c,x,check):
    return c.get("source_apk")==ARM and c.get("cpu_only_x86_probe")==x and x!=ARM and (
        type(c.get("non_native_entries_identical")) is int and c["non_native_entries_identical"]>=200
        and set(c.get("native_digest",{}))==NATIVE and check.get("installed_apk_sha256")==x and check.get("apk_abis")==["x86_64"])
def error(port,body):
    con=http.client.HTTPConnection("127.0.0.1",port,timeout=20)
    try:
        con.request("POST","/api/chat",json.dumps(body).encode("ascii"),{"Content-Type":"application/json"})
        r=con.getresponse()
        status=r.status
        kind=classify(status,r.getheader("content-type",""),r.read(4097))
        return {"http":status,"kind":kind}
    finally:con.close()
def run(a):
    r={"scope":SCOPE,"status":"HELD"}; stage="PINS"
    try:
        p,e=fixture_prompt(a.prompt,a.estimate);model=Path(os.environ["ONHAND_QA_MODEL_FIXTURE"]);ml=q.sha256(model)
        low=Path(os.environ["ONHAND_QA_LOW_FIXTURE"]);lh=q.sha256(low)
        lf=json.loads(Path(os.environ["ONHAND_QA_LOW_CLOSURE"]).read_text())
        must(ml==SOURCE_SHA and (lf.get("source"),lf.get("derived"))==(ml,lh) and lh!=ml and
             (lf.get("context_before"),lf.get("context_after"),lf.get("rewritten_field_bytes"))==(8192,128,4),"FIXTURE")
        target=json.loads(a.target.read_text());must((target.get("commit"),target.get("apk_sha256"))==(APP,ARM),"TARGET")
        x=q.sha256(a.apk);c=json.loads(a.closure.read_text());sdk=Path(os.environ["ANDROID_HOME"])
        stage="INSTALL"
        with guest(sdk):
            d=a.out/"smoke";d.mkdir()
            must(q.smoke(argparse.Namespace(commit=APP,apk_sha256=x,apk=a.apk,out=d,execute_smoke=True,disposable_offline=True))==0,"INSTALL")
            must(identity(c,x,json.loads((d/"smoke.json").read_text()).get("checks",{})),"APK_IDENTITY")
            stage="OWNED_MODEL";tag=fixture(low,lh);must(SAFE_TAG.fullmatch(tag),"MODEL")
            stamp=lambda:owned_fingerprint(q.adb,SER,q.PACKAGE,lambda:qa.local_inventory(SER)[0]=={tag})
            owned=stamp()
            with forward(q.adb,SER) as port:
                stage="RENDER"
                body={"model":tag,"messages":[{"role":"user","content":p}],"stream":True,"keep_alive":"5m",
                      "truncate":False,"options":{"num_ctx":2048,"num_gpu":0,"num_predict":256,"num_thread":2}}
                dry_body=deepcopy(body);dry_body.update(stream=False,_debug_render_only=True)
                rendered=prompt_count(*ask(port,"POST","/api/chat",dry_body))
                must(capacity(*ask(port,"GET","/api/ps"),tag)==128 and 129<=rendered<=1536 and stamp()==owned,"ACTIVE_CONTEXT")
                r.update(active=128,rendered=rendered)
                stage="CONTEXT_ERROR"
                v=error(port,body);r["low_context"]=v
                must(v=={"http":400,"kind":"KNOWN_CONTEXT_LIMIT"} and stamp()==owned,"CONTEXT_SHAPE")
                stage="OPTIONS_ERROR"
                bad=deepcopy(body);bad["top_logprobs"]=21
                m=error(port,bad);r["options_control"]=m
                must(m=={"http":400,"kind":"KNOWN_OPTIONS"} and stamp()==owned,"OPTIONS_SHAPE")
                stage="ORDINARY_CONTROL"
                short={"model":tag,"messages":[{"role":"user","content":"Say hello."}],"stream":True,"keep_alive":"5m",
                       "options":{"num_ctx":2048,"num_gpu":0,"num_predict":32,"num_thread":2}}
                control=measure(port,short);r["ordinary"]=control
                must(control["http"]==200 and 1<=control.get("prompt_evaluated",0)<=128 and
                     control.get("stop") in ("stop","length") and 1<=control.get("generated",0)<=32 and stamp()==owned,"ORDINARY_CONTROL")
        r.update(status="MEASURED",app_parent=APP,arm_parent=ARM,derivative_sha256=x,model_sha256=ml)
    except (Hold,OSError,TypeError,KeyError,ValueError,subprocess.SubprocessError,http.client.HTTPException) as err:
        r.update(stage=stage,reason=str(err) if isinstance(err,Hold) and re.fullmatch(r"[A-Z_]{1,50}",str(err)) else type(err).__name__)
    q.write_json(a.out/"r22-typed-document-error.json",r)
    return r["status"]!="MEASURED"
if __name__=="__main__":
    p=argparse.ArgumentParser()
    for n in ("target","closure","apk","prompt","estimate","out"):p.add_argument(n,type=Path)
    a=p.parse_args();a.out.mkdir(exist_ok=False,parents=True);raise SystemExit(run(a))
