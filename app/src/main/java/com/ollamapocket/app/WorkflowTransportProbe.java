package com.ollamapocket.app;

import java.io.EOFException;
import java.io.InterruptedIOException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.ProtocolException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.CharacterCodingException;

/** Optional synthetic-QA-only counters. No requests, headers, body, models or raw exceptions. */
final class WorkflowTransportProbe {
    enum Phase { CREATED, WRITING_REQUEST, AWAITING_HEADERS, RECEIVED_HEADERS, WAITING_FIRST_FRAME,
        STREAMING_FRAMES, ACCEPTED_TERMINAL, RETURNED_TERMINAL }
    enum Failure { INCOMPLETE_OR_INVALID_TERMINAL, CONNECT, TIMEOUT, SOCKET_IO, INCOMPLETE_EOF, PROTOCOL, DECODER, INTERRUPTED, IO, OTHER }
    private Phase phase=Phase.CREATED;
    private int httpFamily=0,httpCode=0;
    enum HttpReason { NONE, EMPTY_BODY, MODEL_REQUIRED, MODEL_NOT_FOUND, LOCAL_MODEL_REQUIRED,
        FEATURE_UNSUPPORTED, CONTEXT_LIMIT, BAD_JSON, OPTION_RANGE, CANCELLED, OTHER }
    private HttpReason reason=HttpReason.NONE;
    private int frames=0;

    void phase(Phase next) {
        if(next==null || next.ordinal()!=phase.ordinal()+1)throw new IllegalStateException("nonmonotonic probe phase");
        phase=next;
    }
    void headers(int numericCode) {
        if(phase!=Phase.AWAITING_HEADERS || numericCode<100 || numericCode>599)throw new IllegalStateException("invalid header transition");
        httpCode=numericCode; httpFamily=numericCode/100;phase(Phase.RECEIVED_HEADERS);
    }
    void frame() {
        if(phase==Phase.WAITING_FIRST_FRAME)phase(Phase.STREAMING_FRAMES);
        else if(phase!=Phase.STREAMING_FRAMES)throw new IllegalStateException("unexpected frame transition");
        frames=Math.min(1024,frames+1);
    }
    void classify(int observed,String raw) {
        if(observed!=httpCode || observed/100!=4 || raw==null || raw.length()>8192)return;
        reason=HttpReason.OTHER; // fail closed, never export the body or any substrings
        try{
            Object field=new org.json.JSONObject(raw).opt("error");
            if(!(field instanceof String))return;
            String v=(String)field;
            if(v.equals("missing request body"))reason=HttpReason.EMPTY_BODY;
            else if(v.equals("model is required"))reason=HttpReason.MODEL_REQUIRED;
            else if(observed==404 && v.startsWith("model ") && (v.endsWith(" not found")||v.endsWith(" not found, try pulling it first")))reason=HttpReason.MODEL_NOT_FOUND;
            else if(v.equals("this server cannot run this remote model"))reason=HttpReason.LOCAL_MODEL_REQUIRED;
            else if(v.endsWith("does not support chat")||v.endsWith("does not support thinking"))reason=HttpReason.FEATURE_UNSUPPORTED;
            else if(v.equals("the input length exceeds the context length")||v.equals("the prompt is longer than the context length currently available to the model; shorten the prompt, adjust the context length in settings, or use a model with a longer context length"))reason=HttpReason.CONTEXT_LIMIT;
            else if(v.startsWith("invalid character ")||v.startsWith("json: cannot unmarshal ")||v.equals("unexpected EOF"))reason=HttpReason.BAD_JSON;
            else if(v.equals("top_logprobs must be between 0 and 20"))reason=HttpReason.OPTION_RANGE;
            else if(observed==499 && v.equals("request canceled"))reason=HttpReason.CANCELLED;
        }catch(org.json.JSONException ignored){ /* no raw log, null or unchecked response */ }
    }
    private String boundedHttp(){return " CODE_"+httpCode+" REASON_"+reason.name();}
    private static Failure category(Exception e) {
        if(e instanceof SocketTimeoutException)return Failure.TIMEOUT;
        if(e instanceof ConnectException)return Failure.CONNECT;
        if(e instanceof EOFException)return Failure.INCOMPLETE_EOF;
        if(e instanceof ProtocolException)return Failure.PROTOCOL;
        if(e instanceof CharacterCodingException)return Failure.DECODER;
        if(e instanceof InterruptedIOException || e instanceof InterruptedException)return Failure.INTERRUPTED;
        if(e instanceof SocketException)return Failure.SOCKET_IO;
        if(e instanceof IOException && "CHAT_STREAM_INCOMPLETE".equals(e.getMessage()))return Failure.INCOMPLETE_OR_INVALID_TERMINAL;
        if(e instanceof IOException)return Failure.IO;
        return Failure.OTHER;
    }
    /** Wire format deliberately enumerable; do not interpolate exception strings. */
    String returned(){return phase.name()+" HTTP_"+httpFamily+" FRAME_"+(frames==0?"NONE":frames==1?"ONE":"MANY")+" OK"+boundedHttp();}
    String failed(Exception exception) {
        return phase.name()+" HTTP_"+httpFamily+" FRAME_"+(frames==0?"NONE":frames==1?"ONE":"MANY")+" "+category(exception).name()+boundedHttp();
    }
}
