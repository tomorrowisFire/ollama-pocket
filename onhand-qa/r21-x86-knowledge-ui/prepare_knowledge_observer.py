"""Build a native observer for one exact synthetic reviewed prompt (no raw text is logged)."""
import argparse,hashlib,json
from pathlib import Path
from prepare_positive_observer import render
from r21_fixture import reviewed

R17_OVERLAY="784deee3838e9334233038835cdc9386b4e8d39eaccc0cabce06a97431d815b5"
VALUE="QAONLY_R21_SOURCE_ID"
HEAD=b'\n\tqaR16Kind := ""'
TAIL=b'\n\tif qaR16Kind != "" {'
LIMIT=b'func prepareNativeChatRequest('
def add(base):
    if hashlib.sha256(base).hexdigest()!=R17_OVERLAY:raise ValueError("WRONG_R17_OVERLAY")
    a=base.index(b'func (s *Server) ChatHandler(')
    z=base.index(LIMIT,a)
    h=base[a:z];i=h.index(HEAD);j=h.index(TAIL,i)
    pieces=reviewed(VALUE).split(VALUE)
    if len(pieces)!=3 or not pieces[1].startswith(" UTF-16 "):raise ValueError("FIXTURE_SHAPE")
    p,q,r=(json.dumps(v) for v in pieces)
    obs=f'''
	qaR16Kind := ""
	qaR16Mode := "default"
	if len(req.Messages) == 1 && req.Messages[0].Role == "user" && len(req.Tools) == 0 && !req.DebugRenderOnly && (req.Stream == nil || *req.Stream) {{
		content := req.Messages[0].Content
		if len(content) <= 2048 && strings.HasPrefix(content, {p}) {{
			key, _, ok := strings.Cut(content[len({p}):], " UTF-16 ")
			valid := ok && len(key) >= 1 && len(key) <= 64
			for _, ch := range key {{
				valid = valid && (ch == '_' || ch == '-' || ch >= '0' && ch <= '9' || ch >= 'A' && ch <= 'Z' || ch >= 'a' && ch <= 'z')
			}}
			if valid && content == {p} + key + {q} + key + {r} {{
				qaR16Kind = "knowledge"
			}}
		}}
	}}
'''.encode()
    moved=h[:i]+obs+h[j:]
    moves={b'onhand_r16_request':b'onhand_r21_request',b'onhand_r16_context':b'onhand_r21_context',
           b'onhand_r16_terminal':b'onhand_r21_terminal',b'onhand_r17_render_count':b'onhand_r21_render_count',b'qaR16Kind == "deep"':b'qaR16Kind == "knowledge"'}
    for old,new in moves.items():
        if moved.count(old)!=1:raise ValueError("PATCH_SCOPE")
        moved=moved.replace(old,new)
    if b'R16APP' in moved or b'qaR16Mode == "explicit_false"' not in moved:raise ValueError("PATCH_SCOPE")
    return base[:a]+moved+base[z:]
if __name__=="__main__":
    p=argparse.ArgumentParser()
    p.add_argument("root",type=Path);p.add_argument("overlay",type=Path);a=p.parse_args()
    if a.root.resolve()==a.overlay.resolve():raise SystemExit("No source mutation")
    target=a.overlay/"server/routes.go";target.parent.mkdir(parents=True,exist_ok=True)
    with target.open("xb") as f:f.write(add(render((a.root/"server/routes.go").read_bytes())))
