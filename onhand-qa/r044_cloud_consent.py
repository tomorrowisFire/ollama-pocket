"""Disposable Android UI review-only cloud fixture. No external send or real credentials."""
import argparse,json,re,subprocess,time,xml.etree.ElementTree as ET
from pathlib import Path
import onhand_virtual_eval as q
import onhand_qa_session as qa

BIND=("833b2c4ffeaabc6087c95c820450923891a1d0c5","ae698f1a2ec0beb35e6cffd34ed0430186ec3763d93ff785e53edd0536929c93")
S="emulator-5554"
TITLE="API manager"
REVIEW="OpenAI · Review request context"
MODEL="onhand-qa-fixture-no-external-model"
FAKE="ONHAND-QA-NOT-A-REAL-KEY"
LOCAL="OnHandLocalCannotEnterCloud7"
CLOUD="OnHandCloudPreviewOnly91"
HEADER_CLOUD="Cloud AI · external API"
REMEMBER="Save key encrypted on this device"
DEST="https://api.openai.com/v1/responses"
NOTICE="Send this cloud conversation to OpenAI? 1 message(s), including the new question, will be sent."

def own(nodes):return [n for n in nodes if n.get("package")==q.PACKAGE]
def names(z):return [n.get("text","") for n in own(z)]
def field(nodes,want):
    selected=[]
    for n in own(nodes):
        if n.get("class")=="android.widget.EditText" and n.get("enabled")=="true" and want in (n.get("text"),n.get("content-desc")):
            r=qa.rect_of(n)
            if r and r[2]>r[0] and r[3]>r[1]:selected.append(((r[0]+r[2])//2,(r[1]+r[3])//2))
    return selected[0] if len(selected)==1 else None
def cloud_input(ns,value=None):
    found=[]
    for n in own(ns):
        if n.get("class")!="android.widget.EditText" or n.get("enabled")!="true":continue
        # Cloud prompt explicitly sets content description, unlike its local sibling.
        if n.get("content-desc") not in ("Message…","Message..."):continue
        actual=n.get("text","")
        if (value is None and actual not in ("","Message…","Message...")) or (value is not None and actual!=value):continue
        r=qa.rect_of(n)
        if r and r[2]>r[0] and r[3]>r[1]:found.append(((r[0]+r[2])//2,(r[1]+r[3])//2))
    return found[0] if len(found)==1 else None
def cloud_scene(ns):
    return (qa.only_control(ns,TITLE) is not None and not qa.own_text(ns,REVIEW)
          and (qa.own_text(ns,"Choose provider and model") or any(t=="OpenAI · "+MODEL for t in names(ns))))
def return_candidates(nodes):
    # Exact r044 CloudChatPanel.java gives the Local chat button and API
    # manager a common direct header. MainActivity has a second Local chat
    # control with the same caption elsewhere; it is not a valid match here.
    valid=[]
    for n in own(nodes):
        if n.get("class")!="android.widget.LinearLayout":continue
        children=[c for c in n if c.tag=="node" and c.get("package")==q.PACKAGE]
        if len(children)!=2:continue
        if qa.only_control(children,TITLE) is not None:
            point=qa.only_control(children,"Local chat")
            if point is not None:valid.append(point)
    return valid

def return_toggle(nodes):
    if not cloud_scene(nodes) or cloud_input(nodes,CLOUD) is None:return None
    c=return_candidates(nodes)
    return c[0] if len(c)==1 else None

def clear_remember(nodes):
    s=[n for n in own(nodes) if n.get("class")=="android.widget.CheckBox" and n.get("text")==REMEMBER]
    return True if len(s)==1 and s[0].get("checked")=="false" else None
def review_flags(nodes):
    t="\n".join(names(nodes))
    return {"exact_title":qa.own_text(nodes,REVIEW), "cloud_fixture_only":CLOUD in t and LOCAL not in t,
          "explicit_one_message":NOTICE in t, "exact_destination":DEST in t,
          "exact_model":MODEL in t,"fake_credential_not_in_review":FAKE not in t,
          "recognized_cancel":bool(qa.only_control(nodes,"Cancel") or qa.only_control(nodes,"CANCEL"))}
def read_scene():
    receipt={"status":"BLOCKED","steps":[],"scope":"Exact signed r044; only offline proposed request review and secret-free test form. No external request, key vault, or score."}
    phase="reference_offline_guest"
    changed_display=False
    def shell(*a):return q.adb("-s",S,"shell",*a,timeout=10)
    def need(c,r):
        if not c:raise ValueError(r)
    def offline():
        need(shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.product.cpu.abi")=="x86_64","guest")
        need([shell("settings","get","global",k) for k in ("airplane_mode_on","wifi_on","mobile_data")]==["1","0","0"],"offline")
    def see(func,r):
        n,_=qa.wait_ui(S,func,tries=8)
        need(n is not None,r);return n
    def only_ime_back():
        d=shell("dumpsys","input_method")
        if "mInputShown=true" in d or "mIsInputViewShown=true" in d:shell("input","keyevent","KEYCODE_BACK")
    def home(z):return qa.own_text(z,"Normal chat") and qa.only_control(z,qa.APP_HOME) is not None
    def cloud(z):return cloud_scene(z)
    def enter(pt,value):
        qa.tap(S,pt);shell("input","text",value)
    def seek(title,finder,up_first=False):
        for direction in ((1,0) if up_first else (0,1)):
            before=None
            for _ in range(8):
                n=qa.ui_nodes(S)
                if not qa.own_text(n,title):break
                o=finder(n)
                if o is not None:return o
                thumbs=[qa.rect_of(x) for x in own(n) if x.get("class")=="android.widget.ScrollView" and x.get("scrollable")=="true"]
                thumbs=[r for r in thumbs if r and r[3]-r[1]>=120]
                if len(thumbs)!=1:break
                key=tuple((x.get("resource-id"),x.get("bounds"),x.get("text"),x.get("content-desc")) for x in own(n))
                if key==before:break
                before=key
                x1,y1,x2,y2=thumbs[0]; x=x1+(x2-x1)*9//10
                top=y1+(y2-y1)*2//10; bottom=y1+(y2-y1)*8//10
                a,b=(top,bottom) if direction else (bottom,top)
                shell("input","swipe",str(x),str(a),str(x),str(b),"400");time.sleep(.35)
        return None
    try:
        offline()
        need(all("Override" not in shell("wm",p) for p in ("size","density")),"already_overridden")
        changed_display=True
        shell("wm","size","720x1080");shell("wm","density","160")
        def actual_dimension(key,typ):
            report=shell("wm",key)
            o=re.findall(r"^Override "+key+r": "+typ+r"$",report,re.M)
            b=re.findall(r"^Physical "+key+r": "+typ+r"$",report,re.M)
            if len(o)==1:return o[0]
            if not o and len(b)==1:return b[0]
            return None
        sz,dpi=actual_dimension("size",r"([0-9]+x[0-9]+)"),actual_dimension("density",r"([0-9]+)")
        receipt["fixture_verified_size"]=sz
        receipt["fixture_verified_density"]=dpi
        need(sz=="720x1080" and dpi=="160","known_cloud_guest_viewport_unavailable")
        receipt["fixture_viewport"]="720x1080@160"
        phase="normal_chat_fixture_draft"
        ns=see(lambda z:qa.own_text(z,"Test advertisement") or home(z),"initial_view")
        qa.close_known_startup_dialog(S,ns)
        ns=see(lambda z:home(z) and qa.composer(z),"blank_local_composer")
        enter(qa.composer(ns),LOCAL)
        ns=see(lambda z:home(z) and qa.composer(z,LOCAL),"local_marker_no_show")
        only_ime_back()
        phase="cloud_open_without_local_draft"
        ck=HEADER_CLOUD
        ns=see(lambda z:home(z) and qa.composer(z,LOCAL) and qa.only_control(z,ck),"no_known_cloud_entry")
        qa.tap(S,qa.only_control(ns,ck))
        ns=see(lambda z:cloud(z) and cloud_input(z) and LOCAL not in "\n".join(names(z)),"cloud_blank_not_clear")
        receipt["steps"].append("Cloud panel starts blank and does not show the unsent synthetic local draft")
        phase="api_manager_local_fixture_profile_only"
        qa.tap(S,qa.only_control(ns,TITLE))
        configure="Configure provider · OpenAI"
        target=seek(TITLE,lambda z:qa.only_control(z,configure))
        need(target is not None,"explicit_openai_profile_button_not_visible")
        qa.tap(S,target)
        model=seek(TITLE,lambda n:field(n,"Model ID from provider"),up_first=True)
        need(model is not None,"exact_model_input_not_visible")
        enter(model,MODEL);only_ime_back()
        key=seek(TITLE,lambda n:field(n,"Your API key (session only)"))
        need(key is not None,"exact_fake_key_field_not_visible")
        enter(key,FAKE);only_ime_back()
        need(seek(TITLE,clear_remember) is True,"remember_key_default_not_confirmed_off")
        ns=see(lambda n:qa.own_text(n,TITLE) and (qa.only_control(n,"OK") or qa.only_control(n,"Ok")),"profile_confirm_absent")
        qa.tap(S,qa.only_control(ns,"OK") or qa.only_control(ns,"Ok"))
        ns=see(lambda z:cloud(z) and cloud_input(z) and any(MODEL in v for v in names(z)),"fixture_profile_not_applied")
        receipt["steps"].append("Test-only model and fake value accepted in local form with encrypted remember box OFF; no catalog request")
        phase="first_cloud_send_only_opens_exact_review"
        enter(cloud_input(ns),CLOUD)
        ns=see(lambda z:cloud(z) and cloud_input(z,CLOUD) and qa.only_control(z,"Send"),"exact_cloud_draft_or_primary_control_absent")
        qa.tap(S,qa.only_control(ns,"Send"))
        modal=see(lambda z:review_flags(z)["exact_title"] and review_flags(z)["recognized_cancel"],"exact_transfer_review_not_visible")
        flags=review_flags(modal)
        # Some secure modal evidence is below fold; only allowlisted fields are combined, never raw XML.
        _=seek(REVIEW,lambda n:True if review_flags(n)["cloud_fixture_only"] else None)
        for _n in (qa.ui_nodes(S),modal):
            fresh=review_flags(_n)
            for k in ("cloud_fixture_only","explicit_one_message","exact_destination","exact_model"):
                flags[k]=flags[k] or fresh[k]
            flags["fake_credential_not_in_review"] &= fresh["fake_credential_not_in_review"]
            flags["no_local_draft_visible"] = flags.get("no_local_draft_visible",True) and LOCAL not in "\n".join(names(_n))
        receipt["review"]=flags
        phase="only_cancel_no_modal_send"
        modal=see(lambda z:review_flags(z)["exact_title"] and review_flags(z)["recognized_cancel"],"exact_modal_cancel_not_visible")
        offline()
        qa.tap(S,qa.only_control(modal,"Cancel") or qa.only_control(modal,"CANCEL"))
        ns=see(lambda z:cloud(z) and cloud_input(z,CLOUD),"cancel_cloud_draft_not_restored")
        receipt["steps"].append("Canceled the real review without pressing its Send; cloud draft remained unchanged")
        phase="return_via_bound_header_cloud_toggle"
        only_ime_back()
        ns=see(return_toggle,"exact_cloud_header_switch_not_visible")
        # Activity's header cloud switch toggles both modes. Depending on refresh, its
        # content description can still be the exact previously observed entry caption.
        receipt["return_control_bound_to_api_manager_header"]=True
        qa.tap(S,return_toggle(ns))
        see(lambda z:home(z) and qa.composer(z,LOCAL) and CLOUD not in "\n".join(names(z)),"local_draft_not_preserved_after_explicit_toggle")
        offline()
        receipt["steps"].append("Returned to exact unchanged synthetic original local draft")
        need(all(flags.values()),"one_or_more_bounded_review_fields_not_observed")
        receipt["status"]="PASS"
    except (ValueError,OSError,subprocess.SubprocessError,ET.ParseError) as e:
        receipt.update(status="PARTIAL" if receipt["steps"] else "BLOCKED",failure_stage=phase,
            reason=str(e) if isinstance(e,ValueError) and re.fullmatch(r"[a-z_]+",str(e)) else type(e).__name__)
        try:
            nn=qa.ui_nodes(S)
            receipt["recovery"]=review_flags(nn)
            receipt["recovery"]["local_had_expected_draft"]=bool(home(nn) and qa.composer(nn,LOCAL))
            receipt["recovery"]["cloud_known_panel"]=bool(cloud(nn))
            receipt["recovery"]["cloud_initial_instruction_present"]=qa.own_text(nn,"Choose provider and model")
            receipt["recovery"]["local_return_action_visible"]=qa.only_control(nn,"Local chat") is not None
            receipt["recovery"]["api_header_sibling_match_count"]=len(return_candidates(nn))
            receipt["recovery"]["all_exact_local_label_count"]=sum("Local chat" in (n.get("text"),n.get("content-desc")) for n in own(nn))
            receipt["recovery"]["api_manager_action_visible"]=qa.only_control(nn,TITLE) is not None
            receipt["recovery"]["explicit_blank_cloud_composer"]=cloud_input(nn) is not None
            receipt["recovery"]["regular_blank_composer"]=qa.composer(nn) is not None
            receipt["recovery"]["exact_local_marker_any_own_text"]=LOCAL in "\n".join(names(nn))
            receipt["recovery"]["api_exact_title"]=qa.own_text(nn,TITLE)
            receipt["recovery"]["profile_button_visible"]=qa.only_control(nn,"Configure provider · OpenAI") is not None
            cancel=qa.only_control(nn,"Cancel") or qa.only_control(nn,"CANCEL")
            if qa.own_text(nn,REVIEW) and cancel:
                qa.tap(S,cancel);receipt["emergency_cancel_exact_review"]=True
        except (ValueError,OSError,subprocess.SubprocessError,ET.ParseError):pass
    finally:
        if changed_display:
            try:
                shell("wm","size","reset");shell("wm","density","reset")
                receipt["restored_guest_display"]=all("Override" not in shell("wm",p) for p in ("size","density"))
            except (ValueError,OSError,subprocess.SubprocessError):receipt["restored_guest_display"]=False
            if not receipt["restored_guest_display"]:
                receipt.update(status="PARTIAL",failure_stage="restore_guest_display")
    return receipt

if __name__=="__main__":
    p=argparse.ArgumentParser()
    for k in ("target","apk_dir","out"):p.add_argument(k,type=Path)
    a=p.parse_args();t=qa.read_target(a.target)
    if (t["commit"],t["apk_sha256"])!=BIND:raise ValueError("exact signed r044 required")
    a.out.mkdir(parents=True,exist_ok=False); d=a.out/"smoke";d.mkdir()
    opts=argparse.Namespace(commit=BIND[0],apk_sha256=BIND[1],apk=a.apk_dir/t["apk_name"],out=d,execute_smoke=True,disposable_offline=True)
    if q.smoke(opts)!=0:raise SystemExit(1)
    if json.loads((d/"smoke.json").read_text()).get("checks",{}).get("installed_apk_sha256")!=BIND[1]:raise SystemExit(1)
    r=read_scene();q.write_json(a.out/"cloud-consent.json",{**qa.bind(t),**r});raise SystemExit(r["status"]!="PASS")
