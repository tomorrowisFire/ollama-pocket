package com.ollamapocket.app;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class CodeArtifactReviewTest {
    private static int checks;
    private static void check(boolean ok){if(!ok)throw new AssertionError("Code review check "+(checks+1));checks++;}
    private static void reject(Runnable task){
        try{task.run();throw new AssertionError("Expected refusal "+(checks+1));}
        catch(IllegalArgumentException expected){checks++;}
    }
    private static String output(ArtifactFileExport value)throws Exception{
        ByteArrayOutputStream out=new ByteArrayOutputStream();value.writeTo(out);
        check(value.size()==out.size());return out.toString(StandardCharsets.UTF_8);
    }
    public static void main(String[] args)throws Exception{
        String original="  print('원본')\r\n",draft="  print('수정 👩‍💻')\r\n\t# 日本語 中文\n";
        var reviewed=CodeArtifactReview.inspect("python",original,draft);
        check(reviewed.validation==CodeArtifactReview.Validation.UNCHECKED_SOURCE&&reviewed.canExport());
        check(reviewed.diff.removed==1&&reviewed.diff.added==2&&!reviewed.diff.coarse);
        check(String.join("",reviewed.diff.previous).equals(original));
        check(String.join("",reviewed.diff.current).equals(draft));
        check(reviewed.characters==draft.length()&&reviewed.bytes==draft.getBytes(StandardCharsets.UTF_8).length);
        check(output(reviewed.export(original,draft)).equals(draft));
        reject(()->reviewed.export(original,draft+" "));
        reject(()->reviewed.export(original+" ",draft));
        reject(()->reviewed.export(null,draft));reject(()->reviewed.export(original,null));
        check(output(reviewed.export(original,draft)).equals(draft));
        check(original.equals("  print('원본')\r\n"));
        var same=CodeArtifactReview.inspect(null,original,original);
        check(same.validation==CodeArtifactReview.Validation.UNCHECKED_SOURCE&&same.diff.removed==0&&same.diff.added==0);
        check(output(same.export(original,original)).equals(original));
        for(String json:List.of("{}","[]","[1,{\"a\":true},null]","\"한국어 😀\"","false","null","-12.5e+2"," \r\n{\"a\":1}\n")){
            var value=CodeArtifactReview.inspect("JSON","",json);
            check(value.validation==CodeArtifactReview.Validation.JSON_ACCEPTED&&value.canExport());
            check(output(value.export("",json)).equals(json));
        }
        for(String bad:List.of("{", "{\"a\":1,\"a\":2}","{\"a\":1,\"\\u0061\":2}","[] true","[1,]","{\"a\":NaN}","01","// comment\n{}","\"\\uD800\"","{\"x\":1e257}","\ufeff{}")){
            var value=CodeArtifactReview.inspect("json","{}",bad);
            check(value.validation==CodeArtifactReview.Validation.JSON_REJECTED&&!value.canExport());
            reject(()->value.export("{}",bad));
        }
        var general=CodeArtifactReview.inspect("javascript","{}","{");
        check(general.validation==CodeArtifactReview.Validation.UNCHECKED_SOURCE);
        check(output(general.export("{}","{")).equals("{"));
        var located=CodeArtifactReview.inspect("json","{}","{\r\n\"x\": 1,\r\n}");
        check(located.validation==CodeArtifactReview.Validation.JSON_REJECTED&&located.errorLine==3&&located.errorColumn>=1);
        var unicodeLocation=CodeArtifactReview.inspect("json","{}","[\"😀\",]\n");
        check(unicodeLocation.validation==CodeArtifactReview.Validation.JSON_REJECTED&&unicodeLocation.errorLine==1&&unicodeLocation.errorColumn==6);
        for(String bad:List.of(""," \r\n\t","\u00a0\u200d","\uD800","\uDC00","a\0b","x".repeat(32001)))
            reject(()->CodeArtifactReview.inspect("text","original",bad));
        reject(()->CodeArtifactReview.inspect("text",null,"x"));
        reject(()->CodeArtifactReview.inspect("text","x".repeat(32001),"x"));
        check(CodeArtifactReview.acceptsOriginal("")&&!CodeArtifactReview.acceptsOriginal(null));
        check(!CodeArtifactReview.acceptsOriginal("\uD800")&&!CodeArtifactReview.acceptsOriginal("a\0b"));
        check(CodeArtifactReview.MAX_CHARS==ToolJsonPolicy.MAX_ARTIFACT_CHARS);
        String maximum="😀".repeat(16000);
        var bounded=CodeArtifactReview.inspect("text","",maximum);
        check(output(bounded.export("",maximum)).equals(maximum));
        var coarse=CodeArtifactReview.inspect("text","a\n".repeat(800),"b\n".repeat(800));
        check(coarse.diff.coarse&&coarse.diff.removed==800&&coarse.diff.added==800);
        check(coarse.diff.preview().truncated&&coarse.diff.preview().text.length()<=ProjectLineDiff.MAX_PREVIEW_CHARS);
        var longLine=CodeArtifactReview.inspect("text","old",maximum);
        check(longLine.diff.preview().truncated&&longLine.diff.preview().text.length()<=ProjectLineDiff.MAX_PREVIEW_CHARS);
        ToolJsonPolicy.requireArtifactValue("[".repeat(16)+"0"+"]".repeat(16));checks++;
        reject(()->ToolJsonPolicy.requireArtifactValue("[".repeat(17)+"0"+"]".repeat(17)));
        ToolJsonPolicy.requireArtifactValue("["+"0,".repeat(8190)+"0]");checks++;
        reject(()->ToolJsonPolicy.requireArtifactValue("["+"0,".repeat(8191)+"0]"));
        ToolJsonPolicy.requireArtifactValue("\""+"x".repeat(31998)+"\"");checks++;
        reject(()->ToolJsonPolicy.requireArtifactValue("\""+"x".repeat(31999)+"\""));
        reject(()->ToolJsonPolicy.requireArtifactValue(null));reject(()->ToolJsonPolicy.requireArtifactValue(""));
        // Separate artifact admission must not widen the original tool interface.
        reject(()->ToolJsonPolicy.requireObject("[]"));
        reject(()->ToolJsonPolicy.requireObject("{\"x\":\""+"x".repeat(16000)+"\"}"));
        reject(()->ToolJsonPolicy.requireObject("{\"x\":"+"[".repeat(8)+"0"+"]".repeat(8)+"}"));
        // The same pure session governs the UI; exercise edits and out-of-order worker delivery.
        var session=new CodeArtifactReview.Session("python",original);
        check(!session.canExport());reject(()->session.export(original));
        session.edited(draft);var first=session.begin();var firstReview=first.evaluate();
        check(session.complete(first,firstReview,draft)&&session.canExport());
        check(!session.complete(first,firstReview,draft));
        check(output(session.export(draft)).equals(draft));
        session.edited(original);check(!session.canExport());reject(()->session.export(original));
        session.edited(draft);check(!session.complete(first,firstReview,draft)); // Undo is still a new revision.
        var superseded=session.begin();var fresh=session.begin();
        check(!session.complete(superseded,superseded.evaluate(),draft));
        var other=new CodeArtifactReview.Session("python",original);
        other.edited(draft);var foreign=other.begin();
        check(!session.complete(foreign,foreign.evaluate(),draft));
        check(!session.complete(fresh,fresh.evaluate(),draft+" "));
        check(!session.complete(fresh,CodeArtifactReview.inspect("json",original,draft),draft));
        check(session.complete(fresh,fresh.evaluate(),draft)&&session.canExport());
        reject(()->session.export(draft+" "));
        var pending=session.begin();check(!session.canExport());
        session.close();check(!session.complete(pending,pending.evaluate(),draft));
        check(!session.canExport());reject(()->session.export(draft));reject(session::begin);reject(()->session.edited(draft));
        var jsonSession=new CodeArtifactReview.Session("json","{}");
        jsonSession.edited("{");var rejected=jsonSession.begin();
        check(jsonSession.complete(rejected,rejected.evaluate(),"{")&&!jsonSession.canExport());
        reject(()->jsonSession.export("{"));
        jsonSession.edited("[]");var accepted=jsonSession.begin();
        check(jsonSession.complete(accepted,accepted.evaluate(),"[]")&&jsonSession.canExport());
        check(output(jsonSession.export("[]")).equals("[]"));
        check(output(reviewed.export(original,draft)).equals(draft));
        System.out.println("PASS: "+checks+" bounded code-copy review, strict JSON and exact export assertions");
    }
}
