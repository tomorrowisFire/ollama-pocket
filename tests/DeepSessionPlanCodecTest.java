package com.ollamapocket.app;

import java.io.IOException;
import java.util.*;
import static com.ollamapocket.app.DeepSessionPlanCodec.*;

public final class DeepSessionPlanCodecTest {
    private static int checks;
    interface Attempt{void run()throws Exception;}
    private static void check(boolean ok){if(!ok)throw new AssertionError("check "+(checks+1));checks++;}
    private static void reject(Attempt a)throws Exception{
        try{a.run();throw new AssertionError("Expected rejection");}catch(IOException|IllegalArgumentException expected){checks++;}
    }
    private static Source source(String text){return new Source("자료.txt",text,Kind.TEXT,false,0,0,0,10);}
    private static Report stopped(List<String> notes,int reused,int requests){return new Report(Status.STOPPED,notes,0,reused,"",false,"USER",requests,123);}
    private static Snapshot snapshot(List<Source> sources,List<Unit> units,Report published,Report progress){return new Snapshot("분석","model:tag",sources,units,published,progress);}
    private static Snapshot sample(Report published,Report progress){return snapshot(Arrays.asList(source("ab😀cd"),source("中文")),
        Arrays.asList(new Unit(0,0,0,6),new Unit(1,0,0,2)),published,progress);}
    public static void main(String[] args)throws Exception{
        Report published=stopped(Arrays.asList("note A"),0,1),progress=stopped(Arrays.asList("note A","note B"),1,1);
        Snapshot valid=sample(published,progress);byte[] encoded=encode(valid);Snapshot decoded=decode(encoded);
        check(Arrays.equals(encoded,encode(decoded)));check(decoded.goal.equals("분석"));check(decoded.model.equals("model:tag"));
        check(decoded.sources.get(0).text.equals("ab😀cd"));check(decoded.sources.get(1).text.equals("中文"));
        check(decoded.units.get(0).end==6);check(decoded.published.notes.size()==1);check(decoded.progress.reused==1);
        check(decoded.progress.notes.size()==2);check(decoded.published.elapsedMillis==123);check(decoded.progress.requests==1);
        check(decode(encode(sample(published,null))).progress==null);
        Report completed=new Report(Status.COMPLETED,Arrays.asList("note A","note B"),0,1,"결론",false,null,2,200);
        check(decode(encode(sample(completed,null))).published.status==Status.COMPLETED);
        reject(()->encode(sample(completed,progress)));reject(()->encode(sample(published,published)));
        reject(()->encode(sample(published,stopped(Arrays.asList("changed","note B"),1,1))));
        reject(()->encode(sample(published,stopped(Arrays.asList("note A","note B"),0,2))));
        reject(()->encode(sample(published,stopped(Arrays.asList("note A","note B"),2,0))));
        reject(()->encode(sample(stopped(Arrays.asList("note A"),0,0),null)));
        reject(()->encode(sample(stopped(Arrays.asList(" "),0,1),null)));
        reject(()->encode(sample(new Report(Status.STOPPED,Arrays.asList("a"),1,0,"",false,"USER",2,10),null)));
        reject(()->encode(sample(new Report(Status.STOPPED,Arrays.asList("a"),0,0,"",false,"OTHER",1,10),null)));
        reject(()->encode(sample(new Report(Status.FAILED,Arrays.asList("a"),0,0,"not empty",false,null,1,10),null)));
        reject(()->encode(sample(new Report(Status.COMPLETED,Arrays.asList("a","b"),0,0,"ok",false,null,4,10),null)));
        reject(()->encode(snapshot(valid.sources,Arrays.asList(new Unit(1,0,0,2),new Unit(0,0,0,6)),published,null)));
        reject(()->encode(snapshot(valid.sources,Arrays.asList(new Unit(0,0,0,3),new Unit(1,0,0,2),new Unit(0,1,3,6)),published,null)));
        reject(()->encode(snapshot(valid.sources,Arrays.asList(new Unit(0,0,0,6)),published,null)));
        reject(()->encode(snapshot(valid.sources,Arrays.asList(new Unit(0,0,1,6),new Unit(1,0,0,2)),published,null)));
        reject(()->encode(snapshot(Arrays.asList(new Source("x.pdf","a",Kind.PDF,false,1,2,1,10)),Arrays.asList(new Unit(0,0,0,1)),published,null)));
        reject(()->encode(snapshot(Arrays.asList(new Source("x.txt","a",Kind.TEXT,false,0,0,0,500L*1024*1024+1)),Arrays.asList(new Unit(0,0,0,1)),published,null)));
        reject(()->decode(null));reject(()->decode(new byte[2*1024*1024+1]));
        byte[] bad=encoded.clone();bad[3]^=1;reject(()->decode(bad));
        byte[] length=encoded.clone();Arrays.fill(length,4,8,(byte)0x7f);reject(()->decode(length));
        reject(()->decode(Arrays.copyOf(encoded,encoded.length+1)));
        for(int i=0;i<encoded.length;i++){final int end=i;reject(()->decode(Arrays.copyOf(encoded,end)));}
        List<Source> many=new ArrayList<>();List<Unit> units=new ArrayList<>();
        for(int i=0;i<20;i++){many.add(source("a".repeat(4*1399)));}
        for(int round=0;round<4;round++)for(int i=0;i<20;i++)units.add(new Unit(i,round,round*1399,(round+1)*1399));
        Snapshot max=snapshot(many,units,stopped(Collections.emptyList(),0,0),null);
        check(decode(encode(max)).units.size()==80);check(decode(encode(max)).sources.size()==20);
        List<Source> big=new ArrayList<>();for(int i=0;i<20;i++)big.add(new Source("x","a",Kind.TEXT,false,0,0,0,500L*1024*1024));
        List<Unit> oneEach=new ArrayList<>();for(int i=0;i<20;i++)oneEach.add(new Unit(i,0,0,1));
        reject(()->encode(snapshot(big,oneEach,stopped(Collections.emptyList(),0,0),null)));
        check(decoded.published.notes.equals(published.notes));check(decoded.progress.notes.equals(progress.notes));
        System.out.println("PASS: "+checks+" deep-session plan codec checks (including every truncated prefix)");
    }
}
