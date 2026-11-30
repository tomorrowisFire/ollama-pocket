"""Insert an explicitly synthetic response only for the exact isolated test pair."""
import argparse,hashlib
from pathlib import Path
from prepare_output_observer import patch as prior

ANCHOR=b'\n\t// If debug mode is enabled, return the rendered template instead of calling the model\n'
CONTROL=br'''
	if qaR16Kind != "" && qaR16Mode == "explicit_false" && len(media) == 0 &&
		opts.NumPredict == 512 && r.ContextLength() == 2048 && strings.HasPrefix(req.Model, "imported-") {
		host, _, hostErr := net.SplitHostPort(c.Request.RemoteAddr)
		if ip := net.ParseIP(host); hostErr == nil && ip != nil && ip.IsLoopback() {
			tokens, tokenErr := r.Tokenize(c.Request.Context(), prompt)
			if tokenErr == nil && len(tokens) > 0 && len(tokens) <= 512 {
				result, reason, num := strings.Repeat("blue ", 128), "length", 512
				if qaR16Kind == "ordinary" {
					result, reason, num = "The lantern lit the path.", "stop", 6
				}
				now := time.Now().UTC()
				content := api.ChatResponse{Model: req.Model, CreatedAt: now, Message: api.Message{Role: "assistant", Content: result}}
				final := api.ChatResponse{Model: req.Model, CreatedAt: now, Message: api.Message{Role: "assistant"},
					Done: true, DoneReason: reason, Metrics: api.Metrics{PromptEvalCount: len(tokens), EvalCount: num}}
				payload := make([]byte, 0, 2048)
				for _, frame := range []api.ChatResponse{content, final} {
					data, encodeErr := json.Marshal(frame)
					if encodeErr != nil {
						c.Status(http.StatusInternalServerError)
						return
					}
					payload = append(payload, data...)
					payload = append(payload, '\n')
				}
				c.Data(http.StatusOK, "application/x-ndjson", payload)
				slog.Warn("onhand_r19_fixture_only", "kind", qaR16Kind)
				slog.Warn("onhand_r16_terminal", "kind", qaR16Kind, "prompt_count", len(tokens), "generated", num, "reason", reason)
				return
			}
		}
	}
'''

def make(raw):
    base=prior(raw)
    if hashlib.sha256(base).hexdigest()!="cf89d9ae4160ebe9eb0f677da67849074a5291146917cd7f7c0f2b01374eb55a":
        raise ValueError("WRONG_BASE")
    start=base.index(b'func (s *Server) ChatHandler(');end=base.index(b'func prepareNativeChatRequest(',start)
    s=base[start:end]
    if s.count(ANCHOR)!=1 or CONTROL in s:raise ValueError("SCOPE")
    out=s.replace(ANCHOR,CONTROL+ANCHOR)
    if out.replace(CONTROL,b"",1)!=s:raise ValueError("REVERSE")
    return base[:start]+out+base[end:]
if __name__=="__main__":
    p=argparse.ArgumentParser()
    p.add_argument("root",type=Path);p.add_argument("overlay",type=Path);a=p.parse_args()
    if a.root.resolve()==a.overlay.resolve():raise SystemExit("Never change the pinned checkout")
    path=a.overlay/"server/routes.go";path.parent.mkdir(parents=True,exist_ok=True)
    with path.open("xb") as f:f.write(make((a.root/"server/routes.go").read_bytes()))
