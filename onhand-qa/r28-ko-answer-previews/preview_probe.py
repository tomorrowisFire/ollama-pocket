"""Owned foreground Android answer-viewer/voice-preview assertions. Never start playback or copy."""
import re
SUBJECT="근거 기반 답변 및 인용 상태"
VIEWER="원문 탐색 및 복사"
VOICE="음성 읽기"
VOICE_READY="읽기 시작 전 확인 상태입니다."
SUMMARY=re.compile(r"일치 인용 ID: (—|K[1-3](?:, K[1-3]){0,2}) · 미확인 ID: (—|K[0-9]{1,12}(?:, K[0-9]{1,12}){0,31})")
MISSING="검토한 발췌문과 일치하는 인용이 없습니다. 답변을 사용하기 전에 발췌문을 직접 확인하세요."
NOTICE="AI 답변: 인용 ID는 발췌문 제공 여부만 나타냅니다. 주장이나 사실·OCR 정확성을 검증하지 않습니다."
def payload_view(nodes,owned_package,outcome):
    if outcome not in ("matched_ids","explicit_no_match"):return False
    found=[]
    for n in nodes:
        if n.get("package")!=owned_package or n.get("class")!="android.widget.TextView":continue
        x=n.get("text")
        if type(x) is not str or len(x)>2400 or not x.startswith(NOTICE+"\n"):continue
        lines=x.splitlines()
        if len(lines)<4 or not lines[1].startswith("사용 모델: "):continue
        summary=SUMMARY.fullmatch(lines[-1])
        if not summary:continue
        ids=summary.group(1).split(", ")
        if len(ids)!=len(set(ids)):continue
        has_hint=lines[2]==MISSING and len(lines)>=5
        if has_hint!=(outcome=="explicit_no_match") or (ids==["—"])!=has_hint:continue
        if sum(l==MISSING for l in lines)!=int(has_hint):continue
        found.append(True)
    return len(found)==1
if __name__=="__main__":
    def row(raw,package="owned"):
        return {"package":package,"class":"android.widget.TextView","text":raw}
    base=NOTICE+"\n사용 모델: fixture\n"
    missing=base+MISSING+"\nblue\n일치 인용 ID: — · 미확인 ID: —"
    matched=base+"blue\n일치 인용 ID: K1 · 미확인 ID: —"
    assert payload_view([row(missing)],"owned","explicit_no_match")
    assert payload_view([row(matched)],"owned","matched_ids")
    for nodes,outcome in (([row(missing,"foreign")],"explicit_no_match"),
                          ([row(missing)],"matched_ids"),
                          ([row(missing.replace(MISSING+"\n",""))],"explicit_no_match"),
                          ([row(missing+"\n"+MISSING)],"explicit_no_match"),
                          ([row(missing),row(missing)],"explicit_no_match"),
                          ([row(matched.replace("K1 ·","K1, K1 ·"))],"matched_ids"),
                          ([row(matched)],"unknown"),
                          ([row(matched.replace("blue","x"*2500))],"matched_ids")):
        assert not payload_view(nodes,"owned",outcome)
    print("PASS two exact preview classes and eight malformed/unowned negatives")
