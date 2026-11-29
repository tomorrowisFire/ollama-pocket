package com.ollamapocket.app;

/** Temporary code-copy review. No execution, storage mutation or program-correctness claim. */
final class CodeArtifactReview {
    static final int MAX_CHARS=ProjectLineDiff.MAX_TEXT;
    enum Validation { JSON_ACCEPTED, JSON_REJECTED, UNCHECKED_SOURCE }
    static final class Review {
        final ProjectLineDiff.Result diff;
        final Validation validation;
        final int characters,bytes,errorLine,errorColumn;
        private final String language,original,draft;
        private final ArtifactFileExport payload;
        private Review(String language,String original,String draft,ProjectLineDiff.Result diff,Validation validation,ArtifactFileExport payload,int errorOffset){
            this.language=language;this.original=original;this.draft=draft;this.diff=diff;this.validation=validation;this.payload=payload;
            characters=draft.length();bytes=payload.size();
            int line=0,column=0;
            if(errorOffset>=0){
                line=1;column=1;
                for(int i=0;i<Math.min(errorOffset,draft.length());){
                    int cp=draft.codePointAt(i);i+=Character.charCount(cp);
                    if(cp=='\r'){
                        if(i<errorOffset&&i<draft.length()&&draft.charAt(i)=='\n')i++;
                        line++;column=1;
                    }else if(cp=='\n'){line++;column=1;}
                    else column++;
                }
            }
            errorLine=line;errorColumn=column;
        }
        boolean canExport(){return validation!=Validation.JSON_REJECTED;}
        /** Exactly the reviewed copy may cross the existing explicit export boundary. */
        ArtifactFileExport export(String currentOriginal,String currentDraft){
            if(!canExport()||!original.equals(currentOriginal)||!draft.equals(currentDraft))
                throw new IllegalArgumentException("Code review changed or rejected");
            return payload;
        }
    }
    /** UI-independent review ownership: editing, including undo to identical text, revokes prior approval. */
    static final class Session {
        private final String language,original;
        private String draft;
        private long revision;
        private Review reviewed;
        private Attempt activeAttempt;
        private boolean closed;
        Session(String language,String original){
            validate(original,false);this.language=language==null?"":language;this.original=original;draft=original;
        }
        void edited(String value){
            if(closed||value==null||value.length()>MAX_CHARS)throw new IllegalArgumentException("Closed or oversized draft");
            draft=value;revision++;reviewed=null;activeAttempt=null;
        }
        Attempt begin(){
            if(closed)throw new IllegalArgumentException("Closed review");
            reviewed=null;activeAttempt=new Attempt(this,revision,draft);return activeAttempt;
        }
        boolean complete(Attempt attempt,Review result,String currentDraft){
            if(closed||attempt==null||attempt!=activeAttempt||attempt.owner!=this||attempt.revision!=revision||!draft.equals(currentDraft)||
                    !draft.equals(attempt.draft))return false;
            if(result!=null&&(!original.equals(result.original)||!draft.equals(result.draft)||!language.equals(result.language)))return false;
            reviewed=result;activeAttempt=null;return true;
        }
        boolean canExport(){return !closed&&reviewed!=null&&reviewed.canExport();}
        ArtifactFileExport export(String currentDraft){
            if(!canExport())throw new IllegalArgumentException("Fresh review required");
            return reviewed.export(original,currentDraft);
        }
        Copy copyForExport(String currentDraft,ArtifactFileExport expected){
            if(expected==null||export(currentDraft)!=expected)
                throw new IllegalArgumentException("Export review changed");
            return new Copy(language,original,currentDraft);
        }
        void close(){closed=true;revision++;reviewed=null;activeAttempt=null;draft="";}
    }
    /** Text only: no review approval, analysis token, output URI or export payload survives restoration. */
    static final class Copy {
        final String language,original,draft;
        private Copy(String language,String original,String draft){
            this.language=language;this.original=original;this.draft=draft;
        }
        Session restore(){
            Session fresh=new Session(language,original);fresh.edited(draft);return fresh;
        }
    }
    static final class Attempt {
        private final Session owner;
        private final long revision;
        private final String draft;
        private Attempt(Session owner,long revision,String draft){this.owner=owner;this.revision=revision;this.draft=draft;}
        Review evaluate(){return inspect(owner.language,owner.original,draft);}
    }
    private CodeArtifactReview(){}
    static boolean acceptsOriginal(String original){
        try{validate(original,false);return true;}catch(IllegalArgumentException invalid){return false;}
    }
    private static void validate(String text,boolean requireContent){
        if(text==null||text.length()>MAX_CHARS||text.indexOf('\0')>=0)
            throw new IllegalArgumentException("Code review limit");
        boolean content=false;
        for(int i=0;i<text.length();){
            char c=text.charAt(i++);int cp=c;
            if(Character.isHighSurrogate(c)){
                if(i==text.length()||!Character.isLowSurrogate(text.charAt(i)))
                    throw new IllegalArgumentException("Code review Unicode");
                cp=Character.toCodePoint(c,text.charAt(i++));
            }else if(Character.isLowSurrogate(c))throw new IllegalArgumentException("Code review Unicode");
            if(!Character.isWhitespace(cp)&&!Character.isSpaceChar(cp)&&Character.getType(cp)!=Character.FORMAT)content=true;
        }
        if(requireContent&&!content)throw new IllegalArgumentException("Empty code review");
    }
    static Review inspect(String language,String original,String draft){
        validate(original,false);validate(draft,true);
        if(language==null)language="";
        ArtifactFileExport payload=ArtifactFileExport.prepare(ArtifactFileExport.Format.CODE,draft);
        Validation validation=Validation.UNCHECKED_SOURCE;
        int errorOffset=-1;
        if("json".equalsIgnoreCase(language)){
            try{ToolJsonPolicy.requireArtifactValue(draft);validation=Validation.JSON_ACCEPTED;}
            catch(ToolJsonPolicy.ArtifactSyntaxFailure invalid){validation=Validation.JSON_REJECTED;errorOffset=invalid.offset;}
        }
        return new Review(language,original,draft,ProjectLineDiff.compare(original,draft),validation,payload,errorOffset);
    }
}
