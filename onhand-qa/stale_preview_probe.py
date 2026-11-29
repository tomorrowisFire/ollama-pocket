"""QA scenario for a fresh verified Android emulator only.
Requires the isolated same-source x86 runner with exactly one synthetic model,
verified signed candidate APK, and actual home screen showing the selected tag.
"""
import http.client
import json
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path
import onhand_virtual_eval as q

MODEL = "onhand-synthetic-stories:latest"

def require(flag, reason):
    if not flag: raise ValueError(reason)

def delete_fixture_only(serial, qa, verify, outcome):
    verify(serial)
    inventory,state=qa.local_inventory(serial)
    outcome["before_singleton"]=inventory=={MODEL}
    require(inventory=={MODEL},"unexpected inventory before synthetic fixture removal")
    forward=q.adb("-s",serial,"forward","tcp:0","tcp:11434")
    require(re.fullmatch(r"[0-9]{4,5}",forward) and 1024<=int(forward)<65536,"invalid emulator forward")
    conn=http.client.HTTPConnection("127.0.0.1",int(forward),timeout=5)
    try:
        payload=json.dumps({"model":MODEL},separators=(",",":"))
        conn.request("DELETE","/api/delete",body=payload,headers={"Content-Type":"application/json","Connection":"close"})
        response=conn.getresponse()
        outcome["delete_http"]=response.status
        require(response.status in (200,204) and len(response.read(1025))<=1024,"fixture removal was not confirmed")
    finally:
        conn.close()
        q.adb("-s",serial,"forward","--remove","tcp:"+forward)
    inventory,state=qa.local_inventory(serial)
    outcome["validated_empty_inventory"]=inventory==set()
    require(inventory==set(),"same disposable engine must expose a valid now-empty inventory")

def verify_stale_preview(serial,out,home,qa,verify):
    verify(serial)
    require(serial=="emulator-5554","wrong emulator identity")
    out=Path(out)
    receipt={"status":"PARTIAL","scope":"Only stale-tag preview with a synthetic engine fixture; no live model or user data","steps":[]}
    def seen(p):return qa.wait_ui(serial,p,tries=9)[0]
    def choose(nodes,text):
        point=qa.only_control(nodes,text)
        require(point is not None,"actual control not found: "+text)
        qa.tap(serial,point)
    stage="witness_real_selected_model"
    try:
        require(qa.composer(home) and qa.own_text(home,MODEL),"expected real selected model header and old draft scope")
        receipt["steps"].append("actual app had selected sole synthetic model before fixture removal")
        stage="remove_exact_synthetic_fixture"
        # Mutates only the unique fixture intentionally created in this one disposable guest.
        receipt["delete_probe"]={}
        delete_fixture_only(serial,qa,verify,receipt["delete_probe"])
        stage="actual_navigation_to_models"
        # In the real Home, after fresh empty state it may expose a Models heading. Otherwise use drawer.
        if qa.only_control(home,"Models") is not None:
            choose(home,"Models")
        else:
            choose(home,"Open chat history and menu")
            drawer=seen(lambda ns:qa.only_control(ns,"Models") is not None)
            require(drawer is not None,"actual Models navigation missing")
            choose(drawer,"Models")
        stage="actual_model_refresh"
        screen=seen(lambda ns:qa.only_control(ns,"Refresh") is not None)
        require(screen is not None,"actual Models refresh missing")
        choose(screen,"Refresh")
        stage="visible_zero_and_return"
        heading=seen(lambda ns:qa.own_text(ns,"Models"))
        require(heading is not None,"Models screen lost after explicit refresh")
        # The count is below the entire recommendation grid and can be outside
        # the accessibility viewport; search only this exact own scroll view.
        def count_visible(ns):
            return qa.own_text(ns,"Installed models · 0") or any(n.get("package")==q.PACKAGE and
                n.get("content-desc")=="Installed models · 0" for n in ns)
        empty=heading if count_visible(heading) else None
        if empty is None:
            for _ in range(9):
                ns=qa.ui_nodes(serial)
                if count_visible(ns):empty=ns;break
                scrolls=[qa.rect_of(n) for n in ns if n.get("package")==q.PACKAGE and
                    n.get("scrollable")=="true" and n.get("class")=="android.widget.ScrollView"]
                bounds=[r for r in scrolls if r and r[3]-r[1]>=130]
                if len(bounds)!=1:break
                a,b,c,d=bounds[0];x=(a+c)//2;h=d-b
                q.adb("-s",serial,"shell","input","swipe",str(x),str(b+h*8//10),str(x),str(b+h*3//10),"350")
                time.sleep(.3)
        receipt["visible_zero_count"]=empty is not None
        stage="actual_return_home_after_refresh"
        home_screen=seen(lambda ns:qa.only_control(ns,qa.APP_HOME) is not None)
        require(home_screen is not None,"Home missing after documented Models refresh")
        choose(home_screen,qa.APP_HOME)
        returned=seen(lambda ns:qa.composer(ns) is not None and any(n.get("package")==q.PACKAGE and
            n.get("content-desc","").startswith("Models · ") for n in ns))
        require(returned is not None,"model-loss display not observed after valid empty snapshot")
        receipt["visible_empty_header"]=True
        receipt["steps"].append("real refreshed empty app model header, no app restart or scope reset")
        stage="stale_no_model_read_only_actual_preview"
        qa.tap(serial,qa.composer(returned))
        q.adb("-s",serial,"shell","input","text",qa.DRAFT_QA)
        typed=seen(lambda ns:qa.composer(ns,qa.DRAFT_QA) is not None and qa.only_control(ns,"Attach file") is not None)
        require(typed is not None,"actual stale-tag compose not observable")
        check,back=qa.model_free_preview_seed(serial,out,typed,qa.PREVIEW_FIXTURES[0])
        receipt["attachment"]=check
        require(check["status"]=="PASS" and back is not None  ,"stale-tag read-only preview was not proven")
        receipt["steps"].append("actual TXT only read-only, no insert/copy/workspace action; unsent draft unchanged")
        receipt["status"]="PASS"
    except (ValueError, AssertionError, OSError, http.client.HTTPException, subprocess.SubprocessError, ET.ParseError) as exc:
        receipt.update(failure_stage=stage,reason=type(exc).__name__)
    return receipt
