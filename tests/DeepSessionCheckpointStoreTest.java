package com.ollamapocket.app;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

public final class DeepSessionCheckpointStoreTest {
    private static final String ID="0123456789abcdef0123456789abcdef",OTHER="1123456789abcdef0123456789abcdef";
    private static int checks;
    interface Attempt {void run()throws Exception;}
    private static void check(boolean ok){if(!ok)throw new AssertionError("check "+(checks+1));checks++;}
    private static void reject(Attempt a)throws Exception{
        try{a.run();throw new AssertionError("Expected rejection");}
        catch(IOException|GeneralSecurityException|IllegalArgumentException expected){checks++;}
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("deep-checkpoint-test").toRealPath();
        SecretKey key=new SecretKeySpec(new byte[32],"AES");
        byte[] secondKey=new byte[32];secondKey[0]=1;
        SecretKey wrong=new SecretKeySpec(secondKey,"AES");
        byte[] one="private first report 분석".getBytes(StandardCharsets.UTF_8),two="updated report 分析".getBytes(StandardCharsets.UTF_8);
        Path file=root.resolve(ID+".ohds"),other=root.resolve(OTHER+".ohds");
        try{
            DeepSessionCheckpointStore store=new DeepSessionCheckpointStore(root.toFile(),ID,key);
            check(store.read()==null);
            reject(()->store.verifyReviewed(null));
            reject(()->store.verifyReviewed(new byte[31]));
            reject(()->store.verifyReviewed(new byte[32]));
            byte[] first=store.write(null,one);
            check(first.length==32);
            check(!Arrays.equals(one,Files.readAllBytes(file)));
            DeepSessionCheckpointStore reopened=new DeepSessionCheckpointStore(root.toFile(),ID,key);
            DeepSessionCheckpointStore.Snapshot snapshot=reopened.read();
            check(Arrays.equals(one,snapshot.payload()));check(Arrays.equals(first,snapshot.revision()));
            byte[] beforeReview=Files.readAllBytes(file);
            reopened.verifyReviewed(snapshot.revision());
            check(Arrays.equals(beforeReview,Files.readAllBytes(file)));
            byte[] mutable=snapshot.payload();mutable[0]^=1;check(Arrays.equals(one,snapshot.payload()));
            reject(()->reopened.write(null,two));
            reject(()->reopened.write(first,new byte[0]));
            reject(()->reopened.write(first,new byte[DeepSessionCheckpointCipher.MAX_PLAIN_BYTES+1]));
            check(Arrays.equals(one,reopened.read().payload()));
            byte[] next=reopened.write(first,two);
            check(!Arrays.equals(first,next));check(Arrays.equals(two,store.read().payload()));
            reject(()->store.verifyReviewed(first));
            store.verifyReviewed(next);check(Arrays.equals(next,store.read().revision()));
            reject(()->store.write(first,one));reject(()->store.delete(first));reject(()->store.delete(null));
            check(Arrays.equals(two,reopened.read().payload()));
            DeepSessionCheckpointStore bad=new DeepSessionCheckpointStore(root.toFile(),ID,wrong);
            reject(()->bad.verifyReviewed(next));
            reject(bad::read);reject(()->bad.write(next,one));reject(()->bad.delete(next));
            Files.copy(file,other);
            DeepSessionCheckpointStore foreign=new DeepSessionCheckpointStore(root.toFile(),OTHER,key);
            reject(()->foreign.verifyReviewed(next));
            reject(foreign::read);Files.delete(other);
            Path abandoned=Files.createTempFile(root,"checkpoint-",".tmp");Files.write(abandoned,new byte[]{1,2,3});
            check(Arrays.equals(two,store.read().payload()));
            try(FileChannel channel=FileChannel.open(root.resolve("checkpoint.lock"),StandardOpenOption.WRITE);FileLock lock=channel.lock()){
                reject(()->store.verifyReviewed(next));
                reject(store::read);reject(()->store.write(next,one));
            }
            check(Arrays.equals(next,store.read().revision()));
            byte[] valid=Files.readAllBytes(file),tampered=valid.clone();tampered[tampered.length-1]^=1;
            Files.write(file,tampered);reject(store::read);reject(()->store.write(next,one));
            reject(()->store.verifyReviewed(next));
            byte[] alteredDigest=java.security.MessageDigest.getInstance("SHA-256").digest(tampered);
            reject(()->store.verifyReviewed(alteredDigest));
            check(Arrays.equals(tampered,Files.readAllBytes(file)));
            Files.write(file,valid);store.verifyReviewed(next);check(Arrays.equals(valid,Files.readAllBytes(file)));
            store.delete(next);check(reopened.read()==null);
            reject(()->store.verifyReviewed(next));
            reject(()->store.delete(next));reject(()->store.write(next,one));
            Path target=root.resolve("outside.bin");Files.write(target,one);Files.createSymbolicLink(file,target);
            reject(()->store.verifyReviewed(next));
            reject(store::read);reject(()->store.write(null,two));check(Arrays.equals(one,Files.readAllBytes(target)));
            Files.delete(file);Files.delete(target);
            reject(()->new DeepSessionCheckpointStore(root.toFile(),"../escape",key));
            byte[] largest=new byte[DeepSessionCheckpointCipher.MAX_PLAIN_BYTES];largest[largest.length-1]=42;
            byte[] end=store.write(null,largest);check(Arrays.equals(largest,reopened.read().payload()));
            check(Files.size(file)==DeepSessionCheckpointCipher.MAX_SEALED_BYTES);store.delete(end);check(store.read()==null);
        }finally{
            try(java.util.stream.Stream<Path> paths=Files.walk(root)){
                for(Path p:paths.sorted(java.util.Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(p);
            }
        }
        System.out.println("PASS: "+checks+" checkpoint store checks");
    }
}
