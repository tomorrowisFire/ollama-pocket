package com.ollamapocket.app;

/** One-shot request ownership. Only worker dispatch mutates off the UI thread. No credentials retained. */
final class CloudRequestLifecycle {
    enum Cancellation { NONE, BEFORE_SEND, AFTER_DISPATCH }
    private enum State { QUEUED, DISPATCHED, CLOSED }
    static final class Attempt {
        private final String scope;
        private final double inputRate,outputRate;
        private State state=State.QUEUED;
        private Attempt(String scope,double inputRate,double outputRate){
            this.scope=scope;this.inputRate=inputRate;this.outputRate=outputRate;
        }
    }
    private final CloudUsageLedger ledger;
    private Attempt active;
    CloudRequestLifecycle(CloudUsageLedger ledger){
        if(ledger==null)throw new IllegalArgumentException("Missing usage ledger");this.ledger=ledger;
    }
    synchronized Attempt prepare(String scope,double inputRate,double outputRate){
        if(active!=null||!ledger.canTrack(scope))return null;
        active=new Attempt(scope,inputRate,outputRate);return active;
    }
    /** Claim immediately before streamReply may write the HTTP request body. */
    synchronized boolean dispatch(Attempt attempt){
        if(attempt==null||active!=attempt||attempt.state!=State.QUEUED||Thread.currentThread().isInterrupted())return false;
        attempt.state=State.DISPATCHED;return true;
    }
    synchronized boolean acceptsPartial(Attempt attempt){
        return attempt!=null&&active==attempt&&attempt.state==State.DISPATCHED;
    }
    /** Called on the UI thread; closing is atomic with accounting, including duplicate/late callbacks. */
    synchronized boolean finish(Attempt attempt,long input,long output){
        if(attempt==null||active!=attempt||attempt.state==State.CLOSED)return false;
        // Factory or scheduling failures before dispatch have no sent request to account for.
        if(attempt.state==State.QUEUED&&(input>=0||output>=0))return false;
        boolean dispatched=attempt.state==State.DISPATCHED;
        attempt.state=State.CLOSED;active=null;
        if(dispatched)ledger.record(attempt.scope,input,output,attempt.inputRate,attempt.outputRate);
        return true;
    }
    synchronized Cancellation cancel(){
        Attempt attempt=active;
        if(attempt==null)return Cancellation.NONE;
        boolean dispatched=attempt.state==State.DISPATCHED;
        attempt.state=State.CLOSED;active=null;
        if(dispatched){
            // Completion after cancellation cannot overwrite uncertain usage or account twice.
            ledger.record(attempt.scope,-1,-1,-1,-1);
            return Cancellation.AFTER_DISPATCH;
        }
        return Cancellation.BEFORE_SEND;
    }
}
