"""Known tiny synthetic model capacity and template diagnostics; generation forbidden."""
import argparse
from copy import deepcopy
import http.client
import json
import os
from pathlib import Path
import re
import subprocess
import onhand_qa_session as qa
import onhand_virtual_eval as q
from android_binding import ARM,PARENT,TOY,owned_fingerprint,verify_identity
from forward_adapter import Hold,forward,must
from gguf_context import read_pinned
from payload_recipe import approved_pair
from run_pair import SER,fixture,guest

SCOPE="Pinned public toy GGUF and owned runner metadata; zero-generation templates; no prompt tokens claimed."
def ask(port,method,path,body=None,factory=http.client.HTTPConnection):
    must((method,path) in (("GET","/api/ps"),("POST","/api/chat")),"ROUTE")
    if method=="POST":must(type(body) is dict and body.get("_debug_render_only") is True and body.get("stream") is False,"NO_GENERATION")
    else:must(body is None,"BODY")
    engine=factory("127.0.0.1",port,timeout=3)
    try:
        engine.connect()
        engine.sock.settimeout(65)
        serialized=None if body is None else json.dumps(body,separators=(",",":"),ensure_ascii=True).encode("ascii")
        engine.request(method,path,body=serialized,headers={"Accept":"application/json",
                       "Content-Type":"application/json; charset=utf-8","Connection":"close"})
        r=engine.getresponse()
        if r.status!=200:return r.status,None
        mime=r.getheader("Content-Type","").split(";",1)[0].lower().strip()
        must(mime=="application/json","RESPONSE_TYPE")
        raw=r.read(16385)
        must(0<len(raw)<=16384,"RESPONSE_SIZE")
        d=json.loads(raw.decode("utf-8","strict"))
        must(type(d) is dict,"RESPONSE_OBJECT")
        return r.status,d
    finally:
        engine.close()
def capacity(status,d,tag):
    if status!=200 or type(d.get("models")) is not list:return None
    rows=d["models"]
    if len(rows)!=1 or type(rows[0]) is not dict:return None
    r=rows[0]
    if not (r.get("name")==tag or r.get("model")==tag):return None
    c=r.get("context_length")
    return c if type(c) is int and 1<=c<=1_048_576 else None
def render(status,d):
    """Report derived numerical length only. Raw render is not serialized."""
    if status!=200:return {"http":status,"zero_generation":None,"rendered_bytes":None}
    must(d.get("eval_count",0)==0 and d.get("done_reason","") in (None,""),"UNEXPECTED_INFERENCE")
    dbg=d.get("_debug_info")
    must(type(dbg) is dict and type(dbg.get("rendered_template")) is str,"DEBUG_MARKER")
    message=d.get("message",{})
    must(type(message) is dict and not message.get("content") and not message.get("thinking"),"UNEXPECTED_INFERENCE")
    return {"http":status,"zero_generation":True,"rendered_bytes":len(dbg["rendered_template"].encode("utf-8"))}
def main(a):
    report={"status":"HELD","scope":SCOPE}
    stage="MODEL_HEADER"
    try:
        identity=json.loads(a.closure.read_text())
        apk=q.sha256(a.apk)
        source=Path(os.environ["ONHAND_QA_MODEL_FIXTURE"])
        meta=read_pinned(source)
        report["model_header"]=meta
        approved=approved_pair()
        stage="OWNED_COLD"
        with guest(Path(os.environ["ANDROID_HOME"])):
            dst=a.out/"local-install"
            dst.mkdir()
            must(q.smoke(argparse.Namespace(commit=PARENT,apk_sha256=apk,apk=a.apk,out=dst,
                 execute_smoke=True,disposable_offline=True))==0,"INSTALL")
            inst=json.loads((dst/"smoke.json").read_text())
            verify_identity(identity,inst.get("checks",{}),apk,q.sha256(source))
            name=fixture(source)
            def identity_stamp():return owned_fingerprint(q.adb,SER,q.PACKAGE,lambda:qa.local_inventory(SER)[0]=={name})
            owned=identity_stamp()
            obs=[]; used=[]
            stage="RENDER_ONLY"
            with forward(q.adb,SER) as port:
                for sample in approved:
                    must(identity_stamp()==owned,"ENGINE_CHANGED")
                    d=deepcopy(sample);d.update(model=name,stream=False,_debug_render_only=True)
                    code,reply=ask(port,"POST","/api/chat",d)
                    obs.append(render(code,reply))
                    code,reply=ask(port,"GET","/api/ps")
                    used.append(capacity(code,reply,name))
                    must(identity_stamp()==owned,"ENGINE_CHANGED")
            report.update(status="MEASURED" if any(x is not None for x in used) else "PARTIAL",
                          source_commit=PARENT,parent_arm_apk_sha256=ARM,fixture_sha256=TOY,
                          derivative_sha256=apk,requested_context=2048,requested_output_cap=512,
                          active_context=used,render=obs,prompt_token_counts=None)
    except (Hold,OSError,TypeError,ValueError,KeyError,subprocess.SubprocessError,http.client.HTTPException) as e:
        code=str(e) if isinstance(e,Hold) and re.fullmatch(r"[A-Z_]{1,50}",str(e)) else type(e).__name__
        report.update(stage=stage,reason=code)
    q.write_json(a.out/"r12-context.json",report)
    return report["status"]=="HELD"

if __name__=="__main__":
    p=argparse.ArgumentParser()
    for n in ("closure","apk","out"):p.add_argument(n,type=Path)
    a=p.parse_args();a.out.mkdir(exist_ok=False,parents=True)
    raise SystemExit(main(a))
