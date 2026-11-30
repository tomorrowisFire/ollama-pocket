"""Gate for r09 lab lanes. Does not provision, start, or change a runner."""
import hashlib
import json
import os
import re
import subprocess
from forward_adapter import lane, must, rebind

PAYLOAD_DIGEST="93c588a6a18d567e97046b7e64cd5b37404e792bc9b6cbd629fc110505ff2e32"
TWO_CORES=2
BOOT=re.compile(r"[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}\Z")
NATIVE=frozenset("lib/x86_64/"+x for x in ("libollama.so","libllama-server.so","libc++_shared.so","libdeviceprobe.so"))
PARENT="8379eee6723badb79f6d583d6fba4e18a31ec63e"
ARM="9bd78cd9d8bdd60c2f7407664ed876f3fa01730ff0326ac28f51e8be48c65da7"
TOY="047bf46455a544931cff6fef14d7910154c56afbc23ab1c5e56a72e69912c04b"

def payload(classpath):
    data=subprocess.run(["java","-cp",classpath,"com.ollamapocket.app.R09Payload"],
                        check=True,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,timeout=8).stdout
    must(0<len(data)<4096,"JVM_OUTPUT")
    return payload_guard(json.loads(data))

def payload_guard(data):
    must(isinstance(data,list) and len(data)==2,"JVM_FORMAT")
    # Shape checked before the one deliberate host-to-lab thread normalization.
    rebind(*data,"imported-1234567890123",TWO_CORES)
    for obj in data:
        obj["options"]["num_thread"]=TWO_CORES
    safe=json.dumps(data,sort_keys=True,separators=(",",":"),ensure_ascii=True).encode("ascii")
    must(hashlib.sha256(safe).hexdigest()==PAYLOAD_DIGEST,"FIXTURE_REQUEST_DIGEST")
    return data

def verify_identity(closure, smoke_checks, apk_sha256, model_sha256):
    def hashish(s):
        return isinstance(s,str) and re.fullmatch(r"[a-f0-9]{64}",s)
    same=closure.get("non_native_entries_identical")
    native=closure.get("native_digest",{})
    must(closure.get("source_apk")==ARM and type(same) is int and same==753,"APK_PARENT")
    must(closure.get("cpu_only_x86_probe")==apk_sha256 and hashish(apk_sha256) and apk_sha256!=ARM,
         "APK_DERIVATIVE")
    must(set(native)==NATIVE and all(map(hashish,native.values())),"APK_NATIVE")
    must(smoke_checks.get("installed_apk_sha256")==apk_sha256 and smoke_checks.get("apk_abis")==["x86_64"],
         "APK_INSTALLED")
    must(model_sha256==TOY,"TOY_HASH")

def installed_x86_serve_path(package_dump, package):
    """Resolve the admitted package's canonical x86 extracted runner filename."""
    candidates=set()
    for base in re.findall(r"(?m)^\s*(?:nativeLibraryDir|legacyNativeLibraryDir)=(/data/app/[-+~=_A-Za-z0-9/.]+)\s*$",package_dump):
        parts=base.split("/")
        if ".." in parts or not any(seg.startswith(package+"-") for seg in parts):
            continue
        if base.endswith("/lib"):
            base+="/x86_64"
        if base.endswith("/lib/x86_64"):
            candidates.add(base+"/libollama.so")
    must(len(candidates)==1,"OWNED_NATIVE_PATH")
    return next(iter(candidates))

def select_owned_child(rows, parent, runner, read_cmdline, wide_rows):
    candidates=set()
    for line in rows.splitlines():
        fields=line.split()
        if len(fields)==2 and fields[1]==parent and re.fullmatch(r"[1-9][0-9]{0,7}",fields[0]):
            candidates.add(fields[0])
    must(0<len(candidates)<=16,"OWNED_CHILD_ENUM")
    expected=(runner+"\0serve\0").encode("ascii")
    observed=set()
    for pid in sorted(candidates):
        try:
            if read_cmdline(pid)==expected:
                observed.add(pid)
        except (OSError,subprocess.SubprocessError):
            pass
    try:
        for line in wide_rows().splitlines():
            fields=line.strip().split(None,2)
            if (len(fields)==3 and fields[0] in candidates and fields[1]==parent
                and fields[2]==runner+" serve"):
                observed.add(fields[0])
    except (OSError,subprocess.SubprocessError): pass
    must(len(observed)==1,"OWNED_CHILD_EXACT_ARGV")
    return next(iter(observed))

def owned_fingerprint(adb, serial, package, model_ok):
    """Read only in a wiped offline test guest. No raw witnesses returned in reports."""
    def shell(*cmd):
        return adb("-s",serial,"shell",*cmd,timeout=7).strip()
    must(shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.product.cpu.abi")=="x86_64"
         and shell("getprop","ro.build.version.sdk")=="35","ANDROID_GUEST")
    must([shell("settings","get","global",key) for key in ("airplane_mode_on","wifi_on","mobile_data")]==["1","0","0"],
         "OFFLINE")
    boot=shell("cat","/proc/sys/kernel/random/boot_id")
    must(BOOT.fullmatch(boot),"BOOT_ID")
    package_pid=shell("pidof",package)
    must(re.fullmatch(r"[1-9][0-9]{0,7}",package_pid),"OWNED_APP_PID")
    raw=shell("dumpsys","activity","services",package)
    must(package in raw and "OllamaForegroundService" in raw and model_ok(),"OWNED_SERVICE")
    runner=installed_x86_serve_path(shell("dumpsys","package",package),package)
    # Keep the same app PPID requirement, but don't depend on shell output width.
    # /proc lookup runs only as the admitted debug APK's own UID. If denied,
    # the wide listing must independently match full package path and argv.
    child=select_owned_child(shell("ps","-A","-o","PID,PPID"),package_pid,runner,
              lambda pid:adb("-s",serial,"shell","run-as",package,"cat",
                             "/proc/"+pid+"/cmdline",binary=True,timeout=7),
              lambda:shell("ps","-A","-w","-o","PID,PPID,ARGS"))
    return boot, (package_pid,child)

def attested_lane(adb,serial,package,kind,classpath,tag,closure,smoke_checks,apk_sha256,model_sha256,model_ok):
    verify_identity(closure,smoke_checks,apk_sha256,model_sha256)
    first,retry=payload(classpath)
    return lane(adb,serial,kind,first,retry,tag,TWO_CORES,
                lambda:owned_fingerprint(adb,serial,package,model_ok))
