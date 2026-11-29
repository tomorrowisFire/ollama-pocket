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
import java.util.*;

/** Explicit recovery of abandoned encrypted staging files. Never touches committed .ohds files. */
final class DeepSessionOrphanCleanup {
    private static final int MAX_SCAN=1024,MAX_RECOVERY_SCAN=MAX_SCAN+1,MAX_RESULTS=100;
    private final Path root;
    static final class Review {
        final String name;
        final long bytes;
        private final Path root;
        private final byte[] digest;
        private Review(Path root,String name,long bytes,byte[] digest){
            this.root=root;this.name=name;this.bytes=bytes;this.digest=digest;
        }
    }
    DeepSessionOrphanCleanup(File directory)throws IOException{
        if(directory==null)throw new IllegalArgumentException("Checkpoint root");
        root=directory.toPath().toAbsolutePath().normalize();checkRoot();
    }
    private void checkRoot()throws IOException{
        if(!Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS)||!root.toFile().getCanonicalFile().equals(root.toFile()))
            throw new IOException("Invalid checkpoint directory");
    }
    private static boolean stagingName(String name){return name!=null&&name.matches("checkpoint-[0-9]{1,20}\\.tmp");}
    private Path path(String name){
        if(!stagingName(name))throw new IllegalArgumentException("Unknown staging name");
        return root.resolve(name);
    }
    private interface Task<T>{T run()throws Exception;}
    /** Same lock as DeepSessionCheckpointStore: an active writer excludes inspection and deletion. */
    private <T>T locked(Task<T> task)throws Exception{
        checkRoot();Path lockPath=root.resolve("checkpoint.lock");
        try(FileChannel channel=FileChannel.open(lockPath,StandardOpenOption.CREATE,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)){
            if(!Files.isRegularFile(lockPath,LinkOption.NOFOLLOW_LINKS))throw new IOException("Invalid checkpoint lock");
            FileLock lock;
            try{lock=channel.tryLock();}catch(OverlappingFileLockException e){throw new IOException("Checkpoint busy",e);}
            if(lock==null)throw new IOException("Checkpoint busy");
            try(FileLock held=lock){checkRoot();return task.run();}
        }
    }
    /** Return only bounded regular staging files; never enumerate committed or unknown names.
     * One extra directory entry is allowed only when an eligible stage can be explicitly removed. */
    List<String> list()throws Exception{
        return locked(()->{
            List<String> names=new ArrayList<>();int scanned=0;
            try(DirectoryStream<Path> entries=Files.newDirectoryStream(root)){
                for(Path file:entries){
                    if(++scanned>MAX_RECOVERY_SCAN)throw new IOException("Checkpoint directory limit");
                    String name=file.getFileName().toString();
                    if(!stagingName(name))continue;
                    BasicFileAttributes attr=Files.readAttributes(file,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
                    if(!attr.isRegularFile()||attr.size()>DeepSessionCheckpointCipher.MAX_SEALED_BYTES)continue;
                    if(names.size()>=MAX_RESULTS)throw new IOException("Staging list limit");
                    names.add(name);
                }
            }
            if(scanned>MAX_SCAN&&names.isEmpty())throw new IOException("Checkpoint directory limit");
            Collections.sort(names);return Collections.unmodifiableList(names);
        });
    }
    private Review inspectLocked(String name)throws Exception{
        Path file=path(name);
        BasicFileAttributes attr=Files.readAttributes(file,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        long length=attr.size();
        if(!attr.isRegularFile()||length<0||length>DeepSessionCheckpointCipher.MAX_SEALED_BYTES)
            throw new IOException("Invalid staging file");
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        try(FileChannel channel=FileChannel.open(file,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)){
            if(channel.size()!=length)throw new IOException("Staging file changed");
            ByteBuffer buffer=ByteBuffer.allocate(8192);long remaining=length;
            while(remaining>0){
                if(Thread.currentThread().isInterrupted())throw new IOException("Inspection interrupted");
                buffer.clear();buffer.limit((int)Math.min(remaining,buffer.capacity()));
                int n=channel.read(buffer);if(n<=0)throw new IOException("Staging file truncated");
                remaining-=n;buffer.flip();digest.update(buffer);
            }
            buffer.clear();buffer.limit(1);if(channel.read(buffer)!=-1)throw new IOException("Staging file grew");
        }
        return new Review(root,name,length,digest.digest());
    }
    Review inspect(String name)throws Exception{return locked(()->inspectLocked(name));}
    /** Requires a separate user-confirmed review; never automatically cleans a directory. */
    void discardReviewed(Review review)throws Exception{
        if(review==null||!root.equals(review.root))throw new IllegalArgumentException("Staging review identity");
        locked(()->{
            Review current=inspectLocked(review.name);
            if(current.bytes!=review.bytes||!MessageDigest.isEqual(current.digest,review.digest))
                throw new IOException("Stale staging review");
            if(Thread.currentThread().isInterrupted())throw new IOException("Discard interrupted");
            Files.delete(path(review.name));return null;
        });
    }
}
