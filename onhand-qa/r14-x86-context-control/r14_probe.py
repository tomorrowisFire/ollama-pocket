"""Three exact offline boots; one unchanged retry and one matched padded control pair."""
import argparse
from copy import deepcopy
import json
import os
from pathlib import Path
import re
import subprocess
import http.client
import onhand_qa_session as qa
import onhand_virtual_eval as q
from android_binding import ARM,PARENT,NATIVE,owned_fingerprint
from context_control import PIN,classify
from context_control_fixture import read_pinned
from control_import import fixture
from forward_adapter import Hold,forward,must
from payload_recipe import approved_pair
from r13_probe import ask,capacity
from r10_compare import measure
from run_pair import SER,guest

SCOPE="Exact retry in the larger offline test model and matched padded-only native context comparison. Not app UI or production."

def identity(closure,checks,apk):
    if not re.fullmatch(r"[a-f0-9]{64}",apk) or apk==ARM:return False
    digests=closure.get("native_digest",{})
    return (closure.get("source_apk")==ARM and closure.get("non_native_entries_identical")==753
            and closure.get("cpu_only_x86_probe")==apk and type(digests) is dict and set(digests)==NATIVE
            and all(type(x) is str and re.fullmatch(r"[a-f0-9]{64}",x) for x in digests.values())
            and checks.get("installed_apk_sha256")==apk and checks.get("apk_abis")==["x86_64"])

def prompt_count(status,data):
    must(status==200 and type(data) is dict,"GO_DRY_STATUS")
    dbg=data.get("_debug_info");msg=data.get("message",{})
    must(type(dbg) is dict and not dbg.get("rendered_template")
         and type(dbg.get("qa_go_template_prompt_tokens")) is int,"GO_TOKEN_ONLY_MARKER")
    must(type(msg) is dict and not msg.get("content") and not msg.get("thinking")
         and data.get("eval_count",0)==0 and not data.get("done_reason"),"UNEXPECTED_GENERATION")
    return dbg["qa_go_template_prompt_tokens"]

def request(retry,tag,c,pad):
    d=deepcopy(retry);d["model"]=tag;d["options"]["num_ctx"]=c
    if pad:
        d["messages"][0]["content"]+="\n\nSynthetic QA padding (not a new instruction):"+" pebble"*160
    return d

def run(a):
    r={"status":"HELD","scope":SCOPE}
    stage="PINS"
    try:
        closure=json.loads(a.closure.read_text())
        apk=q.sha256(a.apk); sdk=Path(os.environ["ANDROID_HOME"]); model=Path(os.environ["ONHAND_QA_MODEL_FIXTURE"])
        r["model_header"]=read_pinned(model)
        _,retry=approved_pair()
        observations=[]; boots=[]
        for stage,ctx,pad in (("EXACT_HIGH",2048,False),("PADDED_LOW",128,True),("PADDED_HIGH",2048,True)):
            with guest(sdk):
                dest=a.out/stage;dest.mkdir()
                must(q.smoke(argparse.Namespace(commit=PARENT,apk_sha256=apk,apk=a.apk,out=dest,
                     execute_smoke=True,disposable_offline=True))==0,"INSTALL")
                sm=json.loads((dest/"smoke.json").read_text())
                must(identity(closure,sm.get("checks",{}),apk),"APK_IDENTITY")
                tag=fixture(model)
                stamp=lambda:owned_fingerprint(q.adb,SER,q.PACKAGE,lambda:qa.local_inventory(SER)[0]=={tag})
                owned=stamp(); boots.append(owned[0]); must(len(set(boots))==len(boots),"BOOT_REUSED")
                with forward(q.adb,SER) as port:
                    d=request(retry,tag,ctx,pad)
                    preview=deepcopy(d);preview.update(stream=False,_debug_render_only=True)
                    must(stamp()==owned,"ENGINE_CHANGED")
                    n=prompt_count(*ask(port,"POST","/api/chat",preview))
                    active=capacity(*ask(port,"GET","/api/ps"),tag)
                    must(active==ctx,"ACTIVE_CONTEXT")
                    must(1<=n<=1536 and (not pad or n>128),"PROMPT_MARGIN")
                    if stage=="PADDED_HIGH":must(n==observations[-1]["prompt_tokens"],"PROMPT_DRIFT")
                    must(stamp()==owned,"ENGINE_CHANGED")
                    reading,_=measure(port,d)
                    must(stamp()==owned,"ENGINE_CHANGED")
                    terminal=reading.terminal in ("STOP","LENGTH_512")
                    observations.append(dict(requested=ctx,active=active,http=reading.status,
                         frames=reading.frames,prompt_tokens=n,cap=512,fixture=PIN,sha=apk,terminal=terminal))
                r[stage.lower()]=observations[-1]
        stage="ASSESSMENT"; comparison=classify(observations[1:])
        exact=observations[0]
        must((exact["http"]==200 and exact["terminal"] and exact["frames"]>=1) or
             (400<=exact["http"]<=599 and exact["frames"]==0 and not exact["terminal"]),"EXACT_UNVERIFIED")
        must(not comparison.startswith("HELD"),"COMPARISON_UNVERIFIED")
        r.update(status="MEASURED",model_sha256=PIN,source_commit=PARENT,parent_arm_apk_sha256=ARM,
                 derivative_sha256=apk,comparison=comparison,independent_boots=True,added_special_tokens=False,template_route="GO_TEMPLATE")
    except (Hold,OSError,ValueError,KeyError,TypeError,subprocess.SubprocessError,http.client.HTTPException) as e:
        r.update(stage=stage,reason=str(e) if isinstance(e,Hold) and re.fullmatch(r"[A-Z_]{1,50}",str(e)) else type(e).__name__)
    q.write_json(a.out/"r14-context.json",r)
    return r["status"]!="MEASURED"

if __name__=="__main__":
    p=argparse.ArgumentParser()
    for n in ("closure","apk","out"):p.add_argument(n,type=Path)
    a=p.parse_args();a.out.mkdir(exist_ok=False,parents=True)
    raise SystemExit(run(a))
