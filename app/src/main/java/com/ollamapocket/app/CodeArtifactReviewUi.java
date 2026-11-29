package com.ollamapocket.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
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
    private static final java.util.concurrent.atomic.AtomicBoolean ANALYSIS_BUSY=new java.util.concurrent.atomic.AtomicBoolean();
    private CodeArtifactReviewUi(){}
    static void cancel(Activity owner){Review old=active;if(old!=null&&old.owner==owner)old.dispose();}
    static void open(MainActivity owner,View anchor,String language,String original){
        if(owner==null||anchor==null||owner.isFinishing()||owner.isDestroyed()||
                !anchor.isAttachedToWindow()||!anchor.isShown()||!anchor.isEnabled()||!anchor.hasWindowFocus())return;
        if(!CodeArtifactReview.acceptsOriginal(original)){
            Toast.makeText(owner,R.string.code_review_limit,Toast.LENGTH_SHORT).show();return;
        }
        if(active!=null)active.dispose();
        Review next=new Review(owner,anchor,language,original);active=next;next.show();
    }
    private static final class Review {
        final MainActivity owner;
        final View anchor;
        final String language,original;
        final CodeArtifactReview.Session session;
        final Handler main=new Handler(Looper.getMainLooper());
        AlertDialog dialog;
        EditText editor;
        TextView status,summary,preview;
        Button check,export;
        Thread worker;
        boolean closed;
        final View.OnAttachStateChangeListener detach=new View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(View v){}
            public void onViewDetachedFromWindow(View v){dispose();}
        };
        Review(MainActivity owner,View anchor,String language,String original){
            this.owner=owner;this.anchor=anchor;this.language=language;this.original=original;
            session=new CodeArtifactReview.Session(language,original);
        }
        boolean alive(){
            return !closed&&active==this&&!owner.isFinishing()&&!owner.isDestroyed()&&
                anchor.isAttachedToWindow()&&anchor.isShown()&&dialog!=null&&dialog.isShowing();
        }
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
            body.addView(editor,WorkbenchStyle.row(owner));editor.setText(original);editor.setSelection(editor.length());
            status=label(body,14);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            summary=label(body,13);preview=label(body,13);preview.setTypeface(Typeface.MONOSPACE);
            preview.setTextIsSelectable(true);
            LinearLayout actions=new AdaptiveAnswerActions(owner);body.addView(actions,WorkbenchStyle.row(owner));
            check=button(actions,R.string.code_review_check,this::inspect);
            button(actions,R.string.code_review_reset,()->{editor.setText(original);editor.setSelection(editor.length());});
            export=button(actions,R.string.code_review_export,this::export);
            editor.addTextChangedListener(new TextWatcher(){
                public void beforeTextChanged(CharSequence text,int start,int count,int after){}
                public void onTextChanged(CharSequence text,int start,int before,int count){if(!closed)invalidate();}
                public void afterTextChanged(Editable text){}
            });
            ScrollView scroll=new ScrollView(owner);scroll.setSaveEnabled(false);scroll.setFillViewport(true);scroll.addView(body);
            dialog=new AlertDialog.Builder(owner).setTitle(R.string.code_review_title).setView(scroll)
                .setNegativeButton(R.string.close,null).create();
            dialog.setOnDismissListener(d->dispose());anchor.addOnAttachStateChangeListener(detach);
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
            if(!interactive()||!session.canExport()||worker!=null)return;
            try{
                ArtifactFileExport payload=session.export(editor.getText().toString());
                // Existing explicit review + document picker handles publication, never the editor itself.
                owner.requestArtifactExport(payload);
            }catch(IllegalArgumentException changed){invalidate();}
        }
        void dispose(){
            if(closed)return;closed=true;session.close();if(active==this)active=null;
            Thread old=worker;worker=null;if(old!=null)old.interrupt();
            anchor.removeOnAttachStateChangeListener(detach);
            if(editor!=null)editor.setText("");if(preview!=null)preview.setText("");
            if(dialog!=null&&dialog.isShowing())dialog.dismiss();
        }
    }
}
