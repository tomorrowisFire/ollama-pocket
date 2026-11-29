#!/usr/bin/env python3
"""Provisioning companion for the isolated QA workflow.

Uses an exact successful public build, never the QA source tree as app identity.
Review packets are requests, not completed independent evaluations.
"""
import argparse
import hashlib
import http.client
import json
import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

import onhand_virtual_eval as q

TASKS = {
    "A": "Complete three local turns, edit/retry, cancel and recover; verify saved turns and draft.",
    "B": "Analyze synthetic TXT, Office, PDF/OCR and ZIP files with known ground truth; verify range and omissions.",
    "C": "Generate and copy code, verify outputs in an isolated fixture harness; identify unexecuted code honestly.",
    "D": "Run a reviewed ten-step workflow; exercise pause, bounded retry, cancel and recovery.",
    "E": "Test approved synthetic provider calls and authorization/stream/error paths; without test endpoint or credentials mark NOT_RUN.",
    "F": "Run synthetic speech/recognition/playback and cancellation; report actual language and timing evidence or NOT_RUN.",
    "G": "Use an authorized small synthetic local model; verify inference, model selection and cancellation; no physical GPU/RPC claims.",
    "H": "Inspect phone/tablet layout, landscape, IME, focus and visible controls using actual screenshots and UI interaction.",
    "I": "Exercise KO/EN/JA/zh-Hans/zh-Hant screens and error messages; record actual clipping and translation evidence.",
    "J": "Inspect isolated recovery, permissions, offline behavior and approved data flows; no production credentials or personal data."
}

def run(*args, timeout=90):
    return subprocess.run(args, check=True, capture_output=True, text=True, timeout=timeout).stdout

def read_target(path):
    data = json.loads(path.read_text(encoding="utf-8"))
    if (data.get("schema") != 1 or not q.match(data.get("commit"),40)
            or not q.match(data.get("apk_sha256"),64)
            or type(data.get("run_id")) is not int or data["run_id"] < 1
            or type(data.get("artifact_id")) is not int or data["artifact_id"] < 1
            or not re.fullmatch(r"[A-Za-z0-9_.-]+\.apk",data.get("apk_name",""))
            or not re.fullmatch(r"[A-Za-z0-9_.-]+",data.get("artifact_name",""))):
        raise ValueError("Invalid immutable build target")
    return data

def acquire(t, repo, out):
    if repo != "tomorrowisFire/ollama-pocket":
        raise ValueError("Wrong source repository")
    meta = json.loads(run("gh","api",f"repos/{repo}/actions/artifacts/{t['artifact_id']}"))
    workflow = meta.get("workflow_run",{})
    if (meta.get("id") != t["artifact_id"] or meta.get("name") != t["artifact_name"]
            or meta.get("expired") is not False or workflow.get("id") != t["run_id"]
            or workflow.get("head_sha") != t["commit"]):
        raise ValueError("Artifact identity mismatch")
    receipt = json.loads(run("gh","api",f"repos/{repo}/actions/runs/{t['run_id']}"))
    if receipt.get("head_sha") != t["commit"] or receipt.get("conclusion") != "success":
        raise ValueError("Build not verified")
    out.mkdir(parents=True,exist_ok=False)
    run("gh","run","download",str(t["run_id"]),"--repo",repo,"--name",t["artifact_name"],
        "--dir",str(out),timeout=240)
    apk = out/t["apk_name"]
    if not apk.is_file() or q.sha256(apk) != t["apk_sha256"]:
        raise ValueError("Exact APK digest mismatch")
    print("Exact public APK verified:", t["commit"],t["apk_sha256"])

def bind(t):
    return {k:t[k] for k in ("commit","apk_sha256")}

def evidence(path, root):
    return {"path":str(path.relative_to(root)),"sha256":q.sha256(path)}

def capture_ui(serial, out):
    """Collect observations, not a screenshot quality verdict."""
    observations = []
    for name, width, height, dpi in (("phone",1080,1920,440),("tablet",1080,1440,240),
                                    ("landscape",1920,1080,320)):
        stage="request_override"
        try:
            q.adb("-s",serial,"shell","wm","size",f"{width}x{height}")
            q.adb("-s",serial,"shell","wm","density",str(dpi))
            stage="launch"
            launch=q.launch_explicit(serial)
            if launch["status"] != "PASS":
                raise ValueError("Profile launcher was not confirmed")
            stage="verify_override"
            size=q.adb("-s",serial,"shell","wm","size")
            density=q.adb("-s",serial,"shell","wm","density")
            receipt={"size":re.findall(r"(?m)^(?:Physical|Override) size: (\d{2,5}x\d{2,5})\s*$",size),
                     "density":re.findall(r"(?m)^(?:Physical|Override) density: (\d{2,4})\s*$",density)}
            same_size=f"Override size: {width}x{height}" in size.splitlines()
            same_density=f"Override density: {dpi}" in density.splitlines()
            if not (same_size and same_density):
                observations.append({"profile":name,"status":"BLOCKED","failure_stage":stage,
                                     "size_override_verified":same_size,"density_override_verified":same_density,
                                     "display_values":receipt})
                continue
            stage="capture"
            time.sleep(0.8)
            image=q.adb("-s",serial,"exec-out","screencap","-p",binary=True,timeout=25)
            if not image.startswith(b"\x89PNG\r\n\x1a\n") or len(image)>20*1024*1024:
                raise ValueError("Screenshot unavailable")
            path=out/f"{name}.png"
            with path.open("xb") as f:
                f.write(image)
            # The screenshot may be blank if Android enforces secure-window policy.
            # Never disable FLAG_SECURE or assign a visual PASS from process liveness.
            observations.append({"profile":name,"requested_pixels":[width,height],
                                 "requested_density":dpi,"activity_manager":launch,
                                 "process_present":bool(q.adb("-s",serial,"shell","pidof",q.PACKAGE)),
                                 "screenshot":evidence(path,out),"visual_assessment":"NOT_RUN",
                                 "profile_override_verified":True,
                                 "image_distinct": all(old.get("screenshot",{}).get("sha256") != q.sha256(path)
                                                       for old in observations)})
        except (OSError,ValueError,subprocess.SubprocessError) as exc:
            observations.append({"profile":name,"status":"BLOCKED","failure_stage":stage,"reason":type(exc).__name__})
    try:
        q.adb("-s",serial,"shell","wm","size","reset")
        q.adb("-s",serial,"shell","wm","density","reset")
    except (OSError,subprocess.SubprocessError):
        pass
    return observations

def ui_nodes(serial):
    # Foreground offline app only. Do not export complete XML trees or arbitrary visible text.
    remote = "/data/local/tmp/onhand-virtual-ui.xml"
    q.adb("-s",serial,"shell","uiautomator","dump",remote,timeout=20)
    try:
        data=q.adb("-s",serial,"exec-out","cat",remote,binary=True,timeout=12)
        if len(data)>512*1024 or b"<!DOCTYPE" in data or b"<!ENTITY" in data:
            raise ValueError("UI tree limit")
        return list(ET.fromstring(data).iter("node"))
    finally:
        q.adb("-s",serial,"shell","rm","-f",remote)

def only_control(nodes, description):
    matches=[n for n in nodes if n.get("package")==q.PACKAGE and
             description in (n.get("text"),n.get("content-desc")) and
             n.get("enabled")=="true" and n.get("clickable")=="true"]
    if len(matches)!=1:
        return None
    rect=re.fullmatch(r"\[(\d{1,5}),(\d{1,5})\]\[(\d{1,5}),(\d{1,5})\]",matches[0].get("bounds",""))
    if not rect:
        return None
    x1,y1,x2,y2=map(int,rect.groups())
    return ((x1+x2)//2,(y1+y2)//2) if x1<x2 and y1<y2 else None

def close_known_startup_dialog(serial, nodes):
    app = [n for n in nodes if n.get("package") == q.PACKAGE]
    # Normal debug first-run dialog. Do not change settings or suppress ads.
    if not any(n.get("text") == "Test advertisement" for n in app):
        return False
    point = only_control(app, "CLOSE") or only_control(app, "Close")
    if point is None:
        return False
    q.adb("-s",serial,"shell","input","tap",str(point[0]),str(point[1]))
    return True

def wait_ui(serial, predicate, tries=5):
    last_error=None
    for attempt in range(tries):
        try:
            nodes=ui_nodes(serial)
            if predicate(nodes):
                return nodes,None
            last_error="control_or_app_not_visible"
        except (OSError, ValueError, subprocess.SubprocessError, ET.ParseError) as e:
            last_error=type(e).__name__
        if attempt + 1 < tries:
            time.sleep(0.65)
    return None,last_error

def functional_seed(serial):
    steps=[]
    stage="home_census"
    def failed(reason):
        return {"status":"PARTIAL" if steps else "BLOCKED","failure_stage":stage,
                "reason":reason,"steps":steps}
    def actual_home(nodes):
        return (only_control(nodes, "Open chat history and menu") is not None or
                any(n.get("package")==q.PACKAGE and n.get("text")=="Test advertisement" for n in nodes))
    try:
        initial,reason=wait_ui(serial,actual_home)
        if initial is None:
            return failed(reason)
        steps.append({"case":"home or known debug dialog exposes own-package controls","status":"PASS"})
        stage="dismiss_known_debug_dialog"
        if close_known_startup_dialog(serial,initial):
            initial,reason=wait_ui(serial,lambda nodes:only_control(nodes,"Open chat history and menu") is not None)
            if initial is None:
                return failed(reason)
            steps.append({"case":"closed actual test advertisement with its own Close button","status":"PASS"})
        stage="open_drawer"
        menu=only_control(initial,"Open chat history and menu")
        if menu is None:
            return failed("unique_home_menu_not_visible")
        q.adb("-s",serial,"shell","input","tap",str(menu[0]),str(menu[1]))
        stage="drawer_settings"
        screen,reason=wait_ui(serial,lambda nodes:only_control(nodes,"Settings") is not None)
        if screen is None:
            return failed(reason)
        settings=only_control(screen,"Settings")
        steps.append({"case":"actual tap opens menu and exposes Settings","status":"PASS"})
        stage="read_settings"
        q.adb("-s",serial,"shell","input","tap",str(settings[0]),str(settings[1]))
        def heading(nodes):
            return any(n.get("package")==q.PACKAGE and n.get("text") in
                       ("App language","Customize the interface and inference.") for n in nodes)
        final,reason=wait_ui(serial,heading)
        if final is None:
            return failed(reason)
        steps.append({"case":"actual tap opens settings and exposes a settings heading","status":"PASS"})
        return {"status":"PARTIAL","steps":steps,
                "scope":"Only actual H/I navigation subcases; no feature score or full coverage."}
    except (OSError, ValueError, subprocess.SubprocessError, ET.ParseError) as e:
        return failed(type(e).__name__)

LOCALES = {
    "en": ("Open chat history and menu","Settings","App language","System default",
           "Customize the interface and inference."),
    "ko": ("대화 목록과 앱 메뉴 열기","설정","앱 언어","시스템 기본값",
           "앱 화면과 추론 방식을 원하는 대로 설정하세요."),
    "ja": ("チャット履歴とメニューを開く","設定","アプリの言語","システム設定",
           "画面と推論方法を設定できます。"),
    "zh-Hans": ("打开对话记录和菜单","设置","应用语言","跟随系统",
           "自定义界面和推理方式。"),
    "zh-Hant": ("開啟對話記錄和選單","設定","應用程式語言","跟隨系統",
           "自訂介面與推論方式。"),
}

def tap(serial,point):
    if point is None:
        raise ValueError("Expected unambiguous own-package control")
    q.adb("-s",serial,"shell","input","tap",str(point[0]),str(point[1]))

def language_value(nodes, language_name, label):
    return only_control(nodes,language_name+" "+label) or only_control(nodes,language_name+"\n"+label)

def settings_at(serial,key):
    menu,pane,_,_,intro=LOCALES[key]
    def inside(nodes):
        return any(node.get("package")==q.PACKAGE and node.get("text")==intro for node in nodes)
    nodes,reason=wait_ui(serial,lambda nodes:inside(nodes) or only_control(nodes,menu) is not None or only_control(nodes,pane) is not None)
    if nodes is None:
        return None,reason
    if inside(nodes):
        return nodes,None
    if only_control(nodes,pane) is None:
        tap(serial,only_control(nodes,menu))
        nodes,reason=wait_ui(serial,lambda nodes:only_control(nodes,pane) is not None)
        if nodes is None:
            return None,reason
    tap(serial,only_control(nodes,pane))
    return wait_ui(serial,inside)

def android_picker_choice(nodes, title, choice):
    owned=lambda n: n.get("package") == q.PACKAGE
    # AlertDialog from the pinned app uses ListView + CheckedTextView rows.
    # A row can be handled by the parent ListView, without a clickable node flag.
    if not any(owned(n) and n.get("text") == title for n in nodes):
        return None, "expected_dialog_title_not_visible"
    target = [n for n in nodes if owned(n) and n.get("enabled") == "true" and
              choice in (n.get("text"),n.get("content-desc"))]
    if len(target) != 1:
        return None, "choice_absent_or_ambiguous"
    if target[0].get("clickable") == "true":
        return only_control(nodes,choice), "clickable_choice"
    for listing in nodes:
        if (owned(listing) and listing.get("class") == "android.widget.ListView" and
                target[0] in list(listing.iter("node")) and
                target[0].get("class") in ("android.widget.CheckedTextView","android.widget.TextView")):
            rect=re.fullmatch(r"\[(\d{1,5}),(\d{1,5})\]\[(\d{1,5}),(\d{1,5})\]",target[0].get("bounds",""))
            if rect:
                x1,y1,x2,y2=map(int,rect.groups())
                if x1<x2 and y1<y2:
                    return ((x1+x2)//2,(y1+y2)//2), "native_list_row"
    return None,"choice_not_actionable"

def bounded_screen(serial,path):
    image=q.adb("-s",serial,"exec-out","screencap","-p",binary=True)
    if image.startswith(b"\x89PNG\r\n\x1a\n") and 0<len(image)<=10*1024*1024:
        with path.open("xb") as f:
            f.write(image)


def language_transition(serial,current_key,current_value,next_choice,next_key,next_value):
    nodes,reason=settings_at(serial,current_key)
    if nodes is None:
        return False,reason
    label=LOCALES[current_key][2]
    point=language_value(nodes,label,current_value)
    if point is None:
        return False,"unambiguous_current_language_setting_not_visible"
    tap(serial,point)
    picker_state="not_seen"
    def option(panel):
        nonlocal picker_state
        point,picker_state=android_picker_choice(panel,label,next_choice)
        return point is not None
    choices,reason=wait_ui(serial,option)
    if choices is None:
        return False,"language_choice_not_visible:"+str(reason)+":"+picker_state
    point,picker_state=android_picker_choice(choices,label,next_choice)
    tap(serial,point)
    after,reason=settings_at(serial,next_key)
    if after is None:
        return False,"translated_settings_not_visible:"+str(reason)
    return (True,None) if language_value(after,LOCALES[next_key][2],next_value) else (False,"new_setting_value_not_visible")

def locale_seed(serial):
    """Exercise the real Android dialog, translated panel, restart, and undo on the disposable profile."""
    steps=[]
    stage="en_system_to_ko"
    try:
        for source,value,choice,target,target_value,stage in (
            ("en",LOCALES["en"][3],"한국어","ko","한국어","en_system_to_ko"),
            ("ko","한국어","日本語","ja","日本語","ko_to_ja"),
            ("ja","日本語","简体中文","zh-Hans","简体中文","ja_to_zh_hans"),
            ("zh-Hans","简体中文","繁體中文","zh-Hant","繁體中文","zh_hans_to_zh_hant"),
            ("zh-Hant","繁體中文","English","en","English","zh_hant_to_en_explicit")):
            passed,reason=language_transition(serial,source,value,choice,target,target_value)
            if not passed:
                return {"status":"PARTIAL","failure_stage":stage,"reason":reason,"steps":steps}
            steps.append({"case":stage,"status":"PASS"})
        stage="explicit_english_cold_restart"
        q.adb("-s",serial,"shell","am","force-stop",q.PACKAGE)
        if q.launch_explicit(serial)["status"] != "PASS":
            return {"status":"PARTIAL","failure_stage":stage,"reason":"restart_not_confirmed","steps":steps}
        nodes,reason=settings_at(serial,"en")
        if nodes is None or language_value(nodes,LOCALES["en"][2],"English") is None:
            return {"status":"PARTIAL","failure_stage":stage,"reason":reason or "explicit_setting_not_restored","steps":steps}
        steps.append({"case":stage,"status":"PASS"})
        stage="restore_system_default"
        passed,reason=language_transition(serial,"en","English",LOCALES["en"][3],"en",LOCALES["en"][3])
        if not passed:
            return {"status":"PARTIAL","failure_stage":stage,"reason":reason,"steps":steps}
        steps.append({"case":stage,"status":"PASS"})
        return {"status":"PARTIAL","steps":steps,"scope":"App settings labels and selection only, not translation coverage, voice or full evaluation."}
    except (OSError,ValueError,subprocess.SubprocessError,ET.ParseError) as e:
        return {"status":"PARTIAL","failure_stage":stage,"reason":type(e).__name__,"steps":steps}


DRAFT_QA = "OnHandQaDraftA55"
APP_HOME = "OnHand AI · Home"
DOC_UI = {"com.android.documentsui","com.google.android.documentsui"}

def own_text(nodes, text):
    return any(n.get("package")==q.PACKAGE and n.get("text")==text for n in nodes)

def composer(nodes, expected=None):
    candidates=[]
    for n in nodes:
        if n.get("package")!=q.PACKAGE or n.get("class")!="android.widget.EditText" or n.get("enabled")!="true":
            continue
        seen=n.get("text","")
        is_empty=seen in ("","Message…","Message...")
        if (expected is None and not is_empty) or (expected is not None and seen!=expected):
            continue
        rect=re.fullmatch(r"\[(\d{1,5}),(\d{1,5})\]\[(\d{1,5}),(\d{1,5})\]",n.get("bounds",""))
        if rect:
            x1,y1,x2,y2=map(int,rect.groups())
            if x1<x2 and y1<y2:
                candidates.append(((x1+x2)//2,(y1+y2)//2))
    return candidates[0] if len(candidates)==1 else None

PREVIEW_FIXTURES = (
    ("txt","OnHand-QA-preview-only.txt","Offline read-only preview. Rivet count is 23. Synthetic test only."),
    ("docx","OnHand-QA-preview-office.docx","Office sample. Washer count is 41. Synthetic test only."),
    ("pdf","OnHand-QA-preview-pdf.pdf","PDF sample. Fixture count is 57. Synthetic test only."),
)

def build_preview_fixture(path,kind,sample):
    """Small, synthetic parser inputs with no links, external parts, or personal data."""
    if kind=="txt":
        with path.open("x",encoding="ascii") as f:f.write(sample+"\n")
        return
    if kind=="docx":
        manifest='<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>'
        rel='<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>'
        document=ET.Element("{http://schemas.openxmlformats.org/wordprocessingml/2006/main}document")
        body=ET.SubElement(document,"{http://schemas.openxmlformats.org/wordprocessingml/2006/main}body")
        para=ET.SubElement(body,"{http://schemas.openxmlformats.org/wordprocessingml/2006/main}p")
        span=ET.SubElement(para,"{http://schemas.openxmlformats.org/wordprocessingml/2006/main}r")
        ET.SubElement(span,"{http://schemas.openxmlformats.org/wordprocessingml/2006/main}t").text=sample
        with zipfile.ZipFile(path,"x",zipfile.ZIP_DEFLATED) as z:
            for name,data in (("[Content_Types].xml",manifest),("_rels/.rels",rel),("word/document.xml",ET.tostring(document,encoding="utf-8"))):
                z.writestr(zipfile.ZipInfo(name,date_time=(2026,11,29,0,0,0)),data)
        return
    if kind!="pdf" or not re.fullmatch(r"[A-Za-z0-9 .]+",sample):raise ValueError("unexpected synthetic fixture format")
    stream=f"BT /F1 14 Tf 72 725 Td ({sample}) Tj ET\n".encode("ascii")
    objects=[b"<< /Type /Catalog /Pages 2 0 R >>",b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
             b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
             b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
             f"<< /Length {len(stream)} >>\nstream\n".encode()+stream+b"endstream"]
    content=bytearray(b"%PDF-1.4\n");offsets=[]
    for i,o in enumerate(objects,1):
        offsets.append(len(content));content.extend(f"{i} 0 obj\n".encode()+o+b"\nendobj\n")
    xref=len(content);content.extend(f"xref\n0 {len(offsets)+1}\n0000000000 65535 f \n".encode())
    for offset in offsets:content.extend(f"{offset:010d} 00000 n \n".encode())
    content.extend(f"trailer\n<< /Size {len(offsets)+1} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode())
    with path.open("xb") as f:f.write(content)

def model_free_preview_seed(serial,out,typed,fixture):
    """Check an actual file preview, not inference, and never modify the tested app draft."""
    result={"status":"BLOCKED","steps":[]}
    stage="synthetic_fixture"
    def blocked(reason):
        return {**result,"failure_stage":stage,"reason":reason},None
    def pass_step(case):
        result["steps"].append({"case":case,"status":"PASS"})
    try:
        if not re.fullmatch(r"emulator-[0-9]+",serial) or any(
            q.adb("-s",serial,"shell","settings","get","global",k)!=v
            for k,v in (("airplane_mode_on","1"),("wifi_on","0"),("mobile_data","0"))):
            return blocked("offline_guard")
        kind,filename,sample=fixture
        path=out/filename
        remote="/sdcard/Download/"+filename
        build_preview_fixture(path,kind,sample)
        q.adb("-s",serial,"push",str(path),remote)
        if q.adb("-s",serial,"shell","sha256sum",remote).split()[0:1]!=[q.sha256(path)]:
            return blocked("guest_fixture_hash")
        stage="no_model_normal_range"
        point=only_control(typed,"Attach file")
        if point is None:return blocked("no_exact_attach_control")
        tap(serial,point)
        nodes,why=wait_ui(serial,lambda ns:own_text(ns,"Text / Office / PDF text") and
                          (only_control(ns,"OK") or only_control(ns,"Ok")) is not None)
        if nodes is None:return blocked("range_dialog_not_visible")
        pass_step("normal no-model Attach opens the actual bounded range dialog")
        tap(serial,only_control(nodes,"OK") or only_control(nodes,"Ok"))
        stage="actual_system_picker"
        picked,why=local_picker_file(serial,filename)
        if not picked:return blocked(why)
        stage="read_only_review"
        def review(ns):
            return (own_text(ns,"Preview extracted text")
                and any(n.get("package")==q.PACKAGE and n.get("class")=="android.widget.TextView"
                    and sample in n.get("text","") and n.get("long-clickable")!="true" for n in ns))
        nodes,why=wait_ui(serial,review,tries=10)
        if nodes is None:return blocked("exact_noneditable_excerpt_not_visible")
        title_actions=("Add excerpt to question","ADD EXCERPT TO QUESTION","Copy excerpt","COPY EXCERPT",
                       "Import to knowledge workspace","IMPORT TO KNOWLEDGE WORKSPACE")
        if any(only_control(nodes,a) or own_text(nodes,a) for a in title_actions):
            return blocked("unexpected_mutating_action")
        pass_step("exact synthetic text appears as a non-editable local preview with no insert or copy action")
        control=only_control(nodes,"Close") or only_control(nodes,"CLOSE")
        if control is None:return blocked("preview_close_not_visible")
        tap(serial,control)
        stage="draft_restoration"
        after,why=wait_ui(serial,lambda ns:composer(ns,DRAFT_QA) is not None)
        if after is None:return blocked("same_original_draft_not_observed")
        pass_step("closing the preview preserves the exact original unsent draft")
        result.update(status="PASS",scope="Normal local read-only "+kind+" preview, not model-backed analysis or export.",fixture_sha256=q.sha256(path))
        return result,after
    except (OSError,ValueError,subprocess.SubprocessError,ET.ParseError) as exc:
        return blocked(type(exc).__name__)

def chat_attachment_gate(serial,out):
    result={"chat":{"status":"PARTIAL","steps":[]},"attachment":{"status":"NOT_RUN","steps":[]}}
    chat=result["chat"]; attachment=result["attachment"]
    stage="open_existing_local_home"
    try:
        initial,reason=wait_ui(serial,lambda ns:only_control(ns,APP_HOME) is not None)
        if initial is None:
            chat.update(failure_stage=stage,reason=reason);return result
        tap(serial,only_control(initial,APP_HOME))
        stage="normal_composer"
        home,reason=wait_ui(serial,lambda ns:own_text(ns,"Normal chat") and composer(ns) is not None)
        if home is None:
            chat.update(failure_stage=stage,reason=reason);return result
        tap(serial,composer(home))
        q.adb("-s",serial,"shell","input","text",DRAFT_QA)
        typed,reason=wait_ui(serial,lambda ns:composer(ns,DRAFT_QA) is not None and only_control(ns,"Send") is not None)
        if typed is None:
            chat.update(failure_stage=stage,reason=reason);return result
        chat["steps"].append({"case":"typed into ordinary local composer","status":"PASS"})
        send_screen=typed
        outcomes={}
        for fixture in PREVIEW_FIXTURES:
            if send_screen is None:
                outcomes[fixture[0]]={"status":"NOT_RUN","reason":"earlier flow did not restore proven compose"}
                continue
            outcomes[fixture[0]],send_screen=model_free_preview_seed(serial,out,send_screen,fixture)
        result["attachment"]={"status":"PASS" if all(r["status"]=="PASS" for r in outcomes.values()) else "PARTIAL",
            "formats":outcomes,"scope":"Model-free local preview across only the witnessed fixtures; no OCR, inference or export."}
        if send_screen is None:
            chat.update(reason="attachment flow did not return to actual normal compose; skipped further taps")
            return result
        stage="send_without_model"
        point=only_control(send_screen,"Send")
        if point is None:
            chat.update(failure_stage=stage,reason="exact_send_control_not_visible");return result
        tap(serial,point)
        models,reason=wait_ui(serial,lambda ns:own_text(ns,"Models") and
            (own_text(ns,"Find a model") or own_text(ns,"Recommended quantization based on RAM, storage, CPU and model size.")))
        if models is None:
            chat.update(failure_stage=stage,reason=reason);return result
        chat["steps"].append({"case":"without model, send shows actual Models setup page","status":"PASS"})
        stage="return_same_chat_draft"
        point=only_control(models,APP_HOME)
        if point is None:
            chat.update(failure_stage=stage,reason="same_home_control_not_visible");return result
        tap(serial,point)
        retained,reason=wait_ui(serial,lambda ns:composer(ns,DRAFT_QA) is not None)
        if retained is None:
            chat.update(failure_stage=stage,reason=reason);return result
        chat["steps"].append({"case":"returned via Home to the same unsent draft","status":"PASS"})
        return result
    except (OSError,ValueError,subprocess.SubprocessError,ET.ParseError) as e:
        chat.update(failure_stage=stage,reason=type(e).__name__)
        return result


MODEL_FIXTURE_SHA = "047bf46455a544931cff6fef14d7910154c56afbc23ab1c5e56a72e69912c04b"
MODEL_FIXTURE_NAME = "stories260K.gguf"
SYNTHETIC_FILE = "OnHand-QA-local-note.txt"
SYNTHETIC_TEXT = "Local QA sample. Alder desk count is 17. No personal data."

def rect_of(node):
    m=re.fullmatch(r"\[(\d{1,5}),(\d{1,5})\]\[(\d{1,5}),(\d{1,5})\]",node.get("bounds",""))
    if m:
        x1,y1,x2,y2=map(int,m.groups())
        if x1<x2 and y1<y2:
            return x1,y1,x2,y2
    return None

def document_control(nodes,text):
    # Only Android's local picker and exact positive labels.
    rows=[n for n in nodes if n.get("package") in DOC_UI and n.get("enabled")=="true" and
          text in (n.get("text"),n.get("content-desc"))]
    if len(rows)!=1:
        return None
    node=rows[0]
    candidates=[n for n in nodes if n.get("package")==node.get("package") and
                n.get("clickable")=="true" and n.get("enabled")=="true" and node in list(n.iter("node"))]
    bounds=rect_of(node)
    if not bounds or not candidates:
        return None
    x1,y1,x2,y2=bounds
    return ((x1+x2)//2,(y1+y2)//2)

def local_picker_file(serial,name):
    local,why=wait_ui(serial,lambda ns:any(n.get("package") in DOC_UI for n in ns))
    if local is None:
        return False,"local_document_picker_not_confirmed"
    point=document_control(local,name)
    if point is None:
        downloads=document_control(local,"Downloads")
        if downloads is None:
            roots=document_control(local,"Show roots") or document_control(local,"Open navigation drawer")
            if roots is not None:
                tap(serial,roots)
                local,why=wait_ui(serial,lambda ns:document_control(ns,"Downloads") is not None)
                if local is not None:downloads=document_control(local,"Downloads")
        if downloads is None:
            return False,"local_downloads_root_not_visible"
        tap(serial,downloads)
        local,why=wait_ui(serial,lambda ns:document_control(ns,name) is not None)
        if local is None:return False,"exact_fixture_not_visible"
        point=document_control(local,name)
    tap(serial,point)
    return True,None

def import_control(serial):
    for _ in range(6):
        nodes=ui_nodes(serial)
        if not own_text(nodes,"Models") and not any(n.get("package")==q.PACKAGE and
                                                   n.get("content-desc")==APP_HOME for n in nodes):
            return None
        point=only_control(nodes,"Import GGUF file")
        if point is not None:return point
        scroll=[rect_of(n) for n in nodes if n.get("package")==q.PACKAGE and n.get("scrollable")=="true"
                and n.get("class")=="android.widget.ScrollView"]
        scroll=[r for r in scroll if r and r[3]-r[1]>=130]
        if len(scroll)!=1:return None
        x1,y1,x2,y2=scroll[0];x=(x1+x2)//2
        q.adb("-s",serial,"shell","input","swipe",str(x),str(y1+(y2-y1)*8//10),
              str(x),str(y1+(y2-y1)*3//10),"430")
        time.sleep(.45)
    return None

def local_inventory(serial):
    """Read-only loopback probe on the isolated ADB emulator; no raw inventory is exported."""
    if not re.fullmatch(r"emulator-[0-9]+",serial):
        return None,"unverified_emulator"
    override=q.adb("-s",serial,"forward","tcp:0","tcp:11434")
    if not re.fullmatch(r"[0-9]{4,5}",override) or not 1024<=int(override)<65536:
        return None,"adb_forward_not_confirmed"
    endpoint="tcp:"+override
    conn=http.client.HTTPConnection("127.0.0.1",int(override),timeout=2.0)
    try:
        conn.request("GET","/api/tags",headers={"Accept":"application/json","Connection":"close"})
        response=conn.getresponse()
        if response.status!=200:
            return None,"loopback_status_"+str(response.status)
        data=response.read(16_385)
        if len(data)>16_384:
            return None,"loopback_inventory_oversize"
        payload=json.loads(data)
        if not isinstance(payload,dict) or not isinstance(payload.get("models"),list):
            return None,"loopback_invalid_shape"
        return {m["name"] for m in payload["models"] if isinstance(m,dict) and isinstance(m.get("name"),str)}, "loopback_inventory_read"
    except (OSError, ValueError, http.client.HTTPException) as exc:
        return None,type(exc).__name__
    finally:
        conn.close()
        q.adb("-s",serial,"forward","--remove",endpoint)

def model_diag(serial):
    # Isolate diagnostics to app-owned service presence and bounded error classes.
    try:
        report=q.adb("-s",serial,"shell","dumpsys","activity","services",q.PACKAGE,timeout=8)
        return {"app_ollama_service_present":"OllamaForegroundService" in report and q.PACKAGE in report}
    except (OSError,subprocess.SubprocessError):
        return {"app_ollama_service_present":None}




NATIVE_EXPECTED=frozenset({"libc++_shared.so","libc.so","libm.so","libdl.so","liblog.so",
                           "libollama.so","libllama-server.so"})

def loader_reason(line):
    """Fixed classifications for app-owned ELF loader output, with no raw logs or paths."""
    library=re.search(r'library\s+"(lib[A-Za-z0-9_+.-]{1,80}\.so)"\s+(not found|is not accessible)',line,re.I)
    if library:
        lib,problem=library.groups()
        result={"kind":"missing_dependency" if problem.lower()=="not found" else "linker_namespace",
                "library":lib if lib in NATIVE_EXPECTED else "other"}
        return result
    symbol=re.search(r'cannot locate symbol\s+"([A-Za-z_][A-Za-z0-9_.$@]{0,120})"',line,re.I)
    if symbol:
        return {"kind":"unresolved_symbol","symbol_sha256":hashlib.sha256(symbol[1].encode("ascii")).hexdigest()}
    if re.search(r'bad ELF magic|wrong ELF class|unexpected e_machine|unsupported ELF|ELF file is not',line,re.I):
        return {"kind":"unsupported_elf"}
    if re.search(r'couldn.t map|failed to map|not page.aligned',line,re.I):
        return {"kind":"mapping_or_alignment"}
    if re.search(r'CANNOT LINK EXECUTABLE',line,re.I):
        return {"kind":"loader_unclassified"}
    return None

def app_native_dir(serial):
    report=q.adb("-s",serial,"shell","dumpsys","package",q.PACKAGE,timeout=8)
    candidates=set(re.findall(r'(?m)^\s*(?:nativeLibraryDir|legacyNativeLibraryDir)=(/data/app/[-~=_A-Za-z0-9/.]+)\s*$',report))
    safe_dirs=set()
    for base in candidates:
        if ".." in base.split("/") or not any(seg.startswith(q.PACKAGE+"-") for seg in base.split("/")):
            continue
        if base.endswith("/lib"):
            base+="/arm64"
        if base.endswith("/lib/arm64"):
            safe_dirs.add(base)
    return safe_dirs.pop() if len(safe_dirs)==1 else None

def installed_native_inventory(serial):
    """Check only expected binary names in the exact installed disposable app's extracted directory."""
    if not re.fullmatch(r"emulator-[0-9]+",serial):
        return {"state":"not_an_emulator"}
    try:
        base=app_native_dir(serial)
        if base is None:
            return {"state":"unknown_or_ambiguous_native_dir"}
        verdict={}
        for name in ("libollama.so","libllama-server.so","libc++_shared.so"):
            try:
                out=q.adb("-s",serial,"shell","run-as",q.PACKAGE,"sha256sum",base+"/"+name,timeout=8)
                digest=out.split(maxsplit=1)[0] if out.strip() else ""
                verdict[name]={"state":"file_digest_observed","sha256":digest} if q.match(digest,64) else {"state":"digest_unavailable"}
            except (OSError,subprocess.SubprocessError):
                verdict[name]={"state":"file_missing_or_unreadable"}
        return {"state":"checked","files":verdict}
    except (OSError,subprocess.SubprocessError):
        return {"state":"probe_unavailable"}

_CRASH_NATIVE_NAMES=frozenset(("libollama.so","libllama-server.so"))

def bounded_tombstones(lines, base):
    """Report only own exact native or app process crash blocks, never logs, paths, PCs or addresses."""
    blocks=[]
    active=[]
    for line in lines.splitlines()[-300:]:
        if re.search(r"\*\*\* \*\*\* \*\*\*",line):
            if active:blocks.append(active)
            active=[]
        if len(active)<250:active.append(line)
    if active:blocks.append(active)
    found=[]
    for block in blocks[-12:]:
        record="\n".join(block)
        identity=re.search(r"(?:Cmdline:\s*|>>>\s*)([^\s<>{}]{1,240})(?:\s|$)",record)
        if not identity:
            continue
        name=identity[1]
        engine=name[len(base)+1:] if name.startswith(base+"/") else ""
        if engine in _CRASH_NATIVE_NAMES:
            role=engine
        elif name==q.PACKAGE:
            role="app_main"
        else:
            continue
        signal=re.search(r"\bsignal [1-9][0-9]? \((SIGSEGV|SIGABRT|SIGILL|SIGBUS|SIGTRAP)\)",record)
        if not signal:
            continue
        codes=re.findall(r"\b(SEGV_MAPERR|SEGV_ACCERR|BUS_ADRERR|ILL_ILLOPC|SI_TKILL)\b",record)
        layers=[]
        for l in block:
            if not re.search(r"#\d{2}\s+pc\s",l):
                continue
            if re.search(r"/lib(?:ndk_translation|houdini)[-_A-Za-z0-9]*\.so\b",l):
                key="native_bridge"
            elif re.search(r"/(?:linker64|linker)\b",l):
                key="android_loader"
            elif "/libc++_shared.so" in l:
                key="cxx_runtime"
            elif base+"/libollama.so" in l:
                key="ollama"
            elif base+"/libllama-server.so" in l:
                key="llama_runner"
            elif re.search(r"/libc\.so\b",l):
                key="libc"
            else:
                key="other"
            if key not in layers:layers.append(key)
        row={"process":role,"signal":signal[1],"codes":sorted(set(codes)),"stack_layers":layers[:8]}
        if row not in found:found.append(row)
    return found[-6:]

def isolated_native_launch_receipt(serial,installed):
    """Use only confirmed exact binaries, no credentials, elevated privileges or preserved userdata."""
    try:
        if not re.fullmatch(r"emulator-[0-9]+",serial):
            return {"status":"BLOCKED"}
        def guest(*argv):
            return q.adb("-s",serial,"shell",*argv,timeout=10)
        if guest("getprop","ro.kernel.qemu")!="1" or any(
                guest("settings","get","global",k)!=v for k,v in
                (("airplane_mode_on","1"),("wifi_on","0"),("mobile_data","0"))):
            return {"status":"BLOCKED","reason":"emulator_or_offline_not_proven"}
        base=app_native_dir(serial)
        exact={
          "libollama.so":"6199f0daa43b6a6f4ae6a1a7d23c6a9e48029a90dfafff5c900281431ae15ad0",
          "libllama-server.so":"117d58d544562d8fd123945813d56dc995ac68317ea12fba1b1656ecf8599405",
          "libc++_shared.so":"f9992c4ba6b7c5a716e3a202fceb1ce029d6a2b0605838ac6b3219f489dd7970"
        }
        if base is None or any(installed.get("files",{}).get(name,{}).get("sha256")!=sha for name,sha in exact.items()):
            return {"status":"BLOCKED","reason":"extracted_runtime_identity_unproven"}
        def crashes():
            try:
                raw=q.adb("-s",serial,"logcat","-b","crash","-d","-t","300",timeout=8)
                return bounded_tombstones(raw,base)
            except (OSError,subprocess.SubprocessError,UnicodeError):
                return []
        initial=crashes()
        bridge=guest("getprop","ro.dalvik.vm.native.bridge")
        supported=bridge if bridge in ("0","libndk_translation.so","libhoudini.so") else "other_or_unknown"
        values={"status":"OBSERVED","native_bridge_config":supported,"actual_ui_start_crashes":initial,"version_checks":{}}
        for name in ("libollama.so","libllama-server.so"):
            try:
                raw=subprocess.run(["adb","-s",serial,"shell","run-as",q.PACKAGE,"env",
                    "LD_LIBRARY_PATH="+base,base+"/"+name,"--version"],
                    capture_output=True,text=True,errors="replace",timeout=15)
                vals={"exit":raw.returncode,"version_pattern_seen":bool(re.search(
                      r"(ollama version|llama[^\n]{0,25}version|\bversion:\s*[0-9])",
                      raw.stdout+"\n"+raw.stderr,re.I))}
                if raw.returncode in (139,-11):vals["termination"]="likely_SIGSEGV"
                if raw.returncode in (134,-6):vals["termination"]="likely_SIGABRT"
                values["version_checks"][name]=vals
            except subprocess.TimeoutExpired:
                values["version_checks"][name]={"status":"TIMED_OUT"}
        values["post_version_crashes"]=crashes()
        values["scope"]="Independent exact version-only child probes; only crash classes, not device cause."
        return values
    except (OSError,ValueError,subprocess.SubprocessError,UnicodeError) as exc:
        return {"status":"PARTIAL","reason":type(exc).__name__}

def engine_log_categories(lines):
    # Accept allowlisted summary categories only, not raw application or process log bytes.
    out = set()
    ends=set()
    loaders=[]
    for line in lines.splitlines()[-240:]:
        if "AIinPocket" not in line:
            continue
        if "Started local Ollama process" in line:
            out.add("process_started")
        if "ARM64 Ollama/runner payload missing in APK" in line:
            out.add("native_payload_missing")
        if "ERROR starting Ollama:" in line:
            out.add("process_creation_failed")
        if re.search(r"Exec format error|error=8(?:[, ]|$)",line,re.I):
            out.add("exec_format_error")
        if re.search(r"Permission denied|error=13(?:[, ]|$)",line,re.I):
            out.add("native_permission_denied")
        if re.search(r"CANNOT LINK EXECUTABLE|cannot locate symbol|library .* not found",line,re.I):
            out.add("native_loader_error")
        detail=loader_reason(line)
        if detail and detail not in loaders and len(loaders)<6:
            loaders.append(detail)
        found=re.search(r"Ollama process exited: (-?[0-9]{1,3})(?:$|\s)",line)
        if found:
            ends.add(int(found.group(1)))
    return {"categories":sorted(out),"exit_codes":sorted(ends),"bounded_loader_details":loaders}

def native_engine_receipt(serial):
    try:
        text=q.adb("-s",serial,"logcat","-d","-t","240","-s","AIinPocket:I",timeout=10)
        return engine_log_categories(text)
    except (OSError,subprocess.SubprocessError) as exc:
        return {"categories":[],"exit_codes":[],"collection":type(exc).__name__}


def model_document_seed(serial,out):
    result={"status":"NOT_RUN","steps":[]}
    path=Path(os.environ["ONHAND_QA_MODEL_FIXTURE"]) if os.environ.get("ONHAND_QA_MODEL_FIXTURE") else None
    if path is None:
        return {**result,"reason":"pinned_host_fixture_unavailable"}
    stage="offline_fixture_attestation"
    dev_model="/sdcard/Download/"+MODEL_FIXTURE_NAME
    dev_doc="/sdcard/Download/"+SYNTHETIC_FILE
    def shell(*cmd,timeout=30):
        return q.adb("-s",serial,"shell",*cmd,timeout=timeout)
    def failed(reason):
        return {**result,"status":"PARTIAL" if result["steps"] else "BLOCKED","failure_stage":stage,"reason":reason}
    def passed(case):
        result["steps"].append({"case":case,"status":"PASS"})
    try:
        if path.name!=MODEL_FIXTURE_NAME or not path.is_file() or not 0<path.stat().st_size<=2_000_000 or q.sha256(path)!=MODEL_FIXTURE_SHA:
            return failed("fixture_sha_or_size_mismatch")
        if any(shell("settings","get","global",k)!=v for k,v in
               (("airplane_mode_on","1"),("wifi_on","0"),("mobile_data","0"))):
            return failed("offline_lock_not_verified")
        receipt=native_engine_receipt(serial)
        result["initial_native_engine"]=receipt
        if any(c in receipt["categories"] for c in ("exec_format_error","native_payload_missing","native_loader_error","native_permission_denied")):
            stage="local_engine_environment"
            return failed("confirmed_native_launch_constraint_before_model_selection")
        src=path.parent/SYNTHETIC_FILE
        with src.open("x",encoding="utf8") as f:f.write(SYNTHETIC_TEXT+"\n")
        for p,d,expected in ((path,dev_model,MODEL_FIXTURE_SHA),(src,dev_doc,q.sha256(src))):
            q.adb("-s",serial,"push",str(p),d)
            if shell("sha256sum",d).split()[0:1]!=[expected]:
                return failed("guest_staged_bytes_mismatch")
        passed("pinned public GGUF and fabricated local text staged in offline Android")
        stage="open_model_import"
        before_tags,before_state=local_inventory(serial)
        result["before_import_inventory"]={"state":before_state,"count":len(before_tags) if before_tags is not None else None}
        if before_tags:
            return failed("fresh_emulator_inventory_not_empty")
        nodes,why=wait_ui(serial,lambda ns:only_control(ns,"Open chat history and menu") is not None)
        if nodes is None:return failed(why)
        tap(serial,only_control(nodes,"Open chat history and menu"))
        nodes,why=wait_ui(serial,lambda ns:only_control(ns,"Models") is not None)
        if nodes is None:return failed(why)
        tap(serial,only_control(nodes,"Models"))
        nodes,why=wait_ui(serial,lambda ns:own_text(ns,"Models"))
        if nodes is None:return failed(why)
        point=import_control(serial)
        if point is None:return failed("import_control_not_visible")
        tap(serial,point)
        stage="choose_local_gguf"
        yes,why=local_picker_file(serial,MODEL_FIXTURE_NAME)
        if not yes:return failed(why)
        passed("selected pinned model in the real Android local file picker")
        stage="observe_registered_model"
        def registration(ns):
            return any(n.get("package")==q.PACKAGE and re.search(r"GGUF (?:registered|import failed):",n.get("text",""))
                       for n in ns)
        screen,why=wait_ui(serial,registration,tries=12)
        confirmed=False
        status=None
        if screen is not None:
            confirmed=any(n.get("package")==q.PACKAGE and "GGUF registered:" in n.get("text","") for n in screen)
            status="app_visible_registered" if confirmed else "app_visible_gguf_registration_error"
        after_tags,after_state=local_inventory(serial)
        fresh_imports=[t for t in (after_tags or ()) if re.fullmatch(r"imported-\d{10,15}(?::latest)?",t)]
        result["after_import_inventory"]={"state":after_state,"imported_tag_count":len(fresh_imports),**model_diag(serial)}
        result["native_engine_after_import"]=native_engine_receipt(serial)
        if not confirmed and status is None and len(fresh_imports)==1:
            passed("fresh emulator daemon inventory confirms the sole imported tag")
            screen,why=wait_ui(serial,lambda ns:only_control(ns,APP_HOME) is not None)
            if screen is None:
                return failed("local_import_verified_but_home_control_not_visible")
        elif confirmed:
            passed("actual app confirmed local GGUF registration")
        else:
            try:
                bounded_screen(serial,out/"model-failure.png")
            except (OSError,subprocess.SubprocessError):
                pass
            return failed(status or "register_result_not_observed")
        stage="local_text_attachment"
        point=only_control(screen,APP_HOME)
        if point is None:return failed("same_home_control_not_visible")
        tap(serial,point)
        ns,why=wait_ui(serial,lambda s:own_text(s,"Normal chat") and only_control(s,"Attach file") is not None)
        if ns is None:return failed(why)
        tap(serial,only_control(ns,"Attach file"))
        ns,why=wait_ui(serial,lambda s:android_picker_choice(s,"Attach file","Text / Office / PDF text")[0] is not None)
        if ns is None:return failed("attachment_modal_not_confirmed")
        tap(serial,android_picker_choice(ns,"Attach file","Text / Office / PDF text")[0])
        ns,why=wait_ui(serial,lambda s:own_text(s,"Text / Office / PDF text") and
                       (only_control(s,"OK") or only_control(s,"Ok")) is not None)
        if ns is None:return failed("attachment_range_not_confirmed")
        tap(serial,only_control(ns,"OK") or only_control(ns,"Ok"))
        yes,why=local_picker_file(serial,SYNTHETIC_FILE)
        if not yes:return failed(why)
        stage="local_excerpt_review"
        ns,why=wait_ui(serial,lambda s:own_text(s,"Preview extracted text") and
                       any(n.get("package")==q.PACKAGE and SYNTHETIC_TEXT in n.get("text","") for n in s))
        if ns is None:return failed("exact_review_contents_not_observed")
        passed("actual secure preview contains the exact fabricated local text")
        point=only_control(ns,"Add excerpt to question") or only_control(ns,"ADD EXCERPT TO QUESTION")
        if point is None:return failed("explicit_insert_control_not_visible")
        tap(serial,point)
        stage="draft_insertion"
        ns,why=wait_ui(serial,lambda s:any(n.get("package")==q.PACKAGE and n.get("class")=="android.widget.EditText" and
                                          SYNTHETIC_TEXT in n.get("text","") for n in s))
        if ns is None:return failed("same_local_draft_excerpt_not_observed")
        passed("only explicit review action inserted the sample into the local draft")
        return {**result,"status":"PARTIAL","scope":"Micro-model registration and fabricated TXT path only; no inference result or score."}
    except (OSError,ValueError,subprocess.SubprocessError,ET.ParseError,IndexError) as e:
        return failed(type(e).__name__)


def scroll_to_own(serial, phrase, max_swipes=7, matcher=None, workspace_content=False):
    for i in range(max_swipes+1):
        nodes=ui_nodes(serial)
        point=matcher(nodes) if matcher is not None else only_control(nodes,phrase)
        if point is not None or (matcher is None and own_text(nodes,phrase)):
            return nodes,point
        if i==max_swipes:return None,None
        views=[rect_of(n) for n in nodes if n.get("package")==q.PACKAGE and n.get("scrollable")=="true"
               and n.get("class")=="android.widget.ScrollView"]
        bounds=[r for r in views if r and r[3]-r[1]>=130]
        if workspace_content and len(bounds)==2:
            left,right=sorted(bounds,key=lambda r:r[0])
            # Only accept distinct left sidebar + right content; do not guess among overlaps.
            if right[0] < left[2] or right[0] < left[0]+100:return None,None
            bounds=[right]
        if len(bounds)!=1:return None,None
        x1,y1,x2,y2=bounds[0];x=(x1+x2)//2;h=y2-y1
        q.adb("-s",serial,"shell","input","swipe",str(x),str(y1+h*8//10),str(x),str(y1+h*3//10),"420")
        time.sleep(0.45)
    return None,None


def workspace_layout_seed(serial,out):
    """Exercise the real app setting on a separate verified wide display, not a visual grade."""
    result={"status":"PARTIAL","steps":[]}
    state="verified_offline_emulator"
    try:
        if not re.fullmatch(r"emulator-[0-9]+",serial) or any(
           q.adb("-s",serial,"shell","settings","get","global",k)!=v
           for k,v in (("airplane_mode_on","1"),("wifi_on","0"),("mobile_data","0"))):
            raise ValueError("offline_lock_not_verified")
        state="default_display_baseline"
        # A disposable VM should have no location- or user-provided overrides here.
        for cmd in ("size","density"):
            if "Override" in q.adb("-s",serial,"shell","wm",cmd):
                raise ValueError("existing_display_override")
        try:
            q.adb("-s",serial,"shell","wm","size","1320x1600")
            q.adb("-s",serial,"shell","wm","density","220")
            if ("Override size: 1320x1600" not in q.adb("-s",serial,"shell","wm","size")
                or "Override density: 220" not in q.adb("-s",serial,"shell","wm","density")):
                raise ValueError("layout_display_override_not_verified")
            result["verified_override"]={"width":1320,"height":1600,"dpi":220}
            state="wide_app_launch"
            # 960 dp leaves space above both the 720 dp tablet threshold and 820 dp sidebar minimum.
            q.adb("-s",serial,"shell","am","force-stop",q.PACKAGE,timeout=8)
            if q.launch_explicit(serial)["status"]!="PASS":
                raise ValueError("layout_app_not_foreground")
            state="wide_settings_navigation"
            ready,why=settings_at(serial,"en")
            if ready is None:
                result["settings_observation"]=why
                raise ValueError("layout_settings_not_visible")
            title="Screen layout"
            def control(choice,rendered):
                attr=lambda nodes: only_control(nodes,f"{title} {choice} · {rendered}") or only_control(nodes,f"{title}\n{choice} · {rendered}")
                _,point=scroll_to_own(serial,title,matcher=attr,workspace_content=True)
                return point
            def set_mode(current,actual,choice):
                tap(serial,control(current,actual))
                nodes,why=wait_ui(serial,lambda ns:android_picker_choice(ns,title,choice)[0] is not None)
                if nodes is None:raise ValueError("layout_option_not_visible")
                tap(serial,android_picker_choice(nodes,title,choice)[0])
            state="auto_phone_tablet_switch"
            wide="Tablet-width layout"; narrow="Phone-width layout"
            if control("Automatic (default)",wide) is None:
                raise ValueError("wide_automatic_status_not_observed")
            result["steps"].append({"case":"automatic selects wide layout on verified wide display","status":"PASS"})
            set_mode("Automatic (default)",wide,"Phone mode")
            if control("Phone mode",narrow) is None:raise ValueError("phone_mode_status_not_observed")
            result["steps"].append({"case":"phone mode reports compact layout on same wide display","status":"PASS"})
            set_mode("Phone mode",narrow,"Tablet mode")
            if control("Tablet mode",wide) is None:raise ValueError("tablet_mode_status_not_observed")
            result["steps"].append({"case":"tablet mode returns to wide layout on same display","status":"PASS"})
            state="save_synthetic_settings_observation"
            try:
                path=out/"layout-tablet-control.png"
                bounded_screen(serial,path)
                if path.is_file():
                    result["screenshot"]=evidence(path,out)
                else:
                    result["screenshot_status"]="not_captured"
            except (OSError,ValueError,subprocess.SubprocessError) as exc:
                result["screenshot_status"]=type(exc).__name__
            state="restore_layout_setting"
            set_mode("Tablet mode",wide,"Automatic (default)")
            if control("Automatic (default)",wide) is None:raise ValueError("automatic_restore_not_observed")
            result["steps"].append({"case":"original automatic app setting restored","status":"PASS"})
            result["status"]="PASS"
        finally:
            for cmd in ("size","density"):
                q.adb("-s",serial,"shell","wm",cmd,"reset")
            result["display_restored"]=all("Override" not in q.adb("-s",serial,"shell","wm",cmd) for cmd in ("size","density"))
    except (OSError,ValueError,subprocess.SubprocessError,ET.ParseError) as exc:
        result.update(status="PARTIAL" if result["steps"] else "BLOCKED",failure_stage=state,reason=type(exc).__name__)
    return result

def settings_engine_seed(serial):
    """Separate the real offline app control from the model picker or architecture hypothesis."""
    result={"status":"PARTIAL","steps":[]}
    stage="verified_offline_device"
    def fail(reason):
        return {**result,"failure_stage":stage,"reason":reason}
    try:
        if not re.fullmatch(r"emulator-[0-9]+",serial):return fail("unknown_emulator")
        if any(q.adb("-s",serial,"shell","settings","get","global",k)!=v for k,v in
               (("airplane_mode_on","1"),("wifi_on","0"),("mobile_data","0"))):
            return fail("offline_mode_not_verified")
        stage="app_settings_start_server"
        state,why=settings_at(serial,"en")
        if state is None:return fail(why)
        _,point=scroll_to_own(serial,"Start server")
        if point is None:return fail("explicit_start_control_not_visible")
        tap(serial,point)
        result["steps"].append({"case":"tapped the real offline app Start server control","status":"PASS"})
        stage="observe_native_service"
        for attempt in range(4):
            tags,state=local_inventory(serial)
            if tags is not None:break
            time.sleep(1.0)
        result["inventory"]={"state":state,"available":tags is not None}
        result["app_service"]=model_diag(serial)
        result["logcat"]=native_engine_receipt(serial)
        result["installed_native_inventory"]=installed_native_inventory(serial)
        if tags is None and any(c in result["logcat"].get("exit_codes",[]) for c in (134,139)):
            result["bounded_app_child_diagnostics"]=isolated_native_launch_receipt(serial,result["installed_native_inventory"])
        if tags is not None:
            result["steps"].append({"case":"actually obtained live app-daemon inventory","status":"PASS"})
            tap_state,why=wait_ui(serial,lambda ns:only_control(ns,APP_HOME) is not None)
            if tap_state is not None:
                tap(serial,only_control(tap_state,APP_HOME))
            result["status"]="PASS"
            return result
        stage="app_devices_engine_log"
        nodes,why=wait_ui(serial,lambda ns:only_control(ns,"Open chat history and menu") is not None)
        if nodes is None:return fail(why)
        tap(serial,only_control(nodes,"Open chat history and menu"))
        nodes,why=wait_ui(serial,lambda ns:only_control(ns,"Devices") is not None)
        if nodes is None:return fail(why)
        tap(serial,only_control(nodes,"Devices"))
        time.sleep(0.65)
        nodes,_=scroll_to_own(serial,"Engine logs")
        if nodes is None:return fail("engine_log_panel_not_visible")
        result["steps"].append({"case":"opened app Devices and saw Engine logs in its own screen","status":"PASS"})
        known=set()
        details=[]
        for attempt in range(3):
            current=ui_nodes(serial)
            owned=[n.get("text","") for n in current if n.get("package")==q.PACKAGE]
            logs="\n".join("AIinPocket: "+line for t in owned for line in t.splitlines())
            cat=engine_log_categories(logs)
            known.update(cat["categories"])
            details=cat["bounded_loader_details"]
            if details:break
            time.sleep(.75)
        result["app_engine_log_categories"]=sorted(known)
        result["app_loader_details"]=details
        return fail("no_running_local_engine_after_actual_settings_start")
    except (OSError, ValueError, subprocess.SubprocessError, ET.ParseError) as exc:
        return fail(type(exc).__name__)


def execute(t, apk_dir, out):
    out.mkdir(parents=True,exist_ok=False)
    smoke_dir=out/"smoke"
    smoke_dir.mkdir()
    args=argparse.Namespace(commit=t["commit"],apk_sha256=t["apk_sha256"],
                            apk=apk_dir/t["apk_name"],out=smoke_dir,
                            execute_smoke=True,disposable_offline=True)
    code=q.smoke(args)
    smoke_path=smoke_dir/"smoke.json"
    smoke=json.loads(smoke_path.read_text(encoding="utf-8"))
    ev=[evidence(smoke_path,out)]
    screenshot=smoke_dir/"launch.png"
    if screenshot.is_file():
        ev.append(evidence(screenshot,out))
    observations=[]
    functional={"status":"NOT_RUN","steps":[]}
    locale={"status":"NOT_RUN","steps":[]}
    engine_settings={"status":"NOT_RUN","steps":[]}
    model_docs={"status":"NOT_RUN","steps":[]}
    layout_modes={"status":"NOT_RUN","steps":[]}
    chat_doc={"chat":{"status":"NOT_RUN","steps":[]},"attachment":{"status":"NOT_RUN","steps":[]}}
    if code==0 and smoke.get("status")=="PASS":
        devices=[line.split()[0] for line in q.adb("devices").splitlines()[1:]
                 if len(line.split())>=2 and line.split()[1]=="device"]
        if len(devices)==1 and re.fullmatch(r"emulator-[0-9]+",devices[0]):
            functional=functional_seed(devices[0])
            if len(functional["steps"]) >= 3 and functional["steps"][-1]["case"] == "actual tap opens settings and exposes a settings heading":
                chat_doc=chat_attachment_gate(devices[0],out)
                engine_settings=settings_engine_seed(devices[0])
                if engine_settings.get("inventory",{}).get("available") is True:
                    model_docs=model_document_seed(devices[0],out)
                else:
                    model_docs.update(reason="awaiting_verified_local_engine")
            if locale.get("failure_stage"):
                try:
                    bounded_screen(devices[0],out/"locale-failure.png")
                except (OSError,subprocess.SubprocessError):
                    pass
            layout_modes=workspace_layout_seed(devices[0],out)
            observations=capture_ui(devices[0],out)
    q.write_json(out/"functional-seed.json",{**bind(t),**functional})
    q.write_json(out/"locale-seed.json",{**bind(t),**locale})
    q.write_json(out/"settings-engine-seed.json",{**bind(t),**engine_settings})
    q.write_json(out/"model-document-seed.json",{**bind(t),**model_docs})
    q.write_json(out/"chat-attachment-seed.json",{**bind(t),**chat_doc})
    q.write_json(out/"layout-mode-seed.json",{**bind(t),**layout_modes})
    q.write_json(out/"ui-observations.json",{"scope":"Automated screen capture only; not independent visual evaluation","observations":observations})
    identity=bind(t)
    reviews={}
    packet_dir=out/"review-packets"
    packet_dir.mkdir()
    for rid,domain in q.DOMAINS.items():
        # No scores, target threshold or other reviewer output in a review packet.
        q.write_json(packet_dir/f"{rid}.json",{**identity,"reviewer":rid,"domain":domain,
            "rubric":q.RUBRIC,"scenario":TASKS[rid],"evidence_inputs":ev,
            "ui_observations":"ui-observations.json","required":"Independent executed task observations; untested criteria null/NOT_RUN",
            "review_status":"NOT_RUN","note":"This packet is not a review or an agent execution."})
        reviews[rid]={**identity,"domain":domain,"status":"NOT_RUN","mode":"UNAVAILABLE",
                      "environment":"ANDROID_EMULATOR","coverage":"NONE","session_id":None,
                      "scores":None,"evidence":[],"defects":[]}
    manifest={"schema":1,**identity,"smoke":{**identity,"status":smoke["status"],
        "environment":"ANDROID_EMULATOR","evidence":ev},"reviews":reviews,"defect_register":{}}
    q.write_json(out/"manifest.json",manifest)
    q.write_json(out/"gate.json",q.gate(manifest,out))
    print("Review packets prepared:",len(reviews),"independent reviews executed: 0")
    return code

def main():
    parser=argparse.ArgumentParser()
    sub=parser.add_subparsers(dest="command",required=True)
    a=sub.add_parser("acquire")
    a.add_argument("--target",type=Path,required=True)
    a.add_argument("--repo",required=True)
    a.add_argument("--out",type=Path,required=True)
    b=sub.add_parser("execute")
    b.add_argument("--target",type=Path,required=True)
    b.add_argument("--apk-dir",type=Path,required=True)
    b.add_argument("--out",type=Path,required=True)
    args=parser.parse_args()
    t=read_target(args.target)
    if args.command=="acquire":
        acquire(t,args.repo,args.out)
        return 0
    return execute(t,args.apk_dir,args.out)

if __name__=="__main__":
    raise SystemExit(main())

