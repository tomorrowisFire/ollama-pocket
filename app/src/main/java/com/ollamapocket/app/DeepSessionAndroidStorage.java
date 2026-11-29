package com.ollamapocket.app;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.File;
import java.io.IOException;
import java.security.KeyStore;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/** Private storage adapter. Only a reviewed save may create the key.
 * Loading and deletion must never create a replacement for a missing key. */
final class DeepSessionAndroidStorage {
    private static final String ALIAS="onhand.deep.session.v1";
    private static final String DIRECTORY="deep-session-v1";
    private DeepSessionAndroidStorage(){}
    /** Read-only entry point for listing/review. Does not create the directory or encryption key. */
    static DeepSessionCheckpointCatalog catalog(Context context)throws IOException{
        if(context==null)throw new IllegalArgumentException("Checkpoint context");
        File parent=context.getApplicationContext().getNoBackupFilesDir();
        File root=new File(parent,DIRECTORY);
        if(!root.exists())return null;
        if(!root.isDirectory()||!root.getCanonicalFile().equals(root.getAbsoluteFile())||
                !root.getCanonicalFile().getParentFile().equals(parent.getCanonicalFile()))
            throw new IOException("Checkpoint directory unavailable");
        return new DeepSessionCheckpointCatalog(root);
    }
    /** Reviewed staging cleanup uses the same private root, without creating a key or directory. */
    static DeepSessionOrphanCleanup orphanCleanup(Context context)throws IOException{
        if(context==null)throw new IllegalArgumentException("Checkpoint context");
        File parent=context.getApplicationContext().getNoBackupFilesDir();
        File root=new File(parent,DIRECTORY);
        if(!root.exists())return null;
        if(!root.isDirectory()||!root.getCanonicalFile().equals(root.getAbsoluteFile())||
                !root.getCanonicalFile().getParentFile().equals(parent.getCanonicalFile()))
            throw new IOException("Checkpoint directory unavailable");
        return new DeepSessionOrphanCleanup(root);
    }
    static synchronized DeepSessionCheckpointStore open(Context context,String workspace,
            boolean reviewedCreate)throws Exception{
        if(context==null||workspace==null||!workspace.matches("[a-f0-9]{32}"))
            throw new IllegalArgumentException("Checkpoint identity");
        File parent=context.getApplicationContext().getNoBackupFilesDir();
        File root=new File(parent,DIRECTORY);
        if(!root.exists()&&reviewedCreate&&!root.mkdir()&&!root.isDirectory())
            throw new IOException("Checkpoint directory");
        if(!root.isDirectory()||!root.getCanonicalFile().equals(root.getAbsoluteFile())||
                !root.getCanonicalFile().getParentFile().equals(parent.getCanonicalFile()))
            throw new IOException("Checkpoint directory unavailable");
        KeyStore keys=KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        if(!keys.containsAlias(ALIAS)){
            if(!reviewedCreate)throw new IOException("Checkpoint key unavailable");
            String[] names=root.list();
            if(names==null)throw new IOException("Checkpoint directory unreadable");
            // Do not silently generate a key over orphaned encrypted records.
            for(String name:names)if(name.endsWith(".ohds")||name.endsWith(".tmp"))
                throw new IOException("Checkpoint key missing for existing data");
            KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build());
            generator.generateKey();
        }
        java.security.Key key=keys.getKey(ALIAS,null);
        if(!(key instanceof SecretKey)||!"AES".equals(key.getAlgorithm()))
            throw new IOException("Checkpoint key unavailable");
        return new DeepSessionCheckpointStore(root,workspace,(SecretKey)key);
    }
}
