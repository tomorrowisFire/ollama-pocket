"""Same exact user-facing APK in a disposable offline guest. No inference or export."""
import argparse
import json
import subprocess
import xml.etree.ElementTree as ET
from pathlib import Path
import onhand_qa_session as qa
import onhand_virtual_eval as q
from plain_limit_fixture import PREFIX,write
from observed_limit_event import tap_with_bounded_event

CASES=("833b2c4ffeaabc6087c95c820450923891a1d0c5","ae698f1a2ec0beb35e6cffd34ed0430186ec3763d93ff785e53edd0536929c93")
S="emulator-5554"
DRAFT="JournalDraftMustStay94"
PREVIEW="Preview extracted text"
TOO_LARGE="File, expanded document or image exceeds its safe input limit."

def need(condition,label):
    if not condition:raise ValueError(label)

def own(nodes):return [n for n in nodes if n.get("package")==q.PACKAGE]
def shell(*args):return q.adb("-s",S,"shell",*args,timeout=10)

def offline():
    need(shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.product.cpu.abi")=="x86_64","exact_guest_required")
    need([shell("settings","get","global",k) for k in ("airplane_mode_on","wifi_on","mobile_data")]==["1","0","0"],"offline_required")

def exact_preview(nodes):
    return qa.own_text(nodes,PREVIEW) and any(n.get("class")=="android.widget.TextView" and
        PREFIX.decode().strip() in n.get("text","") and n.get("long-clickable")!="true" for n in own(nodes))

def read_only(nodes):
    return all(qa.only_control(nodes,x) is None and not qa.own_text(nodes,x) for x in
               ("Add excerpt to question","Copy excerpt","Import to knowledge workspace"))

def probe(out):
    receipt={"scope":"Ordinary TXT picker and read-only preview only; no inference, cloud or deep reward.","status":"BLOCKED","steps":[]}
    st="offline_fixture"
    def seen(f,reason,tries=8):
        n,_=qa.wait_ui(S,f,tries=tries)
        need(n is not None,reason)
        return n
    def home(n,value=None):
        return qa.own_text(n,"Normal chat") and qa.only_control(n,"Attach file") and qa.composer(n,value)
    def pick(n,name,capture=False):
        offline()
        qa.tap(S,qa.only_control(n,"Attach file"))
        dialog=seen(lambda a:qa.own_text(a,"Text / Office / PDF text") and (qa.only_control(a,"OK") or qa.only_control(a,"Ok")),"attachment_dialog_unseen")
        qa.tap(S,qa.only_control(dialog,"OK") or qa.only_control(dialog,"Ok"))
        if not capture:
            ok,why=qa.local_picker_file(S,name);need(ok,"synthetic_exact_picker_failed");return None
        def get_point():
            local=seen(lambda z:any(x.get("package") in qa.DOC_UI for x in z),"local_confirmed_picker_missing")
            pt=qa.document_control(local,name)
            if pt is not None:return pt
            downloads=qa.document_control(local,"Downloads")
            if downloads is None:
                roots=qa.document_control(local,"Show roots") or qa.document_control(local,"Open navigation drawer")
                need(roots is not None,"picker_local_downloads_not_found");qa.tap(S,roots)
                local=seen(lambda z:qa.document_control(z,"Downloads") is not None,"picker_downloads_not_found")
                downloads=qa.document_control(local,"Downloads")
            qa.tap(S,downloads)
            local=seen(lambda z:qa.document_control(z,name) is not None,"above_limit_fixture_row_missing")
            return qa.document_control(local,name)
        point=get_point()
        flags=tap_with_bounded_event(S,offline,lambda:qa.tap(S,point))
        if not flags["exact_pick_attempted"]:
            qa.tap(S,get_point()) # Unsupported observer, fresh exact picker witness only.
            flags["fallback_rebound_exact_pick"]=True
        return flags
    def check_close():
        found=seen(exact_preview,"exact_limit_preview_absent",tries=12)
        need(read_only(found),"exact_limit_preview_not_read_only")
        x=qa.only_control(found,"Close") or qa.only_control(found,"CLOSE")
        need(x is not None,"exact_preview_close_absent")
        qa.tap(S,x)
        return seen(lambda n:home(n,DRAFT),"normal_draft_not_returned")
    try:
        offline()
        dest=out/"fixtures"
        rows=write(dest)
        receipt["fixtures"]=rows
        for row in rows:
            f=dest/row["name"];remote="/sdcard/Download/"+row["name"]
            q.adb("-s",S,"push",str(f),remote,timeout=30)
            need(shell("sha256sum",remote).split()[:1]==[row["sha256"]],"guest_fixture_sha_mismatch")
        st="same_draft_before_file"
        n=seen(lambda ns:home(ns) or qa.own_text(ns,"Test advertisement"),"normal_or_known_startup_absent")
        qa.close_known_startup_dialog(S,n)
        n=seen(home,"normal_composer_absent")
        qa.tap(S,qa.composer(n));shell("input","text",DRAFT)
        n=seen(lambda z:home(z,DRAFT),"exact_draft_not_observed")
        st="actual_1mib_at_limit"
        pick(n,rows[0]["name"]); n=check_close()
        receipt["steps"].append("Exact 1048576-byte file appears in read-only preview; closing preserves the unrelated draft")
        st="actual_1mib_plus_one"
        event=pick(n,rows[1]["name"],True)
        receipt["bounded_event"]=event
        flags={"known_rejection_seen":event["known_rejection_seen"],"unexpected_preview_seen":False,"same_draft_seen":False}
        def outcome(nodes):
            flags["known_rejection_seen"]|=qa.own_text(nodes,TOO_LARGE)
            flags["unexpected_preview_seen"]|=qa.own_text(nodes,PREVIEW)
            flags["same_draft_seen"]|=bool(home(nodes,DRAFT))
            return flags["unexpected_preview_seen"] or (flags["same_draft_seen"] and flags["known_rejection_seen"])
        qa.wait_ui(S,outcome,tries=8)
        receipt["above_boundary"]=flags
        need(not flags["unexpected_preview_seen"],"above_limit_preview_observed")
        n=seen(lambda z:home(z,DRAFT),"above_limit_original_draft_not_observed")
        st="positive_control_after_above_limit"
        pick(n,rows[0]["name"]); check_close()
        receipt["steps"].append("Same exact draft and a usable valid preview were seen after the oversized selection")
        offline()
        receipt["status"]="PASS" if flags["known_rejection_seen"] else "PARTIAL"
        if not flags["known_rejection_seen"]:receipt["reason"]="exact_oversize_toast_not_seen"
    except (ValueError,OSError,subprocess.SubprocessError,ET.ParseError) as e:
        receipt["status"]="PARTIAL" if receipt["steps"] else "BLOCKED"
        receipt["failure_stage"]=st
        receipt["reason"]=str(e) if isinstance(e,ValueError) else type(e).__name__
    return receipt

if __name__=="__main__":
    p=argparse.ArgumentParser()
    for a in ("target","apk_dir","out"):p.add_argument(a,type=Path)
    a=p.parse_args();t=qa.read_target(a.target)
    need((t["commit"],t["apk_sha256"])==CASES,"expected exact signed r044")
    a.out.mkdir(exist_ok=False,parents=True);smoke=a.out/"smoke";smoke.mkdir()
    qcheck=argparse.Namespace(commit=CASES[0],apk_sha256=CASES[1],apk=a.apk_dir/t["apk_name"],out=smoke,execute_smoke=True,disposable_offline=True)
    if q.smoke(qcheck)!=0:raise SystemExit(1)
    need(json.loads((smoke/"smoke.json").read_text()).get("checks",{}).get("installed_apk_sha256")==CASES[1],"signed installation not exact")
    r=probe(a.out);q.write_json(a.out/"plain-limit.json",{**qa.bind(t),**r});raise SystemExit(r["status"]!="PASS")
