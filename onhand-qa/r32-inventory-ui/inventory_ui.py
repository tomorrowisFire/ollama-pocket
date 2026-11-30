"""Two owned synthetic inventory-refresh arms against R058 real Android views."""
import argparse,json,os,re,shlex,subprocess,time
from pathlib import Path
import pull_ui_driver as d
from pull_derivative import APP,ARM,SCOPE,PAYLOAD
from forward_adapter import Hold,must

HEADING='Model ready'
MESSAGE=d.TAG+' is installed. You can now chat on this device.'
COMPLETE='Model installed: '+d.TAG
def timing(seq):
 pid=d.shell('pidof',d.q.PACKAGE).strip()
 must(re.fullmatch('[1-9][0-9]{0,7}',pid),'APP_PID')
 raw=d.q.adb('-s',d.SER,'logcat','--pid='+pid,'-b','main','-d','-v','raw','-s','AIinPocket:I','*:S',timeout=12)
 if type(raw) is not str or len(raw)>512000:return False
 found=[(int(m[1]),m[2]) for line in raw.splitlines()
        if (m:=re.fullmatch(r'QA_INVENTORY_AFTER ([12]) (empty|present|unavailable)',line))]
 return found==seq and all(f'QA_PULL_PHASE {i}' in raw.splitlines() for i in range(1,6))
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
  while time.monotonic()<deadline and not timing(seq):time.sleep(1)
  must(timing(seq),'INVENTORY_SERIAL_RECEIPT')
  lane['inventory_reads']=[v for _,v in seq]
  if mode=='both_present':
   n=d.seen(lambda ns:expect(ns,HEADING,MESSAGE),'READY_TAG',tries=15)
   p=d.qa.only_control(n,'START CHATTING') or d.qa.only_control(n,'Start chatting')
   must(p and d.offline(),'READY_ACTION')
   # Do not press Start chatting. This package contains no real inference runtime.
   lane.update(ready_action=True,observed='ready_after_both_reads')
  else:
   n=d.seen(lambda ns:expect(ns,COMPLETE) and not d.contains(ns,HEADING),'POST_REFRESH_COMPLETION',tries=18)
   must(not d.qa.only_control(n,'START CHATTING') and not d.qa.only_control(n,'Start chatting'),'UNEXPECTED_READY_ACTION')
   lane['completion_after_failure']=True
   weak=lambda ns:any(x.get('package')==d.q.PACKAGE and x.get('text') in ('Installed models','Installed models · 0') for x in ns)
   stale=d.locate('Models',weak,already_scoped=True,up_first=True)
   must(stale and d.offline(),'OLD_LIST_UI')
   lane.update(ready_action=False,observed='complete_label_but_models_not_updated')
def main(a):
 a.out.mkdir();r={'status':'HELD','scope':'Exact R058 Android display after typed synthetic inventory sequence; no real model or inference','observations':[]}
 try:
  for mode,apk,closure in [('refresh_unavailable',a.apk1,a.closure1),('both_present',a.apk2,a.closure2)]:
   row={'mode':mode};r['observations'].append(row)
   out=a.out/mode;out.mkdir()
   arm(mode,apk,closure,out,row)
  r.update(status='MEASURED',app_parent=APP,arm_parent=ARM)
 except (Hold,OSError,KeyError,TypeError,ValueError,subprocess.SubprocessError) as e:
  r['reason']=str(e) if isinstance(e,Hold) and re.fullmatch(r'[A-Z_]{1,64}',str(e)) else type(e).__name__
 d.q.write_json(a.out/'r32-inventory-ui.json',r)
 return r['status']!='MEASURED'
if __name__=='__main__':
 p=argparse.ArgumentParser()
 for n in ('apk1','closure1','apk2','closure2','out'):p.add_argument(n,type=Path)
 raise SystemExit(main(p.parse_args()))
