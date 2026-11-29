package com.ollamapocket.app;
import java.util.List;
import org.json.JSONObject;
public final class ProjectReportHandoffTest {
    private static int n;
    private static void ok(boolean v){if(!v)throw new AssertionError("handoff "+n);n++;}
    private static void reject(Runnable r){try{r.run();}catch(IllegalArgumentException e){n++;return;}throw new AssertionError("accepted invalid input");}
    public static void main(String[] args)throws Exception{
        DocumentBatchPolicy.Plan plan=new DocumentBatchPolicy.Plan("Goal",List.of(
            new DocumentBatchPolicy.Source("source.txt","PRIVATE source",DocumentBatchPolicy.Kind.TEXT,false,0,0,0)));
        // Count actual generator invocations; a fitting singleton goes directly from note to final synthesis.
        java.util.concurrent.atomic.AtomicInteger requests=new java.util.concurrent.atomic.AtomicInteger();
        DocumentBatchPolicy.Result result=DocumentBatchPolicy.analyze(plan,(prompt,chars,tokens)->{
            requests.incrementAndGet();return "Note 😀 [D1-S1]";
        },()->false,x->{});
        ok(result.status==DocumentBatchPolicy.Status.COMPLETED&&result.notes.size()==1&&result.groupsDone==0);
        ok(requests.get()==2); // excerpt and final synthesis; no redundant group call
        reject(()->new DocumentBatchReport(plan,result,"model",null,requests.get()-1,10));
        reject(()->new DocumentBatchReport(plan,result,"model",null,requests.get()+1,10));
        DocumentBatchReport doc=new DocumentBatchReport(plan,result,"model",null,requests.get(),10);
        ProjectReportHandoff h=ProjectReportHandoff.of(doc);
        ok(h.json.equals(doc.json())&&h.status.equals("COMPLETED"));
        ok(!new JSONObject(h.json).getBoolean("factual_verification"));
        ok(!h.json.contains("PRIVATE source"));
        DocumentBatchReport stopped=new DocumentBatchReport(plan,new DocumentBatchPolicy.Result(DocumentBatchPolicy.Status.STOPPED,List.of(),0,""),"model","USER",0,0);
        ProjectReportHandoff partial=ProjectReportHandoff.of(stopped);
        ok(partial.status.equals("STOPPED")&&partial.json.equals(stopped.json()));
        // A large report must not silently become a truncated project artifact.
        java.util.ArrayList<DocumentBatchPolicy.Source> sources=new java.util.ArrayList<>();
        for(int i=0;i<20;i++)sources.add(new DocumentBatchPolicy.Source("source"+i+".txt",
            "PRIVATE_RAW_MARKER "+"a".repeat(5577),DocumentBatchPolicy.Kind.TEXT,true,0,0,0));
        DocumentBatchPolicy.Plan largePlan=new DocumentBatchPolicy.Plan("Review",sources);
        java.util.ArrayList<DocumentBatchPolicy.Note> allNotes=new java.util.ArrayList<>();
        for(DocumentBatchPolicy.Unit unit:largePlan.units)
            allNotes.add(new DocumentBatchPolicy.Note(unit,"Generated "+unit.id()+" "+"\\\"".repeat(190)));
        DocumentBatchPolicy.Result largeResult=new DocumentBatchPolicy.Result(DocumentBatchPolicy.Status.COMPLETED,
            allNotes,1,"Summary [D1-S1] [D20-S4] [D99-S1]");
        DocumentBatchReport large=new DocumentBatchReport(largePlan,largeResult,"model",null,allNotes.size()+2,5);
        ok(allNotes.size()==80&&large.json().length()>ProjectLibrary.MAX_TEXT);
        try{ProjectReportHandoff.of(large);throw new AssertionError("Unexpected exact handoff");}
        catch(ProjectReportHandoff.TooLarge expected){n++;}
        ProjectReportHandoff compact=ProjectReportHandoff.compactOf(large);
        JSONObject reduced=new JSONObject(compact.json),original=new JSONObject(large.json());
        ok(compact.status.equals("COMPLETED")&&compact.json.length()<=ProjectLibrary.MAX_TEXT);
        ok(!reduced.getBoolean("complete_report")&&!reduced.getBoolean("factual_verification"));
        ok(reduced.getString("kind").equals("ONHAND_COMPACT_DOCUMENT_REPORT"));
        ok(reduced.getString("full_report_sha256_utf8").matches("[0-9a-f]{64}"));
        ok(!compact.json.contains("PRIVATE_RAW_MARKER"));
        ok(reduced.getJSONArray("sources").toString().equals(original.getJSONArray("sources").toString()));
        ok(reduced.getString("synthesis").equals(original.getString("synthesis")));
        ok(reduced.getJSONArray("unknown_citation_ids").toString().equals(original.getJSONArray("unknown_citation_ids").toString()));
        ok(reduced.getJSONArray("notes").length()==allNotes.size());
        int included=0;
        for(int i=0;i<allNotes.size();i++){
            JSONObject row=reduced.getJSONArray("notes").getJSONObject(i);
            JSONObject prior=original.getJSONArray("notes").getJSONObject(i);
            ok(row.getString("id").equals(prior.getString("id")));
            ok(row.getInt("start_utf16_inclusive_1_based")==prior.getInt("start_utf16_inclusive_1_based"));
            ok(row.getInt("end_utf16_inclusive_1_based")==prior.getInt("end_utf16_inclusive_1_based"));
            if(row.getBoolean("generated_note_included")){
                ok(row.getString("note").equals(prior.getString("note")));included++;
            }else ok(row.isNull("note"));
        }
        ok(included>0&&included<allNotes.size()&&reduced.getInt("generated_notes_included")==included);
        ok(reduced.getInt("generated_notes_omitted")==allNotes.size()-included);
        ok(reduced.getInt("cited_generated_notes_total")==2);
        ok(reduced.getInt("cited_generated_notes_included")==2);
        int citedIncluded=0,uncitedOmitted=0;
        for(int i=0;i<allNotes.size();i++){
            JSONObject row=reduced.getJSONArray("notes").getJSONObject(i);
            if(row.optBoolean("referenced_in_synthesis",false)&&row.getBoolean("generated_note_included"))citedIncluded++;
            if(!row.optBoolean("referenced_in_synthesis",false)&&!row.getBoolean("generated_note_included"))uncitedOmitted++;
        }
        ok(citedIncluded==2&&uncitedOmitted>0);
        ok(reduced.getJSONArray("notes").getJSONObject(allNotes.size()-1).getBoolean("generated_note_included"));
        ok(ProjectReportHandoff.compactOf(large).json.equals(compact.json));
        JSONObject compactStopped=new JSONObject(ProjectReportHandoff.compactOf(stopped).json);
        ok(compactStopped.getString("status").equals("STOPPED")&&compactStopped.isNull("synthesis"));
        ok(compactStopped.getInt("generated_notes_total")==0);
        ok(compactStopped.getInt("cited_generated_notes_total")==0&&compactStopped.getInt("cited_generated_notes_included")==0);
        var dialogue=new DeepFollowUpPolicy.Session(doc);
        try{ProjectReportHandoff.ofDialogue(dialogue);throw new AssertionError("Empty dialogue accepted");}
        catch(IllegalArgumentException expected){n++;}
        dialogue.commit(dialogue.prepare("question",0),"answer [D1-S1]");
        var exactDialogue=ProjectReportHandoff.ofDialogue(dialogue);
        ok(exactDialogue.json.equals(DeepDialogueExport.json(dialogue)));
        ok(!exactDialogue.json.contains("PRIVATE source"));
        for(int i=0;i<29;i++)
            dialogue.commit(dialogue.prepare("question "+i,0),"x".repeat(1750)+" [D1-S1] [D99-S1]");
        try{ProjectReportHandoff.ofDialogue(dialogue);throw new AssertionError("Large dialogue accepted");}
        catch(ProjectReportHandoff.TooLarge expected){n++;}
        var packedDialogue=ProjectReportHandoff.compactDialogue(dialogue);
        JSONObject packed=new JSONObject(packedDialogue.json), fullDialogue=new JSONObject(DeepDialogueExport.json(dialogue));
        ok(packedDialogue.json.length()<=ProjectLibrary.MAX_TEXT);
        ok(packed.getString("kind").equals("ONHAND_COMPACT_DEEP_DIALOGUE")&&!packed.getBoolean("complete_dialogue_export"));
        ok(packed.getString("full_dialogue_sha256_utf8").matches("[0-9a-f]{64}"));
        ok(packed.getInt("omitted_earlier_turns")==6&&packed.getInt("retained_turns")==24);
        ok(packed.getJSONArray("sources").toString().equals(fullDialogue.getJSONArray("sources").toString()));
        ok(!packed.getBoolean("factual_verification")&&!packed.getBoolean("resume_snapshot")&&!packedDialogue.json.contains("PRIVATE source"));
        int retainedAnswers=0;
        for(int i=0;i<24;i++){
            JSONObject row=packed.getJSONArray("turns").getJSONObject(i),prior=fullDialogue.getJSONArray("turns").getJSONObject(i);
            for(String key:List.of("number","question","source_filter","supplied_ranges","known_citation_ids","unknown_citation_ids"))
                ok(row.get(key).toString().equals(prior.get(key).toString()));
            if(row.getBoolean("generated_answer_included")){
                ok(row.getString("generated_answer").equals(prior.getString("generated_answer")));retainedAnswers++;
            }else ok(row.isNull("generated_answer"));
        }
        ok(retainedAnswers>0&&retainedAnswers<24&&packed.getInt("generated_answers_included")==retainedAnswers);
        ok(packed.getInt("generated_answers_omitted")==24-retainedAnswers);
        ok(packed.getJSONArray("turns").getJSONObject(23).getBoolean("generated_answer_included"));
        ok(ProjectReportHandoff.compactDialogue(dialogue).json.equals(packedDialogue.json));
        ConferencePolicy.Request req=new ConferencePolicy.Request("goal","model","en",WorkflowPolicy.Gate.CONTAINS,"OK");
        ConferencePolicy.Result bad=ConferencePolicy.run(req,call->new ConferencePolicy.Reply("not JSON",false),()->false,x->{});
        ConferenceReport failed=new ConferenceReport(req,bad,null,20);
        ProjectReportHandoff conference=ProjectReportHandoff.of(failed);
        ok(conference.status.equals("FAILED")&&conference.json.equals(failed.json()));
        ok(!new JSONObject(conference.json).getBoolean("independent_verification"));
        ProjectReportHandoff.checkSize("x".repeat(32000));n++;
        reject(()->ProjectReportHandoff.checkSize("x".repeat(32001)));
        reject(()->ProjectReportHandoff.checkSize(null));
        reject(()->ProjectReportHandoff.checkSize(""));
        reject(()->ProjectReportHandoff.checkSize(String.valueOf((char)0xd800)));
        reject(()->ProjectReportHandoff.checkSize(String.valueOf((char)0xdc00)));
        ProjectLibrary.State empty=ProjectLibrary.empty();
        reject(()->h.create(empty,"p","a","Report",1));
        ProjectLibrary.State atomic=h.createProject(empty,"new-p","New project","new-a","Report",0);
        ok(atomic.revision==1&&empty.projects.isEmpty());
        ok(atomic.project("new-p").artifact("new-a").current().text.equals(h.json));
        ok(atomic.project("new-p").artifact("new-a").current().saved==1);
        ok(ProjectLibrary.decode(ProjectLibrary.encode(atomic)).project("new-p").artifact("new-a").current().text.equals(h.json));
        reject(()->h.createProject(empty,"same","Project","same","Report",1));
        reject(()->h.createProject(empty,"p"," ","a","Report",1));
        reject(()->h.createProject(atomic,"new-a","P","a","R",1));
        reject(()->h.createProject(atomic,"p","P","new-p","R",1));
        ProjectLibrary.State fullProjects=empty;
        for(int i=0;i<ProjectLibrary.MAX_PROJECTS;i++)fullProjects=ProjectLibrary.createProject(fullProjects,"full"+i,"Project","");
        final ProjectLibrary.State projectLimit=fullProjects;
        reject(()->h.createProject(projectLimit,"extra","P","a","R",1));
        ProjectLibrary.State project=ProjectLibrary.createProject(empty,"p","P","");
        ProjectLibrary.State first=h.create(project,"p","a","Report",10);
        ok(first.project("p").artifact("a").current().text.equals(h.json));
        ok(h.append(first,"p","a",20)==first);
        ProjectLibrary.State next=partial.append(first,"p","a",1);
        ok(next.project("p").artifact("a").current().text.equals(partial.json));
        ok(next.project("p").artifact("a").version(1).text.equals(h.json));
        ok(next.project("p").artifact("a").current().saved==10);
        reject(()->conference.append(next,"other","a",10));
        reject(()->conference.append(next,"p","missing",10));
        ProjectLibrary.State full=next;
        for(int i=3;i<=6;i++)full=ProjectLibrary.editArtifact(full,"p","a","v"+i,20);
        final ProjectLibrary.State limit=full;
        reject(()->conference.append(limit,"p","a",30));
        ProjectLibrary.State cap=project;
        for(int i=0;i<ProjectLibrary.MAX_ARTIFACTS;i++)cap=ProjectLibrary.createArtifact(cap,"p","item"+i,"Item","",1);
        final ProjectLibrary.State max=cap;
        reject(()->h.create(max,"p","overflow","Report",1));
        final byte[][] bytes={null};final boolean[] fail={false};
        ProjectTransactions<ProjectLibrary.State> tx=new ProjectTransactions<>(new ProjectTransactions.Backend(){
            public byte[] read(){return bytes[0];}
            public void write(byte[] b)throws java.io.IOException{if(fail[0])throw new java.io.IOException();bytes[0]=b;}
        },ProjectLibrary.CODEC,new Object(),empty,ProjectLibrary.MAX_BYTES);
        ProjectTransactions.Snapshot<ProjectLibrary.State> zero=tx.read();
        ProjectTransactions.Snapshot<ProjectLibrary.State> reviewed=tx.commit(zero,st->ProjectLibrary.createProject(st,"p","P",""));
        ProjectTransactions.Snapshot<ProjectLibrary.State> saved=tx.commit(reviewed,st->h.create(st,"p","a","Report",1));
        ok(saved.value.project("p").artifact("a").current().text.equals(h.json));
        try{tx.commit(reviewed,st->conference.create(st,"p","b","Report",1));throw new AssertionError();}
        catch(ProjectTransactions.TransactionFailure e){ok(e.reason==ProjectTransactions.Failure.STALE);}
        try{tx.commit(saved,st->h.append(st,"p","a",1));throw new AssertionError();}
        catch(ProjectTransactions.TransactionFailure e){ok(e.reason==ProjectTransactions.Failure.NO_CHANGE);}
        fail[0]=true;
        try{tx.commit(saved,st->partial.append(st,"p","a",2));throw new AssertionError();}
        catch(ProjectTransactions.TransactionFailure e){ok(e.reason==ProjectTransactions.Failure.WRITE_UNCERTAIN);}
        ok(tx.read().value.project("p").artifact("a").current().text.equals(h.json));
        fail[0]=false;
        ProjectTransactions.Snapshot<ProjectLibrary.State> beforeAtomic=tx.read();
        ProjectTransactions.Snapshot<ProjectLibrary.State> afterAtomic=tx.commit(beforeAtomic,st->partial.createProject(st,"p2","Second","a2","Partial",3));
        ok(afterAtomic.revision==beforeAtomic.revision+1);
        ok(afterAtomic.value.project("p2").artifact("a2").current().text.equals(partial.json));
        ok(afterAtomic.value.project("p").artifact("a").current().text.equals(h.json));
        try{tx.commit(afterAtomic,st->h.createProject(st,"p3","Third","a2","Report",4));throw new AssertionError();}
        catch(ProjectTransactions.TransactionFailure e){ok(e.reason==ProjectTransactions.Failure.INVALID);}
        ok(tx.read().revision==afterAtomic.revision&&tx.read().value.projects.size()==2);
        System.out.println("PASS: "+n+" exact terminal report handoff, bounds, version and transaction assertions");
    }
}
