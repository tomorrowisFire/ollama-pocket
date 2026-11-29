package com.ollamapocket.app;

/** One bounded in-memory copy across an explicitly armed picker. Contains no Android objects or URI. */
final class CodeExportRecovery {
    static final long MAX_AGE_MS=300_000L;
    static final class Ticket { private Ticket(){} }
    private enum Phase { PICKER,WRITING,READY }
    private static final class Slot {
        final Ticket ticket=new Ticket();
        final Object owner,context;
        final CodeArtifactReview.Copy copy;
        final long armedAt;
        Phase phase=Phase.PICKER;
        boolean paused;
        Slot(Object owner,Object context,CodeArtifactReview.Copy copy,long now){
            this.owner=owner;this.context=context;this.copy=copy;armedAt=now;
        }
    }
    private Slot slot;
    synchronized Ticket arm(Object owner,Object context,CodeArtifactReview.Copy copy,long now){
        slot=null;
        if(owner==null||context==null||copy==null||now<0)
            throw new IllegalArgumentException("Missing code export owner");
        slot=new Slot(owner,context,copy,now);return slot.ticket;
    }
    private boolean current(Ticket ticket,Object owner,Object context,long now){
        if(slot==null||ticket==null||slot.ticket!=ticket)return false;
        if(owner!=slot.owner||context!=slot.context||now<slot.armedAt||now<0||now-slot.armedAt>=MAX_AGE_MS){
            slot=null;return false;
        }
        return true;
    }
    /** Exactly the first pause while this picker is pending has an exception. */
    synchronized boolean pause(Ticket ticket,Object owner,Object context,long now){
        if(!current(ticket,owner,context,now))return false;
        if(slot.phase==Phase.PICKER&&!slot.paused){slot.paused=true;return true;}
        slot=null;return false;
    }
    /** Only a result after the armed pause may allow a write or a new-session recovery. */
    synchronized boolean pickerResult(Ticket ticket,Object owner,Object context,boolean selected,long now){
        if(!current(ticket,owner,context,now))return false;
        if(slot.phase!=Phase.PICKER||!slot.paused){slot=null;return false;}
        slot.phase=selected?Phase.WRITING:Phase.READY;return true;
    }
    synchronized boolean canWrite(Ticket ticket,Object owner,Object context,long now){
        return current(ticket,owner,context,now)&&slot.phase==Phase.WRITING;
    }
    synchronized boolean written(Ticket ticket,Object owner,Object context,boolean success,long now){
        if(!current(ticket,owner,context,now))return false;
        if(slot.phase!=Phase.WRITING){slot=null;return false;}
        if(success)slot=null;else slot.phase=Phase.READY;
        return true;
    }
    synchronized boolean ready(Ticket ticket,Object owner,Object context,long now){
        return current(ticket,owner,context,now)&&slot.phase==Phase.READY;
    }
    synchronized CodeArtifactReview.Copy take(Ticket ticket,Object owner,Object context,long now){
        if(!ready(ticket,owner,context,now))return null;
        CodeArtifactReview.Copy copy=slot.copy;slot=null;return copy;
    }
    synchronized long remaining(Ticket ticket,Object owner,Object context,long now){
        return current(ticket,owner,context,now)?MAX_AGE_MS-(now-slot.armedAt):0L;
    }
    synchronized void cancel(Ticket ticket){if(slot!=null&&slot.ticket==ticket)slot=null;}
}
