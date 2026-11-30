import http.client,json,re,subprocess
binary='./qa_pull_fixture'
assert subprocess.run([binary,'serve']).returncode==64
p=subprocess.Popen([binary,'--host-self-test'],stderr=subprocess.PIPE,text=True)
try:
 line=p.stderr.readline()
 port=int(re.fullmatch(r'QA_PULL_FIXTURE (\d+)\n',line)[1])
 def req(verb,path,body=None,headers=None):
  c=http.client.HTTPConnection('127.0.0.1',port,timeout=4)
  c.request(verb,path,body=body,headers=headers or {})
  r=c.getresponse()
  try:return r.status,r.read()
  finally:c.close()
 assert req('GET','/api/version')==(200,b'{"version":"qa-fixture-no-model"}')
 assert req('GET','/api/tags')==(200,b'{"models":[]}')
 assert req('GET','/api/ps')==(200,b'{"models":[]}')
 assert req('GET','/api/version',headers={'Host':'registry.invalid'})==(400,b'{}')
 assert req('POST','/api/pull','{"model":"other","stream":true}')[0]==400
 assert req('POST','/api/pull','{"model":"qwen3:0.6b","stream":true,"extra":1}')[0]==400
 assert req('POST','/api/pull','{"model":"qwen3:0.6b","stream":false}')[0]==400
 assert req('POST','/api/chat','{"model":"qwen3:0.6b","stream":true}')[0]==404
 status,flow=req('POST','/api/pull','{ "stream": true, "model": "qwen3:0.6b" }')
 assert status==200
 events=[json.loads(x) for x in flow.splitlines()]
 assert [x['status'] for x in events]==['pulling manifest','pulling qa-layer','verifying sha256 digest','writing manifest','success']
 assert events[1]=={'status':'pulling qa-layer','total':100,'completed':100}
 assert req('GET','/api/tags')==(200,b'{"models":[]}')
 assert req('POST','/api/pull','{"model":"qwen3:0.6b","stream":true}')[0]==409
 assert [p.stderr.readline().strip() for _ in range(5)]==['QA_PULL_PHASE '+str(i) for i in range(1,6)]
 print('PASS exact synthetic loopback, five NDJSON phases, no registration, one transfer, 14 checks')
finally:
 p.terminate();p.wait(timeout=5)
