"""Explicit x86_64 test-only native substitution preserving signed parent's app bytes."""
import argparse,json,sys
from pathlib import Path
import isolate_x86_probe as verified

APP="ed72d516e084fad435ccc229c21024b8107586ba"
ARM="ef16a655adac0d7af148475ee886d8b1502a42f6a0f8ac03943a115023b1eded"
FINGERPRINT="ce405f822798abd601055844f9b4fb56eab879f64ab201ff214d654db03e0541"
PAYLOAD=("libollama.so","libllama-server.so","libdeviceprobe.so")
SCOPE="Synthetic offline Android download UI, no model/runtime/registry or release"
def check_contract():
 assert tuple(verified.PAYLOAD)==("libollama.so","libllama-server.so","libc++_shared.so","libdeviceprobe.so")
 verified.PAYLOAD=PAYLOAD
def main():
 p=argparse.ArgumentParser()
 p.add_argument("mode",choices=("insert","verify"))
 for n in ("arm","candidate","native"):p.add_argument(n,type=Path)
 a=p.parse_args()
 check_contract()
 if a.mode=="insert":
  verified.insert(a.arm,ARM,a.native,a.candidate)
 else:
  c=verified.verify(a.arm,ARM,a.candidate,a.native)
  assert c["non_native_entries_identical"]>0
  assert set(c["native_digest"])=={'lib/x86_64/'+x for x in PAYLOAD}
  c['app_parent']=APP;c['scope']=SCOPE;c['exclusions']=['real Ollama','weights','actual registry','all inference','voice','GPU/RPC','ARM runtime','release','real device']
  print(json.dumps(c,sort_keys=True))
if __name__=="__main__":main()
