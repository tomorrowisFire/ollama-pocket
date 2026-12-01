"""Explicit x86_64 test-only native substitution preserving signed parent's app bytes."""
import argparse,json,sys
from pathlib import Path
import isolate_x86_probe as verified

APP="876643a4adaf83de2c1f39734cdb7ab22272b048"
ARM="8f1927b87205e65b05d0ef32afb5c46daadb004e167a06bf590aa8349e516188"
FINGERPRINT="98f1cbc413c1e82c534c233f166203bf27f54ff0028362a04edde1ec006572b9"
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
