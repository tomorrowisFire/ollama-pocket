package com.ollamapocket.app;

import org.json.JSONObject;
import java.util.Locale;

/** Recent measurements are scoped to the exact model manifest and runtime installation.
 * These are observed rates, not promised throughput or proof of thermal stability. */
final class BenchmarkProfile {
    static final long MAX_AGE_MS=7L*24*60*60*1000;
    enum Reason {
        NO_PROFILE,INVALID_PROFILE,INCOMPLETE_COMPARISON,MODEL_MISMATCH,EXPIRED,CLOCK,
        CPU_UNSAFE,CPU_THERMAL_UNKNOWN,GPU_THERMAL_UNKNOWN,GPU_RESOURCES,GPU_GAIN,GPU_TTFT,
        GPU_SELECTED,RUNTIME_MISMATCH,MODEL_DIGEST_MISMATCH,METADATA_UNAVAILABLE
    }
    /** An eligible route exists only after the same live identity/time checks used by Auto. */
    static final class Decision {
        final String route,model;
        final Reason reason;
        final long measuredAt,checkedAt;
        private Decision(String route,Reason reason,String model,long measuredAt,long checkedAt){
            this.route=route;this.reason=reason;this.model=model;this.measuredAt=measuredAt;this.checkedAt=checkedAt;
        }
    }
    /** Pure historical comparison. Kept private so UI cannot mistake it for a live eligible route. */
    private static final class Preference {
        final String route;
        final Reason reason;
        Preference(String route,Reason reason){this.route=route;this.reason=reason;}
    }
    static final class Measurement {
        final double decode,ttft,decay;
        final long freeMiB;
        final int thermalStart,thermalEnd;
        Measurement(double decode,double ttft,double decay,long freeMiB,int thermalStart,int thermalEnd){
            if(!Double.isFinite(decode)||decode<=0||decode>100000||!Double.isFinite(ttft)||ttft<0||ttft>300000||
                !Double.isFinite(decay)||decay<0||decay>100||freeMiB<0||freeMiB>1048576||
                thermalStart< -1||thermalStart>6||thermalEnd< -1||thermalEnd>6)
                throw new IllegalArgumentException("Invalid measurement");
            this.decode=decode;this.ttft=ttft;this.decay=decay;this.freeMiB=freeMiB;
            this.thermalStart=thermalStart;this.thermalEnd=thermalEnd;
        }
        boolean stableCandidate(){
            return recommendableResources(freeMiB,thermalStart,thermalEnd,decay);
        }
        JSONObject json()throws Exception{return new JSONObject().put("decode",decode).put("ttft",ttft).put("decay",decay)
            .put("freeMiB",freeMiB).put("thermalStart",thermalStart).put("thermalEnd",thermalEnd);}
        static Measurement read(JSONObject o)throws Exception{
            if(o==null)return null;
            fields(o,"decode","ttft","decay","freeMiB","thermalStart","thermalEnd");
            long start=integer(o,"thermalStart"),end=integer(o,"thermalEnd");
            if(start< -1||start>6||end< -1||end>6)throw new IllegalArgumentException("Invalid thermal reading");
            return new Measurement(number(o,"decode"),number(o,"ttft"),number(o,"decay"),
                integer(o,"freeMiB"),(int)start,(int)end);
        }
    }
    /** A completed measurement may be shown even when it is not safe enough to recommend. */
    static boolean recommendableResources(long freeMiB,int thermalStart,int thermalEnd,double decay){
        return freeMiB>=256&&freeMiB<=1_048_576&&thermalStart>=0&&thermalStart<3&&thermalEnd>=0&&thermalEnd<3&&
            Double.isFinite(decay)&&decay>=0&&decay<=20;
    }
    final String model,digest,runtime;
    final long measuredAt;
    final Measurement cpu,gpu;
    BenchmarkProfile(String model,String digest,String runtime,long measuredAt,Measurement cpu,Measurement gpu){
        String normalized=normalizeDigest(digest);
        if(model==null||model.isEmpty()||model.length()>256||normalized.isEmpty()||runtime==null||
           !runtime.matches("[0-9a-f]{64}")||measuredAt<=0||(cpu==null&&gpu==null))
            throw new IllegalArgumentException("Invalid benchmark scope");
        this.model=model;this.digest=normalized;this.runtime=runtime;this.measuredAt=measuredAt;this.cpu=cpu;this.gpu=gpu;
    }
    static String normalizeDigest(String value){
        if(value==null)return "";
        String d=value.toLowerCase(Locale.ROOT);
        if(d.startsWith("sha256:"))d=d.substring(7);
        return d.matches("[0-9a-f]{64}")?d:"";
    }
    boolean fresh(String currentModel,String currentDigest,String currentRuntime,long now){
        return model.equals(currentModel)&&digest.equals(normalizeDigest(currentDigest))&&runtime.equals(currentRuntime)&&
            now>=measuredAt&&now-measuredAt<=MAX_AGE_MS;
    }
    /** Auto never selects cooperative or overrides a manually selected mode.
     * Use only completed local CPU/GPU comparisons with known safety readings. */
    private Preference preference(){
        if(cpu==null||gpu==null)return new Preference(null,Reason.INCOMPLETE_COMPARISON);
        if(cpu.thermalStart<0||cpu.thermalEnd<0)return new Preference(null,Reason.CPU_THERMAL_UNKNOWN);
        if(!cpu.stableCandidate())return new Preference(null,Reason.CPU_UNSAFE);
        if(gpu.thermalStart<0||gpu.thermalEnd<0)return new Preference(null,Reason.GPU_THERMAL_UNKNOWN);
        if(!gpu.stableCandidate())return new Preference("cpu",Reason.GPU_RESOURCES);
        if(!(gpu.decode>cpu.decode*1.10))return new Preference("cpu",Reason.GPU_GAIN);
        if(!(gpu.ttft<=cpu.ttft*1.5+500))return new Preference("cpu",Reason.GPU_TTFT);
        return new Preference("gpu",Reason.GPU_SELECTED);
    }
    String preferredLocalMode(){return preference().route;}
    Double cpuRate(){return cpu==null?null:cpu.decode;}
    Double gpuRate(){return gpu==null?null:gpu.decode;}
    Double recommendableCpuRate(){return cpu!=null&&cpu.stableCandidate()?cpu.decode:null;}
    Double recommendableGpuRate(){return gpu!=null&&gpu.stableCandidate()?gpu.decode:null;}
    String encode()throws Exception{
        JSONObject j=new JSONObject().put("schema",1).put("model",model).put("digest",digest).put("runtime",runtime).put("measuredAt",measuredAt);
        if(cpu!=null)j.put("cpu",cpu.json());
        if(gpu!=null)j.put("gpu",gpu.json());
        return j.toString();
    }
    private static void fields(JSONObject object,String... names){
        if(object.length()!=names.length)throw new IllegalArgumentException("Benchmark profile fields");
        for(String name:names)if(!object.has(name))throw new IllegalArgumentException("Benchmark profile fields");
    }
    private static String text(JSONObject object,String key)throws Exception{
        Object value=object.get(key);
        if(!(value instanceof String))throw new IllegalArgumentException("Benchmark profile text");
        return (String)value;
    }
    private static long integer(JSONObject object,String key)throws Exception{
        Object value=object.get(key);
        // Android represents JSON fraction/exponent tokens as Double. Never truncate them into counts or enums.
        if(!(value instanceof Integer)&&!(value instanceof Long))throw new IllegalArgumentException("Benchmark profile integer");
        return ((Number)value).longValue();
    }
    private static double number(JSONObject object,String key)throws Exception{
        Object value=object.get(key);
        if(!(value instanceof Number))throw new IllegalArgumentException("Benchmark profile number");
        double number=((Number)value).doubleValue();
        if(!Double.isFinite(number))throw new IllegalArgumentException("Benchmark profile finite number");
        return number;
    }
    private static JSONObject measurementObject(JSONObject object,String key)throws Exception{
        if(!object.has(key))return null;
        Object value=object.get(key);
        if(!(value instanceof JSONObject))throw new IllegalArgumentException("Benchmark profile measurement");
        return (JSONObject)value;
    }
    private static BenchmarkProfile decode(String raw){
        if(raw==null||raw.length()>8192)return null;
        try{
            ToolJsonPolicy.requireEngineObject(raw,8192);
            JSONObject o=new JSONObject(raw);if(integer(o,"schema")!=1)return null;
            int expected=5+(o.has("cpu")?1:0)+(o.has("gpu")?1:0);
            if(o.length()!=expected)return null;
            return new BenchmarkProfile(text(o,"model"),text(o,"digest"),text(o,"runtime"),
                integer(o,"measuredAt"),Measurement.read(measurementObject(o,"cpu")),Measurement.read(measurementObject(o,"gpu")));
        }catch(Exception e){return null;}
    }
    static BenchmarkProfile read(String raw,String model,String digest,String runtime,long now){
        BenchmarkProfile p=decode(raw);
        return p!=null&&p.fresh(model,digest,runtime,now)?p:null;
    }
    /** Skip metadata I/O unless a locally stored comparison could actually control Auto.
     * A stored digest is never sufficient: any returned route must match a live digest. */
    static String measuredRoute(String raw,String model,java.util.function.Supplier<String> runtime,
                                java.util.function.Supplier<String> liveDigest,java.util.function.LongSupplier now){
        return measuredDecision(raw,model,runtime,liveDigest,now).route;
    }
    static Decision unavailable(String model){return new Decision(null,Reason.METADATA_UNAVAILABLE,model,0,0);}
    /** One authority for both Auto and its explanation; preserve early exits and metadata read order. */
    static Decision measuredDecision(String raw,String model,java.util.function.Supplier<String> runtime,
                                     java.util.function.Supplier<String> liveDigest,java.util.function.LongSupplier now){
        long measured=0,checked=0;
        try{
            if(raw==null||raw.isEmpty())return new Decision(null,Reason.NO_PROFILE,model,0,0);
            BenchmarkProfile p=decode(raw);
            if(p==null)return new Decision(null,Reason.INVALID_PROFILE,model,0,0);
            measured=p.measuredAt;
            if(!p.model.equals(model))return new Decision(null,Reason.MODEL_MISMATCH,model,measured,0);
            checked=now.getAsLong();
            if(checked<measured)return new Decision(null,Reason.CLOCK,model,measured,checked);
            if(checked-measured>MAX_AGE_MS)return new Decision(null,Reason.EXPIRED,model,measured,checked);
            Preference candidate=p.preference();
            if(candidate.route==null)return new Decision(null,candidate.reason,model,measured,checked);
            String identity=runtime.get();
            if(!p.runtime.equals(identity))return new Decision(null,identity==null||identity.isEmpty()?
                Reason.METADATA_UNAVAILABLE:Reason.RUNTIME_MISMATCH,model,measured,checked);
            String digest=liveDigest.get();
            // The old fresh(...) call evaluated this clock even when the digest did not match.
            checked=now.getAsLong();
            String normalized=normalizeDigest(digest);
            if(!p.digest.equals(normalized))return new Decision(null,normalized.isEmpty()?
                Reason.METADATA_UNAVAILABLE:Reason.MODEL_DIGEST_MISMATCH,model,measured,checked);
            if(checked<measured)return new Decision(null,Reason.CLOCK,model,measured,checked);
            if(checked-measured>MAX_AGE_MS)return new Decision(null,Reason.EXPIRED,model,measured,checked);
            return new Decision(candidate.route,candidate.reason,model,measured,checked);
        }catch(RuntimeException e){return new Decision(null,Reason.METADATA_UNAVAILABLE,model,measured,checked);}
    }
    /** Minimum sample coverage for a fairer comparison, not a quality test. */
    static boolean adequateTokens(long generated,int requested){
        return requested>0&&generated>=Math.max(1,(requested*8L+9)/10)&&generated<=requested;
    }
}
