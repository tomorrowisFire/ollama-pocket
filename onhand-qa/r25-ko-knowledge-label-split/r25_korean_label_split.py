"""Owned Korean-language Knowledge regression; English is used only for model/source setup."""
import argparse,json,os,re,shlex,subprocess
from pathlib import Path
import r23_knowledge_guidance as prior
from r21_fixture import TITLE,QUERY,QUESTION,chunks,reviewed
from ui_r16 import button,guest,locate,offline,owned_fingerprint,owned_lines,seen,q,qa,SER
from workflow_x86 import field,hide_keyboard
from pin_context_fixture import SOURCE_SHA
from run_pair import shell
from forward_adapter import Hold,must

APP="93868fe4a725987484b9ec9d7403a76640abc067"
SCOPE="Owned R056 Android Korean Knowledge label split and context regression; no batch or paid flow."
SCREEN="개인 지식 DB"
TOOLS="채팅 도구"
KO_HOME="OnHand AI · 홈으로"
CARD=SCREEN+" · 개인 자료를 검색하고 근거가 연결된 답변을 검토합니다."
NOTICE="AI 답변: 인용 ID는 발췌문 제공 여부만 나타냅니다. 주장이나 사실·OCR 정확성을 검증하지 않습니다."
GUIDANCE="선택한 모델이 검토한 입력을 한 번에 모두 읽을 수 없어 답변을 완료하지 않았습니다. 입력을 줄이거나 더 긴 입력을 읽을 수 있는 모델을 사용하세요."
GENERATE="로컬 답변 생성"
SOURCE_LABEL="저장할 원문 확인"
ANSWER_LABEL="질문과 근거 발췌문 확인"
ARM="cab26db750537d34f5b4897987eb7d7bf712cb553f2b6ed5218a6ad65d30c411"
def has(n,s):return prior.has_value(n,s)
def select(label,diagnostic):
    button(SCREEN,label,diagnostic,already_scoped=True)
def open_ko():
    n=seen(lambda ns:qa.only_control(ns,TOOLS),"KO_CHAT_TOOLS",tries=24)
    qa.tap(SER,qa.only_control(n,TOOLS))
    button("AI 작업공간",CARD,"KO_WORKSPACE_CARD")
    seen(lambda ns:qa.own_text(ns,SCREEN),"KO_KNOWLEDGE_SCREEN")
def leave_settings():
    n=seen(lambda ns:qa.only_control(ns,TOOLS) or (has(ns,qa.LOCALES["ko"][4]) and qa.only_control(ns,KO_HOME)),
           "KO_HOME_ROUTE",tries=24)
    if not qa.only_control(n,TOOLS):qa.tap(SER,qa.only_control(n,KO_HOME))
def typed(hint,s):
    p=locate(SCREEN,lambda ns:field(ns,hint),already_scoped=True,up_first=True)
    must(p,"KO_OWN_INPUT");qa.tap(SER,p)
    seen(lambda n:any(x.get("class")=="android.widget.EditText" and x.get("focused")=="true" and x.get("text") in ("",hint) for x in prior.at(n)),"KO_FOCUS")
    for part in chunks(s):shell("input text "+shlex.quote(part.replace(" ","%s")),timeout=18)
    hide_keyboard()
    must(locate(SCREEN,lambda ns:field(ns,s),already_scoped=True,up_first=True),"KO_READBACK")
def no_inference_yet():
    raw=owned_lines()
    return type(raw) is str and len(raw)<=2_000_000 and not any(
        re.search(prior.ROWS["request"],line) for line in raw.splitlines() if len(line)<=1024)
def exact_control(correct,incorrect):
    return locate(SCREEN,lambda n:qa.only_control(n,correct) and not has(n,incorrect),already_scoped=True)
def check_source_label(source_id):
    select("텍스트 자료 추가","KO_ADD_SOURCE")
    must(exact_control(SOURCE_LABEL,ANSWER_LABEL),"KO_SAVE_LABEL")
    select("뒤로","KO_BACK_TO_SOURCES")
    must(locate(SCREEN,lambda n:prior.saved_source(n,source_id),already_scoped=True),"KO_SOURCE_AFTER_BACK")
def review(tag,source_id,r):
    select("지식 자료로 질문","KO_ASK")
    names={"사용 모델: "+tag,"사용 모델: "+tag.removesuffix(":latest")}
    must(locate(SCREEN,lambda n:any(x.get("text") in names for x in prior.at(n)),already_scoped=True,up_first=True),"KO_MODEL")
    typed("검색어(UTF-16 최대 120단위)",QUERY);typed("질문",QUESTION)
    must(exact_control(ANSWER_LABEL,SOURCE_LABEL),"KO_ANSWER_LABEL")
    r["labels_distinct"]=True
    select(ANSWER_LABEL,"KO_REVIEW")
    must(locate(SCREEN,lambda n:has(n,reviewed(source_id)),already_scoped=True),"KO_EXACT_REVIEW")
    must(no_inference_yet() and offline(),"KO_PREVIEW_NO_INFERENCE")
    r["preview_read_only"]=True
    select(GENERATE,"KO_GENERATE")
def check_cold():
    n=seen(lambda z:has(z,"테스트 광고") or qa.only_control(z,TOOLS),"KO_COLD_HOME",tries=28)
    if has(n,"테스트 광고"):
        p=qa.only_control(n,"닫기")
        must(p,"KO_AD_DISMISS_CONTROL");qa.tap(SER,p)
    open_ko()
def citation_display(nodes):
    labels=[x.get("text") or "" for x in prior.at(nodes)]
    matches=[re.fullmatch(r"일치 인용 ID: (—|K[1-3](?:, K[1-3]){0,2}) · 미확인 ID: (—|K[0-9]{1,12}(?:, K[0-9]{1,12}){0,31})",label)
             for label in labels if len(label)<512 and label.startswith("일치 인용 ID: ")]
    if len(matches)!=1 or not matches[0]:return None
    ids=matches[0].group(1).split(", ")
    if len(set(ids))!=len(ids):return None
    return "explicit_no_match" if ids==["—"] else "matched_ids"
def control(a,path,h,ctx,apk,arm,c,r):
    with guest(Path(os.environ["ANDROID_HOME"])):
        d=a.out/f"smoke-{ctx}";d.mkdir()
        must(q.smoke(argparse.Namespace(commit=APP,apk_sha256=apk,apk=a.apk,out=d,execute_smoke=True,disposable_offline=True))==0,"INSTALL")
        must(prior.build_identity(c,apk,json.loads((d/"smoke.json").read_text()).get("checks",{}),arm),"APK_IDENTITY")
        tag=prior.import_owned_fixture(path,h)
        stamp=lambda:owned_fingerprint(q.adb,SER,q.PACKAGE,lambda:qa.local_inventory(SER)[0]=={tag})
        initial=stamp()
        n=seen(lambda x:qa.only_control(x,qa.APP_HOME),"HOME");qa.tap(SER,qa.only_control(n,qa.APP_HOME))
        must(offline(),"NOT_OFFLINE")
        prior.open_knowledge();source_id=prior.add_source()
        button("Knowledge library","Close","EN_KNOWLEDGE_CLOSE",already_scoped=True)
        ok,_=qa.language_transition(SER,"en",qa.LOCALES["en"][3],"한국어","ko","한국어")
        must(ok,"KO_LANGUAGE_SWITCH")
        r["locale_switched"]=True
        leave_settings();open_ko()
        must(locate(SCREEN,lambda n:prior.saved_source(n,source_id),already_scoped=True),"KO_SAME_REVIEWED_SOURCE")
        check_source_label(source_id)
        review(tag,source_id,r)
        result,_=qa.wait_ui(SER,(lambda n:has(n,GUIDANCE)) if ctx==128 else (lambda n:has(n,NOTICE)),tries=60)
        wire=prior.observation(owned_lines());r["wire"]=wire
        must(prior.wire_matches(wire,ctx) and result is not None and offline() and stamp()==initial,"KO_RESULT_WIRE")
        if ctx==128:
            must(not has(result,NOTICE) and not has(result,prior.FAILED) and locate(SCREEN,lambda n:qa.only_control(n,GENERATE),already_scoped=True),"KO_REVIEW_FALLBACK")
        else:
            # The generated model can omit citation tokens. Observe render truthfully, not synthetic model text.
            citation=locate(SCREEN,citation_display,already_scoped=True,up_first=True)
            must(citation in ("explicit_no_match","matched_ids"),"KO_CITATION_STATUS")
            r["citation_display"]=citation
        r["correct_ui"]=True
        q.adb("-s",SER,"shell","am","force-stop",q.PACKAGE)
        must(q.launch_explicit(SER).get("status")=="PASS" and offline(),"KO_COLD_APP")
        check_cold()
        must(locate(SCREEN,lambda n:prior.saved_source(n,source_id),already_scoped=True) and not has(qa.ui_nodes(SER),NOTICE),"KO_COLD_SOURCE")
        r["cold_source_only"]=True
def run(a):
    r={"scope":SCOPE,"status":"HELD","observations":[]};stage="PINS"
    try:
        target=json.loads(a.target.read_text());arm=target["apk_sha256"]
        must(target.get("commit")==APP and arm==ARM,"TARGET")
        high=Path(os.environ["ONHAND_QA_MODEL_FIXTURE"]);low=Path(os.environ["ONHAND_QA_LOW_FIXTURE"])
        proof=json.loads(Path(os.environ["ONHAND_QA_LOW_CLOSURE"]).read_text())
        a0=q.sha256(high);l0=q.sha256(low);apk=q.sha256(a.apk);c=json.loads(a.closure.read_text())
        must(a0==SOURCE_SHA and a0!=l0 and (proof.get("source"),proof.get("derived"))==(a0,l0)
             and (proof.get("context_before"),proof.get("context_after"),proof.get("rewritten_field_bytes"))==(8192,128,4),"FIXTURE")
        for ctx,f,h in ((128,low,l0),(2048,high,a0)):
            stage="KO_LOW" if ctx==128 else "KO_HIGH"
            row={"fixture_capacity":ctx};r["observations"].append(row);control(a,f,h,ctx,apk,arm,c,row)
        must(abs(r["observations"][0]["wire"]["render"]-r["observations"][1]["wire"]["render"])<=12,"TOKEN_PARITY")
        r.update(status="MEASURED",app_parent=APP,arm_parent=arm,derivative_sha256=apk,model_sha256=a0)
    except (Hold,OSError,KeyError,TypeError,ValueError,subprocess.SubprocessError) as e:
        r.update(stage=stage,reason=str(e) if isinstance(e,Hold) and re.fullmatch(r"[A-Z_]{1,50}",str(e)) else type(e).__name__)
    q.write_json(a.out/"r25-korean-label-split.json",r)
    return r["status"]!="MEASURED"
if __name__=="__main__":
    p=argparse.ArgumentParser()
    for n in ("target","closure","apk","out"):p.add_argument(n,type=Path)
    a=p.parse_args();a.out.mkdir(exist_ok=False,parents=True);raise SystemExit(run(a))
