"""Bounded typed read of the exact public fixture, not a model interpreter."""
import hashlib
from pathlib import Path
import re
import struct

PIN="2e8040ceae7815abe0dcb3540b9995eaa1fa0d2ca9e797d0a635ae4433c68c2d"
FIXED={0:"B",1:"b",2:"H",3:"h",4:"I",5:"i",6:"f",7:"B",10:"Q",11:"q",12:"d"}
MAX=8_000_000

def parse(raw):
    if type(raw) is not bytes or not 24<=len(raw)<=MAX or raw[:4]!=b"GGUF":raise ValueError("GGUF_HEADER")
    p=4
    def take(n):
        nonlocal p
        if type(n) is not int or n<0 or p+n>len(raw):raise ValueError("GGUF_BOUNDS")
        x=raw[p:p+n]
        p+=n
        return x
    def n(c):
        return struct.unpack("<"+c,take(struct.calcsize("<"+c)))[0]
    def string(read=False):
        a=n("Q")
        if a>MAX:raise ValueError("GGUF_STRING")
        data=take(a)
        return data.decode("utf-8","strict") if read else None
    def field(t,depth=0,read=False):
        if depth>4:raise ValueError("GGUF_DEPTH")
        if t in FIXED:
            x=n(FIXED[t])
            if t==7 and x not in (0,1):raise ValueError("GGUF_BOOL")
            return x if read else None
        if t==8:return string(read)
        if t!=9:raise ValueError("GGUF_TYPE")
        sub,count=n("I"),n("Q")
        if count>100_000 or sub not in {*FIXED,8,9}:raise ValueError("GGUF_ARRAY")
        if sub in FIXED and sub!=7:take(count*struct.calcsize("<"+FIXED[sub]))
        else:
            for _ in range(count):field(sub,depth+1)
        return count if read else None
    version,tensors,keys=n("I"),n("Q"),n("Q")
    if version not in (2,3) or not 0<tensors<=4096 or not 0<keys<=2048:raise ValueError("GGUF_COUNTS")
    values={};seen=set()
    for _ in range(keys):
        k,t=string(True),n("I")
        if k in seen or not k or len(k)>512:raise ValueError("GGUF_KEY")
        seen.add(k)
        take_value=k=="general.architecture" or k.endswith(".context_length") or k=="tokenizer.ggml.tokens"
        if take_value and (k=="general.architecture" and t!=8 or
                k.endswith(".context_length") and t not in (4,10) or k=="tokenizer.ggml.tokens" and t!=9):
            raise ValueError("GGUF_METADATA_TYPE")
        x=field(t,read=take_value)
        if take_value:values[k]=x
    arch=values.get("general.architecture")
    if arch!="llama":raise ValueError("GGUF_ARCH")
    ctx=values.get(arch+".context_length")
    tokens=values.get("tokenizer.ggml.tokens")
    if type(ctx) is not int or not 1<=ctx<=1_048_576:raise ValueError("GGUF_CONTEXT")
    if tokens is not None and (type(tokens) is not int or not 1<=tokens<=100_000):raise ValueError("GGUF_VOCAB")
    return {"gguf_version":version,"training_context":ctx,"vocabulary_count":tokens}

def read_pinned(path):
    p=Path(path)
    if p.name!="OnHandControl.gguf" or not p.is_file() or not MAX<p.stat().st_size<=125_000_000:
        raise ValueError("FIXTURE_FILE")
    h=hashlib.sha256()
    with p.open("rb") as f:
        raw=f.read(MAX)
        h.update(raw)
        for block in iter(lambda:f.read(1024*1024),b""):h.update(block)
    if h.hexdigest()!=PIN:raise ValueError("FIXTURE_SHA")
    result=parse(raw)
    if result["training_context"]<2048:raise ValueError("FIXTURE_CONTEXT")
    return result
