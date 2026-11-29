package com.ollamapocket.app;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Bounded authenticated envelope for private deep-session checkpoints. No storage or reward grant. */
final class DeepSessionCheckpointCipher {
    static final int MAX_PLAIN_BYTES=2*1024*1024;
    private static final byte[] HEADER={'O','H','D','S',1};
    private static final int IV_BYTES=12,TAG_BYTES=16,OFFSET=HEADER.length+IV_BYTES;
    static final int MIN_SEALED_BYTES=OFFSET+TAG_BYTES+1;
    static final int MAX_SEALED_BYTES=MAX_PLAIN_BYTES+OFFSET+TAG_BYTES;
    private DeepSessionCheckpointCipher(){}

    private static byte[] scope(String workspace){
        if(workspace==null||!workspace.matches("[a-f0-9]{32}"))
            throw new IllegalArgumentException("Checkpoint workspace");
        return ("onhand/deep-session/v1/"+workspace).getBytes(StandardCharsets.US_ASCII);
    }
    static byte[] seal(SecretKey key,String workspace,byte[] payload)throws GeneralSecurityException{
        byte[] aad=scope(workspace);
        if(key==null||payload==null||payload.length<1||payload.length>MAX_PLAIN_BYTES)
            throw new IllegalArgumentException("Checkpoint payload");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key);
        byte[] iv=cipher.getIV();
        if(iv==null||iv.length!=IV_BYTES)throw new GeneralSecurityException("Checkpoint IV");
        cipher.updateAAD(HEADER);cipher.updateAAD(aad);
        byte[] encrypted=cipher.doFinal(payload);
        byte[] sealed=Arrays.copyOf(HEADER,OFFSET+encrypted.length);
        System.arraycopy(iv,0,sealed,HEADER.length,IV_BYTES);
        System.arraycopy(encrypted,0,sealed,OFFSET,encrypted.length);
        return sealed;
    }
    static byte[] open(SecretKey key,String workspace,byte[] sealed)throws GeneralSecurityException{
        byte[] aad=scope(workspace);
        if(key==null||sealed==null||sealed.length<MIN_SEALED_BYTES||sealed.length>MAX_SEALED_BYTES)
            throw new GeneralSecurityException("Checkpoint size");
        for(int i=0;i<HEADER.length;i++)if(sealed[i]!=HEADER[i])
            throw new GeneralSecurityException("Checkpoint format");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,sealed,HEADER.length,IV_BYTES));
        cipher.updateAAD(HEADER);cipher.updateAAD(aad);
        return cipher.doFinal(sealed,OFFSET,sealed.length-OFFSET);
    }
}
