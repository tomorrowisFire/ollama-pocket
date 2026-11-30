"""Read-only TalkBack eligibility parser for a disposable Android QA guest.

Package eligibility is not accessible focus or speech evidence. This module
never invokes ADB or alters settings; caller must first identify its fresh guest.
"""
import re
from dataclasses import dataclass

STOCK = "com.google.android.marvin.talkback"
SYSTEM_PREFIXES = ("/system/", "/product/", "/system_ext/")

@dataclass(frozen=True)
class Eligibility:
    status: str
    component: str | None = None


def check(*, system_listing, installed_paths, services, settings_value, offline):
    if offline is not True:
        return Eligibility("NOT_RUN_OFFLINE_NOT_VERIFIED")
    sources = [line.removeprefix("package:").strip() for line in installed_paths.splitlines()
               if line.startswith("package:")]
    declared = system_listing.strip().splitlines()
    if (len(sources) < 1 or len(sources) > 25 or not all(
        re.fullmatch(r"/[A-Za-z0-9._/+~-]+\.apk", s) and ".." not in s.split("/")
        and s.startswith(SYSTEM_PREFIXES) for s in sources
    ) or f"package:{STOCK}" not in declared):
        return Eligibility("NOT_RUN_STOCK_SYSTEM_APK_NOT_VERIFIED")
    service_re = re.compile(rf"(?m)^[ \t]*({re.escape(STOCK)}/(?:\.|[A-Za-z])[\w.$]*TalkBackService)[ \t]*$")
    matches = sorted(set(service_re.findall(services)))
    if len(matches) != 1:
        return Eligibility("NOT_RUN_SERVICE_NOT_UNIQUE")
    # Never overwrite a preconfigured accessibility service stack.
    if settings_value.strip() not in ("", "null"):
        return Eligibility("NOT_RUN_PREEXISTING_ACCESSIBILITY_CONFIGURATION")
    return Eligibility("PREFLIGHT_ONLY", matches[0])
