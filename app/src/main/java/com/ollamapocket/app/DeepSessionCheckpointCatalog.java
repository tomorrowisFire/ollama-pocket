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

/** Lists private encrypted session IDs and enables exact, explicitly reviewed discard.
 * Never decrypts, creates keys, restores access, or silently repairs a damaged checkpoint. */
final class DeepSessionCheckpointCatalog {
    static final int MAX_ENTRIES=100,MAX_DIRECTORY_ITEMS=1024;
    private final Path root;
    enum SizeState { UNVERIFIED, TOO_SHORT, TOO_LARGE }
    /** Filesystem metadata only; no claim of authentication, content or restore success. */
    static final class Entry {
        final String workspace;
        final long bytes,modifiedMillis;
        final SizeState sizeState;
        private Entry(String workspace,long bytes,long modifiedMillis){
            this.workspace=workspace;this.bytes=bytes;this.modifiedMillis=modifiedMillis;
            sizeState=bytes<DeepSessionCheckpointCipher.MIN_SEALED_BYTES?SizeState.TOO_SHORT:
                bytes>DeepSessionCheckpointCipher.MAX_SEALED_BYTES?SizeState.TOO_LARGE:SizeState.UNVERIFIED;
        }
        boolean canRestore(){return sizeState==SizeState.UNVERIFIED;}
        boolean canReviewDiscard(){return sizeState!=SizeState.TOO_LARGE;}
    }
    static final class Review {
        final String workspace;
        final long bytes;
        private final Path root;
        private final byte[] digest;
        private Review(Path root,String workspace,long bytes,byte[] digest){
            this.root=root;this.workspace=workspace;this.bytes=bytes;this.digest=digest;
        }
    }
    DeepSessionCheckpointCatalog(File directory)throws IOException{
        if(directory==null)throw new IllegalArgumentException("Checkpoint root");
        root=directory.toPath().toAbsolutePath().normalize();checkRoot();
    }
    private void checkRoot()throws IOException{
        if(!Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS)||!root.toFile().getCanonicalFile().equals(root.toFile()))
            throw new IOException("Invalid checkpoint directory");
    }
    private Path path(String workspace){
        if(workspace==null||!workspace.matches("[a-f0-9]{32}"))throw new IllegalArgumentException("Checkpoint identity");
        return root.resolve(workspace+".ohds");
    }
    private interface Operation<T>{T run()throws Exception;}
    private <T>T locked(Operation<T> op)throws Exception{
        DeepSessionCheckpointStore.checkInterrupted();
        checkRoot();Path lockPath=root.resolve("checkpoint.lock");
        try(FileChannel ch=FileChannel.open(lockPath,StandardOpenOption.CREATE,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)){
            if(!Files.isRegularFile(lockPath,LinkOption.NOFOLLOW_LINKS))throw new IOException("Invalid checkpoint lock");
            FileLock lock;
            try{lock=ch.tryLock();}catch(OverlappingFileLockException e){throw new IOException("Checkpoint busy",e);}
            if(lock==null)throw new IOException("Checkpoint busy");
            try(FileLock held=lock){DeepSessionCheckpointStore.checkInterrupted();checkRoot();return op.run();}
        }
    }
    /** Most recently modified first, deterministic full-ID tie break. No decryption or index write. */
    List<Entry> entries()throws Exception{
        return locked(()->{
            List<Entry> rows=new ArrayList<>();int seen=0;
            try(DirectoryStream<Path> entries=Files.newDirectoryStream(root)){
                for(Path entry:entries){
                    DeepSessionCheckpointStore.checkInterrupted();
                    if(++seen>MAX_DIRECTORY_ITEMS)throw new IOException("Checkpoint directory limit");
                    String name=entry.getFileName().toString();
                    if(!name.matches("[a-f0-9]{32}\\.ohds"))continue;
                    BasicFileAttributes attr=Files.readAttributes(entry,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
                    if(!attr.isRegularFile())continue;
                    if(rows.size()>=MAX_ENTRIES)throw new IOException("Checkpoint catalog limit");
                    rows.add(new Entry(name.substring(0,32),attr.size(),attr.lastModifiedTime().toMillis()));
                }
            }
            rows.sort(Comparator.comparingLong((Entry e)->e.modifiedMillis).reversed().thenComparing(e->e.workspace));
            return Collections.unmodifiableList(rows);
        });
    }
    /** Preserve the existing ID-only ordering and admission contract. */
    List<String> list()throws Exception{
        List<String> ids=new ArrayList<>();
        for(Entry entry:entries())ids.add(entry.workspace);
        Collections.sort(ids);return Collections.unmodifiableList(ids);
    }
    private Review inspectLocked(String workspace)throws Exception{
        Path file=path(workspace);
        BasicFileAttributes attr=Files.readAttributes(file,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        long length=attr.size();
        if(!attr.isRegularFile()||length<0||length>DeepSessionCheckpointCipher.MAX_SEALED_BYTES)
            throw new IOException("Invalid checkpoint file");
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        try(FileChannel ch=FileChannel.open(file,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)){
            if(ch.size()!=length)throw new IOException("Checkpoint changed");
            ByteBuffer buf=ByteBuffer.allocate(8192);long left=length;
            while(left>0){
                DeepSessionCheckpointStore.checkInterrupted();
                buf.clear();buf.limit((int)Math.min(left,buf.capacity()));int n=ch.read(buf);
                if(n<=0)throw new IOException("Truncated checkpoint");
                left-=n;buf.flip();digest.update(buf);
            }
            buf.clear();buf.limit(1);if(ch.read(buf)!=-1)throw new IOException("Checkpoint grew");
        }
        return new Review(root,workspace,length,digest.digest());
    }
    Review inspect(String workspace)throws Exception{return locked(()->inspectLocked(workspace));}
    /** Recovery-only destructive path: UI must disclose loss and obtain a separate explicit confirmation.
     * A reviewed exact ciphertext can be discarded even if its key is lost. No wildcard deletion. */
    void discardReviewed(Review review)throws Exception{
        if(review==null||!root.equals(review.root))throw new IllegalArgumentException("Checkpoint review identity");
        locked(()->{
            Review current=inspectLocked(review.workspace);
            if(current.bytes!=review.bytes||!MessageDigest.isEqual(current.digest,review.digest))
                throw new IOException("Stale checkpoint review");
            DeepSessionCheckpointStore.checkInterrupted();
            Files.delete(path(review.workspace));return null;
        });
    }
}
