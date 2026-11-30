"""One narrow proof from an existing owned PID-filtered adapter, never raw output."""
import re
ROWS=re.compile(r"^attempt=2 RECEIVED_HEADERS HTTP_4 FRAME_NONE IO CODE_(4[0-9]{2}) REASON_(NONE|EMPTY_BODY|MODEL_REQUIRED|MODEL_NOT_FOUND|LOCAL_MODEL_REQUIRED|FEATURE_UNSUPPORTED|CONTEXT_LIMIT|BAD_JSON|OPTION_RANGE|CANCELLED|OTHER)$")
BEGIN={'--------- beginning of main','--------- beginning of system','--------- beginning of crash'}
def extract(raw):
    if not isinstance(raw,str) or len(raw)>4096:return None
    lines=[x for x in raw.splitlines() if x.strip() and x not in BEGIN]
    if len(lines)!=1:return None
    m=ROWS.fullmatch(lines[0])
    if not m:return None
    code,why=int(m[1]),m[2]
    if (why=='MODEL_NOT_FOUND' and code!=404) or (why=='CANCELLED' and code!=499):return None
    return {'stage':'RECEIVED_HEADERS','http_family':4,'accepted_frame_bucket':'NONE','exception_category':'IO','http_code':code,'server_reason':why}
