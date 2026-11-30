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
    private int httpFamily=0;
    private int frames=0;

    void phase(Phase next) {
        if(next==null || next.ordinal()!=phase.ordinal()+1)throw new IllegalStateException("nonmonotonic probe phase");
        phase=next;
    }
    void headers(int numericCode) {
        if(phase!=Phase.AWAITING_HEADERS || numericCode<100 || numericCode>599)throw new IllegalStateException("invalid header transition");
        httpFamily=numericCode/100;phase(Phase.RECEIVED_HEADERS);
    }
    void frame() {
        if(phase==Phase.WAITING_FIRST_FRAME)phase(Phase.STREAMING_FRAMES);
        else if(phase!=Phase.STREAMING_FRAMES)throw new IllegalStateException("unexpected frame transition");
        frames=Math.min(1024,frames+1);
    }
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
    String returned(){return phase.name()+" HTTP_"+httpFamily+" FRAME_"+(frames==0?"NONE":frames==1?"ONE":"MANY")+" OK";}
    String failed(Exception exception) {
        return phase.name()+" HTTP_"+httpFamily+" FRAME_"+(frames==0?"NONE":frames==1?"ONE":"MANY")+" "+category(exception).name();
    }
}
