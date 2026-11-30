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
def fixture_trace():
 pid=shell("pidof",q.PACKAGE).strip()
 if not re.fullmatch(r'[1-9][0-9]{0,7}',pid):return {'app_pid':False}
 raw=q.adb("-s",SER,"logcat","--pid="+pid,"-b","main","-d","-v","raw","-s",
           "AIinPocket:I","*:S",timeout=12)
 if type(raw) is not str or len(raw)>512_000:return {'app_pid':True,'trace_limit':True}
 lines=set(raw.splitlines())
 return {'app_pid':True,'fixture_listening':'QA_PULL_FIXTURE 11434' in lines,
         'package_payload_missing':'ERROR: ARM64 Ollama/runner payload missing in APK' in lines,
         'fixture_phases':[i for i in range(1,6) if f'QA_PULL_PHASE {i}' in lines]}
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
def enter_models(read, find, present, tap, report, pause=time.sleep):
 seen_states=set()
 for _ in range(20):
  try:ns=read()
  except (OSError,ValueError,subprocess.SubprocessError):
   pause(.2);continue
  if present(ns,"Test advertisement"):
   seen_states.add("debug_ad_visible")
   p=find(ns,"CLOSE") or find(ns,"Close")
   if p and "debug_ad_dismissed" not in seen_states:
    tap(p);seen_states.add("debug_ad_dismissed")
  elif present(ns,"Models"):
   # Require a heading rather than a clickable drawer entry.
   if (present(ns,'Recommended quantization based on RAM, storage, CPU and model size.') and
       any(n.get('package')==q.PACKAGE and n.get('text')=='Models' and n.get('clickable')!='true' for n in ns)):
    report.update(model_route=sorted(seen_states|{"model_page"}))
    return
   p=find(ns,"Models")
   if p and "drawer_models_selected" not in seen_states:
    tap(p);seen_states.add("drawer_models_selected")
  else:
   for label,flag in ((qa.APP_HOME,"home_landing_selected"),
                      ("Open chat history and menu","drawer_opened")):
    p=find(ns,label)
    if p and flag not in seen_states:
     tap(p);seen_states.add(flag);break
  pause(.22)
 report.update(model_route=sorted(seen_states))
 raise Hold("MODEL_ROUTE_NOT_VISIBLE")

def review_confirmation(read, find, present, report, pause=time.sleep):
 """Only click a single known positive button on the exact tag's own alert dialog."""
 for _ in range(12):
  try:ns=read()
  except (OSError,ValueError,subprocess.SubprocessError):
   pause(.25);continue
  has_tag=any(n.get('package')==q.PACKAGE and
              n.get('text','').startswith('Selected model: '+TAG+'\n') for n in ns)
  if not present(ns,'Download · Data usage') or not has_tag:
   pause(.25);continue
  report['reviewed_tag_alert']=True
  labels=('Confirm and download','CONFIRM AND DOWNLOAD')
  possible=[(label,find(ns,label)) for label in labels]
  choices={point for _,point in possible if point is not None}
  if len(choices)>1:raise Hold("PRECONFIRM_AMBIGUOUS_OWNER_CONTROL")
  if len(choices)==1:
   point=next(iter(choices))
   report['confirmation_control']='upper' if possible[1][1]==point else 'sentence'
   return point
  pause(.25)
 raise Hold("PRECONFIRM_OWN_CONTROL_NOT_VISIBLE")

def target_setup(c,apk,mode,d,evidence):
 lane={'screen':mode}
 evidence['observations'].append(lane)
 with guest(Path(os.environ['ANDROID_HOME'])):
  must(only_device()==[SER] and offline(),"DISPOSABLE_OFFLINE")
  lane['offline']=True
  d.mkdir()
  must(q.smoke(argparse.Namespace(commit=APP,apk_sha256=apk,apk=c.apk,out=d,
       execute_smoke=True,disposable_offline=True))==0,"INSTALL")
  lane['apk_smoke']=True
  enter_models(lambda:qa.ui_nodes(SER),qa.only_control,contains,
     lambda p:qa.tap(SER,p),lane)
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
  p=review_confirmation(lambda:qa.ui_nodes(SER),qa.only_control,contains,lane)
  must(offline(),"PRECONFIRM_RADIO_STATE")
  qa.tap(SER,p)
  lane['explicit_confirmed']=True
  if mode=='card':
   for _ in range(2):
    shell("input","swipe","360","360","360","1480","230")
  phases,failed=observe(mode)
  lane['observed_phases']=sorted(phases)
  lane['refusal_seen']=failed==1
  lane['fixture_trace']=fixture_trace()
  must(lane['fixture_trace'].get('fixture_listening') is True,"FIXTURE_NOT_LISTENING")
  must(lane['fixture_trace'].get('fixture_phases')==[1,2,3,4,5],"FIXTURE_PHASES_NOT_OBSERVED")
  must(phases==CAPS,"PHASE_VISIBILITY_"+mode.upper())
  if mode=='card' and not failed:
   p=locate('Models',lambda ns:(classify_nodes(ns) or {}).get("terminal")=="not_installed",already_scoped=True)
   must(p,"UNCONFIRMED_INSTALL_CARD_FOLLOWUP")
   failed=1
  must(failed==1 and offline(),"NO_CONFIRMED_INSTALL")
  inventory,_reason=qa.local_inventory(SER)
  must(inventory==set(),"EMPTY_FIXTURE_INVENTORY")
  lane.update(digest=True,registration_pending=True,installation_refused=True,inventory_empty=True)
def main(a):
 a.out.mkdir()
 evidence={'status':'HELD','scope':SCOPE,'observations':[]}
 try:
  v=json.loads(a.closure.read_text()); apk=q.sha256(a.apk)
  must(v['app_parent']==APP and v['source_apk']==ARM and apk==v['cpu_only_x86_probe']
   and v['scope']==SCOPE and set(v['native_digest'])=={'lib/x86_64/'+x for x in PAYLOAD},"APK_PINS")
  for mode in ("detail","card"):
   target_setup(a,apk,mode,a.out/('smoke-'+mode),evidence)
  evidence.update(status='MEASURED',app_parent=APP,arm_parent=ARM,derivative_sha256=apk)
 except (Hold,OSError,ValueError,KeyError,TypeError,subprocess.SubprocessError) as e:
  evidence['reason']=str(e) if isinstance(e,Hold) and re.fullmatch(r'[A-Z_]{1,64}',str(e)) else type(e).__name__
 q.write_json(a.out/'r31-pull-ui.json',evidence)
 return evidence['status']!='MEASURED'
if __name__=="__main__":
 p=argparse.ArgumentParser()
 for s in ('closure','apk','out'):p.add_argument(s,type=Path)
 raise SystemExit(main(p.parse_args()))
