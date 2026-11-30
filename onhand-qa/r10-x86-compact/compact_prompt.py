"""One synthetic transport variation, not production WorkflowPolicy."""
from copy import deepcopy
from hashlib import sha256
import json
from payload_recipe import approved_pair

COMPACT_SUFFIX="\n\nGive the shortest complete answer that meets the verifier."
def fixture():
    baseline, retry=approved_pair()
    trial=deepcopy(baseline)
    trial["messages"][0]["content"]+=COMPACT_SUFFIX
    def count(body):
        return len(body["messages"][0]["content"].encode("utf-8"))
    assert count(baseline)<count(trial)<count(retry)
    for k in ("model","stream","options","keep_alive"):
        assert baseline[k]==retry[k]==trial[k]
    assert all(b["messages"][0]["role"]=="user" and len(b["messages"])==1 for b in (baseline,retry,trial))
    return trial
def fingerprint(trial):
    return sha256(json.dumps(trial,ensure_ascii=True,sort_keys=True,separators=(",",":"))
        .encode("ascii")).hexdigest()
if __name__=="__main__":
    initial,retry=approved_pair()
    trial=fixture()
    items=[len(x["messages"][0]["content"].encode("utf-8")) for x in (initial,retry,trial)]
    print({"bytes":items,"trial_digest":fingerprint(trial),"native":False})
