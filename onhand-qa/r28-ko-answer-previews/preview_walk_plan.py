"""QA-only foreground viewer calls. Transport passed from owned Android guest."""
from preview_probe import SUBJECT,VIEWER,VOICE,VOICE_READY,payload_view
VIEW_CTA="원문 탐색: "+SUBJECT
VOICE_CTA="음성 읽기: "+SUBJECT
CLOSE="닫기"
START="읽기 시작"
HOST="개인 지식 DB"
def examine(outcome,wire,*,open_control,seek,restore,read_wire,package):
    """No device/storage controls besides owned view navigation; return only booleans."""
    opened={}
    for name,cta,title in (("text_preview",VIEW_CTA,VIEWER),("voice_preview",VOICE_CTA,VOICE)):
        open_control(HOST,cta)
        seen_ready=(name!="voice_preview")
        seen_payload=False
        def expected(nodes):
            nonlocal seen_ready,seen_payload
            own=[n for n in nodes if n.get("package")==package]
            if not any(n.get("text")==title for n in own):return False
            seen_ready=seen_ready or any(n.get("text")==VOICE_READY for n in own)
            seen_payload=seen_payload or payload_view(own,package,outcome)
            return seen_ready and seen_payload
        if not seek(title,expected):return opened
        open_control(title,CLOSE)
        if not restore(HOST) or read_wire()!=wire:return opened
        opened[name]=True
    return opened
if __name__=="__main__":
    from preview_probe import NOTICE,MISSING
    def fake(outcome,*,voice_idle=True,changes=False):
        events=[]; w={"observed":1}
        def item(text):
            return {"package":"owned","class":"android.widget.TextView","text":text}
        def open_control(title,cta):
            assert cta not in (START,"복사")
            events.append((title,cta))
        def seek(title,f):
            text=NOTICE+"\n사용 모델: test\n"+(MISSING+"\n" if outcome=="explicit_no_match" else "")+"blue\n일치 인용 ID: "+("—" if outcome=="explicit_no_match" else "K1")+" · 미확인 ID: —"
            return f([item(title),item(VOICE_READY if voice_idle else "재생 중"),item(text)])
        def read_wire():return {"observed":2} if changes else dict(w)
        return examine(outcome,w,open_control=open_control,seek=seek,restore=lambda _:True,read_wire=read_wire,package="owned"),events
    for sample in ("explicit_no_match","matched_ids"):
        flags,actions=fake(sample)
        assert flags=={"text_preview":True,"voice_preview":True}
        assert actions==[(HOST,VIEW_CTA),(VIEWER,CLOSE),(HOST,VOICE_CTA),(VOICE,CLOSE)]
    assert fake("matched_ids",voice_idle=False)[0]=={"text_preview":True}
    assert fake("explicit_no_match",changes=True)[0]=={}
    print("PASS two exact preview paths, active speech and wire change held; no playback/copy actions")
