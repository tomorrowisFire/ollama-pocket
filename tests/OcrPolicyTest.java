package com.ollamapocket.app;
public final class OcrPolicyTest {
    private static int n;
    private static void ok(boolean v,String why){if(!v)throw new AssertionError(why);n++;}
    public static void main(String[] args)throws Exception{
        ok(OcrPolicy.image("a.JPG")&&OcrPolicy.image("a.webp")&&!OcrPolicy.image("a.svg"),"formats");
        ok(OcrPolicy.sample(1920,1080)==1,"normal bitmap");
        ok(OcrPolicy.sample(8000,4000)==4,"downsampling");
        try{OcrPolicy.sample(100000,100000);throw new AssertionError("bomb");}
        catch(IllegalArgumentException e){n++;}
        ok(!OcrPolicy.validBitmap(2049,10)&&OcrPolicy.validBitmap(2048,2048),"pixel cap");
        ok(OcrPolicy.validPage(1)&&!OcrPolicy.validPage(0)&&!OcrPolicy.validPage(10001),"page cap");
        AttachmentText.Result r=OcrPolicy.result("a.png","한국어 中文 日本語",0,0);
        ok(r.ocr&&!r.pdf&&!r.partial&&r.text.contains("한국어 中文 日本語"),"image source");
        r=OcrPolicy.result("a.pdf","hello",3,8);
        ok(r.ocr&&r.ocrPage==3&&r.ocrPages==8&&r.partial&&r.text.startsWith("[Page 3"),"PDF source");
        r=OcrPolicy.result("a.png","x".repeat(7000),0,0);
        ok(r.text.length()<=AttachmentText.MAX_EXCERPT&&r.partial,"excerpt cap");
        try{OcrPolicy.result("a.png"," \n\u0001",0,0);throw new AssertionError("empty accepted");}
        catch(AttachmentText.Failure e){ok(e.problem==AttachmentText.Problem.OCR_NO_TEXT,"empty");}
        ok(AttachmentText.maxBytes("a.png")==16*1024*1024&&OcrPolicy.MAX_BYTES==16*1024*1024,"16 MiB OCR input");
        for(String blank:new String[]{"\u00a0\u3000\u202f","\u0085","\uFFFD\uFFFD","\u200B\u200D\uFEFF",
                String.valueOf((char)0xD800)," ".repeat(6000)+"visible only outside retained prefix"}){
            try{OcrPolicy.result("blank.png",blank,0,0);throw new AssertionError("Non-evidence OCR accepted");}
            catch(AttachmentText.Failure e){ok(e.problem==AttachmentText.Problem.OCR_NO_TEXT,"no retained source text");}
        }
        for(int[] range:new int[][]{{0,1},{1,0},{-1,0},{1,-1},{5,4},{10001,10001}}){
            try{OcrPolicy.result("invalid.pdf","text",range[0],range[1]);throw new AssertionError("Invalid coordinates accepted");}
            catch(AttachmentText.Failure e){ok(e.problem==AttachmentText.Problem.INVALID,"invalid OCR coordinates");}
        }
        r=OcrPolicy.result("surrogate.png","A"+(char)0xD800+"😀"+(char)0xDC00+"B",0,0);
        ok(r.partial&&r.text.endsWith("A\uFFFD😀\uFFFDB"),"malformed Unicode normalized and partial");
        r=OcrPolicy.result("mixed.png","\u00a0\u200D한국어😀",0,0);
        ok(!r.partial&&r.text.endsWith("\u00a0\u200D한국어😀"),"preserve legitimate multilingual source");
        r=OcrPolicy.result("large.pdf","evidence",10000,20000);
        ok(r.ocrPage==10000&&r.ocrPages==20000&&r.partial,"large PDF retains valid physical coordinates");
        System.out.println("OcrPolicyTest PASS: "+n+" assertions");
    }
}
