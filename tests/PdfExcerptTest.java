package com.ollamapocket.app;

public final class PdfExcerptTest {
    private static int n;
    private static void ok(boolean v,String why){if(!v)throw new AssertionError(why);n++;}
    public static void main(String[] args)throws Exception{
        PdfExcerpt.Builder b=new PdfExcerpt.Builder(3);
        b.startPage(1);b.append("한국어 中文 日本語");b.endPage();
        b.startPage(2);b.append(" \n\u0001");b.append("\u00a0\u3000\u202f\u0085");b.endPage();
        b.startPage(3);b.append("Third");b.endPage();
        AttachmentText.Result r=b.result("Sample.PDF");
        ok(r.pdf&&!r.office&&r.pdfPages==3&&r.pdfExamined==3&&r.pdfTextPages==2,"metadata");
        ok(r.text.contains("[Page 1]\n한국어 中文 日本語")&&r.text.contains("[Page 3]\nThird"),"page references");
        ok(r.partial&&!r.text.contains("[Page 2]"),"no invented text");
        PdfExcerpt.Builder longDoc=new PdfExcerpt.Builder(100);
        for(int i=1;i<=12;i++){ok(longDoc.canReadPage(),"page "+i);longDoc.startPage(i);longDoc.append("Test");longDoc.endPage();}
        ok(!longDoc.canReadPage()&&longDoc.result("long.pdf").partial,"page cap");
        PdfExcerpt.Builder large=new PdfExcerpt.Builder(1);
        large.startPage(1);large.append("x".repeat(7000));large.endPage();
        ok(large.result("x.pdf").text.length()<=AttachmentText.MAX_EXCERPT&&large.partial(),"excerpt cap");
        PdfExcerpt.Builder empty=new PdfExcerpt.Builder(1);
        empty.startPage(1);empty.append("\uFFFD \t");empty.endPage();
        try{empty.result("scan.pdf");throw new AssertionError("invented text");}
        catch(AttachmentText.Failure e){ok(e.problem==AttachmentText.Problem.PDF_NO_TEXT,"no text distinct from corruption");}
        ok(PdfExcerpt.supports("a.PDF")&&!PdfExcerpt.supports("a.png"),"extension");
        ok(AttachmentText.maxBytes("a.pdf")==500*1024*1024&&PdfExcerpt.MAX_BYTES==500*1024*1024,"500 MiB PDF cap");
        PdfExcerpt.Builder control=new PdfExcerpt.Builder(1);
        control.startPage(1);control.append("a\u0001b");control.endPage();
        ok(control.result("a.pdf").text.endsWith("a b"),"control sanitization");
        PdfExcerpt.Builder later=new PdfExcerpt.Builder(25,13);
        later.startPage(13);later.append("Later");later.endPage();
        AttachmentText.Result p=later.result("a.pdf");
        ok(p.pdfFirst==13&&p.pdfExamined==1&&p.text.startsWith("[Page 13]"),"physical page offset");
        ok(p.sourceName().contains("pages 13–13")&&p.partial,"page source range");
        try{new PdfExcerpt.Builder(3,4);throw new AssertionError("page range");}
        catch(IllegalArgumentException e){n++;}
        // The old implementation counted a page whose body did not fit after its label.
        PdfExcerpt.Builder boundary=new PdfExcerpt.Builder(3);
        boundary.startPage(1);boundary.append("x".repeat(5978));boundary.endPage();
        ok(boundary.canReadPage(),"last available page");
        boundary.startPage(2);boundary.append("😀later");boundary.append("not a retained prefix");boundary.endPage();
        AttachmentText.Result clipped=boundary.result("boundary.pdf");
        ok(clipped.pdfExamined==2&&clipped.pdfTextPages==1,"no label-only readable page");
        ok(!clipped.text.contains("[Page 2]")&&!clipped.text.contains("not a retained prefix"),"no fabricated or noncontiguous retained body");
        ok(boundary.full()&&!boundary.canReadPage()&&clipped.partial,"stop after clipped body");
        PdfExcerpt.Builder whitespace=new PdfExcerpt.Builder(1);
        whitespace.startPage(1);whitespace.append(" ".repeat(6000)+"actual");whitespace.endPage();
        try{whitespace.result("blank-prefix.pdf");throw new AssertionError("Label is not source evidence");}
        catch(AttachmentText.Failure ex){ok(ex.problem==AttachmentText.Problem.PDF_NO_TEXT,"no visible retained text");}
        PdfExcerpt.Builder split=new PdfExcerpt.Builder(1);
        split.startPage(1);split.append("x".repeat(5989)+"😀tail");split.append("later");split.endPage();
        AttachmentText.Result safe=split.result("unicode.pdf");
        ok(safe.partial&&split.full()&&!safe.text.contains("later"),"surrogate clipping seals prefix");
        ok(!Character.isHighSurrogate(safe.text.charAt(safe.text.length()-1)),"valid UTF-16 boundary");
        PdfExcerpt.Builder malformed=new PdfExcerpt.Builder(1);
        malformed.startPage(1);malformed.append("a"+(char)0xD800+"b");malformed.endPage();
        AttachmentText.Result repaired=malformed.result("malformed.pdf");
        ok(repaired.partial&&repaired.text.endsWith("a\uFFFDb"),"malformed input marked partial and normalized");
        // Ownership tests use inert objects, not Android Binder or SharedMemory.
        var accepted=new PdfExcerpt.ReplySlot<Object>();Object firstReply=new Object(),duplicate=new Object();
        ok(accepted.open()&&accepted.offer(firstReply)&&!accepted.open(),"single accepted response");
        ok(!accepted.offer(duplicate),"duplicate rejected");
        accepted.stop();
        ok(accepted.sealAndTake()==firstReply&&accepted.sealAndTake()==null,"transfer exactly once despite disconnect");
        ok(!accepted.offer(duplicate),"late reply rejected");
        var timedOut=new PdfExcerpt.ReplySlot<Object>();
        ok(timedOut.sealAndTake()==null&&!timedOut.offer(firstReply),"timeout seals before late callback");
        var failed=new PdfExcerpt.ReplySlot<Object>();failed.stop();
        ok(!failed.offer(firstReply)&&failed.sealAndTake()==null,"failed binding seals admission");
        var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try{
            for(int i=0;i<128;i++){
                var slot=new PdfExcerpt.ReplySlot<Object>();
                var start=new java.util.concurrent.CountDownLatch(1);
                var offered=pool.submit(()->{start.await();return slot.offer(firstReply);});
                var detached=pool.submit(()->{start.await();return slot.sealAndTake();});
                start.countDown();
                boolean admitted=offered.get(5,java.util.concurrent.TimeUnit.SECONDS);
                Object value=detached.get(5,java.util.concurrent.TimeUnit.SECONDS);
                ok(admitted?value==firstReply:value==null,"racing close/offer has exact cleanup owner");
                ok(slot.sealAndTake()==null&&!slot.offer(duplicate),"no unowned late result");
            }
        }finally{pool.shutdownNow();}
        System.out.println("PdfExcerptTest PASS: "+n+" assertions");
    }
}
