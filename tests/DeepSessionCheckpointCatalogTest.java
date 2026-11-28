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
            var review=catalog.inspect(A);check(review.workspace.equals(A)&&review.bytes==3);
            var empty=catalog.inspect(B);check(empty.bytes==0);
            Files.write(a,new byte[]{1,2,4});reject(()->catalog.discardReviewed(review));
            check(Files.exists(a)&&Files.exists(b));
            var renewed=catalog.inspect(A);
            DeepSessionCheckpointCatalog foreign=new DeepSessionCheckpointCatalog(other.toFile());
            reject(()->foreign.discardReviewed(renewed));reject(()->catalog.discardReviewed(null));
            reject(()->catalog.inspect("../escape"));reject(()->catalog.inspect("ABC"));
            try(FileChannel ch=FileChannel.open(root.resolve("checkpoint.lock"),StandardOpenOption.WRITE);FileLock lock=ch.lock()){
                reject(catalog::list);reject(()->catalog.inspect(A));reject(()->catalog.discardReviewed(renewed));
            }
            catalog.discardReviewed(renewed);check(!Files.exists(a)&&Files.exists(b));
            reject(()->catalog.discardReviewed(renewed));
            catalog.discardReviewed(empty);check(catalog.list().isEmpty());
            Path target=other.resolve("data");Files.write(target,new byte[]{9});Files.createSymbolicLink(a,target);
            check(catalog.list().isEmpty());reject(()->catalog.inspect(A));check(Files.readAllBytes(target)[0]==9);
            Files.delete(a);Files.write(a,new byte[DeepSessionCheckpointCipher.MAX_SEALED_BYTES+1]);
            check(catalog.list().equals(List.of(A)));reject(()->catalog.inspect(A));check(Files.exists(a));Files.delete(a);
            Files.createDirectory(a);check(catalog.list().isEmpty());reject(()->catalog.inspect(A));Files.delete(a);
            for(int i=0;i<DeepSessionCheckpointCatalog.MAX_ENTRIES+1;i++)Files.write(root.resolve(String.format(Locale.ROOT,"%032x.ohds",i)),new byte[0]);
            reject(catalog::list);
            check(Files.exists(root.resolve("checkpoint-orphan.tmp"))&&Files.exists(root.resolve("unknown.ohds")));
        }finally{clean(root);clean(other);}
        System.out.println("PASS: "+checks+" checkpoint catalog and reviewed-discard checks");
    }
}
