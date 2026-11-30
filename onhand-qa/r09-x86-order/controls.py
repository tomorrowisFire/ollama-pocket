from dataclasses import dataclass
import json

@dataclass(frozen=True)
class Observation:
    status: int
    frames: int
    terminal: str
    eval_count: int | None

def observe(status, lines):
    # A rejected response is not an inference stream. Do not read its error body.
    if type(status) is not int or not 100 <= status <= 599:
        return Observation(0, 0, "UNVERIFIED", None)
    if status != 200:
        return Observation(status, 0, "HTTP_ERROR", None)
    frames, terminal, count = 0, None, None
    try:
        for line in lines:
            if not line.strip():
                continue
            if frames >= 1024 or len(line) > 65536 or terminal is not None:
                raise ValueError
            item = json.loads(line)
            if not isinstance(item, dict) or "error" in item or type(item.get("done")) is not bool:
                raise ValueError
            frames += 1
            if item["done"]:
                value = item.get("eval_count")
                if type(value) is not int or not 0 <= value <= 512:
                    raise ValueError
                count = value
                reason = item.get("done_reason")
                if reason == "length" and count == 512:
                    terminal = "LENGTH_512"
                elif reason == "stop" and 0 < count < 512:
                    terminal = "STOP"
                else:
                    terminal = "UNVERIFIED"
        return Observation(200, frames, terminal or "UNVERIFIED", count)
    except (ValueError, TypeError, UnicodeError, OSError):
        return Observation(200, frames, "UNVERIFIED", None)

def compare(first, cold, paired):
    if first.status != 200 or first.frames < 2 or first.terminal != "LENGTH_512" or first.eval_count != 512:
        return "HOLD_FIRST_CONTROL"
    def kind(x):
        if (x.status, x.frames, x.terminal, x.eval_count) == (400, 0, "HTTP_ERROR", None):
            return "REJECTED"
        if x.status == 200 and x.frames >= 2 and x.terminal in ("STOP", "LENGTH_512"):
            return "STREAMED"
        return "UNVERIFIED"
    return {
        ("STREAMED", "REJECTED"): "REJECT_ONLY_AFTER_FIRST",
        ("REJECTED", "REJECTED"): "REJECT_WITH_OR_WITHOUT_FIRST",
        ("STREAMED", "STREAMED"): "NO_REJECTION_IN_DIRECT_CONTROL",
        ("REJECTED", "STREAMED"): "REVERSE_ASYMMETRY_HOLD",
    }.get((kind(cold), kind(paired)), "HOLD_COMPARISON")
