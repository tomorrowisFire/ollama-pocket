"""Retarget only all three exact synthetic prompt literals in the pinned QA observer."""
import hashlib,json,os,re,sys
from pathlib import Path
OLD="What color was the lantern? Answer in at most five words and cite K1."
NEW="What color was the station lantern? Reply with the color word only."
PIN="7fea70cd487f7a822f03ce750bc563caab1e68cbe8d94a26a18f647073f0cec8"
def literal(q):
    return json.dumps(f"Question ({len(q)} UTF-16 units):\n{q}\n")[1:-1].encode("ascii")
def retarget(data,orig=OLD,question=NEW):
    old,new=literal(orig),literal(question)
    if old==new or data.count(old)!=3 or new in data:raise ValueError("OBS_LITERAL_COUNT")
    x=data.replace(old,new)
    if x.count(new)!=3 or x.replace(new,old)!=data:raise ValueError("OBS_LITERAL_SCOPE")
    return x
def fix(path):
    if path.name!="routes.go" or path.is_symlink() or not path.is_file():raise ValueError("OBS_PATH")
    data=path.read_bytes()
    if len(data)>500_000 or hashlib.sha256(data).hexdigest()!=PIN:raise ValueError("OBS_PIN")
    x=retarget(data)
    tmp=path.with_name("routes.r27-go-tmp")
    with tmp.open("xb") as f:f.write(x)
    os.replace(tmp,path)
    print("Observer first-party synthetic packet exact; three literal replacements only.")
if __name__=="__main__":fix(Path(sys.argv[1]))
