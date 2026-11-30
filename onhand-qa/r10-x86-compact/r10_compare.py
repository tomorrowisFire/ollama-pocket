"""Exact synthetic first-request A/B, with no app change or raw output retention."""
import argparse
import copy
import http.client
import json
import os
from pathlib import Path
import re
import subprocess
import time
import onhand_virtual_eval as q
from android_binding import ARM,PARENT,TOY,TWO_CORES,owned_fingerprint,verify_identity
from compact_prompt import fixture,fingerprint
from controls import Observation,observe
from forward_adapter import Hold,forward,must
from payload_recipe import approved_pair
from run_pair import guest,fixture as install_fixture,SER
import onhand_qa_session as qa

SCOPE="Exact synthetic compact-suffix transport comparison; not integrated workflow or physical hardware."
PIN_COMPACT="2835a1817a52bf98819e3ad4cc5f8fd22d092e8732d8352e8294967e7eea30b9"
JAVA_TRIM="".join(chr(i) for i in range(33))

def bounded_frames(lines, terminal_status=200):
    count=0
    nonempty=False
    def watched():
        nonlocal count,nonempty
        for raw in lines:
            if len(raw)>65536:raise ValueError
            if raw.strip():
                frame=json.loads(raw)
                if not isinstance(frame,dict):raise ValueError
                msg=frame.get("message") if isinstance(frame,dict) else None
                if not isinstance(msg,dict) or not isinstance(msg.get("content"),str):raise ValueError
                text=msg["content"]
                count+=len(text.encode("utf-16-le"))//2
                if count>4000:raise ValueError
                nonempty|=bool(text.strip(JAVA_TRIM))
            yield raw
    x=observe(terminal_status,watched())
    verified=x.status==200 and x.frames>=2 and x.terminal=="STOP" and nonempty and 0<count<=4000
    return x,verified

def measure(port,body,factory=http.client.HTTPConnection):
    conn=factory("127.0.0.1",port,timeout=3)
    try:
        conn.connect()
        conn.sock.settimeout(60)
        deadline=time.monotonic()+70
        conn.request("POST","/api/chat",body=json.dumps(body,separators=(",",":"),
                      ensure_ascii=True).encode("ascii"),headers={"Accept":"application/json",
                      "Content-Type":"application/json; charset=utf-8","Connection":"close"})
        resp=conn.getresponse()
        if resp.status!=200:
            return observe(resp.status,()),False
        def lines():
            while time.monotonic()<deadline:
                if conn.sock is not None:
                    conn.sock.settimeout(max(.01,min(60,deadline-time.monotonic())))
                data=resp.readline(65537)
                if not data:return
                yield data
            raise TimeoutError
        return bounded_frames(lines())
    except (OSError,http.client.HTTPException,ValueError):
        return Observation(0,0,"UNVERIFIED",None),False
    finally:
        conn.close()

def compare(a,b):
    x,_=a
    y,valid=b
    if x!=Observation(400,0,"HTTP_ERROR",None):return "HOLD_BASELINE"
    if y==Observation(400,0,"HTTP_ERROR",None):return "BOTH_REJECTED"
    if y.status==200 and y.terminal=="STOP" and valid:return "COMPACT_MEETS_SYNTHETIC_GATE"
    if y.status==200 and y.terminal=="LENGTH_512":return "COMPACT_STREAM_TRUNCATES"
    return "HOLD_COMPACT"

def receipt(p):
    from dataclasses import asdict
    a,b=p
    return {**asdict(a),"met_synthetic_gate":b}

def main(args):
    status={"status":"HELD","comparison":"UNVERIFIED","scope":SCOPE}
    stage="PINS"
    try:
        identity=json.loads(args.closure.read_text())
        apk=q.sha256(args.apk)
        sdk=Path(os.environ["ANDROID_HOME"])
        model=Path(os.environ["ONHAND_QA_MODEL_FIXTURE"])
        bas,old=approved_pair()
        compact=fixture()
        must(fingerprint(compact)==PIN_COMPACT and q.sha256(model)==TOY,"PINS")
        outcomes=[];boot_ids=[]
        for kind,body in (("CURRENT_RETRY",old),("COMPACT_RETRY",compact)):
            stage=kind
            with guest(sdk):
                dest=args.out/kind
                dest.mkdir()
                smoke=argparse.Namespace(commit=PARENT,apk_sha256=apk,apk=args.apk,out=dest,
                    execute_smoke=True,disposable_offline=True)
                must(q.smoke(smoke)==0,"INSTALL")
                meta=json.loads((dest/"smoke.json").read_text())
                verify_identity(identity,meta.get("checks",{}),apk,q.sha256(model))
                tag=install_fixture(model)
                sample=copy.deepcopy(body)
                sample["model"]=tag
                stamp=lambda:owned_fingerprint(q.adb,SER,q.PACKAGE,lambda:qa.local_inventory(SER)[0]=={tag})
                pinned=stamp()
                with forward(q.adb,SER) as port:
                    must(stamp()==pinned,"ENGINE_CHANGED")
                    outcomes.append(measure(port,sample))
                    must(stamp()==pinned,"ENGINE_CHANGED")
                boot_ids.append(pinned[0])
        stage="ASSESSMENT"
        must(len(set(boot_ids))==2,"FRESH_PROFILES")
        category=compare(*outcomes)
        status.update(status="HELD" if category.startswith("HOLD") else "MEASURED",comparison=category,
                      source_commit=PARENT,parent_arm_apk_sha256=ARM,fixture_sha256=TOY,
                      installed_test_derivative_sha256=apk,independent_boots=True,threads=TWO_CORES,
                      request_bytes=[len(p["messages"][0]["content"].encode("utf-8")) for p in (old,compact)],
                      current_retry=receipt(outcomes[0]),compact_retry=receipt(outcomes[1]))
    except (Hold,OSError,ValueError,KeyError,TypeError,subprocess.SubprocessError) as exc:
        fixed=str(exc) if isinstance(exc,Hold) and re.fullmatch(r"[A-Z_]{1,50}",str(exc)) else type(exc).__name__
        status.update(stage=stage,reason=fixed)
    q.write_json(args.out/"r10-comparison.json",status)
    return status["status"]=="HELD"

if __name__=="__main__":
    p=argparse.ArgumentParser()
    for n in ("closure","apk","out"):p.add_argument(n,type=Path)
    a=p.parse_args();a.out.mkdir(exist_ok=False,parents=True)
    raise SystemExit(main(a))
