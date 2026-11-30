"""Real APK UI driver against an explicitly synthetic, denied-install local endpoint."""
import argparse,json,os,re,shlex,subprocess,time
from pathlib import Path
from forward_adapter import Hold,must
from run_pair import guest,only_device,shell,SER
from ui_r16 import locate,offline,qa,q,seen
from typed_stage_capture import classify_nodes,TAG
from pull_derivative import APP,ARM,SCOPE,PAYLOAD

CAPS={'digest','registration_pending'}
def contains(nodes,text):
 return any(n.get('package')==q.PACKAGE and n.get('text')==text for n in nodes)
def click(label,stage,*,find=False):
 ask=lambda ns:qa.only_control(ns,label)
 if find:
  p=locate("Models",ask,already_scoped=True)
  must(p,stage)
 else:
  ns=seen(ask,stage,tries=12)
  p=ask(ns)
 qa.tap(SER,p)
def editable(ns):
 own=[n for n in ns if n.get('package')==q.PACKAGE and n.get('class')=='android.widget.EditText'
      and re.fullmatch(r'[a-z0-9.:_-]{2,100}',n.get('text',''))]
 if len(own)!=1:return None
 m=re.fullmatch(r'\[(\d{1,5}),(\d{1,5})\]\[(\d{1,5}),(\d{1,5})\]',own[0].get('bounds',''))
 if not m:return None
 x,y,u,v=map(int,m.groups());return ((x+u)//2,(y+v)//2) if x<u and y<v else None
def observe(lane):
 deadline=time.monotonic()+90
 done=set()
 failures=0
 while time.monotonic()<deadline:
  try:n=qa.ui_nodes(SER)
  except (OSError,ValueError,subprocess.SubprocessError):continue
  c=classify_nodes(n) or {}
  must("forbidden_success" not in c,"EARLY_INSTALL_SUCCESS")
  if c.get(lane) in CAPS:done.add(c[lane])
  if c.get('terminal')=='not_installed':failures+=1;break
  if lane=='card' and done==CAPS:break
  time.sleep(.2)
 return done,failures
def target_setup(c,apk,mode,d):
 with guest(Path(os.environ['ANDROID_HOME'])):
  must(only_device()==[SER] and offline(),"DISPOSABLE_OFFLINE")
  shell("wm","size","720x1600")
  shell("wm","density","120")
  d.mkdir()
  must(q.smoke(argparse.Namespace(commit=APP,apk_sha256=apk,apk=c.apk,out=d,
       execute_smoke=True,disposable_offline=True))==0,"INSTALL")
  close=seen(lambda ns:contains(ns,"Test advertisement") or qa.only_control(ns,"Open chat history and menu"),
        "OWN_STARTUP",tries=24)
  qa.close_known_startup_dialog(SER,close)
  click('Open chat history and menu','OWN_HOME_MENU')
  click('Models','OWN_MODELS_ACTION')
  seen(lambda ns:contains(ns,'Models'),'OWN_MODEL_PAGE')
  click('Advanced · Enter model tag ▾','MANUAL_MODEL_TAG',find=True)
  p=locate('Models',editable,already_scoped=True)
  must(p,"OWN_TAG_FIELD");qa.tap(SER,p)
  shell("input","keyevent","KEYCODE_MOVE_END")
  # Delete from a single owner-only fixture EditText. No user content is read or stored.
  for _ in range(32):shell("input","keyevent","KEYCODE_DEL")
  shell("input text "+shlex.quote(TAG))
  shell("input","keyevent","KEYCODE_BACK")
  must(locate('Models',lambda ns:contains(ns,TAG) and editable(ns),already_scoped=True),"READBACK_TAG")
  click('Download by tag','OPEN_CONFIRM',find=True)
  n=seen(lambda ns:contains(ns,'Download · Data usage') and
         any(x.get('package')==q.PACKAGE and (x.get('text','').startswith('Selected model: '+TAG+'\n')) for x in ns),
         'REVIEWED_EXACT_TAG')
  must(offline() and qa.only_control(n,'Confirm and download'),"PRECONFIRM_GATE")
  qa.tap(SER,qa.only_control(n,'Confirm and download'))
  if mode=='card':
   for _ in range(2):
    shell("input","swipe","360","360","360","1480","230")
  phases,failed=observe(mode)
  must(phases==CAPS,"PHASE_VISIBILITY_"+mode.upper())
  if mode=='card' and not failed:
   p=locate('Models',lambda ns:(classify_nodes(ns) or {}).get("terminal")=="not_installed",already_scoped=True)
   must(p,"UNCONFIRMED_INSTALL_CARD_FOLLOWUP")
   failed=1
  must(failed==1 and offline(),"NO_CONFIRMED_INSTALL")
  inventory,_reason=qa.local_inventory(SER)
  must(inventory==set(),"EMPTY_FIXTURE_INVENTORY")
  return {'screen':mode,'digest':True,'registration_pending':True,'installation_refused':True,'inventory_empty':True,'offline':True}
def main(a):
 a.out.mkdir()
 evidence={'status':'HELD','scope':SCOPE,'observations':[]}
 try:
  v=json.loads(a.closure.read_text()); apk=q.sha256(a.apk)
  must(v['app_parent']==APP and v['source_apk']==ARM and apk==v['cpu_only_x86_probe']
   and v['scope']==SCOPE and set(v['native_digest'])=={'lib/x86_64/'+x for x in PAYLOAD},"APK_PINS")
  for mode in ("detail","card"):
   evidence['observations'].append(target_setup(a,apk,mode,a.out/('smoke-'+mode)))
  evidence.update(status='MEASURED',app_parent=APP,arm_parent=ARM,derivative_sha256=apk)
 except (Hold,OSError,ValueError,KeyError,TypeError,subprocess.SubprocessError) as e:
  evidence['reason']=str(e) if isinstance(e,Hold) and re.fullmatch(r'[A-Z_]{1,64}',str(e)) else type(e).__name__
 q.write_json(a.out/'r31-pull-ui.json',evidence)
 return evidence['status']!='MEASURED'
if __name__=="__main__":
 p=argparse.ArgumentParser()
 for s in ('closure','apk','out'):p.add_argument(s,type=Path)
 raise SystemExit(main(p.parse_args()))
