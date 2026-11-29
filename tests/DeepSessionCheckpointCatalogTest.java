package com.ollamapocket.app;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.util.*;

public final class DeepSessionCheckpointCatalogTest {
    private static final String A="0123456789abcdef0123456789abcdef",B="1123456789abcdef0123456789abcdef";
    private static int checks;
    private interface Attempt{void run()throws Exception;}
    private static void check(boolean ok){if(!ok)throw new AssertionError("check "+(checks+1));checks++;}
    private static void reject(Attempt a)throws Exception{
        try{a.run();throw new AssertionError("Expected rejection");}
        catch(IOException|IllegalArgumentException expected){checks++;}
    }
    private static void clean(Path root)throws IOException{
        try(java.util.stream.Stream<Path> paths=Files.walk(root)){
            for(Path p:paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(p);
        }
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("catalog-test").toRealPath(),other=Files.createTempDirectory("catalog-other").toRealPath();
        try{
            DeepSessionCheckpointCatalog catalog=new DeepSessionCheckpointCatalog(root.toFile());
            check(catalog.list().isEmpty());
            Path a=root.resolve(A+".ohds"),b=root.resolve(B+".ohds");
            Files.write(b,new byte[0]);Files.write(a,new byte[]{1,2,3});
            Files.write(root.resolve("checkpoint-orphan.tmp"),new byte[]{4});Files.write(root.resolve("unknown.ohds"),new byte[]{5});
            check(catalog.list().equals(Arrays.asList(A,B)));
            Files.setLastModifiedTime(a,java.nio.file.attribute.FileTime.fromMillis(1000));
            Files.setLastModifiedTime(b,java.nio.file.attribute.FileTime.fromMillis(2000));
            var rows=catalog.entries();
            check(rows.size()==2&&rows.get(0).workspace.equals(B)&&rows.get(1).workspace.equals(A));
            check(rows.get(0).bytes==0&&rows.get(0).modifiedMillis==2000);
            check(rows.get(0).sizeState==DeepSessionCheckpointCatalog.SizeState.TOO_SHORT);
            check(!rows.get(0).canRestore()&&rows.get(0).canReviewDiscard());
            check(rows.get(1).bytes==3&&rows.get(1).modifiedMillis==1000);
            try{rows.clear();throw new AssertionError("Mutable catalog");}catch(UnsupportedOperationException expected){checks++;}
            Files.setLastModifiedTime(a,java.nio.file.attribute.FileTime.fromMillis(2000));
            check(catalog.entries().get(0).workspace.equals(A));
            check(catalog.list().equals(Arrays.asList(A,B)));
            var review=catalog.inspect(A);check(review.workspace.equals(A)&&review.bytes==3);
            var empty=catalog.inspect(B);check(empty.bytes==0);
            Files.write(a,new byte[]{1,2,4});reject(()->catalog.discardReviewed(review));
            check(Files.exists(a)&&Files.exists(b));
            var renewed=catalog.inspect(A);
            DeepSessionCheckpointCatalog foreign=new DeepSessionCheckpointCatalog(other.toFile());
            reject(()->foreign.discardReviewed(renewed));reject(()->catalog.discardReviewed(null));
            reject(()->catalog.inspect("../escape"));reject(()->catalog.inspect("ABC"));
            try(FileChannel ch=FileChannel.open(root.resolve("checkpoint.lock"),StandardOpenOption.WRITE);FileLock lock=ch.lock()){
                reject(catalog::list);reject(catalog::entries);reject(()->catalog.inspect(A));reject(()->catalog.discardReviewed(renewed));
            }
            Thread.currentThread().interrupt();
            try{
                try{catalog.discardReviewed(empty);throw new AssertionError("Cancelled empty-file discard");}
                catch(java.io.InterruptedIOException cancelled){check(Thread.currentThread().isInterrupted());}
                try{catalog.discardReviewed(renewed);throw new AssertionError("Cancelled reviewed discard");}
                catch(java.io.InterruptedIOException cancelled){check(Thread.currentThread().isInterrupted());}
            }finally{Thread.interrupted();}
            check(Files.exists(a)&&Files.exists(b)&&Files.size(b)==0);
            catalog.discardReviewed(renewed);check(!Files.exists(a)&&Files.exists(b));
            reject(()->catalog.discardReviewed(renewed));
            catalog.discardReviewed(empty);check(catalog.list().isEmpty());
            Path target=other.resolve("data");Files.write(target,new byte[]{9});Files.createSymbolicLink(a,target);
            check(catalog.list().isEmpty());reject(()->catalog.inspect(A));check(Files.readAllBytes(target)[0]==9);
            Files.delete(a);
            Files.write(a,new byte[DeepSessionCheckpointCipher.MIN_SEALED_BYTES-1]);
            check(catalog.entries().get(0).sizeState==DeepSessionCheckpointCatalog.SizeState.TOO_SHORT);
            Files.write(a,new byte[DeepSessionCheckpointCipher.MIN_SEALED_BYTES]);
            check(catalog.entries().get(0).sizeState==DeepSessionCheckpointCatalog.SizeState.UNVERIFIED);
            check(catalog.entries().get(0).canRestore()&&catalog.entries().get(0).canReviewDiscard());
            Files.write(a,new byte[DeepSessionCheckpointCipher.MAX_SEALED_BYTES]);
            check(catalog.entries().get(0).canRestore());
            Files.write(a,new byte[DeepSessionCheckpointCipher.MAX_SEALED_BYTES+1]);
            var oversized=catalog.entries().get(0);
            check(oversized.sizeState==DeepSessionCheckpointCatalog.SizeState.TOO_LARGE);
            check(!oversized.canRestore()&&!oversized.canReviewDiscard());
            check(oversized.bytes==DeepSessionCheckpointCipher.MAX_SEALED_BYTES+1L);
            check(catalog.list().equals(List.of(A)));reject(()->catalog.inspect(A));check(Files.exists(a));Files.delete(a);
            Files.createDirectory(a);check(catalog.list().isEmpty());reject(()->catalog.inspect(A));Files.delete(a);
            for(int i=0;i<DeepSessionCheckpointCatalog.MAX_ENTRIES+1;i++)Files.write(root.resolve(String.format(Locale.ROOT,"%032x.ohds",i)),new byte[0]);
            reject(catalog::list);reject(catalog::entries);
            check(Files.exists(root.resolve("checkpoint-orphan.tmp"))&&Files.exists(root.resolve("unknown.ohds")));
        }finally{clean(root);clean(other);}
        System.out.println("PASS: "+checks+" checkpoint catalog and reviewed-discard checks");
    }
}
