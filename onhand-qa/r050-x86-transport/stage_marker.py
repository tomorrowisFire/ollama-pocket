"""Convert an app-PID-scoped filtered stdout to one enum-only marker, never full raw log."""
import re
PHASES="CREATED|WRITING_REQUEST|AWAITING_HEADERS|RECEIVED_HEADERS|WAITING_FIRST_FRAME|STREAMING_FRAMES|ACCEPTED_TERMINAL|RETURNED_TERMINAL"
FAULTS="OK|INCOMPLETE_OR_INVALID_TERMINAL|CONNECT|TIMEOUT|SOCKET_IO|INCOMPLETE_EOF|PROTOCOL|DECODER|INTERRUPTED|IO|OTHER"
ROW=re.compile(r"^attempt=2 ("+PHASES+r") HTTP_([0-5]) FRAME_(NONE|ONE|MANY) ("+FAULTS+r")$")
def extract(data):
    if not isinstance(data,str) or len(data)>4096:return None
    out=[]
    for line in data.splitlines():
        if not line.strip() or line in ('--------- beginning of main','--------- beginning of system','--------- beginning of crash'):continue
        m=ROW.fullmatch(line)
        if not m:return None
        out.append(m.groups())
    if len(out)!=1:return None
    stage,family,frames,fault=out[0];family=int(family)
    early=stage in ('CREATED','WRITING_REQUEST','AWAITING_HEADERS')
    if early!=(family==0):return None
    if ((stage in ('STREAMING_FRAMES','ACCEPTED_TERMINAL','RETURNED_TERMINAL')) != (frames!='NONE')):return None
    if stage in ('WAITING_FIRST_FRAME','STREAMING_FRAMES','ACCEPTED_TERMINAL','RETURNED_TERMINAL') and family!=2:return None
    if fault=='OK' and stage!='RETURNED_TERMINAL':return None
    return {"stage":stage,"http_family":family,"accepted_frame_bucket":frames,"exception_category":fault}
