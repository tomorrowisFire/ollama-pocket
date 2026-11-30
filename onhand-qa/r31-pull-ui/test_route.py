from pathlib import Path
from types import SimpleNamespace
import ast
a=ast.parse(Path('pull_ui_driver.py').read_text())
node=next(n for n in a.body if isinstance(n,ast.FunctionDef) and n.name=='enter_models')
a=ast.fix_missing_locations(ast.Module(body=[node],type_ignores=[]))
class Hold(Exception):pass
q=SimpleNamespace(PACKAGE='io.github.tomorrowisfire.aiinpocket')
ns=dict(time=SimpleNamespace(sleep=lambda *_:None),q=q,qa=SimpleNamespace(APP_HOME='OnHand AI · Home'),Hold=Hold,OSError=OSError,subprocess=__import__('subprocess'))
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
