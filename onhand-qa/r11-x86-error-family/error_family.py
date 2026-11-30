"""Only the admitted public synthetic test can call this classifier.
Returns bounded enums; forgets input bytes before building the typed report.
"""
import json
import re
LIMIT=8192
CONTEXT=frozenset({
    "the input length exceeds the context length",
    "the prompt is longer than the context length currently available to the model; shorten the prompt, adjust the context length in settings, or use a model with a longer context length",
    "input after truncation exceeds maximum context length",
    "input exceeds maximum context length and cannot be truncated further",
})
CONTEXT_RANGE=(
    re.compile(r"the request exceeds the available context size\. try increasing it(?:\.|,|;).*\Z"),
    re.compile(r"the request exceeds the available context size\.?\Z"),
)
INVALID_BIND=frozenset({"missing request body","top_logprobs must be between 0 and 20"})
FORMAT_CODES=frozenset({"invalid_request_error","invalid_argument_error","context_length_exceeded",
                        "server_error","not_supported_error"})

def classify_400(status, content_type, peek):
    result={"shape":"NOT_READ","family":"NOT_APPLICABLE","code":"NONE"}
    if type(status) is not int or status!=400:return result
    if not isinstance(content_type,str) or content_type.split(";",1)[0].strip().lower()!="application/json":
        return {"shape":"NON_JSON","family":"UNKNOWN","code":"NONE"}
    data=peek(LIMIT+1)
    if not isinstance(data,bytes) or len(data)>LIMIT:
        return {"shape":"OVERSIZE","family":"UNKNOWN","code":"NONE"}
    try:
        doc=json.loads(data.decode("utf-8","strict"))
    except (UnicodeError,ValueError):
        return {"shape":"MALFORMED","family":"UNKNOWN","code":"NONE"}
    if not isinstance(doc,dict) or "error" not in doc:
        return {"shape":"MISSING_ERROR","family":"UNKNOWN","code":"NONE"}
    err=doc["error"]
    if type(err) is str:
        shape,msg,code="STRING",err,"NONE"
    elif type(err) is dict and type(err.get("message")) is str:
        shape,msg="OBJECT",err["message"]
        code=err.get("code",err.get("type"))
        code=code if isinstance(code,str) and code in FORMAT_CODES else "NONE"
    else:
        return {"shape":"UNSUPPORTED_ERROR","family":"UNKNOWN","code":"NONE"}
    if len(msg)>4096:return {"shape":shape,"family":"UNKNOWN","code":code}
    msg=msg.strip().lower()
    if msg in CONTEXT or code=="context_length_exceeded" or any(p.fullmatch(msg) for p in CONTEXT_RANGE):
        family="CONTEXT_LIMIT_FAMILY"
    elif msg in INVALID_BIND:
        family="REQUEST_VALIDATION_FAMILY"
    else:
        family="UNKNOWN"
    # Codes may indicate a cause family; they do not attest the producing function.
    return {"shape":shape,"family":family,"code":code}
