"""Bounded extractor for the known owner-only guest UI.
Returns phase codes, never returns or stores XML/text. It is not an APK runtime result.
"""
import re
from xml.etree import ElementTree as ET

PACKAGE="io.github.tomorrowisfire.aiinpocket"
TAG='qwen3:0.6b'
DETAIL={
 'manifest': 'Fetching manifest',
 'layer': 'Downloading model data · qa-layer · Current layer 100% (not total progress)',
 'digest': 'Verifying SHA-256 digest',
 'write': 'Writing manifest',
 'registration_pending': 'Confirming model installation',
}
CARD={**DETAIL,'layer':'↓ Downloading · Layer 100%'}
FAIL=('Download failed: The engine finished, but installation could not be confirmed. '
      'Refresh installed models before retrying.')
def classify(raw):
 if type(raw) is not bytes or len(raw)>512_000 or b'<!' in raw:return None
 try:nodes=ET.fromstring(raw)
 except ET.ParseError:return None
 if nodes.tag!='hierarchy':return None
 return classify_nodes(list(nodes.iter('node')))

def classify_nodes(nodes):
 if type(nodes) is not list or len(nodes)>1500:return None
 elems=[n for n in nodes if n.get('package')==PACKAGE]
 if not elems or len(elems)>700:return None
 got=[]
 text=[n.get('text','') for n in elems]
 desc=[n.get('content-desc','') for n in elems if n.get('clickable')=='true']
 if any(s.startswith('Model installed:') or s==TAG+' · Success' for s in text):
  return {'forbidden_success':True}
 for k,w in DETAIL.items():
  if text.count(TAG+' · '+w)==1:got.append(('detail',k))
 for k,w in CARD.items():
  match=re.compile(r'^Qwen3 Mini[\s,·:]+qwen3:0\.6b[\s,·:]+'
      +re.escape(w)+r'(?:[\s,·:]|$)')
  if sum(bool(match.match(s)) for s in desc)==1:got.append(('card',k))
 if text.count(FAIL)==1:got.append(('terminal','not_installed'))
 return dict(got) if len(got)==len(dict(got)) else None
