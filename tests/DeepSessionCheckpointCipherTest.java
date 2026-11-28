package com.ollamapocket.app;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

public final class DeepSessionCheckpointCipherTest {
    private static final String WORKSPACE="0123456789abcdef0123456789abcdef";
    private static final String OTHER="1123456789abcdef0123456789abcdef";
    private static int checks;
    private static void check(boolean ok){if(!ok)throw new AssertionError("check "+(checks+1));checks++;}
    interface Attempt {void run()throws Exception;}
    private static void reject(Attempt attempt)throws Exception{
        try{attempt.run();throw new AssertionError("Expected rejection");}
        catch(GeneralSecurityException|IllegalArgumentException expected){checks++;}
    }
    public static void main(String[] args)throws Exception{
        SecretKey key=new SecretKeySpec(new byte[32],"AES");
        byte[] different=new byte[32];different[0]=1;
        SecretKey wrong=new SecretKeySpec(different,"AES");
        byte[] data="local analysis / 분석 / 分析".getBytes(StandardCharsets.UTF_8);
        byte[] first=DeepSessionCheckpointCipher.seal(key,WORKSPACE,data);
        byte[] second=DeepSessionCheckpointCipher.seal(key,WORKSPACE,data);
        check(Arrays.equals(data,DeepSessionCheckpointCipher.open(key,WORKSPACE,first)));
        check(!Arrays.equals(first,second));
        check(Arrays.equals(data,DeepSessionCheckpointCipher.open(key,WORKSPACE,second)));
        reject(()->DeepSessionCheckpointCipher.open(wrong,WORKSPACE,first));
        reject(()->DeepSessionCheckpointCipher.open(key,OTHER,first));
        for(int index:new int[]{0,4,5,16,17,first.length-1}){
            byte[] altered=first.clone();altered[index]^=1;
            reject(()->DeepSessionCheckpointCipher.open(key,WORKSPACE,altered));
        }
        reject(()->DeepSessionCheckpointCipher.open(key,WORKSPACE,Arrays.copyOf(first,first.length-1)));
        reject(()->DeepSessionCheckpointCipher.open(key,WORKSPACE,Arrays.copyOf(first,first.length+1)));
        reject(()->DeepSessionCheckpointCipher.open(key,WORKSPACE,new byte[33]));
        reject(()->DeepSessionCheckpointCipher.open(key,WORKSPACE,new byte[DeepSessionCheckpointCipher.MAX_SEALED_BYTES+1]));
        reject(()->DeepSessionCheckpointCipher.open(key,WORKSPACE,null));
        reject(()->DeepSessionCheckpointCipher.open(key,"../invalid",first));
        reject(()->DeepSessionCheckpointCipher.seal(key,WORKSPACE,new byte[0]));
        reject(()->DeepSessionCheckpointCipher.seal(key,WORKSPACE,new byte[DeepSessionCheckpointCipher.MAX_PLAIN_BYTES+1]));
        reject(()->DeepSessionCheckpointCipher.seal(key,WORKSPACE,null));
        reject(()->DeepSessionCheckpointCipher.seal(null,WORKSPACE,data));
        reject(()->DeepSessionCheckpointCipher.seal(key,null,data));
        byte[] largest=new byte[DeepSessionCheckpointCipher.MAX_PLAIN_BYTES];largest[largest.length-1]=42;
        byte[] sealed=DeepSessionCheckpointCipher.seal(key,WORKSPACE,largest);
        check(sealed.length==DeepSessionCheckpointCipher.MAX_SEALED_BYTES);
        check(Arrays.equals(largest,DeepSessionCheckpointCipher.open(key,WORKSPACE,sealed)));
        check(Arrays.equals(data,"local analysis / 분석 / 分析".getBytes(StandardCharsets.UTF_8)));
        System.out.println("PASS: "+checks+" checkpoint envelope checks");
    }
}
