package com.ollamapocket.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class DeepSessionPlanBridgeTest {
    private static int checks;
    private static void check(boolean ok){if(!ok)throw new AssertionError("check "+(checks+1));checks++;}
    private interface Attempt{void run()throws Exception;}
    private static void rejects(Attempt attempt)throws Exception{
        try{attempt.run();throw new AssertionError("Expected rejection");}
        catch(IllegalArgumentException|java.io.IOException expected){checks++;}
    }
    public static void main(String[] args)throws Exception{
        var plan=new DocumentBatchPolicy.Plan("Analyze",List.of(
            new DocumentBatchPolicy.Source("자료.txt","a".repeat(1400)+" tail 😀",DocumentBatchPolicy.Kind.TEXT,false,0,0,0,2000),
            new DocumentBatchPolicy.Source("notes.pdf","PDF evidence",DocumentBatchPolicy.Kind.PDF,true,10,2,2,500)));
        check(plan.units.size()==3);
        AtomicBoolean stopped=new AtomicBoolean();AtomicInteger attempts=new AtomicInteger();
        var first=DocumentBatchPolicy.analyze(plan,(prompt,c,t)->{attempts.incrementAndGet();return "첫 note [D1-S1]";},
            stopped::get,n->{if(n==1)stopped.set(true);});
        check(first.status==DocumentBatchPolicy.Status.STOPPED&&first.notes.size()==1&&attempts.get()==1);
        var published=new DocumentBatchReport(plan,first,"model:test","USER",attempts.get(),100);
        stopped.set(false);attempts.set(0);
        var advanced=DocumentBatchPolicy.resume(plan,first,(prompt,c,t)->{attempts.incrementAndGet();return "追加 note [D2-S1]";},
            stopped::get,n->{if(n==2)stopped.set(true);});
        check(advanced.status==DocumentBatchPolicy.Status.STOPPED&&advanced.reusedNotes==1&&attempts.get()==1);
        var progress=new DocumentBatchReport(plan,advanced,"model:test","USER",attempts.get(),200);
        byte[] data=DeepSessionPlanBridge.encode(published,progress);
        var restored=DeepSessionPlanBridge.decode(data);
        check(restored.published.plan!=plan&&restored.published.plan==restored.progress.plan);
        check(restored.published.json().equals(published.json()));
        check(restored.progress.json().equals(progress.json()));
        check(restored.progress.progressJson(restored.published).equals(progress.progressJson(published)));
        check(restored.published.completed.get(0)==restored.progress.completed.get(0));
        check(restored.resumePrefix()==restored.progress.result);
        check(restored.progress.completed.get(1).unit==restored.published.plan.units.get(1));
        check(restored.published.plan.sources.get(0).text.equals(plan.sources.get(0).text));
        check(Arrays.equals(data,DeepSessionPlanBridge.encode(restored.published,restored.progress)));
        check(DocumentBatchPolicy.canResume(restored.published.plan,restored.resumePrefix()));
        attempts.set(0);
        var complete=DocumentBatchPolicy.resume(restored.published.plan,restored.resumePrefix(),
            (prompt,c,t)->{attempts.incrementAndGet();return "final [D1-S1]";},()->false,n->{});
        check(complete.status==DocumentBatchPolicy.Status.COMPLETED&&complete.reusedNotes==2);
        check(complete.notes.get(0)==restored.published.completed.get(0)&&complete.notes.get(1)==restored.progress.completed.get(1));
        var done=new DocumentBatchReport(restored.published.plan,complete,"model:test",null,attempts.get(),300);
        var doneCopy=DeepSessionPlanBridge.decode(DeepSessionPlanBridge.encode(done,null));
        check(doneCopy.progress==null&&doneCopy.published.json().equals(done.json()));
        check(!DocumentBatchPolicy.canResume(doneCopy.published.plan,doneCopy.resumePrefix()));
        var only=DeepSessionPlanBridge.decode(DeepSessionPlanBridge.encode(published,null));
        check(only.progress==null&&only.published.json().equals(published.json()));
        rejects(()->DeepSessionPlanBridge.capture(published,restored.progress));
        rejects(()->DeepSessionPlanBridge.capture(published,published));
        var snapshot=DeepSessionPlanBridge.capture(published,progress);
        List<DeepSessionPlanCodec.Unit> altered=new ArrayList<>(snapshot.units);
        // Contiguous and individually bounded but no longer the live plan's exact segmentation.
        altered.set(0,new DeepSessionPlanCodec.Unit(0,0,0,1399));
        altered.set(2,new DeepSessionPlanCodec.Unit(0,1,1399,snapshot.units.get(2).end));
        var bad=new DeepSessionPlanCodec.Snapshot(snapshot.goal,snapshot.model,snapshot.sources,altered,snapshot.published,snapshot.progress);
        DeepSessionPlanCodec.validate(bad);
        rejects(()->DeepSessionPlanBridge.restore(bad));
        var wrong=new DocumentBatchPolicy.Note(plan.units.get(1),"wrong position");
        rejects(()->DocumentBatchPolicy.restoredResult(plan,DocumentBatchPolicy.Status.STOPPED,List.of(wrong),0,"",false,0));
        var ws=new DocumentBatchPolicy.Plan("Analyze",List.of(new DocumentBatchPolicy.Source(
            "ws.txt"," ".repeat(1400)+"evidence",DocumentBatchPolicy.Kind.TEXT,false,0,0,0)));
        AtomicInteger calls=new AtomicInteger();
        var w=DocumentBatchPolicy.analyze(ws,(prompt,c,t)->{calls.incrementAndGet();return "note";},()->false,n->{});
        var wr=new DocumentBatchReport(ws,w,"model:test",null,calls.get(),50);
        check(DeepSessionPlanBridge.decode(DeepSessionPlanBridge.encode(wr,null)).published.json().equals(wr.json()));
        var restoredWhitespace=DeepSessionPlanBridge.decode(DeepSessionPlanBridge.encode(wr,null)).published;
        check(!restoredWhitespace.hasExtractedEvidence(restoredWhitespace.completed.get(0))&&
            restoredWhitespace.extracted(restoredWhitespace.completed.get(0)).equals(" ".repeat(1400)));
        System.out.println("PASS: "+checks+" deep-session plan bridge assertions");
    }
}
