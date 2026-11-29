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
    private static void capacity(SecretKey key,byte[] one,byte[] two)throws Exception{
        Path root=Files.createTempDirectory("deep-capacity-test").toRealPath();
        java.util.concurrent.ExecutorService pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try{
            for(int i=0;i<DeepSessionCheckpointStore.MAX_ENTRIES-1;i++)
                Files.write(root.resolve(String.format(java.util.Locale.ROOT,"%032x.ohds",i)),new byte[]{7});
            DeepSessionCheckpointStore a=new DeepSessionCheckpointStore(root.toFile(),ID,key);
            DeepSessionCheckpointStore b=new DeepSessionCheckpointStore(root.toFile(),OTHER,key);
            java.util.concurrent.CountDownLatch ready=new java.util.concurrent.CountDownLatch(2),start=new java.util.concurrent.CountDownLatch(1);
            java.util.function.Function<DeepSessionCheckpointStore,java.util.concurrent.Callable<byte[]>> attempt=s->()->{
                ready.countDown();if(!start.await(5,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("Start timeout");
                try{return s.write(null,one);}catch(IOException full){
                    if(!"Private session limit".equals(full.getMessage()))throw full;
                    return null;
                }
            };
            var first=pool.submit(attempt.apply(a));var second=pool.submit(attempt.apply(b));
            check(ready.await(5,java.util.concurrent.TimeUnit.SECONDS));start.countDown();
            byte[] ar=first.get(10,java.util.concurrent.TimeUnit.SECONDS),br=second.get(10,java.util.concurrent.TimeUnit.SECONDS);
            check((ar==null)!=(br==null));
            DeepSessionCheckpointStore winner=ar!=null?a:b,loser=ar==null?a:b;
            byte[] revision=ar!=null?ar:br;
            check(Arrays.equals(one,winner.read().payload())&&loser.read()==null);
            reject(()->loser.write(null,two));
            byte[] updated=winner.write(revision,two);check(Arrays.equals(two,winner.read().payload()));
            reject(()->winner.write(revision,one));
            winner.delete(updated);byte[] admitted=loser.write(null,one);check(Arrays.equals(one,loser.read().payload()));
            loser.delete(admitted);
            for(int i=0;i<DeepSessionCheckpointStore.MAX_ENTRIES-1;i++)
                check(Files.readAllBytes(root.resolve(String.format(java.util.Locale.ROOT,"%032x.ohds",i)))[0]==7);
        }finally{
            pool.shutdownNow();
            try(java.util.stream.Stream<Path> files=Files.walk(root)){
                for(Path p:files.sorted(java.util.Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(p);
            }
        }
        Path crowded=Files.createTempDirectory("deep-directory-test").toRealPath();
        try{
            DeepSessionCheckpointStore store=new DeepSessionCheckpointStore(crowded.toFile(),ID,key);
            for(int i=0;i<DeepSessionCheckpointStore.MAX_DIRECTORY_ITEMS-2;i++)Files.createFile(crowded.resolve("other-"+i));
            // The lock is counted. One new record is allowed at 1023 existing entries.
            byte[] initial=store.write(null,one);check(Arrays.equals(one,store.read().payload()));
            DeepSessionCheckpointStore extra=new DeepSessionCheckpointStore(crowded.toFile(),OTHER,key);
            reject(()->extra.write(null,two));check(extra.read()==null);
            byte[] updated=store.write(initial,two);check(Arrays.equals(two,store.read().payload()));
            store.delete(updated);check(store.read()==null);
            byte[] admitted=extra.write(null,one);check(Arrays.equals(one,extra.read().payload()));extra.delete(admitted);
        }finally{
            try(java.util.stream.Stream<Path> files=Files.walk(crowded)){
                for(Path p:files.sorted(java.util.Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(p);
            }
        }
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
            // An interrupted reviewed mutation must not publish or delete the checkpoint.
            byte[] preCancel=Files.readAllBytes(file);
            Thread.currentThread().interrupt();
            try{
                try{reopened.write(first,two);throw new AssertionError("Cancelled save");}
                catch(java.io.InterruptedIOException cancelled){check(Thread.currentThread().isInterrupted());}
                try{reopened.delete(first);throw new AssertionError("Cancelled delete");}
                catch(java.io.InterruptedIOException cancelled){check(Thread.currentThread().isInterrupted());}
            }finally{Thread.interrupted();}
            check(Arrays.equals(preCancel,Files.readAllBytes(file)));
            check(Arrays.equals(first,reopened.read().revision()));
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
        capacity(key,one,two);
        System.out.println("PASS: "+checks+" checkpoint store checks");
    }
}
