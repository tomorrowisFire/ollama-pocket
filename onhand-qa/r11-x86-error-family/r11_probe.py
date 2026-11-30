"""One fixed, public synthetic Android QA request; no raw errors or inference output are retained."""
import argparse
import copy
import http.client
import json
import os
import re
import subprocess
from pathlib import Path
import onhand_qa_session as qa
import onhand_virtual_eval as q
from android_binding import ARM,PARENT,TOY,owned_fingerprint,verify_identity
from error_family import classify_400
from forward_adapter import Hold,forward,must
from payload_recipe import approved_pair
from run_pair import SER,fixture,guest

SCOPE="One synthetic fixed request in admitted owned offline x86 Android; typed error family only."
def measure(port,body,conn_factory=http.client.HTTPConnection):
    c=conn_factory("127.0.0.1",port,timeout=3)
    try:
        c.connect()
        c.sock.settimeout(60)
        c.request("POST","/api/chat",
                  body=json.dumps(body,separators=(",",":"),ensure_ascii=True).encode("ascii"),
                  headers={"Content-Type":"application/json; charset=utf-8","Accept":"application/json",
                           "Connection":"close"})
        r=c.getresponse()
        return {"http":r.status,**classify_400(r.status,r.getheader("Content-Type"),r.read)}
    finally:
        c.close()

def main(a):
    value={"status":"HELD","scope":SCOPE}
    stage="PINS"
    try:
        closure=json.loads(a.closure.read_text())
        apk=q.sha256(a.apk)
        sdk=Path(os.environ["ANDROID_HOME"])
        model=Path(os.environ["ONHAND_QA_MODEL_FIXTURE"])
        must(q.sha256(model)==TOY,"PUBLIC_FIXTURE")
        _,retry=approved_pair()
        must(len(retry["messages"][0]["content"].encode("utf-8"))==268,"REQUEST_PIN")
        stage="OWNED_COLD"
        with guest(sdk):
            proof=a.out/"local-install"
            proof.mkdir()
            must(q.smoke(argparse.Namespace(commit=PARENT,apk_sha256=apk,apk=a.apk,out=proof,
                 execute_smoke=True,disposable_offline=True))==0,"INSTALL")
            installed=json.loads((proof/"smoke.json").read_text())
            verify_identity(closure,installed.get("checks",{}),apk,q.sha256(model))
            tag=fixture(model)
            def stamp():
                return owned_fingerprint(q.adb,SER,q.PACKAGE,lambda:qa.local_inventory(SER)[0]=={tag})
            initial=stamp()
            candidate=copy.deepcopy(retry)
            candidate["model"]=tag
            stage="TYPED_POST"
            with forward(q.adb,SER) as port:
                must(stamp()==initial,"ENGINE_CHANGED")
                typed=measure(port,candidate)
                must(stamp()==initial,"ENGINE_CHANGED")
        value.update(status="MEASURED" if typed["http"]==400 else "HELD",source_commit=PARENT,
                      parent_arm_apk_sha256=ARM,fixture_sha256=TOY,derivative_sha256=apk,
                      request_bytes=268,direct_threads=2,owner_offline=True,observed=typed)
    except (Hold,OSError,TypeError,ValueError,KeyError,subprocess.SubprocessError,http.client.HTTPException) as e:
        code=str(e) if isinstance(e,Hold) and re.fullmatch(r"[A-Z_]{1,50}",str(e)) else type(e).__name__
        value.update(stage=stage,reason=code)
    q.write_json(a.out/"r11-typed.json",value)
    return value["status"]!="MEASURED"

if __name__=="__main__":
    p=argparse.ArgumentParser()
    for n in ("closure","apk","out"):p.add_argument(n,type=Path)
    a=p.parse_args()
    a.out.mkdir(exist_ok=False,parents=True)
    raise SystemExit(main(a))
