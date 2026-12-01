#define _POSIX_C_SOURCE 200809L
#include <arpa/inet.h>
#include <ctype.h>
#include <errno.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <time.h>
#include <unistd.h>
#ifdef __ANDROID__
#include <sys/system_properties.h>
#endif

/* Synthetic transport fixture only; never a model registry or an installed-model witness. */
static const char expected[]="{\"model\":\"qwen3:0.6b\",\"stream\":true}";
static const char expected_reordered[]="{\"stream\":true,\"model\":\"qwen3:0.6b\"}";
static const char *frames[]={
 "{\"status\":\"pulling manifest\"}\n",
 "{\"status\":\"pulling qa-layer\",\"total\":100,\"completed\":100}\n",
 "{\"status\":\"verifying sha256 digest\"}\n",
 "{\"status\":\"writing manifest\"}\n",
 "{\"status\":\"success\"}\n"
};
/* Compile-time isolated lane: no application-supplied selection. */
#ifndef QA_INVENTORY_ARM
#define QA_INVENTORY_ARM 0
#endif
#if QA_INVENTORY_ARM < 0 || QA_INVENTORY_ARM > 3
#error invalid controlled inventory arm
#endif
static const char present_tags[]="{\"models\":[{\"name\":\"qwen3:0.6b\",\"size\":123,\"digest\":\"sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\"}]}";
static int pulled,terminal_sent,reads_after_terminal;
static int pause_ms;
static int send_all(int fd,const char *p,size_t left){
 while(left){ssize_t n=send(fd,p,left,0);if(n<=0){if(n<0&&errno==EINTR)continue;return -1;}left-=(size_t)n;p+=n;}
 return 0;
}
static int out(int fd,const char *p){return send_all(fd,p,strlen(p));}
static void wait_fixture(void){
 struct timespec p={pause_ms/1000,(pause_ms%1000)*1000000L};
 while(nanosleep(&p,&p)<0&&errno==EINTR){}
}
static void reply(int fd,int code,const char *data){
 char head[256];int n=snprintf(head,sizeof head,"HTTP/1.1 %d QA\r\nContent-Type: application/json\r\nContent-Length: %zu\r\nConnection: close\r\n\r\n",code,strlen(data));
 if(n>0&&(size_t)n<sizeof head&&send_all(fd,head,(size_t)n)==0)out(fd,data);
}
static int header_size(char *start,char *end){
 int length=-1;int host=0;
 while(start<end&&*start){
  char *stop=strstr(start,"\r\n");if(!stop||stop>end)return -1;
  *stop=0;
  if(!strncasecmp(start,"Content-Length:",15)){
   const char *p=start+15;while(*p==' '||*p=='\t')p++;
   if(length>=0||!isdigit((unsigned char)*p))return -1;
   char *tail;long l=strtol(p,&tail,10);
   if(*tail||l<0||l>512)return -1;
   length=(int)l;
  }else if(!strncasecmp(start,"Host:",5)){
   const char *p=start+5;while(*p==' '||*p=='\t')p++;
   if(host||strncmp(p,"127.0.0.1:",10))return -1;
   host=1;
  }else if(!strncasecmp(start,"Transfer-Encoding:",18))return -1;
  start=stop+2;
 }
 return host?(length<0?0:length):-1;
}
static int allowed_body(const char *p,int n){
 char canonical[128];int k=0,quoted=0;
 for(int i=0;i<n;i++){
  unsigned char c=(unsigned char)p[i];
  if(!quoted&&(c==' '||c=='\t'||c=='\n'||c=='\r'))continue;
  if(c<32||c>126||c=='\\'||k>=(int)sizeof(canonical)-1)return 0;
  if(c=='"')quoted=!quoted;
  canonical[k++]=(char)c;
 }
 canonical[k]=0;
 return !quoted&&(!strcmp(canonical,expected)||!strcmp(canonical,expected_reordered));
}
static void handle(int fd){
 struct timeval limit={3,0};setsockopt(fd,SOL_SOCKET,SO_RCVTIMEO,&limit,sizeof limit);setsockopt(fd,SOL_SOCKET,SO_SNDTIMEO,&limit,sizeof limit);
 char b[8192];size_t p=0;char *end;
 do{
  ssize_t n=recv(fd,b+p,sizeof b-1-p,0);if(n<=0)return;
  p+=(size_t)n;b[p]=0;end=strstr(b,"\r\n\r\n");
 }while(!end&&p<sizeof b-1);
 if(!end||memchr(b,0,(size_t)(end-b))){reply(fd,400,"{}");return;}
 char *first=strstr(b,"\r\n");if(!first||first>end)return;
 *first=0;
 int desired=header_size(first+2,end+2);
 if(desired<0){reply(fd,400,"{}");return;}
 const size_t offset=(size_t)(end+4-b);
 while(p<offset+(size_t)desired){
  ssize_t n=recv(fd,b+p,sizeof b-1-p,0);if(n<=0)return;p+=(size_t)n;
 }
 if(p!=offset+(size_t)desired){reply(fd,400,"{}");return;}
 if(!strcmp(b,"GET /api/version HTTP/1.1")&&desired==0){reply(fd,200,"{\"version\":\"qa-fixture-no-model\"}");return;}
 if(!strcmp(b,"GET /api/tags HTTP/1.1")&&desired==0){
  if(!terminal_sent){reply(fd,200,"{\"models\":[]}");return;}
  reads_after_terminal++;
  int ordinal=reads_after_terminal<=2?reads_after_terminal:3;
  const char *kind="empty";
  if(QA_INVENTORY_ARM==1&&ordinal>=2){kind="unavailable";reply(fd,503,"{}");}
  else if(QA_INVENTORY_ARM==2||(QA_INVENTORY_ARM!=0&&ordinal==1)){kind="present";reply(fd,200,present_tags);}
  else reply(fd,200,"{\"models\":[]}");
  fprintf(stderr,"QA_INVENTORY_AFTER %d %s\n",ordinal,kind);
  return;
 }
 if(!strcmp(b,"GET /api/ps HTTP/1.1")&&desired==0){reply(fd,200,"{\"models\":[]}");return;}
 if(strcmp(b,"POST /api/pull HTTP/1.1")||desired==0){reply(fd,404,"{}");return;}
 if(!allowed_body(b+offset,desired)){reply(fd,400,"{}");return;}
 if(pulled){fputs("QA_PULL_REPEAT_ATTEMPT\n",stderr);reply(fd,409,"{}");return;}
 pulled=1;
 if(out(fd,"HTTP/1.1 200 QA\r\nContent-Type: application/x-ndjson\r\nConnection: close\r\n\r\n")<0)return;
 for(size_t i=0;i<sizeof frames/sizeof *frames;i++){
  if(out(fd,frames[i])<0)return;
  fprintf(stderr,"QA_PULL_PHASE %zu\n",i+1);
  if(i+1==sizeof frames/sizeof *frames){
   terminal_sent=1;
   // The app begins a separate inventory GET as soon as it sees terminal.
   // Release this single-threaded fixture socket before that GET's 6 s deadline.
   return;
  }
  wait_fixture();
 }
}
int main(int argc,char **argv){
 unsigned port=11434;
#ifdef __ANDROID__
 char hardware[PROP_VALUE_MAX]={0};
 __system_property_get("ro.hardware",hardware);
 const char *bind_arg=getenv("OLLAMA_HOST");
 if(argc!=2||strcmp(argv[1],"serve")||strcmp(hardware,"ranchu")||!bind_arg||strcmp(bind_arg,"127.0.0.1:11434"))return 64;
 pause_ms=6500;
#else
 if(argc!=2||strcmp(argv[1],"--host-self-test"))return 64;
 port=0;pause_ms=15;
#endif
 signal(SIGPIPE,SIG_IGN);
 int fd=socket(AF_INET,SOCK_STREAM,0);if(fd<0)return 70;
 struct sockaddr_in address={0};address.sin_family=AF_INET;address.sin_addr.s_addr=htonl(INADDR_LOOPBACK);address.sin_port=htons((unsigned short)port);
 if(bind(fd,(struct sockaddr *)&address,sizeof address)<0||listen(fd,8)<0)return 71;
 socklen_t len=sizeof address;if(getsockname(fd,(struct sockaddr *)&address,&len)<0)return 71;
 fprintf(stderr,"QA_PULL_FIXTURE %u\n",ntohs(address.sin_port));
 while(1){
  int c=accept(fd,NULL,NULL);
  if(c<0){if(errno==EINTR)continue;return 72;}
  handle(c); close(c);
 }
}
