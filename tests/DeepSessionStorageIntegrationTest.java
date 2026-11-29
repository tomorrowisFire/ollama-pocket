package com.ollamapocket.app;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.GeneralSecurityException;
import java.util.*;
import java.util.concurrent.*;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/** Host-only cross-module fault regression using isolated synthetic private records. */
public final class DeepSessionStorageIntegrationTest {
    private static final String A="0123456789abcdef0123456789abcdef",B="1123456789abcdef0123456789abcdef";
    private static final byte[] OLD="published report 분석".getBytes(StandardCharsets.UTF_8);
    private static final byte[] NEW="next report 追加".getBytes(StandardCharsets.UTF_8);
    private static final byte[] OTHER="separate report".getBytes(StandardCharsets.UTF_8);
    private static int checks;
    private interface Attempt{void run()throws Exception;}
    private static SecretKey key(){return new SecretKeySpec(new byte[32],"AES");}
    private static void check(boolean ok){if(!ok)throw new AssertionError("check "+(checks+1));checks++;}
    private static void reject(Attempt a)throws Exception{
        try{a.run();throw new AssertionError("Expected refusal at check "+(checks+1));}
        catch(IOException|GeneralSecurityException|IllegalArgumentException expected){checks++;}
    }
    private static DeepSessionSaveRecovery.Assessment assess(DeepSessionSaveRecovery.Receipt receipt,
            DeepSessionCheckpointStore store,String id)throws Exception{
        var snapshot=store.read();
        if(snapshot==null)return DeepSessionSaveRecovery.inspect(receipt,id,null,null);
        byte[] data=snapshot.payload();
        try{return DeepSessionSaveRecovery.inspect(receipt,id,snapshot.revision(),data);}
        finally{Arrays.fill(data,(byte)0);}
    }
    /** Fault fixture: emulate the staging phase, holding the real store lock until killed. */
    private static void interruptedWriter(Path root)throws Exception{
        try(FileChannel channel=FileChannel.open(root.resolve("checkpoint.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
                FileLock held=channel.lock()){
            byte[] sealed=DeepSessionCheckpointCipher.seal(key(),A,NEW);
            Path staging=Files.createTempFile(root,"checkpoint-",".tmp");
            try(FileChannel out=FileChannel.open(staging,StandardOpenOption.WRITE)){
                ByteBuffer data=ByteBuffer.wrap(sealed);
                while(data.hasRemaining())if(out.write(data)<=0)throw new IOException("Fixture staging write");
                out.force(true);
            }
            System.out.println("READY "+staging.getFileName());System.out.flush();
            if(System.in.read()==-1)throw new IOException("Fixture parent closed before termination");
        }
    }
    private static void exerciseInterruptedWriter(Path root,DeepSessionCheckpointStore store,
            DeepSessionCheckpointCatalog catalog,DeepSessionOrphanCleanup cleanup,byte[] revision,boolean atCapacity)throws Exception{
        Path java=Path.of(System.getProperty("java.home"),"bin","java");
        Process child=new ProcessBuilder(java.toString(),"-cp",System.getProperty("java.class.path"),
            DeepSessionStorageIntegrationTest.class.getName(),"--staging-fixture",root.toString())
            .redirectErrorStream(true).start();
        ExecutorService reader=Executors.newSingleThreadExecutor();
        String staging;
        byte[] committed=Files.readAllBytes(root.resolve(A+".ohds"));
        try{
            Future<String> line=reader.submit(()->{
                BufferedReader in=new BufferedReader(new InputStreamReader(child.getInputStream(),StandardCharsets.UTF_8));
                return in.readLine();
            });
            String ready=line.get(15,TimeUnit.SECONDS);
            check(ready!=null&&ready.matches("READY checkpoint-[0-9]{1,20}\\.tmp"));
            staging=ready.substring(6);
            check(child.isAlive()&&Files.isRegularFile(root.resolve(staging)));
            reject(store::read);reject(()->store.verifyReviewed(revision));reject(catalog::entries);
            reject(cleanup::list);reject(()->cleanup.inspect(staging));
            check(Arrays.equals(committed,Files.readAllBytes(root.resolve(A+".ohds"))));
            child.destroyForcibly();check(child.waitFor(10,TimeUnit.SECONDS));check(!child.isAlive());
        }finally{
            if(child.isAlive()){child.destroyForcibly();child.waitFor(10,TimeUnit.SECONDS);}
            reader.shutdownNow();
        }
        // Abrupt process exit released the lock; committed data survived, staging remains.
        check(Arrays.equals(OLD,store.read().payload()));store.verifyReviewed(revision);checks++;
        check(cleanup.list().equals(List.of(staging)));
        if(atCapacity){
            check(directoryItems(root)==DeepSessionCheckpointStore.MAX_DIRECTORY_ITEMS+1);
            reject(catalog::entries);
            // Refuse another temporary allocation until the prior stage is explicitly removed.
            reject(()->store.write(revision,NEW));
            check(directoryItems(root)==DeepSessionCheckpointStore.MAX_DIRECTORY_ITEMS+1);
            check(cleanup.list().equals(List.of(staging)));
            check(Arrays.equals(committed,Files.readAllBytes(root.resolve(A+".ohds"))));
        }else check(catalog.list().equals(List.of(A,B)));
        byte[] staged=Files.readAllBytes(root.resolve(staging));
        check(Arrays.equals(NEW,DeepSessionCheckpointCipher.open(key(),A,staged)));
        var reviewed=cleanup.inspect(staging);check(reviewed.bytes==staged.length);
        cleanup.discardReviewed(reviewed);check(cleanup.list().isEmpty());
        check(Arrays.equals(committed,Files.readAllBytes(root.resolve(A+".ohds"))));
        check(catalog.list().equals(List.of(A,B)));
    }
    private static long directoryItems(Path root)throws IOException{
        try(java.util.stream.Stream<Path> entries=Files.list(root)){return entries.count();}
    }
    /** A full directory may use one transient staging slot; recovery must remain bounded. */
    private static void directoryBoundary()throws Exception{
        Path root=Files.createTempDirectory("deep-storage-boundary").toRealPath();
        try{
            for(int i=0;i<DeepSessionCheckpointStore.MAX_DIRECTORY_ITEMS-3;i++)
                Files.write(root.resolve("unrelated-"+i),new byte[]{7});
            var store=new DeepSessionCheckpointStore(root.toFile(),A,key());
            var separate=new DeepSessionCheckpointStore(root.toFile(),B,key());
            var catalog=new DeepSessionCheckpointCatalog(root.toFile());
            var cleanup=new DeepSessionOrphanCleanup(root.toFile());
            byte[] revision=store.write(null,OLD),other=separate.write(null,OTHER);
            check(directoryItems(root)==DeepSessionCheckpointStore.MAX_DIRECTORY_ITEMS);
            revision=store.write(revision,OLD); // Exact replacement at full capacity remains usable.
            check(Arrays.equals(OLD,store.read().payload()));
            exerciseInterruptedWriter(root,store,catalog,cleanup,revision,true);
            check(directoryItems(root)==DeepSessionCheckpointStore.MAX_DIRECTORY_ITEMS);
            byte[] next=store.write(revision,NEW);
            store.verifyReviewed(next);check(Arrays.equals(NEW,store.read().payload()));
            var extra=new DeepSessionCheckpointStore(root.toFile(),"2123456789abcdef0123456789abcdef",key());
            reject(()->extra.write(null,OTHER));check(extra.read()==null);
            byte[] committed=Files.readAllBytes(root.resolve(A+".ohds"));
            Path stage=root.resolve("checkpoint-1.tmp"),unknown=root.resolve("unrelated-overflow");
            Files.write(stage,new byte[]{9});
            check(cleanup.list().equals(List.of("checkpoint-1.tmp")));
            Files.createFile(unknown); // 1026 is outside the one-slot recovery allowance.
            reject(cleanup::list);check(Files.readAllBytes(stage)[0]==9&&Files.exists(unknown));
            Files.delete(unknown);
            cleanup.discardReviewed(cleanup.inspect("checkpoint-1.tmp"));
            check(directoryItems(root)==DeepSessionCheckpointStore.MAX_DIRECTORY_ITEMS);
            Files.createFile(unknown); // 1025 without an eligible staging file remains refused.
            reject(cleanup::list);check(Files.exists(unknown));Files.delete(unknown);
            Files.write(stage,new byte[DeepSessionCheckpointCipher.MAX_SEALED_BYTES+1]);
            reject(cleanup::list);check(Files.exists(stage));Files.delete(stage);
            Files.createSymbolicLink(stage,root.resolve(A+".ohds"));
            reject(cleanup::list);check(Files.isSymbolicLink(stage));Files.delete(stage);
            check(cleanup.list().isEmpty()&&catalog.list().equals(List.of(A,B)));
            check(Arrays.equals(committed,Files.readAllBytes(root.resolve(A+".ohds"))));
            separate.verifyReviewed(other);check(Arrays.equals(OTHER,separate.read().payload()));
            boolean unrelatedIntact=true;
            for(int i=0;i<DeepSessionCheckpointStore.MAX_DIRECTORY_ITEMS-3;i++)
                unrelatedIntact&=Arrays.equals(new byte[]{7},Files.readAllBytes(root.resolve("unrelated-"+i)));
            check(unrelatedIntact&&directoryItems(root)==DeepSessionCheckpointStore.MAX_DIRECTORY_ITEMS);
        }finally{
            try(java.util.stream.Stream<Path> paths=Files.walk(root)){
                for(Path p:paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(p);
            }
        }
    }
    public static void main(String[] args)throws Exception{
        if(args.length==2&&"--staging-fixture".equals(args[0])){interruptedWriter(Path.of(args[1]));return;}
        Path root=Files.createTempDirectory("deep-storage-integration").toRealPath();
        try{
            var store=new DeepSessionCheckpointStore(root.toFile(),A,key());
            var separate=new DeepSessionCheckpointStore(root.toFile(),B,key());
            var catalog=new DeepSessionCheckpointCatalog(root.toFile());
            var cleanup=new DeepSessionOrphanCleanup(root.toFile());
            var create=DeepSessionSaveRecovery.capture(A,null,OLD);
            check(assess(create,store,A).outcome==DeepSessionSaveRecovery.Outcome.NOT_COMMITTED);
            byte[] first=store.write(null,OLD),other=separate.write(null,OTHER);
            check(catalog.list().equals(List.of(A,B))&&cleanup.list().isEmpty());
            check(Arrays.equals(first,assess(create,store,A).revision()));
            var update=DeepSessionSaveRecovery.capture(A,first,NEW);
            check(assess(update,store,A).outcome==DeepSessionSaveRecovery.Outcome.NOT_COMMITTED);
            exerciseInterruptedWriter(root,store,catalog,cleanup,first,false);
            check(assess(update,store,A).outcome==DeepSessionSaveRecovery.Outcome.NOT_COMMITTED);
            var stale=catalog.inspect(A);byte[] next=store.write(first,NEW);
            var recovered=assess(update,store,A);
            check(recovered.outcome==DeepSessionSaveRecovery.Outcome.SAVED&&Arrays.equals(next,recovered.revision()));
            reject(()->store.verifyReviewed(first));reject(()->store.write(first,OLD));reject(()->catalog.discardReviewed(stale));
            store.verifyReviewed(next);check(Arrays.equals(NEW,store.read().payload()));
            byte[] third=store.write(next,OTHER);
            check(assess(update,store,A).outcome==DeepSessionSaveRecovery.Outcome.CONFLICT);
            reject(()->store.verifyReviewed(next));
            byte[] wrong=new byte[32];wrong[0]=1;
            var wrongKey=new DeepSessionCheckpointStore(root.toFile(),A,new SecretKeySpec(wrong,"AES"));
            reject(()->wrongKey.verifyReviewed(third));reject(()->assess(update,wrongKey,A));
            Path committed=root.resolve(A+".ohds");byte[] bad=Files.readAllBytes(committed);bad[bad.length-1]^=1;
            Files.write(committed,bad);reject(store::read);reject(()->assess(update,store,A));
            check(Arrays.equals(bad,Files.readAllBytes(committed)));
            // The catalog describes file structure, never authenticates it.
            var damaged=catalog.entries().stream().filter(e->e.workspace.equals(A)).findFirst().orElseThrow();
            check(damaged.sizeState==DeepSessionCheckpointCatalog.SizeState.UNVERIFIED&&damaged.canReviewDiscard());
            var reviewed=catalog.inspect(A);catalog.discardReviewed(reviewed);
            check(store.read()==null&&catalog.list().equals(List.of(B)));
            check(assess(update,store,A).outcome==DeepSessionSaveRecovery.Outcome.CONFLICT);
            separate.verifyReviewed(other);check(Arrays.equals(OTHER,separate.read().payload()));
            reject(()->catalog.discardReviewed(reviewed));
            check(cleanup.list().isEmpty());
        }finally{
            try(java.util.stream.Stream<Path> paths=Files.walk(root)){
                for(Path p:paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(p);
            }
        }
        directoryBoundary();
        System.out.println("PASS: "+checks+" cross-module private storage assertions (including abrupt host subprocess termination and bounded full-directory recovery)");
    }
}
