import http.client,json,re,subprocess
for mode in range(4):
 p=subprocess.Popen([f'./arm{mode}','--host-self-test'],stderr=subprocess.PIPE,text=True)
 try:
  port=int(re.fullmatch(r'QA_PULL_FIXTURE (\d+)\n',p.stderr.readline())[1])
  def req(verb,path,body=None):
   c=http.client.HTTPConnection('127.0.0.1',port,timeout=4);c.request(verb,path,body);r=c.getresponse()
   try:return r.status,r.read()
   finally:c.close()
  def witness():
   code,raw=req('GET','/api/tags')
   row=json.loads(raw)
   if code==503 and row=={}:return 'unavailable'
   assert code==200
   v=row['models']
   if not v:return 'empty'
   assert len(v)==1 and v[0]['name']=='qwen3:0.6b' and type(v[0]['size']) is int and v[0]['size']>0
   assert re.fullmatch(r'sha256:[0-9a-f]{64}',v[0]['digest'])
   return 'present'
  assert witness()=='empty'
  assert req('POST','/api/chat','{}')[0]==404
  code,body=req('POST','/api/pull','{"model":"qwen3:0.6b","stream":true}')
  assert code==200 and [json.loads(x)['status'] for x in body.splitlines()][-1]=='success'
  expected=(('empty','empty'),('present','unavailable'),('present','present'),('present','empty'))[mode]
  assert tuple(witness() for _ in range(2))==expected
  assert [p.stderr.readline().strip() for _ in range(7)]==[f'QA_PULL_PHASE {i}' for i in range(1,6)]+[f'QA_INVENTORY_AFTER {i} {v}' for i,v in enumerate(expected,1)]
  print(f'R32 host arm {mode} {expected}')
 finally:p.terminate();p.wait(timeout=5)
