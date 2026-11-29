"This helper only writes bounded benign test text into an empty, disposable directory."
from pathlib import Path
import hashlib
import json
import sys

LIMIT=1024*1024
PREFIX=b"OnHand Stage10 B: synthetic document limit check. No real records.\n"
ROW=b"Sample shelf row: paper cards, no participant details.\n"

def construct(size):
    if size not in (LIMIT,LIMIT+1):
        raise ValueError("incorrect fixed fixture size")
    remaining=size-len(PREFIX)
    repeat,tail=divmod(remaining,len(ROW))
    return PREFIX+ROW*repeat+ROW[:tail]

def write(out):
    root=Path(out)
    if root.is_symlink():
        raise ValueError("disposable directory required")
    root.mkdir(exist_ok=False,parents=False)
    entries=[]
    for name,size in (("normal-exact-1mib.txt",LIMIT),("normal-over-by-one.txt",LIMIT+1)):
        data=construct(size)
        (root/name).write_bytes(data)
        entries.append({"name":name,"bytes":len(data),"sha256":hashlib.sha256(data).hexdigest()})
    return entries

if __name__=="__main__":
    print(json.dumps(write(sys.argv[1]),indent=2))
