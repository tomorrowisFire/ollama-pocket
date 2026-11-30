"""Typed Ollama terminal metrics comparison; no output or error bodies retained."""
import argparse
from copy import deepcopy
import http.client
import json
import os
from pathlib import Path
import re
import subprocess
import time
import onhand_qa_session as qa
import onhand_virtual_eval as q
from android_binding import ARM,PARENT,owned_fingerprint
from context_control import PIN
from context_control_fixture import read_pinned
from control_import import fixture
from forward_adapter import Hold,forward,must
from payload_recipe import approved_pair
from r13_probe import ask,capacity
from r14_probe import identity,request,prompt_count
from run_pair import SER,guest

SCOPE="Typed generation-side prompt_eval_count, not output quality or the smaller native-chat model."
EXPECTED=(("LOW_DEFAULT",128,False),("LOW_NO_TRUNCATE",128,True),("HIGH_DEFAULT",2048,False))

def collect(code,lines):
    if code!=200:
        must(400<=code<=599,"HTTP_STATUS")
        return {"http":code,"frames":0,"stop":None,"prompt_evaluated":None,"generated":None}
    frames=0; final=None
    for line in lines:
        if not line.strip():continue
        must(final is None and frames<1024 and len(line)<=65536,"FRAME_SHAPE")
        f=json.loads(line)
        must(type(f) is dict and "error" not in f and type(f.get("done")) is bool,"FRAME_INVALID")
        frames+=1
        if not f["done"]:continue
        prompt,generation,reason=(f.get(k) for k in ("prompt_eval_count","eval_count","done_reason"))
        must(type(prompt) is int and 1<=prompt<=4096 and type(generation) is int and 1<=generation<=512
             and reason in ("stop","length"),"TERMINAL_METRIC")
        final={"http":code,"frames":frames,"stop":reason,"prompt_evaluated":prompt,"generated":generation}
    must(final is not None,"NO_TERMINAL")
    return final

def measure(port,d,factory=http.client.HTTPConnection):
    c=factory("127.0.0.1",port,timeout=3)
    try:
        c.connect(); c.sock.settimeout(65)
        c.request("POST","/api/chat",body=json.dumps(d,separators=(",",":"),ensure_ascii=True).encode("ascii"),
             headers={"Accept":"application/json","Content-Type":"application/json","Connection":"close"})
        reply=c.getresponse()
        if reply.status!=200:return collect(reply.status,())
        deadline=time.monotonic()+80
        def frames():
            while time.monotonic()<deadline:
                if c.sock is not None:c.sock.settimeout(max(.05,min(65,deadline-time.monotonic())))
                row=reply.readline(65537)
                if not row:return
                yield row
            raise TimeoutError
        return collect(200,frames())
    finally:
        c.close()

def reason(lo,no,hi):
    must(lo["metric"]["http"]==hi["metric"]["http"]==200,"DEFAULT_NOT_TERMINAL")
    lp,hp=lo["metric"]["prompt_evaluated"],hi["metric"]["prompt_evaluated"]
    must(lo["dry"]==no["dry"]==hi["dry"] and lo["dry"]>128 and hp>=lo["dry"]-2,"HIGH_CONTROL")
    must(1<=lp<=128,"LOW_METRIC_NOT_DECISIVE")
    witness=no["metric"]
    if witness["http"]==400:return "DEFAULT_CLIPPED_TRUNCATION_DISABLED_REJECTED"
    if witness["http"]==200 and witness["prompt_evaluated"]<=128:return "CLIPPED_WITH_OR_WITHOUT_REQUEST_TRUNCATION"
    return "DEFAULT_CLIPPED_EXPLICIT_CONTROL_OTHER"

def main(a):
    r={"status":"HELD","scope":SCOPE}; stage="PINS"
    try:
        closure=json.loads(a.closure.read_text())
        apk=q.sha256(a.apk);sdk=Path(os.environ["ANDROID_HOME"]);model=Path(os.environ["ONHAND_QA_MODEL_FIXTURE"])
        header=read_pinned(model);must(header["training_context"]==8192 and header["vocabulary_count"]==49152,"MODEL_HEADER")
        _,retry=approved_pair()
        rows=[];boots=[]
        for stage,ctx,disable in EXPECTED:
            with guest(sdk):
                dest=a.out/stage;dest.mkdir()
                must(q.smoke(argparse.Namespace(commit=PARENT,apk_sha256=apk,apk=a.apk,out=dest,
                     execute_smoke=True,disposable_offline=True))==0,"INSTALL")
                checks=json.loads((dest/"smoke.json").read_text()).get("checks",{})
                must(identity(closure,checks,apk),"APK_IDENTITY")
                tag=fixture(model);stamp=lambda:owned_fingerprint(q.adb,SER,q.PACKAGE,lambda:qa.local_inventory(SER)[0]=={tag})
                owned=stamp();boots.append(owned[0]);must(len(set(boots))==len(boots),"BOOT_REUSED")
                with forward(q.adb,SER) as port:
                    d=request(deepcopy(retry),tag,ctx,True)
                    if disable:d["truncate"]=False
                    debug={**deepcopy(d),"stream":False,"_debug_render_only":True}
                    dry=prompt_count(*ask(port,"POST","/api/chat",debug))
                    act=capacity(*ask(port,"GET","/api/ps"),tag)
                    must(129<=dry<=1536 and act==ctx and stamp()==owned,"ADMISSION")
                    observed=measure(port,d)
                    must(stamp()==owned,"ENGINE_CHANGED")
                rows.append({"lane":stage,"active":act,"dry":dry,"explicit_disable_truncate":disable,"metric":observed})
                r["observations"]=rows
        stage="ASSESSMENT"
        r.update(comparison=reason(*rows),status="MEASURED",model_header=header,
                 apk_sha256=apk,fixture_sha256=PIN,app_parent=PARENT,arm_parent=ARM,
                 requested_output_cap=512,independent_boots=True)
    except (Hold,OSError,TypeError,KeyError,ValueError,subprocess.SubprocessError,http.client.HTTPException) as e:
        r.update(stage=stage,reason=str(e) if isinstance(e,Hold) and re.fullmatch(r"[A-Z_]{1,50}",str(e)) else type(e).__name__)
    q.write_json(a.out/"r15-prompt-eval.json",r)
    return r["status"]!="MEASURED"

if __name__=="__main__":
    p=argparse.ArgumentParser()
    for n in ("closure","apk","out"):p.add_argument(n,type=Path)
    a=p.parse_args();a.out.mkdir(exist_ok=False,parents=True)
    raise SystemExit(main(a))
