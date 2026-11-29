package com.ollamapocket.app;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import static com.ollamapocket.app.DeepSessionSaveRecovery.*;

public final class DeepSessionSaveRecoveryTest {
    private static final String A="0123456789abcdef0123456789abcdef",B="1123456789abcdef0123456789abcdef";
    private static int checks;
    private static void check(boolean ok){if(!ok)throw new AssertionError("check "+(checks+1));checks++;}
    private static void reject(Runnable action){
        try{action.run();throw new AssertionError("Expected rejection");}catch(IllegalArgumentException expected){checks++;}
    }
    public static void main(String[] args){
        byte[] old="old report".getBytes(StandardCharsets.UTF_8),wanted="새 보고서 😀".getBytes(StandardCharsets.UTF_8);
        byte[] first=new byte[32],next=new byte[32],later=new byte[32];next[0]=1;later[0]=2;
        Receipt create=capture(A,null,wanted),update=capture(A,first,wanted);
        check(inspect(create,A,null,null).outcome==Outcome.NOT_COMMITTED);
        check(inspect(update,A,null,null).outcome==Outcome.CONFLICT);
        Assessment saved=inspect(create,A,next,wanted);
        check(saved.outcome==Outcome.SAVED&&Arrays.equals(saved.revision(),next));
        check(inspect(update,A,next,wanted).outcome==Outcome.SAVED);
        check(inspect(update,A,first,wanted).outcome==Outcome.SAVED);
        check(inspect(update,A,first,old).outcome==Outcome.NOT_COMMITTED);
        check(inspect(create,A,first,old).outcome==Outcome.CONFLICT);
        check(inspect(update,A,later,old).outcome==Outcome.CONFLICT);
        check(inspect(update,A,later,wanted).outcome==Outcome.SAVED);
        check(inspect(update,A,later,old).revision()==null);
        check(inspect(update,A,first,old).revision()==null);
        byte[] copy=saved.revision();copy[0]=7;check(Arrays.equals(saved.revision(),next));
        byte[] mutableRevision=first.clone(),mutablePayload=wanted.clone();
        Receipt immutable=capture(A,mutableRevision,mutablePayload);mutableRevision[0]=9;mutablePayload[0]^=1;
        check(inspect(immutable,A,first,old).outcome==Outcome.NOT_COMMITTED);
        check(inspect(immutable,A,next,wanted).outcome==Outcome.SAVED);
        check(inspect(immutable,A,next,mutablePayload).outcome==Outcome.CONFLICT);
        reject(()->inspect(update,B,next,wanted));reject(()->inspect(null,A,next,wanted));
        reject(()->inspect(update,A,null,wanted));reject(()->inspect(update,A,next,null));
        reject(()->inspect(update,A,new byte[31],wanted));reject(()->inspect(update,A,next,new byte[0]));
        reject(()->capture(A,new byte[33],wanted));reject(()->capture("../escape",null,wanted));
        reject(()->capture(null,null,wanted));reject(()->capture(A,null,null));
        reject(()->capture(A,null,new byte[0]));reject(()->capture(A,null,new byte[2*1024*1024+1]));
        byte[] largest=new byte[2*1024*1024];largest[largest.length-1]=42;
        Receipt max=capture(A,null,largest);check(inspect(max,A,next,largest).outcome==Outcome.SAVED);
        largest[largest.length-1]=43;check(inspect(max,A,next,largest).outcome==Outcome.CONFLICT);
        System.out.println("PASS: "+checks+" read-only save recovery checks");
    }
}
