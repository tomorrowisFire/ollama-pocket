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
    public static void main(String[] args)throws Exception{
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
        reject(()->restored.dialogue.commit(restored.dialogue.turns().get(23).request,"stale"));
        var a=session.prepare("What?",19);var b=restored.dialogue.prepare("What?",19);
        check(a.prompt.equals(b.prompt)&&a.evidence.get(0).start==b.evidence.get(0).start);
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
