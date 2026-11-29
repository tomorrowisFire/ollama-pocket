package com.ollamapocket.app;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONObject;

/** Offline form/gate/plan integration. No claim of Android interaction or model accuracy. */
public final class WorkflowResultFormTest {
    private static final String MODEL="qwen2.5:0.5b",SHA="a".repeat(64);
    private static int checks,tasks,bounds,identities;
    private interface Action{void run()throws Exception;}
    private static void ok(boolean value,String why){checks++;if(!value)throw new AssertionError(why+" ("+checks+")");}
    private static void reject(Action action)throws Exception{
        checks++;
        try{action.run();}catch(IllegalArgumentException|IOException|org.json.JSONException expected){return;}
        throw new AssertionError("Invalid form or stale execution accepted ("+checks+")");
    }
    private static WorkflowResultForm form(WorkflowResultForm.Type type)throws Exception{
        WorkflowResultForm value=new WorkflowResultForm("");
        value.fields.get(0).name="value";value.fields.get(0).type=type;return value;
    }
    private static WorkflowResultGate gate(WorkflowResultForm value)throws Exception{return WorkflowResultGate.parse(value.encode());}
    private static String scalar(Object value)throws Exception{return new JSONObject().put("value",value).toString();}
    private static void outcome(WorkflowResultForm form,String good,String bad)throws Exception{
        WorkflowResultGate gate=gate(form);
        ok(gate.accepts(good),"Form-generated contract admits matching result");
        ok(!gate.accepts(bad),"Form-generated contract refuses mismatching result");tasks++;
    }
    private static void inputTasks()throws Exception{
        WorkflowResultForm text=form(WorkflowResultForm.Type.STRING);
        text.fields.get(0).text=" 한글 日本語 😀 \"quoted\"\n";
        outcome(text,scalar(text.fields.get(0).text),scalar(text.fields.get(0).text.trim()));
        text.fields.get(0).text="";outcome(text,scalar(""),scalar(" "));
        WorkflowResultForm bool=form(WorkflowResultForm.Type.BOOLEAN);
        reject(bool::encode); // The boolean picker must be explicitly chosen, never silently false.
        bool.fields.get(0).truth=true;outcome(bool,scalar(true),scalar("true"));
        bool.fields.get(0).truth=false;outcome(bool,scalar(false),scalar(true));
        WorkflowResultForm number=form(WorkflowResultForm.Type.NUMBER);
        number.fields.get(0).number="12.50";
        outcome(number,"{\"value\":12.5}","{\"value\":12.500000001}");
        number.fields.get(0).range=true;number.fields.get(0).minimum="-2.75";number.fields.get(0).maximum="5";
        outcome(number,"{\"value\":-2.75}","{\"value\":-2.750000001}");
        ok(gate(number).accepts("{\"value\":5}"),"Upper range boundary remains inclusive");
    }
    private static void boundaryGroups()throws Exception{
        // B1: add/remove and final admission share the existing 1..8 field limit.
        WorkflowResultForm count=form(WorkflowResultForm.Type.BOOLEAN);count.fields.get(0).truth=true;
        ok(gate(count).accepts(scalar(true)),"One field");
        for(int i=1;i<WorkflowResultGate.MAX_FIELDS;i++){
            count.add();var field=count.fields.get(i);field.name="field"+i;field.type=WorkflowResultForm.Type.BOOLEAN;field.truth=false;
        }
        gate(count);ok(count.fields.size()==8,"Eight field draft");reject(count::add);
        count.fields.add(new WorkflowResultForm.Field());reject(count::encode);count.fields.clear();reject(count::encode);
        WorkflowResultForm one=form(WorkflowResultForm.Type.STRING);reject(()->one.remove(0));bounds++;

        // B2: field guidance is produced without introducing an alternative name policy.
        WorkflowResultForm named=form(WorkflowResultForm.Type.STRING);
        named.fields.get(0).name="A"+"b".repeat(31);gate(named);
        for(String name:new String[]{"","A"+"b".repeat(32),"한글","field-name","0name","x y"}){
            named.fields.get(0).name=name;
            try{named.encode();throw new AssertionError("Invalid field name accepted");}
            catch(WorkflowResultForm.Invalid expected){ok(expected.field==0,"Invalid field is identified");}
        }
        bounds++;

        // B3: duplicate rows are refused before JSONObject could overwrite either one.
        WorkflowResultForm duplicate=form(WorkflowResultForm.Type.STRING);duplicate.add();duplicate.fields.get(1).name="value";
        try{duplicate.encode();throw new AssertionError("Duplicate lost");}
        catch(WorkflowResultForm.Invalid expected){ok(expected.field==1&&expected.issue==WorkflowResultForm.Issue.DUPLICATE,"Duplicate row reported");}
        reject(()->new WorkflowResultForm("{\"x\":{\"type\":\"string\",\"equals\":\"a\"},\"x\":{\"type\":\"string\",\"equals\":\"b\"}}"));bounds++;

        // B4: exact Unicode/whitespace is retained, unsafe/control/oversize values are refused.
        WorkflowResultForm string=form(WorkflowResultForm.Type.STRING);
        string.fields.get(0).text="x".repeat(256);gate(string);
        for(String value:new String[]{"x".repeat(257),"\ud800","x\u0000","x\u202e"}){
            string.fields.get(0).text=value;reject(string::encode);
        }
        bounds++;

        // B5: numbers remain strings in the contract, with no localized coercion or floating rounding.
        WorkflowResultForm numeric=form(WorkflowResultForm.Type.NUMBER);
        numeric.fields.get(0).number="1.000000001";
        ok(gate(numeric).accepts("{\"value\":1.000000001}")&&!gate(numeric).accepts("{\"value\":1}"),"Decimal criterion remains exact");
        for(String value:new String[]{"1.0000000000000001","01","+1"," 1","1 ","1,25","NaN","Infinity","", "1_000"}){
            numeric.fields.get(0).number=value;reject(numeric::encode);
        }
        reject(()->new WorkflowResultForm("{\"x\":{\"type\":\"number\",\"equals\":1}}"));bounds++;

        // B6: positive/negative absolute limits.
        for(String value:new String[]{"1000000000000","-1000000000000"}){numeric.fields.get(0).number=value;gate(numeric);}
        for(String value:new String[]{"1000000000001","-1000000000001"}){numeric.fields.get(0).number=value;reject(numeric::encode);}
        bounds++;

        // B7: scale remains the gate's normalized decimal scale, not a form approximation.
        numeric.fields.get(0).number="0.000000001";gate(numeric);
        numeric.fields.get(0).number="0.0000000010";gate(numeric);
        numeric.fields.get(0).number="0.0000000001";reject(numeric::encode);bounds++;

        // B8: lexical/exponent budgets also cover representations of zero.
        numeric.fields.get(0).number="0."+"0".repeat(38);gate(numeric);
        numeric.fields.get(0).number="0."+"0".repeat(39);reject(numeric::encode);
        for(String value:new String[]{"0e256","0e-256"}){numeric.fields.get(0).number=value;gate(numeric);}
        for(String value:new String[]{"0e257","0e-257","0e999999999999"}){numeric.fields.get(0).number=value;reject(numeric::encode);}
        bounds++;

        // B9: an inclusive equal-bound range is valid; an inverted range is not swapped for the user.
        numeric.fields.get(0).range=true;numeric.fields.get(0).minimum="1";numeric.fields.get(0).maximum="1";
        ok(gate(numeric).accepts("{\"value\":1}"),"Equal range endpoints");
        numeric.fields.get(0).minimum="2";reject(numeric::encode);
        ok(numeric.fields.get(0).minimum.equals("2")&&numeric.fields.get(0).maximum.equals("1"),"Rejected range remains editable");bounds++;

        // B10: advanced raw length is checked before canonical parsing could shrink whitespace.
        String small="{\"x\":{\"type\":\"boolean\",\"equals\":true}}";
        String maximum=" ".repeat(WorkflowResultGate.MAX_CONTRACT_CHARS-small.length())+small;
        WorkflowResultForm longRaw=new WorkflowResultForm(maximum);ok(longRaw.encode().equals(maximum),"4096-character original retained");
        reject(()->new WorkflowResultForm(" "+maximum));bounds++;

        // B11: include plain-decimal numeric lexemes in canonical valid-result admission.
        WorkflowResultForm compact=new WorkflowResultForm("");compact.fields.clear();
        for(char c='a';c<='f';c++){
            var field=new WorkflowResultForm.Field();field.name=String.valueOf(c);field.text="x".repeat(256);compact.fields.add(field);
        }
        for(String name:new String[]{"g","h"}){
            var field=new WorkflowResultForm.Field();field.name=name;field.type=WorkflowResultForm.Type.NUMBER;field.number="999999999999";compact.fields.add(field);
        }
        reject(compact::encode); // The shortest permitted canonical result is 1613 characters.
        for(int i=0;i<6;i++)compact.fields.get(i).text="x".repeat(253);
        gate(compact);ok(compact.fields.get(6).number.equals("999999999999"),"1595-character result keeps exact numeric criterion");bounds++;

        // B12: forms cannot bypass the full previous-output request reservation.
        WorkflowResultForm request=form(WorkflowResultForm.Type.BOOLEAN);request.fields.clear();
        for(int i=0;i<8;i++){
            var field=new WorkflowResultForm.Field();field.name="f"+i+"x".repeat(30);field.type=WorkflowResultForm.Type.BOOLEAN;field.truth=true;request.fields.add(field);
        }
        String contract=request.encode();WorkflowResultGate requestGate=gate(request);
        int available=4096-requestGate.request("","x".repeat(WorkflowAttemptStore.MAX_RETAINED_CHARS)).length();
        ok(available>0&&available<2000,"Boundary falls within ordinary task prompt budget");
        var draft=new AutomationDraftForms.BranchDraft(chained(contract,"p".repeat(available)),MODEL);
        ok(draft.firstInvalidRow()==-1,"Exact request boundary admitted");draft.encode();
        draft.rows.get(1).prompt+="p";
        ok(draft.firstInvalidRow()==1,"Oversize combined request identifies the task");reject(draft::encode);bounds++;
    }
    private static String plan(String contract)throws Exception{
        JSONObject node=new JSONObject().put("id","extract").put("kind","task").put("prompt","Extract the fields from the reviewed record.")
            .put("gate","json").put("expect",new JSONObject(contract)).put("next",WorkflowBranchPlan.COMPLETE);
        return new JSONObject().put("model",MODEL).put("modelSha256",SHA).put("nodes",new JSONArray().put(node)).toString(2);
    }
    private static String chained(String contract,String prompt)throws Exception{
        JSONObject all=new JSONObject(plan(contract));JSONObject second=all.getJSONArray("nodes").getJSONObject(0);
        second.put("prompt",prompt).put("usePrevious",true);
        JSONObject first=new JSONObject().put("id","seed").put("kind","task").put("prompt","Return seed.").put("expect","seed").put("next","extract");
        return all.put("retainOutputs",true).put("nodes",new JSONArray().put(first).put(second)).toString();
    }
    private static void identities(Path root)throws Exception{
        // C1: key order, escaping, spacing and trailing newline are a byte-for-byte no-op.
        String raw=" \n{ \"z\" : { \"equals\" : \"A\\u0042\", \"type\": \"string\" },\n"+
            " \"n\": {\"type\":\"number\",\"equals\":\"1.2500e+1\"} }\n";
        WorkflowResultForm loaded=new WorkflowResultForm(raw);
        ok(loaded.encode().equals(raw),"Exact original JSON spelling");
        loaded.showAdvanced();ok(loaded.json().equals(raw),"Advanced view starts with exact original");
        loaded.showFields();ok(loaded.encode().equals(raw),"No-op mode round trip preserves original");identities++;

        // C2: exponent and trailing-zero input is data, not reformatted numeric UI output.
        var number=loaded.fields.get(0);
        ok(number.name.equals("n")&&number.number.equals("1.2500e+1"),"Original numeric lexeme decoded exactly");
        number.number="12.5";String lexicalEdit=loaded.encode();
        ok(!lexicalEdit.equals(raw)&&new JSONObject(lexicalEdit).getJSONObject("n").getString("equals").equals("12.5"),"Explicit numeric notation edit retained");
        number.number="1.2500e+1";ok(loaded.encode().equals(raw),"Undo to original fields restores exact source");identities++;

        // C3: switching type/mode keeps inactive unfinished values and exact text.
        WorkflowResultForm mixed=form(WorkflowResultForm.Type.STRING);var field=mixed.fields.get(0);
        field.text=" \t한글 日本語 😀\r\n ";field.number="-";field.minimum="1.";field.maximum="";field.range=true;
        String textRaw=mixed.encode();field.type=WorkflowResultForm.Type.NUMBER;reject(mixed::encode);
        field.type=WorkflowResultForm.Type.STRING;ok(mixed.encode().equals(textRaw),"Incomplete inactive number does not replace text");
        mixed.showAdvanced();mixed.showFields();field=mixed.fields.get(0);
        ok(field.text.equals(" \t한글 日本語 😀\r\n ")&&field.number.equals("-")&&field.minimum.equals("1.")&&field.maximum.isEmpty()&&field.range,
            "Text and inactive numeric draft survive validated mode changes");identities++;

        // C4/C5: the unchanged whole-plan adapter keeps raw identity; a condition edit changes it.
        String original=" \n"+plan(raw)+"\n";var originalDefinition=BranchWorkflowRun.parse(original);
        var draft=new AutomationDraftForms.BranchDraft(original,MODEL);
        WorkflowResultForm editable=new WorkflowResultForm(draft.rows.get(0).resultRules);
        draft.rows.get(0).resultRules=editable.encode();
        ok(draft.encode().equals(original),"No-op whole plan retains every source character");
        ok(BranchWorkflowRun.parse(draft.encode()).graph.sha256.equals(originalDefinition.graph.sha256),"No-op durable plan identity");identities++;
        editable.fields.get(0).number="13.5";draft.rows.get(0).resultRules=editable.encode();
        String changed=draft.encode();var editedDefinition=BranchWorkflowRun.parse(changed);
        ok(!changed.equals(original)&&!editedDefinition.graph.sha256.equals(originalDefinition.graph.sha256),"Changed criterion requires another plan identity");
        ok(!editedDefinition.tasks.get("extract").resultGate.accepts("{\"z\":\"AB\",\"n\":12.5}"),"Edited criterion is authoritative");identities++;

        // C6: same run id with an old plan cursor is rejected before the real dispatch callback.
        var run=BranchWorkflowRun.create(root.toFile(),editedDefinition,1000);
        Path old=Files.createDirectory(root.resolve("old-review"));
        var oldStore=new WorkflowAttemptStore(old.toFile(),run.id,originalDefinition.graph,1000,false);
        var stale=oldStore.read();AtomicInteger dispatched=new AtomicInteger();
        reject(()->run.execute(stale,task->{dispatched.incrementAndGet();return new ReviewedLocalPolicy.Result("{}",false);},()->false,null,()->1000L,ms->{}));
        ok(dispatched.get()==0&&run.read().value.attempts.isEmpty(),"Stale plan cannot reserve or dispatch");identities++;

        // C7: the form only supplies the existing gate; expected values are never answer instructions.
        WorkflowResultForm secret=form(WorkflowResultForm.Type.STRING);secret.fields.get(0).text="PRIVATE_EXPECTED_42891";
        secret.add();var range=secret.fields.get(1);range.name="amount";range.type=WorkflowResultForm.Type.NUMBER;range.range=true;
        range.minimum="8317.001";range.maximum="8317.999";
        String request=BranchWorkflowRun.parse(plan(secret.encode())).tasks.get("extract").request();
        ok(request.contains("amount")&&request.contains("number")&&request.contains("string"),"Field names/types enter the request");
        ok(!request.contains("PRIVATE_EXPECTED_42891")&&!request.contains("8317.001")&&!request.contains("8317.999"),"Reviewer criteria stay out of automatic prompts");identities++;

        // C8: invalid form/JSON mode transitions are transactional and never clear unfinished input.
        WorkflowResultForm empty=new WorkflowResultForm("");empty.showAdvanced();
        ok(empty.advanced()&&empty.json().isEmpty(),"A new draft can paste advanced JSON without inventing a condition");
        reject(empty::encode);empty.showFields();
        ok(!empty.advanced()&&empty.fields.size()==1&&empty.fields.get(0).name.isEmpty(),"Untouched empty editors can switch back");
        empty.showAdvanced();empty.editJson(WorkflowResultGate.example());empty.showFields();
        ok(gate(empty).accepts("{\"amount\":5,\"currency\":\"KRW\"}"),"Existing valid JSON can populate a brand-new form");
        WorkflowResultForm pending=form(WorkflowResultForm.Type.NUMBER);pending.fields.get(0).number="1.";
        reject(pending::showAdvanced);ok(!pending.advanced()&&pending.fields.get(0).number.equals("1."),"Invalid field stays in field editor");
        pending.fields.get(0).number="1";pending.showAdvanced();String before=pending.json();
        pending.editJson("{ unfinished");reject(pending::showFields);reject(pending::encode);
        ok(pending.advanced()&&pending.json().equals("{ unfinished")&&pending.fields.get(0).number.equals("1"),"Invalid JSON remains editable without overwriting fields");
        pending.editJson(" \n"+before+"\n");pending.showFields();
        ok(pending.encode().equals(" \n"+before+"\n"),"Accepted explicit JSON spelling becomes the field source");
        String parent=draft.rows.get(0).resultRules;pending.fields.get(0).number="NaN";
        reject(()->draft.rows.get(0).resultRules=pending.encode());
        ok(draft.rows.get(0).resultRules.equals(parent)&&draft.encode().equals(changed),"Failed apply leaves parent plan untouched");identities++;
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("onhand-result-form-");
        try{
            inputTasks();boundaryGroups();identities(root);
            ok(tasks==6&&bounds==12&&identities==8,"Frozen KPI groups completed");
        }finally{
            try(var paths=Files.walk(root)){
                for(Path path:paths.sorted(java.util.Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(path);
            }
        }
        System.out.println("PASS: WorkflowResultFormTest "+checks+" assertions; A "+tasks+"/6, B "+bounds+"/12, C "+identities+"/8");
    }
}
