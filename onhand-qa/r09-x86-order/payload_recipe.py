"""Private synthetic fixture recipe independently byte-verified against the pinned Java generator."""
from android_binding import payload_guard

def approved_pair():
    base="Once upon a time.\n\nOutput must contain at least 1 Unicode characters after trimming."
    short=base+"\n\nThe previous answer was cut off. Give the shortest complete answer that meets the same task and verifier. Finish naturally before the 512-token limit; do not return a partial answer."
    return payload_guard([{
        "model":"r09-control-fixture","messages":[{"role":"user","content":prompt}],
        "stream":True,"keep_alive":"5m",
        "options":{"num_ctx":2048,"num_gpu":0,"num_thread":2,"num_predict":512},
    } for prompt in (base,short)])
