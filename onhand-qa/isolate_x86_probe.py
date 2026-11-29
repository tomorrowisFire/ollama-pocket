"""Build an emulator-only APK candidate from exact app code/resources and native x86 engine.
Do not install or upload the resulting APK outside a disposable offline emulator.
The original signed APK and official branch remain unchanged. CPU path only.
"""
import argparse, collections, hashlib, json, re, stat, subprocess, zipfile
from pathlib import Path

PAYLOAD = ("libollama.so","libllama-server.so","libc++_shared.so","libdeviceprobe.so")
PACKAGE = "io.github.tomorrowisfire.aiinpocket"
SIG = re.compile(r"^META-INF/([^/]+\.(?:SF|RSA|DSA|EC)|MANIFEST\.MF)$",re.I)

def need(ok,msg):
    if not ok:raise ValueError(msg)

def sha(p):
    with p.open("rb") as f:return hashlib.file_digest(f,"sha256").hexdigest()

def usable_member(i):
    p=Path(i.filename)
    return not p.is_absolute() and not any(part in (".","..") for part in p.parts) and '\\' not in i.filename and not stat.S_ISLNK(i.external_attr>>16)

def keep(name):
    return not (name.startswith("lib/") or SIG.fullmatch(name))

def initial_verify(apk,required):
    need(re.fullmatch(r"[a-f0-9]{64}",required) and sha(apk)==required,"exact signed parent digests differ")

def insert(parent,parent_hash,native,unsigned):
    initial_verify(parent,parent_hash)
    plan={}
    for fname in PAYLOAD:
        p=native/fname
        need(p.is_file() and not p.is_symlink() and 3000<=p.stat().st_size<=110*1024*1024,"required native payload absent")
        elf=subprocess.run(["readelf","-hW",str(p)],capture_output=True,text=True,timeout=15,check=True).stdout
        need("Advanced Micro Devices X86-64" in elf and "ELF64" in elf,"non-x86 probe payload")
        plan["lib/x86_64/"+fname]=p
    with zipfile.ZipFile(parent) as src:
        names=[i.filename for i in src.infolist()]
        need(len(names)==len(set(names)) and all(usable_member(i) for i in src.infolist()),"ambiguous APK membership")
        need(src.testzip() is None and "AndroidManifest.xml" in names and "classes.dex" in names,"parent APK checksum/layout")
        old_abis={name.split('/')[1] for name in names if name.startswith("lib/") and name.endswith(".so")}
        need(old_abis=={"arm64-v8a"},"parent not exact ARM-only layout")
        with zipfile.ZipFile(unsigned,"x",compression=zipfile.ZIP_DEFLATED,compresslevel=3) as dst:
            for i in src.infolist():
                if keep(i.filename):
                    with src.open(i) as fi,dst.open(i,"w") as fo:
                        while block:=fi.read(256*1024):fo.write(block)
            for name,p in plan.items():dst.write(p,name)
    return plan

def digests(zip_path):
    with zipfile.ZipFile(zip_path) as z:
        infos=z.infolist()
        need(len(infos)==len({i.filename for i in infos}) and z.testzip() is None,"APK members/CRC invalid")
        result={}
        for i in infos:
            if i.is_dir():continue
            with z.open(i) as s:result[i.filename]=hashlib.file_digest(s,"sha256").hexdigest()
        return result

def verify(parent,parent_hash,signed,fixture_dir):
    initial_verify(parent,parent_hash)
    old=digests(parent);new=digests(signed)
    keys=set(new)
    keepers={n for n in old if keep(n)}
    expect={f"lib/x86_64/{n}":sha(fixture_dir/n) for n in PAYLOAD}
    need(keepers=={n for n in keys if keep(n)} and all(old[k]==new[k] for k in keepers),"content/resource drift")
    need(expect=={n:new[n] for n in keys if n.startswith("lib/")},"native closure or extra ABI drift")
    return {"source_apk":parent_hash,"cpu_only_x86_probe":sha(signed),"non_native_entries_identical":len(keepers),
            "native_digest":expect,"exclusions":["voice","GPU/RPC","ARM","release","real device"],
            "scope":"isolated debug test derivative; APK is not distribution artifact"}

def main():
    p=argparse.ArgumentParser()
    p.add_argument("mode",choices=("insert","verify"))
    p.add_argument("parent",type=Path)
    p.add_argument("parent_sha256")
    p.add_argument("artifact",type=Path)
    p.add_argument("native",type=Path)
    a=p.parse_args()
    if a.mode=="insert":insert(a.parent,a.parent_sha256,a.native,a.artifact)
    else:print(json.dumps(verify(a.parent,a.parent_sha256,a.artifact,a.native),indent=2))
if __name__=="__main__":main()
