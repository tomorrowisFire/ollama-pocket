package com.ollamapocket.app;

import java.util.*;
import java.nio.ByteBuffer;

public final class DeepSessionPayloadTest {
    private static int checks;
    private static void check(boolean ok){if(!ok)throw new AssertionError("check "+checks);checks++;}
    interface Attempt{void run()throws Exception;}
    private static void reject(Attempt a)throws Exception{
        try{a.run();throw new AssertionError("Invalid checkpoint accepted");}
        catch(IllegalArgumentException|java.io.IOException e){checks++;}
    }
    private static void string(java.io.DataOutputStream out,String value)throws Exception{
        out.writeInt(value.length());for(int i=0;i<value.length();i++)out.writeChar(value.charAt(i));
    }
    // Independently write the frozen v1 layout, including its original report digest.
    private static byte[] legacyFixture(DocumentBatchReport report)throws Exception{
        byte[] plan=DeepSessionPlanBridge.encode(report,null);
        var bytes=new java.io.ByteArrayOutputStream();
        try(var out=new java.io.DataOutputStream(bytes)){
            out.writeInt(0x4f485331);out.writeInt(plan.length);out.write(plan);
            string(out,DeepDialogueExport.reportDigest(report,true));out.writeBoolean(true);
            out.writeLong(1);out.writeInt(1);out.writeLong(1);
            string(out,"Explain [D1-S1２]");string(out,"answer [D1-S1２]");
            out.writeInt(0);out.writeInt(1);string(out,"D1-S1");out.writeInt(0);
            out.writeInt(report.plan.units.get(0).end);
        }
        return bytes.toByteArray();
    }
    private static void migration()throws Exception{
        var source=new DocumentBatchPolicy.Source("legacy.txt","fact 42",DocumentBatchPolicy.Kind.TEXT,false,0,0,0);
        var plan=new DocumentBatchPolicy.Plan("lookup",List.of(source));
        var calls=new java.util.concurrent.atomic.AtomicInteger();
        var result=DocumentBatchPolicy.analyze(plan,(p,c,t)->{calls.incrementAndGet();return "fact [D1-S1２]";},()->false,n->{});
        var report=new DocumentBatchReport(plan,result,"fixture",null,calls.get(),1);
        check(report.citations.valid.isEmpty()&&report.citations.unknown.equals(List.of("D1-S1２")));
        check(!DeepDialogueExport.reportDigest(report).equals(DeepDialogueExport.reportDigest(report,true)));
        byte[] v1=legacyFixture(report);
        var restored=DeepSessionPayload.decode(v1);
        var session=restored.dialogue;
        check(session.count()==1&&session.turns().get(0).request.legacyCitationPolicy);
        check(session.turns().get(0).citations.valid.isEmpty()&&session.turns().get(0).citations.unknown.equals(List.of("D1-S1２")));
        reject(()->session.prepare("Explain [D1-S1２]",0));
        session.commit(session.prepare("Explain [D1-S1]",0),"new [D1-S1]");
        byte[] migrated=DeepSessionPayload.encode(restored.reports.published,null,session);
        check(ByteBuffer.wrap(migrated).getInt()==0x4f485332);
        var again=DeepSessionPayload.decode(migrated);
        check(again.dialogue.count()==2&&again.dialogue.turns().get(0).request.legacyCitationPolicy&&
                !again.dialogue.turns().get(1).request.legacyCitationPolicy);
        check(again.dialogue.transcript().equals(session.transcript()));
        check(Arrays.equals(migrated,DeepSessionPayload.encode(again.reports.published,null,again.dialogue)));
        int digestOffset=8+ByteBuffer.wrap(v1,4,4).getInt()+4;
        byte[] bad=v1.clone();bad[digestOffset+1]^=1;reject(()->DeepSessionPayload.decode(bad));
        // v2 layout: plan, 64 UTF-16 digest chars, flag, count, turn count, number, policy.
        int firstPolicy=8+ByteBuffer.wrap(migrated,4,4).getInt()+4+128+1+8+4+8;
        byte[] invalidPolicy=migrated.clone();invalidPolicy[firstPolicy]=2;
        reject(()->DeepSessionPayload.decode(invalidPolicy));
        var saved=new DeepFollowUpPolicy.SavedRange("D1-S1",0,source.text.length());
        reject(()->DeepFollowUpPolicy.restore(report,2,List.of(
            new DeepFollowUpPolicy.SavedTurn(1,"Explain [D1-S1]","answer",0,List.of(saved),false),
            new DeepFollowUpPolicy.SavedTurn(2,"Explain [D1-S1]","answer",0,List.of(saved),true))));
    }
    public static void main(String[] args)throws Exception{
        migration();
        var report=DeepFollowUpPolicyTest.report();
        var session=new DeepFollowUpPolicy.Session(report);
        for(int i=0;i<30;i++)session.commit(session.prepare("Explain [D20-S1]",19),"42 [D20-S1] "+i);
        var bytes=DeepSessionPayload.encode(report,null,session);
        var restored=DeepSessionPayload.decode(bytes);
        check(restored.dialogue.count()==30&&restored.dialogue.turns().size()==24);
        check(restored.dialogue.report==restored.reports.published);
        check(DeepDialogueExport.json(session).equals(DeepDialogueExport.json(restored.dialogue)));
        check(restored.dialogue.transcript().equals(session.transcript()));
        check(restored.dialogue.turns().get(0).request.prompt.isEmpty());
        check(!restored.dialogue.current(restored.dialogue.turns().get(23).request));
        check(restored.dialogue.turns().stream().noneMatch(t->t.request.dispatchable()));
        reject(()->restored.dialogue.commit(restored.dialogue.turns().get(23).request,"stale"));
        var a=session.prepare("What?",19);var b=restored.dialogue.prepare("What?",19);
        check(a.prompt.equals(b.prompt)&&a.evidence.get(0).start==b.evidence.get(0).start);
        check(a.dispatchable()&&b.dispatchable());
        check(Arrays.equals(bytes,DeepSessionPayload.encode(restored.reports.published,null,restored.dialogue)));
        var foreign=DeepFollowUpPolicyTest.report();
        reject(()->DeepSessionPayload.encode(foreign,null,session));
        byte[] bad=bytes.clone();bad[0]^=1;reject(()->DeepSessionPayload.decode(bad));
        byte[] digest=bytes.clone();int offset=8+ByteBuffer.wrap(digest,4,4).getInt()+4;digest[offset+1]^=1;
        reject(()->DeepSessionPayload.decode(digest));
        reject(()->DeepSessionPayload.decode(Arrays.copyOf(bytes,bytes.length+1)));
        reject(()->DeepSessionPayload.decode(Arrays.copyOf(bytes,bytes.length-1)));
        check(DeepSessionPayload.decode(DeepSessionPayload.encode(report,null,null)).dialogue==null);
        var empty=new DeepFollowUpPolicy.Session(report);
        check(DeepSessionPayload.decode(DeepSessionPayload.encode(report,null,empty)).dialogue.count()==0);
        var invalid=new DeepFollowUpPolicy.SavedTurn(1,"q","answer",19,List.of(new DeepFollowUpPolicy.SavedRange("D1-S1",0,1)));
        reject(()->DeepFollowUpPolicy.restore(report,1,List.of(invalid)));
        System.out.println("PASS: "+checks+" composite private session assertions");
    }
}
