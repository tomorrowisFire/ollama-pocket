package com.ollamapocket.app;

import java.io.ByteArrayInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class BenchmarkSampleProtocolTest {
    private static int checks;
    private static final String CPU_TEXT="{\"response\":\"Hello 한글 😀\",\"done\":false}\n";
    private static final String CPU_END="{\"response\":\"\",\"done\":true,\"eval_count\":72,\"eval_duration\":2000000000,\"prompt_eval_count\":30,\"prompt_eval_duration\":500000000}\n";
    private static final String GPU_TEXT="data: {\"content\":\"Hello\",\"stop\":false}\n\n";
    private static final String GPU_END="data: {\"content\":\"\",\"stop\":true,\"timings\":{\"predicted_n\":72,\"predicted_ms\":2000,\"prompt_n\":30,\"prompt_ms\":500}}\n\n";
    private interface Work { void run()throws Exception; }
    private static void ok(boolean condition){checks++;if(!condition)throw new AssertionError("check "+checks);}
    private static void reject(Work work)throws Exception{
        checks++;try{work.run();}catch(IOException expected){return;}throw new AssertionError("accepted malformed sample "+checks);
    }
    private static BenchmarkSampleProtocol.Measurement read(String wire,boolean cpu)throws Exception{
        return read(wire.getBytes(StandardCharsets.UTF_8),cpu);
    }
    private static BenchmarkSampleProtocol.Measurement read(byte[] bytes,boolean cpu)throws Exception{
        try(BufferedReader reader=LocalInferenceStream.strictUtf8(new ByteArrayInputStream(bytes))){
            return BenchmarkSampleProtocol.read(reader,cpu,72,()->false,text->{});
        }
    }
    public static void main(String[] args)throws Exception{
        BenchmarkSampleProtocol.Measurement cpu=read(CPU_TEXT+CPU_END,true);
        ok(cpu.generated==72&&cpu.promptCount==30&&cpu.decodeTps==36&&cpu.promptTps==60);
        BenchmarkSampleProtocol.Measurement gpu=read(GPU_TEXT+GPU_END,false);
        ok(gpu.generated==72&&gpu.promptCount==30&&gpu.decodeTps==36&&gpu.promptTps==60);
        ok(read(GPU_TEXT+GPU_END+"data: [DONE]\n\n",false).decodeTps==36);
        ok(read(": heartbeat\r\n\r\n"+GPU_TEXT+GPU_END,false).decodeTps==36);
        ok(read(GPU_TEXT+GPU_END.replace(",\"timings\"",",\n data: \"timings\"").replace("\n data:","\ndata:"),false).decodeTps==36);
        ok(read(CPU_TEXT+CPU_END.replace("\"eval_count\":72","\"eval_count\":58"),true).generated==58);
        ok(read(CPU_TEXT+CPU_END.replace("\"eval_count\"","\"eval_\\u0063ount\""),true).generated==72);
        ok(read(CPU_TEXT+CPU_END.replace("\"done\":true","\"done\":true,\"done_reason\":\"length\""),true).generated==72);
        ok(read(CPU_TEXT+CPU_END.replace(",\"prompt_eval_count\":30,\"prompt_eval_duration\":500000000",""),true).promptTps==0);
        ok(read(CPU_TEXT+CPU_END.replace("\"prompt_eval_duration\":500000000","\"prompt_eval_duration\":0"),true).promptTps==0);
        ok(read(CPU_TEXT+CPU_END.replace("\"eval_count\":72","\"metadata\":{\"eval_count\":1,\"s\":\"\\\",}[]\\\\\"},\"eval_count\":72"),true).generated==72);
        for(String number:new String[]{"\"72\"","72.9","72.00000000000000001","7.2e1","-1","null","true","[]","{}","9223372036854775808","57","73"}){
            reject(()->read(CPU_TEXT+CPU_END.replace("\"eval_count\":72","\"eval_count\":"+number),true));
            reject(()->read(GPU_TEXT+GPU_END.replace("\"predicted_n\":72","\"predicted_n\":"+number),false));
        }
        for(String content:new String[]{"12","true","null","[]","{}","\"\\u0000\""}){
            reject(()->read(CPU_TEXT.replace("\"Hello 한글 😀\"",content)+CPU_END,true));
            reject(()->read(GPU_TEXT.replace("\"Hello\"",content)+GPU_END,false));
        }
        for(String value:new String[]{"\"true\"","1","null"}){
            reject(()->read(CPU_TEXT+CPU_END.replace("\"done\":true","\"done\":"+value),true));
            reject(()->read(GPU_TEXT+GPU_END.replace("\"stop\":true","\"stop\":"+value),false));
        }
        for(String duration:new String[]{"0","-1","\"2000000000\"","2000000000.1","300000000001","1e400"})
            reject(()->read(CPU_TEXT+CPU_END.replace("\"eval_duration\":2000000000","\"eval_duration\":"+duration),true));
        for(String duration:new String[]{"0","-1","\"2000\"","300000.00001","1e-200","1e400","null"})
            reject(()->read(GPU_TEXT+GPU_END.replace("\"predicted_ms\":2000","\"predicted_ms\":"+duration),false));
        ok(read(GPU_TEXT+GPU_END.replace("\"predicted_ms\":2000","\"predicted_ms\":2000.25"),false).decodeTps<36);
        reject(()->read(CPU_TEXT+CPU_END.replace("\"eval_count\":72","\"eval_count\":1,\"eval_count\":72"),true));
        reject(()->read(CPU_TEXT+CPU_END.replace("\"eval_count\":72","\"eval_\\u0063ount\":1,\"eval_count\":72"),true));
        reject(()->read(CPU_TEXT+CPU_END.replace("\"eval_duration\":2000000000,",""),true));
        reject(()->read(GPU_TEXT+GPU_END.replace("\"timings\":{", "\"wrong\":{"),false));
        reject(()->read(CPU_TEXT+CPU_END.replace("\"prompt_eval_duration\":500000000", "\"prompt_eval_duration\":\"500000000\""),true));
        reject(()->read(CPU_TEXT+CPU_END.replace(",\"prompt_eval_duration\":500000000",""),true));
        reject(()->read(CPU_TEXT,true));
        reject(()->read(CPU_END,true));
        reject(()->read(GPU_TEXT+"data: [DONE]\n\n",false));
        reject(()->read(GPU_END,false));
        reject(()->read(CPU_TEXT+CPU_END+CPU_END,true));
        reject(()->read(CPU_TEXT+CPU_END+CPU_TEXT,true));
        reject(()->read(GPU_TEXT+GPU_END+GPU_END,false));
        reject(()->read(GPU_TEXT+GPU_END+"data: [DONE]\n\ndata: [DONE]\n\n",false));
        reject(()->read(GPU_TEXT+GPU_END+"data: [DONE]\n\n"+GPU_TEXT,false));
        reject(()->read(GPU_TEXT+GPU_END.substring(0,GPU_END.length()-1),false));
        reject(()->read(CPU_TEXT+"{\"error\":\"backend failed\"}\n"+CPU_END,true));
        reject(()->read(CPU_TEXT+CPU_END.replace("\"done\":true","\"done\":true,\"done_reason\":\"error\""),true));
        reject(()->read(CPU_TEXT+CPU_END.replace("\"done\":true","\"done\":true,\"done_reason\":null"),true));
        reject(()->read(CPU_TEXT+CPU_END.replace("\"eval_count\":72","'eval_count':72"),true));
        reject(()->read(CPU_TEXT+CPU_END.replace("\"eval_count\":72","\"eval_count\":+72"),true));
        reject(()->read(CPU_TEXT+CPU_END.replace("\"eval_count\":72","\"eval_count\":072"),true));
        reject(()->read(CPU_TEXT+CPU_END.replace("\"eval_count\":72","\"eval_count\":72,"),true));
        byte[] prefix=CPU_TEXT.getBytes(StandardCharsets.UTF_8);
        prefix[16]=(byte)0xff;
        reject(()->read(prefix,true));
        reject(()->read(" ".repeat(LocalInferenceStream.MAX_LINE+1)+"\n",true));
        reject(()->read("\n".repeat(LocalInferenceStream.MAX_LINES+1),true));
        reject(()->read((" ".repeat(LocalInferenceStream.MAX_LINE)+"\n").repeat(8),true));
        AtomicBoolean cancel=new AtomicBoolean();AtomicInteger chunks=new AtomicInteger();
        try(BufferedReader reader=LocalInferenceStream.strictUtf8(new ByteArrayInputStream((CPU_TEXT+CPU_END).getBytes(StandardCharsets.UTF_8)))){
            try{
                BenchmarkSampleProtocol.read(reader,true,72,cancel::get,text->{if(text){chunks.incrementAndGet();cancel.set(true);}});
                throw new AssertionError("cancellation accepted a profile");
            }catch(InterruptedIOException expected){ok(chunks.get()==1);}
        }
        AtomicInteger observed=new AtomicInteger();
        try(BufferedReader reader=LocalInferenceStream.strictUtf8(new ByteArrayInputStream((CPU_TEXT+CPU_END).getBytes(StandardCharsets.UTF_8)))){
            BenchmarkSampleProtocol.read(reader,true,72,()->false,text->{if(text)observed.incrementAndGet();});
        }
        ok(observed.get()==1);
        System.out.println("PASS: BenchmarkSampleProtocolTest "+checks+" checks");
    }
}
