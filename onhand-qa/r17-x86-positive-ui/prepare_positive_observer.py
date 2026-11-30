"""Add only an independent token count for the exact R16 deep fixture."""
import argparse,hashlib
from pathlib import Path
from prepare_request_observer import patch

MARK=b'\n\t// If debug mode is enabled, return the rendered template instead of calling the model\n'
INSERT=br'''
	if qaR16Kind == "deep" && qaR16Mode == "explicit_false" && len(media) == 0 {
		if tokens, qaErr := r.Tokenize(c.Request.Context(), prompt); qaErr == nil && len(tokens) > 0 && len(tokens) <= 4096 {
			slog.Warn("onhand_r17_render_count", "render_count", len(tokens))
		}
	}
'''
def render(raw):
    base=patch(raw)
    if hashlib.sha256(base).hexdigest()!="2931de0af9ce1bbe773fad242e30394208a0d01cd6c784b4efcb51671e72c3c4":
        raise ValueError("WRONG_R16_OBSERVER")
    start=base.index(b'func (s *Server) ChatHandler(')
    end=base.index(b'func prepareNativeChatRequest(',start)
    h=base[start:end]
    if h.count(MARK)!=1:raise ValueError("WRONG_ANCHOR")
    out=h.replace(MARK,INSERT+MARK)
    if out.replace(INSERT,b"",1)!=h:raise ValueError("SCOPE")
    return base[:start]+out+base[end:]
if __name__=="__main__":
    p=argparse.ArgumentParser()
    p.add_argument("root",type=Path);p.add_argument("overlay",type=Path);a=p.parse_args()
    if a.root.resolve()==a.overlay.resolve():raise SystemExit("Never change the pinned checkout")
    target=a.overlay/"server/routes.go";target.parent.mkdir(parents=True,exist_ok=True)
    with target.open("xb") as f:f.write(render((a.root/"server/routes.go").read_bytes()))
