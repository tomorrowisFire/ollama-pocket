"""Korean and Japanese translated attachment boundary messages on exact r047.
Offline disposable guest; only generated local TXT fixtures, no translation quality or model.
"""
import argparse,json,re,time,subprocess
from pathlib import Path
import onhand_qa_session as qa
import onhand_virtual_eval as q
from plain_limit_fixture import write,PREFIX

SERIAL="emulator-5554"
EXACT=("fda671b7d67b00eef501c7b9c5341a943d3b789d","2858dfe60152c6602fc3b50bb016048e673a4bc558655ec48cfd03b68ebe1fc8")
DRAFT="OnHandLocaleExactDraft61"
EN_WARN="File, expanded document or image exceeds its safe input limit."
PAIRS={
    "ko":("한국어","일반 채팅","홈으로","파일 첨부","텍스트·Office·PDF 텍스트","추출 텍스트 미리보기","닫기",
          "파일·압축 해제 문서 또는 이미지가 안전 입력 한도를 초과했습니다.","발췌문 질문에 추가"),
    "ja":("日本語","通常チャット","ホームへ","ファイル添付","テキスト・Office・PDF テキスト","抽出テキストのプレビュー","閉じる",
          "ファイル・展開文書・画像が安全な入力上限を超えています。","抜粋を質問に追加"),
}
LOCAL_OK=("OK","Ok","확인","はい")

def need(value,why):
    if not value:raise ValueError(why)

def shell(*args):
    return q.adb("-s",SERIAL,"shell",*args,timeout=10)

def offline():
    items=[x.split()[0] for x in q.adb("devices").splitlines()[1:] if len(x.split())>=2 and x.split()[1]=="device"]
    need(items==[SERIAL] and shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.product.cpu.abi")=="x86_64","wrong_guest")
    need([shell("settings","get","global",x) for x in ("airplane_mode_on","wifi_on","mobile_data")]==["1","0","0"],"guest_not_offline")

def warning(nodes, text):
    labels=[n.get("text") for n in nodes if n.get("package")==q.PACKAGE and
            n.get("class")=="android.widget.TextView" and qa.rect_of(n)]
    return labels.count(text)==1 and EN_WARN not in labels

def probe(out):
    r={"status":"BLOCKED","steps":[],"cases":{},"scope":"Exact normal TXT attachment boundary labels in Korean and Japanese; no paid, cloud, inference, user data or overall locale score."}
    stage="guest_offline"
    def seen(f,why):
        nodes,_=qa.wait_ui(SERIAL,f,tries=10)
        need(nodes is not None,why)
        return nodes
    try:
        offline()
        dest=out/"fixtures"
        fixtures=write(dest)
        for i in fixtures:
            remote="/sdcard/Download/"+i["name"]
            q.adb("-s",SERIAL,"push",str(dest/i["name"]),remote,timeout=25)
            need(shell("sha256sum",remote).split()[:1]==[i["sha256"]],"guest_file_mismatch")
        r["fixtures"]=fixtures
        initial=seen(lambda z:qa.composer(z) is not None or qa.own_text(z,"Test advertisement"),"initial_normal_apk_missing")
        qa.close_known_startup_dialog(SERIAL,initial)
        initial=seen(lambda z:qa.own_text(z,"Normal chat") and qa.composer(z),"initial_normal_chat_missing")
        qa.tap(SERIAL,qa.composer(initial));shell("input","text",DRAFT)
        seen(lambda z:qa.composer(z,DRAFT) is not None,"initial_synthetic_draft_missing")
        if any(a in shell("dumpsys","input_method") for a in ("mInputShown=true","mIsInputViewShown=true")):
            shell("input","keyevent","KEYCODE_BACK")
        previous="en"; choice=qa.LOCALES["en"][3]
        for locale, names in PAIRS.items():
            wanted,normal,home,attach,mode,preview,close,warn,insert=names
            case={}; r["cases"][locale]=case
            stage="locale_"+locale
            ok,_=qa.language_transition(SERIAL,previous,choice,wanted,locale,wanted)
            need(ok,"exact_locale_transition_not_observed")
            previous,choice=locale,wanted
            nav=seen(lambda z:qa.only_control(z,"OnHand AI · "+home),"local_home_action_missing")
            if not qa.own_text(nav,normal):qa.tap(SERIAL,qa.only_control(nav,"OnHand AI · "+home))
            def fresh(z):
                return qa.own_text(z,normal) and qa.composer(z,DRAFT) and qa.only_control(z,attach)
            view=seen(fresh,"local_composer_draft_not_preserved")
            def pick(v,record):
                offline(); qa.tap(SERIAL,qa.only_control(v,attach))
                def okpoint(n):
                    for text in LOCAL_OK:
                        point=qa.only_control(n,text)
                        if point:return point
                d=seen(lambda n:qa.own_text(n,mode) and okpoint(n),"localized_attachment_mode_unobserved")
                qa.tap(SERIAL,okpoint(d))
                ok,_=qa.local_picker_file(SERIAL,record["name"])
                need(ok,"local_document_picker_failed")
            stage="warning_"+locale
            pick(view,fixtures[1])
            state=seen(lambda z:fresh(z) and warning(z,warn) and not qa.own_text(z,preview),"localized_warning_not_observed")
            case["translated_over_limit_with_draft"]=True
            stage="recovery_"+locale
            pick(state,fixtures[0])
            shown=seen(lambda z:qa.own_text(z,preview) and any(
                n.get("package")==q.PACKAGE and n.get("class")=="android.widget.TextView" and
                PREFIX.decode().strip() in n.get("text","") and n.get("long-clickable")!="true" for n in z),"localized_read_only_preview_missing")
            need(not qa.own_text(shown,insert) and qa.only_control(shown,close),"read_only_preview_or_close_missing")
            qa.tap(SERIAL,qa.only_control(shown,close))
            seen(lambda z:fresh(z) and not warning(z,warn) and not qa.own_text(z,warn),"localized_recovery_not_observed")
            case["localized_read_only_preview_and_clear"]=True
            r["steps"].append(locale+"_boundary_and_recovery_pass")
        stage="restore_default"
        ok,_=qa.language_transition(SERIAL,previous,choice,qa.LOCALES[previous][3],"en",qa.LOCALES["en"][3])
        need(ok,"system_language_preference_restore_missing")
        r["restored_system_locale"]=True
        offline();r["status"]="PASS"
    except (ValueError,OSError,subprocess.SubprocessError) as e:
        r["status"]="PARTIAL" if r["steps"] or any(r["cases"].values()) else "BLOCKED"
        r["stage"]=stage;r["reason"]=str(e) if isinstance(e,ValueError) and re.fullmatch(r"[a-z0-9_]{1,90}",str(e)) else type(e).__name__
    return r

if __name__=="__main__":
    p=argparse.ArgumentParser()
    for key in ("target","apk_dir","out"):p.add_argument(key,type=Path)
    a=p.parse_args();t=qa.read_target(a.target)
    need((t["commit"],t["apk_sha256"])==EXACT,"wrong_candidate")
    a.out.mkdir(exist_ok=False,parents=True); sm=a.out/"smoke";sm.mkdir()
    opts=argparse.Namespace(**qa.bind(t),apk=a.apk_dir/t["apk_name"],out=sm,execute_smoke=True,disposable_offline=True)
    if q.smoke(opts)!=0:raise SystemExit(1)
    receipt=json.loads((sm/"smoke.json").read_text())
    need(receipt.get("checks",{}).get("installed_apk_sha256")==EXACT[1],"wrong_apk")
    result=probe(a.out)
    q.write_json(a.out/"localized-attachment.json",{**qa.bind(t),**result})
    raise SystemExit(result["status"]!="PASS")
