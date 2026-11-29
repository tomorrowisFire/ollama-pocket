package com.ollamapocket.app;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class DeepFollowUpPolicyTest {
    static int checks;
    static void ok(boolean pass){if(!pass)throw new AssertionError("check "+checks);checks++;}
    static void reject(Runnable r){try{r.run();throw new AssertionError("Unsafe admission");}catch(IllegalArgumentException expected){checks++;}}
    static DocumentBatchReport report(){
        List<DocumentBatchPolicy.Source> sources=new ArrayList<>();
        for(int i=1;i<=20;i++)sources.add(new DocumentBatchPolicy.Source("doc"+i+".txt",
            i==20?"2026년 재활용 실적 42톤. 한국어 中文 😀. 비고: 확인 필요.":"Source "+i+" unrelated fact.",
            DocumentBatchPolicy.Kind.TEXT,true,0,0,0));
        var plan=new DocumentBatchPolicy.Plan("compare",sources);
        AtomicInteger calls=new AtomicInteger();
        var result=DocumentBatchPolicy.analyze(plan,(prompt,chars,tokens)->{
            calls.incrementAndGet();return "UNVERIFIED_NOTE_PRIVATE_MARKER";
        },()->false,n->{});
        ok(result.status==DocumentBatchPolicy.Status.COMPLETED);
        return new DocumentBatchReport(plan,result,"fixture",null,calls.get(),1);
    }
    private static void dispatchRace(DocumentBatchReport report)throws Exception{
        var session=new DeepFollowUpPolicy.Session(report);
        var same=session.prepare("first reviewed request",0);
        var different=session.prepare("other reviewed request",0);
        var other=new DeepFollowUpPolicy.Session(report).prepare("independent session",0);
        var pool=java.util.concurrent.Executors.newFixedThreadPool(8);
        var gate=new java.util.concurrent.CountDownLatch(1);
        var wins=new AtomicInteger();
        var winner=new java.util.concurrent.atomic.AtomicReference<DeepFollowUpPolicy.Request>();
        var jobs=new ArrayList<java.util.concurrent.Future<?>>();
        try{
            for(int i=0;i<16;i++){
                final var candidate=i%2==0?same:different;
                jobs.add(pool.submit(()->{
                    gate.await();
                    if(candidate.claimDispatch()){wins.incrementAndGet();winner.set(candidate);}
                    return null;
                }));
            }
            gate.countDown();
            for(var job:jobs)job.get(5,java.util.concurrent.TimeUnit.SECONDS);
            ok(wins.get()==1&&winner.get()!=null);
            ok(!same.dispatchable()&&!different.dispatchable());
            ok(!same.claimDispatch()&&!different.claimDispatch());
            reject(()->session.commit(same,"must not commit while dispatch active"));
            reject(()->session.commit(different,"must not commit while dispatch active"));
            ok(other.claimDispatch());other.finishDispatch();
            var lost=winner.get()==same?different:same;
            lost.finishDispatch(); // A non-owner cannot release the active claim.
            ok(!lost.claimDispatch());
            winner.get().finishDispatch();
            ok(!winner.get().dispatchable()&&!winner.get().claimDispatch());
            ok(lost.dispatchable()&&lost.claimDispatch());
            lost.finishDispatch();
            ok(!lost.claimDispatch());
            // Failed or cancelled transport leaves the revision available for a new review.
            var fresh=session.prepare("new review after failure",0);
            ok(fresh.claimDispatch());
            var receipt=fresh.completeDispatch("new answer [D1-S1]");
            fresh.finishDispatch();
            reject(()->session.commit(fresh,"forged answer"));
            session.commitDispatched(receipt);
            ok(session.count()==1&&!fresh.claimDispatch()&&!same.claimDispatch()&&!different.claimDispatch());
        }finally{pool.shutdownNow();}
    }
    private static void terminalDelivery(DocumentBatchReport report){
        var session=new DeepFollowUpPolicy.Session(report);
        var first=session.prepare("first review",0);
        var second=session.prepare("second review",0);
        var foreign=new DeepFollowUpPolicy.Session(report);
        reject(()->first.completeDispatch("unclaimed"));
        ok(first.claimDispatch());
        reject(()->second.completeDispatch("wrong owner"));
        reject(()->first.completeDispatch(" "));
        var a=first.completeDispatch("first result [D1-S1]");
        first.finishDispatch();
        reject(()->first.completeDispatch("duplicate terminal"));
        reject(()->foreign.commitDispatched(a));
        reject(()->session.commit(second,"raw result must not replace pending receipt"));
        ok(second.claimDispatch());
        reject(()->session.commitDispatched(a));
        var b=second.completeDispatch("second result [D1-S1]");
        second.finishDispatch();
        session.discardCompletion(a);
        ok(session.commitDispatched(b).answer.equals("second result [D1-S1]")&&session.count()==1);
        reject(()->session.commitDispatched(a));reject(()->session.commitDispatched(b));
        var cancelled=session.prepare("cancelled delivery",0);
        ok(cancelled.claimDispatch());
        var c=cancelled.completeDispatch("cancelled result");
        session.discardCompletion(c);
        reject(()->session.commitDispatched(c));reject(()->session.commit(cancelled,"raw retry"));
        var failed=session.prepare("failed request",0);
        ok(failed.claimDispatch());failed.finishDispatch();
        reject(()->failed.completeDispatch("late result"));
        reject(()->session.commit(failed,"raw failed answer"));
        var retry=session.prepare("new review",0);
        ok(retry.claimDispatch());
        var d=retry.completeDispatch("new result [D1-S1]");
        retry.finishDispatch();
        ok(session.commitDispatched(d).request==retry&&session.count()==2);
        ok(session.turns().size()==2&&!session.transcript().contains("cancelled result"));
    }
    private static void snapshotRace(DocumentBatchReport report)throws Exception{
        var session=new DeepFollowUpPolicy.Session(report);
        var before=session.history();
        ok(before.count==0&&before.turns.isEmpty());
        var pool=java.util.concurrent.Executors.newSingleThreadExecutor();
        var started=new java.util.concurrent.CountDownLatch(1);
        try{
            var writer=pool.submit(()->{
                started.countDown();
                for(int i=0;i<80;i++)session.commit(session.prepare("fixed question [D1-S1]",0),"result [D1-S1]");
            });
            ok(started.await(5,java.util.concurrent.TimeUnit.SECONDS));
            for(int i=0;i<256;i++){
                var h=session.history();
                ok(h.turns.size()==Math.min(h.count,(long)DeepFollowUpPolicy.MAX_RETAINED_TURNS));
                long expected=h.count-h.turns.size()+1;
                for(var turn:h.turns)ok(turn.number==expected++);
            }
            writer.get(10,java.util.concurrent.TimeUnit.SECONDS);
            var retained=session.history();
            ok(retained.count==80&&retained.turns.size()==24&&before.count==0&&before.turns.isEmpty());
            try{retained.turns.clear();throw new AssertionError("Mutable snapshot");}
            catch(UnsupportedOperationException expected){ok(true);}
            var pending=session.prepare("pending [D1-S1]",0);
            ok(pending.claimDispatch());
            var receipt=pending.completeDispatch("uncommitted answer");
            var view=session.history();
            ok(view.count==80&&view.turns.get(23).number==80);
            session.commitDispatched(receipt);
            ok(view.count==80&&view.turns.get(23).number==80&&session.history().count==81);
        }finally{pool.shutdownNow();}
    }
    public static void main(String[] args)throws Exception{
        var report=report();dispatchRace(report);terminalDelivery(report);snapshotRace(report);var session=new DeepFollowUpPolicy.Session(report);
        var first=session.prepare("2026년 재활용 실적은?",-1);
        ok(first.evidence.get(0).id.equals("D20-S1"));
        ok(first.prompt.contains("42톤")&&!first.prompt.contains("UNVERIFIED_NOTE_PRIVATE_MARKER"));
        ok(first.evidence.size()<=4&&DocumentBatchPolicy.fits(first.prompt,DeepFollowUpPolicy.TOKENS));
        for(var e:first.evidence){
            var u=e.note.unit;
            ok(e.text.equals(report.plan.sources.get(u.source).text.substring(e.start,e.end)));
            ok(e.start>=u.start&&e.end<=u.end);
        }
        var explicit=session.prepare("Compare [D20-S1] and [D1-S1]",-1);
        ok(explicit.evidence.size()==2&&explicit.evidence.get(0).id.equals("D20-S1")&&explicit.evidence.get(1).id.equals("D1-S1"));
        ok(DocumentBatchPolicy.fits(explicit.prompt,DeepFollowUpPolicy.TOKENS));
        reject(()->session.prepare("Compare [D99-S1]",-1));
        reject(()->session.prepare("Compare [D20-S1]",0));
        reject(()->session.prepare("[D1-S1] [D2-S1] [D3-S1] [D4-S1] [D5-S1]",-1));
        ok(session.prepare("［D20-S1］",19).evidence.get(0).id.equals("D20-S1"));
        var stale=session.prepare("Other question",0);
        ok(first.dispatchable()&&stale.dispatchable());
        var t=session.commit(first,"42톤 [D20-S1], unavailable [D99-S1]");
        ok(t.citations.valid.equals(List.of("D20-S1"))&&t.citations.unknown.equals(List.of("D99-S1")));
        ok(!first.dispatchable()&&!stale.dispatchable());
        reject(()->session.commit(first,"duplicate"));reject(()->session.commit(stale,"stale"));
        var second=session.prepare("그 수치는 무엇인가?",19);
        ok(second.evidence.size()==1&&second.evidence.get(0).id.equals("D20-S1"));
        ok(second.prompt.contains("Previous unverified dialogue")&&second.prompt.contains("context only"));
        var t2=session.commit(second,"answer [D20-S1] [D1-S1]");
        ok(t2.citations.valid.equals(List.of("D20-S1"))&&t2.citations.unknown.equals(List.of("D1-S1")));
        var other=new DeepFollowUpPolicy.Session(report);
        reject(()->other.commit(second,"cross session"));
        reject(()->session.prepare("q",20));reject(()->session.prepare("q",-2));
        reject(()->session.prepare(" ",-1));reject(()->session.prepare("bad\uD800",-1));
        reject(()->session.prepare("x".repeat(301),-1));
        var valid=session.prepare("question",19);
        reject(()->session.commit(valid,"bad\u0000output"));
        ok(session.current(valid)&&valid.dispatchable()&&session.count()==2);
        for(int i=0;i<30;i++)session.commit(session.prepare("next "+i,19),"reply [D20-S1]");
        ok(session.count()==32&&session.turns().size()==24&&session.turns().get(0).number==9);
        ok(session.transcript().contains("retained 24 of 32")&&session.transcript().contains("Supplied source ranges"));
        ok(!session.transcript().contains("UNVERIFIED_NOTE_PRIVATE_MARKER"));
        var partial=new DocumentBatchPolicy.Result(DocumentBatchPolicy.Status.STOPPED,report.completed.subList(0,1),0,"");
        var partialReport=new DocumentBatchReport(report.plan,partial,"fixture","USER",1,1);
        var limited=new DeepFollowUpPolicy.Session(partialReport);
        reject(()->limited.prepare("query",19));ok(limited.prepare("query",-1).evidence.get(0).id.equals("D1-S1"));
        reject(()->limited.prepare("Explain [D20-S1]",-1));
        // The referenced fact lives far past the first 360 characters of a unit.
        var longSource=new DocumentBatchPolicy.Source("late.txt","a ".repeat(500)+" latefact 987654 "+"b ".repeat(40),
                DocumentBatchPolicy.Kind.TEXT,false,0,0,0);
        var longPlan=new DocumentBatchPolicy.Plan("lookup",List.of(longSource));
        AtomicInteger longCalls=new AtomicInteger();
        var longResult=DocumentBatchPolicy.analyze(longPlan,(prompt,chars,tokens)->{
            longCalls.incrementAndGet();return "note";
        },()->false,n->{});
        var longSession=new DeepFollowUpPolicy.Session(new DocumentBatchReport(longPlan,longResult,"fixture",null,longCalls.get(),1));
        var late=longSession.prepare("latefact",0);
        ok(late.evidence.get(0).text.contains("987654")&&late.evidence.get(0).start>500);
        longSession.commit(late,"987654 [D1-S1]");
        var targeted=longSession.prepare("Explain [D1-S1]",0);
        ok(targeted.evidence.size()==1&&targeted.evidence.get(0).start==late.evidence.get(0).start);
        var pronoun=longSession.prepare("What?",0);
        ok(pronoun.evidence.get(0).text.contains("987654")&&pronoun.evidence.get(0).start==late.evidence.get(0).start);
        var empty=new DocumentBatchPolicy.Result(DocumentBatchPolicy.Status.STOPPED,List.of(),0,"");
        reject(()->new DeepFollowUpPolicy.Session(new DocumentBatchReport(report.plan,empty,"fixture","USER",0,1)));
        System.out.println("PASS: "+checks+" source-grounded follow-up policy assertions");
    }
}
