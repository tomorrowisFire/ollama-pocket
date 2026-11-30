"""Create a typed observer for two exact synthetic UI fixtures on an owned runner."""
import argparse,hashlib
from pathlib import Path

ROUTE_SHA="845e220abdc99b6d9d0381159a0a8df5676f3063"
DEEP="R16APPBOUNDARY Tell a very short story."+" pebble"*160
ORDINARY="R16APPORDINARY Say hello."
EXACT=DEEP+"\n\nOutput must contain at least 1 Unicode characters after trimming."
ANCHORS=(
 b'\n\tif len(body.Think) > 0 {',
 b'\n\tcheckpointLoaded := time.Now()',
 b'\n\t\t\tif r.Done {\n\t\t\t\tres.DoneReason = r.DoneReason.String()',
)
PATCHES=(
 br'''
	qaR16Kind := ""
	qaR16Mode := "default"
	if len(req.Messages) == 1 && req.Messages[0].Role == "user" && len(req.Tools) == 0 && !req.DebugRenderOnly && (req.Stream == nil || *req.Stream) {
		switch req.Messages[0].Content {
		case "R16APPBOUNDARY Tell a very short story." + strings.Repeat(" pebble", 160) + "\n\nOutput must contain at least 1 Unicode characters after trimming.":
			qaR16Kind = "deep"
		case "R16APPORDINARY Say hello.":
			qaR16Kind = "ordinary"
		}
	}
	if qaR16Kind != "" {
		if req.Truncate != nil {
			if *req.Truncate {
				qaR16Mode = "explicit_true"
			} else {
				qaR16Mode = "explicit_false"
			}
		}
		defer func() { slog.Warn("onhand_r16_request", "kind", qaR16Kind, "truncate", qaR16Mode, "status", c.Writer.Status()) }()
	}
''',
 br'''
	if qaR16Kind != "" {
		slog.Warn("onhand_r16_context", "kind", qaR16Kind, "active", r.ContextLength())
	}
''',
 br'''
			if r.Done && qaR16Kind != "" && r.PromptEvalCount > 0 && r.PromptEvalCount <= 4096 && r.EvalCount >= 0 && r.EvalCount <= 4096 {
				reason := "other"
				if v := r.DoneReason.String(); v == "stop" || v == "length" {
					reason = v
				}
				slog.Warn("onhand_r16_terminal", "kind", qaR16Kind, "prompt_count", r.PromptEvalCount, "generated", r.EvalCount, "reason", reason)
			}
''')
def git_blob(x):
    return hashlib.sha1(b"blob "+str(len(x)).encode()+b"\0"+x).hexdigest()
def patch(raw):
    if git_blob(raw)!=ROUTE_SHA:raise ValueError("WRONG_SOURCE")
    i=raw.index(b'func (s *Server) ChatHandler(')
    z=raw.index(b'func prepareNativeChatRequest(',i)
    h=raw[i:z]
    for a,b in zip(ANCHORS,PATCHES):
        if h.count(a)!=1:raise ValueError("WRONG_SCOPE")
        h=h.replace(a,b+a,1)
    return raw[:i]+h+raw[z:]

if __name__=="__main__":
    p=argparse.ArgumentParser()
    p.add_argument("root",type=Path);p.add_argument("overlay",type=Path);a=p.parse_args()
    if a.root.resolve()==a.overlay.resolve():raise SystemExit("Never change the pinned checkout.")
    target=a.overlay/"server/routes.go"
    target.parent.mkdir(parents=True,exist_ok=True)
    with target.open("xb") as f:f.write(patch((a.root/"server/routes.go").read_bytes()))
