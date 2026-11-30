"""Reject a green artifact when the scenario receipt is absent or misbound."""
import json,re,sys
from stage_marker import extract
from pathlib import Path

def check(receipt,target):
    need=lambda v,m: None if v else fail(m)
    need(receipt.get("parent_software_commit")==target["commit"] and
         receipt.get("parent_arm_apk_sha256")==target["apk_sha256"],"wrong parent identity")
    x=receipt.get("installed_test_derivative_sha256","")
    need(isinstance(x,str) and re.fullmatch(r"[a-f0-9]{64}",x) and x!=target["apk_sha256"],"wrong derivative identity")
    n=receipt.get("same_non_native_content_count")
    need(type(n) is int and n>=200,"missing verified non-native closure")
    status=receipt.get("status")
    need(status in {"PASS","PARTIAL","BLOCKED"},"unknown terminal")
    if status=="PASS":
        t=receipt.get("terminal",{})
        journal=receipt.get("workflow_journal",{})
        need(receipt.get("positive_cold_verified") is True and receipt.get("matched_r05_retry_condition") is True
             and journal.get("required_truncation_then_verified_retry") is True and t.get("attempts")==2
             and t.get("unmetered_attempts")==0 and type(t.get("tokens")) is int and 512<t["tokens"]<=1024,"unsupported PASS")
    else:
        need(isinstance(receipt.get("reason"),str) and bool(receipt["reason"]),"missing block explanation")
    marker=receipt.get("transport_marker")
    if receipt.get("diagnostic_status")=="PASS":
        need(isinstance(marker,dict) and set(marker)=={"stage","http_family","accepted_frame_bucket","exception_category","http_code","server_reason"},"missing trace")
        row="attempt=2 "+str(marker["stage"])+" HTTP_"+str(marker["http_family"])+" FRAME_"+str(marker["accepted_frame_bucket"])+" "+str(marker["exception_category"])+" CODE_"+str(marker["http_code"])+" REASON_"+str(marker["server_reason"])
        need(extract(row)==marker,"unexpected trace schema")
        need(receipt.get("ordered_failure_cold_verified") is True,"missing correlated workflow")
    else:
        need(receipt.get("diagnostic_status")=="HELD","unknown diagnostic disposition")
    return status+"/"+receipt["diagnostic_status"]

def fail(msg):
    raise ValueError(msg)
if __name__=="__main__":
    rp,tp=map(Path,sys.argv[1:])
    if not rp.is_file():raise SystemExit("Required owned r051 workflow receipt missing (optional boot and smoke logs are not evidence).")
    print("Verified receipt identity and disposition:",check(json.loads(rp.read_text()),json.loads(tp.read_text())))
