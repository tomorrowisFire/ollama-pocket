"""Owned local QA contract; no error string or request data is returned by the witness."""
import json,re
INDICATORS={
 "the input length exceeds the context length": "KNOWN_CONTEXT_LIMIT",
 "the prompt is longer than the context length currently available to the model; shorten the prompt, adjust the context length in settings, or use a model with a longer context length":"KNOWN_CONTEXT_LIMIT",
 "model is required": "KNOWN_MISSING_MODEL",
 "top_logprobs must be between 0 and 20":"KNOWN_OPTIONS"
}
# Exact pinned llama.cpp server-context.cpp b11963 diagnostic. No partial-keyword match.
CPP_CONTEXT=re.compile(r"request \(([1-9][0-9]{0,5}) tokens\) exceeds the available context size \(([1-9][0-9]{0,5}) tokens\), try increasing it")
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
 message=value["error"]
 known=INDICATORS.get(message)
 if known is not None:return known
 tokens=CPP_CONTEXT.fullmatch(message)
 if tokens is not None and int(tokens.group(1))>=int(tokens.group(2)):
  return "KNOWN_CONTEXT_LIMIT"
 return "OTHER"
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
 exact=lambda p,c:json.dumps({"error":f"request ({p} tokens) exceeds the available context size ({c} tokens), try increasing it"}).encode()
 assert classify(400,"application/json",exact(479,128))=="KNOWN_CONTEXT_LIMIT"
 assert classify(400,"application/json",exact(128,128))=="KNOWN_CONTEXT_LIMIT"
 for raw in (exact(127,128),exact(479,0),exact("0480",128),exact(479,-128),exact(479,128).replace(b"try increasing",b"might increase")):
  assert classify(400,"application/json",raw)=="OTHER"
 assert classify(500,"application/json",exact(479,128))=="OTHER"
 print("R22b host-only contract 5 positive controls and 16 rejected aliases. Native error family not yet measured.")
if __name__=="__main__":main()
