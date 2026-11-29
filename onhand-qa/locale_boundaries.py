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

def localized_no_model(ns,key):
    return all(qa.own_text(ns,sealed) for sealed in VALUES[key][3:5])

def probe(serial, out):
    result={"status":"PARTIAL","cases":{},"scope":"Localized Settings/Home/Models navigation, draft retention and same no-model guard. Not whole language coverage."}
    stage="fresh_verified_isolated_emulator"
    def shell(*args):return q.adb("-s",serial,"shell",*args,timeout=10)
    def need(flag,error):
        if not flag:raise ValueError(error)
    def seen(f):
        ns,why=qa.wait_ui(serial,f,tries=8)
        need(ns is not None,why or "verified actual controls missing")
        return ns
    def actual_home(key, match):
        home="OnHand AI · "+VALUES[key][2]
        ns=seen(lambda x:qa.only_control(x,home) is not None)
        p=qa.only_control(ns,home)
        if not match(ns):qa.tap(serial,p)
        return seen(match)
    try:
        need(serial=="emulator-5554" and shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.product.cpu.abi")=="x86_64","not exact disposable emulator")
        need([shell("settings","get","global",k) for k in ("airplane_mode_on","wifi_on","mobile_data")]==["1","0","0"],"not verified offline")
        inventory,_=qa.local_inventory(serial)
        need(not inventory,"unexpected model fixture in model-free locale run")
        stage="english_seed"
        initial=seen(lambda ns:qa.own_text(ns,"Test advertisement") or qa.composer(ns) is not None)
        qa.close_known_startup_dialog(serial,initial)
        ns=seen(lambda ns:qa.composer(ns) and qa.own_text(ns,"Normal chat"))
        qa.tap(serial,qa.composer(ns));shell("input","text",DRAFT)
        seen(lambda ns:qa.composer(ns,DRAFT) is not None)
        previous="en"; prev_choice=qa.LOCALES["en"][3]
        for key in ["en","ko","ja","zh-Hans","zh-Hant"]:
            stage="language_"+key
            if key!=previous:
                ok,why=qa.language_transition(serial,previous,prev_choice,CHOICE[key],key,CHOICE[key])
                need(ok,why or "actual localized Settings failed")
                previous=key;prev_choice=CHOICE[key]
            normal, send, home, *_=VALUES[key]
            has_draft=lambda ns:qa.own_text(ns,normal) and qa.composer(ns,DRAFT) is not None
            screen=actual_home(key,has_draft)
            report={"normal_mode":True,"same_draft_before_send":True}
            result["cases"][key]=report
            point=qa.only_control(screen,send)
            need(point is not None,"actual local send control missing")
            qa.tap(serial,point)
            seen(lambda ns:localized_no_model(ns,key))
            report["localized_models_guard"]=True
            actual_home(key,has_draft)
            report["same_draft_after_return"]=True
        stage="traditional_chinese_restart_and_default"
        shell("am","force-stop",q.PACKAGE)
        need(q.launch_explicit(serial)["status"]=="PASS","traditional Chinese restart failed")
        seen(lambda ns:qa.own_text(ns,VALUES["zh-Hant"][0]) and qa.composer(ns,DRAFT) is not None)
        result["traditional_chinese_draft_restored"]=True
        ok,why=qa.language_transition(serial,"zh-Hant",CHOICE["zh-Hant"],qa.LOCALES["zh-Hant"][3],"en",qa.LOCALES["en"][3])
        need(ok,why or "failed to restore system locale")
        result["original_system_preference_restored"]=True
        result["status"]="PASS"
    except (ValueError,OSError,subprocess.SubprocessError,ET.ParseError) as e:
        result.update(failure_stage=stage,reason=type(e).__name__)
    return result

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
