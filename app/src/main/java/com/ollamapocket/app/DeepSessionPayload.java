package com.ollamapocket.app;

import java.io.*;
import java.util.*;

/** Composite private checkpoint. Read v1; write v2 with per-turn historical citation policy.
 * No attachment binary, prompt, key, entitlement or executable pending request. */
final class DeepSessionPayload {
    private static final int MAGIC_V1=0x4f485331,MAGIC_V2=0x4f485332,MAX=DeepSessionCheckpointCipher.MAX_PLAIN_BYTES;
    private DeepSessionPayload(){}
    static final class Restored {
        final DeepSessionPlanBridge.Restored reports;
        final DeepFollowUpPolicy.Session dialogue;
        private Restored(DeepSessionPlanBridge.Restored reports,DeepFollowUpPolicy.Session dialogue){
            this.reports=reports;this.dialogue=dialogue;
        }
    }
    private static void string(DataOutputStream out,String value)throws IOException{
        out.writeInt(value.length());for(int i=0;i<value.length();i++)out.writeChar(value.charAt(i));
    }
    private static String string(DataInputStream in,int max)throws IOException{
        int n=in.readInt();if(n<0||n>max||n>in.available()/2)throw new IOException("Checkpoint string");
        char[] chars=new char[n];for(int i=0;i<n;i++)chars[i]=in.readChar();return new String(chars);
    }
    static byte[] encode(DocumentBatchReport published,DocumentBatchReport progress,
            DeepFollowUpPolicy.Session session)throws Exception{
        if(session!=null&&session.report!=published)throw new IllegalArgumentException("Foreign dialogue");
        byte[] plan=DeepSessionPlanBridge.encode(published,progress);
        try{
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try(DataOutputStream out=new DataOutputStream(bytes)){
                out.writeInt(MAGIC_V2);out.writeInt(plan.length);out.write(plan);
                string(out,DeepDialogueExport.reportDigest(published));
                out.writeBoolean(session!=null);
                if(session!=null){
                    DeepFollowUpPolicy.History history=session.history();
                    long count=history.count;List<DeepFollowUpPolicy.Turn> turns=history.turns;
                    out.writeLong(count);out.writeInt(turns.size());
                    for(DeepFollowUpPolicy.Turn t:turns){
                        out.writeLong(t.number);out.writeBoolean(t.request.legacyCitationPolicy);string(out,t.request.question);string(out,t.answer);
                        out.writeInt(t.request.source);out.writeInt(t.request.evidence.size());
                        for(DeepFollowUpPolicy.Evidence e:t.request.evidence){
                            string(out,e.id);out.writeInt(e.start);out.writeInt(e.end);
                        }
                    }
                    if(session.count()!=count)throw new IOException("Dialogue changed");
                }
            }
            byte[] data=bytes.toByteArray();
            if(data.length>MAX)throw new IOException("Checkpoint size");
            // Reject anything the exact restore path cannot reconstruct before storage.
            try{decode(data);}catch(Exception e){Arrays.fill(data,(byte)0);throw e;}
            return data;
        }finally{Arrays.fill(plan,(byte)0);}
    }
    /** Must be called only after successful private envelope authentication. */
    static Restored decode(byte[] payload)throws Exception{
        if(payload==null||payload.length<9||payload.length>MAX)throw new IOException("Checkpoint size");
        try(DataInputStream in=new DataInputStream(new ByteArrayInputStream(payload))){
            int version=in.readInt();
            if(version!=MAGIC_V1&&version!=MAGIC_V2)throw new IOException("Checkpoint version");
            boolean v1=version==MAGIC_V1;
            int n=in.readInt();if(n<1||n>in.available())throw new IOException("Checkpoint plan length");
            byte[] plan=new byte[n];in.readFully(plan);
            DeepSessionPlanBridge.Restored reports;
            try{reports=DeepSessionPlanBridge.decode(plan);}finally{Arrays.fill(plan,(byte)0);}
            String digest=string(in,64);
            if(!digest.equals(DeepDialogueExport.reportDigest(reports.published,v1)))throw new IOException("Published report digest mismatch");
            int flag=in.readUnsignedByte();if(flag>1)throw new IOException("Checkpoint dialogue flag");
            DeepFollowUpPolicy.Session dialogue=null;
            if(flag==1){
                long count=in.readLong();int size=in.readInt();
                if(count<0||count==Long.MAX_VALUE||size!=Math.min(count,(long)DeepFollowUpPolicy.MAX_RETAINED_TURNS))
                    throw new IOException("Checkpoint dialogue count");
                List<DeepFollowUpPolicy.SavedTurn> history=new ArrayList<>(size);
                for(int i=0;i<size;i++){
                    long number=in.readLong();
                    int policy=v1?1:in.readUnsignedByte();
                    if(policy>1)throw new IOException("Checkpoint citation policy");
                    String q=string(in,DeepFollowUpPolicy.MAX_QUESTION),a=string(in,DeepFollowUpPolicy.MAX_ANSWER);
                    int source=in.readInt(),ranges=in.readInt();
                    if(ranges<1||ranges>DeepFollowUpPolicy.MAX_EVIDENCE)throw new IOException("Checkpoint range count");
                    List<DeepFollowUpPolicy.SavedRange> saved=new ArrayList<>();
                    for(int j=0;j<ranges;j++)saved.add(new DeepFollowUpPolicy.SavedRange(string(in,16),in.readInt(),in.readInt()));
                    history.add(new DeepFollowUpPolicy.SavedTurn(number,q,a,source,saved,policy==1));
                }
                dialogue=DeepFollowUpPolicy.restore(reports.published,count,history);
            }
            if(in.read()!=-1)throw new IOException("Trailing checkpoint bytes");
            return new Restored(reports,dialogue);
        }
    }
}
