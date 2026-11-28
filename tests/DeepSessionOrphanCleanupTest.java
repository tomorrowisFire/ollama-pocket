package com.ollamapocket.app;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.util.*;

public final class DeepSessionOrphanCleanupTest {
    private static int checks;
    private interface Attempt{void run()throws Exception;}
    private static void check(boolean ok){if(!ok)throw new AssertionError("check "+(checks+1));checks++;}
    private static void reject(Attempt a)throws Exception{
        try{a.run();throw new AssertionError("Expected refusal");}
        catch(IOException|IllegalArgumentException expected){checks++;}
    }
    private static void clean(Path root)throws IOException{
        try(java.util.stream.Stream<Path> stream=Files.walk(root)){
            for(Path p:stream.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(p);
        }
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("orphan-test").toRealPath(),other=Files.createTempDirectory("orphan-other").toRealPath();
        try{
            DeepSessionOrphanCleanup cleanup=new DeepSessionOrphanCleanup(root.toFile());
            check(cleanup.list().isEmpty());
            Path one=Files.createTempFile(root,"checkpoint-",".tmp"),two=root.resolve("checkpoint-2.tmp");
            String name=one.getFileName().toString();
            Files.write(one,new byte[]{1,2,3});Files.write(two,new byte[0]);
            Path committed=root.resolve("0123456789abcdef0123456789abcdef.ohds"),unknown=root.resolve("checkpoint-orphan.tmp");
            Files.write(committed,new byte[]{5});Files.write(unknown,new byte[]{6});
            List<String> listed=cleanup.list();check(listed.size()==2&&listed.contains(name)&&listed.contains("checkpoint-2.tmp"));
            DeepSessionOrphanCleanup.Review review=cleanup.inspect(name);check(review.bytes==3&&review.name.equals(name));
            Files.write(one,new byte[]{1,2,4});reject(()->cleanup.discardReviewed(review));check(Files.exists(one));
            DeepSessionOrphanCleanup.Review fresh=cleanup.inspect(name);
            reject(()->new DeepSessionOrphanCleanup(other.toFile()).discardReviewed(fresh));
            reject(()->cleanup.discardReviewed(null));reject(()->cleanup.inspect(committed.getFileName().toString()));
            reject(()->cleanup.inspect(unknown.getFileName().toString()));reject(()->cleanup.inspect("../checkpoint-2.tmp"));
            try(FileChannel channel=FileChannel.open(root.resolve("checkpoint.lock"),StandardOpenOption.WRITE);FileLock held=channel.lock()){
                reject(cleanup::list);reject(()->cleanup.inspect(name));reject(()->cleanup.discardReviewed(fresh));
            }
            cleanup.discardReviewed(fresh);check(!Files.exists(one));reject(()->cleanup.discardReviewed(fresh));
            DeepSessionOrphanCleanup.Review empty=cleanup.inspect("checkpoint-2.tmp");check(empty.bytes==0);
            cleanup.discardReviewed(empty);check(cleanup.list().isEmpty());
            Path target=other.resolve("target");Files.write(target,new byte[]{7});Files.createSymbolicLink(two,target);
            check(cleanup.list().isEmpty());reject(()->cleanup.inspect("checkpoint-2.tmp"));check(Files.readAllBytes(target)[0]==7);
            Files.delete(two);Files.createDirectory(two);check(cleanup.list().isEmpty());reject(()->cleanup.inspect("checkpoint-2.tmp"));Files.delete(two);
            Files.write(two,new byte[DeepSessionCheckpointCipher.MAX_SEALED_BYTES+1]);check(cleanup.list().isEmpty());
            reject(()->cleanup.inspect("checkpoint-2.tmp"));check(Files.exists(two));Files.delete(two);
            Files.write(two,new byte[]{8});DeepSessionOrphanCleanup.Review interrupted=cleanup.inspect("checkpoint-2.tmp");
            Thread.currentThread().interrupt();try{reject(()->cleanup.discardReviewed(interrupted));}finally{Thread.interrupted();}
            check(Files.exists(two));cleanup.discardReviewed(interrupted);
            for(int i=1000;i<1101;i++)Files.write(root.resolve("checkpoint-"+i+".tmp"),new byte[0]);
            reject(cleanup::list);
            check(Files.readAllBytes(committed)[0]==5&&Files.readAllBytes(unknown)[0]==6);
        }finally{clean(root);clean(other);}
        System.out.println("PASS: "+checks+" explicit staging recovery checks");
    }
}
