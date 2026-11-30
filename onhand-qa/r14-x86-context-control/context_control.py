"""Fail-closed classification of a matched native context experiment.

Two cold boot records for the same pinned model, native engine and payload
template. No raw requests, replies or generated text enter the receipt.
"""
PIN = "2e8040ceae7815abe0dcb3540b9995eaa1fa0d2ca9e797d0a635ae4433c68c2d"

def classify(rows):
    if type(rows) not in (tuple, list) or len(rows)!=2:
        return "HELD_PAIR"
    required={"requested","active","http","frames","prompt_tokens","cap","fixture","sha","terminal"}
    if any(type(x) is not dict or set(x)!=required for x in rows):
        return "HELD_SHAPE"
    lo,hi=rows
    nums=("requested","active","http","frames","prompt_tokens","cap")
    if any(type(x[k]) is not int for x in rows for k in nums):
        return "HELD_SHAPE"
    if any(type(x["terminal"]) is not bool or x["fixture"]!=PIN for x in rows):
        return "HELD_FIXTURE"
    sha=lo["sha"]
    if (type(sha) is not str or len(sha)!=64 or any(c not in "0123456789abcdef" for c in sha)
            or not sha.strip("0") or hi["sha"]!=sha):
        return "HELD_IDENTITY"
    if (lo["requested"],hi["requested"],lo["active"],hi["active"])!=(128,2048,128,2048):
        return "HELD_CONTEXT"
    if any(x["cap"]!=512 for x in rows):
        return "HELD_CAP"
    count=lo["prompt_tokens"]
    if hi["prompt_tokens"]!=count or not 129<=count<=2048-512:
        return "HELD_TOKEN_MARGIN"
    for x in rows:
        if x["http"]==200:
            if not 1<=x["frames"]<=1024 or not x["terminal"]:
                return "HELD_RESPONSE"
        elif not 400<=x["http"]<=599 or x["frames"]!=0 or x["terminal"]:
            return "HELD_RESPONSE"
    if lo["http"]==400 and hi["http"]==200:
        return "CONTEXT_DIFFERENTIAL"
    if (lo["http"],hi["http"])==(400,400):
        return "SAME_400"
    if (lo["http"],hi["http"])==(200,200):
        return "BOTH_ACCEPTED"
    return "OTHER_DIFFERENTIAL"
