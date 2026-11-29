package com.ollamapocket.app;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.json.JSONObject;
import org.json.JSONArray;

/** Offline acceptance predicates and their real branch persistence/draft integration; no model accuracy claim. */
public final class WorkflowResultGateTest {
    private static final String MODEL="qwen2.5:0.5b",SHA="a".repeat(64);
    private static final String CONTRACT="{\"amount\":{\"type\":\"number\",\"min\":\"12.01\",\"max\":\"12.99\"},"+
        "\"currency\":{\"type\":\"string\",\"equals\":\"KRW\"},\"ready\":{\"type\":\"boolean\",\"equals\":true}}";
    private static final String GOOD="{\"amount\":12.5,\"currency\":\"KRW\",\"ready\":true}";
    private static int checks;
    private interface Action{void run()throws Exception;}
    private static void ok(boolean value,String reason){checks++;if(!value)throw new AssertionError(reason+" ("+checks+")");}
    private static void reject(Action action)throws Exception{
        checks++;try{action.run();}catch(IllegalArgumentException|IOException|org.json.JSONException expected){return;}
        throw new AssertionError("Invalid contract/plan accepted ("+checks+")");
    }
    private static ReviewedLocalPolicy.Result result(String text){return new ReviewedLocalPolicy.Result(text,false);}
    private static String plan(String contract,boolean retain)throws Exception{
        JSONObject node=new JSONObject().put("id","extract").put("kind","task").put("prompt","Extract the reviewed record fields.")
            .put("gate","json").put("expect",new JSONObject(contract)).put("next",WorkflowBranchPlan.COMPLETE);
        JSONObject raw=new JSONObject().put("model",MODEL).put("modelSha256",SHA).put("nodes",new JSONArray().put(node));
        if(retain)raw.put("retainOutputs",true);return raw.toString(2);
    }
    private static void predicates()throws Exception{
        WorkflowResultGate gate=WorkflowResultGate.parse(CONTRACT);
        ok(gate.accepts(GOOD),"All reviewed predicates pass");
        ok(gate.accepts(" { \"ready\" : true, \"amount\":1.25e1,\"currency\":\"KRW\" } "),"Key order/whitespace/numeric notation preserve value");
        ok(gate.accepts(GOOD.replace("12.5","12.01"))&&gate.accepts(GOOD.replace("12.5","12.99")),"Inclusive boundaries");
        for(String bad:new String[]{
                GOOD.replace("12.5","12.009999999"),GOOD.replace("12.5","12.990000001"),GOOD.replace("12.5","\"12.5\""),
                GOOD.replace("true","\"true\""),GOOD.replace("true","1"),GOOD.replace("\"KRW\"","false"),
                GOOD.replace("\"KRW\"","\"USD\""),GOOD.replace("true","false"),
                GOOD.replace(",\"ready\":true",""),GOOD.replace("}",",\"extra\":1}"),
                GOOD.replace("12.5","null"),GOOD.replace("12.5","[12.5]"),GOOD.replace("12.5","{\"value\":12.5}"),
                GOOD.replace("12.5","NaN"),GOOD.replace("12.5","Infinity"),GOOD.replace("12.5","1e257"),
                GOOD.replace("12.5","1e-256"),GOOD.replace("12.5","1000000000001"),
                GOOD.replace("}",",\"amount\":12.5}"),GOOD.replace("}",",\"amou\\u006et\":12.5}"),
                "```json\n"+GOOD+"\n```","The result is "+GOOD,GOOD+" true","["+GOOD+"]","{}",
                GOOD.replace("12.5","+12.5"),GOOD.replace("12.5","012.5")," ".repeat(1601)+GOOD})
            ok(!gate.accepts(bad),"Malformed/wrong result refused");
        ok(!gate.accepts(null),"Null refused");
        String shape=gate.requestShape();
        ok(shape.contains("amount")&&shape.contains("number")&&shape.contains("currency")&&shape.contains("boolean"),"Shape advertised");
        ok(!shape.contains("12.01")&&!shape.contains("12.99")&&!shape.contains("KRW")&&!shape.contains("equals"),"Acceptance values withheld");
        var exact=WorkflowResultGate.parse("{\"n\":{\"type\":\"number\",\"equals\":\"1\"}}");
        ok(exact.accepts("{\"n\":1.000000000}")&&exact.accepts("{\"n\":1e0}"),"Exact decimal equality");
        ok(!exact.accepts("{\"n\":1.0000000000000001}"),"No floating rounding into equality");
        ok(!exact.accepts("{\"n\":0.99999999999999999}"),"No floating rounding from below");
        var unicode=WorkflowResultGate.parse("{\"label\":{\"type\":\"string\",\"equals\":\"한글 日本語 😀 \\\"quoted\\\"\"}}");
        ok(unicode.accepts("{\"label\":\"한글 日本語 😀 \\\"quoted\\\"\"}"),"Exact Unicode/escaped quote");
        ok(!unicode.accepts("{\"label\":\"한글 日本語 😀 quoted\"}"),"Exact string predicate is not contains");
        ok(WorkflowResultGate.parse("{\"s\":{\"type\":\"string\",\"equals\":\"\"}}").accepts("{\"s\":\"\"}"),"Empty scalar may be explicitly reviewed");
        ok(WorkflowResultGate.parse("{\"b\":{\"type\":\"boolean\",\"equals\":false}}").accepts("{\"b\":false}"),"False boolean predicate");
        ok(WorkflowResultGate.parse(WorkflowResultGate.example()).accepts("{\"amount\":5,\"currency\":\"KRW\"}"),"Editable example is valid");
        for(String bad:new String[]{"{}","[]","null",CONTRACT+"x",CONTRACT.replace("\"min\":\"12.01\"","\"min\":12.01"),
                CONTRACT.replace("\"max\":\"12.99\"","\"max\":\"12.00\""),CONTRACT.replace("\"equals\":true","\"equals\":\"true\""),
                CONTRACT.replace("\"number\"","\"integer\""),CONTRACT.replace("\"amount\"","\"a-b\""),
                "{\"x\":{\"type\":\"number\",\"equals\":\"1e999999999\"}}",
                "{\"x\":{\"type\":\"number\",\"equals\":\"0.0000000001\"}}",
                "{\"x\":{\"type\":\"number\",\"equals\":\"1000000000001\"}}",
                "{\"x\":{\"type\":\"string\",\"equals\":null}}",
                "{\"x\":{\"type\":\"string\",\"equals\":\"ok\",\"extra\":1}}",
                "{\"x\":{\"type\":\"string\",\"equals\":\"a\",\"equals\":\"b\"}}",
                "{\"x\":{\"type\":\"string\",\"equals\":\""+"a".repeat(257)+"\"}}",
                "{\"x\":{\"type\":\"string\",\"equals\":\"\\ud800\"}}"," ".repeat(4097)+CONTRACT})
            reject(()->WorkflowResultGate.parse(bad));
        JSONObject eight=new JSONObject(),output=new JSONObject();
        for(int i=1;i<=8;i++){eight.put("f"+i,new JSONObject().put("type","boolean").put("equals",true));output.put("f"+i,true);}
        ok(WorkflowResultGate.parse(eight.toString()).accepts(output.toString()),"Eight fields accepted");
        eight.put("f9",new JSONObject().put("type","boolean").put("equals",true));reject(()->WorkflowResultGate.parse(eight.toString()));
        JSONObject impossible=new JSONObject();
        for(int i=1;i<=8;i++)impossible.put("f"+i,new JSONObject().put("type","string").put("equals","x".repeat(256)));
        reject(()->WorkflowResultGate.parse(impossible.toString()));
        JSONObject canonical=new JSONObject(),canonicalOutput=new JSONObject();
        for(char name='a';name<='f';name++){
            canonical.put(String.valueOf(name),new JSONObject().put("type","string").put("equals","x".repeat(256)));
            canonicalOutput.put(String.valueOf(name),"x".repeat(256));
        }
        for(String name:new String[]{"g","h"}){
            canonical.put(name,new JSONObject().put("type","number").put("equals","999999999999"));
            canonicalOutput.put(name,999999999999L);
        }
        ok(canonicalOutput.toString().length()==1613,"Numeric lexemes count toward the canonical result budget");
        reject(()->WorkflowResultGate.parse(canonical.toString()));
        for(char name='a';name<='f';name++){
            canonical.getJSONObject(String.valueOf(name)).put("equals","x".repeat(253));
            canonicalOutput.put(String.valueOf(name),"x".repeat(253));
        }
        canonical.put("h",new JSONObject().put("type","number").put("min","999999999999").put("max","1000000000000"));
        ok(canonicalOutput.toString().length()==1595&&WorkflowResultGate.parse(canonical.toString()).accepts(canonicalOutput.toString()),
            "A compact valid result within the cap is admitted, including a range lower bound");
        Thread.currentThread().interrupt();try{ok(!gate.accepts(GOOD),"Interrupted validation cannot advance");}finally{Thread.interrupted();}
    }
    private static void integrated(Path root)throws Exception{
        String raw=plan(CONTRACT,true);
        var definition=BranchWorkflowRun.parse(raw);var task=definition.tasks.get("extract");
        ok(task.resultGate!=null&&!task.condition&&!task.contains,"Explicit optional gate");
        ok(!task.request().contains("KRW")&&!task.request().contains("12.01")&&!task.request().contains("12.99"),"Actual dispatched prompt withholds checks");
        ok(task.outcome(result("verified KRW 12.5 true"),true)==WorkflowAttemptStore.Outcome.RETRY_SAFE,"Marker echo does not satisfy structured gate");
        ok(task.outcome(result(GOOD),false)==WorkflowAttemptStore.Outcome.VERIFIED,"Typed passing outcome");
        ok(task.outcome(new ReviewedLocalPolicy.Result(GOOD,true),false)==WorkflowAttemptStore.Outcome.BLOCKED,"Truncation cannot satisfy gate");
        var noRetention=BranchWorkflowRun.parse(plan(CONTRACT,false));
        ok(!noRetention.retainOutputs&&noRetention.tasks.get("extract").resultGate!=null,"Checks do not force output retention");
        JSONObject bad=new JSONObject(raw);bad.getJSONArray("nodes").getJSONObject(0).put("expect",CONTRACT);
        reject(()->BranchWorkflowRun.parse(bad.toString()));
        bad.getJSONArray("nodes").getJSONObject(0).put("expect",new JSONObject(CONTRACT)).put("kind","condition");
        reject(()->BranchWorkflowRun.parse(bad.toString()));
        var draft=new AutomationDraftForms.BranchDraft(raw,MODEL);
        ok(draft.firstInvalidRow()==-1&&draft.rows.get(0).structured,"Structured draft admitted");
        ok(draft.encode().equals(raw),"No-op draft preserves exact reviewed bytes");
        draft.rows.get(0).resultRules=CONTRACT.replace("12.99","12.50");
        String changed=draft.encode();var edited=BranchWorkflowRun.parse(changed);
        ok(!changed.equals(raw)&&!edited.graph.sha256.equals(definition.graph.sha256),"Criteria edits change durable plan identity");
        ok(!edited.tasks.get("extract").resultGate.accepts(GOOD.replace("12.5","12.51")),"Edited bound is authoritative");
        draft.rows.get(0).contains=true;ok(draft.firstInvalidRow()==0,"Conflicting gates highlighted");reject(draft::encode);draft.rows.get(0).contains=false;
        draft.rows.get(0).resultRules="{}";ok(draft.firstInvalidRow()==0,"Invalid contract row highlighted");reject(draft::encode);
        AtomicLong now=new AtomicLong(1000);AtomicInteger calls=new AtomicInteger();
        var run=BranchWorkflowRun.create(root.toFile(),definition,now.get());
        var done=run.execute(run.read(),t->result(calls.incrementAndGet()==1?GOOD.replace("12.5","\"12.5\""):GOOD),()->false,null,now::get,now::addAndGet);
        ok(done.snapshot.value.cursor.status==WorkflowBranchPlan.Status.COMPLETED&&calls.get()==2,"Wrong type retries then correct result advances");
        ok(done.snapshot.value.attempts.get(0).output==null&&done.snapshot.value.last().output.equals(GOOD),"Only checked result retained");
        var reopened=BranchWorkflowRun.open(root.toFile(),run.id);
        ok(reopened.read().value.previousOutput().equals(GOOD),"Reopen revalidates retained result with exact rules");
        var fail=BranchWorkflowRun.create(root.toFile(),definition,now.get());AtomicInteger refused=new AtomicInteger();
        var blocked=fail.execute(fail.read(),t->{refused.incrementAndGet();return result(GOOD.replace("true","false"));},()->false,null,now::get,now::addAndGet);
        ok(blocked.snapshot.value.cursor.status==WorkflowBranchPlan.Status.BLOCKED&&refused.get()==3,"Finite retry exhaustion blocks progress");
        ok(blocked.snapshot.value.attempts.stream().allMatch(a->a.output==null),"Failed predicates never retained");
        var uncertain=BranchWorkflowRun.create(root.toFile(),definition,now.get());
        var unknown=uncertain.execute(uncertain.read(),t->{throw new IOException("uncertain fixture");},()->false,null,now::get,now::addAndGet);
        ok(unknown.snapshot.value.last().outcome==WorkflowAttemptStore.Outcome.UNCERTAIN&&unknown.snapshot.value.attempts.size()==1,"Uncertain dispatch remains unreplayed");
        var forged=BranchWorkflowRun.create(root.toFile(),definition,now.get());
        var reserved=forged.ledger.reserve(forged.read(),now.get());String wrong=GOOD.replace("KRW","USD");
        forged.ledger.finish(reserved,reserved.value.last().key,WorkflowAttemptStore.Outcome.VERIFIED,result(wrong).evidence(),wrong,now.get());
        reject(forged::read); // A valid storage digest cannot substitute for the reviewed predicates.
        // A checked result can be paused, reopened and explicitly resumed into the next typed task.
        JSONObject chained=new JSONObject(raw);JSONObject first=chained.getJSONArray("nodes").getJSONObject(0);first.put("next","follow");
        chained.getJSONArray("nodes").put(new JSONObject(first.toString()).put("id","follow").put("next",WorkflowBranchPlan.COMPLETE).put("usePrevious",true));
        var linked=BranchWorkflowRun.create(root.toFile(),BranchWorkflowRun.parse(chained.toString()),now.get());
        AtomicBoolean pause=new AtomicBoolean();
        var paused=linked.execute(linked.read(),t->result(GOOD),pause::get,p->{if(p.snapshot.value.cursor.visits.size()==1)pause.set(true);},now::get,now::addAndGet);
        ok(paused.snapshot.value.cursor.status==WorkflowBranchPlan.Status.READY&&paused.snapshot.value.cursor.nextNode.equals("follow"),"Paused between checked tasks");
        var resumed=BranchWorkflowRun.open(root.toFile(),linked.id);
        var finished=resumed.execute(resumed.read(),t->{ok(t.previous.equals(GOOD)&&t.request().contains(GOOD),"Exact previous output handed off as data");return result(GOOD);},()->false,null,now::get,now::addAndGet);
        ok(finished.snapshot.value.cursor.status==WorkflowBranchPlan.Status.COMPLETED,"Explicit resume uses same predicate validator");
        JSONObject wide=new JSONObject();
        for(int i=1;i<=8;i++)wide.put("field"+i+"x".repeat(26),new JSONObject().put("type","boolean").put("equals",true));
        JSONObject longPlan=new JSONObject(chained.toString());JSONObject second=longPlan.getJSONArray("nodes").getJSONObject(1);
        second.put("expect",wide).put("prompt","p".repeat(2000));
        reject(()->BranchWorkflowRun.parse(longPlan.toString()));
        second.put("prompt","p".repeat(1400));
        var fitting=BranchWorkflowRun.parse(longPlan.toString()).tasks.get("follow");
        ok(fitting.withPrevious("p".repeat(1600)).request().length()<=4096,"Worst-case previous output and eight-field shape fit admitted prompt");
    }
    public static void main(String[] args)throws Exception{
        predicates();Path root=Files.createTempDirectory("workflow-result-gate-").toRealPath();
        try{integrated(root);}finally{try(var paths=Files.walk(root)){for(Path p:paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.delete(p);}}
        System.out.println("PASS: "+checks+" structured-result predicates, bounded retries, retained revalidation and draft identity checks");
    }
}
