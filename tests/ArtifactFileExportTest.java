package com.ollamapocket.app;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Random;

public final class ArtifactFileExportTest {
    private static int n;
    private static void ok(boolean pass){n++;if(!pass)throw new AssertionError("check "+n);}
    private static void rejects(Runnable r){try{r.run();throw new AssertionError("Accepted invalid input");}catch(IllegalArgumentException expected){n++;}}
    private static void exact(ArtifactFileExport.Format f,String input)throws IOException{
        ArtifactFileExport export=ArtifactFileExport.prepare(f,input);
        ByteArrayOutputStream out=new ByteArrayOutputStream();export.writeTo(out);
        ok(out.toString(StandardCharsets.UTF_8).equals(input));
        ok(export.size()==input.getBytes(StandardCharsets.UTF_8).length);
        ok(export.filename(123).equals("OnHand-AI-"+f.stem+"-123."+f.extension));
        export.writeTo(new OutputStream(){public void write(int b){}public void write(byte[] b){java.util.Arrays.fill(b,(byte)0);}});
        out.reset();export.writeTo(out);ok(out.toString(StandardCharsets.UTF_8).equals(input));
    }
    public static void main(String[] args)throws IOException{
        for(ArtifactFileExport.Format format:ArtifactFileExport.Format.values()){
            for(String input:new String[]{"","a\r\nb\n","한국어 日本語 中文 😀","<tag>\" & 'x'","  \t\n"})exact(format,input);
        }
        ok(ArtifactFileExport.Format.REPORT_JSON.mime.equals("application/json"));
        ok(ArtifactFileExport.Format.REPORT_JSON.extension.equals("json"));
        ok(ArtifactFileExport.Format.REPORT_TEXT.mime.equals("text/plain"));
        ok(ArtifactFileExport.Format.PROJECT_TEXT.stem.equals("project-version"));
        exact(ArtifactFileExport.Format.REPORT_JSON,"{\"status\":\"STOPPED\",\"synthesis\":null}");
        exact(ArtifactFileExport.Format.PROJECT_TEXT,"historical version\n  한글 😀\n");
        exact(ArtifactFileExport.Format.REPORT_JSON,"한".repeat(120000));
        // A multilingual wide-batch report may exceed the old UTF-8 byte cap while
        // remaining within the same reviewed character limit.
        String wide="한".repeat(280000);
        exact(ArtifactFileExport.Format.REPORT_JSON,wide);
        exact(ArtifactFileExport.Format.REPORT_TEXT,wide);
        exact(ArtifactFileExport.Format.REPORT_TEXT,"한".repeat(320000));
        rejects(()->ArtifactFileExport.prepare(ArtifactFileExport.Format.PROJECT_TEXT,wide));
        rejects(()->ArtifactFileExport.prepare(ArtifactFileExport.Format.REPORT_JSON,"x".repeat(320001)));
        ok(ArtifactFileExport.Format.REPORT_JSON.byteLimit()==1024*1024&&ArtifactFileExport.Format.CODE.byteLimit()==640000);
        String safe="Name\tValue\tEmpty\n'=SUM(A1:A9)\t\"a,b\"\t\n한글😀\t-12.5\t001";
        ok(ArtifactFileExport.csvFromSafeTsv(safe).equals("\"Name\",\"Value\",\"Empty\"\r\n\"'=SUM(A1:A9)\",\"\"\"a,b\"\"\",\"\"\r\n\"한글😀\",\"-12.5\",\"001\"\r\n"));
        // A future caller passing raw TSV must not bypass the existing spreadsheet policy.
        for(String raw:new String[]{"=1+2","+SUM(A1:A2)","-1+2","@SUM(A1:A2)","  =1",
                "\u3000=1","\u200d=1","＝1","＋1","－1","＠x","−1","\u202eabc",
                "a\u0085b","a\u2028b","a\u2029b","a\uD800b","a\uDC00b"})
            rejects(()->ArtifactFileExport.csvFromSafeTsv("head\t"+raw));
        for(String admitted:new String[]{"-12.5","+12","0","'=1+2","'  =1","'＠x","한국어 😀","a\u200db"})
            ok(ArtifactFileExport.csvFromSafeTsv("head\t"+admitted).equals("\"head\",\""+admitted+"\"\r\n"));
        rejects(()->ArtifactFileExport.csvFromSafeTsv("a\tb\nc"));
        rejects(()->ArtifactFileExport.csvFromSafeTsv("a\tb\r"));
        rejects(()->ArtifactFileExport.csvFromSafeTsv("a\t\0"));
        rejects(()->ArtifactFileExport.csvFromSafeTsv("a\t".repeat(10)+"b"));
        rejects(()->ArtifactFileExport.csvFromSafeTsv("a\tb\n".repeat(49)+"a\tb"));
        rejects(()->ArtifactFileExport.csvFromSafeTsv("x".repeat(160001)));
        rejects(()->ArtifactFileExport.prepare(null,"x"));
        rejects(()->ArtifactFileExport.prepare(ArtifactFileExport.Format.CODE,null));
        rejects(()->ArtifactFileExport.prepare(ArtifactFileExport.Format.CODE,"a\0b"));
        rejects(()->ArtifactFileExport.prepare(ArtifactFileExport.Format.CODE,"\ud800"));
        rejects(()->ArtifactFileExport.prepare(ArtifactFileExport.Format.CODE,"\udc00"));
        rejects(()->ArtifactFileExport.prepare(ArtifactFileExport.Format.CODE,"x".repeat(320001)));
        rejects(()->ArtifactFileExport.prepare(ArtifactFileExport.Format.CODE,"한".repeat(213334)));
        exact(ArtifactFileExport.Format.CODE,"한".repeat(213333));
        exact(ArtifactFileExport.Format.CODE,"😀".repeat(160000));
        Random random=new Random(1128);
        String[] fragments={"a","한","😀","\"",",","\r\n","\t","\\","\u200d"};
        for(int i=0;i<1000;i++){
            StringBuilder text=new StringBuilder();for(int j=random.nextInt(100);j>0;j--)text.append(fragments[random.nextInt(fragments.length)]);
            exact(ArtifactFileExport.Format.values()[i%ArtifactFileExport.Format.values().length],text.toString());
        }
        ArtifactFileExport sample=ArtifactFileExport.prepare(ArtifactFileExport.Format.CODE,"x");
        rejects(()->sample.filename(-1));
        try{sample.writeTo(null);throw new AssertionError("Null output accepted");}catch(IOException expected){n++;}
        try{sample.writeTo(new OutputStream(){public void write(int b)throws IOException{throw new IOException("provider");}});throw new AssertionError("Write failure lost");}catch(IOException expected){n++;}
        // Chunked provider writes preserve exact bytes even when a UTF-8 sequence spans chunks.
        String boundary="a".repeat(ArtifactFileExport.WRITE_CHUNK-1)+"😀"+"한".repeat(30000);
        ArtifactFileExport big=ArtifactFileExport.prepare(ArtifactFileExport.Format.REPORT_TEXT,boundary);
        ByteArrayOutputStream copied=new ByteArrayOutputStream();
        int[] writes={0},flushes={0};
        big.writeTo(new OutputStream(){
            public void write(int b){throw new AssertionError("Unbounded/single-byte write");}
            public void write(byte[] b){ok(b.length>0&&b.length<=ArtifactFileExport.WRITE_CHUNK);writes[0]++;copied.write(b,0,b.length);java.util.Arrays.fill(b,(byte)0);}
            public void flush(){flushes[0]++;}
        });
        ok(writes[0]>1&&flushes[0]==1&&copied.toString(StandardCharsets.UTF_8).equals(boundary));
        copied.reset();big.writeTo(copied);ok(copied.toString(StandardCharsets.UTF_8).equals(boundary));
        int[] calls={0};
        try{
            Thread.currentThread().interrupt();
            big.writeTo(new OutputStream(){public void write(int b){calls[0]++;}});
            throw new AssertionError("Pre-interrupted write succeeded");
        }catch(java.io.InterruptedIOException expected){
            ok(expected.bytesTransferred==0&&calls[0]==0&&Thread.currentThread().isInterrupted());
        }finally{Thread.interrupted();}
        try{
            big.writeTo(new OutputStream(){
                public void write(int b){throw new AssertionError();}
                public void write(byte[] b){calls[0]++;Thread.currentThread().interrupt();}
                public void flush(){throw new AssertionError("Flush after cancellation");}
            });
            throw new AssertionError("Cancelled export succeeded");
        }catch(java.io.InterruptedIOException expected){
            ok(calls[0]==1&&expected.bytesTransferred==ArtifactFileExport.WRITE_CHUNK&&Thread.currentThread().isInterrupted());
        }finally{Thread.interrupted();}
        try{
            sample.writeTo(new OutputStream(){
                public void write(int b){}
                public void flush(){Thread.currentThread().interrupt();}
            });
            throw new AssertionError("Interrupted flush succeeded");
        }catch(java.io.InterruptedIOException expected){ok(expected.bytesTransferred==1);}
        finally{Thread.interrupted();}
        try{
            sample.writeTo(new OutputStream(){public void write(int b){}public void flush()throws IOException{throw new IOException("flush failed");}});
            throw new AssertionError("Flush failure lost");
        }catch(IOException expected){ok("flush failed".equals(expected.getMessage()));}
        // Legacy chat exports retain their larger admitted limit; share the writer, not the artifact cap.
        byte[] history=("한국어😀\n".repeat(110000)).getBytes(StandardCharsets.UTF_8);
        ok(history.length>ArtifactFileExport.MAX_REPORT_BYTES);
        ByteArrayOutputStream historyOut=new ByteArrayOutputStream();
        ArtifactFileExport.writeSnapshot(new OutputStream(){
            public void write(int b){throw new AssertionError("Unbounded history write");}
            public void write(byte[] b){ok(b.length>0&&b.length<=ArtifactFileExport.WRITE_CHUNK);historyOut.write(b,0,b.length);java.util.Arrays.fill(b,(byte)0);}
        },history);
        ok(java.util.Arrays.equals(history,historyOut.toByteArray()));
        try{ArtifactFileExport.writeSnapshot(historyOut,null);throw new AssertionError("Null snapshot");}
        catch(IOException expected){n++;}
        System.out.println("PASS: "+n+" exact UTF-8 artifact export assertions");
    }
}
