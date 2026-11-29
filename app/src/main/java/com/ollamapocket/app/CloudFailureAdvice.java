package com.ollamapocket.app;

/** Typed failure guidance and context identity; never copies exception text, credentials or request text. */
final class CloudFailureAdvice {
    enum Cause { AUTH, RATE, PROVIDER, TIMEOUT, INCOMPLETE, CONNECTION, OTHER }
    enum Action { SETTINGS, REVIEW_CURRENT }
    private CloudFailureAdvice(){}
    static Cause classify(Throwable failure){
        if(failure instanceof CloudApi.HttpFailure){
            int code=((CloudApi.HttpFailure)failure).status;
            if(code==401||code==403)return Cause.AUTH;
            if(code==429)return Cause.RATE;
            return code>=500&&code<=599?Cause.PROVIDER:Cause.OTHER;
        }
        if(failure instanceof java.net.SocketTimeoutException)return Cause.TIMEOUT;
        if(failure instanceof CloudApi.StreamFailure)
            return ((CloudApi.StreamFailure)failure).incomplete?Cause.INCOMPLETE:Cause.OTHER;
        if(failure instanceof java.net.SocketException||failure instanceof java.net.UnknownHostException||
                failure instanceof javax.net.ssl.SSLException)return Cause.CONNECTION;
        return Cause.OTHER;
    }
    static Action action(Cause cause){return cause==Cause.AUTH?Action.SETTINGS:Action.REVIEW_CURRENT;}
    static final class Ticket {
        final Cause cause;
        private final CloudApi.Provider provider;
        private final String model;
        private final CloudHistory.Session session;
        private final long revision,request;
        private Ticket(Cause cause,CloudApi.Provider provider,String model,CloudHistory.Session session,long revision,long request){
            this.cause=cause;this.provider=provider;this.model=model;this.session=session;this.revision=revision;this.request=request;
        }
    }
    /** The UI uses this same owner before showing advice and before invoking its explicit action. */
    static final class Session {
        private Ticket active;
        Ticket record(Cause cause,CloudApi.Provider provider,String model,CloudHistory.Session session,long revision,long request){
            if(cause==null||provider==null||model==null||model.isEmpty()||session==null||revision<0)
                throw new IllegalArgumentException("Missing failure context");
            active=new Ticket(cause,provider,model,session,revision,request);return active;
        }
        boolean available(Ticket ticket,CloudApi.Provider provider,String model,CloudHistory history,String scope,long request,boolean uiReady){
            if(ticket==null||ticket!=active)return false;
            boolean current=false;
            try{current=uiReady&&ticket.provider==provider&&ticket.model.equals(model)&&ticket.request==request&&history!=null&&
                history.isCurrent(scope,model,ticket.session,ticket.revision);}
            catch(RuntimeException invalid){ /* Missing/invalid context is stale. */ }
            if(!current)active=null;
            return current;
        }
        /** Only user activation calls this. REVIEW_CURRENT opens preparation, never a saved send operation. */
        boolean perform(Ticket ticket,CloudApi.Provider provider,String model,CloudHistory history,String scope,long request,boolean uiReady,
                        Runnable settings,Runnable reviewCurrent){
            if(settings==null||reviewCurrent==null||!available(ticket,provider,model,history,scope,request,uiReady))return false;
            active=null;
            if(action(ticket.cause)==Action.SETTINGS)settings.run();else reviewCurrent.run();
            return true;
        }
        void clear(){active=null;}
    }
}
