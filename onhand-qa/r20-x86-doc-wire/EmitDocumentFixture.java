package com.ollamapocket.app;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.List;
/** Exact R052 policy prompt emitter for owned ASCII fixture; no Android app is dispatched. */
public final class EmitDocumentFixture {
    public static void main(String[] args) throws Exception {
        String data="Fictional field notes. "+ "pebble ".repeat(164) +"The blue lantern was found beside a river.";
        String goal="Give one short concrete fact from the fictional notes.";
        var source=new DocumentBatchPolicy.Source("r20-neutral-fixture.txt",data,DocumentBatchPolicy.Kind.TEXT,false,0,0,0,data.length());
        var plan=new DocumentBatchPolicy.Plan(goal,List.of(source));
        if (plan.units.size()!=1 || !data.equals(plan.units.get(0).text)) throw new IllegalStateException("Synthetic unit mismatch");
        String prompt=DocumentBatchPolicy.unitPrompt(plan,plan.units.get(0));
        int tokens=DocumentBatchPolicy.NOTE_TOKENS;
        if(tokens!=256||DocumentBatchPolicy.CONTEXT!=2048||DocumentBatchPolicy.TEMPLATE_RESERVE!=128||
            !DocumentBatchPolicy.fits(prompt,tokens)||DocumentBatchPolicy.estimateTokens(prompt)<=128)
            throw new IllegalStateException("Not the intended estimator boundary");
        Files.writeString(Path.of(args[0]),prompt,StandardCharsets.UTF_8);
        Files.writeString(Path.of(args[1]),Integer.toString(DocumentBatchPolicy.estimateTokens(prompt)),StandardCharsets.US_ASCII);
    }
}
/** Only the harmless fixture path is admitted. No real document ingestion or parser claim. */
final class AttachmentText {
    static boolean hasContent(String s){return s!=null&&!s.isBlank();}
    static String safeName(String n){if(!"r20-neutral-fixture.txt".equals(n))throw new IllegalArgumentException();return n;}
    static long maxBytes(String n){safeName(n);return 4096L;}
}
