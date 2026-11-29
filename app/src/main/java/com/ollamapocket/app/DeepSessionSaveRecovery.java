package com.ollamapocket.app;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** An in-memory receipt for one explicitly reviewed save. Never retries or writes a checkpoint. */
final class DeepSessionSaveRecovery {
    private static final int MAX_PAYLOAD=2*1024*1024;
    enum Outcome { SAVED, NOT_COMMITTED, CONFLICT }
    static final class Receipt {
        final String workspace;
        private final byte[] expected,digest;
        private Receipt(String workspace,byte[] expected,byte[] digest){
            this.workspace=workspace;this.expected=expected;this.digest=digest;
        }
    }
    static final class Assessment {
        final Outcome outcome;
        private final byte[] revision;
        private Assessment(Outcome outcome,byte[] revision){this.outcome=outcome;this.revision=revision;}
        byte[] revision(){return revision==null?null:revision.clone();}
    }
    private DeepSessionSaveRecovery(){}
    private static void require(boolean valid){if(!valid)throw new IllegalArgumentException("Save recovery identity");}
    private static byte[] digest(byte[] payload){
        require(payload!=null&&payload.length>0&&payload.length<=MAX_PAYLOAD);
        try{return MessageDigest.getInstance("SHA-256").digest(payload);}
        catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    static Receipt capture(String workspace,byte[] expected,byte[] payload){
        require(workspace!=null&&workspace.matches("[a-f0-9]{32}")&&(expected==null||expected.length==32));
        return new Receipt(workspace,expected==null?null:expected.clone(),digest(payload));
    }
    /** The caller must supply only an authenticated current snapshot, or two nulls for absence.
     * A matching payload is already saved, not evidence that the latest write ran. An unchanged
     * base or absent create target permits a separate reviewed save; conflict never permits one. */
    static Assessment inspect(Receipt receipt,String workspace,byte[] revision,byte[] payload){
        require(receipt!=null&&receipt.workspace.equals(workspace));
        require((revision==null)==(payload==null)&&(revision==null||revision.length==32));
        if(revision==null)return new Assessment(receipt.expected==null?Outcome.NOT_COMMITTED:Outcome.CONFLICT,null);
        if(MessageDigest.isEqual(receipt.digest,digest(payload)))return new Assessment(Outcome.SAVED,revision.clone());
        if(receipt.expected!=null&&MessageDigest.isEqual(receipt.expected,revision))
            return new Assessment(Outcome.NOT_COMMITTED,null);
        return new Assessment(Outcome.CONFLICT,null);
    }
}
