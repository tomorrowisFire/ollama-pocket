"""Read only a bounded exact error event from a confirmed disposable emulator."""
import re
import selectors
import subprocess
import time

CODE="TYPE_NOTIFICATION_STATE_CHANGED"
LABEL="File, expanded document or image exceeds its safe input limit."
OWNER="io.github.tomorrowisfire.aiinpocket"

def is_exact_event(text):
    if not isinstance(text,str) or len(text)>4096:return False
    return bool(re.search(r"(?:^|[; ])EventType:\s*"+CODE+r"(?=;|$)",text)
        and re.search(r"(?:^|[; ])PackageName:\s*"+re.escape(OWNER)+r"(?=;|$)",text)
        and re.search(r"(?:^|[; ])Text:\s*\["+re.escape(LABEL)+r"\](?=;|$)",text))

def tap_with_bounded_event(serial,check_offline,tap):
    if serial!="emulator-5554":
        raise ValueError("literal_disposable_emulator_required")
    check_offline()
    seen=False
    invoked=False
    available=False
    tail=b""
    with subprocess.Popen(["adb","-s",serial,"shell","timeout","7","uiautomator","events"],stdout=subprocess.PIPE,
                          stderr=subprocess.DEVNULL,bufsize=0) as p:
        try:
            time.sleep(0.7)
            if p.poll() is None:
                available=True
                tap()
                invoked=True
                boundary=time.monotonic()+4
                with selectors.DefaultSelector() as r:
                    r.register(p.stdout,selectors.EVENT_READ)
                    for _ in range(48):
                        if time.monotonic()>=boundary:break
                        events=r.select(max(0,min(0.15,boundary-time.monotonic())))
                        if not events:continue
                        block=p.stdout.read(1024)
                        if not block:break
                        parts=(tail+block).split(b"\n")
                        tail=parts.pop()[-4096:]
                        for line in parts:
                            if is_exact_event(line.decode("utf-8",errors="replace").rstrip("\r")):
                                seen=True;break
                        if seen:break
        finally:
            if p.poll() is None:
                p.terminate()
                try:p.wait(timeout=2)
                except subprocess.TimeoutExpired:p.kill();p.wait(timeout=2)
    check_offline()
    return {"listener_operated":available,"exact_pick_attempted":invoked,"known_rejection_seen":seen}
