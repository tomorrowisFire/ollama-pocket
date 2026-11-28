package com.ollamapocket.app;

import java.io.*;
import java.util.*;

/** Private versioned plan/report payload, not a shareable export or an execution entitlement. */
final class DeepSessionPlanCodec {
    private static final int MAGIC=0x4f485031,MAX_BYTES=2*1024*1024;
    private static final int MAX_SOURCES=20,MAX_UNITS=80,UNIT_CHARS=1400,NOTE_CHARS=420;
    private static final long MAX_FILE=500L*1024*1024,MAX_TOTAL=2L*1024*1024*1024;
    enum Kind { TEXT, OFFICE, PDF }
    enum Status { COMPLETED, STOPPED, FAILED }
    static final class Source {
        final String name,text; final Kind kind; final boolean partial;
        final int pages,examined,readable; final long bytes;
        Source(String name,String text,Kind kind,boolean partial,int pages,int examined,int readable,long bytes){
            this.name=name;this.text=text;this.kind=kind;this.partial=partial;
            this.pages=pages;this.examined=examined;this.readable=readable;this.bytes=bytes;
        }
    }
    static final class Unit {
        final int source,index,start,end;
        Unit(int source,int index,int start,int end){this.source=source;this.index=index;this.start=start;this.end=end;}
    }
    static final class Report {
        final Status status;final List<String> notes;final int groups,reused,requests;
        final String synthesis,stopReason;final boolean contextLimited;final long elapsedMillis;
        Report(Status status,List<String> notes,int groups,int reused,String synthesis,boolean contextLimited,
               String stopReason,int requests,long elapsedMillis){
            this.status=status;this.notes=freeze(notes);this.groups=groups;this.reused=reused;
            this.synthesis=synthesis;this.contextLimited=contextLimited;this.stopReason=stopReason;
            this.requests=requests;this.elapsedMillis=elapsedMillis;
        }
    }
    static final class Snapshot {
        final String goal,model;final List<Source> sources;final List<Unit> units;
        final Report published,progress;
        Snapshot(String goal,String model,List<Source> sources,List<Unit> units,Report published,Report progress){
            this.goal=goal;this.model=model;this.sources=freeze(sources);this.units=freeze(units);
            this.published=published;this.progress=progress;
        }
    }
    private DeepSessionPlanCodec(){}
    private static <T> List<T> freeze(List<T> list){return Collections.unmodifiableList(new ArrayList<>(list));}
    private static void require(boolean ok){if(!ok)throw new IllegalArgumentException("Invalid deep-session payload");}
    private static boolean content(String s){
        if(s==null)return false;
        for(int i=0;i<s.length();){int cp=s.codePointAt(i);i+=Character.charCount(cp);
            if(cp>0x20&&cp!=0x85&&!Character.isWhitespace(cp)&&!Character.isSpaceChar(cp))return true;}
        return false;
    }
    private static boolean bounded(String s,int max){return s!=null&&s.length()<=max;}
    private static boolean boundary(String s,int at){return at==0||at==s.length()||
        !(Character.isHighSurrogate(s.charAt(at-1))&&Character.isLowSurrogate(s.charAt(at)));}
    private static boolean resumable(Report r){return r.status!=Status.COMPLETED&&!r.contextLimited&&!r.notes.isEmpty();}
    static void validate(Snapshot s){
        require(s!=null&&bounded(s.goal,300)&&content(s.goal)&&s.goal.equals(s.goal.trim())&&bounded(s.model,256)&&content(s.model));
        int count=s.sources.size(),n=s.units.size();require(count>=1&&count<=MAX_SOURCES&&n>=count&&n<=MAX_UNITS);
        int quota=Math.max(24,count*4)/count;long total=0;
        int[] counts=new int[count],ends=new int[count];
        for(Source x:s.sources){
            require(x!=null&&x.kind!=null&&bounded(x.name,180)&&content(x.name)&&bounded(x.text,quota*(UNIT_CHARS-1))&&content(x.text)&&
                x.bytes>=-1&&x.bytes<=MAX_FILE);
            if(x.bytes>=0){require(x.bytes<=MAX_TOTAL-total);total+=x.bytes;}
            if(x.kind==Kind.PDF)require(x.pages>=1&&x.examined>=1&&x.examined<=x.pages&&x.readable>=1&&x.readable<=x.examined);
        }
        int prevRound=-1,prevSource=-1;
        for(Unit u:s.units){
            require(u!=null&&u.source>=0&&u.source<count&&u.index==counts[u.source]&&u.index<quota);
            Source x=s.sources.get(u.source);
            require(u.start==ends[u.source]&&u.end>u.start&&u.end<=x.text.length()&&u.end-u.start<=UNIT_CHARS&&
                boundary(x.text,u.start)&&boundary(x.text,u.end));
            require(u.index>prevRound||u.index==prevRound&&u.source>prevSource);
            prevRound=u.index;prevSource=u.source;counts[u.source]++;ends[u.source]=u.end;
        }
        for(int i=0;i<count;i++)require(counts[i]>0&&(ends[i]==s.sources.get(i).text.length()||counts[i]==quota));
        validateReport(s,s.published);
        if(s.progress!=null){
            validateReport(s,s.progress);Report p=s.published,r=s.progress;
            require(resumable(p)&&resumable(r)&&r.notes.size()>p.notes.size()&&r.reused>=p.notes.size()&&r.reused<r.notes.size());
            for(int i=0;i<p.notes.size();i++)require(p.notes.get(i).equals(r.notes.get(i)));
        }
    }
    private static void validateReport(Snapshot s,Report r){
        int n=s.units.size();require(r!=null&&r.status!=null&&r.notes.size()<=n&&r.reused>=0&&r.reused<=r.notes.size()&&
            r.groups>=0&&r.groups<=Math.max(1,n-1)&&(r.groups==0||r.notes.size()==n)&&r.elapsedMillis>=0&&
            r.requests>=0&&r.requests<=n+Math.max(1,n-1)+1-r.reused&&bounded(r.synthesis,1800));
        boolean complete=r.status==Status.COMPLETED;
        if(complete)require(r.notes.size()==n&&!r.contextLimited&&content(r.synthesis));
        else require(r.synthesis.isEmpty()&&(!r.contextLimited||r.status==Status.FAILED));
        if(r.status==Status.STOPPED)require(Arrays.asList("USER","DEADLINE","THERMAL","MEMORY","SERVER","COOP","UNKNOWN").contains(r.stopReason));
        else require(r.stopReason==null);
        int dispatched=r.groups+(complete?1:0);
        for(int i=0;i<r.notes.size();i++){
            String note=r.notes.get(i);Unit u=s.units.get(i);Source x=s.sources.get(u.source);
            require(bounded(note,NOTE_CHARS)&&content(note));
            boolean evidence=content(x.text.substring(u.start,u.end));
            if(!evidence)require(note.equals("[Whitespace-only extracted range]"));
            if(i>=r.reused&&evidence)dispatched++;
        }
        require(r.requests>=dispatched&&(!complete||r.requests==dispatched));
    }
    private static void string(DataOutputStream out,String s)throws IOException{
        out.writeInt(s.length());for(int i=0;i<s.length();i++)out.writeChar(s.charAt(i));
    }
    private static int count(DataInputStream in,int max)throws IOException{
        int n=in.readInt();if(n<0||n>max)throw new IOException("Checkpoint field length");return n;
    }
    private static String string(DataInputStream in,int max)throws IOException{
        int n=count(in,max);if(n>in.available()/2)throw new EOFException("Checkpoint string");
        char[] chars=new char[n];for(int i=0;i<n;i++)chars[i]=in.readChar();return new String(chars);
    }
    private static boolean flag(DataInputStream in)throws IOException{
        int n=in.readUnsignedByte();if(n>1)throw new IOException("Checkpoint boolean");return n==1;
    }
    private static <T> T choice(DataInputStream in,T[] options)throws IOException{
        int n=in.readUnsignedByte();if(n>=options.length)throw new IOException("Checkpoint enum");return options[n];
    }
    private static void report(DataOutputStream out,Report r)throws IOException{
        out.writeByte(r.status.ordinal());out.writeInt(r.notes.size());for(String note:r.notes)string(out,note);
        out.writeInt(r.groups);out.writeInt(r.reused);string(out,r.synthesis);out.writeBoolean(r.contextLimited);
        string(out,r.stopReason==null?"":r.stopReason);out.writeInt(r.requests);out.writeLong(r.elapsedMillis);
    }
    private static Report report(DataInputStream in)throws IOException{
        Status status=choice(in,Status.values());int n=count(in,MAX_UNITS);List<String> notes=new ArrayList<>(n);
        for(int i=0;i<n;i++)notes.add(string(in,NOTE_CHARS));
        int groups=in.readInt(),reused=in.readInt();String synthesis=string(in,1800);boolean limited=flag(in);
        String reason=string(in,16);return new Report(status,notes,groups,reused,synthesis,limited,reason.isEmpty()?null:reason,in.readInt(),in.readLong());
    }
    static byte[] encode(Snapshot s)throws IOException{
        validate(s);ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(DataOutputStream out=new DataOutputStream(bytes)){
            out.writeInt(MAGIC);string(out,s.goal);string(out,s.model);out.writeInt(s.sources.size());
            for(Source x:s.sources){string(out,x.name);string(out,x.text);out.writeByte(x.kind.ordinal());out.writeBoolean(x.partial);
                out.writeInt(x.pages);out.writeInt(x.examined);out.writeInt(x.readable);out.writeLong(x.bytes);}
            out.writeInt(s.units.size());for(Unit u:s.units){out.writeInt(u.source);out.writeInt(u.index);out.writeInt(u.start);out.writeInt(u.end);}
            report(out,s.published);out.writeBoolean(s.progress!=null);if(s.progress!=null)report(out,s.progress);
        }
        byte[] data=bytes.toByteArray();require(data.length<=MAX_BYTES);return data;
    }
    /** Exact recorded layout must also be compared against the live Plan at application restore. */
    static Snapshot decode(byte[] data)throws IOException{
        if(data==null||data.length<4||data.length>MAX_BYTES)throw new IOException("Checkpoint payload size");
        try(DataInputStream in=new DataInputStream(new ByteArrayInputStream(data))){
            if(in.readInt()!=MAGIC)throw new IOException("Unsupported checkpoint version");
            String goal=string(in,300),model=string(in,256);int n=count(in,MAX_SOURCES);
            if(n==0)throw new IOException("Checkpoint source count");
            int quota=Math.max(24,n*4)/n;List<Source> sources=new ArrayList<>(n);
            for(int i=0;i<n;i++)sources.add(new Source(string(in,180),string(in,quota*(UNIT_CHARS-1)),choice(in,Kind.values()),flag(in),
                in.readInt(),in.readInt(),in.readInt(),in.readLong()));
            int m=count(in,MAX_UNITS);List<Unit> units=new ArrayList<>(m);
            for(int i=0;i<m;i++)units.add(new Unit(in.readInt(),in.readInt(),in.readInt(),in.readInt()));
            Report published=report(in),progress=flag(in)?report(in):null;
            if(in.read()!=-1)throw new IOException("Trailing checkpoint data");
            Snapshot snapshot=new Snapshot(goal,model,sources,units,published,progress);
            try{validate(snapshot);}catch(IllegalArgumentException e){throw new IOException("Invalid checkpoint state",e);}
            return snapshot;
        }
    }
}
