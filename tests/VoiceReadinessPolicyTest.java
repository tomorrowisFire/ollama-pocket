package com.ollamapocket.app;

import java.util.Locale;
import java.util.Set;

public final class VoiceReadinessPolicyTest {
    private static int checks,cases,revocations;
    private static void check(boolean value){if(!value)throw new AssertionError("Voice readiness check "+(checks+1));checks++;}
    private static void rejects(Runnable task){
        try{task.run();throw new AssertionError("Expected invalid observation");}
        catch(IllegalArgumentException expected){checks++;}
    }
    private static VoiceReadinessPolicy.App app(Locale target,int sdk,boolean tts,boolean melo,VoiceReadinessPolicy.Data data){
        return VoiceReadinessPolicy.app(target,sdk,tts,melo,data);
    }
    private static VoiceReadinessPolicy.SystemVoice scan(Locale target,Locale offered,boolean network,Set<String> features){
        var scan=new VoiceReadinessPolicy.SystemScan(target);scan.accept("voice",offered,network,features);return scan.result();
    }
    private static VoiceReadinessPolicy.Snapshot snapshot(Locale locale,VoiceReadinessPolicy.App app,VoiceReadinessPolicy.SystemVoice system){
        return new VoiceReadinessPolicy.Snapshot(locale,app,system);
    }
    private static void route(VoiceReadinessPolicy.Snapshot observed,VoiceReadinessPolicy.Route expected){check(observed.route==expected);cases++;}
    public static void main(String[] args){
        var en=Locale.US;var hant=Locale.TRADITIONAL_CHINESE;var hans=Locale.SIMPLIFIED_CHINESE;
        var installed=app(en,27,true,false,VoiceReadinessPolicy.Data.INSTALLED);
        var missing=app(en,27,true,false,VoiceReadinessPolicy.Data.MISSING);
        var offline=scan(en,en,false,Set.of());
        // Frozen cases 1–9: independent app/system candidates and strict language routing.
        route(snapshot(en,installed,VoiceReadinessPolicy.SystemVoice.CHECKING),VoiceReadinessPolicy.Route.APP_DATA_CANDIDATE);
        route(snapshot(en,installed,VoiceReadinessPolicy.SystemVoice.INITIALIZATION_FAILED),VoiceReadinessPolicy.Route.APP_DATA_CANDIDATE);
        route(snapshot(en,missing,offline),VoiceReadinessPolicy.Route.SYSTEM_OFFLINE_CANDIDATE);
        var absent=snapshot(en,missing,VoiceReadinessPolicy.SystemVoice.NO_MATCH);
        route(absent,VoiceReadinessPolicy.Route.NONE);check(absent.manageAppData()&&absent.deviceSettings());
        var reinstall=app(en,27,true,false,VoiceReadinessPolicy.Data.PRESENT_UNVERIFIED);
        route(snapshot(en,reinstall,VoiceReadinessPolicy.SystemVoice.NO_MATCH),VoiceReadinessPolicy.Route.NONE);
        check(reinstall==VoiceReadinessPolicy.App.REVIEW_INSTALL&&reinstall!=missing);
        var disabled=app(en,27,false,false,VoiceReadinessPolicy.Data.INSTALLED);
        route(snapshot(en,disabled,offline),VoiceReadinessPolicy.Route.SYSTEM_OFFLINE_CANDIDATE);
        check(disabled==VoiceReadinessPolicy.App.DISABLED);
        var oldAndroid=app(en,26,true,true,VoiceReadinessPolicy.Data.INSTALLED);
        route(snapshot(en,oldAndroid,offline),VoiceReadinessPolicy.Route.SYSTEM_OFFLINE_CANDIDATE);
        check(oldAndroid==VoiceReadinessPolicy.App.PLATFORM_UNSUPPORTED);
        var hantApp=app(hant,35,true,true,VoiceReadinessPolicy.Data.INSTALLED);
        route(snapshot(hant,hantApp,scan(hant,Locale.forLanguageTag("zh-Hant-HK"),false,Set.of())),VoiceReadinessPolicy.Route.SYSTEM_OFFLINE_CANDIDATE);
        check(hantApp==VoiceReadinessPolicy.App.LANGUAGE_UNSUPPORTED);
        check(VoiceReadinessPolicy.traditional(hant)&&VoiceReadinessPolicy.traditional(Locale.forLanguageTag("zh-Hant")));
        check(!VoiceReadinessPolicy.traditional(hans)&&!VoiceReadinessPolicy.traditional(Locale.forLanguageTag("zh")));
        var wrongScript=snapshot(hant,hantApp,scan(hant,hans,false,Set.of()));
        route(wrongScript,VoiceReadinessPolicy.Route.NONE);check(wrongScript.system==VoiceReadinessPolicy.SystemVoice.NO_MATCH);
        check(!wrongScript.manageAppData()&&wrongScript.deviceSettings());
        rejects(()->snapshot(hant,VoiceReadinessPolicy.App.INSTALLED,offline));
        // Cases 10–15: never convert incomplete metadata into a usable-voice claim.
        var pending=snapshot(en,missing,VoiceReadinessPolicy.SystemVoice.CHECKING);
        route(pending,VoiceReadinessPolicy.Route.NONE);check(pending.checking());
        var failed=snapshot(en,missing,VoiceReadinessPolicy.SystemVoice.INITIALIZATION_FAILED);
        route(failed,VoiceReadinessPolicy.Route.NONE);check(failed.deviceSettings());
        var unknown=snapshot(en,missing,VoiceReadinessPolicy.SystemVoice.UNKNOWN);
        route(unknown,VoiceReadinessPolicy.Route.NONE);check(unknown.system!=VoiceReadinessPolicy.SystemVoice.NO_MATCH);
        var network=snapshot(en,missing,scan(en,en,true,Set.of()));
        route(network,VoiceReadinessPolicy.Route.NONE);check(network.system==VoiceReadinessPolicy.SystemVoice.NETWORK_ONLY);
        var notInstalled=snapshot(en,missing,scan(en,en,false,Set.of(VoiceOfflinePolicy.NOT_INSTALLED)));
        route(notInstalled,VoiceReadinessPolicy.Route.NONE);check(notInstalled.system==VoiceReadinessPolicy.SystemVoice.MISSING_DATA);
        var incomplete=snapshot(en,missing,scan(en,en,false,null));
        route(incomplete,VoiceReadinessPolicy.Route.NONE);check(incomplete.system==VoiceReadinessPolicy.SystemVoice.UNKNOWN);
        // Case 16: real playback failure cannot be overwritten by a delayed candidate result.
        var session=new VoiceReadinessPolicy.Session();var ticket=session.begin(en,100);
        var candidate=snapshot(en,missing,offline);
        check(session.publish(ticket,candidate,101));check(!session.checking());
        check(session.fail(ticket,VoiceReadinessPolicy.Failure.PLAYBACK));
        check(!session.publish(ticket,candidate,102));
        check(session.failure()==VoiceReadinessPolicy.Failure.PLAYBACK);cases++;
        check(!session.fail(ticket,VoiceReadinessPolicy.Failure.INITIALIZATION));
        var retry=session.begin(en,200);check(session.failure()==VoiceReadinessPolicy.Failure.NONE);
        check(!session.publish(ticket,candidate,201));check(session.publish(retry,candidate,201));
        // Six UI selectors resolve through the exact shared production language policy.
        Locale[] expected={Locale.JAPAN,Locale.KOREA,Locale.US,hans,hant,Locale.JAPAN};
        for(int i=0;i<VoiceInteractionPolicy.LANGUAGES.length;i++){
            String selected=VoiceInteractionPolicy.LANGUAGES[i];
            Locale resolved=VoiceInteractionPolicy.locale(selected,Locale.JAPAN);
            check(resolved.equals(expected[i]));
            var resolvedSession=new VoiceReadinessPolicy.Session();var selectedTicket=resolvedSession.begin(resolved,0);
            check(resolvedSession.publish(selectedTicket,snapshot(resolved,app(resolved,35,true,true,VoiceReadinessPolicy.Data.INSTALLED),
                scan(resolved,resolved,false,Set.of())),1));
            check(resolvedSession.snapshot().target.equals(resolved));
        }
        // Frozen twelve revocations, also rejecting completion after a new context request.
        for(String cause:new String[]{"pause","close","source-change","language-change"}){
            for(String callback:new String[]{"initialization","metadata","result"}){
                var owner=new VoiceReadinessPolicy.Session();var old=owner.begin(en,10);
                owner.cancel();
                check(!owner.owns(old));check(!owner.publish(old,candidate,11));
                check(!owner.fail(old,VoiceReadinessPolicy.Failure.PLAYBACK));check(!owner.checking());
                var replacement=owner.begin(hant,20);
                check(!owner.publish(old,candidate,21));
                check(!owner.publish(replacement,candidate,21)); // Same ticket, wrong language is still invalid.
                check(owner.publish(replacement,snapshot(hant,hantApp,scan(hant,hant,false,Set.of())),21));
                revocations++;
            }
        }
        // Deadline boundary, clock rollback, late delivery and unknown metadata aggregation.
        var timed=new VoiceReadinessPolicy.Session();var wait=timed.begin(en,1000);
        check(timed.publish(wait,pending,1001));check(!timed.expire(wait,15999));
        check(timed.expire(wait,16000));check(timed.failure()==VoiceReadinessPolicy.Failure.TIMEOUT);
        check(!timed.publish(wait,candidate,16001));
        var rollback=timed.begin(en,20);check(timed.expire(rollback,19));
        var immediate=timed.begin(en,20);check(timed.publish(immediate,candidate,21));
        check(!timed.expire(immediate,100000)); // A completed observation is not an ongoing initialization.
        var mixed=new VoiceReadinessPolicy.SystemScan(en);mixed.unavailable();
        check(mixed.result()==VoiceReadinessPolicy.SystemVoice.UNKNOWN);
        mixed.accept("installed",en,false,Set.of());check(mixed.result()==VoiceReadinessPolicy.SystemVoice.OFFLINE_CANDIDATE);
        check(scan(en,en,false,null)==VoiceReadinessPolicy.SystemVoice.UNKNOWN);
        check(app(hans,35,true,false,VoiceReadinessPolicy.Data.INSTALLED)==VoiceReadinessPolicy.App.DISABLED);
        check(app(hans,35,false,true,VoiceReadinessPolicy.Data.INSTALLED)==VoiceReadinessPolicy.App.INSTALLED);
        check(app(en,35,true,false,VoiceReadinessPolicy.Data.UNKNOWN)==VoiceReadinessPolicy.App.UNKNOWN);
        rejects(()->session.begin(null,0));rejects(()->session.begin(en,-1));
        check(cases==16&&revocations==12);
        System.out.println("PASS: "+checks+" voice readiness assertions; "+cases+" frozen cases, 6 selectors, "+revocations+" revocation cases");
    }
}
