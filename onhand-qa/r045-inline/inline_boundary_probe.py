"""Regression for candidate-owned inline attachment status in an isolated Android guest."""
import argparse
import json
import time
from pathlib import Path
import boundary_probe as base
import onhand_qa_session as qa
import onhand_virtual_eval as q
from plain_limit_fixture import write


def inline_status(nodes):
    matches = [n for n in base.own(nodes)
               if n.get("class") == "android.widget.TextView"
               and n.get("text") == base.TOO_LARGE]
    return len(matches) == 1


def regression(out):
    evidence = {"status": "BLOCKED", "steps": []}
    check = "offline"
    S = base.S

    def seen(test, label, tries=10):
        nodes, _ = qa.wait_ui(S, test, tries=tries)
        base.need(nodes is not None, label)
        return nodes

    def home(n, draft=None):
        return qa.own_text(n, "Normal chat") and qa.only_control(n, "Attach file") and qa.composer(n, draft)

    def pick(nodes, name):
        base.offline()
        qa.tap(S, qa.only_control(nodes, "Attach file"))
        dlg = seen(lambda z: qa.own_text(z, "Text / Office / PDF text") and
                   (qa.only_control(z, "OK") or qa.only_control(z, "Ok")), "attachment_dialog_missing")
        qa.tap(S, qa.only_control(dlg, "OK") or qa.only_control(dlg, "Ok"))
        ok, _ = qa.local_picker_file(S, name)
        base.need(ok, "synthetic_picker_missing")

    try:
        base.offline()
        folder = out / "synthetic"
        cases = write(folder)
        evidence["fixtures"] = cases
        for record in cases:
            name = record["name"]
            guest = "/sdcard/Download/" + name
            q.adb("-s", S, "push", str(folder / name), guest, timeout=30)
            base.need(base.shell("sha256sum", guest).split()[:1] == [record["sha256"]], "guest_hash_mismatch")
        check = "compose"
        nodes = seen(lambda z: home(z) or qa.own_text(z, "Test advertisement"), "startup_missing")
        qa.close_known_startup_dialog(S, nodes)
        nodes = seen(home, "compose_missing")
        qa.tap(S, qa.composer(nodes))
        base.shell("input", "text", base.DRAFT)
        nodes = seen(lambda z: home(z, base.DRAFT) and not inline_status(z), "initial_draft_or_status_mismatch")
        evidence["steps"].append("Clean ordinary composer and exact independent draft observed.")
        check = "over_limit_inline"
        pick(nodes, cases[1]["name"])
        current = lambda z: home(z, base.DRAFT) and inline_status(z) and not base.exact_preview(z)
        seen(current, "inline_rejection_not_observed")
        time.sleep(5)
        nodes = seen(current, "inline_rejection_not_persistent")
        evidence["steps"].append("1048577-byte TXT rejected with app-owned text still visible five seconds later and original draft unchanged.")
        check = "valid_followup"
        pick(nodes, cases[0]["name"])
        preview = seen(base.exact_preview, "at_limit_preview_missing")
        base.need(base.read_only(preview), "preview_not_read_only")
        close = qa.only_control(preview, "Close") or qa.only_control(preview, "CLOSE")
        base.need(close is not None, "preview_close_missing")
        qa.tap(S, close)
        seen(lambda z: home(z, base.DRAFT) and not inline_status(z), "status_or_draft_failed_to_reset")
        evidence["steps"].append("1048576-byte TXT opens read-only; after close the stale error is gone and original draft remains.")
        base.offline()
        evidence["status"] = "PASS"
    except Exception as error:
        evidence["status"] = "PARTIAL" if evidence["steps"] else "BLOCKED"
        evidence["last_stage"] = check
        evidence["reason"] = type(error).__name__
        if isinstance(error, ValueError) and str(error).replace("_", "").isalnum() and len(str(error)) < 96:
            evidence["reason"] = str(error)
    return evidence


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("target", type=Path)
    p.add_argument("apk_dir", type=Path)
    p.add_argument("out", type=Path)
    args = p.parse_args()
    target = qa.read_target(args.target)
    base.need((target["commit"], target["apk_sha256"]) != base.CASES, "requires_distinct_inline_candidate")
    args.out.mkdir(exist_ok=False, parents=True)
    smoke = args.out / "smoke"
    smoke.mkdir()
    config = argparse.Namespace(commit=target["commit"], apk_sha256=target["apk_sha256"],
                                apk=args.apk_dir / target["apk_name"], out=smoke,
                                execute_smoke=True, disposable_offline=True)
    if q.smoke(config) != 0:
        raise SystemExit(1)
    result = json.loads((smoke / "smoke.json").read_text())
    base.need(result.get("checks", {}).get("installed_apk_sha256") == target["apk_sha256"], "signed_installation_not_exact")
    result = regression(args.out)
    q.write_json(args.out / "plain-inline-limit.json", {**qa.bind(target), **result})
    raise SystemExit(result["status"] != "PASS")
