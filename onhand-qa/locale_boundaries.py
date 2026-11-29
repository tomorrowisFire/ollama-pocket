"""Supplement I on exact signed app. Offline actual UI, no translation quality/voice score."""
import argparse
import json
from pathlib import Path
import subprocess
import xml.etree.ElementTree as ET
import onhand_qa_session as qa
import onhand_virtual_eval as q

# Exact original signed r043 resource names, not guessed translations.
VALUES={
 "en":("Normal chat","Send","Home","Models","Ollama and Hugging Face · search as you type"),
 "ko":("일반 채팅","보내기","홈으로","모델 선택","Ollama · Hugging Face 통합 검색 · 검색어 입력 시 자동 검색됩니다."),
 "ja":("通常チャット","送信","ホームへ","モデル","Ollama と Hugging Face · 入力中に検索"),
 "zh-Hans":("普通聊天","发送","返回首页","模型","Ollama 和 Hugging Face · 输入时自动搜索"),
 "zh-Hant":("一般聊天","傳送","返回首頁","模型","Ollama 與 Hugging Face · 輸入時自動搜尋"),
}
DRAFT="OnHandQaSyntheticLocales006"
CHOICE={"en":"English","ko":"한국어","ja":"日本語","zh-Hans":"简体中文","zh-Hant":"繁體中文"}

HINTS={"en":"Message…","ko":"메시지 입력…","ja":"メッセージを入力…","zh-Hans":"输入消息…","zh-Hant":"輸入訊息…"}

def normal_composer(ns,key):
    mode,send,_,_,_=VALUES[key]
    own=[n for n in ns if n.get("package")==q.PACKAGE]
    composer=[n for n in own if n.get("class")=="android.widget.EditText" and n.get("enabled")=="true"
              and n.get("text") in (HINTS[key],"") and qa.rect_of(n) is not None]
    action=[n for n in own if send in (n.get("content-desc"),n.get("text")) and qa.rect_of(n) is not None]
    return len(composer)==1 and len(action)==1 and qa.own_text(ns,mode)

def probe(serial,out):
    report={"status":"BLOCKED","cases":{},"scope":"Exact signed app language settings, normal composer/accessibility labels and traditional Chinese after actual process relaunch. Not full translation/review."}
    stage="guest_guard"
    def shell(*args):return q.adb("-s",serial,"shell",*args,timeout=10)
    def need(flag):
        if not flag:raise ValueError("known_ui_boundary_missing")
    def seen(f):
        ns,_=qa.wait_ui(serial,f,tries=10)
        need(ns is not None)
        return ns
    def own_home(key):
        name="OnHand AI · "+VALUES[key][2]
        screen=seen(lambda ns:qa.only_control(ns,name) is not None)
        if not normal_composer(screen,key):qa.tap(serial,qa.only_control(screen,name))
        return seen(lambda ns:normal_composer(ns,key))
    try:
        need(serial=="emulator-5554" and shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.product.cpu.abi")=="x86_64")
        need([shell("settings","get","global",k) for k in ("airplane_mode_on","wifi_on","mobile_data")]==["1","0","0"])
        stage="known_startup"
        n=seen(lambda ns:qa.own_text(ns,"Test advertisement") or normal_composer(ns,"en"))
        qa.close_known_startup_dialog(serial,n)
        previous="en";prev_choice=qa.LOCALES["en"][3]
        for key in ["en","ko","ja","zh-Hans","zh-Hant"]:
            row={}
            report["cases"][key]=row
            if key!=previous:
                stage="actual_setting_"+key
                passed,why=qa.language_transition(serial,previous,prev_choice,CHOICE[key],key,CHOICE[key])
                row["language_transition"]=bool(passed)
                if not passed:row["bounded_transition_reason"]=why
                need(passed)
                previous=key;prev_choice=CHOICE[key]
            stage="actual_home_controls_"+key
            own_home(key)
            row["normal_mode_composer_named_send"]=True
        stage="traditional_cold"
        shell("am","force-stop",q.PACKAGE)
        need(q.launch_explicit(serial)["status"]=="PASS")
        seen(lambda ns:normal_composer(ns,"zh-Hant"))
        report["traditional_cold_restore"]=True
        stage="restore_system"
        ok,_=qa.language_transition(serial,"zh-Hant",CHOICE["zh-Hant"],qa.LOCALES["zh-Hant"][3],"en",qa.LOCALES["en"][3])
        need(ok)
        own_home("en")
        report["restored_original_system_setting"]=True
        report["status"]="PASS"
    except (ValueError,OSError,subprocess.SubprocessError,ET.ParseError) as e:
        report.update(status="PARTIAL" if report["cases"] else "BLOCKED",failure_stage=stage,reason=type(e).__name__)
    return report

def main():
    p=argparse.ArgumentParser()
    for field in ("target","apk_dir","out"):p.add_argument(field,type=Path)
    a=p.parse_args();t=qa.read_target(a.target)
    if t["commit"]!="b47dbc4c21d74e843e8e35d48963e45212cd1d6d" or t["apk_sha256"]!="46dbd0203e1609237d43a212f19d3de608102449ae52e2c2f1015e3c033a17d6":
        raise ValueError("exact signed r043 required")
    a.out.mkdir(parents=True,exist_ok=False)
    base=a.out/"smoke";base.mkdir()
    opts=argparse.Namespace(commit=t["commit"],apk_sha256=t["apk_sha256"],
          apk=a.apk_dir/t["apk_name"],out=base,execute_smoke=True,disposable_offline=True)
    if q.smoke(opts)!=0:return 1
    raw=json.loads((base/"smoke.json").read_text())
    if raw.get("checks",{}).get("installed_apk_sha256")!=t["apk_sha256"]:return 1
    result=probe("emulator-5554",a.out)
    q.write_json(a.out/"locale-boundaries.json",{**qa.bind(t),**result})
    return 0 if result["status"]=="PASS" else 1

if __name__=="__main__":raise SystemExit(main())
