package com.ollamapocket.app;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public final class DocumentEvidenceReviewTest {
    private static int checks;
    private static void ok(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static void reject(Runnable action){
        checks++;try{action.run();}catch(IllegalArgumentException expected){return;}
        throw new AssertionError("Expected evidence refusal");
    }
    private static DocumentBatchPolicy.Source source(String name,String text){
        return new DocumentBatchPolicy.Source(name,text,DocumentBatchPolicy.Kind.TEXT,false,0,0,0);
    }
    private static DocumentBatchReport full(List<DocumentBatchPolicy.Source> sources,String synthesis,AtomicInteger calls){
        var plan=new DocumentBatchPolicy.Plan("Review exact evidence",sources);
        var result=DocumentBatchPolicy.analyze(plan,(prompt,chars,tokens)->{
            calls.incrementAndGet();return prompt.contains("final analysis")?synthesis:"Generated note [D99-S99], not source evidence.";
        },()->false,x->{});
        if(result.status!=DocumentBatchPolicy.Status.COMPLETED)throw new AssertionError("Fixture completion");
        return new DocumentBatchReport(plan,result,"fixture-model",null,calls.get(),100);
    }
    private static DocumentBatchReport wrapped(DocumentBatchReport report){
        return new DocumentBatchReport(report.plan,report.result,report.model,report.stopReason,report.requests,report.elapsedMillis);
    }
    private static DocumentBatchReport partial(DocumentBatchReport report,int count){
        List<DocumentBatchPolicy.Note> prefix=report.completed.subList(0,count);
        var result=new DocumentBatchPolicy.Result(DocumentBatchPolicy.Status.STOPPED,prefix,0,"");
        int requests=0;for(var note:prefix)if(AttachmentText.hasContent(note.unit.text))requests++;
        return new DocumentBatchReport(report.plan,result,report.model,"USER",requests,50);
    }
    private static void exactSelection()throws Exception{
        AtomicInteger calls=new AtomicInteger();
        String first=" \r\n한글 😀 日本語\t"+"x".repeat(1500)+"  ";
        String second="SAME-NAME-SECOND\r\nquoted [D1-S1]";
        var report=full(List.of(source("same.txt",first),source("same.txt",second)),
            "Conclusion [D1-S1] [d1-s1] [D01-S1] [D2-S99] [D99-S1]",calls);
        String before=report.json();int requests=calls.get();Object screen=new Object();
        var review=new DocumentEvidenceReview(screen,report,null,null);
        ok(review.assessed&&review.unlinkedReferences==4,"Only exact known synthesis references get badges");
        ok(review.entries().size()==report.completed.size(),"Every actual non-whitespace completed note is offered once");
        try{review.entries().clear();throw new AssertionError("Mutable choices");}catch(UnsupportedOperationException expected){checks++;}
        for(int i=0;i<review.entries().size();i++){
            var entry=review.entries().get(i);var note=report.completed.get(i);
            var shown=review.read(entry,screen,wrapped(report),null,null);
            ok(entry.id.equals(note.unit.id())&&entry.name.equals(report.plan.sources.get(note.unit.source).name),"Choice retains source ID and name");
            ok(entry.start==note.unit.start&&entry.end==note.unit.end,"Exact source offsets are retained");
            ok(shown.excerpt.equals(report.extracted(note))&&shown.excerpt.equals(note.unit.text),"The whole original excerpt is displayed unchanged");
            ok(shown.generated.equals(note.text)&&!shown.excerpt.equals(shown.generated),"Generated note remains separate from original evidence");
            ok(entry.referenced==entry.id.equals("D1-S1"),"Generated fake IDs cannot invent a reference badge");
            ok(entry.end-entry.start<=DocumentBatchPolicy.UNIT_CHARS,"No excerpt exceeds the existing bound");
        }
        ok(review.entries().stream().anyMatch(e->e.id.equals("D2-S1")&&e.name.equals("same.txt")),"Duplicate filenames do not merge source identity");
        ok(review.entries().stream().noneMatch(e->e.id.equals("D99-S99")||e.id.equals("D2-S99")),"Generated nonexistent IDs never become choices");
        ok(before.equals(report.json())&&calls.get()==requests,"Reading evidence changes neither report bytes nor inference requests");

        // Existing pure viewer anchors remain usable against the exact same report text after evidence reads.
        String text="x".repeat(4300)+"[D1-S1]"+"y".repeat(4500)+"[D1-S1]";
        var parent=WorkspaceTextPolicy.review(text);var anchor=parent.atMatch("[D1-S1]",4300,4307);
        String page=parent.copy(anchor,false,text);var next=parent.find("[D1-S1]",anchor,true);
        review.read(review.entries().get(0),screen,report,null,null);
        ok(parent.owns(anchor)&&parent.copy(anchor,false,text).equals(page)&&parent.find("[D1-S1]",anchor,true).matchStart==next.matchStart,
            "Evidence policy does not rewrite the parent text/search anchor; native viewport restoration is a separate UI gate");
    }
    private static void partialAndWhitespace(){
        var report=full(List.of(source("records.txt"," ".repeat(1400)+" ".repeat(1399)+"\u00a0"+"VISIBLE 😀")),
            "[D1-S1] [D1-S2] [D1-S3]",new AtomicInteger());
        Object screen=new Object();var all=new DocumentEvidenceReview(screen,report,null,null);
        ok(all.entries().size()==1&&all.entries().get(0).id.equals("D1-S3"),"Whitespace-only records are not source evidence");
        ok(all.unlinkedReferences==2&&all.entries().get(0).referenced,"Whitespace IDs remain unlinked warnings");
        var empty=partial(report,2);var noEvidence=new DocumentEvidenceReview(screen,empty,null,null);
        ok(noEvidence.entries().isEmpty()&&!noEvidence.assessed&&noEvidence.unlinkedReferences==0,"A whitespace-only partial report has no synthesis evidence");

        var many=full(List.of(source("many.txt","A".repeat(4200))),"[D1-S1] [D1-S3]",new AtomicInteger());
        var published=partial(many,1);var progress=partial(many,2);
        var initial=new DocumentEvidenceReview(screen,published,null,null);
        ok(initial.entries().size()==1&&!initial.assessed&&!initial.entries().get(0).referenced,"Partial choices contain only the published completed prefix");
        ok(initial.entries().stream().noneMatch(e->e.id.equals("D1-S2")||e.id.equals("D1-S3")),"Unpublished resume progress and future units are absent");
        var old=initial.entries().get(0);
        reject(()->initial.read(old,screen,progress,null,null));
        ok(!initial.current(screen,published,null,null),"A changed result cannot revive an old choice by returning to an old wrapper");
    }
    private static void identityAndLifetime(){
        var report=full(List.of(source("one.txt","ORIGINAL")),"[D1-S1]",new AtomicInteger());
        Object screen=new Object();byte[] revision=new byte[]{1,2,3};
        var review=new DocumentEvidenceReview(screen,report,"private-session",revision);
        var entry=review.entries().get(0);byte[] saved=revision.clone();revision[0]=9;
        ok(review.current(screen,wrapped(report),"private-session",saved),"Stored revision is defensively copied and same-value revisions match");
        reject(()->review.read(entry,screen,report,"private-session",revision));
        ok(review.entries().isEmpty()&&!review.current(screen,report,"private-session",saved),"Revision loss closes the binding permanently");

        var ownerReview=new DocumentEvidenceReview(screen,report,null,null);var owned=ownerReview.entries().get(0);
        reject(()->ownerReview.read(owned,new Object(),report,null,null));
        ok(ownerReview.entries().isEmpty(),"Different screen owner cannot inspect the old source");

        var first=new DocumentEvidenceReview(screen,report,null,null);
        var second=new DocumentEvidenceReview(screen,report,null,null);
        reject(()->first.read(second.entries().get(0),screen,report,null,null));
        reject(()->first.read(null,screen,report,null,null));
        ok(first.read(first.entries().get(0),screen,wrapped(report),null,null).excerpt.equals("ORIGINAL"),"A foreign choice does not replace an owned choice");

        var copiedNotes=new ArrayList<DocumentBatchPolicy.Note>();
        for(var note:report.completed)copiedNotes.add(new DocumentBatchPolicy.Note(note.unit,note.text));
        var copiedResult=new DocumentBatchPolicy.Result(report.result.status,copiedNotes,report.result.groupsDone,report.result.synthesis);
        var copiedReport=new DocumentBatchReport(report.plan,copiedResult,report.model,null,report.requests,report.elapsedMillis);
        var exact=new DocumentEvidenceReview(screen,report,null,null);var exactEntry=exact.entries().get(0);
        reject(()->exact.read(exactEntry,screen,copiedReport,null,null));

        var identical=full(List.of(source("one.txt","ORIGINAL")),"[D1-S1]",new AtomicInteger());
        var planOwner=new DocumentEvidenceReview(screen,report,null,null);var planEntry=planOwner.entries().get(0);
        reject(()->planOwner.read(planEntry,screen,identical,null,null));

        for(DocumentBatchReport changed:List.of(
                new DocumentBatchReport(report.plan,report.result,"different-model",null,report.requests,report.elapsedMillis),
                new DocumentBatchReport(report.plan,report.result,report.model,null,report.requests,report.elapsedMillis+1))){
            var metadata=new DocumentEvidenceReview(screen,report,null,null);var picked=metadata.entries().get(0);
            reject(()->metadata.read(picked,screen,changed,null,null));
        }
        var stopped=partial(report,1);
        for(DocumentBatchReport changed:List.of(
                new DocumentBatchReport(stopped.plan,stopped.result,stopped.model,"THERMAL",stopped.requests,stopped.elapsedMillis),
                new DocumentBatchReport(stopped.plan,stopped.result,stopped.model,stopped.stopReason,stopped.requests+1,stopped.elapsedMillis))){
            var metadata=new DocumentEvidenceReview(screen,stopped,null,null);var picked=metadata.entries().get(0);
            reject(()->metadata.read(picked,screen,changed,null,null));
        }
        var privateOwner=new DocumentEvidenceReview(screen,report,"first",saved);var privateEntry=privateOwner.entries().get(0);
        reject(()->privateOwner.read(privateEntry,screen,report,"second",saved));
        var closed=new DocumentEvidenceReview(screen,report,null,null);var late=closed.entries().get(0);closed.close();closed.close();
        reject(()->closed.read(late,screen,report,null,null));ok(closed.entries().isEmpty(),"Closed owner rejects late callbacks and releases its catalog");
        reject(()->new DocumentEvidenceReview(null,report,null,null));
        reject(()->new DocumentEvidenceReview(screen,null,null,null));
        reject(()->new DocumentEvidenceReview(screen,report,"missing-revision",null));
        reject(()->new DocumentEvidenceReview(screen,report,null,saved));
        reject(()->new DocumentEvidenceReview(screen,report,"",saved));
        reject(()->new DocumentEvidenceReview(screen,report,"empty-revision",new byte[0]));
    }
    private static void limitsAndUnicode(){
        ok(DocumentBatchPolicy.MAX_UNITS==80&&DocumentBatchPolicy.UNIT_CHARS==1400,"Frozen limits match the actual report policy");
        List<DocumentBatchPolicy.Source> sources=new ArrayList<>();
        int prefix=DocumentBatchPolicy.prefixLimit(20);
        for(int i=0;i<20;i++)sources.add(source("source"+i+".txt",("source-"+i+" "+"x".repeat(prefix)).substring(0,prefix)));
        var report=full(sources,"[D1-S1] [D20-S4]",new AtomicInteger());Object screen=new Object();
        var review=new DocumentEvidenceReview(screen,report,null,null);
        ok(review.entries().size()==DocumentBatchPolicy.MAX_UNITS,"All 80 actual units remain selectable");
        StringBuilder joined=new StringBuilder();
        for(var entry:review.entries()){
            var data=review.read(entry,screen,report,null,null);
            if(!data.excerpt.equals(report.extracted(report.lookup(entry.id)))||data.excerpt.length()!=entry.end-entry.start)
                throw new AssertionError("Truncated maximum excerpt");
            joined.append(entry.id).append(';');
        }
        ok(joined.toString().contains("D20-S4;"),"The final real source/segment is reachable");
        String unicode=" ".repeat(1398)+"A😀한글\r\n日本語  "+"z".repeat(1450);
        var unicodeReport=full(List.of(source("unicode.txt",unicode)),"[D1-S1] [D1-S2]",new AtomicInteger());
        var unicodeReview=new DocumentEvidenceReview(screen,unicodeReport,null,null);
        for(var entry:unicodeReview.entries()){
            String value=unicodeReview.read(entry,screen,unicodeReport,null,null).excerpt;
            ok(value.equals(unicode.substring(entry.start,entry.end))&&value.length()<=DocumentBatchPolicy.UNIT_CHARS,"Unicode excerpts preserve exact source offsets and all whitespace");
            ok(!Character.isLowSurrogate(value.charAt(0))&&!Character.isHighSurrogate(value.charAt(value.length()-1)),"The actual planner never splits a surrogate pair");
        }
    }
    public static void main(String[] args)throws Exception{
        exactSelection();partialAndWhitespace();identityAndLifetime();limitsAndUnicode();
        System.out.println("PASS: "+checks+" exact document-evidence, report-owner, revision and bounded-anchor assertions");
    }
}
