package com.ollamapocket.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.json.JSONObject;

/** Draft-only scalar-condition fields. The existing result gate is the admission authority. */
final class WorkflowResultForm {
    enum Type { STRING, NUMBER, BOOLEAN }
    enum Issue { FIELD, DUPLICATE, COUNT, CONTRACT, JSON }
    static final class Invalid extends IllegalArgumentException {
        final int field;
        final Issue issue;
        Invalid(int field,Issue issue){super("Invalid result-condition draft");this.field=field;this.issue=issue;}
    }
    /** Keep inactive inputs as draft data when the user changes a field's type or numeric mode. */
    static final class Field {
        String name="",text="",number="",minimum="",maximum="";
        Type type=Type.STRING;
        boolean range;
        Boolean truth;
    }
    final List<Field> fields=new ArrayList<>();
    private String source;
    private Map<String,String> baseline;
    private boolean advanced;
    private String json;

    WorkflowResultForm(String raw)throws Exception{
        if(raw==null)throw new Invalid(-1,Issue.JSON);
        source=raw;json=raw;
        if(raw.isEmpty()){
            fields.add(new Field());baseline=null;
        }else{
            fields.addAll(read(raw));baseline=signature(fields);
        }
    }
    boolean advanced(){return advanced;}
    String json(){return json;}
    void editJson(String value){
        if(!advanced||value==null)throw new Invalid(-1,Issue.JSON);
        // Preserve invalid and over-limit text for correction; encode() still refuses it.
        json=value;
    }
    void add(){
        if(advanced||fields.size()>=WorkflowResultGate.MAX_FIELDS)throw new Invalid(-1,Issue.COUNT);
        fields.add(new Field());
    }
    void remove(int index){
        if(advanced||fields.size()<=1||index<0||index>=fields.size())throw new Invalid(index,Issue.COUNT);
        fields.remove(index);
    }
    /** Mode changes commit only after validation. An invalid draft remains in its current editor. */
    void showAdvanced()throws Exception{
        if(advanced)return;
        // A brand-new empty row may open the empty JSON editor to paste an existing contract.
        // Nonempty invalid field drafts stay in their editor instead of being silently replaced.
        String candidate=pristineEmpty()?"":encodeFields();
        json=candidate;advanced=true;
    }
    void showFields()throws Exception{
        if(!advanced)return;
        if(json.isEmpty()&&pristineEmpty()){advanced=false;return;}
        List<Field> candidate=read(json);
        // Preserve inactive typed inputs where the field still exists after explicit JSON editing.
        for(Field next:candidate)for(Field old:fields)if(next.name.equals(old.name)){
            if(next.type!=Type.STRING)next.text=old.text;
            if(next.type!=Type.BOOLEAN)next.truth=old.truth;
            if(next.type!=Type.NUMBER||next.range)next.number=old.number;
            if(next.type!=Type.NUMBER||!next.range){next.minimum=old.minimum;next.maximum=old.maximum;}
            if(next.type!=Type.NUMBER)next.range=old.range;
            break;
        }
        Map<String,String> accepted=signature(candidate);
        fields.clear();fields.addAll(candidate);source=json;baseline=accepted;advanced=false;
    }
    private boolean pristineEmpty(){
        if(!source.isEmpty()||fields.size()!=1)return false;
        Field field=fields.get(0);
        return field!=null&&field.type==Type.STRING&&field.name.isEmpty()&&field.text.isEmpty()&&
            field.number.isEmpty()&&field.minimum.isEmpty()&&field.maximum.isEmpty()&&!field.range&&field.truth==null;
    }
    String encode()throws Exception{
        if(!advanced)return encodeFields();
        validate(json,Issue.JSON);
        return json;
    }
    private String encodeFields()throws Exception{
        if(fields.isEmpty()||fields.size()>WorkflowResultGate.MAX_FIELDS)throw new Invalid(-1,Issue.COUNT);
        Set<String> names=new HashSet<>();
        JSONObject object=new JSONObject();
        for(int i=0;i<fields.size();i++){
            Field field=fields.get(i);
            if(field==null||field.name==null)throw new Invalid(i,Issue.FIELD);
            if(!names.add(field.name))throw new Invalid(i,Issue.DUPLICATE);
            try{
                JSONObject value=rule(field);
                // Ask the same gate about each row for field-level guidance, then the full contract.
                WorkflowResultGate.parse(new JSONObject().put(field.name,value).toString());
                object.put(field.name,value);
            }catch(Exception invalid){throw new Invalid(i,Issue.FIELD);}
        }
        String candidate=object.toString();
        validate(candidate,Issue.CONTRACT);
        // No-op field editing preserves every original character, including JSON spelling/order.
        if(baseline!=null&&baseline.equals(signature(fields)))return source;
        return candidate;
    }
    private static void validate(String raw,Issue issue)throws Exception{
        try{WorkflowResultGate.parse(raw);}
        catch(Exception invalid){throw new Invalid(-1,issue);}
    }
    private static JSONObject rule(Field field)throws Exception{
        if(field.type==null)throw new IllegalArgumentException("Missing scalar type");
        JSONObject value=new JSONObject();
        switch(field.type){
            case STRING:
                if(field.text==null)throw new IllegalArgumentException("Missing text value");
                return value.put("type","string").put("equals",field.text);
            case BOOLEAN:
                if(field.truth==null)throw new IllegalArgumentException("Choose a boolean value");
                return value.put("type","boolean").put("equals",field.truth);
            case NUMBER:
                value.put("type","number");
                if(field.range){
                    if(field.minimum==null||field.maximum==null)throw new IllegalArgumentException("Missing range");
                    return value.put("min",field.minimum).put("max",field.maximum);
                }
                if(field.number==null)throw new IllegalArgumentException("Missing number");
                return value.put("equals",field.number);
            default:throw new IllegalArgumentException("Unknown scalar type");
        }
    }
    private static Map<String,String> signature(List<Field> fields)throws Exception{
        Map<String,String> values=new TreeMap<>();
        for(Field field:fields)values.put(field.name,rule(field).toString());
        return values;
    }
    private static List<Field> read(String raw)throws Exception{
        validate(raw,Issue.JSON);
        JSONObject object=new JSONObject(raw);
        List<String> names=new ArrayList<>();
        for(Iterator<String> it=object.keys();it.hasNext();)names.add(it.next());
        Collections.sort(names);
        List<Field> result=new ArrayList<>();
        for(String name:names){
            JSONObject rule=object.getJSONObject(name);
            Field field=new Field();field.name=name;
            String type=rule.getString("type");
            if("string".equals(type))field.text=rule.getString("equals");
            else if("boolean".equals(type)){field.type=Type.BOOLEAN;field.truth=(Boolean)rule.get("equals");}
            else{
                field.type=Type.NUMBER;field.range=!rule.has("equals");
                if(field.range){field.minimum=rule.getString("min");field.maximum=rule.getString("max");}
                else field.number=rule.getString("equals");
            }
            result.add(field);
        }
        return result;
    }
}
