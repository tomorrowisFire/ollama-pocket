from pathlib import Path
from types import SimpleNamespace
import ast
a=ast.parse(Path('pull_ui_driver.py').read_text())
node=next(n for n in a.body if isinstance(n,ast.FunctionDef) and n.name=='enter_models')
another=next(n for n in a.body if isinstance(n,ast.FunctionDef) and n.name=='review_confirmation')
a=ast.fix_missing_locations(ast.Module(body=[node,another],type_ignores=[]))
class Hold(Exception):pass
q=SimpleNamespace(PACKAGE='io.github.tomorrowisfire.aiinpocket')
ns=dict(time=SimpleNamespace(sleep=lambda *_:None),q=q,qa=SimpleNamespace(APP_HOME='OnHand AI · Home'),Hold=Hold,TAG='qwen3:0.6b',OSError=OSError,subprocess=__import__('subprocess'))
exec(compile(a,'checked exact route','exec'),ns)
def item(text,clickable=True):return {'package':q.PACKAGE,'text':text,'clickable':'true' if clickable else 'false'}
def route(seq,want,error=False):
 xs=[*seq];taps=[];report={}
 def read():return xs.pop(0) if len(xs)>1 else xs[0]
 pick=lambda z,t:t if [n for n in z if n.get('package')==q.PACKAGE and n.get('text')==t and n.get('clickable')=='true'] else None
 present=lambda z,t:any(n.get('package')==q.PACKAGE and n.get('text')==t for n in z)
 try:ns['enter_models'](read,pick,present,taps.append,report)
 except Hold as e:assert error and str(e)=='MODEL_ROUTE_NOT_VISIBLE'
 else:assert not error
 assert taps==want,(taps,want)
 return report['model_route']
h=[item('OnHand AI · Home')];m=[item('Open chat history and menu')];d=[item('Models')];f=[item('Models',False),item('Recommended quantization based on RAM, storage, CPU and model size.',False)]
assert route([h,m,d,f],['OnHand AI · Home','Open chat history and menu','Models'])==['drawer_models_selected','drawer_opened','home_landing_selected','model_page']
assert route([[item('Test advertisement',False)],[item('Test advertisement',False),item('Close')],m,d,f],['Close','Open chat history and menu','Models'])[0]=='debug_ad_dismissed'
assert route([m,d,f],['Open chat history and menu','Models'])==['drawer_models_selected','drawer_opened','model_page']
assert route([f],[])==['model_page']
assert route([[dict(item('Open chat history and menu'),package='other')]],[],True)==[]
assert route([[item('Test advertisement',False)]],[],True)==['debug_ad_visible']
print('PASS six exact QA route state cases')

review=ns['review_confirmation']
def ready(rows,want,error=None):
 own=[item('Download · Data usage',False),item('Selected model: qwen3:0.6b\nNotice',False)]
 present=lambda z,t:any(n.get('package')==q.PACKAGE and n.get('text')==t for n in z)
 rows=[own+rows,own+rows]
 count={'read':0}
 def read():count['read']+=1;return rows[min(count['read']-1,len(rows)-1)]
 find=lambda z,t:next((x.get('point') for x in z if x.get('package')==q.PACKAGE and x.get('text')==t and x.get('clickable')=='true'),None)
 report={}
 try:p=review(read,find,present,report)
 except Hold as e:assert str(e)==error
 else:assert p==want and error is None
 return report
assert ready([dict(item('Confirm and download'),point=(1,2))],(1,2))['confirmation_control']=='sentence'
assert ready([dict(item('CONFIRM AND DOWNLOAD'),point=(2,3))],(2,3))['confirmation_control']=='upper'
assert ready([dict(item('CONFIRM AND DOWNLOAD'),package='other',point=(2,3))],None,'PRECONFIRM_OWN_CONTROL_NOT_VISIBLE')['reviewed_tag_alert']
assert ready([dict(item('Confirm and download'),point=(1,2)),dict(item('CONFIRM AND DOWNLOAD'),point=(2,3))],None,'PRECONFIRM_AMBIGUOUS_OWNER_CONTROL')['reviewed_tag_alert']
try:review(lambda:[item('Download · Data usage',False),item('Selected model: other\nNotice',False)],lambda *_:(1,2),lambda _n,_t:True,{})
except Hold:pass
else:raise AssertionError('wrong reviewed tag accepted')
print('PASS five exact confirmation state cases')
