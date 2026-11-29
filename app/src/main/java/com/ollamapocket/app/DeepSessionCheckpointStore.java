package com.ollamapocket.app;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.Arrays;
import javax.crypto.SecretKey;

/** Private encrypted checkpoint storage. The caller supplies a dedicated no-backup directory and key. */
final class DeepSessionCheckpointStore {
    static final int MAX_ENTRIES=100,MAX_DIRECTORY_ITEMS=1024;
    private static final Object LOCK=new Object();
    private final Path root,file,lockFile;
    private final String workspace;
    private final SecretKey key;
    static final class Snapshot {
        private final byte[] payload,revision;
        private Snapshot(byte[] payload,byte[] revision){this.payload=payload;this.revision=revision;}
        byte[] payload(){return payload.clone();}
        byte[] revision(){return revision.clone();}
    }
    DeepSessionCheckpointStore(File directory,String workspace,SecretKey key)throws IOException{
        if(directory==null||workspace==null||!workspace.matches("[a-f0-9]{32}")||key==null)
            throw new IllegalArgumentException("Checkpoint identity");
        root=directory.toPath().toAbsolutePath().normalize();
        this.workspace=workspace;this.key=key;
        file=root.resolve(workspace+".ohds");lockFile=root.resolve("checkpoint.lock");
        checkRoot();
    }
    private void checkRoot()throws IOException{
        if(!Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS)||!root.toFile().getCanonicalFile().equals(root.toFile()))
            throw new IOException("Invalid checkpoint directory");
    }
    static void checkInterrupted()throws java.io.InterruptedIOException{
        if(Thread.currentThread().isInterrupted())
            throw new java.io.InterruptedIOException("Checkpoint operation cancelled before publication");
    }
    private interface Operation<T>{T run()throws Exception;}
    private <T>T locked(Operation<T> operation)throws Exception{
        checkInterrupted();
        synchronized(LOCK){
            checkInterrupted();checkRoot();
            try(FileChannel channel=FileChannel.open(lockFile,StandardOpenOption.CREATE,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)){
                if(!Files.isRegularFile(lockFile,LinkOption.NOFOLLOW_LINKS))throw new IOException("Invalid checkpoint lock");
                FileLock lock;
                try{lock=channel.tryLock();}catch(OverlappingFileLockException e){throw new IOException("Checkpoint busy",e);}
                if(lock==null)throw new IOException("Checkpoint busy");
                try(FileLock held=lock){checkInterrupted();return operation.run();}
            }
        }
    }
    private byte[] readSealed()throws IOException{
        BasicFileAttributes attr;
        try{attr=Files.readAttributes(file,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);}
        catch(NoSuchFileException e){return null;}
        if(!attr.isRegularFile()||attr.size()<1||attr.size()>DeepSessionCheckpointCipher.MAX_SEALED_BYTES)
            throw new IOException("Invalid checkpoint file");
        try(FileChannel ch=FileChannel.open(file,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)){
            if(ch.size()!=attr.size())throw new IOException("Checkpoint changed");
            ByteBuffer data=ByteBuffer.allocate((int)attr.size());
            while(data.hasRemaining())if(ch.read(data)<=0)throw new IOException("Truncated checkpoint");
            if(ch.read(ByteBuffer.allocate(1))!=-1)throw new IOException("Checkpoint grew");
            return data.array();
        }
    }
    private static byte[] digest(byte[] data)throws Exception{return MessageDigest.getInstance("SHA-256").digest(data);}
    /** Admission is checked under the same lock as publication, not by a racy UI count. */
    private void requireCreateCapacity()throws IOException{
        int seen=0,records=0;
        try(DirectoryStream<Path> entries=Files.newDirectoryStream(root)){
            for(Path entry:entries){
                if(++seen>=MAX_DIRECTORY_ITEMS)throw new IOException("Checkpoint directory limit");
                if(entry.getFileName().toString().matches("[a-f0-9]{32}\\.ohds")&&
                        Files.readAttributes(entry,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).isRegularFile()&&
                        ++records>=MAX_ENTRIES)throw new IOException("Private session limit");
            }
        }
    }
    /** A replacement may use one recoverable transient slot, never accumulate another after a crash. */
    private void requireStagingCapacity()throws IOException{
        int seen=0;
        try(DirectoryStream<Path> entries=Files.newDirectoryStream(root)){
            for(Path ignored:entries)if(++seen>MAX_DIRECTORY_ITEMS)
                throw new IOException("Checkpoint directory limit");
        }
    }
    /** A null revision means create only; replacements and deletions require the exact reviewed ciphertext revision. */
    private void requireRevision(byte[] expected)throws Exception{
        byte[] old=readSealed();
        if(old==null){if(expected!=null)throw new IOException("Stale checkpoint revision");return;}
        if(expected==null||!MessageDigest.isEqual(expected,digest(old)))throw new IOException("Stale checkpoint revision");
        byte[] checked=DeepSessionCheckpointCipher.open(key,workspace,old);
        Arrays.fill(checked,(byte)0);
    }
    private static byte[] revisionCopy(byte[] revision){
        if(revision!=null&&revision.length!=32)throw new IllegalArgumentException("Checkpoint revision");
        return revision==null?null:revision.clone();
    }
    Snapshot read()throws Exception{
        return locked(()->{
            byte[] sealed=readSealed();
            return sealed==null?null:new Snapshot(DeepSessionCheckpointCipher.open(key,workspace,sealed),digest(sealed));
        });
    }
    /** Reauthenticate the exact reviewed copy without publishing plaintext or mutating storage. */
    void verifyReviewed(byte[] expected)throws Exception{
        byte[] revision=revisionCopy(expected);
        if(revision==null)throw new IllegalArgumentException("Review required for restore");
        locked(()->{requireRevision(revision);return null;});
    }
    /** Never truncate the committed file. No non-atomic fallback. On an uncertain post-move error, reread before retrying. */
    byte[] write(byte[] expected,byte[] payload)throws Exception{
        checkInterrupted();
        byte[] revision=revisionCopy(expected);
        if(payload==null||payload.length<1||payload.length>DeepSessionCheckpointCipher.MAX_PLAIN_BYTES)
            throw new IllegalArgumentException("Checkpoint payload");
        // Capture the admitted bytes before waiting for the storage monitor.
        // The caller may reuse its buffer after admission; never seal that later state.
        byte[] snapshot=payload.clone();
        try{return locked(()->{
            requireRevision(revision);
            if(revision==null)requireCreateCapacity();
            else requireStagingCapacity();
            checkInterrupted();
            byte[] sealed=DeepSessionCheckpointCipher.seal(key,workspace,snapshot);
            byte[] wanted=digest(sealed);
            Path temp=Files.createTempFile(root,"checkpoint-",".tmp");
            try{
                try(FileChannel ch=FileChannel.open(temp,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)){
                    ByteBuffer data=ByteBuffer.wrap(sealed);
                    while(data.hasRemaining())if(ch.write(data)<=0)throw new IOException("Checkpoint short write");
                    ch.force(true);
                }
                // The atomic move is the publication boundary. Once it runs, cancellation
                // cannot imply rollback; existing uncertain-save inspection remains authoritative.
                checkInterrupted();
                Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                byte[] actual=readSealed();
                if(actual==null||!MessageDigest.isEqual(wanted,digest(actual)))throw new IOException("Checkpoint readback uncertain");
                return wanted;
            }finally{Files.deleteIfExists(temp);}
        });}finally{Arrays.fill(snapshot,(byte)0);}
    }
    void delete(byte[] expected)throws Exception{
        byte[] revision=revisionCopy(expected);
        if(revision==null)throw new IllegalArgumentException("Review required for deletion");
        locked(()->{requireRevision(revision);checkInterrupted();Files.delete(file);return null;});
    }
}
