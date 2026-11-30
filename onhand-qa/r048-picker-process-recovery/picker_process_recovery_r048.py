"""Real Android local document chooser with OS background-process reclamation; exact r048 candidate; immutable target supplied only after signed CI."""
import argparse,hashlib,json,re,subprocess,time
from pathlib import Path
import onhand_qa_session as qa
import onhand_virtual_eval as q
S="emulator-5554"
EXACT=("c4ea7690bef6f3183e9cfc5d05c2d2f8f4c16c46","54ed893b93847e4f0afc10db240e713c44b1c368dcb921c848c61994db3fff21")
P="QAProjectFixture62"
A="QAArtifactFixture62"
V1="FirstSyntheticVersion62"
V2="SecondSyntheticVersion62"
PR="Projects"
SAV="Save selected version to file"
FILE=re.compile(r"OnHand-AI-project-version-[1-9]\d{9,15}\.txt\Z")
REVIEW=re.compile(r"Save only the selected content: (OnHand-AI-project-version-[1-9]\d{9,15}\.txt) \(([1-9]\d{0,6}) bytes\)\.")
DOCS={"com.google.android.documentsui","com.android.documentsui"}

def need(t,v):
    if not t:raise ValueError(v)

def app_field(nodes,want):
    fields=[qa.rect_of(n) for n in nodes if n.get("package")==q.PACKAGE and n.get("enabled")=="true" and
        n.get("class")=="android.widget.EditText" and n.get("text")==want]
    if len(fields)!=1 or fields[0] is None:return None
    a,b,c,d=fields[0]
    return ((a+c)//2,(b+d)//2)

def review_filename(nodes):
    matching=[]
    for n in nodes:
        if n.get("package")!=q.PACKAGE:continue
        text=n.get("text","")
        m=REVIEW.search(text)
        if m and "The destination provider may synchronize the file." in text:
            matching.append((m.group(1),int(m.group(2))))
    return matching[0] if len(matching)==1 and qa.own_text(nodes,"Save artifact") else None

def doc_control(nodes,name):
    matches=[qa.rect_of(n) for n in nodes if n.get("package") in DOCS and n.get("enabled")=="true" and n.get("clickable")=="true" and
              name in [n.get("text"),n.get("content-desc")]]
    if len(matches)!=1 or matches[0] is None:return None
    a,b,c,d=matches[0];return ((a+c)//2,(b+d)//2)

def local_downloads_picker(nodes,filename):
    # Require the built-in picker on the Downloads root and the same filename in its exact filename field.
    if not FILE.fullmatch(filename):return False
    same=[n for n in nodes if n.get("package") in DOCS and n.get("class")=="android.widget.EditText" and n.get("text")==filename]
    header=[n for n in nodes if n.get("package") in DOCS and n.get("text")=="Downloads" and
            n.get("resource-id","").split(":id/")[-1] in ("toolbar","title","breadcrumb_text","dropdown_text")]
    dest=doc_control(nodes,"Save") or doc_control(nodes,"SAVE")
    return len(same)==1 and bool(header) and dest is not None

def probe():
    r={"status":"BLOCKED","steps":[],"scope":"Local synthetic project version export through Android DocumentsUI across caller recreation only. No user data, sharing, or grade."}
    phase="isolated_guest"
    def sh(*a):return q.adb("-s",S,"shell",*a,timeout=10)
    def offline():
        devices=[x.split()[0] for x in q.adb("devices").splitlines()[1:] if len(x.split())>=2 and x.split()[1]=="device"]
        need(devices==[S] and sh("getprop","ro.kernel.qemu")=="1","wrong_guest")
        need([sh("settings","get","global",x) for x in ("airplane_mode_on","wifi_on","mobile_data")]==["1","0","0"],"guest_not_offline")
    def seen(f,error):
        n,_=qa.wait_ui(S,f,tries=10)
        need(n is not None,error)
        return n
    def workbench():
        n=seen(lambda a:qa.only_control(a,"Chat tools") or qa.own_text(a,"Test advertisement"),"home_missing")
        qa.close_known_startup_dialog(S,n)
        n=seen(lambda a:qa.only_control(a,"Chat tools"),"workbench_action_absent")
        qa.tap(S,qa.only_control(n,"Chat tools"))
        _,p=qa.scroll_to_own(S,"AI workbench",max_swipes=6,matcher=lambda n:qa.only_control(n,"Projects · Manage notes, artifacts, versions and linked chats."))
        need(p is not None,"projects_entry_missing");qa.tap(S,p)
        seen(lambda a:qa.own_text(a,PR),"projects_dialog_missing")
    def locate(f,up=True):
        for direction in (up,not up):
            prev=None
            for _ in range(9):
                ns=qa.ui_nodes(S)
                if not qa.own_text(ns,PR):break
                hit=f(ns)
                if hit:return hit
                candidates=[qa.rect_of(a) for a in ns if a.get("package")==q.PACKAGE and
                        a.get("class")=="android.widget.ScrollView" and a.get("scrollable")=="true"]
                candidates=[b for b in candidates if b and b[3]-b[1]>=140]
                if len(candidates)!=1:break
                sig=tuple((a.get("text"),a.get("bounds")) for a in ns if a.get("package")==q.PACKAGE)
                if sig==prev:break
                prev=sig
                x1,y1,x2,y2=candidates[0];x=x1+(x2-x1)*9//10
                hi,lo=y1+(y2-y1)*2//10,y1+(y2-y1)*8//10
                a,b=(hi,lo) if direction else (lo,hi)
                sh("input","swipe",str(x),str(a),str(x),str(b),"350")
                time.sleep(.32)
        return None
    def press(label):
        p=locate(lambda n:qa.only_control(n,label))
        need(p is not None,"project_action_absent")
        qa.tap(S,p)
    def hide():
        if any(v in sh("dumpsys","input_method") for v in ("mInputShown=true","mIsInputViewShown=true")):
            sh("input","keyevent","KEYCODE_BACK")
    def fill(old,new,remove=False):
        p=locate(lambda n:app_field(n,old))
        need(p is not None,"known_project_field_absent")
        qa.tap(S,p)
        if remove:sh("input","keyevent","KEYCODE_MOVE_END",*(["KEYCODE_DEL"]*len(old)))
        sh("input","text",new)
        seen(lambda n:app_field(n,new),"exact_fixture_field_not_observed")
        hide()
    def old_view():
        press("Version 1")
        need(locate(lambda n:qa.own_text(n,V1)) is True,"historical_version_absent")
    def review(expected):
        press(SAV)
        n=seen(lambda n:review_filename(n) and (qa.only_control(n,"Cancel") or qa.only_control(n,"CANCEL")),
               "own_explicit_file_review_absent")
        f,count=review_filename(n)
        need(count==len(expected.encode()),"reviewed_size_not_the_selected_version")
        return n,f
    def no_local_file(name):
        need(bool(FILE.fullmatch(name)),"unsafe_file_name")
        return sh("sh","-c",f"'test ! -e /sdcard/Download/{name} && echo absent'")=="absent"
    try:
        offline();workbench()
        phase="create_only_synthetic_versions"
        press("New project");fill("Title",P);press("Save")
        need(locate(lambda n:qa.only_control(n,"New artifact")) is not None,"project_did_not_save")
        press("New artifact");fill("Title",A);fill("Artifact text",V1);press("Save")
        need(locate(lambda n:qa.own_text(n,V1)) is True,"initial_version_not_saved")
        press("Edit as new version");fill(V1,V2,remove=True);press("Save")
        need(locate(lambda n:qa.own_text(n,V2)) is True,"second_version_not_saved")
        r["steps"].append("Created and edited a project artifact using only two predetermined synthetic versions.")
        def local_choice(n,f):
            ok=qa.only_control(n,"OK") or qa.only_control(n,"Ok")
            need(ok is not None,"explicit_confirm_missing")
            qa.tap(S,ok)
            ns=seen(lambda n:any(a.get("package") in DOCS for a in n),"new_document_picker_not_observed")
            if not local_downloads_picker(ns,f):
                toggle=doc_control(ns,"Show roots")
                need(toggle is not None,"local_root_control_not_found")
                qa.tap(S,toggle)
                root=seen(lambda n:doc_control(n,"Downloads"),"local_downloads_root_not_clickable")
                qa.tap(S,doc_control(root,"Downloads"))
            return seen(lambda n:local_downloads_picker(n,f),"exact_verified_local_picker_unavailable")
        phase="picker_pending_caller_recreated"
        old_view();n,first=review(V1)
        need(no_local_file(first),"unexpected_file_before_picker")
        # Do not force-stop or manually relaunch: either would cancel the outstanding picker route.
        def target_pid():
            result=subprocess.run(["adb","-s",S,"shell","pidof",q.PACKAGE],
                                  capture_output=True,timeout=10,check=False)
            if result.returncode==1 and not result.stdout.strip() and not result.stderr.strip():
                return None
            value=result.stdout.decode("ascii","replace").strip()
            need(result.returncode==0 and not result.stderr.strip() and bool(re.fullmatch(r"\d{1,7}",value)),
                 "target_pid_probe_failed")
            return value
        original_pid=target_pid()
        need(original_pid is not None,"original_pid_unavailable")
        ns=local_choice(n,first)
        phase="android_background_kill_command"
        sh("am","kill","--user","0",q.PACKAGE)
        phase="observe_pending_after_android_pid_loss"
        for _ in range(12):
            if target_pid() is None:break
            time.sleep(.5)
        else:raise ValueError("android_did_not_reclaim_background_process")
        ns=seen(lambda a:local_downloads_picker(a,first),"pending_picker_not_preserved")
        need(target_pid() is None,"guest_process_restarted_before_confirmation")
        r["caller_process_absent_before_confirmation"]=True
        qa.tap(S,doc_control(ns,"Save") or doc_control(ns,"SAVE"))
        n=seen(lambda z:qa.only_control(z,"Chat tools") and not any(a.get("package") in DOCS for a in z),
               "recreated_caller_not_visible_after_confirmation")
        new_pid=target_pid()
        need(new_pid is not None and new_pid!=original_pid,"distinct_new_process_not_witnessed")
        r["new_caller_process_after_confirmation"]=True
        r["expired_message_visible"]=qa.own_text(n,"Export request expired or destination is invalid. Select the artifact again.") is True
        expected=hashlib.sha256(V1.encode()).hexdigest()
        empty=hashlib.sha256(b"").hexdigest()
        def local_sha(filename):
            need(bool(FILE.fullmatch(filename)),"unsafe_file_name")
            val=sh("sh","-c",f"'test -f /sdcard/Download/{filename} && sha256sum /sdcard/Download/{filename} || true'")
            if not val:return None
            h=val.split()[0]
            need(bool(re.fullmatch(r"[a-f0-9]{64}",h)),"local_digest_not_available")
            return h
        actual=None
        for _ in range(12):
            actual=local_sha(first)
            if actual==expected:break
            time.sleep(.5)
        r["after_recreation"]=("selected_version" if actual==expected else "zero_byte_file" if actual==empty
                               else "missing" if actual is None else "unexpected_content")
        r["steps"].append("Confirmed only the built-in local Downloads picker after observing the prior process go away and a distinct caller PID appear.")
        phase="normal_retry_writes_only_selected_historical_version"
        workbench();press(P);press(A);old_view()
        n,now=review(V1)
        need(now!=first and no_local_file(now),"retry_name_not_distinct")
        ns=local_choice(n,now)
        qa.tap(S,doc_control(ns,"Save") or doc_control(ns,"SAVE"))
        retried=None
        for _ in range(16):
            retried=local_sha(now)
            if retried==expected:break
            time.sleep(.5)
        need(retried==expected,"normal_retry_did_not_write_exact_historical_bytes")
        r["steps"].append("Normal explicit retry wrote exactly the previously selected historical bytes at a separate Downloads target.")
        phase="recreated_picker_cancel_does_not_create_file"
        workbench();press(P);press(A)
        need(locate(lambda n:qa.own_text(n,V2)) is True,"current_version_not_visible_for_cancel")
        n,canceled=review(V2)
        need(canceled not in (first,now) and no_local_file(canceled),"cancel_target_not_distinct")
        original_pid=target_pid();need(original_pid is not None,"cancel_original_pid_unavailable")
        local_choice(n,canceled)
        sh("am","kill","--user","0",q.PACKAGE)
        for _ in range(12):
            if target_pid() is None:break
            time.sleep(.5)
        else:raise ValueError("cancel_process_not_reclaimed")
        seen(lambda n:local_downloads_picker(n,canceled),"cancel_picker_not_preserved")
        need(target_pid() is None,"cancel_process_restarted_before_cancel")
        sh("input","keyevent","KEYCODE_BACK")
        seen(lambda n:qa.only_control(n,"Chat tools") and not any(x.get("package") in DOCS for x in n),
             "new_caller_not_visible_after_cancel")
        new_pid=target_pid()
        need(new_pid is not None and new_pid!=original_pid,"cancel_new_process_not_observed")
        need(no_local_file(canceled),"unexpected_file_after_recreated_cancel")
        r["recreated_cancel_no_file"]=True
        r["steps"].append("Canceled another reviewed chooser using Android Back after its separate caller-process reclaim; no file was created.")
        phase="fresh_project_retains_both_versions"
        pid=sh("pidof",q.PACKAGE);need(re.fullmatch(r"\d{1,7}",pid),"prior_pid_missing")
        sh("am","force-stop",q.PACKAGE);need(q.launch_explicit(S)["status"]=="PASS","fresh_app_launch_failed")
        need(sh("pidof",q.PACKAGE)!=pid,"fresh_pid_not_seen")
        workbench();press(P);press(A)
        need(locate(lambda n:qa.own_text(n,V2)) is True,"latest_version_lost")
        old_view();offline()
        r["steps"].append("Both synthetic saved versions remained intact in a new app process.")
        r["status"]="PASS" if r["after_recreation"]=="selected_version" else "REPRODUCED"
    except (ValueError,OSError,subprocess.SubprocessError) as e:
        r.update(status="PARTIAL" if r["steps"] else "BLOCKED",phase=phase,error=str(e) if isinstance(e,ValueError) and re.fullmatch(r"[a-z_]{1,80}",str(e)) else type(e).__name__)
    return r

if __name__=="__main__":
    p=argparse.ArgumentParser()
    for k in ("target","apk_dir","out"):p.add_argument(k,type=Path)
    a=p.parse_args();t=qa.read_target(a.target)
    need((t["commit"],t["apk_sha256"])==EXACT,"wrong_target")
    a.out.mkdir(exist_ok=False,parents=True);sm=a.out/"smoke";sm.mkdir()
    if q.smoke(argparse.Namespace(**qa.bind(t),apk=a.apk_dir/t["apk_name"],out=sm,
          execute_smoke=True,disposable_offline=True))!=0:raise SystemExit(1)
    receipt=json.loads((sm/"smoke.json").read_text())
    need(receipt.get("checks",{}).get("installed_apk_sha256")==EXACT[1],"wrong_app")
    r=probe()
    q.write_json(a.out/"picker-process-reclaim.json",{**qa.bind(t),**r})
    raise SystemExit(r["status"]!="PASS")
