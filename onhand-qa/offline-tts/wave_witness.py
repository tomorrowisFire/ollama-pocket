"""Accept a bounded, non-silent synthesized WAV from a fixed guest control.

Never transcribe or retain samples. A PASS is an Android PCM file witness for
one known synthetic utterance, not actual speaker output or OnHand app use.
"""
import hashlib
import math
import wave
from pathlib import Path

LIMIT=4*1024*1024

def witness(path):
    path=Path(path)
    if not path.is_file() or not 45 <= path.stat().st_size <= LIMIT:
        raise ValueError("SIZE")
    with wave.open(str(path),"rb") as wav:
        channels, width, rate, count=(wav.getnchannels(),wav.getsampwidth(),wav.getframerate(),wav.getnframes())
        if channels!=1 or width!=2 or wav.getcomptype()!="NONE" or not 8000<=rate<=48000:
            raise ValueError("FORMAT")
        if not rate//4 <= count <= rate*12:
            raise ValueError("DURATION")
        payload=wav.readframes(count)
        if len(payload)!=count*2 or wav.readframes(1):
            raise ValueError("TRUNCATED")
    from array import array
    import sys
    samples=array("h")
    samples.frombytes(payload)
    if sys.byteorder!="little":
        samples.byteswap()
    peak=max(abs(x) for x in samples)
    mean=sum(samples)/count
    rms=math.sqrt(sum((x-mean)**2 for x in samples)/count)
    blocks=[samples[start:start+rate//20] for start in range(0,count,rate//20)]
    non_silent=sum(1 for b in blocks if len(b)>0 and max(b)-min(b)>=250)
    if peak<350 or rms<64 or non_silent<5:
        raise ValueError("SILENT_OR_DC")
    return {"duration_ms":round(count*1000/rate),"sample_rate":rate,"frames":count,
            "peak":peak,"ac_rms":round(rms,2),"active_50ms_blocks":non_silent,
            "pcm_sha256":hashlib.sha256(payload).hexdigest()}

if __name__=="__main__":
    import argparse,json
    ap=argparse.ArgumentParser()
    ap.add_argument("wav")
    args=ap.parse_args()
    try: print(json.dumps(witness(args.wav)))
    except (ValueError,wave.Error,EOFError): raise SystemExit("NOT_OBSERVED: invalid or silent control WAV")
