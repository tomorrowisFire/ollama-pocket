package com.ollamapocket.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Exact completed-excerpt choices, bound to one report owner and revision. No generated text is a locator. */
final class DocumentEvidenceReview {
    static final class Entry {
        final String id,name;
        final int start,end;
        final boolean referenced;
        private final DocumentEvidenceReview owner;
        private final DocumentBatchPolicy.Note note;
        private final DocumentBatchPolicy.Source source;
        private Entry(DocumentEvidenceReview owner,DocumentBatchPolicy.Note note){
            this.owner=owner;this.note=note;
            DocumentBatchPolicy.Unit unit=note.unit;source=owner.report.plan.sources.get(unit.source);
            id=unit.id();name=source.name;start=unit.start;end=unit.end;
            referenced=owner.assessed&&owner.report.citations.valid.contains(id);
        }
    }
    static final class Evidence {
        final String excerpt,generated;
        private Evidence(String excerpt,String generated){this.excerpt=excerpt;this.generated=generated;}
    }
    final boolean assessed;
    final int unlinkedReferences;
    private Object owner;
    private DocumentBatchReport report;
    private String sessionId;
    private byte[] revision;
    private List<Entry> entries;
    private boolean closed;

    DocumentEvidenceReview(Object owner,DocumentBatchReport report,String sessionId,byte[] revision){
        if(owner==null||report==null||(sessionId==null)!=(revision==null)||
                sessionId!=null&&(sessionId.isEmpty()||revision.length==0)||
                report.completed.size()>DocumentBatchPolicy.MAX_UNITS)
            throw new IllegalArgumentException("Evidence owner");
        this.owner=owner;this.report=report;this.sessionId=sessionId;
        this.revision=revision==null?null:revision.clone();
        assessed=report.result.status==DocumentBatchPolicy.Status.COMPLETED;
        unlinkedReferences=report.citations.unknown.size();
        List<Entry> selected=new ArrayList<>();
        for(DocumentBatchPolicy.Note note:report.completed){
            if(!report.hasExtractedEvidence(note))continue;
            Entry entry=new Entry(this,note);exact(entry);selected.add(entry);
        }
        entries=Collections.unmodifiableList(selected);
    }
    List<Entry> entries(){return entries;}
    /** A freshly allocated Report wrapper is allowed only over the same exact immutable result and metadata. */
    boolean current(Object owner,DocumentBatchReport now,String sessionId,byte[] revision){
        if(closed)return false;
        boolean same=this.owner==owner&&now!=null&&report.plan==now.plan&&report.result==now.result&&
            report.model.equals(now.model)&&Objects.equals(report.stopReason,now.stopReason)&&
            report.requests==now.requests&&report.elapsedMillis==now.elapsedMillis&&
            Objects.equals(this.sessionId,sessionId)&&Arrays.equals(this.revision,revision);
        if(!same)close();return same;
    }
    Evidence read(Entry entry,Object owner,DocumentBatchReport now,String sessionId,byte[] revision){
        if(!current(owner,now,sessionId,revision)||entry==null||entry.owner!=this||!entries.contains(entry))
            throw new IllegalArgumentException("Stale evidence choice");
        return new Evidence(exact(entry),entry.note.text);
    }
    private String exact(Entry entry){
        DocumentBatchPolicy.Note note=entry.note;DocumentBatchPolicy.Unit unit=note.unit;
        if(entry.owner!=this||report.lookup(entry.id)!=note||!report.hasExtractedEvidence(note)||
                unit.source<0||unit.source>=report.plan.sources.size()||report.plan.sources.get(unit.source)!=entry.source||
                unit.start!=entry.start||unit.end!=entry.end||unit.start<0||unit.end<=unit.start||
                unit.end>entry.source.text.length()||unit.end-unit.start>DocumentBatchPolicy.UNIT_CHARS)
            throw new IllegalArgumentException("Evidence source identity");
        String original=report.extracted(note);
        if(!original.equals(unit.text))throw new IllegalArgumentException("Evidence text changed");
        return original;
    }
    void close(){
        if(closed)return;closed=true;owner=null;report=null;sessionId=null;revision=null;entries=Collections.emptyList();
    }
}
