package com.ollamapocket.app;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;

/** Connected host evidence: stream admission -> complete sample set -> strict profile -> live-scoped Auto. */
public final class BenchmarkRoutingIntegrationTest {
    private static int checks;
    private static final String MODEL="fixture:latest",DIGEST="a".repeat(64),RUNTIME="b".repeat(64);
    private static final long NOW=1_000_000_000L;
    private static void ok(boolean value){checks++;if(!value)throw new AssertionError("check "+checks);}
    private static String wire(boolean cpu,int duration){
        if(cpu)return "{\"response\":\"token\",\"done\":false}\n"+
            "{\"done\":true,\"done_reason\":\"length\",\"eval_count\":72,\"eval_duration\":"+duration+"000000}\n";
        return "data: {\"content\":\"token\",\"stop\":false}\n\n"+
            "data: {\"stop\":true,\"timings\":{\"predicted_n\":72,\"predicted_ms\":"+duration+"}}\n\n";
    }
    private static BenchmarkSampleProtocol.Measurement parse(String raw,boolean cpu)throws Exception{
        try(BufferedReader reader=LocalInferenceStream.strictUtf8(new ByteArrayInputStream(raw.getBytes(StandardCharsets.UTF_8)))){
            return BenchmarkSampleProtocol.read(reader,cpu,72,()->false,text->{});
        }
    }
    private static BenchmarkProfile.Measurement engine(boolean cpu,int... durations)throws Exception{
        List<Double> rates=new ArrayList<>();
        for(int duration:durations)rates.add(parse(wire(cpu,duration),cpu).decodeTps);
        return new BenchmarkProfile.Measurement(BenchmarkStats.strictMedian(rates,3,false),
            BenchmarkStats.strictMedian(Arrays.asList(100.0,120.0,110.0),3,true),BenchmarkStats.worstDrop(rates,3),512,0,1);
    }
    public static void main(String[] args)throws Exception{
        BenchmarkProfile.Measurement cpu=engine(true,2000,2100,1900),gpu=engine(false,1000,1100,900);
        BenchmarkProfile profile=new BenchmarkProfile(MODEL,DIGEST,RUNTIME,NOW,cpu,gpu);
        String raw=profile.encode();
        ok(cpu.decode==36&&gpu.decode==72&&"gpu".equals(profile.preferredLocalMode()));
        BenchmarkProfile restored=BenchmarkProfile.read(raw,MODEL,DIGEST,RUNTIME,NOW);
        ok(restored!=null&&restored.cpu.decode==36&&restored.gpu.decode==72);
        AtomicInteger reads=new AtomicInteger();
        ok("gpu".equals(BenchmarkProfile.measuredRoute(raw,MODEL,()->RUNTIME,()->{reads.incrementAndGet();return DIGEST;},()->NOW)));
        ok(reads.get()==1);
        ok(BenchmarkProfile.measuredRoute(raw,MODEL,()->RUNTIME,()->"c".repeat(64),()->NOW)==null);
        ok(BenchmarkProfile.measuredRoute(raw,MODEL,()->"d".repeat(64),()->DIGEST,()->NOW)==null);
        ok(BenchmarkProfile.measuredRoute(raw,MODEL,()->RUNTIME,()->DIGEST,()->NOW+BenchmarkProfile.MAX_AGE_MS+1)==null);
        List<String> bad=new ArrayList<>();
        for(String value:new String[]{"\"1\"","1.9","1.00000000000000001","1e0","null","true"})
            bad.add(raw.replace("\"schema\":1","\"schema\":"+value));
        for(String value:new String[]{"\"0\"","0.9","0.00000000000000001","0e0","4294967296","null"})
            bad.add(raw.replace("\"thermalStart\":0","\"thermalStart\":"+value));
        for(String value:new String[]{"\"512\"","512.9","5.12e2","null"})
            bad.add(raw.replace("\"freeMiB\":512","\"freeMiB\":"+value));
        bad.add(raw.replace("\"measuredAt\":"+NOW,"\"measuredAt\":\""+NOW+"\""));
        bad.add(raw.replace("\"measuredAt\":"+NOW,"\"measuredAt\":"+NOW+".9"));
        bad.add(raw.replace("\"decode\":72","\"decode\":\"72\""));
        bad.add(raw.replace("\"ttft\":110","\"ttft\":\"110\""));
        bad.add(raw.substring(0,raw.length()-1)+",\"schema\":1}");
        bad.add(raw.substring(0,raw.length()-1)+",\"extra\":0}");
        bad.add(raw.replace("\"schema\":1","\"schema\":1,"));
        bad.add(raw.replace("\"model\":\""+MODEL+"\"","\"model\":\"\\ud800\""));
        bad.add(new JSONObject(raw).put("gpu",true).toString());
        bad.add(new JSONObject(raw).put("cpu",JSONObject.NULL).toString());
        JSONObject extra=new JSONObject(raw);extra.getJSONObject("gpu").put("unknown",0);bad.add(extra.toString());
        JSONObject missing=new JSONObject(raw);missing.getJSONObject("gpu").remove("thermalEnd");bad.add(missing.toString());
        for(String malformed:bad){
            ok(!malformed.equals(raw));
            ok(BenchmarkProfile.read(malformed,MODEL,DIGEST,RUNTIME,NOW)==null);
            int before=reads.get();
            ok(BenchmarkProfile.measuredRoute(malformed,MODEL,()->{reads.incrementAndGet();return RUNTIME;},()->{reads.incrementAndGet();return DIGEST;},()->NOW)==null);
            ok(reads.get()==before);
        }
        try{engine(true,2000,2100);throw new AssertionError("partial sample set accepted");}catch(IllegalArgumentException expected){checks++;}
        try{parse(wire(true,2000).split("\n")[0]+"\n",true);throw new AssertionError("incomplete stream accepted");}catch(IOException expected){checks++;}
        try(BufferedReader reader=LocalInferenceStream.strictUtf8(new ByteArrayInputStream(wire(false,1000).getBytes(StandardCharsets.UTF_8)))){
            try{BenchmarkSampleProtocol.read(reader,false,72,()->true,text->{});throw new AssertionError("canceled profile accepted");}
            catch(java.io.InterruptedIOException expected){checks++;}
        }
        BenchmarkProfile.Measurement unknownThermal=new BenchmarkProfile.Measurement(gpu.decode,gpu.ttft,gpu.decay,512,-1,-1);
        ok(BenchmarkProfile.measuredRoute(new BenchmarkProfile(MODEL,DIGEST,RUNTIME,NOW,cpu,unknownThermal).encode(),MODEL,()->RUNTIME,()->DIGEST,()->NOW)==null);
        BenchmarkProfile.Measurement unsafeGpu=new BenchmarkProfile.Measurement(gpu.decode,gpu.ttft,gpu.decay,255,0,1);
        ok("cpu".equals(BenchmarkProfile.measuredRoute(new BenchmarkProfile(MODEL,DIGEST,RUNTIME,NOW,cpu,unsafeGpu).encode(),MODEL,()->RUNTIME,()->DIGEST,()->NOW)));
        System.out.println("PASS: BenchmarkRoutingIntegrationTest "+checks+" strict persisted profile and connected routing checks");
    }
}
