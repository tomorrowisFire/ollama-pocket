"""Derive the one-field reduced-context Smol test GGUF. Never alters its source."""
from pathlib import Path
import hashlib,json,struct,sys

SOURCE_SHA="2e8040ceae7815abe0dcb3540b9995eaa1fa0d2ca9e797d0a635ae4433c68c2d"
MAX=8_000_000
WIDTH={0:1,1:1,2:2,3:2,4:4,5:4,6:4,7:1,10:8,11:8,12:8}
def offset_for_context(raw):
    if type(raw) is not bytes or not 24<=len(raw)<=MAX or raw[:4]!=b"GGUF":raise ValueError("BAD_GGUF")
    p=4
    def take(n):
        nonlocal p
        if n<0 or p+n>len(raw):raise ValueError("METADATA_BOUNDS")
        p+=n
        return raw[p-n:p]
    def u32():return struct.unpack("<I",take(4))[0]
    def u64():return struct.unpack("<Q",take(8))[0]
    def string(decode=False):
        n=u64()
        if n>MAX:raise ValueError("STRING_LIMIT")
        b=take(n)
        return b.decode("utf-8","strict") if decode else None
    def skip(kind,depth=0):
        if depth>3:raise ValueError("ARRAY_DEPTH")
        if kind in WIDTH:take(WIDTH[kind]);return
        if kind==8:string();return
        if kind!=9:raise ValueError("UNKNOWN_VALUE")
        element,count=u32(),u64()
        if count>100000:raise ValueError("ARRAY_LIMIT")
        if element in WIDTH:take(WIDTH[element]*count);return
        if element not in (8,9):raise ValueError("BAD_ARRAY_ELEMENT")
        for _ in range(count):skip(element,depth+1)
    v,n,k=u32(),u64(),u64()
    if v!=3 or not 0<n<=4096 or not 0<k<=2048:raise ValueError("BAD_HEADER")
    seen=set();pos=None;arch=None
    for _ in range(k):
        key,kind=string(True),u32()
        if not key or key in seen or len(key)>512:raise ValueError("DUPLICATE_KEY")
        seen.add(key)
        if key=="llama.context_length":
            if kind!=4:raise ValueError("CONTEXT_TYPE")
            pos=p
            if u32()!=8192:raise ValueError("BASE_CONTEXT")
        elif key=="general.architecture":
            if kind!=8:raise ValueError("ARCHITECTURE_TYPE")
            arch=string(True)
        else:skip(kind)
    if arch!="llama" or pos is None:raise ValueError("ARCHITECTURE_OR_CONTEXT")
    return pos

def sha(path):
    h=hashlib.sha256()
    with path.open("rb") as f:
        for b in iter(lambda:f.read(1024*1024),b""):h.update(b)
    return h.hexdigest()

def make(source,dest):
    src,dst=Path(source),Path(dest)
    if not src.is_file() or src.is_symlink() or dst.exists() or dst.is_symlink() or src.resolve()==dst.resolve() or not MAX<src.stat().st_size<=125_000_000:
        raise ValueError("FILE_ADMISSION")
    if sha(src)!=SOURCE_SHA:raise ValueError("SOURCE_SHA")
    expected=hashlib.sha256()
    created=False
    try:
        with src.open("rb") as inp:
            raw=inp.read(MAX);pos=offset_for_context(raw)
            changed=raw[:pos]+struct.pack("<I",128)+raw[pos+4:]
            with dst.open("xb") as out:
                created=True
                out.write(changed);expected.update(changed)
                for b in iter(lambda:inp.read(1024*1024),b""):
                    out.write(b);expected.update(b)
        if sha(src)!=SOURCE_SHA or sha(dst)!=expected.hexdigest() or src.stat().st_size!=dst.stat().st_size:
            raise ValueError("BYTE_RELATION")
        return {"source":SOURCE_SHA,"derived":expected.hexdigest(),"context_before":8192,"context_after":128,
                "byte_offset":pos,"rewritten_field_bytes":4,"size_unchanged":True}
    except BaseException:
        if created:dst.unlink(missing_ok=True)
        raise

if __name__=="__main__":print(json.dumps(make(*sys.argv[1:]),sort_keys=True))
