package com.ollamapocket.app;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class CodeExportRecoveryTest {
    private static int checks;
    private static void ok(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static void reject(Runnable action){
        checks++;try{action.run();}catch(IllegalArgumentException expected){return;}
        throw new AssertionError("Expected refusal");
    }
    private static final class Reviewed {
        final String original,draft;
        final CodeArtifactReview.Session session;
        final CodeArtifactReview.Attempt attempt;
        final CodeArtifactReview.Review result;
        final ArtifactFileExport payload;
        final CodeArtifactReview.Copy copy;
        Reviewed(String language,String original,String draft){
            this.original=original;this.draft=draft;
            session=new CodeArtifactReview.Session(language,original);session.edited(draft);
            attempt=session.begin();result=attempt.evaluate();
            if(!session.complete(attempt,result,draft))throw new AssertionError("Fixture review");
            payload=session.export(draft);copy=session.copyForExport(draft,payload);
        }
    }
    private static Reviewed fixture(){return new Reviewed("json","{\r\n  \"name\": \"old\"\r\n}\r\n","{\r\n  \"name\": \"😀 새 값\",\r\n  \"count\": 2\r\n}\r\n");}
    private static CodeExportRecovery.Ticket paused(CodeExportRecovery policy,Object owner,Object context,Reviewed reviewed,long now){
        var ticket=policy.arm(owner,context,reviewed.copy,now);
        ok(policy.pause(ticket,owner,context,now+1),"The explicitly armed picker gets one pause");return ticket;
    }
    private static byte[] bytes(ArtifactFileExport payload)throws Exception{
        ByteArrayOutputStream out=new ByteArrayOutputStream();payload.writeTo(out);return out.toByteArray();
    }
    private static void restoration()throws Exception{
        var reviewed=fixture();var policy=new CodeExportRecovery();Object owner=new Object(),context=new Object();
        reject(()->reviewed.session.copyForExport(reviewed.draft,ArtifactFileExport.prepare(ArtifactFileExport.Format.CODE,reviewed.draft)));
        reject(()->reviewed.session.copyForExport(reviewed.draft+" ",reviewed.payload));
        var ticket=paused(policy,owner,context,reviewed,100);
        reviewed.session.close();
        ok(!policy.canWrite(ticket,owner,context,102),"A pending picker has no write grant");
        ok(!policy.ready(ticket,owner,context,102)&&policy.take(ticket,owner,context,102)==null,"No result, no recovery");
        ok(policy.pickerResult(ticket,owner,context,false,103),"Cancel is an admitted terminal picker result");
        ok(!policy.canWrite(ticket,owner,context,104),"Cancel never authorizes a write");
        var copy=policy.take(ticket,owner,context,104);
        ok(copy!=null&&copy.original.equals(reviewed.original)&&copy.draft.equals(reviewed.draft),"CRLF, whitespace and Unicode survive exactly");
        ok(policy.take(ticket,owner,context,104)==null,"Recovery is consumed once");
        var restored=copy.restore();
        ok(restored!=reviewed.session&&!restored.canExport(),"Restore creates a new unapproved session");
        reject(()->restored.export(copy.draft));
        ok(!restored.complete(reviewed.attempt,reviewed.result,copy.draft),"Old review tokens cannot approve the new session");
        var fresh=restored.begin();ok(restored.complete(fresh,fresh.evaluate(),copy.draft),"A fresh check can approve the restored text");
        ArtifactFileExport newPayload=restored.export(copy.draft);
        ok(newPayload!=reviewed.payload&&Arrays.equals(bytes(newPayload),reviewed.draft.getBytes(StandardCharsets.UTF_8)),"New approval exports the exact restored UTF-8 copy");
        ok(!policy.canWrite(ticket,owner,context,105)&&!policy.pickerResult(ticket,owner,context,true,105),"Old picker identity cannot publish a restored copy");
        var next=paused(policy,owner,context,new Reviewed("json",copy.original,copy.draft),200);
        ok(next!=ticket&&policy.pickerResult(next,owner,context,true,202)&&policy.canWrite(next,owner,context,203),"Only a new armed picker can grant the next write");
        ok(reviewed.original.equals(copy.original),"The stored original stays unchanged");
    }
    private static void outcomes(){
        var reviewed=fixture();var policy=new CodeExportRecovery();Object owner=new Object(),context=new Object();
        var failed=paused(policy,owner,context,reviewed,10);
        ok(policy.pickerResult(failed,owner,context,true,12)&&policy.canWrite(failed,owner,context,13),"Selection authorizes one provider operation");
        ok(policy.written(failed,owner,context,false,14)&&policy.ready(failed,owner,context,15),"Provider failure permits text recovery");
        ok(!policy.canWrite(failed,owner,context,15),"A failed write cannot retry under the same receipt");
        var copy=policy.take(failed,owner,context,16);ok(copy!=null&&!copy.restore().canExport(),"Failed-save recovery also needs a fresh review");
        var success=paused(policy,owner,context,reviewed,30);
        ok(policy.pickerResult(success,owner,context,true,32)&&policy.written(success,owner,context,true,33),"Provider close success consumes the receipt");
        ok(policy.take(success,owner,context,34)==null&&!policy.written(success,owner,context,false,34),"Late failure cannot resurrect a successful export");
        var declined=paused(policy,owner,context,reviewed,50);
        ok(policy.pickerResult(declined,owner,context,false,52),"Cancel can be offered for explicit recovery");
        policy.cancel(declined);ok(policy.take(declined,owner,context,53)==null,"Declining recovery drops it");
        var launchFailure=policy.arm(owner,context,reviewed.copy,60);
        policy.cancel(launchFailure);ok(!policy.pause(launchFailure,owner,context,61),"A launch failure leaves no pause exemption");
        var outOfOrder=policy.arm(owner,context,reviewed.copy,70);
        ok(!policy.pickerResult(outOfOrder,owner,context,false,71)&&policy.take(outOfOrder,owner,context,72)==null,"A result before the picker pause is rejected");
        var earlyWrite=paused(policy,owner,context,reviewed,80);
        ok(!policy.written(earlyWrite,owner,context,false,82)&&policy.take(earlyWrite,owner,context,83)==null,"A write callback cannot invent a selection");
        var duplicate=paused(policy,owner,context,reviewed,90);
        ok(policy.pickerResult(duplicate,owner,context,false,92),"First picker cancellation is accepted");
        ok(!policy.pickerResult(duplicate,owner,context,false,93)&&policy.take(duplicate,owner,context,94)==null,"A duplicate result is refused and invalidates its slot");
    }
    private static void ownershipAndPause(){
        var reviewed=fixture();var policy=new CodeExportRecovery();Object owner=new Object(),context=new Object();
        ok(!policy.pause(null,owner,context,0),"Ordinary editor pause has no recovery exception");
        reviewed.session.close();ok(!reviewed.session.canExport(),"Ordinary background closure still revokes the editor approval");
        reject(()->reviewed.session.export(reviewed.draft));
        for(boolean selected:new boolean[]{false,true}){
            var ticket=paused(policy,owner,context,reviewed,100);
            ok(!policy.pause(ticket,owner,context,102),"A second pause ends the picker exception");
            ok(!policy.pickerResult(ticket,owner,context,selected,103)&&policy.take(ticket,owner,context,104)==null,"No recovery or write survives a second pause");
        }
        var afterCancel=paused(policy,owner,context,reviewed,200);
        ok(policy.pickerResult(afterCancel,owner,context,false,202),"Cancel ready");
        ok(!policy.pause(afterCancel,owner,context,203)&&policy.take(afterCancel,owner,context,204)==null,"Leaving the recovery offer discards it");
        var writing=paused(policy,owner,context,reviewed,300);
        ok(policy.pickerResult(writing,owner,context,true,302),"Writing ready");
        ok(!policy.pause(writing,owner,context,303)&&!policy.canWrite(writing,owner,context,304),"Further backgrounding revokes a not-yet-started write");
        for(boolean ownerLoss:new boolean[]{true,false}){
            var lost=paused(policy,owner,context,reviewed,400);
            Object suppliedOwner=ownerLoss?new Object():owner,suppliedContext=ownerLoss?context:new Object();
            ok(!policy.pickerResult(lost,suppliedOwner,suppliedContext,false,402),"Owner/context loss refuses the matching callback");
            ok(policy.take(lost,owner,context,403)==null,"Returning to old identity cannot revive lost ownership");
        }
        var old=paused(policy,owner,context,reviewed,500);
        var replacement=paused(policy,owner,context,reviewed,510);
        ok(!policy.pickerResult(old,owner,context,false,512),"A replaced receipt is stale");
        policy.cancel(old);
        ok(policy.pickerResult(replacement,owner,context,false,513)&&policy.take(replacement,owner,context,514)!=null,"Stale cancellation cannot consume the new copy");
        var foreignPolicy=new CodeExportRecovery();var foreign=paused(foreignPolicy,owner,context,reviewed,600);
        var local=paused(policy,owner,context,reviewed,600);
        ok(!policy.pickerResult(foreign,owner,context,false,602),"Foreign request identity is rejected");
        ok(policy.pickerResult(local,owner,context,false,603)&&policy.take(local,owner,context,604)!=null,"Foreign callbacks do not disturb the local receipt");
        var destroyed=paused(policy,owner,context,reviewed,700);policy.cancel(destroyed);
        ok(!policy.pickerResult(destroyed,owner,context,false,702)&&policy.take(destroyed,owner,context,703)==null,"Destroy cancellation rejects late callbacks");
    }
    private static void timeAndBounds(){
        var reviewed=fixture();var policy=new CodeExportRecovery();Object owner=new Object(),context=new Object();
        long start=1_000,deadline=start+CodeExportRecovery.MAX_AGE_MS;
        ok(CodeExportRecovery.MAX_AGE_MS==300_000,"The approved lifetime is exactly five minutes");
        var ticket=paused(policy,owner,context,reviewed,start);
        ok(policy.remaining(ticket,owner,context,start+1)==299_999,"Lifetime starts at picker arming");
        ok(policy.pickerResult(ticket,owner,context,false,deadline-2)&&policy.ready(ticket,owner,context,deadline-1),"Just-before-expiry cancellation can recover");
        ok(policy.take(ticket,owner,context,deadline)==null&&policy.remaining(ticket,owner,context,deadline)==0,"Exact deadline expires the text");
        ok(policy.take(ticket,owner,context,deadline-1)==null,"Expiry cannot be undone by a later stale clock value");
        var writing=paused(policy,owner,context,reviewed,start);
        ok(policy.pickerResult(writing,owner,context,true,start+2)&&!policy.canWrite(writing,owner,context,deadline),"Expiry is checked before a provider write");
        ok(!policy.written(writing,owner,context,false,deadline+1),"Late write failure cannot revive expired text");
        var pending=paused(policy,owner,context,reviewed,start);
        ok(!policy.pickerResult(pending,owner,context,false,deadline),"An expired picker result cannot recover");
        var rolledBack=paused(policy,owner,context,reviewed,start);
        ok(policy.remaining(rolledBack,owner,context,start-1)==0&&policy.take(rolledBack,owner,context,start+2)==null,"Clock rollback fails closed");
        reject(()->policy.arm(owner,context,reviewed.copy,-1));
        reject(()->policy.arm(null,context,reviewed.copy,1));reject(()->policy.arm(owner,null,reviewed.copy,1));
        reject(()->policy.arm(owner,context,null,1));
        var hugeTime=paused(policy,owner,context,reviewed,Long.MAX_VALUE-3);
        ok(policy.pickerResult(hugeTime,owner,context,false,Long.MAX_VALUE-1)&&policy.take(hugeTime,owner,context,Long.MAX_VALUE)!=null,"Age arithmetic has no deadline overflow");
        String maximum="😀".repeat(16_000);var bounded=new Reviewed("text",maximum,maximum);
        var maxTicket=paused(policy,owner,context,bounded,1);
        ok(policy.pickerResult(maxTicket,owner,context,false,3)&&policy.take(maxTicket,owner,context,4).draft.length()==32_000,"Maximum allowed text survives without truncation");
        reject(()->new Reviewed("text","old","x".repeat(32_001)));
        reject(()->new Reviewed("text","old","\ud800"));
        var edited=fixture();edited.session.edited(edited.draft+" ");
        reject(()->edited.session.copyForExport(edited.draft+" ",edited.payload));
    }
    public static void main(String[] args)throws Exception{
        restoration();outcomes();ownershipAndPause();timeAndBounds();
        System.out.println("PASS: "+checks+" code export recovery, fresh-approval, lifecycle and expiry assertions");
    }
}
