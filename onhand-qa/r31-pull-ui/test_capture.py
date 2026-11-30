from xml.etree import ElementTree as E
from typed_stage_capture import *
def make(rows):
 h=E.Element('hierarchy')
 for t,v,p in rows:E.SubElement(h,'node',{'text':t,'content-desc':v,'clickable':'true','package':p})
 return E.tostring(h)
for k,w in DETAIL.items():
 assert classify(make([(TAG+' · '+w,'',PACKAGE)]))=={'detail':k}
for k,w in CARD.items():
 assert classify(make([('',f'Qwen3 Mini · {TAG} · {w} · metadata',PACKAGE)]))=={'card':k}
assert classify(make([(FAIL,'',PACKAGE)]))=={'terminal':'not_installed'}
assert classify(make([(TAG+' · Success','',PACKAGE)]))=={'forbidden_success':True}
assert classify(make([('Model installed: '+TAG,'',PACKAGE)]))=={'forbidden_success':True}
assert classify(make([(TAG+' · '+DETAIL['digest'],'','wrong.package')])) is None
assert classify(make([(TAG+' · '+DETAIL['digest'],'',PACKAGE)]*2))=={}
assert classify(make([(TAG+' · Preparing download…','',PACKAGE)]))=={}
assert classify(b'<!DOCTYPE hierarchy [ ]><hierarchy/>') is None
assert classify(b'<hierarchy') is None
print('PASS 18 owned XML classifier cases, synthetic only')
