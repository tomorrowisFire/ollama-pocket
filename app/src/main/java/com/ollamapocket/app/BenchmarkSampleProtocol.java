package com.ollamapocket.app;

import java.io.BufferedReader;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** Admission of measured native timings, without JSON number/string coercion. */
final class BenchmarkSampleProtocol {
    private static final BigDecimal MAX_MILLIS=BigDecimal.valueOf(300_000);
    interface Observer { void record(boolean hasText)throws Exception; }
    static final class Measurement {
        final long generated,promptCount;
        final double decodeTps,promptTps;
        Measurement(long generated,long promptCount,double decodeTps,double promptTps){
            this.generated=generated;this.promptCount=promptCount;
            this.decodeTps=decodeTps;this.promptTps=promptTps;
        }
    }
    private BenchmarkSampleProtocol(){}
    private static IOException invalid(){return new IOException("BENCHMARK_PROTOCOL");}

    static Measurement read(BufferedReader reader,boolean cpu,int requested,
                            BooleanSupplier canceled,Observer observer)throws Exception{
        if(requested<=0||requested>1_000_000)throw invalid();
        State state=new State(cpu,requested,observer);
        StringBuilder event=new StringBuilder();long wire=0;int lines=0;
        for(String row;(row=LocalStreamCancellation.line(reader,LocalInferenceStream.MAX_LINE,canceled))!=null;){
            wire+=(long)row.length()+1;
            if(wire>LocalInferenceStream.MAX_WIRE||++lines>LocalInferenceStream.MAX_LINES)
                throw new IOException("BENCHMARK_STREAM_LIMIT");
            LocalStreamCancellation.check(canceled);
            observer.record(false);
            if(cpu){
                if(!row.trim().isEmpty())state.accept(row);
            }else if(row.startsWith("data:")){
                String part=row.substring(5);if(part.startsWith(" "))part=part.substring(1);
                if((long)event.length()+part.length()+1>LocalInferenceStream.MAX_LINE)
                    throw new IOException("BENCHMARK_STREAM_LIMIT");
                if(event.length()>0)event.append('\n');event.append(part);
            }else if(row.isEmpty()&&event.length()>0){
                state.accept(event.toString().trim());event.setLength(0);
            }
            LocalStreamCancellation.check(canceled);
        }
        LocalStreamCancellation.check(canceled);
        // An SSE event without its terminating blank line was never dispatched.
        if(event.length()!=0||state.result==null||!state.sawText)throw invalid();
        return state.result;
    }

    private static final class State {
        final boolean cpu;final int requested;final Observer observer;
        boolean sawText,doneMarker;Measurement result;
        State(boolean cpu,int requested,Observer observer){this.cpu=cpu;this.requested=requested;this.observer=observer;}
        void accept(String raw)throws Exception{
            if(!cpu&&"[DONE]".equals(raw)){
                if(result==null||doneMarker)throw invalid();doneMarker=true;return;
            }
            if(result!=null||doneMarker)throw invalid();
            try{ToolJsonPolicy.requireEngineObject(raw,LocalInferenceStream.MAX_LINE);}
            catch(IllegalArgumentException malformed){throw new IOException("BENCHMARK_PROTOCOL",malformed);}
            Map<String,String> item=fields(raw);
            if(item.containsKey("error"))throw invalid();
            String end=item.get(cpu?"done":"stop");
            if(!"true".equals(end)&&!"false".equals(end))throw invalid();
            if(cpu&&"true".equals(end)&&item.containsKey("done_reason")&&
                    !LocalChatTurns.gpuTerminal(string(item.get("done_reason"))))throw invalid();
            String content=item.get(cpu?"response":"content");
            if(content==null&&!"true".equals(end))throw invalid();
            String text=content==null?"":string(content);
            if(!LocalChatTurns.validFragment(text))throw invalid();
            if(!text.isEmpty()){sawText=true;observer.record(true);}
            if(!"true".equals(end))return;
            Map<String,String> timing=cpu?item:object(item.get("timings"));
            long generated=count(timing.get(cpu?"eval_count":"predicted_n"));
            if(generated<(requested*4L+4)/5||generated>requested)throw invalid();
            double decodeMs=duration(timing.get(cpu?"eval_duration":"predicted_ms"),cpu,false);
            double decode=BenchmarkStats.tokensPerSecond(generated,decodeMs);
            if(!Double.isFinite(decode)||decode<=0||decode>100_000)throw invalid();
            String promptN=timing.get(cpu?"prompt_eval_count":"prompt_n");
            String promptDuration=timing.get(cpu?"prompt_eval_duration":"prompt_ms");
            long prompt=0;double prefill=0;
            if(promptN!=null||promptDuration!=null){
                prompt=count(promptN);
                double promptMs=duration(promptDuration,cpu,true);
                // A cached/unsupported prefill remains unavailable, never fabricated.
                if(prompt>0&&promptMs>0)prefill=BenchmarkStats.tokensPerSecond(prompt,promptMs);
                if(!Double.isFinite(prefill))throw invalid();
            }
            result=new Measurement(generated,prompt,decode,prefill);
        }
    }

    private static Map<String,String> object(String raw)throws IOException{
        if(raw==null||!raw.startsWith("{"))throw invalid();return fields(raw);
    }
    private static long count(String raw)throws IOException{
        if(raw==null||!raw.matches("0|[1-9][0-9]{0,18}"))throw invalid();
        try{long n=Long.parseLong(raw);if(n>1_000_000)throw invalid();return n;}
        catch(NumberFormatException bad){throw invalid();}
    }
    private static double duration(String raw,boolean nanos,boolean allowZero)throws IOException{
        if(raw==null||raw.length()>128||nanos&&!raw.matches("0|[1-9][0-9]{0,18}"))throw invalid();
        try{
            BigDecimal n=new BigDecimal(raw);
            if(n.scale()<-256||n.scale()>256)throw invalid();
            if(nanos)n=n.movePointLeft(6);
            if(n.signum()<0||!allowZero&&n.signum()==0||n.compareTo(MAX_MILLIS)>0)throw invalid();
            double value=n.doubleValue();
            if(!Double.isFinite(value)||!allowZero&&value<=0)throw invalid();
            return value;
        }catch(NumberFormatException bad){throw invalid();}
    }

    /** Raw spans preserve the exact numeric lexeme on Android's Double-based JSON runtime.
     * The shared strict parser has already validated the whole object, depth and duplicates.
     */
    private static Map<String,String> fields(String raw)throws IOException{
        Map<String,String> out=new LinkedHashMap<>();int p=space(raw,0)+1;
        while(true){
            p=space(raw,p);if(p>=raw.length())throw invalid();
            if(raw.charAt(p)=='}')return out;
            int end=stringEnd(raw,p);String key=string(raw.substring(p,end));
            p=space(raw,end)+1;p=space(raw,p);int start=p;
            int depth=0;boolean quoted=false,escaped=false;
            for(;p<raw.length();p++){
                char c=raw.charAt(p);
                if(quoted){if(escaped)escaped=false;else if(c=='\\')escaped=true;else if(c=='"')quoted=false;continue;}
                if(c=='"'){quoted=true;continue;}
                if(c=='{'||c=='['){depth++;continue;}
                if(c=='}'||c==']'){if(depth==0)break;depth--;continue;}
                if(c==','&&depth==0)break;
            }
            if(p>=raw.length())throw invalid();
            out.put(key,raw.substring(start,p).trim());
            if(raw.charAt(p)=='}')return out;p++;
        }
    }
    private static int space(String raw,int p){while(p<raw.length()&&" \t\r\n".indexOf(raw.charAt(p))>=0)p++;return p;}
    private static int stringEnd(String raw,int start)throws IOException{
        if(start>=raw.length()||raw.charAt(start)!='"')throw invalid();
        boolean escaped=false;
        for(int p=start+1;p<raw.length();p++){
            char c=raw.charAt(p);
            if(escaped){escaped=false;continue;}
            if(c=='\\'){escaped=true;continue;}if(c=='"')return p+1;
        }
        throw invalid();
    }
    private static String string(String raw)throws IOException{
        if(stringEnd(raw,0)!=raw.length())throw invalid();
        StringBuilder out=new StringBuilder();
        for(int p=1;p<raw.length()-1;p++){
            char c=raw.charAt(p);if(c!='\\'){out.append(c);continue;}
            char e=raw.charAt(++p);
            switch(e){
                case '"':case '\\':case '/':out.append(e);break;
                case 'b':out.append('\b');break;case 'f':out.append('\f');break;
                case 'n':out.append('\n');break;case 'r':out.append('\r');break;case 't':out.append('\t');break;
                case 'u':out.append((char)Integer.parseInt(raw.substring(p+1,p+5),16));p+=4;break;
                default:throw invalid();
            }
        }
        return out.toString();
    }
}
