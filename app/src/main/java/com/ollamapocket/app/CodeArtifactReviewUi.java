package com.ollamapocket.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Foreground native editor for one temporary code copy. The chat/project source is never mutated. */
final class CodeArtifactReviewUi {
    private static Review active;
    private static final CodeExportRecovery RECOVERY=new CodeExportRecovery();
    private static final java.util.concurrent.atomic.AtomicBoolean ANALYSIS_BUSY=new java.util.concurrent.atomic.AtomicBoolean();
    private CodeArtifactReviewUi(){}
    static void cancel(Activity owner){Review old=active;if(old!=null&&old.owner==owner)old.dispose();}
    static void pause(Activity owner){
        Review old=active;if(old!=null&&old.owner==owner&&!old.pauseForPicker())old.dispose();
    }
    static void resume(Activity owner){
        Review old=active;if(old!=null&&old.owner==owner){if(!old.sourceBound())old.dispose();else old.maybeRecover();}
    }
    static void open(MainActivity owner,View anchor,String language,String original){
        if(owner==null||anchor==null||owner.isFinishing()||owner.isDestroyed()||
                !owner.codeArtifactReviewReady()||
                !anchor.isAttachedToWindow()||!anchor.isShown()||!anchor.isEnabled()||!anchor.hasWindowFocus())return;
        if(!CodeArtifactReview.acceptsOriginal(original)){
            Toast.makeText(owner,R.string.code_review_limit,Toast.LENGTH_SHORT).show();return;
        }
        if(active!=null)active.dispose();
        Review next=new Review(owner,anchor,language,original);active=next;next.show();
    }
    /** MainActivity owns the picker/write. This receipt never stores a URI or export bytes. */
    static final class Export {
        private Review source;
        private final Object ownerToken=new Object(),contextToken=new Object();
        private volatile CodeExportRecovery.Ticket ticket;
        private final Runnable expiry=this::expire;
        private Export(Review source){this.source=source;}
        boolean bound(){return source!=null&&source.alive();}
        boolean arm(ArtifactFileExport payload){
            Review old=source;
            if(old==null||!old.alive()||ticket!=null)return false;
            try{
                CodeArtifactReview.Copy copy=old.session.copyForExport(old.editor.getText().toString(),payload);
                ticket=RECOVERY.arm(ownerToken,contextToken,copy,now());
                old.invalidate();old.main.postDelayed(expiry,CodeExportRecovery.MAX_AGE_MS);return true;
            }catch(IllegalArgumentException changed){release();return false;}
        }
        private boolean pause(){return RECOVERY.pause(ticket,ownerToken,contextToken,now());}
        void reviewDismissed(){if(ticket==null)release();}
        void launchFailed(){
            Review old=source;release();
            if(old!=null){if(old.parked)old.dispose();else if(old.alive())old.invalidate();}
        }
        private boolean pickerResult(boolean selected){
            Review old=source;
            if(old==null)return false;
            if(!old.sourceBound()||!RECOVERY.pickerResult(ticket,ownerToken,contextToken,selected,now())){
                old.dispose();return false;
            }
            if(!selected)old.maybeRecover();return true;
        }
        void cancelled(){pickerResult(false);}
        boolean selected(){return pickerResult(true);}
        /** Worker-safe check immediately before the already authorized provider write. */
        boolean mayWrite(){return RECOVERY.canWrite(ticket,ownerToken,contextToken,now());}
        void written(boolean success){
            Review old=source;if(old==null)return;
            if(!old.sourceBound()||!RECOVERY.written(ticket,ownerToken,contextToken,success,now())||success){
                old.dispose();return;
            }
            old.maybeRecover();
        }
        private boolean ready(){return RECOVERY.ready(ticket,ownerToken,contextToken,now());}
        private CodeArtifactReview.Copy take(){
            CodeArtifactReview.Copy copy=RECOVERY.take(ticket,ownerToken,contextToken,now());release();return copy;
        }
        private void expire(){
            Review old=source;if(old==null)return;
            long left=RECOVERY.remaining(ticket,ownerToken,contextToken,now());
            if(left==0L||!old.sourceBound())old.dispose();else old.main.postDelayed(expiry,left);
        }
        private void release(){
            RECOVERY.cancel(ticket);ticket=null;
            Review old=source;source=null;
            if(old!=null){old.main.removeCallbacks(expiry);if(old.exportRequest==this)old.exportRequest=null;}
        }
        private static long now(){return android.os.SystemClock.elapsedRealtime();}
    }
    private static final class Review {
        final MainActivity owner;
        final View anchor;
        String language,original,initialDraft;
        CodeArtifactReview.Session session;
        java.util.function.BooleanSupplier contextGuard;
        final Handler main=new Handler(Looper.getMainLooper());
        AlertDialog dialog,recoveryDialog;
        EditText editor;
        TextView status,summary,preview;
        Button check,export;
        Thread worker;
        boolean closed,parked;
        Export exportRequest;
        final View.OnAttachStateChangeListener detach=new View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(View v){}
            public void onViewDetachedFromWindow(View v){dispose();}
        };
        final ViewTreeObserver.OnGlobalLayoutListener contextWatch=()->{
            if(!sourceBound())dispose();else if(parked)maybeRecover();
        };
        Review(MainActivity owner,View anchor,String language,String original){
            this.owner=owner;this.anchor=anchor;this.language=language;this.original=original;initialDraft=original;
            session=new CodeArtifactReview.Session(language,original);
            contextGuard=owner.codeArtifactReviewGuard();
        }
        Review(MainActivity owner,View anchor,CodeArtifactReview.Copy copy){
            this.owner=owner;this.anchor=anchor;language=copy.language;original=copy.original;initialDraft=copy.draft;
            session=copy.restore();contextGuard=owner.codeArtifactReviewGuard();
        }
        boolean sourceBound(){
            return !closed&&active==this&&!owner.isFinishing()&&!owner.isDestroyed()&&
                anchor.isAttachedToWindow()&&anchor.isShown()&&contextGuard!=null&&contextGuard.getAsBoolean();
        }
        boolean alive(){return sourceBound()&&!parked&&session!=null&&dialog!=null&&dialog.isShowing();}
        boolean interactive(){return alive()&&dialog.getWindow()!=null&&dialog.getWindow().getDecorView().hasWindowFocus();}
        int dp(int n){return Math.round(n*owner.getResources().getDisplayMetrics().density);}
        TextView label(LinearLayout body,int size){
            TextView text=new TextView(owner);text.setSaveEnabled(false);text.setAutoLinkMask(0);
            WorkbenchStyle.label(owner,text,size,false,false);body.addView(text,WorkbenchStyle.row(owner));return text;
        }
        Button button(LinearLayout body,int title,Runnable action){
            Button button=new Button(owner);button.setText(title);WorkbenchStyle.button(owner,button,title);
            button.setOnClickListener(v->{if(interactive()&&v.isAttachedToWindow()&&v.isShown()&&v.isEnabled())action.run();});
            body.addView(button,WorkbenchStyle.row(owner));return button;
        }
        void secure(){if(dialog!=null&&dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);}
        void show(){
            LinearLayout body=new LinearLayout(owner);body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(dp(16),dp(12),dp(16),dp(12));
            label(body,14).setText(R.string.code_review_notice);
            label(body,13).setText(R.string.code_recovery_notice);
            editor=new EditText(owner);editor.setSaveEnabled(false);editor.setFreezesText(false);
            editor.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            editor.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE|
                android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            editor.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING|
                android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            editor.setTypeface(Typeface.MONOSPACE);editor.setMinLines(6);editor.setMaxLines(14);
            editor.setFilters(new android.text.InputFilter[]{(value,a,b,dest,c,d)->{
                if((long)dest.length()-(d-c)+(b-a)<=CodeArtifactReview.MAX_CHARS)return null;
                Toast.makeText(owner,R.string.code_review_limit,Toast.LENGTH_SHORT).show();return dest.subSequence(c,d);
            }});
            WorkbenchStyle.field(owner,editor);WorkbenchStyle.fieldLabel(owner,body,R.string.code_review_draft,editor);
            body.addView(editor,WorkbenchStyle.row(owner));editor.setText(initialDraft);initialDraft=null;editor.setSelection(editor.length());
            status=label(body,14);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            summary=label(body,13);preview=label(body,13);preview.setTypeface(Typeface.MONOSPACE);
            preview.setTextIsSelectable(true);
            LinearLayout actions=new AdaptiveAnswerActions(owner);body.addView(actions,WorkbenchStyle.row(owner));
            check=button(actions,R.string.code_review_check,this::inspect);
            button(actions,R.string.code_review_reset,()->{editor.setText(original);editor.setSelection(editor.length());});
            export=button(actions,R.string.code_review_export,this::export);
            editor.addTextChangedListener(new TextWatcher(){
                public void beforeTextChanged(CharSequence text,int start,int count,int after){}
                public void onTextChanged(CharSequence text,int start,int before,int count){if(!closed&&!parked)invalidate();}
                public void afterTextChanged(Editable text){}
            });
            ScrollView scroll=new ScrollView(owner);scroll.setSaveEnabled(false);scroll.setFillViewport(true);scroll.addView(body);
            dialog=new AlertDialog.Builder(owner).setTitle(R.string.code_review_title).setView(scroll)
                .setNegativeButton(R.string.close,null).create();
            dialog.setOnDismissListener(d->dispose());anchor.addOnAttachStateChangeListener(detach);
            anchor.getViewTreeObserver().addOnGlobalLayoutListener(contextWatch);
            try{secure();dialog.show();secure();WorkbenchWindow.fit(owner,dialog);invalidate();}
            catch(RuntimeException unavailable){dispose();Toast.makeText(owner,R.string.code_review_limit,Toast.LENGTH_SHORT).show();}
        }
        void invalidate(){
            session.edited(editor.getText().toString());Thread old=worker;if(old!=null)old.interrupt();
            check.setEnabled(worker==null);export.setEnabled(false);status.setText(R.string.code_review_pending);
            summary.setText("");preview.setText("");
        }
        void inspect(){
            if(!interactive()||worker!=null)return;
            if(!ANALYSIS_BUSY.compareAndSet(false,true)){status.setText(R.string.busy);return;}
            invalidate();final CodeArtifactReview.Attempt request=session.begin();
            check.setEnabled(false);status.setText(R.string.code_review_checking);
            try{
            Thread launched=new Thread(()->{
                CodeArtifactReview.Review value=null;
                try{if(!Thread.currentThread().isInterrupted())value=request.evaluate();}
                catch(IllegalArgumentException invalid){ /* Bounded user-visible validation failure. */ }
                finally{ANALYSIS_BUSY.set(false);}
                final Thread completed=Thread.currentThread();
                final boolean cancelled=completed.isInterrupted();
                final CodeArtifactReview.Review result=value;
                main.post(()->{
                    if(worker==completed)worker=null;
                    if(!alive())return;
                    check.setEnabled(worker==null);
                    if(cancelled||!session.complete(request,result,editor.getText().toString()))return;
                    if(result==null){status.setText(R.string.code_review_limit);return;}
                    switch(result.validation){
                        case JSON_ACCEPTED:status.setText(R.string.code_review_json_ok);break;
                        case JSON_REJECTED:status.setText(owner.getString(R.string.code_review_json_bad,result.errorLine,result.errorColumn));break;
                        default:status.setText(R.string.code_review_unchecked);
                    }
                    ProjectLineDiff.Preview difference=result.diff.preview();
                    String text=owner.getString(R.string.code_review_summary,result.characters,result.bytes)+"\n"+
                        owner.getString(R.string.project_line_diff_summary,result.diff.removed,result.diff.added);
                    if(result.diff.coarse)text+="\n"+owner.getString(R.string.project_line_diff_coarse);
                    if(difference.truncated)text+="\n"+owner.getString(R.string.project_line_diff_truncated);
                    summary.setText(text);preview.setText(difference.text);export.setEnabled(session.canExport());
                });
            },"onhand-code-review");
            worker=launched;
            launched.start();
            }catch(RuntimeException unavailable){ANALYSIS_BUSY.set(false);worker=null;check.setEnabled(true);status.setText(R.string.code_review_limit);}
            catch(Error fatal){ANALYSIS_BUSY.set(false);worker=null;throw fatal;}
        }
        void export(){
            if(!interactive()||!session.canExport()||worker!=null||exportRequest!=null)return;
            try{
                ArtifactFileExport payload=session.export(editor.getText().toString());
                // Existing explicit review + document picker handles publication, never the editor itself.
                exportRequest=new Export(this);owner.requestCodeArtifactExport(payload,exportRequest);
            }catch(IllegalArgumentException changed){invalidate();}
        }
        boolean pauseForPicker(){
            if(!sourceBound()||exportRequest==null||!exportRequest.pause())return false;
            parked=true;clearEditor();return true;
        }
        void maybeRecover(){
            if(closed||!parked||exportRequest==null||!sourceBound())return;
            if(!exportRequest.ready()||recoveryDialog!=null||!owner.codeArtifactReviewReady()||!anchor.hasWindowFocus())return;
            AlertDialog restore=new AlertDialog.Builder(owner).setTitle(R.string.code_recovery_title)
                .setMessage(R.string.code_recovery_message)
                .setNegativeButton(R.string.code_recovery_discard,(d,w)->dispose())
                .setPositiveButton(R.string.code_recovery_restore,(d,w)->restore()).create();
            recoveryDialog=restore;
            restore.setOnDismissListener(d->{if(recoveryDialog==restore)dispose();});
            try{
                if(restore.getWindow()!=null)restore.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
                restore.show();restore.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);WorkbenchWindow.fitCompact(owner,restore);
            }catch(RuntimeException unavailable){dispose();}
        }
        void restore(){
            if(!sourceBound()||!parked||exportRequest==null||!owner.codeArtifactReviewReady())return;
            CodeArtifactReview.Copy copy=exportRequest.take();
            dispose();
            if(copy==null)return;
            Review next=new Review(owner,anchor,copy);active=next;next.show();
        }
        /** A parked editor keeps no additional code strings or completed approval outside the one policy slot. */
        void clearEditor(){
            CodeArtifactReview.Session oldSession=session;session=null;if(oldSession!=null)oldSession.close();
            language=null;original=null;initialDraft=null;
            Thread old=worker;worker=null;if(old!=null)old.interrupt();
            if(editor!=null)editor.setText("");if(preview!=null)preview.setText("");
            if(dialog!=null){dialog.setOnDismissListener(null);if(dialog.isShowing())dialog.dismiss();dialog=null;}
            editor=null;status=null;summary=null;preview=null;check=null;export=null;
        }
        void dispose(){
            if(closed)return;closed=true;if(active==this)active=null;
            if(exportRequest!=null)exportRequest.release();
            contextGuard=null;clearEditor();
            anchor.removeOnAttachStateChangeListener(detach);
            ViewTreeObserver tree=anchor.getViewTreeObserver();if(tree.isAlive())tree.removeOnGlobalLayoutListener(contextWatch);
            if(recoveryDialog!=null){recoveryDialog.setOnDismissListener(null);if(recoveryDialog.isShowing())recoveryDialog.dismiss();recoveryDialog=null;}
        }
    }
}
