"""Demonstrate timeout at the transition; durations accelerated 1:20, order exact."""
import http.client,re,subprocess,sys
old,new=sys.argv[1:3]
for path,result in [(old,False),(new,True)]:
 p=subprocess.Popen([path,'--host-self-test'],stderr=subprocess.PIPE,text=True)
 try:
  port=int(re.fullmatch(r'QA_PULL_FIXTURE (\d+)\n',p.stderr.readline())[1])
  c=http.client.HTTPConnection('127.0.0.1',port,timeout=5)
  c.request('POST','/api/pull','{"model":"qwen3:0.6b","stream":true}')
  r=c.getresponse()
  for i in range(5):line=r.fp.readline()
  assert line==b'{"status":"success"}\n'
  # Start inventory immediately, as the exact Android consumer does before EOF.
  g=http.client.HTTPConnection('127.0.0.1',port,timeout=.300)
  g.request('GET','/api/tags')
  try:
   rr=g.getresponse()
   actual=rr.status==200 and b'qwen3:0.6b' in rr.read()
  except TimeoutError:actual=False
  finally:g.close();c.close()
  assert actual==result,(path,actual)
  print(path,'passes client inventory deadline' if actual else 'times out before inventory')
 finally:p.terminate();p.wait(timeout=4)
