package com.ollamapocket.app;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual request writer/parser plus ledger/history fixtures; no network connection is opened. */
public final class CloudRequestLifecycleTest {
    private static int checks;
    private static void ok(boolean value){checks++;if(!value)throw new AssertionError("check "+checks);}
    private static String event(String data){return "data: "+data+"\n\n";}
    private static final String PART=event("{\"choices\":[{\"delta\":{\"content\":\"Answer 답변\"},\"finish_reason\":null}]}");
    private static final String END=event("{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}")+
        event("{\"choices\":[],\"usage\":{\"prompt_tokens\":9,\"completion_tokens\":3}}")+event("[DONE]");
    private static final class Connection extends HttpURLConnection {
        final ByteArrayOutputStream sent=new ByteArrayOutputStream();
        final int response;final String body;final java.io.IOException transportFailure;
        int opens,closes,disconnects,responseReads;
        Connection(int response,String body)throws Exception{this(response,body,null);}
        Connection(int response,String body,java.io.IOException failure)throws Exception{
            super(new URL("https://offline.invalid"));this.response=response;this.body=body;transportFailure=failure;
        }
        public void connect(){}
        public void disconnect(){disconnects++;}
        public boolean usingProxy(){return false;}
        public int getResponseCode()throws java.io.IOException{if(transportFailure!=null)throw transportFailure;return response;}
        public String getContentType(){return "text/event-stream; charset=UTF-8";}
        public InputStream getInputStream(){responseReads++;return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));}
        public OutputStream getOutputStream(){
            opens++;
            return new OutputStream(){public void write(int b){sent.write(b);}public void close(){closes++;}};
        }
    }
    private static CloudApi.Reply send(Connection connection,List<CloudHistory.Message> messages,CloudApi.Progress progress)throws Exception{
        return CloudApi.streamReply(CloudApi.Provider.GEMINI,connection,"fixture-model",messages,progress);
    }
    public static void main(String[] args)throws Exception{
        CloudUsageLedger ledger=new CloudUsageLedger();CloudRequestLifecycle life=new CloudRequestLifecycle(ledger);
        CloudHistory history=new CloudHistory();CloudHistory.Session session=history.session("GEMINI","fixture-model");
        List<CloudHistory.Message> messages=session.request("Question 질문");
        CloudRequestLifecycle.Attempt queued=life.prepare("GEMINI",1,2);
        ok(queued!=null&&life.prepare("OTHER",1,2)==null&&!life.acceptsPartial(queued));
        Connection notSent=new Connection(200,PART+END);
        ok(life.cancel()==CloudRequestLifecycle.Cancellation.BEFORE_SEND);
        if(life.dispatch(queued))send(notSent,messages,text->{});
        ok(notSent.opens==0&&notSent.sent.size()==0&&ledger.get("GEMINI").requests==0);
        ok(ledger.allows("GEMINI",1,1,2));
        ok(!life.finish(queued,9,3)&&life.cancel()==CloudRequestLifecycle.Cancellation.NONE);

        CloudRequestLifecycle.Attempt success=life.prepare("GEMINI",1,2);
        ok(life.dispatch(success)&&!life.dispatch(success));
        AtomicInteger progress=new AtomicInteger();Connection good=new Connection(200,PART+END);
        CloudApi.Reply answer=send(good,messages,text->{if(life.acceptsPartial(success))progress.incrementAndGet();});
        ok(good.opens==1&&good.closes==1&&good.sent.size()>0&&progress.get()>0);
        ok(answer.text.equals("Answer 답변")&&answer.inputTokens==9&&answer.outputTokens==3);
        ok(life.finish(success,answer.inputTokens,answer.outputTokens));session.complete("Question 질문",answer.text);
        ok(!life.finish(success,answer.inputTokens,answer.outputTokens)&&!life.acceptsPartial(success));
        ok(ledger.get("GEMINI").requests==1&&ledger.get("GEMINI").unknown==0);
        ok(ledger.get("GEMINI").exactCost().compareTo(new java.math.BigDecimal("0.000015"))==0);
        ok(session.turns().size()==1&&session.turns().get(0).answer.equals(answer.text));

        for(int code:new int[]{401,429}){
            String scope="HTTP"+code;CloudRequestLifecycle.Attempt attempt=life.prepare(scope,1,2);
            ok(life.dispatch(attempt));Connection bad=new Connection(code,"secret provider error body");
            try{send(bad,messages,text->{});throw new AssertionError("HTTP error accepted");}
            catch(CloudApi.HttpFailure expected){ok(expected.status==code&&!expected.getMessage().contains("secret"));}
            ok(life.finish(attempt,-1,-1)&&!life.finish(attempt,-1,-1));
            ok(bad.opens==1&&ledger.get(scope).requests==1&&ledger.get(scope).unknown==1);
            ok(!ledger.allows(scope,1,1,2));
        }
        CloudRequestLifecycle.Attempt broken=life.prepare("INCOMPLETE",1,2);ok(life.dispatch(broken));
        AtomicInteger fragments=new AtomicInteger();
        try{send(new Connection(200,PART),messages,text->{if(life.acceptsPartial(broken))fragments.incrementAndGet();});throw new AssertionError("partial completed");}
        catch(CloudApi.StreamFailure expected){ok(expected.incomplete&&fragments.get()>0);}
        ok(life.finish(broken,-1,-1)&&ledger.get("INCOMPLETE").unknown==1&&session.turns().size()==1);

        CloudRequestLifecycle.Attempt canceled=life.prepare("REVIEWED_ROUTE",1,2);ok(life.dispatch(canceled));
        AtomicInteger beforeCancel=new AtomicInteger();
        CloudApi.Reply late=send(new Connection(200,PART+END),messages,text->{
            if(life.acceptsPartial(canceled))beforeCancel.incrementAndGet();
            life.cancel();
        });
        ok(beforeCancel.get()==1&&!life.acceptsPartial(canceled));
        ok(!life.finish(canceled,late.inputTokens,late.outputTokens));
        ok(ledger.get("REVIEWED_ROUTE").requests==1&&ledger.get("REVIEWED_ROUTE").unknown==1&&session.turns().size()==1);
        CloudRequestLifecycle.Attempt next=life.prepare("NEW_ROUTE",3,4);
        ok(!life.finish(canceled,9,3)&&!life.dispatch(canceled)&&life.dispatch(next));
        ok(life.cancel()==CloudRequestLifecycle.Cancellation.AFTER_DISPATCH);
        ok(life.cancel()==CloudRequestLifecycle.Cancellation.NONE&&ledger.get("NEW_ROUTE").requests==1);

        CloudRequestLifecycle.Attempt rejected=life.prepare("REJECTED_QUEUE",1,2);
        ok(!life.finish(rejected,9,3));
        ok(life.finish(rejected,-1,-1)&&ledger.get("REJECTED_QUEUE").requests==0&&!life.dispatch(rejected));
        CloudRequestLifecycle.Attempt interrupted=life.prepare("INTERRUPTED_QUEUE",1,2);
        Thread.currentThread().interrupt();
        try{ok(!life.dispatch(interrupted));}finally{Thread.interrupted();}
        ok(life.cancel()==CloudRequestLifecycle.Cancellation.BEFORE_SEND&&ledger.get("INTERRUPTED_QUEUE").requests==0);
        CloudRequestLifecycle foreign=new CloudRequestLifecycle(new CloudUsageLedger());
        CloudRequestLifecycle.Attempt owned=life.prepare("OWNED",1,2);
        ok(!foreign.dispatch(owned)&&!foreign.finish(owned,9,3)&&!foreign.acceptsPartial(owned));life.cancel();

        // Cancellation and the worker's dispatch claim cannot both classify a request as unsent.
        for(int i=0;i<24;i++){
            String scope="RACE"+i;CloudRequestLifecycle.Attempt race=life.prepare(scope,1,2);
            CountDownLatch ready=new CountDownLatch(1);AtomicInteger sent=new AtomicInteger();
            Thread worker=new Thread(()->{try{ready.await();if(life.dispatch(race))sent.incrementAndGet();}catch(InterruptedException e){Thread.currentThread().interrupt();}});
            worker.start();ready.countDown();CloudRequestLifecycle.Cancellation result=life.cancel();worker.join(2000);
            ok(!worker.isAlive());
            ok(result==CloudRequestLifecycle.Cancellation.BEFORE_SEND?sent.get()==0&&ledger.get(scope).requests==0:
                result==CloudRequestLifecycle.Cancellation.AFTER_DISPATCH&&sent.get()==1&&ledger.get(scope).unknown==1);
            ok(!life.finish(race,9,3));
        }
        // Review context changes do not reroute accounting or authorize insertion into another history.
        CloudRequestLifecycle.Attempt drift=life.prepare("GEMINI",1,2);long revision=session.revision();ok(life.dispatch(drift));
        CloudHistory.Session other=history.newSession("GEMINI","fixture-model");
        CloudApi.Reply changed=send(new Connection(200,PART+END),messages,text->{});
        ok(life.finish(drift,changed.inputTokens,changed.outputTokens));
        ok(!history.isCurrent("GEMINI","fixture-model",session,revision)&&other.turns().isEmpty()&&session.turns().size()==1);
        ok(ledger.get("GEMINI").requests==2&&ledger.get("GEMINI").unknown==0);
        System.out.println("PASS: CloudRequestLifecycleTest "+checks+" request, cancellation and accounting checks");
        if(checks!=114)throw new AssertionError("Original lifecycle coverage changed");
        failureAdviceIntegration();
        System.out.println("PASS: Cloud failure advice "+(checks-114)+" additional parser, review, stale-context and no-retry checks");
    }
    private static CloudFailureAdvice.Cause parsedFailure(Connection connection,List<CloudHistory.Message> messages)throws Exception{
        try{send(connection,messages,text->{});throw new AssertionError("Failure fixture unexpectedly succeeded");}
        catch(java.io.IOException actual){return CloudFailureAdvice.classify(actual);}
    }
    private static void failureAdviceIntegration()throws Exception{
        final String secret="sk-private-fixture-token";
        final CloudApi.Provider provider=CloudApi.Provider.GEMINI;
        final String model="fixture-model";
        java.util.EnumSet<CloudFailureAdvice.Cause> exercised=java.util.EnumSet.noneOf(CloudFailureAdvice.Cause.class);
        int[] codes={401,403,429,500,503,400,600,200,200,200,200};
        CloudFailureAdvice.Cause[] expected={CloudFailureAdvice.Cause.AUTH,CloudFailureAdvice.Cause.AUTH,CloudFailureAdvice.Cause.RATE,
            CloudFailureAdvice.Cause.PROVIDER,CloudFailureAdvice.Cause.PROVIDER,CloudFailureAdvice.Cause.OTHER,CloudFailureAdvice.Cause.OTHER,
            CloudFailureAdvice.Cause.INCOMPLETE,CloudFailureAdvice.Cause.TIMEOUT,CloudFailureAdvice.Cause.CONNECTION,CloudFailureAdvice.Cause.OTHER};
        for(int i=0;i<codes.length;i++){
            CloudHistory history=new CloudHistory();CloudHistory.Session session=history.session("GEMINI",model);
            session.draft("Failed request 원문");long revision=session.revision();
            CloudUsageLedger ledger=new CloudUsageLedger();CloudRequestLifecycle life=new CloudRequestLifecycle(ledger);
            CloudRequestLifecycle.Attempt attempt=life.prepare("GEMINI",1,2);ok(life.dispatch(attempt));
            java.io.IOException transport=i==8?new java.net.SocketTimeoutException(secret):
                i==9?new java.net.ConnectException(secret):i==10?new java.io.IOException(secret):null;
            Connection failure=new Connection(codes[i],i==7?PART:secret,transport);
            CloudFailureAdvice.Cause cause=parsedFailure(failure,session.request(session.draft()));
            ok(cause==expected[i]);exercised.add(cause);
            ok(life.finish(attempt,-1,-1)&&!life.finish(attempt,-1,-1));
            ok(failure.opens==1&&failure.closes==1&&ledger.get("GEMINI").unknown==1&&session.turns().isEmpty());
            if(codes[i]!=200)ok(failure.responseReads==0); // HTTP error bodies, potentially secret, are never read.
            CloudFailureAdvice.Session advice=new CloudFailureAdvice.Session();
            CloudFailureAdvice.Ticket ticket=advice.record(cause,provider,model,session,revision,10);
            ok(advice.available(ticket,provider,model,history,"GEMINI",10,true));
            ok(failure.opens==1&&session.draft().equals("Failed request 원문"));
            // The real UI binds this callback to prepareSend(), which reads the current edited prompt.
            session.draft("Edited current prompt 새 질문 "+i);String edited=session.draft();
            AtomicInteger settings=new AtomicInteger(),review=new AtomicInteger();
            ok(advice.perform(ticket,provider,model,history,"GEMINI",10,true,settings::incrementAndGet,()->{
                review.incrementAndGet();
                List<CloudHistory.Message> current=session.request(session.draft().trim());
                ok(current.get(current.size()-1).content.equals(edited));
                CloudRequestAdvice.Estimate budget=CloudRequestAdvice.estimate(false,current,CloudApi.OUTPUT_TOKEN_LIMIT,1,2,1,ledger.get("GEMINI"));
                ok(budget.state==CloudRequestAdvice.State.UNKNOWN_USAGE&&!budget.allows()&&!ledger.allows("GEMINI",1,1,2));
            }));
            boolean auth=cause==CloudFailureAdvice.Cause.AUTH;
            ok(settings.get()==(auth?1:0)&&review.get()==(auth?0:1));
            ok(!advice.perform(ticket,provider,model,history,"GEMINI",10,true,settings::incrementAndGet,review::incrementAndGet));
            ok(failure.opens==1&&ledger.get("GEMINI").requests==1&&ledger.get("GEMINI").unknown==1);
            ok(session.draft().equals(edited)&&session.revision()==revision&&session.turns().isEmpty());
            ok(!cause.name().contains(secret)&&CloudFailureAdvice.action(cause)==(auth?CloudFailureAdvice.Action.SETTINGS:CloudFailureAdvice.Action.REVIEW_CURRENT));
        }
        ok(exercised.size()==7);
        // These use a parser-produced reason, not manually invented HTTP classifications.
        CloudHistory origin=new CloudHistory();CloudHistory.Session initial=origin.session("GEMINI",model);
        CloudFailureAdvice.Cause reason=parsedFailure(new Connection(429,secret),initial.request("original"));
        for(String change:new String[]{"new-advice","render","pause","provider","model","history-selection","history-revision","request","inactive","scope"}){
            CloudHistory history=new CloudHistory();CloudHistory.Session session=history.session("GEMINI",model);
            CloudFailureAdvice.Session advice=new CloudFailureAdvice.Session();
            CloudFailureAdvice.Ticket ticket=advice.record(reason,provider,model,session,session.revision(),10);
            CloudApi.Provider nowProvider=provider;String nowModel=model,scope="GEMINI";long request=10;boolean active=true;
            switch(change){
                case "new-advice":advice.record(reason,provider,model,session,session.revision(),11);break;
                case "render":case "pause":advice.clear();break;
                case "provider":nowProvider=CloudApi.Provider.CLAUDE;break;
                case "model":nowModel="changed-model";break;
                case "history-selection":history.newSession("GEMINI",model);break;
                case "history-revision":session.complete("new question","new answer");break;
                case "request":request++;break;
                case "inactive":active=false;break;
                case "scope":scope="GEMINI@changed-route";break;
            }
            AtomicInteger actions=new AtomicInteger();
            ok(!advice.perform(ticket,nowProvider,nowModel,history,scope,request,active,actions::incrementAndGet,actions::incrementAndGet));
            ok(actions.get()==0);
            // A stale context cannot become actionable by switching back later.
            ok(!advice.perform(ticket,provider,model,history,"GEMINI",10,true,actions::incrementAndGet,actions::incrementAndGet));
        }
        // A permitted estimate still opens review only. It does not dispatch or reuse a failed payload.
        for(boolean overBudget:new boolean[]{false,true}){
            CloudHistory history=new CloudHistory();CloudHistory.Session session=history.session("GEMINI",model);session.draft("current prompt");
            CloudUsageLedger ledger=new CloudUsageLedger();
            if(overBudget)ledger.record("GEMINI",1_000_000,1_000_000,1,2);
            CloudFailureAdvice.Session advice=new CloudFailureAdvice.Session();
            CloudFailureAdvice.Ticket ticket=advice.record(reason,provider,model,session,session.revision(),1);
            Connection untouched=new Connection(200,PART+END);AtomicInteger reviews=new AtomicInteger();
            ok(advice.perform(ticket,provider,model,history,"GEMINI",1,true,()->{throw new AssertionError("Wrong action");},()->{
                reviews.incrementAndGet();
                var estimate=CloudRequestAdvice.estimate(false,session.request(session.draft()),CloudApi.OUTPUT_TOKEN_LIMIT,1,2,1,ledger.get("GEMINI"));
                ok(overBudget?estimate.state==CloudRequestAdvice.State.OVER_BUDGET&&!estimate.allows():estimate.allows());
            }));
            ok(reviews.get()==1&&untouched.opens==0&&untouched.sent.size()==0&&session.turns().isEmpty());
        }
        CloudUsageLedger full=new CloudUsageLedger();
        for(int i=0;i<CloudUsageLedger.MAX_SCOPES;i++)full.record("scope-"+i,1,1,1,1);
        ok(!full.canTrack("GEMINI"));
        CloudRequestLifecycle blocked=new CloudRequestLifecycle(full);ok(blocked.prepare("GEMINI",1,2)==null);
    }
}
