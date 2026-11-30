"""Owned local QA contract; no error string or request data is returned by the witness."""
import json
INDICATORS={
 "the input length exceeds the context length": "KNOWN_CONTEXT_LIMIT",
 "the prompt is longer than the context length currently available to the model; shorten the prompt, adjust the context length in settings, or use a model with a longer context length":"KNOWN_CONTEXT_LIMIT",
 "model is required": "KNOWN_MISSING_MODEL",
 "top_logprobs must be between 0 and 20":"KNOWN_OPTIONS"
}
def distinct(pairs):
 out=dict(pairs)
 if len(out)!=len(pairs):raise ValueError("ambiguous object")
 return out
def classify(http,content_type,raw):
 if type(http) is not int or http!=400 or content_type.split(";",1)[0].strip().casefold()!="application/json" or type(raw) is not bytes or not 1<=len(raw)<=4096:
  return "OTHER"
 try:
  value=json.loads(raw.decode("utf-8","strict"),object_pairs_hook=distinct)
 except (UnicodeError,ValueError,RecursionError):
  return "OTHER"
 if type(value) is not dict or set(value)!={"error"} or type(value["error"]) is not str:
  return "OTHER"
 return INDICATORS.get(value["error"],"OTHER")
def main():
 ok=b'{"error":"the input length exceeds the context length"}'
 assert classify(400,"Application/JSON; charset=utf-8",ok)=="KNOWN_CONTEXT_LIMIT"
 assert classify(400,"application/json",b'{"error":"model is required"}')=="KNOWN_MISSING_MODEL"
 assert classify(400,"application/json",b'{"error":"top_logprobs must be between 0 and 20"}')=="KNOWN_OPTIONS"
 for status,ct,s in [
  (404,"application/json",ok),(200,"application/json",ok),(400,"text/plain",ok),
  (400,"application/json",ok.replace(b"exceeds",b"does not exceed")),
  (400,"application/json",ok+b'{}'),(400,"application/json",ok[:-1]+b',"error":"other"}'),
  (400,"application/json",ok[:-1]+b',"untrusted":""}'),(400,"application/json",b'{"error":null}'),
  (400,"application/json",b'{"error":"\xff"}'),(400,"application/json",b"x"*4097),
 ]:assert classify(status,ct,s)=="OTHER"
 print("R22 host-only contract 3 distinct controls and 10 rejected aliases. Native error family not yet measured.")
if __name__=="__main__":main()
