"""Disposable emulator transport. Never logs payloads, names, raw errors, or process IDs."""
import copy
import http.client
import re
import time
from contextlib import contextmanager
from dataclasses import asdict
from controls import Observation, observe, compare

UNVERIFIED = Observation(0,0,"UNVERIFIED",None)
SAFE_TAG = re.compile(r"imported-[0-9]{10,15}(?::latest)?\Z")
SAFE_SERIAL = re.compile(r"emulator-[0-9]{4,5}\Z")

class Hold(Exception):
    pass

def must(state, gate):
    if not state:
        raise Hold(gate)

@contextmanager
def forward(adb, serial):
    must(SAFE_SERIAL.fullmatch(serial), "SERIAL")
    raw = adb("-s",serial,"forward","tcp:0","tcp:11434",timeout=8).strip()
    must(re.fullmatch(r"[0-9]{4,5}",raw) and 1024<=int(raw)<65536, "FORWARD")
    local = "tcp:"+raw
    try:
        expected = [serial,local,"tcp:11434"]
        rows=adb("-s",serial,"forward","--list",timeout=8).splitlines()
        must(sum(row.split()==expected for row in rows)==1, "MAPPING")
        yield int(raw)
    finally:
        adb("-s",serial,"forward","--remove",local,timeout=8)
        rows=adb("-s",serial,"forward","--list",timeout=8).splitlines()
        must(not any(row.split()[:2]==[serial,local] for row in rows), "CLEANUP")

def rebind(first, retry, tag, cpu_threads):
    must(SAFE_TAG.fullmatch(tag), "MODEL")
    must(type(cpu_threads) is int and 1<=cpu_threads<=6, "THREADS")
    must(isinstance(first,dict) and isinstance(retry,dict), "SHAPE")
    keys={"model","messages","stream","keep_alive","options"}
    for obj in (first,retry):
        must(set(obj)==keys and obj["model"]=="r09-control-fixture" and
             obj["keep_alive"]=="5m" and obj["stream"] is True,"SHAPE")
        msgs=obj["messages"]
        must(len(msgs)==1 and set(msgs[0])=={"role","content"} and msgs[0]["role"]=="user"
             and isinstance(msgs[0]["content"],str) and 1<=len(msgs[0]["content"])<=2000,"MESSAGES")
        opts=obj["options"]
        must(opts=={"num_ctx":2048,"num_gpu":0,"num_predict":512,"num_thread":opts.get("num_thread")}
             and type(opts["num_thread"]) is int and 1<=opts["num_thread"]<=6,"OPTIONS")
    must(first["options"]==retry["options"] and retry["messages"][0]["content"].startswith(
        first["messages"][0]["content"]+"\n\n"),"PAYLOAD_PAIR")
    copies = [copy.deepcopy(first),copy.deepcopy(retry)]
    for item in copies:
        item["model"]=tag
        item["options"]["num_thread"]=cpu_threads
    return copies

def request(port, body, connection_factory=http.client.HTTPConnection):
    import json
    sock=connection_factory("127.0.0.1",port,timeout=3)
    try:
        sock.connect()
        sock.sock.settimeout(60)
        deadline=time.monotonic()+70
        sock.request("POST","/api/chat",body=json.dumps(body,ensure_ascii=True).encode("ascii"),headers={
            "Content-Type":"application/json; charset=utf-8","Accept":"application/json","Connection":"close"})
        res=sock.getresponse()
        if res.status!=200:
            return observe(res.status, ())
        def lines():
            while time.monotonic()<deadline:
                if sock.sock is not None:
                    sock.sock.settimeout(max(0.01,min(60,deadline-time.monotonic())))
                line=res.readline(65537)
                if not line:
                    return
                yield line
            raise TimeoutError
        return observe(res.status,lines())
    except (OSError, http.client.HTTPException,ValueError):
        return UNVERIFIED
    finally:
        sock.close()

def lane(adb, serial, kind, first, retry, tag, cpu_threads, fingerprint, request_fn=request):
    """fingerprint() must attest boot ID, owned daemon and offline state, returns private comparable tuple."""
    must(kind in {"COLD_RETRY","NEW_PAIR"}, "LANE")
    initial=fingerprint()
    must(isinstance(initial, tuple) and len(initial)==2 and all(initial), "FINGERPRINT")
    first, retry=rebind(first,retry,tag,cpu_threads)
    a=None
    r=UNVERIFIED
    with forward(adb,serial) as port:
        must(fingerprint()==initial, "ENGINE_CHANGED")
        if kind=="NEW_PAIR":
            a=request_fn(port,first)
        if kind=="COLD_RETRY" or (a.status==200 and a.frames>=2 and
                                 a.terminal=="LENGTH_512" and a.eval_count==512):
            must(fingerprint()==initial,"ENGINE_CHANGED")
            r=request_fn(port,retry)
        must(fingerprint()==initial,"ENGINE_CHANGED")
    return a,r,initial[0]

def pair(cold, paired):
    must(cold[2]!=paired[2] and cold[0] is None and paired[0] is not None, "FRESH_PROFILES")
    return {"result":compare(paired[0],cold[1],paired[1]),"cold_retry":asdict(cold[1]),
            "paired_first":asdict(paired[0]),"paired_retry":asdict(paired[1])}
