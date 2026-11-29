package com.ollamapocket.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** Decision explanations share actual Auto admission. Synthetic profiles, no hardware performance claim. */
public final class BenchmarkDecisionReasonTest {
    private static final String MODEL="fixture:latest",DIGEST="a".repeat(64),RUNTIME="b".repeat(64);
    private static final long NOW=1_000_000_000L;
    private static int checks,reasons,boundaries,ownership;
    private static void ok(boolean pass,String why){checks++;if(!pass)throw new AssertionError(why+" ("+checks+")");}
    private static BenchmarkProfile.Measurement m(double rate,double ttft,long memory,int thermal,double decay){
        return new BenchmarkProfile.Measurement(rate,ttft,decay,memory,thermal,thermal);
    }
    private static BenchmarkProfile.Measurement cpu(){return m(10,100,512,0,0);}
    private static BenchmarkProfile.Measurement gpu(){return m(20,100,512,0,0);}
    private static BenchmarkProfile profile(BenchmarkProfile.Measurement cpu,BenchmarkProfile.Measurement gpu){
        return new BenchmarkProfile(MODEL,DIGEST,RUNTIME,NOW,cpu,gpu);
    }
    private static BenchmarkProfile.Decision decision(BenchmarkProfile profile)throws Exception{
        return BenchmarkProfile.measuredDecision(profile.encode(),MODEL,()->RUNTIME,()->DIGEST,()->NOW);
    }
    private static void reason(BenchmarkProfile.Decision value,String route,BenchmarkProfile.Reason reason){
        ok(Objects.equals(value.route,route)&&value.reason==reason,"Expected route and reason "+reason);
    }
    private static void reason(BenchmarkProfile profile,String route,BenchmarkProfile.Reason reason)throws Exception{
        reason(decision(profile),route,reason);
        ok(Objects.equals(profile.preferredLocalMode(),route),"Pure preference uses the same comparison");
        ok(Objects.equals(BenchmarkProfile.measuredRoute(profile.encode(),MODEL,()->RUNTIME,()->DIGEST,()->NOW),route),"Auto uses the same verified decision");
    }
    private static void reasonGroups()throws Exception{
        reason(BenchmarkProfile.measuredDecision(null,MODEL,()->RUNTIME,()->DIGEST,()->NOW),null,BenchmarkProfile.Reason.NO_PROFILE);
        reason(BenchmarkProfile.measuredDecision("",MODEL,()->RUNTIME,()->DIGEST,()->NOW),null,BenchmarkProfile.Reason.NO_PROFILE);reasons++;
        String valid=profile(cpu(),gpu()).encode();
        reason(BenchmarkProfile.measuredDecision(valid.replace("\"schema\":1","\"schema\":\"1\""),MODEL,()->RUNTIME,()->DIGEST,()->NOW),null,BenchmarkProfile.Reason.INVALID_PROFILE);reasons++;
        reason(profile(cpu(),null),null,BenchmarkProfile.Reason.INCOMPLETE_COMPARISON);
        reason(profile(null,gpu()),null,BenchmarkProfile.Reason.INCOMPLETE_COMPARISON);reasons++;
        reason(BenchmarkProfile.measuredDecision(valid,MODEL,()->RUNTIME,()->DIGEST,()->NOW+BenchmarkProfile.MAX_AGE_MS+1),null,BenchmarkProfile.Reason.EXPIRED);
        reason(BenchmarkProfile.measuredDecision(valid,MODEL,()->RUNTIME,()->DIGEST,()->NOW-1),null,BenchmarkProfile.Reason.CLOCK);reasons++;
        reason(BenchmarkProfile.measuredDecision(valid,"other:latest",()->RUNTIME,()->DIGEST,()->NOW),null,BenchmarkProfile.Reason.MODEL_MISMATCH);reasons++;
        reason(profile(m(10,100,255,0,0),gpu()),null,BenchmarkProfile.Reason.CPU_UNSAFE);reasons++;
        reason(profile(m(10,100,512,-1,0),gpu()),null,BenchmarkProfile.Reason.CPU_THERMAL_UNKNOWN);
        reason(profile(cpu(),m(20,100,512,-1,0)),null,BenchmarkProfile.Reason.GPU_THERMAL_UNKNOWN);reasons++;
        reason(profile(cpu(),m(20,100,255,0,0)),"cpu",BenchmarkProfile.Reason.GPU_RESOURCES);reasons++;
        reason(profile(cpu(),m(11,100,512,0,0)),"cpu",BenchmarkProfile.Reason.GPU_GAIN);reasons++;
        reason(profile(cpu(),m(20,651,512,0,0)),"cpu",BenchmarkProfile.Reason.GPU_TTFT);reasons++;
        reason(profile(cpu(),gpu()),"gpu",BenchmarkProfile.Reason.GPU_SELECTED);reasons++;
        reason(BenchmarkProfile.measuredDecision(valid,MODEL,()->"c".repeat(64),()->DIGEST,()->NOW),null,BenchmarkProfile.Reason.RUNTIME_MISMATCH);
        reason(BenchmarkProfile.measuredDecision(valid,MODEL,()->RUNTIME,()->"d".repeat(64),()->NOW),null,BenchmarkProfile.Reason.MODEL_DIGEST_MISMATCH);
        reason(BenchmarkProfile.measuredDecision(valid,MODEL,()->"",()->DIGEST,()->NOW),null,BenchmarkProfile.Reason.METADATA_UNAVAILABLE);
        reason(BenchmarkProfile.measuredDecision(valid,MODEL,()->RUNTIME,()->null,()->NOW),null,BenchmarkProfile.Reason.METADATA_UNAVAILABLE);reasons++;
        // Compound failures retain the preexisting ordering: CPU safety, GPU thermal, GPU resources, gain, TTFT.
        reason(profile(m(10,100,255,0,0),m(20,100,512,-1,0)),null,BenchmarkProfile.Reason.CPU_UNSAFE);
        reason(profile(cpu(),m(9,1000,255,0,21)),"cpu",BenchmarkProfile.Reason.GPU_RESOURCES);
        reason(profile(cpu(),m(9,1000,512,0,0)),"cpu",BenchmarkProfile.Reason.GPU_GAIN);
    }
    private static void route(BenchmarkProfile p,String expected)throws Exception{
        ok(Objects.equals(p.preferredLocalMode(),expected),"Historical selection boundary");
        ok(Objects.equals(decision(p).route,expected),"Explained selection boundary");
        ok(Objects.equals(BenchmarkProfile.measuredRoute(p.encode(),MODEL,()->RUNTIME,()->DIGEST,()->NOW),expected),"Actual Auto boundary");
    }
    private static void boundaryPairs()throws Exception{
        route(profile(m(10,100,255,0,0),gpu()),null);route(profile(m(10,100,256,0,0),gpu()),"gpu");boundaries++;
        route(profile(m(10,100,512,2,0),gpu()),"gpu");route(profile(m(10,100,512,3,0),gpu()),null);boundaries++;
        route(profile(m(10,100,512,0,20),gpu()),"gpu");route(profile(m(10,100,512,0,Math.nextUp(20.0)),gpu()),null);boundaries++;
        route(profile(cpu(),m(20,100,512,-1,0)),null);route(profile(cpu(),m(20,100,512,0,0)),"gpu");boundaries++;
        route(profile(cpu(),m(20,100,255,0,0)),"cpu");route(profile(cpu(),m(20,100,256,0,0)),"gpu");boundaries++;
        route(profile(cpu(),m(20,100,512,2,0)),"gpu");route(profile(cpu(),m(20,100,512,3,0)),"cpu");boundaries++;
        route(profile(cpu(),m(20,100,512,0,20)),"gpu");route(profile(cpu(),m(20,100,512,0,Math.nextUp(20.0))),"cpu");boundaries++;
        route(profile(cpu(),m(11,100,512,0,0)),"cpu");route(profile(cpu(),m(Math.nextUp(11.0),100,512,0,0)),"gpu");boundaries++;
        route(profile(cpu(),m(20,650,512,0,0)),"gpu");route(profile(cpu(),m(20,Math.nextUp(650.0),512,0,0)),"cpu");boundaries++;
        String raw=profile(cpu(),gpu()).encode();
        for(long age:new long[]{BenchmarkProfile.MAX_AGE_MS,BenchmarkProfile.MAX_AGE_MS+1}){
            String expected=age==BenchmarkProfile.MAX_AGE_MS?"gpu":null;
            ok(Objects.equals(BenchmarkProfile.measuredDecision(raw,MODEL,()->RUNTIME,()->DIGEST,()->NOW+age).route,expected),"Profile age decision");
            ok(Objects.equals(BenchmarkProfile.measuredRoute(raw,MODEL,()->RUNTIME,()->DIGEST,()->NOW+age),expected),"Profile age Auto route");
        }
        boundaries++;
    }
    private static final class Calls {
        final List<String> trace=new ArrayList<>();
        String runtime=RUNTIME,digest=DIGEST;
        long before=NOW,after=NOW;
        boolean failRuntime,failDigest,failLastClock;
        int clocks;
        BenchmarkProfile.Decision inspect(String raw,String model){
            return BenchmarkProfile.measuredDecision(raw,model,()->{
                trace.add("runtime");if(failRuntime)throw new IllegalStateException("fixture runtime unavailable");return runtime;
            },()->{
                trace.add("digest");if(failDigest)throw new IllegalStateException("fixture digest unavailable");return digest;
            },()->{
                trace.add("clock");if(clocks++==0)return before;
                if(failLastClock)throw new IllegalStateException("fixture clock unavailable");return after;
            });
        }
        void expect(String... order){ok(trace.equals(Arrays.asList(order)),"Exact metadata read sequence "+trace);}
    }
    private static void readOwnership()throws Exception{
        String raw=profile(cpu(),gpu()).encode();
        // C1: invalid/scoped-out/ineligible data never adds metadata I/O to Auto.
        for(String bad:new String[]{null,"", "{}",raw.replace("\"schema\":1","\"schema\":1,\"schema\":1")}){
            Calls call=new Calls();ok(call.inspect(bad,MODEL).route==null,"Bad profile has no current route");call.expect();
        }
        Calls wrongModel=new Calls();wrongModel.inspect(raw,"other:latest");wrongModel.expect();
        for(BenchmarkProfile p:new BenchmarkProfile[]{profile(cpu(),null),profile(null,gpu()),profile(m(10,100,255,0,0),gpu()),profile(cpu(),m(20,100,512,-1,0))}){
            Calls call=new Calls();ok(call.inspect(p.encode(),MODEL).route==null,"Ineligible comparison is not identity-verified");call.expect("clock");
        }
        Calls old=new Calls();old.before=NOW+BenchmarkProfile.MAX_AGE_MS+1;old.inspect(raw,MODEL);old.expect("clock");ownership++;

        // C2: runtime mismatch/unavailability stops before the local model inventory read.
        for(String runtime:new String[]{null,"","c".repeat(64)}){
            Calls call=new Calls();call.runtime=runtime;ok(call.inspect(raw,MODEL).route==null,"Runtime must match live identity");call.expect("clock","runtime");
        }
        Calls brokenRuntime=new Calls();brokenRuntime.failRuntime=true;
        reason(brokenRuntime.inspect(raw,MODEL),null,BenchmarkProfile.Reason.METADATA_UNAVAILABLE);brokenRuntime.expect("clock","runtime");ownership++;

        // C3: a usable recommendation reads each identity once, then rechecks the clock.
        Calls valid=new Calls();valid.after=NOW+1;BenchmarkProfile.Decision value=valid.inspect(raw,MODEL);
        reason(value,"gpu",BenchmarkProfile.Reason.GPU_SELECTED);valid.expect("clock","runtime","digest","clock");
        ok(value.model.equals(MODEL)&&value.measuredAt==NOW&&value.checkedAt==NOW+1,"Inspection provenance uses the checked scope and time");ownership++;

        // C4: a mismatching digest still performs the same trailing clock read as the old fresh(...) call.
        for(String digest:new String[]{null,"","bad","d".repeat(64)}){
            Calls call=new Calls();call.digest=digest;ok(call.inspect(raw,MODEL).route==null,"Digest cannot authorize a route");call.expect("clock","runtime","digest","clock");
        }
        Calls brokenDigest=new Calls();brokenDigest.failDigest=true;
        reason(brokenDigest.inspect(raw,MODEL),null,BenchmarkProfile.Reason.METADATA_UNAVAILABLE);brokenDigest.expect("clock","runtime","digest");
        ok(BenchmarkProfile.measuredRoute(raw,MODEL,null,()->DIGEST,()->NOW)==null,"Unavailable supplier remains a withheld route");ownership++;

        // C5: metadata cannot make a profile remain current across expiry or clock reversal.
        Calls expires=new Calls();expires.after=NOW+BenchmarkProfile.MAX_AGE_MS+1;
        reason(expires.inspect(raw,MODEL),null,BenchmarkProfile.Reason.EXPIRED);expires.expect("clock","runtime","digest","clock");
        Calls backward=new Calls();backward.after=NOW-1;
        reason(backward.inspect(raw,MODEL),null,BenchmarkProfile.Reason.CLOCK);backward.expect("clock","runtime","digest","clock");
        Calls brokenClock=new Calls();brokenClock.failLastClock=true;
        reason(brokenClock.inspect(raw,MODEL),null,BenchmarkProfile.Reason.METADATA_UNAVAILABLE);brokenClock.expect("clock","runtime","digest","clock");ownership++;
    }
    public static void main(String[] args)throws Exception{
        reasonGroups();boundaryPairs();readOwnership();
        ok(reasons==12&&boundaries==10&&ownership==5,"Frozen KPI groups completed");
        System.out.println("PASS: BenchmarkDecisionReasonTest "+checks+" assertions; A "+reasons+"/12, B "+boundaries+"/10 pairs, C "+ownership+"/5");
    }
}
