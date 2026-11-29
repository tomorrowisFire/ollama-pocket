#!/usr/bin/env python3
"""Isolated Android emulator smoke + ten-review evaluation gate.
Never substitutes virtual evidence for physical-device or release approval.
"""
import argparse
import hashlib
import json
import re
import shutil
import subprocess
import zipfile
from pathlib import Path

DOMAINS = dict(zip("ABCDEFGHIJ", (
    "chat", "documents", "coding", "automation", "cloud_api",
    "voice", "local_inference", "ui_accessibility", "locales", "privacy_recovery")))
RUBRIC = {"task": 30, "usability": 25, "reliability": 20, "performance": 15, "privacy": 10}
PACKAGE = "io.github.tomorrowisfire.aiinpocket"
LAUNCHER_CLASS = "com.ollamapocket.app.MainActivity"
LAUNCH_COMPONENT = PACKAGE + "/" + LAUNCHER_CLASS

def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()

def match(value, length):
    return isinstance(value, str) and re.fullmatch("[0-9a-f]{%d}" % length, value) is not None

def write_json(path, value):
    with path.open("x", encoding="utf-8") as f:
        json.dump(value, f, indent=2, ensure_ascii=False)
        f.write("\n")

def evidence(rows, root):
    if not isinstance(rows, list) or not 1 <= len(rows) <= 32:
        return False
    try:
        for row in rows:
            if not isinstance(row, dict) or not match(row.get("sha256"), 64):
                return False
            rel = row.get("path")
            if not isinstance(rel, str):
                return False
            p = Path(rel)
            if p.is_absolute() or ".." in p.parts:
                return False
            p = (root / p).resolve()
            if not p.is_relative_to(root) or not p.is_file() or not 0 < p.stat().st_size <= 100*1024*1024:
                return False
            if sha256(p) != row["sha256"]:
                return False
        return True
    except (OSError, ValueError, RuntimeError):
        return False

def gate(data, root):
    root = Path(root).resolve()
    blockers, totals, repeats = [], {}, {}
    result = {"status": "BLOCKED", "scores": totals, "mean": None,
              "minimum": None, "repeated_defects": repeats, "blockers": blockers,
              "scope": "Virtual review admission only; does not authenticate reviewers or certify physical or release readiness."}
    if not isinstance(data, dict) or data.get("schema") != 1:
        blockers.append("invalid schema")
        return result
    commit, apk = data.get("commit"), data.get("apk_sha256")
    if not match(commit, 40) or not match(apk, 64):
        blockers.append("invalid candidate identity")
    def bound(row):
        return isinstance(row, dict) and row.get("commit") == commit and row.get("apk_sha256") == apk
    smoke = data.get("smoke")
    if not bound(smoke) or smoke.get("status") != "PASS" or smoke.get("environment") != "ANDROID_EMULATOR" or not evidence(smoke.get("evidence"), root):
        blockers.append("actual emulator smoke evidence absent")
    reviews = data.get("reviews")
    if not isinstance(reviews, dict) or set(reviews) != set(DOMAINS):
        blockers.append("exact ten review records required")
        reviews = reviews if isinstance(reviews, dict) else {}
    session_ids, seen = set(), {}
    for rid, domain in DOMAINS.items():
        row = reviews.get(rid)
        if not bound(row) or row.get("domain") != domain:
            blockers.append("review identity: "+rid)
            continue
        defects = row.get("defects")
        if not isinstance(defects, list) or len(defects) > 100:
            blockers.append("invalid defects: "+rid)
        else:
            for defect in defects:
                if not isinstance(defect, dict):
                    blockers.append("invalid defect: "+rid)
                    continue
                key = defect.get("id")
                severity = defect.get("severity")
                if not isinstance(key, str) or not re.fullmatch(r"[A-Za-z0-9_.:-]{1,100}", key) or severity not in ("P0","P1","P2","P3") or not evidence(defect.get("evidence"), root):
                    blockers.append("unbound defect: "+rid)
                    continue
                entry = seen.setdefault(key, {"reviewers": set(), "critical": False})
                entry["reviewers"].add(rid)
                entry["critical"] |= severity in ("P0", "P1")
        sid, scores = row.get("session_id"), row.get("scores")
        if (row.get("status") != "REVIEWED" or row.get("mode") != "INDEPENDENT_AGENT"
                or row.get("environment") != "ANDROID_EMULATOR" or row.get("coverage") != "COMPLETE"
                or not isinstance(sid, str) or not sid.strip() or sid in session_ids
                or not evidence(row.get("evidence"), root)):
            blockers.append("review NOT_RUN/PARTIAL or independence unestablished: "+rid)
            continue
        session_ids.add(sid)
        if not isinstance(scores, dict) or set(scores) != set(RUBRIC) or any(type(scores[k]) is not int or not 0 <= scores[k] <= limit for k, limit in RUBRIC.items()):
            blockers.append("incomplete or invalid rubric: "+rid)
            continue
        totals[rid] = sum(scores.values())
        if totals[rid] < 90:
            blockers.append("score below 90: "+rid)
    register = data.get("defect_register")
    if not isinstance(register, dict):
        blockers.append("defect register missing")
        register = {}
    for key, entry in sorted(seen.items()):
        repeated = len(entry["reviewers"]) >= 2
        if repeated:
            repeats[key] = sorted(entry["reviewers"])
        if not (entry["critical"] or repeated):
            continue
        fix = register.get(key)
        if not bound(fix) or fix.get("status") != "RESOLVED" or fix.get("retest") != "PASS" or not evidence(fix.get("evidence"), root):
            blockers.append("unresolved critical/repeated defect: "+key)
    for key, fix in register.items():
        if not isinstance(fix, dict) or fix.get("severity") not in ("P0","P1","P2","P3"):
            blockers.append("invalid register entry: "+str(key))
        elif fix["severity"] in ("P0","P1") and (not bound(fix) or fix.get("status") != "RESOLVED" or fix.get("retest") != "PASS" or not evidence(fix.get("evidence"),root)):
            blockers.append("unresolved critical register entry: "+str(key))
    if len(totals) == len(DOMAINS):
        result["mean"] = sum(totals.values()) / len(totals)
        result["minimum"] = min(totals.values())
        if result["mean"] < 92:
            blockers.append("mean below 92")
    else:
        blockers.append("mean unavailable: missing evaluation evidence")
    if not blockers:
        result["status"] = "READY_FOR_VIRTUAL_REVIEW"
    return result

def adb(*args, binary=False, timeout=30):
    r = subprocess.run(["adb", *args], capture_output=True, timeout=timeout, check=True)
    return r.stdout if binary else r.stdout.decode("utf-8", "strict").strip()

def install_receipt(returncode, stdout, stderr):
    """Recognize adb's bounded install protocol without disclosing paths or raw stderr."""
    lines = stdout.splitlines()
    banners = {"Performing Push Install", "Performing Streamed Install",
               "Performing Incremental Install"}
    lines = [line.strip() for line in lines if line.strip()]
    reason = re.search(r"\b(INSTALL_FAILED_[A-Z0-9_]{1,70})\b", stdout + "\n" + stderr)
    ok = (returncode == 0 and bool(lines) and lines[-1] == "Success"
          and all(line in banners for line in lines[:-1]) and not stderr.strip())
    return {"status": "PASS" if ok else "BLOCKED", "exit_code": returncode,
            "banner": lines[0] if len(lines) > 1 and lines[0] in banners else None,
            "failure_code": reason.group(1) if reason else None}

def launch_receipt(stdout, stderr, code):
    flags = {
        "component_missing": r"(?:error type 3|activity class .* does not exist)",
        "intent_unresolved": r"(?:unable to resolve intent|no activity found)",
        "permission_denied": r"(?:securityexception|permission denial|permission denied)",
        "start_timeout": r"(?:status:\s*timeout|timed out)",
        "start_exception": r"(?:exception occurred|error:)",
    }
    combined = stdout + "\n" + stderr
    failure = next((key for key, pattern in flags.items()
                    if re.search(pattern, combined, re.I)), None)
    status_ok = bool(re.search(r"(?m)^Status:\s*ok\s*$", stdout))
    return {"exit_code": code, "status": "PASS" if code == 0 and status_ok and not failure else "BLOCKED",
            "diagnostic": failure or (None if code == 0 and status_ok else "unknown_launch_response")}

def launch_explicit(serial):
    # Confirmed from the same exact signed build's source manifest; still require
    # successful Activity Manager reply, live app process and foreground.
    r = subprocess.run(["adb","-s",serial,"shell","am","start","-W","-n",LAUNCH_COMPONENT],
                       capture_output=True, text=True, errors="replace", timeout=45)
    return launch_receipt(r.stdout, r.stderr, r.returncode)


def smoke(args):
    report = {"status":"BLOCKED", "commit":args.commit, "apk_sha256":args.apk_sha256,
              "environment":"ANDROID_EMULATOR", "checks":{}, "reason":None,
              "scope":"Preflight or fresh disposable offline emulator smoke only; no score or physical gate."}
    stage = "input_identity"
    try:
        if not match(args.commit,40) or not match(args.apk_sha256,64):
            raise ValueError("candidate identity invalid")
        if sha256(args.apk) != args.apk_sha256:
            raise ValueError("APK SHA-256 mismatch")
        with zipfile.ZipFile(args.apk) as z:
            abis = sorted({p.split("/")[1] for p in z.namelist() if p.startswith("lib/") and p.endswith(".so") and len(p.split("/"))>=3})
        if not abis:
            raise ValueError("no APK native ABI found")
        report["checks"]["apk_abis"] = abis
        if not shutil.which("adb"):
            raise ValueError("ADB unavailable")
        devices = [line.split()[0] for line in adb("devices").splitlines()[1:] if len(line.split())>=2 and line.split()[1]=="device"]
        if len(devices)!=1 or not re.fullmatch(r"emulator-[0-9]+",devices[0]):
            raise ValueError("exactly one disposable Android emulator required")
        serial=devices[0]
        def shell(*command):
            return adb("-s",serial,"shell",*command)
        if shell("getprop","ro.kernel.qemu")!="1" or shell("getprop","sys.boot_completed")!="1":
            raise ValueError("emulator identity or boot incomplete")
        reported=shell("getprop","ro.product.cpu.abilist").split(",")
        if not set(abis).intersection(reported):
            raise ValueError("APK ABI incompatible")
        report["checks"].update({"device_abis":reported,"api":shell("getprop","ro.build.version.sdk"),"page_size":shell("getconf","PAGE_SIZE")})
        report["status"]="PREFLIGHT_ONLY"
        if args.execute_smoke:
            report["status"]="BLOCKED"
            if not args.disposable_offline:
                raise ValueError("explicit disposable offline environment acknowledgement required")
            stage = "pre_install_offline"
            if any(shell("settings","get","global",key)!=value for key,value in (("airplane_mode_on","1"),("wifi_on","0"),("mobile_data","0"))):
                raise ValueError("offline settings not verified")
            if not shutil.which("apksigner"):
                raise ValueError("apksigner unavailable")
            stage = "apk_signature"
            subprocess.run(["apksigner","verify",str(args.apk)],capture_output=True,timeout=60,check=True)
            stage = "fresh_package_check"
            if any(line.strip()=="package:"+PACKAGE for line in shell("pm","list","packages",PACKAGE).splitlines()):
                raise ValueError("existing installation; no overwrite or uninstall permitted")
            # Bypass host-side adb install printer variants, not the Android package manager.
            # The exact input is signed and hash-pinned above; pin the staged guest bytes too.
            staged = "/data/local/tmp/onhand-qa-" + args.apk_sha256 + ".apk"
            try:
                stage = "guest_apk_push"
                adb("-s",serial,"push",str(args.apk),staged,timeout=180)
                stage = "guest_apk_sha256"
                staged_digest = shell("sha256sum",staged).split()
                if not staged_digest or staged_digest[0] != args.apk_sha256:
                    raise ValueError("guest staging APK identity not verified")
                report["checks"]["guest_staged_apk_sha256"] = staged_digest[0]
                stage = "guest_package_manager"
                install = subprocess.run(["adb","-s",serial,"shell","pm","install",staged],
                                         capture_output=True, timeout=180, check=False, text=True,
                                         encoding="utf-8", errors="replace")
                receipt = install_receipt(install.returncode, install.stdout[:16384], install.stderr[:16384])
                receipt["protocol"] = "guest_pm_install"
                report["checks"]["install"] = receipt
                if receipt["status"] != "PASS":
                    raise ValueError("fresh Android package manager installation failed: " + (receipt["failure_code"] or "unrecognized result"))
            finally:
                previous_stage = stage
                stage = "guest_staging_cleanup"
                adb("-s",serial,"shell","rm","-f",staged)
                stage = previous_stage
            stage = "installed_package_path"
            paths=shell("pm","path",PACKAGE).splitlines()
            if len(paths)!=1 or not re.fullmatch(r"package:/data/app/[A-Za-z0-9_./~=+-]+/base\.apk",paths[0]):
                raise ValueError("installed APK path unavailable or split APK")
            installed=paths[0].removeprefix("package:")
            stage = "installed_apk_sha256"
            method = "shell"
            try:
                actual=shell("sha256sum",installed).split()
            except subprocess.CalledProcessError:
                # Read only this debug app's own installed base APK as its uid, never root.
                stage = "installed_apk_sha256_debug_app"
                method = "run_as_own_debug_package"
                actual=shell("run-as",PACKAGE,"sha256sum",installed).split()
            if not actual or actual[0]!=args.apk_sha256:
                raise ValueError("installed APK identity not verified")
            report["checks"].update({"installed_apk_sha256":actual[0],"installed_digest_method":method})
            stage = "post_install_offline"
            if any(shell("settings","get","global",key)!=value for key,value in (("airplane_mode_on","1"),("wifi_on","0"),("mobile_data","0"))):
                raise ValueError("offline settings changed after installation")
            stage = "activity_manager_launch"
            launch = launch_explicit(serial)
            report["checks"]["activity_manager"] = launch
            if launch["status"] != "PASS":
                raise ValueError("Android activity manager rejected pinned launcher")
            stage = "app_process"
            if not shell("pidof",PACKAGE):
                raise ValueError("app launch not verified")
            stage = "foreground_activity"
            activities=shell("dumpsys","activity","activities")
            if not any(PACKAGE in line for line in activities.splitlines() if "mResumedActivity" in line or "topResumedActivity" in line):
                raise ValueError("app foreground not verified")
            stage = "synthetic_screen_capture"
            image=adb("-s",serial,"exec-out","screencap","-p",binary=True)
            if not image.startswith(b"\x89PNG\r\n\x1a\n") or len(image)>20*1024*1024:
                raise ValueError("invalid screenshot evidence")
            screenshot=args.out/"launch.png"
            with screenshot.open("xb") as stream:
                stream.write(image)
            report["checks"].update({"installed_apk_sha256":actual[0],"launch":"PASS","foreground":"PASS","screenshot":{"path":"launch.png","sha256":sha256(screenshot)}})
            report["status"]="PASS"
    except (OSError, ValueError, subprocess.SubprocessError, zipfile.BadZipFile) as exc:
        report["status"]="BLOCKED"
        report["failure_stage"] = stage
        if isinstance(exc,subprocess.CalledProcessError):
            report["checks"]["failed_command_exit"] = exc.returncode
            reported_error = exc.stderr or b""
            if isinstance(reported_error,bytes):
                reported_error = reported_error.decode("utf-8","replace")
            error_flags = ("Permission denied","not debuggable","No such file","does not exist","not found","No activity")
            report["checks"]["failure_diagnostic_class"] = next((key.lower() for key in error_flags if key.lower() in reported_error.lower()),"unclassified")
        report["reason"]=str(exc) if isinstance(exc,ValueError) else type(exc).__name__
    write_json(args.out/"smoke.json",report)
    print(report["status"],report["reason"] or "")
    return int(report["status"]=="BLOCKED")

def main():
    p=argparse.ArgumentParser()
    sub=p.add_subparsers(dest="command",required=True)
    s=sub.add_parser("smoke")
    for name in ("commit","apk-sha256"):
        s.add_argument("--"+name,required=True)
    s.add_argument("--apk",type=Path,required=True)
    s.add_argument("--out",type=Path,required=True)
    s.add_argument("--execute-smoke",action="store_true")
    s.add_argument("--disposable-offline",action="store_true")
    g=sub.add_parser("gate")
    g.add_argument("manifest",type=Path)
    g.add_argument("--out",type=Path,required=True)
    args=p.parse_args()
    if args.command=="smoke":
        args.out.mkdir(parents=True,exist_ok=False)
        return smoke(args)
    if args.manifest.stat().st_size>2_000_000:
        raise ValueError("manifest too large")
    result=gate(json.loads(args.manifest.read_text(encoding="utf-8")),args.manifest.parent)
    write_json(args.out,result)
    print(result["status"])
    return int(result["status"]!="READY_FOR_VIRTUAL_REVIEW")

if __name__=="__main__":
    raise SystemExit(main())
