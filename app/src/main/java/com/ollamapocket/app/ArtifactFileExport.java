package com.ollamapocket.app;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/** Immutable, bounded UTF-8 artifact prepared for a user-selected document destination. */
final class ArtifactFileExport {
    static final int MAX_CHARS=320000, MAX_BYTES=640000;
    static final int MAX_REPORT_BYTES=1024*1024, WRITE_CHUNK=32768;
    enum Format {
        CODE("code","txt","text/plain"), MARKDOWN("table","md","text/markdown"),
        TABLE_CSV("table","csv","text/csv"), CHART_CSV("chart","csv","text/csv"),
        CHART_HTML("chart","html","text/html"),
        REPORT_JSON("report","json","application/json"), REPORT_TEXT("report","txt","text/plain"),
        PROJECT_TEXT("project-version","txt","text/plain");
        final String stem,extension,mime;
        Format(String stem,String extension,String mime){this.stem=stem;this.extension=extension;this.mime=mime;}
        int byteLimit(){return this==REPORT_JSON||this==REPORT_TEXT?MAX_REPORT_BYTES:MAX_BYTES;}
    }
    final Format format;
    private final byte[] bytes;
    private ArtifactFileExport(Format format,byte[] bytes){this.format=format;this.bytes=bytes;}
    static ArtifactFileExport prepare(Format format,String text){
        if(format==null||text==null||text.length()>MAX_CHARS||text.indexOf('\0')>=0)
            throw new IllegalArgumentException("Artifact bounds");
        try{
            ByteBuffer encoded=StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(text));
            if(encoded.remaining()>format.byteLimit())throw new IllegalArgumentException("Artifact byte limit");
            byte[] bytes=new byte[encoded.remaining()];encoded.get(bytes);
            return new ArtifactFileExport(format,bytes);
        }catch(CharacterCodingException e){throw new IllegalArgumentException("Invalid artifact Unicode",e);}
    }
    int size(){return bytes.length;}
    String digest(){
        try{
            byte[] sum=java.security.MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder result=new StringBuilder(sum.length*2);
            final String alphabet="0123456789abcdef";
            for(byte b:sum){result.append(alphabet.charAt((b&255)>>>4));result.append(alphabet.charAt(b&15));}
            return result.toString();
        }catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    String filename(long timestamp){
        if(timestamp<0)throw new IllegalArgumentException("Invalid timestamp");
        return "OnHand-AI-"+format.stem+"-"+timestamp+"."+format.extension;
    }
    void writeTo(OutputStream output)throws IOException{writeSnapshot(output,bytes);}
    /** The caller owns an already admitted, unchanged byte snapshot; this does not
     * change the caller's content/size policy or close the provider. */
    static void writeSnapshot(OutputStream output,byte[] bytes)throws IOException{
        if(output==null||bytes==null)throw new IOException("Missing document destination or snapshot");
        // Each provider call receives its own bounded copy, never the immutable backing
        // array. Observe interruption before/after each blocking call; a provider may
        // already have written a partial destination and cannot be rolled back here.
        int written=0;
        checkInterrupted(written);
        while(written<bytes.length){
            int end=written+Math.min(WRITE_CHUNK,bytes.length-written);
            output.write(java.util.Arrays.copyOfRange(bytes,written,end));
            written=end;
            checkInterrupted(written);
        }
        output.flush();
        checkInterrupted(written);
    }
    private static void checkInterrupted(int written)throws java.io.InterruptedIOException{
        if(Thread.currentThread().isInterrupted()){
            java.io.InterruptedIOException failure=new java.io.InterruptedIOException("Artifact export interrupted");
            failure.bytesTransferred=written;throw failure;
        }
    }
    private static final java.util.regex.Pattern SIGNED_DECIMAL=java.util.regex.Pattern.compile("[+-]?[0-9]+(?:\\.[0-9]+)?");
    /** Validate derived cells again at the export boundary. CSV quoting alone is not
     * formula neutralization. Preserve reviewed content rather than silently rewriting it. */
    private static void requireSafeCell(String field){
        int first=-1;
        for(int i=0;i<field.length();){
            int cp=field.codePointAt(i);i+=Character.charCount(cp);
            int type=Character.getType(cp);
            if(Character.isISOControl(cp)||cp==0x2028||cp==0x2029||
                    cp>=0xD800&&cp<=0xDFFF||
                    type==Character.FORMAT&&cp!=0x200C&&cp!=0x200D)
                throw new IllegalArgumentException("Unsafe CSV control");
            if(first<0&&!Character.isWhitespace(cp)&&!Character.isSpaceChar(cp)&&type!=Character.FORMAT)
                first=cp;
        }
        boolean formula=first=='='||first=='+'||first=='-'||first=='@'||
                first==0xFF1D||first==0xFF0B||first==0xFF0D||first==0xFF20||first==0x2212;
        if(formula&&!SIGNED_DECIMAL.matcher(field).matches())
            throw new IllegalArgumentException("Unneutralized CSV formula");
    }
    /** Convert formula-neutralized TSV, retaining existing cell values and escaping CSV quotes.
     * Destination spreadsheet interpretation remains application dependent. */
    static String csvFromSafeTsv(String tsv){
        if(tsv==null||tsv.length()>160000||tsv.indexOf('\r')>=0||tsv.indexOf('\0')>=0)
            throw new IllegalArgumentException("TSV bounds");
        StringBuilder out=new StringBuilder();int columns=-1,cells=0;
        for(String row:tsv.split("\n",-1)){
            String[] fields=row.split("\t",-1);
            if(columns==-1)columns=fields.length;
            if(columns<2||columns>10||fields.length!=columns||cells+columns>96)
                throw new IllegalArgumentException("Table shape");
            cells+=columns;
            for(int i=0;i<fields.length;i++){
                requireSafeCell(fields[i]);
                if(i>0)out.append(',');
                out.append('"').append(fields[i].replace("\"","\"\"")).append('"');
            }
            out.append("\r\n");
            if(out.length()>MAX_CHARS)throw new IllegalArgumentException("CSV bounds");
        }
        return out.toString();
    }
}
