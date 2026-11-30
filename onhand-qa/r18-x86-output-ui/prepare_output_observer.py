"""Sterile request-local observer for the exact R18 first and retry texts only."""
import argparse,hashlib,json
from pathlib import Path
from prepare_positive_observer import render
from r18_fixture import FIRST,RETRY

def patch(raw):
    base=render(raw)
    if hashlib.sha256(base).hexdigest()!="784deee3838e9334233038835cdc9386b4e8d39eaccc0cabce06a97431d815b5":
        raise ValueError("WRONG_BASE")
    old=(br'case "R16APPBOUNDARY Tell a very short story." + strings.Repeat(" pebble", 160) + "\n\nOutput must contain at least 1 Unicode characters after trimming.":',
         br'case "R16APPORDINARY Say hello.":',
         br'if qaR16Kind == "deep" && qaR16Mode == "explicit_false" && len(media) == 0 {',
         br'slog.Warn("onhand_r17_render_count", "render_count", len(tokens))')
    replacements=(f'case {json.dumps(FIRST)}:'.encode(),f'case {json.dumps(RETRY)}:'.encode(),
                  br'if qaR16Kind != "" && qaR16Mode == "explicit_false" && len(media) == 0 {',
                  br'slog.Warn("onhand_r18_render_count", "kind", qaR16Kind, "render_count", len(tokens))')
    h=base
    for a,b in zip(old,replacements):
        if h.count(a)!=1 or b in h:raise ValueError("SCOPE")
        h=h.replace(a,b)
    back=h
    for a,b in zip(old,replacements):
        if back.count(b)!=1:raise ValueError("REVERSE")
        back=back.replace(b,a)
    if back!=base:raise ValueError("REVERSE")
    return h

if __name__=="__main__":
    ap=argparse.ArgumentParser()
    ap.add_argument("root",type=Path);ap.add_argument("overlay",type=Path);a=ap.parse_args()
    if a.root.resolve()==a.overlay.resolve():raise SystemExit("Never change the pinned checkout")
    p=a.overlay/"server/routes.go";p.parent.mkdir(parents=True,exist_ok=True)
    with p.open("xb") as f:f.write(patch((a.root/"server/routes.go").read_bytes()))
