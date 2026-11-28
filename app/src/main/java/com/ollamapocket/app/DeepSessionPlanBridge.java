package com.ollamapocket.app;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Restores exact live analysis identities from a decoded private session, without executing a model.
 * Only the reviewed, authenticated private storage path may invoke restoration in the application. */
final class DeepSessionPlanBridge {
    private DeepSessionPlanBridge(){}
    static final class Restored {
        final DocumentBatchReport published,progress;
        private Restored(DocumentBatchReport published,DocumentBatchReport progress){
            this.published=published;this.progress=progress;
        }
        DocumentBatchPolicy.Result resumePrefix(){return progress==null?published.result:progress.result;}
    }
    private static void require(boolean valid){if(!valid)throw new IllegalArgumentException("Checkpoint plan identity");}
    private static DeepSessionPlanCodec.Report captureReport(DocumentBatchReport report){
        DocumentBatchPolicy.Result r=report.result;
        List<String> notes=new ArrayList<>();
        for(DocumentBatchPolicy.Note note:report.completed)notes.add(note.text);
        return new DeepSessionPlanCodec.Report(DeepSessionPlanCodec.Status.valueOf(r.status.name()),notes,
            r.groupsDone,r.reusedNotes,r.synthesis,r.contextLimited,report.stopReason,report.requests,report.elapsedMillis);
    }
    static DeepSessionPlanCodec.Snapshot capture(DocumentBatchReport published,DocumentBatchReport progress){
        require(published!=null);
        DocumentBatchPolicy.Plan p=published.plan;
        if(progress!=null){
            require(progress.plan==p&&published.model.equals(progress.model)&&
                DocumentBatchPolicy.canResume(p,published.result)&&DocumentBatchPolicy.canResume(p,progress.result)&&
                progress.completed.size()>published.completed.size()&&progress.result.reusedNotes>=published.completed.size());
            for(int i=0;i<published.completed.size();i++)require(progress.completed.get(i)==published.completed.get(i));
        }
        List<DeepSessionPlanCodec.Source> sources=new ArrayList<>();
        for(DocumentBatchPolicy.Source s:p.sources)
            sources.add(new DeepSessionPlanCodec.Source(s.name,s.text,DeepSessionPlanCodec.Kind.valueOf(s.kind.name()),
                s.partial,s.pages,s.examined,s.readable,s.inputBytes));
        List<DeepSessionPlanCodec.Unit> units=new ArrayList<>();
        for(DocumentBatchPolicy.Unit u:p.units)units.add(new DeepSessionPlanCodec.Unit(u.source,u.index,u.start,u.end));
        DeepSessionPlanCodec.Snapshot snapshot=new DeepSessionPlanCodec.Snapshot(p.goal,published.model,sources,units,
            captureReport(published),progress==null?null:captureReport(progress));
        DeepSessionPlanCodec.validate(snapshot);
        return snapshot;
    }
    private static DocumentBatchReport restoreReport(DocumentBatchPolicy.Plan plan,String model,
            DeepSessionPlanCodec.Report report,DocumentBatchReport prefix){
        List<DocumentBatchPolicy.Note> notes=new ArrayList<>();
        int shared=prefix==null?0:prefix.completed.size();
        require(shared<=report.notes.size());
        for(int i=0;i<report.notes.size();i++){
            String text=report.notes.get(i);
            if(i<shared){
                DocumentBatchPolicy.Note note=prefix.completed.get(i);
                require(note.unit==plan.units.get(i)&&note.text.equals(text));notes.add(note);
            }else notes.add(new DocumentBatchPolicy.Note(plan.units.get(i),text));
        }
        DocumentBatchPolicy.Result result=DocumentBatchPolicy.restoredResult(plan,
            DocumentBatchPolicy.Status.valueOf(report.status.name()),notes,report.groups,report.synthesis,
            report.contextLimited,report.reused);
        return new DocumentBatchReport(plan,result,model,report.stopReason,report.requests,report.elapsedMillis);
    }
    /** Rebuild rather than trusting saved range coordinates or bypassing live source limits. */
    static Restored restore(DeepSessionPlanCodec.Snapshot snapshot){
        DeepSessionPlanCodec.validate(snapshot);
        List<DocumentBatchPolicy.Source> sources=new ArrayList<>();
        for(DeepSessionPlanCodec.Source s:snapshot.sources){
            DocumentBatchPolicy.Source source=new DocumentBatchPolicy.Source(s.name,s.text,
                DocumentBatchPolicy.Kind.valueOf(s.kind.name()),s.partial,s.pages,s.examined,s.readable,s.bytes);
            require(source.name.equals(s.name));sources.add(source);
        }
        DocumentBatchPolicy.Plan plan=new DocumentBatchPolicy.Plan(snapshot.goal,sources);
        require(plan.goal.equals(snapshot.goal)&&plan.units.size()==snapshot.units.size());
        for(int i=0;i<plan.units.size();i++){
            DocumentBatchPolicy.Unit actual=plan.units.get(i);DeepSessionPlanCodec.Unit stored=snapshot.units.get(i);
            require(actual.source==stored.source&&actual.index==stored.index&&actual.start==stored.start&&actual.end==stored.end);
        }
        DocumentBatchReport published=restoreReport(plan,snapshot.model,snapshot.published,null);
        DocumentBatchReport progress=snapshot.progress==null?null:restoreReport(plan,snapshot.model,snapshot.progress,published);
        // Validate the cross-report relation using the same admission rule as capture.
        capture(published,progress);
        return new Restored(published,progress);
    }
    static byte[] encode(DocumentBatchReport published,DocumentBatchReport progress)throws IOException{
        return DeepSessionPlanCodec.encode(capture(published,progress));
    }
    static Restored decode(byte[] authenticatedPayload)throws IOException{
        return restore(DeepSessionPlanCodec.decode(authenticatedPayload));
    }
}
