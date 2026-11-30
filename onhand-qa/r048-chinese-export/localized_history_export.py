"""Exact r048 Android historical export review before any file is created, in zh-Hans and zh-Hant."""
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

LABELS={
  "en":("Projects","Chat tools","AI workbench","Manage notes, artifacts, versions and linked chats.","Close","Version 1",
        "Save selected version to file","Save artifact","Cancel","Normal chat"),
  "zh-Hans":("项目","聊天工具","AI 工作台","管理笔记、成果、版本与关联聊天。","关闭","版本 1",
           "将所选版本保存为文件","保存成果文件","取消","普通聊天"),
  "zh-Hant":("專案","聊天工具","AI 工作台","管理筆記、成果、版本與連結對話。","關閉","版本 1",
           "將選取的版本儲存為檔案","儲存成果檔案","取消","一般聊天"),
}
NEEDLES={
 "zh-Hans":("仅保存所选内容：","字节","目标位置的提供方可能同步文件。"),
 "zh-Hant":("僅儲存所選內容：","位元組","目的地提供者可能同步檔案。"),
}

def localized_review(nodes,loc):
    prefix,unit,provider=NEEDLES[loc]
    title=LABELS[loc][7]
    pattern=re.compile(re.escape(prefix)+r"(OnHand-AI-project-version-[1-9]\d{9,15}\.txt)（([1-9]\d{0,6}) "+unit+r"）。")
    result=[]
    for item in nodes:
        if item.get("package")!=q.PACKAGE:continue
        text=item.get("text","")
        m=pattern.search(text)
        if m and provider in text:result.append((m[1],int(m[2])))
    return result[0] if len(result)==1 and qa.own_text(nodes,title) else None

def probe():
    r={"status":"BLOCKED","steps":[],"scope":"Local synthetic project version export through Android DocumentsUI across caller recreation only. No user data, sharing, or grade."}
    phase="isolated_guest"
    loc="en"
    r["locale_results"]={}
    r["scope"]="Actual Android r048 Chinese historical export preview and cancellation in both scripts, positive exact local Downloads write in Traditional Chinese only. Synthetic data; no cloud or sync."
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
        projects, tools, title, desc, *_=LABELS[loc]
        n=seen(lambda a:qa.only_control(a,tools) or qa.own_text(a,"Test advertisement"),"home_missing")
        if loc=="en":qa.close_known_startup_dialog(S,n)
        n=seen(lambda a:qa.only_control(a,tools),"workbench_action_absent")
        qa.tap(S,qa.only_control(n,tools))
        _,p=qa.scroll_to_own(S,title,max_swipes=6,matcher=lambda n:qa.only_control(n,projects+" · "+desc))
        need(p is not None,"projects_entry_missing");qa.tap(S,p)
        seen(lambda a:qa.own_text(a,projects),"projects_dialog_missing")
    def locate(f,up=True):
        for direction in (up,not up):
            prev=None
            for _ in range(9):
                ns=qa.ui_nodes(S)
                if not qa.own_text(ns,LABELS[loc][0]):break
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
        press(LABELS[loc][5])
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
        def go_home():
            tools=LABELS[loc][1]
            back="OnHand AI · Home" if loc=="en" else "OnHand AI · 返回首頁" if loc=="zh-Hant" else "OnHand AI · 返回首页"
            ns,_=qa.wait_ui(S,lambda n:qa.only_control(n,tools) or qa.only_control(n,back),tries=5)
            if ns is None:
                sh("input","keyevent","KEYCODE_BACK")
                ns=seen(lambda n:qa.only_control(n,tools) or qa.only_control(n,back),"home_control_not_found")
            if not qa.only_control(ns,tools):
                qa.tap(S,qa.only_control(ns,back))
                seen(lambda n:qa.only_control(n,tools),"home_after_locale_not_found")
        phase="close_initial_noncancelable_project"
        press(LABELS[loc][4])
        go_home()
        value=qa.LOCALES["en"][3]
        current="en"
        for nxt,wanted in (("zh-Hans","简体中文"),("zh-Hant","繁體中文")):
            phase="change_"+nxt.lower().replace("-","_")
            ok,_=qa.language_transition(S,current,value,wanted,nxt,wanted)
            need(ok,"locale_transition_missing")
            current,loc,value=nxt,nxt,wanted
            go_home()
            phase="project_history_"+nxt.lower().replace("-","_")
            workbench();press(P);press(A)
            need(locate(lambda n:qa.own_text(n,V2)) is True,"current_history_unavailable")
            old_view()
            phase="localized_old_review_"+nxt.lower().replace("-","_")
            press(LABELS[loc][6])
            n=seen(lambda n:localized_review(n,loc) and qa.only_control(n,LABELS[loc][8]),"localized_exact_review_not_seen")
            f,amount=localized_review(n,loc)
            need(amount==len(V1.encode()) and no_local_file(f),"selected_old_bytes_or_file_collision")
            qa.tap(S,qa.only_control(n,LABELS[loc][8]))
            seen(lambda n:qa.own_text(n,LABELS[loc][0]) and not any(x.get("package") in DOCS for x in n),
                "localized_cancel_does_not_return_to_project")
            need(no_local_file(f),"cancel_created_file")
            if locate(lambda n:qa.own_text(n,V1)) is not True:old_view()
            need(locate(lambda n:qa.own_text(n,V1)) is True,"cancel_mutated_history")
            r["locale_results"][loc]={"old_preview":True,"translated_provider_warning":True,"no_file_on_cancel":True}
            r["steps"].append("Historical bytes and explicit canceled review checked in "+loc)
            if loc=="zh-Hant":
                phase="hant_explicit_local_write"
                press(LABELS[loc][6])
                def confirm_btn(nodes):
                    for label in ("確定","確認","OK","Ok"):
                        p=qa.only_control(nodes,label)
                        if p:return p
                    return None
                v=seen(lambda z:localized_review(z,loc) and confirm_btn(z),"hant_guarded_confirm_missing")
                filename,size=localized_review(v,loc)
                need(size==len(V1.encode()) and filename!=f and no_local_file(filename),"hant_selected_old_version_or_collision")
                qa.tap(S,confirm_btn(v))
                picker=seen(lambda z:any(a.get("package") in DOCS for a in z),"hant_no_android_picker")
                if not local_downloads_picker(picker,filename):
                    root_selector=doc_control(picker,"Show roots")
                    need(root_selector is not None,"scoped_local_downloads_root_unavailable")
                    qa.tap(S,root_selector)
                    roots=seen(lambda z:doc_control(z,"Downloads"),"scoped_local_downloads_not_seen")
                    qa.tap(S,doc_control(roots,"Downloads"))
                picker=seen(lambda z:local_downloads_picker(z,filename),"scoped_local_picker_absent")
                offline()
                qa.tap(S,doc_control(picker,"Save") or doc_control(picker,"SAVE"))
                # Filename is allowlisted by the exact named, local picker after it matched source review.
                need(bool(FILE.fullmatch(filename)),"bad_synthetic_filename")
                expected=hashlib.sha256(V1.encode()).hexdigest()
                code=f"'test -f /sdcard/Download/{filename} && sha256sum /sdcard/Download/{filename} || true'"
                for _ in range(18):
                    if sh("sh","-c",code).split()[:1]==[expected]:break
                    time.sleep(.5)
                else:raise ValueError("hant_local_bytes_mismatch")
                need(no_local_file(f),"canceled_target_still_absent")
                phase="hant_after_local_save_history"
                # Native export dismisses this workspace. Re-open via main UI; do not relaunch with adb.
                go_home()
                workbench();press(P);press(A)
                need(locate(lambda n:qa.own_text(n,V2)) is True,"current_unchanged_after_local_export")
                old_view()
                r["locale_results"][loc].update(exact_local_historical_bytes=True,current_version_unchanged=True)
                r["steps"].append("Traditional Chinese explicit local Downloads save wrote exactly the older synthetic version. Both source versions re-opened.")
            phase="close_"+nxt.lower().replace("-","_")
            press(LABELS[loc][4])
            go_home()
        phase="restore_original"
        ok,_=qa.language_transition(S,current,value,qa.LOCALES[current][3],"en",qa.LOCALES["en"][3])
        need(ok,"restore_system_language_not_seen")
        offline()
        r["restored_original_locale"]=True;r["status"]="PASS"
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
    q.write_json(a.out/"localized-history-export.json",{**qa.bind(t),**r})
    raise SystemExit(r["status"]!="PASS")
