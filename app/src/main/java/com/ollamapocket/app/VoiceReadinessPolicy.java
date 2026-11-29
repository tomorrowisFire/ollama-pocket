package com.ollamapocket.app;

import java.util.Locale;
import java.util.Set;

/** Read-only observations: candidates are not proof of successful synthesis or engine behavior. */
final class VoiceReadinessPolicy {
    static final long CHECK_MILLIS=15_000L;
    enum Data { UNKNOWN, MISSING, PRESENT_UNVERIFIED, INSTALLED }
    enum App { UNKNOWN, MISSING, REVIEW_INSTALL, DISABLED, LANGUAGE_UNSUPPORTED, PLATFORM_UNSUPPORTED, INSTALLED }
    enum SystemVoice { CHECKING, INITIALIZATION_FAILED, UNKNOWN, NO_MATCH, NETWORK_ONLY, MISSING_DATA, OFFLINE_CANDIDATE }
    enum Route { NONE, APP_DATA_CANDIDATE, SYSTEM_OFFLINE_CANDIDATE }
    enum Failure { NONE, SETUP, INITIALIZATION, TIMEOUT, OFFLINE_UNAVAILABLE, SELECTION, PLAYBACK }

    private VoiceReadinessPolicy(){}
    static App app(Locale target,int sdk,boolean ttsEnabled,boolean meloEnabled,Data data){
        String language=NeuralTtsPolicy.language(target);
        if(language.isEmpty())return App.LANGUAGE_UNSUPPORTED;
        if(sdk<27)return App.PLATFORM_UNSUPPORTED;
        if("zh".equals(language)?!meloEnabled:!ttsEnabled)return App.DISABLED;
        if(data==null||data==Data.UNKNOWN)return App.UNKNOWN;
        switch(data){
            case INSTALLED:return App.INSTALLED;
            case MISSING:return App.MISSING;
            default:return App.REVIEW_INSTALL;
        }
    }
    static boolean traditional(Locale target){
        return target!=null&&VoiceInteractionPolicy.localeRank(Locale.TRADITIONAL_CHINESE,target)>=1;
    }
    /** Aggregate metadata without retaining a list of engine voices. Unknown observations fail closed. */
    static final class SystemScan {
        private final Locale target;
        private boolean found,unknown,missing,network;
        SystemScan(Locale target){if(target==null)throw new IllegalArgumentException("Voice target");this.target=target;}
        void unavailable(){unknown=true;}
        void accept(String name,Locale locale,boolean networkRequired,Set<String> features){
            if(locale==null){unknown=true;return;}
            int rank=VoiceInteractionPolicy.localeRank(target,locale);
            if(rank<1)return;
            if(VoiceOfflinePolicy.eligible(name,rank,networkRequired,features)){found=true;return;}
            if(name==null||name.trim().isEmpty()||features==null){unknown=true;return;}
            if(networkRequired){network=true;return;}
            if(features.contains(VoiceOfflinePolicy.NOT_INSTALLED))missing=true;
            else unknown=true;
        }
        SystemVoice result(){
            if(found)return SystemVoice.OFFLINE_CANDIDATE;
            if(unknown)return SystemVoice.UNKNOWN;
            if(missing)return SystemVoice.MISSING_DATA;
            return network?SystemVoice.NETWORK_ONLY:SystemVoice.NO_MATCH;
        }
    }
    static final class Snapshot {
        final Locale target;
        final App app;
        final SystemVoice system;
        final Route route;
        Snapshot(Locale target,App app,SystemVoice system){
            if(target==null||app==null||system==null)throw new IllegalArgumentException("Voice observation");
            if(app==App.INSTALLED&&NeuralTtsPolicy.language(target).isEmpty())throw new IllegalArgumentException("Unsupported app voice");
            this.target=target;this.app=app;this.system=system;
            route=app==App.INSTALLED?Route.APP_DATA_CANDIDATE:
                system==SystemVoice.OFFLINE_CANDIDATE?Route.SYSTEM_OFFLINE_CANDIDATE:Route.NONE;
        }
        boolean checking(){return route==Route.NONE&&system==SystemVoice.CHECKING;}
        boolean manageAppData(){return app==App.MISSING||app==App.REVIEW_INSTALL||app==App.DISABLED||app==App.UNKNOWN;}
        boolean deviceSettings(){return route!=Route.APP_DATA_CANDIDATE&&system!=SystemVoice.CHECKING&&system!=SystemVoice.OFFLINE_CANDIDATE;}
    }
    /** The production initialization and metadata callbacks use these exact tickets. */
    static final class Session {
        static final class Ticket {
            final Locale target;
            private final long started;
            private Ticket(Locale target,long started){this.target=target;this.started=started;}
        }
        private Ticket active;
        private Snapshot snapshot;
        private Failure failure=Failure.NONE;
        Ticket begin(Locale target,long now){
            if(target==null||now<0)throw new IllegalArgumentException("Voice check request");
            active=new Ticket(target,now);snapshot=null;failure=Failure.NONE;return active;
        }
        boolean owns(Ticket ticket){return ticket!=null&&ticket==active;}
        boolean publish(Ticket ticket,Snapshot value,long now){
            if(!owns(ticket)||value==null||!ticket.target.equals(value.target)||expire(ticket,now)||failure!=Failure.NONE)return false;
            snapshot=value;return true;
        }
        boolean fail(Ticket ticket,Failure reason){
            if(!owns(ticket)||reason==null||reason==Failure.NONE||failure!=Failure.NONE)return false;
            failure=reason;return true;
        }
        boolean expire(Ticket ticket,long now){
            if(!owns(ticket))return true;
            if(failure==Failure.NONE&&(snapshot==null||snapshot.checking())&&
                    (now<ticket.started||now-ticket.started>=CHECK_MILLIS))failure=Failure.TIMEOUT;
            return failure!=Failure.NONE;
        }
        Snapshot snapshot(){return snapshot;}
        Failure failure(){return failure;}
        boolean checking(){return active!=null&&failure==Failure.NONE&&(snapshot==null||snapshot.checking());}
        void cancel(){active=null;snapshot=null;failure=Failure.NONE;}
    }
}
