"""Explicit x86_64 test-only native substitution preserving signed parent's app bytes."""
import argparse,json,sys
from pathlib import Path
import isolate_x86_probe as verified

APP="a528b1cd0bd85f876552d348db8f55be0fd21252"
ARM="922b91feee9cad1375ab4abb66e337ca03951d595bc6ed4aa22a3af589ace379"
FINGERPRINT="237592df6315248279338ab440465549fc11f743cd5144aa424432276d9d1b69"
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
