package com.ollamapocket.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Explicit foreground review and read-only, non-network-voice playback. */
final class WorkspaceReadAloud {
    private final Activity owner;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private Reading active;
    WorkspaceReadAloud(Activity owner){this.owner=owner;}
    private int dp(int value){return Math.round(value*owner.getResources().getDisplayMetrics().density);}
    private void toast(int id){if(!owner.isFinishing()&&!owner.isDestroyed())Toast.makeText(owner,id,Toast.LENGTH_SHORT).show();}
    private boolean allowed(View anchor,BooleanSupplier guard){
        try{return !owner.isFinishing()&&!owner.isDestroyed()&&anchor.isAttachedToWindow()&&anchor.isShown()&&anchor.isEnabled()&&guard.getAsBoolean();}
        catch(RuntimeException e){return false;}
    }
    private Button button(LinearLayout panel,int label){
        Button b=new Button(owner);b.setText(label);WorkbenchStyle.button(owner,b,label);
        panel.addView(b,WorkbenchStyle.row(owner));return b;
    }
    Button add(LinearLayout panel,int subject,Supplier<String> source,BooleanSupplier guard){
        Button b=button(panel,R.string.workspace_read_open);
        b.setText(owner.getString(R.string.workspace_read_field,owner.getString(subject)));
        b.setOnClickListener(v->{
            if(!allowed(b,guard)||!b.hasWindowFocus()){toast(R.string.busy);return;}
            final String text;
            try{text=source.get();WorkspaceReadPolicy.review(text,"app",1);}
            catch(RuntimeException e){toast(R.string.workspace_read_invalid);return;}
            cancel();
            Reading next=new Reading(b,subject,source,text,guard);active=next;next.show();
        });
        return b;
    }
    void cancel(){Reading r=active;if(r!=null)r.dispose();}
    private final class Reading {
        final View anchor;
        final int subject;
        final Supplier<String> source;
        final String text;
        final BooleanSupplier guard;
        final Runnable tick=this::poll;
        AlertDialog dialog;
        Spinner language,rate;
        TextView status,preview;
        Button start,pause,stop,checkVoice,models,settings;
        ProgressBar progress;
        OnHandsVoice speech;
        boolean closed,checking;
        int selectedLanguage,selectedRate;
        final View.OnAttachStateChangeListener detach=new View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(View v){}
            public void onViewDetachedFromWindow(View v){dispose();}
        };
        Reading(View anchor,int subject,Supplier<String> source,String text,BooleanSupplier guard){
            this.anchor=anchor;this.subject=subject;this.source=source;this.text=text;this.guard=guard;
        }
        boolean bound(){
            try{return !closed&&active==this&&allowed(anchor,guard)&&text.equals(source.get())&&
                dialog!=null&&dialog.isShowing();}
            catch(RuntimeException e){return false;}
        }
        boolean visible(){return bound()&&dialog.getWindow()!=null&&dialog.getWindow().getDecorView().hasWindowFocus();}
        private Spinner options(LinearLayout panel,int caption,String[] rows,int selected){
            TextView label=new TextView(owner);label.setText(caption);WorkbenchStyle.label(owner,label,13,false,true);panel.addView(label);
            Spinner pick=new Spinner(owner);
            ArrayAdapter<String> adapter=new ArrayAdapter<>(owner,android.R.layout.simple_spinner_item,rows);
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            pick.setAdapter(adapter);pick.setSelection(selected);pick.setMinimumHeight(dp(48));
            pick.setContentDescription(owner.getString(caption));panel.addView(pick);return pick;
        }
        void show(){
            LinearLayout panel=new LinearLayout(owner);panel.setOrientation(LinearLayout.VERTICAL);
            panel.setPadding(dp(16),dp(12),dp(16),dp(12));
            TextView note=new TextView(owner);
            note.setText(owner.getString(R.string.workspace_read_notice,owner.getString(subject),text.length()));
            WorkbenchStyle.label(owner,note,14,false,false);panel.addView(note,WorkbenchStyle.row(owner));
            String saved=VoiceInteractionPolicy.language(owner.getPreferences(Context.MODE_PRIVATE).getString("voice_language","app"));
            language=options(panel,R.string.voice_language,new String[]{owner.getString(R.string.voice_app_language),"한국어","English","简体中文","繁體中文","日本語"},
                Math.max(0,Arrays.asList(VoiceInteractionPolicy.LANGUAGES).indexOf(saved)));
            rate=options(panel,R.string.voice_rate,new String[]{"0.8×","1.0×","1.2×","1.4×"},
                VoiceInteractionPolicy.rateIndex(owner.getPreferences(Context.MODE_PRIVATE).getInt("voice_rate",1)));
            checkVoice=button(panel,R.string.voice_readiness_check);
            start=button(panel,R.string.workspace_read_start);
            pause=button(panel,R.string.voice_pause_playback);pause.setEnabled(false);
            stop=button(panel,R.string.stop);stop.setEnabled(false);
            status=new TextView(owner);WorkbenchStyle.label(owner,status,14,false,false);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            status.setText(R.string.voice_readiness_unchecked);panel.addView(status);
            LinearLayout recovery=new AdaptiveAnswerActions(owner);panel.addView(recovery,WorkbenchStyle.row(owner));
            models=button(recovery,R.string.voice_readiness_models);models.setVisibility(View.GONE);
            settings=button(recovery,R.string.voice_readiness_settings);settings.setVisibility(View.GONE);
            progress=new ProgressBar(owner,null,android.R.attr.progressBarStyleHorizontal);
            progress.setMax(100);progress.setContentDescription(owner.getString(R.string.workspace_read_progress));
            panel.addView(progress,new LinearLayout.LayoutParams(-1,dp(12)));
            preview=new TextView(owner);preview.setText(text);WorkbenchStyle.label(owner,preview,14,false,false);preview.setAutoLinkMask(0);
            preview.setTextIsSelectable(false);preview.setSaveEnabled(false);panel.addView(preview);
            ScrollView scroll=new ScrollView(owner);scroll.setSaveEnabled(false);scroll.addView(panel);
            dialog=new AlertDialog.Builder(owner).setTitle(R.string.workspace_read_open).setView(scroll)
                .setNegativeButton(R.string.close,null).create();
            dialog.setOnDismissListener(d->dispose());anchor.addOnAttachStateChangeListener(detach);
            try{
                if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
                dialog.show();
                if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
                WorkbenchWindow.fit(owner,dialog);
                start.setOnClickListener(v->{if(actionable(v))begin();});
                checkVoice.setOnClickListener(v->{if(actionable(v))checkSelectedVoice();});
                models.setOnClickListener(v->{if(actionable(v)){dispose();VoiceModelsUi.show(owner);}});
                settings.setOnClickListener(v->{if(actionable(v)){
                    dispose();
                    try{owner.startActivity(new android.content.Intent(android.provider.Settings.ACTION_SETTINGS));}
                    catch(RuntimeException unavailable){toast(R.string.voice_readiness_settings_unavailable);}
                }});
                pause.setOnClickListener(v->{if(actionable(v)&&speech!=null&&speech.canPausePlayback()){
                    speech.togglePlaybackPause();poll();
                }});
                stop.setOnClickListener(v->{if(actionable(v)){release();hideRecovery();idle(R.string.workspace_read_stopped,false);}});
                selectedLanguage=language.getSelectedItemPosition();selectedRate=rate.getSelectedItemPosition();
                AdapterView.OnItemSelectedListener changed=new AdapterView.OnItemSelectedListener(){
                    public void onItemSelected(AdapterView<?> parent,View view,int position,long id){
                        // Spinner selection may arrive before its popup gives window focus back.
                        if(!bound())return;
                        int nextLanguage=language.getSelectedItemPosition(),nextRate=rate.getSelectedItemPosition();
                        if(nextLanguage==selectedLanguage&&nextRate==selectedRate)return;
                        selectedLanguage=nextLanguage;selectedRate=nextRate;
                        release();hideRecovery();idle(R.string.voice_readiness_unchecked,false);
                        start.setText(R.string.workspace_read_start);
                    }
                    public void onNothingSelected(AdapterView<?> parent){}
                };
                language.setOnItemSelectedListener(changed);rate.setOnItemSelectedListener(changed);
            }catch(RuntimeException e){dispose();toast(R.string.tts_unavailable);}
        }
        boolean actionable(View view){return visible()&&view.isAttachedToWindow()&&view.isShown()&&view.isEnabled()&&view.hasWindowFocus();}
        void hideRecovery(){models.setVisibility(View.GONE);settings.setVisibility(View.GONE);}
        WorkspaceReadPolicy.Review selectedReview(){
            int index=language.getSelectedItemPosition();
            if(index<0||index>=VoiceInteractionPolicy.LANGUAGES.length)throw new IllegalArgumentException("Voice choice");
            return WorkspaceReadPolicy.review(text,VoiceInteractionPolicy.LANGUAGES[index],rate.getSelectedItemPosition());
        }
        void checkSelectedVoice(){
            if(!visible()){dispose();return;}
            if(speech!=null)return;
            final WorkspaceReadPolicy.Review review;
            try{review=selectedReview();}catch(IllegalArgumentException invalid){toast(R.string.workspace_read_invalid);return;}
            start.setEnabled(false);checkVoice.setEnabled(false);pause.setEnabled(false);stop.setEnabled(true);
            language.setEnabled(false);rate.setEnabled(false);hideRecovery();
            status.setText(R.string.voice_readiness_checking);progress.setProgress(0);checking=true;
            try{
                speech=new OnHandsVoice(owner);speech.configure(review.language,review.rate);
                speech.setPlaybackGuard(()->visible()&&review.matches(source.get()));
                speech.checkReadiness();handler.removeCallbacks(tick);handler.post(tick);
            }catch(RuntimeException unavailable){release();failure(VoiceReadinessPolicy.Failure.SETUP);}
        }
        void begin(){
            if(!visible()){dispose();return;}
            if(speech!=null)return;
            int i=language.getSelectedItemPosition(),r=rate.getSelectedItemPosition();
            if(i<0||i>=VoiceInteractionPolicy.LANGUAGES.length)return;
            final WorkspaceReadPolicy.Review review;
            try{review=WorkspaceReadPolicy.review(text,VoiceInteractionPolicy.LANGUAGES[i],r);}
            catch(IllegalArgumentException e){toast(R.string.workspace_read_invalid);return;}
            start.setEnabled(false);checkVoice.setEnabled(false);pause.setEnabled(false);stop.setEnabled(true);language.setEnabled(false);rate.setEnabled(false);hideRecovery();
            progress.setProgress(0);status.setText(R.string.workspace_read_preparing);
            try{
                speech=new OnHandsVoice(owner);
                speech.configure(review.language,review.rate);
                speech.setPlaybackGuard(()->visible()&&review.matches(source.get()));
                speech.speak(review.text);
                handler.removeCallbacks(tick);handler.post(tick);
            }catch(RuntimeException e){release();failure(VoiceReadinessPolicy.Failure.SETUP);}
        }
        void poll(){
            handler.removeCallbacks(tick);
            if(speech==null)return;
            if(!visible()){dispose();return;}
            if(checking){
                VoiceReadinessPolicy.Session state=speech.readinessState();
                if(!state.checking()){
                    VoiceReadinessPolicy.Snapshot observed=state.snapshot();
                    VoiceReadinessPolicy.Failure problem=state.failure();
                    release();
                    if(problem!=VoiceReadinessPolicy.Failure.NONE)failure(problem);
                    else showReadiness(observed);
                    return;
                }
                handler.postDelayed(tick,250);return;
            }
            if(!speech.speaking()){
                boolean completed=speech.playbackCompleted();
                VoiceReadinessPolicy.Failure problem=speech.playbackFailure();
                release();
                if(completed)idle(R.string.workspace_read_complete,true);else failure(problem);
                return;
            }
            if(speech.canPausePlayback()){
                int percent=speech.playbackPercent();
                progress.setProgress(percent);
                String value=owner.getString(speech.playbackPaused()?R.string.voice_playback_paused:R.string.workspace_read_playing)+
                    " · "+owner.getString(R.string.voice_playback_percent,Integer.toString(percent));
                if(!value.contentEquals(status.getText()))status.setText(value);
                pause.setEnabled(true);pause.setText(speech.playbackPaused()?R.string.voice_resume_playback:R.string.voice_pause_playback);
            }
            handler.postDelayed(tick,250);
        }
        int appLabel(VoiceReadinessPolicy.App app){
            switch(app){
                case INSTALLED:return R.string.voice_readiness_local_found;
                case MISSING:return R.string.voice_readiness_local_missing;
                case REVIEW_INSTALL:return R.string.voice_readiness_local_review;
                case DISABLED:return R.string.voice_readiness_disabled;
                case LANGUAGE_UNSUPPORTED:return R.string.voice_readiness_language;
                case PLATFORM_UNSUPPORTED:return R.string.voice_readiness_platform;
                default:return R.string.voice_readiness_unknown;
            }
        }
        int systemLabel(VoiceReadinessPolicy.SystemVoice system){
            switch(system){
                case OFFLINE_CANDIDATE:return R.string.voice_readiness_system_found;
                case INITIALIZATION_FAILED:return R.string.voice_readiness_init_failed;
                case MISSING_DATA:return R.string.voice_readiness_system_missing;
                case NETWORK_ONLY:return R.string.voice_readiness_network_only;
                case NO_MATCH:return R.string.voice_readiness_no_offline;
                case CHECKING:return R.string.voice_readiness_checking;
                default:return R.string.voice_readiness_unknown;
            }
        }
        void showReadiness(VoiceReadinessPolicy.Snapshot observed){
            if(observed==null){idle(R.string.voice_readiness_unknown,false);settings.setVisibility(View.VISIBLE);return;}
            if(observed.route==VoiceReadinessPolicy.Route.APP_DATA_CANDIDATE)idle(R.string.voice_readiness_local_found,false);
            else if(observed.route==VoiceReadinessPolicy.Route.SYSTEM_OFFLINE_CANDIDATE){
                idle(VoiceReadinessPolicy.traditional(observed.target)?R.string.voice_readiness_hant_system:R.string.voice_readiness_system_found,false);
                if(!VoiceReadinessPolicy.traditional(observed.target))status.append("\n"+owner.getString(appLabel(observed.app)));
            }else{
                idle(systemLabel(observed.system),false);
                if(observed.app!=VoiceReadinessPolicy.App.UNKNOWN)status.append("\n"+owner.getString(appLabel(observed.app)));
            }
            models.setVisibility(observed.manageAppData()?View.VISIBLE:View.GONE);
            settings.setVisibility(observed.deviceSettings()?View.VISIBLE:View.GONE);
        }
        void failure(VoiceReadinessPolicy.Failure reason){
            int message;
            switch(reason){
                case SETUP:message=R.string.voice_readiness_unknown;break;
                case INITIALIZATION:message=R.string.voice_readiness_init_failed;break;
                case TIMEOUT:message=R.string.voice_readiness_timeout;break;
                case OFFLINE_UNAVAILABLE:message=R.string.voice_readiness_no_offline;break;
                case SELECTION:message=R.string.voice_readiness_selection_failed;break;
                default:message=R.string.voice_readiness_playback_failed;
            }
            idle(message,false);settings.setVisibility(View.VISIBLE);
            int index=language.getSelectedItemPosition();
            if(index>=0&&index<VoiceInteractionPolicy.LANGUAGES.length){
                java.util.Locale target=VoiceInteractionPolicy.locale(VoiceInteractionPolicy.LANGUAGES[index],OnHandsLocale.speechLocale(owner));
                boolean supported=android.os.Build.VERSION.SDK_INT>=27&&!NeuralTtsPolicy.language(target).isEmpty();
                models.setVisibility(supported?View.VISIBLE:View.GONE);
            }
        }
        void idle(int message,boolean complete){
            if(closed)return;
            status.setText(message);
            if(complete)progress.setProgress(100);
            start.setText(R.string.workspace_read_restart);start.setEnabled(true);checkVoice.setEnabled(true);
            pause.setEnabled(false);pause.setText(R.string.voice_pause_playback);stop.setEnabled(false);
            language.setEnabled(true);rate.setEnabled(true);
        }
        void release(){
            handler.removeCallbacks(tick);checking=false;OnHandsVoice previous=speech;speech=null;
            if(previous!=null)previous.close();
        }
        void dispose(){
            if(closed)return;closed=true;if(active==this)active=null;
            release();anchor.removeOnAttachStateChangeListener(detach);
            if(preview!=null)preview.setText("");
            if(dialog!=null&&dialog.isShowing())dialog.dismiss();
        }
    }
}
