package com.ollamapocket.app;

import java.util.Locale;

/** Bounded page-labelled text excerpt; independent of Android's PDF parser. */
final class PdfExcerpt {
    static final int MAX_BYTES=500*1024*1024, MAX_PAGES=12;
    private PdfExcerpt(){}
    /** One-shot ownership for an isolated PDF reply. Admission and detachment
     * share one monitor so a timed-out caller cannot orphan a late payload.
     * Cleanup of rejected/detached values is the caller's responsibility and
     * must run outside this monitor. Pure Java for deterministic host tests. */
    static final class ReplySlot<T>{
        private boolean accepting=true;
        private T pending;
        synchronized boolean open(){return accepting;}
        synchronized boolean offer(T value){
            java.util.Objects.requireNonNull(value);
            if(!accepting||pending!=null)return false;
            pending=value;accepting=false;return true;
        }
        synchronized void stop(){accepting=false;}
        synchronized T sealAndTake(){accepting=false;T value=pending;pending=null;return value;}
    }
    static boolean supports(String name){
        return name!=null&&name.toLowerCase(Locale.ROOT).endsWith(".pdf");
    }
    static final class Builder {
        private final int pages,first;
        private final StringBuilder out=new StringBuilder();
        private int examined,withText;
        private boolean partial,started,hasText,exhausted;
        Builder(int pages){this(pages,1);}
        Builder(int pages,int first){
            if(pages<=0||!OcrPolicy.validPage(first)||first>pages)throw new IllegalArgumentException("Invalid page range");
            this.pages=pages;this.first=first;partial=first>1||pages>MAX_PAGES;
        }
        boolean canReadPage(){
            return !full()&&examined<Math.min(pages-first+1,MAX_PAGES);
        }
        void startPage(int index){
            if(started||!canReadPage()||index!=first+examined)throw new IllegalStateException("Unexpected page");
            started=true;hasText=false;examined++;
        }
        void append(String text){
            if(!started)throw new IllegalStateException("No page");
            if(exhausted||text==null||text.isEmpty()||!useful(text,text.length()))return;
            if(!hasText){
                String label="\n[Page "+(first+examined-1)+"]\n";
                int end=prefixEnd(text,AttachmentText.MAX_EXCERPT-out.length()-label.length());
                // Never count or emit a readable page when only its generated label,
                // whitespace or an incomplete supplementary character would fit.
                if(!useful(text,end)){partial=true;exhausted=true;return;}
                add(label);hasText=true;withText++;
            }
            add(text);
            if(!exhausted)add("\n");
        }
        private static int prefixEnd(String text,int room){
            int end=Math.max(0,Math.min(room,text.length()));
            if(end>0&&end<text.length()&&Character.isHighSurrogate(text.charAt(end-1))&&
                    Character.isLowSurrogate(text.charAt(end)))end--;
            return end;
        }
        private static boolean useful(String text,int end){
            for(int i=0;i<end;){
                int cp=text.codePointAt(i);i+=Character.charCount(cp);
                if(cp>=0xD800&&cp<=0xDFFF||cp==0xFFFD)continue;
                if(!Character.isWhitespace(cp)&&!Character.isSpaceChar(cp)&&!Character.isISOControl(cp))return true;
            }
            return false;
        }
        private void add(String text){
            if(exhausted)return;
            int end=prefixEnd(text,AttachmentText.MAX_EXCERPT-out.length());
            for(int i=0;i<end;){
                int cp=text.codePointAt(i);i+=Character.charCount(cp);
                if(cp>=0xD800&&cp<=0xDFFF){out.append('\uFFFD');partial=true;}
                else if(Character.isISOControl(cp)&&cp!='\t'&&cp!='\n'&&cp!='\r')out.append(' ');
                else out.appendCodePoint(cp);
            }
            // A clipped prefix must not silently admit a later noncontiguous block.
            if(end<text.length()){partial=true;exhausted=true;}
        }
        void endPage(){
            if(!started)throw new IllegalStateException("No page");
            if(!hasText)partial=true;
            started=false;
        }
        boolean full(){return exhausted||out.length()>=AttachmentText.MAX_EXCERPT;}
        void markPartial(){partial=true;}
        int total(){return pages;}
        int examined(){return examined;}
        int withText(){return withText;}
        boolean partial(){return partial||examined<pages;}
        String text(){return out.toString().trim();}
        AttachmentText.Result result(String name)throws AttachmentText.Failure{
            if(started)throw new IllegalStateException("Page still open");
            if(withText==0||text().isEmpty())throw new AttachmentText.Failure(AttachmentText.Problem.PDF_NO_TEXT);
            return new AttachmentText.Result(AttachmentText.safeName(name),text(),partial(),false,true,pages,examined,withText,false,0,0,0,0,0,first);
        }
    }
}
