"""Two owned synthetic inventory-refresh arms against R059 real Android views."""
import argparse,json,os,re,shlex,subprocess,time
from pathlib import Path
import pull_ui_driver as d
from r059_derivative import APP,ARM,SCOPE,PAYLOAD
from forward_adapter import Hold,must

HEADING='Model ready'
MESSAGE=d.TAG+' is installed. You can now chat on this device.'
COMPLETE='Model installed: '+d.TAG
UNCONFIRMED='The engine finished, but installation could not be confirmed. Refresh installed models before retrying.'
def old_models(ns):
 return d.contains(ns,'Installed models') or d.contains(ns,'Installed models · 0')
def restart_available(ns):
 return bool(d.qa.only_control(ns,'Retry') or d.qa.only_control(ns,'RETRY') or
             d.qa.only_control(ns,'START CHATTING') or d.qa.only_control(ns,'Start chatting'))
def stable_failure(ns):
 return d.contains(ns,UNCONFIRMED) and not d.contains(ns,COMPLETE) and not d.contains(ns,HEADING) and not restart_available(ns)

def trace_snapshot():
 pid=d.shell('pidof',d.q.PACKAGE).strip()
 if not re.fullmatch('[1-9][0-9]{0,7}',pid):return {'app_pid':False}
 raw=d.q.adb('-s',d.SER,'logcat','--pid='+pid,'-b','main','-d','-v','raw','-s','AIinPocket:I','*:S',timeout=12)
 return trace_classify(raw)
def trace_classify(raw):
 if type(raw) is not str or len(raw)>512000:return {'app_pid':True,'trace_limit':True}
 lines=raw.splitlines()
 found=[(int(m[1]),m[2]) for line in lines
        if (m:=re.fullmatch(r'QA_INVENTORY_AFTER ([123]) (empty|present|unavailable)',line))]
 return {'app_pid':True,'fixture_ready':'QA_PULL_FIXTURE 11434' in lines,
         'fixture_phases':[int(m[1]) for line in lines if (m:=re.fullmatch(r'QA_PULL_PHASE ([1-5])',line))][:12],
         'repeat_attempt':'QA_PULL_REPEAT_ATTEMPT' in lines,
         'recent_reads':found[:12],'more_reads':len(found)>12}
def timing(trace,seq):
 return trace.get('fixture_ready') is True and trace.get('repeat_attempt') is False and trace.get('fixture_phases')==[1,2,3,4,5] and [
    (n,k) for n,k in trace.get('recent_reads',[]) if n<=2
 ]==seq
def typed_screen(nodes):
 return {'detail_during_digest':bool(d.contains(nodes,d.TAG+' · Verifying SHA-256 digest')),
         'detail_pending_install':bool(d.contains(nodes,d.TAG+' · Confirming model installation')),
         'detail_install_refused':any(n.get('package')==d.q.PACKAGE and
              n.get('text','').startswith('Download failed:') for n in nodes),
         'detail_installed':d.contains(nodes,COMPLETE),
         'detail_manual_refresh':d.contains(nodes,UNCONFIRMED),
         'ready_dialog_title':d.contains(nodes,HEADING),
         'old_installed_picker':d.contains(nodes,'Installed models') or d.contains(nodes,'Installed models · 0')}
def expect(ns,*texts):return all(d.contains(ns,x) for x in texts)
def confirmed(lane):
 d.enter_models(lambda:d.qa.ui_nodes(d.SER),d.qa.only_control,d.contains,lambda p:d.qa.tap(d.SER,p),lane)
 d.click('Advanced · Enter model tag ▾','MANUAL_MODEL_TAG',find=True)
 p=d.locate('Models',d.editable,already_scoped=True);must(p,'OWN_TAG_FIELD');d.qa.tap(d.SER,p)
 d.shell('input','keyevent','KEYCODE_MOVE_END')
 for _ in range(32):d.shell('input','keyevent','KEYCODE_DEL')
 d.shell('input text '+shlex.quote(d.TAG))
 d.shell('input','keyevent','KEYCODE_BACK')
 must(d.locate('Models',lambda ns:expect(ns,d.TAG) and d.editable(ns),already_scoped=True),'READBACK_TAG')
 d.click('Download by tag','OPEN_CONFIRM',find=True)
 p=d.review_confirmation(lambda:d.qa.ui_nodes(d.SER),d.qa.only_control,d.contains,lane)
 must(d.offline(),'OFFLINE_BEFORE_CLICK')
 d.qa.tap(d.SER,p);lane['explicit_confirmed']=True
def arm(mode,apk,closure,out,lane):
 c=json.loads(closure.read_text());hx=d.q.sha256(apk)
 must(c['app_parent']==APP and c['source_apk']==ARM and c['cpu_only_x86_probe']==hx and c['scope']==SCOPE
      and set(c['native_digest'])=={'lib/x86_64/'+x for x in PAYLOAD},'APK_PINS')
 lane['derivative']=hx
 with d.guest(Path(os.environ['ANDROID_HOME'])):
  must(d.only_device()==[d.SER] and d.offline(),'DISPOSABLE_OFFLINE')
  must(d.q.smoke(argparse.Namespace(commit=APP,apk_sha256=hx,apk=apk,out=out,execute_smoke=True,disposable_offline=True))==0,'INSTALL')
  confirmed(lane)
  seq=[(1,'present'),(2,'present' if mode=='both_present' else 'unavailable')]
  deadline=time.monotonic()+83
  trace={}
  while time.monotonic()<deadline:
   try:trace=trace_snapshot()
   except (OSError,ValueError,subprocess.SubprocessError):trace={}
   if timing(trace,seq):break
   time.sleep(1)
  lane['trace']=trace
  if not timing(trace,seq):
   try:lane['held_screen']=typed_screen(d.qa.ui_nodes(d.SER))
   except (OSError,ValueError,subprocess.SubprocessError):pass
   raise Hold("INVENTORY_SERIAL_RECEIPT")
  lane['inventory_reads']=[v for _,v in seq]
  if mode=='both_present':
   n=d.seen(lambda ns:expect(ns,HEADING,MESSAGE),'READY_TAG',tries=15)
   p=d.qa.only_control(n,'START CHATTING') or d.qa.only_control(n,'Start chatting')
   must(p and not d.contains(n,UNCONFIRMED) and d.offline(),'READY_ACTION')
   # Do not press Start chatting. This package contains no real inference runtime.
   lane.update(ready_action=True,observed='ready_after_both_reads')
  else:
   n=d.seen(stable_failure,'MANUAL_REFRESH_GUIDANCE_WITHOUT_COMPLETION',tries=18)
   must(not restart_available(n),'NO_READY_OR_RETRY')
   lane['completion_after_failure']=False
   lane['manual_refresh_guidance']=True
   stale=d.locate('Models',old_models,already_scoped=True,up_first=True)
   must(stale and d.offline(),'OLD_LIST_UI')
   must(timing(trace_snapshot(),seq),'NO_SECOND_PULL_PHASE_SEQUENCE')
   lane.update(ready_action=False,retry_action=False,observed='unconfirmed_restore_via_refresh')
def main(a):
 a.out.mkdir();r={'status':'HELD','scope':'Exact R059 Android display after typed synthetic inventory sequence; no real model or inference','observations':[]}
 try:
  for mode,apk,closure in [('refresh_unavailable',a.apk1,a.closure1),('both_present',a.apk2,a.closure2)]:
   row={'mode':mode};r['observations'].append(row)
   out=a.out/mode;out.mkdir()
   arm(mode,apk,closure,out,row)
  r.update(status='MEASURED',app_parent=APP,arm_parent=ARM)
 except (Hold,OSError,KeyError,TypeError,ValueError,subprocess.SubprocessError) as e:
  r['reason']=str(e) if isinstance(e,Hold) and re.fullmatch(r'[A-Z_]{1,64}',str(e)) else type(e).__name__
 d.q.write_json(a.out/'r33-inventory-ui.json',r)
 return r['status']!='MEASURED'
if __name__=='__main__':
 p=argparse.ArgumentParser()
 for n in ('apk1','closure1','apk2','closure2','out'):p.add_argument(n,type=Path)
 raise SystemExit(main(p.parse_args()))
