package com.ollamapocket.app;

import android.Manifest;
import android.app.Activity;
import android.widget.ProgressBar;
import android.content.ClipboardManager;
import android.content.ClipData;
import android.app.AlertDialog;
import android.app.Dialog;
import android.view.Window;
import android.view.WindowManager;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.animation.ValueAnimator;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.util.TypedValue;
import android.graphics.drawable.ColorDrawable;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.provider.OpenableColumns;
import android.database.Cursor;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.content.Context;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.AdapterView;
import android.widget.Toast;
import android.text.TextWatcher;
import android.text.Editable;
import java.util.HashMap;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Map;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Native Android UI. Local inference only; optional Google demo banners use the network. */
public final class MainActivity extends Activity {
    private static final int PICK_GGUF = 701;
    private static final int VOICE_PERMISSION = 702;
    private static final int EXPORT_CHAT = 703;
    private static final int PICK_ATTACHMENT = 704;
    private static final int PICK_DOCUMENT_BATCH = 705;
    private static final int PICK_VISION = 706;
    private static final int EXPORT_ARTIFACT = 707;
    private boolean visionPickerPending;
    private Uri pendingVisionUri;
    private String batchScope="",batchModel="";
    private int batchEncoding;
    private DocumentBatchUi documentBatch;
    private String attachmentScope="";
    private AlertDialog localTransferDialog;
    private boolean attachmentOcr;
    private int attachmentOcrScript,attachmentOcrPage=1,attachmentSegment=1,attachmentEncoding;
    private String lastAttachmentScope="",lastAttachmentDigest="";
    private int lastAttachmentLength;
    private long attachmentSerial;
    private AlertDialog attachmentPreviewDialog;
    private AlertDialog workbenchDialog;
    private boolean attachmentReading;
    private volatile boolean ggufImportBusy,ggufImportCancelled;
    private volatile Process ggufRegistration;
    private long pullSerial;
    private Button attachFileButton;
    private boolean guestOnly, foreground, speakNextAnswer;
    private OnHandsVoice voice;
    private Button voiceButton, cloudShortcut, chatActionsButton, newChatShortcut;
    private LinearLayout chatComposer,composerActions;
    private android.widget.HorizontalScrollView composerActionScroll;
    private Boolean composerStacked;
    private boolean keyboardVisible,compactChatHeight;
    private int rootHeightDp,starterColumns;
    private boolean starterNeedsModel;
    private LinearLayout starterPanel;
    private Button latestButton;
    private TextView draftBudgetView, attachmentStatusView;
    private int attachmentStatusRes;
    private String attachmentStatusScope="";
    private boolean followWanted=true,programmaticScroll;
    private long scrollRevision;
    private TextView voiceStateView,voicePartialView;
    private LinearLayout voicePanel,voiceControls;
    private Button voicePauseButton,voiceEndButton,voiceFinishButton;
    private boolean voiceReviewBeforeSend=true;
    private String voiceReviewScope="";
    private final Runnable voiceStatePoll=new Runnable(){public void run(){
        if(!foreground||isFinishing()||isDestroyed())return;
        refreshVoiceState();refreshWorkspaceControls();ui.postDelayed(this,250);
    }};
    private void refreshWorkspaceControls(){
        if(chatInput==null||sendButton==null)return;
        boolean busy=isUiBusy();
        if(!chatBusy)sendButton.setEnabled(!busy&&ChatWorkspacePolicy.canSend(chatInput.getText().toString(),LocalChatTurns.MAX_PROMPT));
        refreshHeaderEnabled(busy);
        if(attachFileButton!=null)attachFileButton.setEnabled(!busy);
        if(chatActionsButton!=null)chatActionsButton.setEnabled(!busy);
        if(cloudShortcut!=null)cloudShortcut.setEnabled(!busy);
        if(newChatShortcut!=null)newChatShortcut.setEnabled(!busy);
        refreshStarterVisibility();refreshDeepMode();
    }
    private void refreshVoiceState(){
        if(voiceStateView==null||voiceButton==null)return;
        boolean active=voice!=null&&(voice.continuous()||voice.listening()||voice.speaking());
        if(!active)voiceReviewScope="";
        int label=!active?0:chatBusy?R.string.thinking:voice.awaitingReview()?R.string.voice_review_ready:
            voice.listening()?(voice.processingSpeech()?R.string.voice_recognizing:voice.speechReady()?R.string.listening:R.string.voice_preparing):
            voice.playbackPaused()?R.string.voice_playback_paused:voice.speaking()?R.string.voice_playback:R.string.voice;
        if(voicePanel!=null)voicePanel.setVisibility(active?View.VISIBLE:View.GONE);
        if(active){
            String next=getString(label);
            if(voice.canPausePlayback())next+=" · "+getString(R.string.voice_playback_percent,Integer.toString(voice.playbackPercent()));
            if(!next.contentEquals(voiceStateView.getText()))voiceStateView.setText(next);
        }
        if(voicePartialView!=null){
            String partial=active&&voice.listening()?voice.partialTranscript():"";
            voicePartialView.setVisibility(partial.isEmpty()?View.GONE:View.VISIBLE);
            String value=partial.isEmpty()?"":getString(R.string.voice_partial,partial);
            if(!value.contentEquals(voicePartialView.getText()))voicePartialView.setText(value);
        }
        if(voicePauseButton!=null){
            voicePauseButton.setVisibility(active&&voice.canPausePlayback()?View.VISIBLE:View.GONE);
            if(active)voicePauseButton.setText(voice.playbackPaused()?R.string.voice_resume_playback:R.string.voice_pause_playback);
        }
        if(voiceFinishButton!=null)voiceFinishButton.setVisibility(active&&voice.canFinishListening()&&!chatBusy?View.VISIBLE:View.GONE);
        if(voiceEndButton!=null)voiceEndButton.setVisibility(active?View.VISIBLE:View.GONE);
        voiceButton.setContentDescription(getString(active?R.string.stop:R.string.voice));
        voiceButton.setEnabled(!KnowledgeWorkspaceUi.busy()&&!ProjectWorkspaceUi.busy()&&!AutomationUi.busy()&&!DocumentBatchUi.busy()&&(!chatBusy||active));
    }
    private final ExecutorService chatSearchIo=Executors.newSingleThreadExecutor();
    private java.util.concurrent.Future<?> chatSearchTask;
    private long chatSearchSerial;
    private String exportScope="",exportDigest="",exportModel="";
    private boolean exportJson,chatExportWriting;
    // Explicit snapshot, deliberately not persisted in Activity state or preferences.
    private ArtifactFileExport artifactExportPending;
    private PendingProjectExport projectExportPending;
    private boolean artifactExportWriting;
    private AlertDialog artifactExportReview;
    private LinearLayout localChatContent,chatModeBar;
    private ScrollView deepChatContent;
    private Button normalModeButton,deepModeButton,deepWatchButton,deepAnalyzeButton,deepSavedButton;
    private TextView deepRemainingView;
    private boolean deepMode;
    private PendingDeepBatch pendingDeepBatch;
    private static final class PendingDeepBatch {
        final String scope,model;final int encoding;final List<Uri> files;
        PendingDeepBatch(String scope,String model,int encoding,List<Uri> files){
            this.scope=scope;this.model=model;this.encoding=encoding;
            this.files=java.util.Collections.unmodifiableList(new ArrayList<>(files));
        }
    }
    private CloudChatPanel cloudPanel;
    private boolean cloudMode;
    private long lastStreamUi;
    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(OnHandsLocale.wrap(base));
    }
    // Palette values are mutable only during Activity creation/theme recreation.
    private static int BG = Color.rgb(14, 16, 19);
    private static int CARD = Color.rgb(21, 23, 27);
    private static int FIELD = Color.rgb(38, 40, 45);
    private static int ACCENT = Color.rgb(242, 243, 245);
    private static int WHITE = Color.rgb(242, 244, 247);
    private static int MUTED = Color.rgb(158, 163, 171);
    private static int DANGER = Color.rgb(238, 119, 130);
    private static int BUBBLE = Color.rgb(44,46,51);
    private String uiTheme = "mono_light";
    private String themeMode = "light";
    private boolean activeThemeDark = false;
    private float uiTextScale = 1.0f;
    private int activeTab = 0;
    private boolean showHud = true;
    private boolean smoothMotion = true;
    private String workspaceMode=WorkspaceLayoutPolicy.AUTO;
    private LinearLayout workspace;
    private ScrollView dockedSidebar;
    private View dockedDivider;
    private LinearLayout dockedChatList;
    private EditText dockedChatSearch;
    private TextView[] dockedDestinations;
    private boolean dockedSidebarRequested=true;
    private final Runnable dockedHistoryRefresh=()->{
        if(dockedChatList!=null&&dockedChatSearch!=null&&!isFinishing()&&!isDestroyed())
            renderDrawerChats(dockedChatList,null,allSavedConversations(),dockedChatSearch.getText().toString());
    };
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener dockedHistoryListener=(prefs,key)->{
        if(key!=null&&(key.startsWith("chat_list_")||key.startsWith("active_chat_")||key.equals("model")))scheduleDockedHistoryRefresh();
    };
    private Button menuButton,workspaceModeButton;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newCachedThreadPool();
    private FrameLayout pages;
    private LinearLayout chatPage, modelPage, serverPage, diagnosticPage, nodeRows;
    private TextView localConnectionStatus, connectionSessionStatus, modelListHeader;
    private EditText modelFilter;
    private TextView modelSearchStatus;
    private Spinner familyFilter, quantizationFilter;
    private android.widget.HorizontalScrollView modelFilterStrip;
    private final java.util.List<Button> flatNavigationButtons=new java.util.ArrayList<>();
    private final List<ModelVariantCatalog.Variant> onlineVariants=new ArrayList<>();
    private final List<ModelVariantCatalog.Variant> recommendedVariants=new ArrayList<>();
    private final Map<String,ModelVariantCatalog.Variant> visibleVariants=new HashMap<>();
    private Spinner sourceFilter,sortFilter;
    private boolean modelListView=true;
    private Button modelListViewButton,modelGridViewButton;
    private String selectedSource="전체에서 찾기", selectedSort="추천 순";
    private final ModelSearchWorkers onlineSearchWorkers=new ModelSearchWorkers();
    private final ModelSearchCache searchCache=new ModelSearchCache(20,600_000L);
    private final Map<String,List<ModelVariantCatalog.Variant>> searchParts=new java.util.LinkedHashMap<>();
    private final java.util.Set<String> expandedGroups=new java.util.LinkedHashSet<>();
    private final List<String> searchFailures=new ArrayList<>();
    private int searchRequestsRemaining=0;
    private boolean recommendationLoading=false, recommendationLoaded=false;
    private String recommendationError="";
    private int lastModelGridWidth=0;
    private long onlineSearchSerial = 0;
    private long installedModelRefreshSerial;
    private boolean onlineSearchPending = false;
    private String onlineSearchError = "";
    private Runnable onlineSearchRunnable;
    private String selectedModelFamily="전체 모델";
    private String selectedQuantization="전체 양자화";
    private String lastModelSearchQuery="";
    private final Map<String,String> modelMetadata = new HashMap<>();
    private final Map<String,String> modelQuantization = new HashMap<>();
    private final Map<String,Long> modelBytes = new HashMap<>();
    private final Map<String,String> modelDigests = new HashMap<>();
    private String benchmarkRuntime;
    private final Map<String,TextView> tileStatusLabels = new HashMap<>();
    private final Map<String,Runnable> tileDownloadAccessibility = new HashMap<>();
    private final Map<String,ProgressBar> tileDownloadBars = new HashMap<>();
    private boolean animateNextTileUpdate = false;
    private volatile String downloadingModel = "";
    private volatile String downloadingCardId = "";
    private volatile int downloadingPercent = -1;
    private TextView suitabilitySummary;
    private Button installedPickerButton;
    private DeviceProfiler.Profile deviceProfile;
    private ComputeProfiler.Report computeReport;
    private TextView computeSummary;
    private TextView deviceSummary;

    private ProgressBar downloadProgress;
    private FrameLayout downloadAdSlot;
    private AdSupport ads;
    private PlayBillingController billing;
    private long lastPauseElapsed;
    private TextView topPageTitle, topPageSubtitle;
    private Dialog navigationDrawer;
    private LinearLayout messages, modelRows;
    private ScrollView messageScroll;
    private TextView serverStatus, miniStatus, progressStatus, logText, activeEngineLabel;
    private EditText chatInput, modelInput;
    private Button sendButton, stopChatButton, pullButton, cancelPullButton, downloadRetryButton;
    private String lastFailedPullModel="";
    private int downloadStageLabel;
    private boolean diagnosticBusy;
    private volatile boolean benchmarkBusy;
    private AutomationUi automationUi;
    private ProjectWorkspaceUi projectWorkspaceUi;
    private KnowledgeWorkspaceUi knowledgeWorkspaceUi;
    private TextView diagnosticStatus, performanceHudView;
    private volatile PerformanceHud.Sample lastHud;
    private volatile boolean hudPollBusy;
    private final Runnable hudPoll=new Runnable() {
        @Override public void run() {
            if(!foreground||isFinishing()||isDestroyed())return;
            if(hudPollBusy||(!showHud&&activeTab!=3)){ui.postDelayed(this,2500);return;}
            hudPollBusy=true;
            io.execute(()->{
                try{
                    PerformanceHud.Sample reading=PerformanceHud.sample(getApplicationContext());
                    ui.post(()->{
                        if(!foreground||isFinishing()||isDestroyed())return;
                        lastHud=reading;
                        if(performanceHudView!=null){
                            String identity=deviceProfile==null?getString(R.string.hud_check):getString(R.string.hud_identity,deviceProfile.device,deviceProfile.cores);
                            performanceHudView.setText(identity+"\n"+reading.compact(MainActivity.this));
                            performanceHudView.setContentDescription(getString(R.string.hud_accessibility,reading.detail(MainActivity.this)));
                        }
                        if(activeTab==3)refreshDiagnosticViews();
                    });
                }catch(Exception e){
                    ui.post(()->{
                        if(foreground&&performanceHudView!=null&&!isFinishing()&&!isDestroyed())
                            performanceHudView.setText(getString(R.string.hud_retry));
                    });
                }finally{hudPollBusy=false;}
            });
            ui.postDelayed(this,2500);
        }
    };
    private volatile HttpURLConnection chatConnection, pullConnection;
    private volatile boolean chatBusy, pullBusy, chatCancelled, pullCancelled;
    private volatile InferenceSafetyPolicy.Reason chatSafetyReason=InferenceSafetyPolicy.Reason.NONE;
    private String chatComputeRoute="";
    private String chatApprovedRosterKey="";
    private final Runnable inferenceWatch=new Runnable(){public void run(){
        if(!chatBusy||chatCancelled||isDestroyed()||isFinishing())return;
        InferenceSafetyPolicy.Reason risk=InferenceSafety.check(getApplicationContext());
        if(risk==InferenceSafetyPolicy.Reason.NONE&&"cooperative".equals(chatComputeRoute)&&
            (!DistributedRunner.peersAvailable(getApplicationContext())||!chatApprovedRosterKey.equals(CoopSession.get(getApplicationContext()).approvalRoster().key)))risk=InferenceSafetyPolicy.Reason.PEER_LOST;
        if(risk!=InferenceSafetyPolicy.Reason.NONE){chatSafetyReason=risk;stopChat();GpuRunner.stop();DistributedRunner.stop();return;}
        ui.postDelayed(this,2000);
    }};
    private volatile boolean serverPollBusy;
    private JSONArray history = new JSONArray();
    private boolean historyReadable=true;
    private String loadedHistoryScope="",pendingLocalPrompt="";
    private String currentModel = "";
    private final List<String> knownModels = new ArrayList<>();
    private boolean ignoreSelection;
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            serverStatus.setText(OllamaForegroundService.isRunning() ?
                getString(R.string.server_running) : getString(R.string.server_wait));
            if(activeTab==3&&logText!=null)logText.setText(OllamaForegroundService.logs() + "\n--- GPU Vulkan ---\n" + GpuRunner.logs());
            if (!serverPollBusy) {
                serverPollBusy = true;
                io.execute(() -> {
                    String label;
                    try {
                        JSONObject version = OllamaHttp.get("/api/version");
                        label = "● "+getString(R.string.engine_connected)+" "+version.optString("version", "");
                    } catch (Exception ex) { label = "○ "+getString(R.string.engine_waiting); }
                    final String value = label;
                    ui.post(() -> { miniStatus.setText(value); serverPollBusy = false; });
                });
            }
            ui.postDelayed(this, 3500);
        }
    };

    /** Existing explicitly chosen mono_* and dark modes retain their meaning. */
    private boolean resolvedDarkTheme(String choice){
        return "auto".equals(choice)?
            SolarTheme.isNight(java.time.Instant.now(),java.time.ZoneId.systemDefault(),
                getPreferences(MODE_PRIVATE).getString("sunset_city","device")):
            "dark".equals(choice)||"mono_dark".equals(choice);
    }
    private boolean lightTheme(){return !activeThemeDark;}
    boolean brandDark(){return activeThemeDark;}
    private void applyUiPreferences() {
        themeMode=getPreferences(MODE_PRIVATE).getString("ui_theme","light");
        activeThemeDark=resolvedDarkTheme(themeMode);
        uiTheme=activeThemeDark?"mono_dark":"mono_light";
        String font=getPreferences(MODE_PRIVATE).getString("font_size","normal");
        uiTextScale="large".equals(font)?1.13f:"extra".equals(font)?1.26f:1.0f;
        showHud=getPreferences(MODE_PRIVATE).getBoolean("show_hud",getPreferences(MODE_PRIVATE).getBoolean("welcome_v2_seen",false));
        smoothMotion=getPreferences(MODE_PRIVATE).getBoolean("smooth_motion",true);
        modelListView=getPreferences(MODE_PRIVATE).getBoolean("model_list_view",true);
        workspaceMode=WorkspaceLayoutPolicy.normalize(getPreferences(MODE_PRIVATE).getString("workspace_mode",WorkspaceLayoutPolicy.AUTO));
        WorkbenchVisualPolicy.Palette p=WorkbenchVisualPolicy.palette(activeThemeDark);
        BG=p.canvas;CARD=p.surface;FIELD=p.field;ACCENT=p.primary;WHITE=p.text;
        MUTED=p.muted;DANGER=p.dangerText;BUBBLE=p.bubble;
    }
    private int[] palette(){
        WorkbenchVisualPolicy.Palette p=WorkbenchVisualPolicy.palette(activeThemeDark);
        return new int[]{BG,CARD,FIELD,ACCENT,WHITE,MUTED,DANGER,BUBBLE,bubbleInk(),p.bubbleMutedInk(),p.accentSoft};
    }
    private int mappedColor(int current,int[] from,int[] to){
        for(int i=0;i<from.length;i++)if(current==from[i])return to[i];
        return current;
    }
    /** Update the existing view tree in place: no Activity restart, lost scroll or dark flash. */
    private void recolorViewTree(View v,int[] before,int[] after){
        if(v instanceof TextView){
            TextView text=(TextView)v;
            int old=text.getCurrentTextColor();
            if(mappedColor(old,before,after)!=old)
                text.setTextColor(mappedColor(old,before,after));
            if(v instanceof EditText){
                EditText input=(EditText)v;
                int hint=input.getCurrentHintTextColor();
                if(mappedColor(hint,before,after)!=hint)
                    input.setHintTextColor(mappedColor(hint,before,after));
            }
        }
        android.graphics.drawable.Drawable drawable=v.getBackground();
        if(drawable instanceof GradientDrawable){
            GradientDrawable shape=(GradientDrawable)drawable.mutate();
            android.content.res.ColorStateList c=shape.getColor();
            if(c!=null){
                int old=c.getDefaultColor(),next=mappedColor(old,before,after);
                if(next!=old){
                    shape.setColor(next);
                    // Keep field/card contrast after a live sunset-theme change.
                    if(old==before[1]||old==before[2]||old==before[7]){
                        boolean bordered=v instanceof EditText||v instanceof LinearLayout&&v.isClickable();
                        shape.setStroke(bordered?dp(1):0,bordered?borderTone():Color.TRANSPARENT);
                    }
                }
            }
        }else if(drawable instanceof ColorDrawable){
            ColorDrawable solid=(ColorDrawable)drawable.mutate();
            int old=solid.getColor(),next=mappedColor(old,before,after);
            if(next!=old)solid.setColor(next);
        }
        WorkbenchStyle.refreshPrimaryButtonPaint(this,v);
        OnHandGlyphs.refresh(v);
        if(v instanceof ViewGroup){
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++)
                recolorViewTree(group.getChildAt(i),before,after);
        }
    }
    private void switchAutoThemeWithoutRestart(){
        int[] before=palette();
        applyUiPreferences();
        int[] after=palette();
        setTheme(activeThemeDark?R.style.OnHandTheme_Dark:R.style.OnHandTheme_Light);
        Window window=getWindow();
        if(window!=null){
            recolorViewTree(window.getDecorView(),before,after);
            window.setStatusBarColor(BG);window.setNavigationBarColor(BG);
            window.getDecorView().setSystemUiVisibility(lightTheme()?
                (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR):0);
        }
        styleLocalComposer(); // Restore stateful colors and outline after live theme recoloring.
        if(cloudPanel!=null)cloudPanel.refreshBrandPaint();
        for(Button button:flatNavigationButtons)WorkbenchStyle.navigationRow(this,button);
        if(cloudShortcut!=null)paintHeaderCloud(cloudShortcut.length()>0);
        if(menuButton!=null)OnHandGlyphs.refresh(menuButton);
        if(newChatShortcut!=null)OnHandGlyphs.refresh(newChatShortcut);
        refreshHeaderAccess(); // repaint trailing model caret against the new theme
        refreshQuickActionPaint();
        updateModelViewButtons();
        for(Spinner filter:new Spinner[]{sourceFilter,sortFilter,familyFilter,quantizationFilter})
            if(filter!=null&&filter.getAdapter() instanceof ArrayAdapter)
                ((ArrayAdapter<?>)filter.getAdapter()).notifyDataSetChanged();
        renderInstalledModels();
        if(activeTab==3)refreshDiagnosticViews();
        updateDockedDestinations();scheduleDockedHistoryRefresh();
    }
    /** Check at most once per minute; defer transition while foreground work or drawers run. */
    private final Runnable sunsetThemePoll=new Runnable(){
        @Override public void run(){
            if(isFinishing()||isDestroyed())return;
            if("auto".equals(themeMode)&&resolvedDarkTheme("auto")!=activeThemeDark
                &&!isUiBusy()&&!workbenchOpen()&&(navigationDrawer==null||!navigationDrawer.isShowing())){
                switchAutoThemeWithoutRestart();
            }
            ui.postDelayed(this,60_000);
        }
    };
    @Override public void onCreate(Bundle state) {
        String wanted=getPreferences(MODE_PRIVATE).getString("ui_theme","light");
        setTheme(resolvedDarkTheme(wanted)?R.style.OnHandTheme_Dark:R.style.OnHandTheme_Light);
        super.onCreate(state);
        applyUiPreferences();
        io.execute(()->{try{PdfTextClient.cleanAbandoned(getApplicationContext());}catch(Exception ignored){}});
        guestOnly=getPreferences(MODE_PRIVATE).getBoolean("guest_compute_only",false);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(
            "mono_light".equals(uiTheme)?
                (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR):0);
        if(guestOnly){createGuestPage();return;}
        deviceProfile = DeviceProfiler.scan(this);
        computeReport = ComputeProfiler.scan(this);
        ads = new AdSupport(this);
        billing=new PlayBillingController(this,()->foreground&&!guestOnly&&!cloudMode&&!isUiBusy(),ads::setTestAdFree);
        currentModel = getPreferences(MODE_PRIVATE).getString("model", "");
        createUi();
        loadHistory();
        restoreTransientModelFreeDraft();
        renderHistory();
        showTab(state==null?0:state.getInt("activeTab",0));
        if(state!=null){
            attachmentScope=state.getString("attachmentScope","");
            attachmentOcr=state.getBoolean("attachmentOcr",false);attachmentOcrScript=state.getInt("attachmentOcrScript",0);attachmentOcrPage=state.getInt("attachmentOcrPage",1);attachmentSegment=state.getInt("attachmentSegment",1);attachmentEncoding=state.getInt("attachmentEncoding",0);
            batchScope=state.getString("batchScope","");batchModel=state.getString("batchModel","");batchEncoding=state.getInt("batchEncoding",0);
            exportScope=state.getString("exportScope","");
            exportDigest=state.getString("exportDigest","");
            exportModel=state.getString("exportModel","");
            exportJson=state.getBoolean("exportJson",false);
            Bundle pending=state.getBundle("pendingProjectVersionExport");
            if(pending!=null){
                projectExportPending=PendingProjectExport.restore(pending.getString("project"),
                    pending.getString("artifact"),pending.getInt("ordinal",0),pending.getString("digest"));
            }
        }
        // Draft recovery uses the current per-conversation preference only.
        // A saved Bundle from before a completed turn must not resurrect its prompt.
        startServer();
        ui.postDelayed(this::refreshModels, 2000);
        if (!getPreferences(MODE_PRIVATE).getBoolean("welcome_v2_seen", false)) {
            ui.postDelayed(this::showFirstRunGuide, 400);
        } else {
            ads.prepareConsent();
        }
    }

    // Android retains this value only across a configuration recreation in this process.
    // No model-free draft is put into Bundle, SharedPreferences, or a completed conversation.
    private static final class TransientModelFreeDraft {
        final String scope,text;
        final int caret;
        TransientModelFreeDraft(String scope,String text,int caret){
            this.scope=scope;this.text=text;this.caret=caret;
        }
    }
    private boolean canCarryTransientModelFreeDraft(){
        return !guestOnly&&!cloudMode&&!deepMode&&!chatBusy&&currentModel.isEmpty()&&chatInput!=null&&
            historyReadable&&ownsLoadedScope();
    }
    @Override public Object onRetainNonConfigurationInstance(){
        if(!canCarryTransientModelFreeDraft())return null;
        String text=chatInput.getText().toString();
        if(text.isEmpty()||text.length()>LocalChatTurns.MAX_PROMPT)return null;
        return new TransientModelFreeDraft(loadedHistoryScope,text,chatInput.getSelectionEnd());
    }
    private void restoreTransientModelFreeDraft(){
        Object saved=getLastNonConfigurationInstance();
        if(!(saved instanceof TransientModelFreeDraft draft)||!canCarryTransientModelFreeDraft()||
            !draft.scope.equals(loadedHistoryScope)||chatInput.length()!=0||
            draft.text.isEmpty()||draft.text.length()>LocalChatTurns.MAX_PROMPT)return;
        chatInput.setText(draft.text);
        chatInput.setSelection(draft.caret<0?chatInput.length():Math.min(draft.caret,chatInput.length()));
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("activeTab",activeTab);
        out.putString("attachmentScope",attachmentScope);
        out.putBoolean("attachmentOcr",attachmentOcr);out.putInt("attachmentOcrScript",attachmentOcrScript);out.putInt("attachmentOcrPage",attachmentOcrPage);out.putInt("attachmentSegment",attachmentSegment);out.putInt("attachmentEncoding",attachmentEncoding);
        out.putString("batchScope",batchScope);out.putString("batchModel",batchModel);out.putInt("batchEncoding",batchEncoding);
        out.putString("exportScope",exportScope);out.putString("exportDigest",exportDigest);
        out.putString("exportModel",exportModel);out.putBoolean("exportJson",exportJson);
        if(projectExportPending!=null){
            Bundle pending=new Bundle();
            pending.putString("project",projectExportPending.projectId);
            pending.putString("artifact",projectExportPending.artifactId);
            pending.putInt("ordinal",projectExportPending.ordinal);
            pending.putString("digest",projectExportPending.digest);
            out.putBundle("pendingProjectVersionExport",pending);
        }
        saveLocalDraft();
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(ads!=null)ads.onWindowFocus(focused);
        if(focused)refreshDeepMode();
    }
    @Override protected void onResume() {
        super.onResume();
        foreground=true;
        if(guestOnly)return;
        if(billing!=null)billing.resume();
        if(ads!=null){ads.resume();if(getPreferences(MODE_PRIVATE).getBoolean("welcome_v2_seen",false))ads.prepareConsent();}
        if(documentBatch!=null&&!documentBatch.resumeReward()){documentBatch.pause();documentBatch=null;}
        if(cloudMode&&cloudPanel!=null)cloudPanel.resume();
        ui.post(poll);
        ui.post(hudPoll);
        ui.removeCallbacks(voiceStatePoll);ui.post(voiceStatePoll);
        ui.removeCallbacks(sunsetThemePoll);
        ui.post(sunsetThemePoll);
        if(pendingVisionUri!=null)ui.post(this::openPickedVision);
        if(pendingDeepBatch!=null)ui.post(this::openPendingDeepBatch);
        refreshDeepMode();
        long now = android.os.SystemClock.elapsedRealtime();
        if (lastPauseElapsed > 0 && now - lastPauseElapsed > 120_000
                && getPreferences(MODE_PRIVATE).getBoolean("welcome_v2_seen", false)
                && !KnowledgeWorkspaceUi.busy()&&!ProjectWorkspaceUi.busy() && !AutomationUi.busy() && !DocumentBatchUi.busy() && !cloudMode && !pullBusy && !chatBusy && !benchmarkBusy && (voice==null||(!voice.listening()&&!voice.speaking()))) {
            if(billing==null||!billing.busy())ads.showAppOpenIfReady();
        }
    }
    @Override protected void onPause() {
        foreground=false;closeWorkbench();
        if(artifactExportReview!=null){artifactExportReview.dismiss();artifactExportReview=null;}
        VoiceModelsUi.cancel(this);
        if(billing!=null)billing.pause();
        if(ads!=null)ads.pause();
        if(documentBatch!=null&&!documentBatch.suspendForReward(ads!=null&&ads.rewardDisplayed())){
            documentBatch.pause();documentBatch=null;
        }
        if(automationUi!=null)automationUi.pause();
        if(projectWorkspaceUi!=null){projectWorkspaceUi.pause();projectWorkspaceUi=null;}
        if(knowledgeWorkspaceUi!=null){knowledgeWorkspaceUi.pause();knowledgeWorkspaceUi=null;}
        if(attachmentPreviewDialog!=null){attachmentPreviewDialog.dismiss();attachmentPreviewDialog=null;}
        if(localTransferDialog!=null){localTransferDialog.dismiss();localTransferDialog=null;}
        saveLocalDraft();
        if(cloudPanel!=null)cloudPanel.pause();
        if(voice!=null)voice.cancel();
        lastPauseElapsed = android.os.SystemClock.elapsedRealtime();
        ui.removeCallbacks(poll);
        ui.removeCallbacks(hudPoll);
        ui.removeCallbacks(voiceStatePoll);
        ui.removeCallbacks(sunsetThemePoll);
        super.onPause();
    }
    @Override public void onTrimMemory(int level){
        super.onTrimMemory(level);
        if(level>=android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)searchCache.clear();
    }
    @Override public void onLowMemory(){
        super.onLowMemory();searchCache.clear();
    }
    @Override protected void onDestroy() {
        artifactExportPending=null;projectExportPending=null;
        visionPickerPending=false;pendingVisionUri=null;pendingDeepBatch=null;
        closeWorkbench();saveLocalDraft();
        VoiceModelsUi.cancel(this);
        if(documentBatch!=null){documentBatch.pause();documentBatch=null;}
        if(automationUi!=null)automationUi.pause();
        if(projectWorkspaceUi!=null){projectWorkspaceUi.pause();projectWorkspaceUi=null;}
        if(knowledgeWorkspaceUi!=null){knowledgeWorkspaceUi.pause();knowledgeWorkspaceUi=null;}
        if(attachmentPreviewDialog!=null){attachmentPreviewDialog.dismiss();attachmentPreviewDialog=null;}
        chatCancelled=true;pullCancelled=true;ggufImportCancelled=true;
        Process registration=ggufRegistration;if(registration!=null)registration.destroyForcibly();
        HuggingFaceCatalog.cancelFor(this);
        if(navigationDrawer!=null&&navigationDrawer.isShowing())navigationDrawer.dismiss();
        removeDockedSidebar();
        if (chatConnection != null) chatConnection.disconnect();
        if (pullConnection != null) pullConnection.disconnect();
        ui.removeCallbacks(hudPoll);
        ui.removeCallbacks(voiceStatePoll);
        ui.removeCallbacks(inferenceWatch);
        ui.removeCallbacks(sunsetThemePoll);
        if(onlineSearchRunnable!=null)ui.removeCallbacks(onlineSearchRunnable);
        onlineSearchWorkers.close();searchCache.clear();
        chatSearchSerial++;attachmentSerial++;
        if(chatSearchTask!=null)chatSearchTask.cancel(true);
        chatSearchIo.shutdownNow();
        io.shutdownNow();
        if(cloudPanel!=null)cloudPanel.destroy();
        if(voice!=null)voice.close();
        if(billing!=null){billing.destroy();billing=null;}
        if(ads!=null)ads.destroy();
        super.onDestroy();
    }

    private void enterGuestMode(){
        if(isUiBusy()){toast(getString(R.string.busy));return;}
        if("host".equals(CoopSession.get(this).role())){toast(getString(R.string.guest_stop_first));return;}
        new AlertDialog.Builder(this).setTitle(R.string.guest)
            .setMessage(R.string.guest_switch).setNegativeButton(R.string.cancel,null)
            .setPositiveButton(R.string.ok,(d,w)->{
                if(isUiBusy()||"host".equals(CoopSession.get(this).role()))return;
                if(voice!=null)voice.cancel();
                GpuRunner.stop();DistributedRunner.stop();
                stopService(new Intent(this,OllamaForegroundService.class));
                getPreferences(MODE_PRIVATE).edit().putBoolean("guest_compute_only",true).apply();
                recreate();
            }).show();
    }
    private void createGuestPage(){
        // No local inference server, chat/model downloads, ad SDK initialization or model polling here.
        LinearLayout page=column();page.setBackgroundColor(BG);page.setPadding(dp(22),dp(50),dp(22),dp(24));
        setContentView(page);
        margin(text(getString(R.string.app_name),27,WHITE,true),page,0,15);
        margin(text(getString(R.string.guest),21,WHITE,true),page,0,12);
        margin(text(getString(R.string.guest_desc),15,MUTED,false),page,0,20);
        Button join=button(getString(R.string.guest_session),true);margin(join,page,0,10);
        join.setOnClickListener(v->CoopUi.show(this,true));
        Button language=button(getString(R.string.language),false);margin(language,page,0,10);
        language.setOnClickListener(v->OnHandsLocale.choose(this));
        Button exit=button(getString(R.string.guest_exit),false);margin(exit,page,0,10);
        exit.setOnClickListener(v->{
            if("guest".equals(CoopSession.get(this).role())||"host".equals(CoopSession.get(this).role())){
                toast(getString(R.string.guest_stop_first));return;
            }
            getPreferences(MODE_PRIVATE).edit().putBoolean("guest_compute_only",false).apply();recreate();
        });
    }
    private void openCloud(){
        if(isUiBusy()||guestOnly){toast(getString(R.string.busy));return;}
        if(cloudMode)return;
        closeWorkbench();if(voice!=null)voice.cancel();
        if(cloudPanel==null){
            cloudPanel=new CloudChatPanel(this,this::returnToLocal);
            chatPage.addView(cloudPanel,new LinearLayout.LayoutParams(-1,0,1));
        }
        cloudMode=true;deepMode=false;
        refreshDeepMode();cloudPanel.setVisibility(View.VISIBLE);
        cloudPanel.activate();showTab(0);
    }
    private void returnToLocal(){
        if(!cloudMode)return;
        cloudMode=false;
        if(cloudPanel!=null){cloudPanel.pause();cloudPanel.setVisibility(View.GONE);}
        deepMode=false;refreshDeepMode();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        refreshChatHeader();updateTypingChrome();refreshLatestButton();scheduleDockedHistoryRefresh();
    }
    @Override public void onBackPressed(){
        if(cloudMode){returnToLocal();return;}
        if(deepMode&&!isUiBusy()){selectChatMode(false);return;}
        super.onBackPressed();
    }
    private void openVoice(){
        if(guestOnly)return;
        if(voice!=null&&(voice.continuous()||voice.listening()||voice.speaking())){
            if(chatBusy){stopChat();return;}
            if(voice.continuous()&&voice.speaking()){boolean opt=voice.bargeEnabled();voice.cancel();startVoice(true,opt);return;}
            voice.cancel();return;
        }
        if(isUiBusy())return;
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},VOICE_PERMISSION);
            toast(getString(R.string.voice_permission));return;
        }
        LinearLayout panel=column();panel.setPadding(dp(16),dp(8),dp(16),dp(8));
        margin(text(getString(R.string.voice_notice),13,WHITE,false),panel,0,8);
        Button voiceModels=button(getString(R.string.voice_models_title),false);margin(voiceModels,panel,0,8);
        voiceModels.setOnClickListener(v->VoiceModelsUi.show(this));
        margin(text(getString(R.string.voice_language),13,WHITE,true),panel,0,4);
        Spinner language=new Spinner(this);
        String[] languages={getString(R.string.voice_app_language),"한국어","English","简体中文","繁體中文","日本語"};
        ArrayAdapter<String> languageAdapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,languages);
        languageAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);language.setAdapter(languageAdapter);
        String savedLanguage=VoiceInteractionPolicy.language(getPreferences(MODE_PRIVATE).getString("voice_language","app"));
        language.setSelection(Math.max(0,java.util.Arrays.asList(VoiceInteractionPolicy.LANGUAGES).indexOf(savedLanguage)));
        language.setMinimumHeight(dp(48));margin(language,panel,0,6);
        margin(text(getString(R.string.voice_rate),13,WHITE,true),panel,0,4);
        Spinner rate=new Spinner(this);
        ArrayAdapter<String> rateAdapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,new String[]{"0.8×","1.0×","1.2×","1.4×"});
        rateAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);rate.setAdapter(rateAdapter);
        rate.setSelection(VoiceInteractionPolicy.rateIndex(getPreferences(MODE_PRIVATE).getInt("voice_rate",1)));
        rate.setMinimumHeight(dp(48));margin(rate,panel,0,6);
        android.widget.CheckBox review=new android.widget.CheckBox(this);review.setText(R.string.voice_review_option);
        review.setChecked(getPreferences(MODE_PRIVATE).getBoolean("voice_review",true));margin(review,panel,0,6);
        android.widget.CheckBox barge=new android.widget.CheckBox(this);
        barge.setText(R.string.voice_barge_opt_in);barge.setChecked(false);margin(barge,panel,0,6);
        ScrollView scroll=new ScrollView(this);scroll.addView(panel);
        new AlertDialog.Builder(this).setTitle(R.string.voice_options).setView(scroll)
            .setNegativeButton(R.string.cancel,null)
            .setNeutralButton(R.string.dictate,(d,w)->{
                saveVoiceOptions(language.getSelectedItemPosition(),rate.getSelectedItemPosition(),review.isChecked());
                startVoice(false);
            })
            .setPositiveButton(R.string.voice_turn,(d,w)->{
                saveVoiceOptions(language.getSelectedItemPosition(),rate.getSelectedItemPosition(),review.isChecked());
                startVoice(true,barge.isChecked());
            }).show();
    }
    private void saveVoiceOptions(int language,int rate,boolean review){
        String tag=language>=0&&language<VoiceInteractionPolicy.LANGUAGES.length?VoiceInteractionPolicy.LANGUAGES[language]:"app";
        getPreferences(MODE_PRIVATE).edit().putString("voice_language",tag).putInt("voice_rate",VoiceInteractionPolicy.rateIndex(rate)).putBoolean("voice_review",review).apply();
        voiceReviewBeforeSend=review;
    }
    private void configureVoice(){
        if(voice==null)voice=new OnHandsVoice(this);
        voice.configure(getPreferences(MODE_PRIVATE).getString("voice_language","app"),getPreferences(MODE_PRIVATE).getInt("voice_rate",1));
    }
    private void endVoiceSession(){
        voiceReviewScope="";
        if(voice!=null){if(chatBusy&&voice.continuous())stopChat();else voice.cancel();}
        refreshVoiceState();
    }
    private void sendReviewedVoiceOrChat(){
        if(voice==null||!voice.awaitingReview()){sendChat();return;}
        if(!foreground||cloudMode||guestOnly||isUiBusy()||!ownsLoadedScope()||!voiceReviewScope.equals(historyKey())){endVoiceSession();return;}
        String edited=chatInput.getText().toString().trim();
        if(!LocalChatTurns.validPrompt(edited)){toast(getString(R.string.chat_prompt_limit));return;}
        voice.reviewPending(false);voiceReviewScope="";speakNextAnswer=true;
        try{sendChat();}finally{speakNextAnswer=false;}
        if(!chatBusy&&localTransferDialog==null)voice.cancel();
    }
    private void startVoice(boolean conversational){startVoice(conversational,false);}
    private void startVoice(boolean conversational,boolean bargeOptIn){
        if(!foreground||isUiBusy()||guestOnly||cloudMode||activeTab!=0)return;
        if(conversational&&(currentModel.isEmpty()||knownModels.isEmpty())){
            toast(getString(R.string.need_model));showTab(1);return;
        }
        if(conversational&&!chatInput.getText().toString().trim().isEmpty()){toast(getString(R.string.voice_existing_draft));return;}
        configureVoice();voiceReviewScope="";
        voiceReviewBeforeSend=getPreferences(MODE_PRIVATE).getBoolean("voice_review",true);
        if(conversational){voice.beginContinuous();voice.enableBarge(bargeOptIn);}
        listenVoiceTurn(conversational);
    }
    private void listenVoiceTurn(boolean conversational){
        if(!foreground||isFinishing()||isDestroyed()||activeTab!=0||isUiBusy()||cloudMode||guestOnly){if(voice!=null)voice.cancel();return;}
        if(conversational&&!chatInput.getText().toString().trim().isEmpty()){voice.cancel();toast(getString(R.string.voice_existing_draft));return;}
        final String voiceScope=historyKey();
        voice.listen(value->{
            if(!foreground||isFinishing()||isDestroyed()||activeTab!=0||isUiBusy()||cloudMode||guestOnly||!voiceScope.equals(historyKey())||!ownsLoadedScope()){voice.cancel();return;}
            String draft=chatInput.getText().toString();
            boolean autoSend=conversational&&draft.trim().isEmpty();
            try{
                String merged=VoiceQueuePolicy.mergeDictation(autoSend?"":draft,value,LocalChatTurns.MAX_PROMPT);
                chatInput.setText(merged);chatInput.setSelection(chatInput.length());saveLocalDraft();
            }catch(IllegalArgumentException e){voice.cancel();toast(getString(R.string.chat_prompt_limit));return;}
            if(autoSend&&voiceReviewBeforeSend){voiceReviewScope=voiceScope;voice.reviewPending(true);refreshVoiceState();}
            else if(autoSend){speakNextAnswer=true;try{sendChat();}finally{speakNextAnswer=false;}if(!chatBusy&&localTransferDialog==null)voice.cancel();}
            else if(conversational){voice.cancel();toast(getString(R.string.voice_existing_draft));}
        });
    }

    private int dp(int size) { return (int)(size * getResources().getDisplayMetrics().density + 0.5f); }
    private LinearLayout column() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout row() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.HORIZONTAL); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    private LinearLayout.LayoutParams lp(int width, int height) { return new LinearLayout.LayoutParams(width < 0 ? width : dp(width), height < 0 ? height : dp(height)); }
    private int borderTone(){
        return WorkbenchVisualPolicy.palette(activeThemeDark).border;
    }
    private GradientDrawable bg(int color, int radius) {
        // Flat surfaces by default; only interactive model rows get a light outline.
        GradientDrawable g=new GradientDrawable();
        g.setColor(color);g.setCornerRadius(dp(radius));
        return g;
    }
    private TextView text(String value, int size, int color, boolean bold) {
        TextView t = new TextView(this); t.setText(value);
        t.setTextSize(size*uiTextScale); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        t.setGravity(Gravity.CENTER_VERTICAL); return t;
    }
    private EditText edit(String hint, String value, boolean multiline) {
        EditText e = new EditText(this); e.setTextColor(WHITE); e.setHintTextColor(MUTED);
        e.setTextSize(15*uiTextScale); e.setHint(hint); e.setText(value); e.setPadding(dp(12), dp(9), dp(12), dp(9));
        GradientDrawable field=bg(FIELD,14);field.setStroke(dp(1),borderTone());
        e.setBackgroundTintList(null);e.setBackground(field);e.setSingleLine(!multiline);
        if (multiline) { e.setMinLines(2); e.setMaxLines(4); }
        return e;
    }
    private Button button(String label, boolean primary) {
        Button b = new Button(this); b.setText(label); b.setAllCaps(false);
        b.setTextSize(13*uiTextScale); b.setTextColor(WHITE);
        b.setPadding(dp(11), dp(6), dp(11), dp(6)); b.setMinHeight(dp(48)); b.setMinimumHeight(dp(48));
        b.setBackgroundTintList(null);b.setStateListAnimator(null);b.setElevation(0);
        if(primary){
            b.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
            WorkbenchStyle.primaryButtonPaint(this,b,14);
        }else{
            b.setBackground(bg(FIELD,14));AdaptiveAnswerActions.feedback(b,14);
        }
        return b;
    }
    private void margin(View v, LinearLayout host, int top, int bottom) {
        LinearLayout.LayoutParams p = lp(-1, -2); p.topMargin = dp(top); p.bottomMargin = dp(bottom); host.addView(v, p);
    }
    private void rowItem(LinearLayout r, View view, int weight, int marginRight) {
        LinearLayout.LayoutParams p = weight > 0 ? new LinearLayout.LayoutParams(0, -2, weight) : lp(-2, -2);
        p.rightMargin = dp(marginRight); r.addView(view, p);
    }
    private void iconAction(Button button,OnHandGlyphs.Kind glyph){
        OnHandGlyphs.label(button,glyph,true);
    }
    private void flatNavigationButton(Button button){
        WorkbenchStyle.navigationRow(this,button);
        flatNavigationButtons.add(button);
    }
    private void settingAction(Button button,OnHandGlyphs.Kind glyph){
        flatNavigationButton(button);
        OnHandGlyphs.label(button,glyph,false);
    }
    private TextView sectionTitle(int title,OnHandGlyphs.Kind glyph){
        TextView heading=text(getString(title),16,WHITE,true);
        heading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        OnHandGlyphs.accentLabel(heading,glyph);
        if(Build.VERSION.SDK_INT>=28)heading.setAccessibilityHeading(true);
        return heading;
    }
    private LinearLayout brandSection(LinearLayout host,int title,OnHandGlyphs.Kind glyph){
        // Group by headings and spacing instead of nesting cards around every row.
        LinearLayout section=column();section.setPadding(dp(4),dp(6),dp(4),dp(6));
        margin(sectionTitle(title,glyph),section,0,6);
        margin(section,host,0,12);return section;
    }
    private void createUi() {
        flatNavigationButtons.clear();
        LinearLayout root = column(); root.setBackgroundColor(BG);
        root.setPadding(dp(12),dp(15),dp(12),dp(10));
        // Android 15+ enforces edge-to-edge. Respect real status-bar/cutout
        // insets instead of allowing the menu / chat title to be drawn under it.
        root.addOnLayoutChangeListener((v,l,t,right,b,ol,ot,or,ob)->{
            int height=(int)((b-t-v.getPaddingTop()-v.getPaddingBottom())/getResources().getDisplayMetrics().density);
            if(height!=rootHeightDp){rootHeightDp=height;updateTypingChrome();}
        });
        root.setOnApplyWindowInsetsListener((view,insets)->{
            int top=0,bottom=0,left=0,right=0,ime=0;
            boolean typing=false;
            if(Build.VERSION.SDK_INT>=30){
                android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.statusBars()|
                    WindowInsets.Type.navigationBars()|WindowInsets.Type.displayCutout());
                top=bars.top;bottom=bars.bottom;left=bars.left;right=bars.right;
                typing=insets.isVisible(WindowInsets.Type.ime());
                if(typing)ime=insets.getInsets(WindowInsets.Type.ime()).bottom;
            }else{
                top=insets.getSystemWindowInsetTop();
                bottom=insets.getSystemWindowInsetBottom();
            }
            boolean edge=Build.VERSION.SDK_INT>=35;
            int safeTop=dp(10)+(edge?top:0),safeBottom=dp(8)+(edge?Math.max(bottom,ime):0);
            int safeLeft=dp(12)+(edge?left:0),safeRight=dp(12)+(edge?right:0);
            if(view.getPaddingTop()!=safeTop||view.getPaddingBottom()!=safeBottom||
               view.getPaddingLeft()!=safeLeft||view.getPaddingRight()!=safeRight)
                view.setPadding(safeLeft,safeTop,safeRight,safeBottom);
            if(keyboardVisible!=typing){keyboardVisible=typing;updateTypingChrome();}
            return insets;
        });
        setContentView(root);
        root.post(root::requestApplyInsets);
        workspace=new LinearLayout(this);workspace.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(workspace,new LinearLayout.LayoutParams(-1,0,1f));
        LinearLayout mainPane=column();
        workspace.addView(mainPane,new LinearLayout.LayoutParams(0,-1,1f));
        dockedSidebarRequested=getPreferences(MODE_PRIVATE).getBoolean("tablet_sidebar_open",true);
        // The original phone header, status and page stack remain the main pane.
        LinearLayout header = row();
        header.setGravity(Gravity.TOP);
        Button menu = button("☰", false);
        menuButton=menu;
        menu.setContentDescription(getString(R.string.menu));
        menu.setTextSize(20);
        menu.setMinWidth(dp(48));menu.setMinimumWidth(dp(48));menu.setTooltipText(getString(R.string.menu));
        flatNavigationButton(menu);iconAction(menu,OnHandGlyphs.Kind.MENU);rowItem(header, menu, 0, 9);
        menu.setOnClickListener(v -> toggleNavigation());
        LinearLayout branding = column();
        branding.setGravity(Gravity.TOP);
        topPageTitle = text(getString(R.string.app_name), 20, WHITE, true);
        topPageTitle.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        topPageTitle.setLetterSpacing(0.005f);
        topPageTitle.setSingleLine(true);topPageTitle.setEllipsize(TextUtils.TruncateAt.END);
        topPageTitle.setIncludeFontPadding(false);
        topPageTitle.setGravity(Gravity.BOTTOM|Gravity.START);
        topPageTitle.setPadding(0,dp(WorkspaceLayoutPolicy.HEADER_TITLE_TOP_DP),0,0);
        topPageTitle.setMinHeight(dp(WorkspaceLayoutPolicy.HEADER_TITLE_MIN_DP));topPageTitle.setFocusable(true);
        topPageTitle.setContentDescription(getString(R.string.app_name)+" · "+getString(R.string.header_home));
        topPageTitle.setTooltipText(getString(R.string.header_home));
        topPageTitle.setOnClickListener(v->openHomeFromHeader());
        AdaptiveAnswerActions.feedback(topPageTitle,8);
        branding.addView(topPageTitle,lp(-1,-2));
        topPageSubtitle=text(getString(R.string.coop_select_model),12,MUTED,false);
        topPageSubtitle.setSingleLine(true);topPageSubtitle.setEllipsize(TextUtils.TruncateAt.END);
        topPageSubtitle.setIncludeFontPadding(false);
        topPageSubtitle.setGravity(Gravity.TOP|Gravity.START);
        topPageSubtitle.setPadding(0,dp(WorkspaceLayoutPolicy.HEADER_MODEL_GAP_DP),0,0);
        topPageSubtitle.setMinHeight(dp(WorkspaceLayoutPolicy.HEADER_MODEL_MIN_DP));topPageSubtitle.setFocusable(true);
        topPageSubtitle.setOnClickListener(v->openHeaderModelPicker());
        AdaptiveAnswerActions.feedback(topPageSubtitle,8);
        branding.addView(topPageSubtitle,lp(-1,-2));
        rowItem(header, branding, 1, 5);
        cloudShortcut=button(getString(R.string.header_cloud),false);
        cloudShortcut.setTextSize(11*uiTextScale);
        cloudShortcut.setContentDescription(getString(R.string.cloud));cloudShortcut.setTooltipText(getString(R.string.cloud));
        flatNavigationButton(cloudShortcut);paintHeaderCloud(true);
        rowItem(header,cloudShortcut,0,4);
        cloudShortcut.setOnClickListener(v->{
            if(isUiBusy()){toast(getString(R.string.busy));return;}
            if(cloudMode)returnToLocal();else openCloud();
        });
        Button fresh = button(getString(R.string.new_chat), false);
        newChatShortcut=fresh;fresh.setContentDescription(getString(R.string.new_chat));fresh.setTooltipText(getString(R.string.new_chat));
        flatNavigationButton(fresh);iconAction(fresh,OnHandGlyphs.Kind.NEW_CHAT);
        rowItem(header, fresh, 0, 0);
        fresh.setOnClickListener(v -> newChat());
        header.setMinimumHeight(dp(48));
        header.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(r-l!=or-ol)fitHeaderCloudLabel(header);
        });
        mainPane.addView(header, lp(-1, -2));
        header.post(()->fitHeaderCloudLabel(header));
        miniStatus = text("● "+getString(R.string.engine_check), 11, MUTED, false);
        margin(miniStatus, mainPane, 2, 6);
        performanceHudView=text(getString(R.string.hud_wait),11,MUTED,false);
        performanceHudView.setPadding(dp(12),dp(9),dp(12),dp(9));
        performanceHudView.setMaxLines(4);
        performanceHudView.setTextSize(11*uiTextScale);
        performanceHudView.setBackground(bg(FIELD,11));
        margin(performanceHudView,mainPane,0,5);
        performanceHudView.setVisibility(showHud?View.VISIBLE:View.GONE);
        performanceHudView.setOnClickListener(v->{
            PerformanceHud.Sample sample=lastHud;
            String status=sample==null?getString(R.string.hud_check):sample.detail(this);
            if(deviceProfile!=null)status=deviceProfile.description(this)+"\n\n"+status;
            if(computeReport!=null)status+="\n\n"+computeReport.description(this);
            if("host".equals(CoopSession.get(this).role()))
                status+="\n"+getString(R.string.node_count_hud,CoopSession.get(this).readyNodes().size());
            new AlertDialog.Builder(this).setTitle(getString(R.string.hud_title))
                .setMessage(status).setPositiveButton(getString(R.string.close),null).show();
        });
        pages = new FrameLayout(this);
        mainPane.addView(pages,new LinearLayout.LayoutParams(-1,0,1f));
        createChatPage(); createModelPage(); createServerPage(); createDiagnosticsPage();
        pages.addView(chatPage); pages.addView(modelPage);
        pages.addView(serverPage); pages.addView(diagnosticPage);
        // Measure the actual usable window, including multi-window and landscape cutouts.
        // Reflow the shared navigation and reading column without rebuilding the pages.
        workspace.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(r-l!=or-ol)applyWorkspaceLayout();
        });
        workspace.post(this::applyWorkspaceLayout);
        updateTypingChrome();
    }

    /** Keep the Cloud glyph on the title line; retain its label whenever the measured title fits. */
    private void paintHeaderCloud(boolean labeled){
        if(cloudShortcut==null)return;
        cloudShortcut.setText(labeled?getString(R.string.header_cloud):"");
        cloudShortcut.setSingleLine(true);cloudShortcut.setIncludeFontPadding(false);
        cloudShortcut.setGravity(Gravity.CENTER);
        OnHandGlyphs.label(cloudShortcut,OnHandGlyphs.Kind.CLOUD,!labeled);
        if(labeled){
            cloudShortcut.setPaddingRelative(dp(5),0,dp(5),0);
            cloudShortcut.setCompoundDrawablePadding(dp(4));
        }
        cloudShortcut.setMinimumWidth(dp(48));cloudShortcut.setMinWidth(dp(48));
        cloudShortcut.setMinimumHeight(dp(48));cloudShortcut.setMinHeight(dp(48));
    }
    private void fitHeaderCloudLabel(LinearLayout header){
        if(header.getWidth()<=0||cloudShortcut==null||topPageTitle==null)return;
        int title=(int)Math.ceil(topPageTitle.getPaint().measureText(getString(R.string.app_name)));
        int cloud=(int)Math.ceil(cloudShortcut.getPaint().measureText(getString(R.string.header_cloud)));
        boolean labeled=WorkspaceLayoutPolicy.headerCloudLabelFits(header.getWidth(),title,cloud,dp(48),dp(9)+dp(5)+dp(4),dp(20)+dp(4)+2*dp(5));
        if(labeled!=(cloudShortcut.length()>0))paintHeaderCloud(labeled);
    }
    private int workspaceChoiceLabel(){
        return WorkspaceLayoutPolicy.PHONE.equals(workspaceMode)?R.string.workspace_phone:
            WorkspaceLayoutPolicy.TABLET.equals(workspaceMode)?R.string.workspace_tablet:R.string.workspace_auto;
    }
    private void refreshWorkspaceModeLabel(){
        if(workspaceModeButton==null)return;
        int width=workspace==null?0:(int)(workspace.getWidth()/getResources().getDisplayMetrics().density);
        WorkbenchStyle.settingValue(workspaceModeButton,getString(R.string.workspace_mode),getString(workspaceChoiceLabel())+
            " · "+getString(WorkspaceLayoutPolicy.tabletPresentation(workspaceMode,width)?R.string.workspace_wide:R.string.workspace_compact));
    }
    /** Only app-authored settings selections; platform and ad dialogs remain unchanged. */
    private void showCompactSettingsDialog(AlertDialog.Builder builder){
        AlertDialog dialog=builder.show();
        WorkbenchWindow.fitCompact(this,dialog);
    }
    private void chooseWorkspaceMode(){
        final String[] modes={WorkspaceLayoutPolicy.AUTO,WorkspaceLayoutPolicy.PHONE,WorkspaceLayoutPolicy.TABLET};
        int selected=Math.max(0,java.util.Arrays.asList(modes).indexOf(workspaceMode));
        String[] labels=new String[]{getString(R.string.workspace_auto),getString(R.string.workspace_phone),getString(R.string.workspace_tablet)};
        showCompactSettingsDialog(new AlertDialog.Builder(this).setTitle(R.string.workspace_mode)
            .setSingleChoiceItems(WorkbenchStyle.choiceRows(this,labels,selected),selected,(dialog,index)->{
                dialog.dismiss();
                workspaceMode=modes[index];
                getPreferences(MODE_PRIVATE).edit().putString("workspace_mode",workspaceMode).apply();
                applyWorkspaceLayout();
            }).setNegativeButton(R.string.cancel,null));
    }
    private int workspaceWidthDp(){
        if(workspace==null)return 0;
        float density=getResources().getDisplayMetrics().density;
        return !Float.isFinite(density)||density<=0?0:(int)(workspace.getWidth()/density);
    }
    private int availableRailDp(){
        float scale=uiTextScale*Math.max(1f,getResources().getConfiguration().fontScale);
        return WorkspaceLayoutPolicy.railWidthDp(workspaceMode,workspaceWidthDp(),scale);
    }
    int workspaceReadingColumnDp(int contentDp){
        int window=workspaceWidthDp();
        return WorkspaceLayoutPolicy.readingColumnDp(workspaceMode,window>0?window:contentDp,contentDp);
    }
    private void toggleNavigation(){
        if(availableRailDp()==0){showNavigationDrawer();return;}
        setDockedSidebarRequested(dockedSidebar==null);
    }
    private void setDockedSidebarRequested(boolean open){
        dockedSidebarRequested=open;
        getPreferences(MODE_PRIVATE).edit().putBoolean("tablet_sidebar_open",open).apply();
        applyWorkspaceLayout();
    }
    private void scheduleDockedHistoryRefresh(){
        if(dockedChatList==null)return;
        ui.removeCallbacks(dockedHistoryRefresh);ui.post(dockedHistoryRefresh);
    }
    private void updateDockedDestinations(){
        if(dockedDestinations==null)return;
        for(int i=0;i<dockedDestinations.length;i++){
            paintDrawerDestination(dockedDestinations[i],WorkspaceChromePolicy.selectedDestination(activeTab,i+1));
        }
    }
    private void removeDockedSidebar(){
        if(dockedSidebar==null)return;
        getPreferences(MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(dockedHistoryListener);
        ui.removeCallbacks(dockedHistoryRefresh);chatSearchSerial++;
        if(chatSearchTask!=null){chatSearchTask.cancel(true);chatSearchTask=null;}
        if(dockedChatSearch!=null&&dockedChatSearch.hasFocus()){
            ((InputMethodManager)getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(dockedChatSearch.getWindowToken(),0);
            dockedChatSearch.clearFocus();
        }
        workspace.removeView(dockedSidebar);workspace.removeView(dockedDivider);
        dockedSidebar=null;dockedDivider=null;dockedChatList=null;dockedChatSearch=null;dockedDestinations=null;
    }
    private void applyWorkspaceLayout(){
        if(workspace==null||isFinishing()||isDestroyed())return;
        if(menuButton!=null)menuButton.setVisibility(View.VISIBLE);
        int rail=availableRailDp();
        if(rail>0&&dockedSidebarRequested){
            if(navigationDrawer!=null&&navigationDrawer.isShowing())navigationDrawer.dismiss();
            if(dockedSidebar==null){
                dockedSidebar=buildNavigationSidebar(null);
                dockedDivider=new View(this);dockedDivider.setBackgroundColor(FIELD);
                LinearLayout.LayoutParams divider=new LinearLayout.LayoutParams(dp(1),-1);divider.setMarginEnd(dp(WorkspaceLayoutPolicy.GAP_DP-1));
                workspace.addView(dockedSidebar,0,new LinearLayout.LayoutParams(dp(rail),-1));
                workspace.addView(dockedDivider,1,divider);
                getPreferences(MODE_PRIVATE).registerOnSharedPreferenceChangeListener(dockedHistoryListener);
            }else if(dockedSidebar.getLayoutParams().width!=dp(rail)){
                dockedSidebar.setLayoutParams(new LinearLayout.LayoutParams(dp(rail),-1));
            }
            updateDockedDestinations();
        }else removeDockedSidebar();
        if(menuButton!=null){menuButton.setSelected(dockedSidebar!=null);menuButton.setContentDescription(getString(dockedSidebar==null?R.string.menu:R.string.drawer_close));}
        refreshWorkspaceModeLabel();
        if(localChatContent!=null)localChatContent.post(this::applyChatReadingWidth);
        if(cloudPanel!=null)cloudPanel.post(cloudPanel::applyResponsiveLayout);
    }
    private void applyChatReadingWidth(){
        if(localChatContent==null||isFinishing()||isDestroyed())return;
        int width=localChatContent.getWidth();
        if(width<=0)return;
        float density=getResources().getDisplayMetrics().density;
        if(!Float.isFinite(density)||density<=0)return;
        int side=WorkspaceChromePolicy.centeredInsetPx(width,dp(workspaceReadingColumnDp((int)(width/density))),0);
        if(localChatContent.getPaddingLeft()!=side||localChatContent.getPaddingRight()!=side)
            localChatContent.setPadding(side,0,side,0);
        applyChatLayout();refreshBubbleWidths();
    }
    private void updateTypingChrome(){
        float scale=uiTextScale*Math.max(1f,getResources().getConfiguration().fontScale);
        compactChatHeight=activeTab==0&&ChatWorkspacePolicy.compactHeight(rootHeightDp,keyboardVisible,scale);
        if(performanceHudView!=null){
            performanceHudView.setVisibility(showHud&&!compactChatHeight?View.VISIBLE:View.GONE);
            performanceHudView.setMaxLines(activeTab==0?2:4);
        }
        if(miniStatus!=null)miniStatus.setVisibility(compactChatHeight?View.GONE:View.VISIBLE);
        if(activeEngineLabel!=null)activeEngineLabel.setVisibility(!compactChatHeight&&chatBusy?View.VISIBLE:View.GONE);
        if(chatInput!=null)chatInput.setMaxLines(compactChatHeight?3:5);
        refreshStarterVisibility();updateDraftBudget();
    }
    private void applyChatLayout(){
        if(localChatContent==null||chatComposer==null||composerActionScroll==null||composerActions==null||chatInput==null||isFinishing()||isDestroyed())return;
        int usable=localChatContent.getWidth()-localChatContent.getPaddingLeft()-localChatContent.getPaddingRight();
        if(usable<=0)return;
        float scale=uiTextScale*Math.max(1f,getResources().getConfiguration().fontScale);
        int width=(int)(usable/getResources().getDisplayMetrics().density);
        boolean stacked=WorkspaceLayoutPolicy.stackedComposer(Math.max(0,width-16),scale);
        if(composerStacked==null||composerStacked!=stacked){
            composerStacked=stacked;
            chatComposer.setOrientation(stacked?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams inputParams=stacked?lp(-1,-2):new LinearLayout.LayoutParams(0,-2,1f);
            if(stacked)inputParams.bottomMargin=dp(4);else inputParams.rightMargin=dp(6);
            chatInput.setLayoutParams(inputParams);
            composerActionScroll.setLayoutParams(lp(stacked?-1:-2,-2));
        }
        if(starterPanel!=null&&starterPanel.getParent()!=null){int columns=ChatWorkspacePolicy.starterColumns(width,scale);if(columns!=starterColumns)populateStarterCards(columns);}
    }
    private int chatBubbleMaxWidth(){
        int width=messageScroll==null?0:messageScroll.getWidth();
        if(width<=0){
            int available=localChatContent==null?0:localChatContent.getWidth();
            if(available<=0&&workspace!=null)available=workspace.getWidth();
            if(available<=0)available=getResources().getDisplayMetrics().widthPixels;
            width=dp(workspaceReadingColumnDp((int)(available/getResources().getDisplayMetrics().density)));
        }
        int padding=messages==null?dp(8):messages.getPaddingLeft()+messages.getPaddingRight();
        return WorkspaceChromePolicy.bubbleWidthPx(width,padding,dp(640),dp(80));
    }
    private void refreshBubbleWidths(){
        if(messages==null)return;
        for(int i=0;i<messages.getChildCount();i++){
            View child=messages.getChildAt(i);
            if(child instanceof LinearLayout){
                LinearLayout wrapper=(LinearLayout)child;
                if((wrapper.getGravity()&Gravity.HORIZONTAL_GRAVITY_MASK)==Gravity.RIGHT&&wrapper.getChildCount()>0&&wrapper.getChildAt(0) instanceof TextView)
                    ((TextView)wrapper.getChildAt(0)).setMaxWidth(chatBubbleMaxWidth());
            }
        }
    }

    private void styleLocalComposer(){
        if(chatComposer==null||chatInput==null)return;
        WorkbenchStyle.composerSurface(this,chatComposer,chatInput.hasFocus());
        WorkbenchStyle.composerInput(this,chatInput);
        for(Button action:new Button[]{attachFileButton,chatActionsButton,voiceButton})
            if(action!=null)WorkbenchStyle.composerAction(this,action,false);
        for(Button action:new Button[]{sendButton,stopChatButton})
            if(action!=null)WorkbenchStyle.composerAction(this,action,true);
        if(latestButton!=null)WorkbenchStyle.quickAction(this,latestButton);
    }
    private void createChatPage() {
        chatPage = column();
        createChatModes();
        localChatContent=column();
        chatPage.addView(localChatContent,new LinearLayout.LayoutParams(-1,0,1));
        localChatContent.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(r-l==or-ol)return;
            applyChatReadingWidth();
        });
        activeEngineLabel = text(getString(R.string.engine_idle), 11, MUTED, false);
        activeEngineLabel.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        activeEngineLabel.setOnClickListener(v->{if(!isUiBusy())showComputeChoiceDialog();});
        activeEngineLabel.setFocusable(true);
        activeEngineLabel.setVisibility(View.GONE);margin(activeEngineLabel,localChatContent,0,3);
        messageScroll = new ScrollView(this); messageScroll.setFillViewport(true);
        messageScroll.setBackgroundColor(BG);messageScroll.setVerticalScrollBarEnabled(false);
        messages = column(); messages.setPadding(dp(4), dp(10), dp(4), dp(12));
        messageScroll.addView(messages);
        messageScroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(r-l!=or-ol)refreshBubbleWidths();
        });
        FrameLayout viewport=new FrameLayout(this);viewport.addView(messageScroll,new FrameLayout.LayoutParams(-1,-1));
        latestButton=button("↓",false);latestButton.setTextSize(20);latestButton.setMinimumWidth(dp(48));latestButton.setMinWidth(dp(48));
        latestButton.setContentDescription(getString(R.string.workspace_latest));latestButton.setTooltipText(getString(R.string.workspace_latest));
        iconAction(latestButton,OnHandGlyphs.Kind.DOWN);
        latestButton.setVisibility(View.GONE);latestButton.setOnClickListener(v->scrollBottom());
        FrameLayout.LayoutParams jump=new FrameLayout.LayoutParams(dp(48),dp(48),Gravity.BOTTOM|Gravity.END);
        jump.bottomMargin=dp(8);jump.rightMargin=dp(6);viewport.addView(latestButton,jump);
        messageScroll.setOnScrollChangeListener((v,x,y,oldX,oldY)->{
            if(!programmaticScroll&&y!=oldY){followWanted=followsLatest();if(!followWanted)scrollRevision++;}
            refreshLatestButton();
        });
        messages.addOnLayoutChangeListener((v,l,t,right,b,ol,ot,or,ob)->{
            if(b-t!=ob-ot&&followWanted&&!isHomeConversation())scrollBottom();else refreshLatestButton();
        });
        LinearLayout.LayoutParams scrollParam = new LinearLayout.LayoutParams(-1, 0, 1);
        localChatContent.addView(viewport, scrollParam);
        LinearLayout composer = row();chatComposer=composer;
        WorkbenchStyle.composerSurface(this,composer,false);
        chatInput = edit(getString(R.string.message_hint), "", true);
        chatInput.setMinLines(1); chatInput.setMaxLines(5);chatInput.setMinimumHeight(dp(48));
        rowItem(composer, chatInput, 1, 5);
        composerActions=row();composerActions.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        // Four 48dp icon actions stay beside the draft. Very narrow multi-window layouts may scroll rather than clip targets.
        composerActionScroll=new android.widget.HorizontalScrollView(this);
        composerActionScroll.setFillViewport(true);
        composerActionScroll.addView(composerActions,new FrameLayout.LayoutParams(-2,-2));
        composer.addView(composerActionScroll,lp(-2,-2));
        attachFileButton=button("+",false);
        attachFileButton.setTextSize(19);attachFileButton.setContentDescription(getString(R.string.attachment_pick));attachFileButton.setTooltipText(getString(R.string.attachment_pick));
        attachFileButton.setMinWidth(dp(48));attachFileButton.setMinimumWidth(dp(48));
        attachFileButton.setOnClickListener(v->pickChatAttachment());rowItem(composerActions,attachFileButton,0,4);
        chatActionsButton=button("⋯",false);
        chatActionsButton.setTextSize(21);chatActionsButton.setMinimumWidth(dp(48));chatActionsButton.setMinWidth(dp(48));
        chatActionsButton.setContentDescription(getString(R.string.chat_actions));chatActionsButton.setTooltipText(getString(R.string.chat_actions));
        iconAction(chatActionsButton,OnHandGlyphs.Kind.MORE);
        chatActionsButton.setOnClickListener(v->showChatActions());
        rowItem(composerActions,chatActionsButton,0,4);
        voiceButton=button("🎙",false);
        voiceButton.setContentDescription(getString(R.string.voice));
        voiceButton.setMinWidth(dp(44));voiceButton.setMinimumWidth(dp(44));
        voiceButton.setTooltipText(getString(R.string.voice));rowItem(composerActions,voiceButton,0,4);
        voiceButton.setOnClickListener(v->openVoice());
        voiceButton.setOnLongClickListener(v->{if(voice!=null){if(chatBusy&&voice.continuous())stopChat();else voice.cancel();}return true;});
        sendButton = button("↑", true);
        sendButton.setContentDescription(getString(R.string.send));
        sendButton.setTextSize(19);
        sendButton.setTooltipText(getString(R.string.send));rowItem(composerActions, sendButton, 0, 0);
        stopChatButton = button("■", false);
        stopChatButton.setContentDescription(getString(R.string.stop));
        stopChatButton.setTooltipText(getString(R.string.stop));rowItem(composerActions, stopChatButton, 0, 0);
        iconAction(attachFileButton,OnHandGlyphs.Kind.ATTACH);iconAction(voiceButton,OnHandGlyphs.Kind.MIC);
        iconAction(sendButton,OnHandGlyphs.Kind.SEND);iconAction(stopChatButton,OnHandGlyphs.Kind.STOP);
        styleLocalComposer();
        chatInput.setOnFocusChangeListener((v,focused)->WorkbenchStyle.composerSurface(this,chatComposer,focused));
        voicePanel=column();voicePanel.setPadding(dp(10),dp(6),dp(10),dp(6));voicePanel.setBackground(bg(FIELD,12));
        voiceStateView=text("",12,WHITE,true);
        voiceStateView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);voiceStateView.setSaveEnabled(false);
        margin(voiceStateView,voicePanel,0,2);
        voicePartialView=text("",12,MUTED,false);voicePartialView.setMaxLines(2);voicePartialView.setEllipsize(TextUtils.TruncateAt.END);
        voicePartialView.setSaveEnabled(false);voicePartialView.setVisibility(View.GONE);margin(voicePartialView,voicePanel,0,2);
        voiceControls=new AdaptiveAnswerActions(this);
        voiceFinishButton=button(getString(R.string.voice_finish_speaking),true);
        voiceFinishButton.setOnClickListener(v->{if(voice!=null&&foreground&&!chatBusy){voice.finishListening();refreshVoiceState();}});
        voiceFinishButton.setVisibility(View.GONE);
        voicePauseButton=button(getString(R.string.voice_pause_playback),false);voicePauseButton.setOnClickListener(v->{if(voice!=null){voice.togglePlaybackPause();refreshVoiceState();}});
        voiceEndButton=button(getString(R.string.voice_end_session),false);voiceEndButton.setOnClickListener(v->endVoiceSession());
        rowItem(voiceControls,voiceFinishButton,0,0);rowItem(voiceControls,voicePauseButton,0,0);rowItem(voiceControls,voiceEndButton,0,0);voicePanel.addView(voiceControls,lp(-1,-2));
        voicePanel.setVisibility(View.GONE);margin(voicePanel,localChatContent,4,0);
        starterPanel=column();starterPanel.setVisibility(View.GONE);
        margin(starterPanel,localChatContent,0,0);
        margin(composer, localChatContent, 4, 2);
        draftBudgetView=text("",11,MUTED,false);draftBudgetView.setVisibility(View.GONE);draftBudgetView.setGravity(Gravity.END);
        margin(draftBudgetView,localChatContent,0,2);
        attachmentStatusView=text("",13,DANGER,false);
        attachmentStatusView.setVisibility(View.GONE);
        attachmentStatusView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        attachmentStatusView.setSaveEnabled(false);
        margin(attachmentStatusView,localChatContent,0,4);
        chatInput.addTextChangedListener(new TextWatcher(){
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count){updateDraftBudget();}
            @Override public void afterTextChanged(Editable e){}
        });
        stopChatButton.setEnabled(false);stopChatButton.setVisibility(View.GONE);
        sendButton.setMinWidth(dp(48));sendButton.setMinimumWidth(dp(48));
        stopChatButton.setMinWidth(dp(48));stopChatButton.setMinimumWidth(dp(48));
        voiceButton.setMinWidth(dp(48));voiceButton.setMinimumWidth(dp(48));
        sendButton.setOnClickListener(v -> sendReviewedVoiceOrChat());
        stopChatButton.setOnClickListener(v -> stopChat());
        margin(text(getString(R.string.disclaimer),
            10, MUTED, false), localChatContent, 0, 0);
        localChatContent.post(this::applyChatLayout);updateDraftBudget();refreshDeepMode();
    }
    private boolean deepAuthorized(){return ads!=null&&ads.deepAuthorized();}
    private void createChatModes(){
        chatModeBar=row();
        normalModeButton=button(getString(R.string.chat_mode_normal),true);
        deepModeButton=button(getString(R.string.chat_mode_deep),false);
        rowItem(chatModeBar,normalModeButton,1,4);rowItem(chatModeBar,deepModeButton,1,0);
        margin(chatModeBar,chatPage,0,4);
        normalModeButton.setOnClickListener(v->selectChatMode(false));
        deepModeButton.setOnClickListener(v->selectChatMode(true));
        deepChatContent=new ScrollView(this);deepChatContent.setFillViewport(true);deepChatContent.setVisibility(View.GONE);
        LinearLayout panel=column();panel.setPadding(dp(12),dp(12),dp(12),dp(12));
        TextView heading=text(getString(R.string.chat_mode_deep),23,WHITE,true);
        if(Build.VERSION.SDK_INT>=28)heading.setAccessibilityHeading(true);
        margin(heading,panel,0,8);
        deepRemainingView=text("",15,WHITE,true);
        margin(deepRemainingView,panel,0,8);
        margin(text(getString(R.string.deep_chat_intro),14,MUTED,false),panel,0,8);
        margin(text(getString(R.string.deep_zip_notice),12,MUTED,false),panel,0,12);
        deepWatchButton=button(getString(R.string.deep_reward_watch),true);
        deepWatchButton.setOnClickListener(v->chooseDeepReward());
        margin(deepWatchButton,panel,0,8);
        deepAnalyzeButton=button(getString(R.string.deep_chat_open),true);
        deepAnalyzeButton.setOnClickListener(v->chooseDocumentBatch(loadedHistoryScope));
        margin(deepAnalyzeButton,panel,0,8);
        deepSavedButton=button(getString(R.string.deep_session_open),false);
        deepSavedButton.setOnClickListener(v->openSavedDocumentBatch(loadedHistoryScope));
        margin(deepSavedButton,panel,0,8);
        deepChatContent.addView(panel,new ScrollView.LayoutParams(-1,-2));
        chatPage.addView(deepChatContent,new LinearLayout.LayoutParams(-1,0,1));
    }
    private void selectChatMode(boolean advanced){
        if(guestOnly||cloudMode||activeTab!=0||!foreground||isUiBusy())return;
        if(voice!=null)voice.cancel();
        closeWorkbench();deepMode=advanced;
        if(chatInput!=null){
            ((InputMethodManager)getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(chatInput.getWindowToken(),0);
            chatInput.clearFocus();
        }
        refreshDeepMode();
    }
    private void paintChatMode(Button view,boolean selected){
        if(view==null||view.isSelected()==selected&&view.getTag()!=null)return;
        view.setTag(Boolean.TRUE);view.setSelected(selected);
        if(selected){view.setTypeface(Typeface.DEFAULT,Typeface.BOLD);WorkbenchStyle.primaryButtonPaint(this,view,14);}
        else{view.setTypeface(Typeface.DEFAULT,Typeface.NORMAL);view.setTextColor(WHITE);view.setBackground(bg(FIELD,14));AdaptiveAnswerActions.feedback(view,14);}
    }
    private void refreshDeepMode(){
        if(chatModeBar==null||localChatContent==null||deepChatContent==null)return;
        boolean busy=isUiBusy(),visible=!cloudMode&&!guestOnly;
        chatModeBar.setVisibility(visible?View.VISIBLE:View.GONE);
        localChatContent.setVisibility(visible&&!deepMode?View.VISIBLE:View.GONE);
        deepChatContent.setVisibility(visible&&deepMode?View.VISIBLE:View.GONE);
        paintChatMode(normalModeButton,!deepMode);paintChatMode(deepModeButton,deepMode);
        normalModeButton.setEnabled(!busy);deepModeButton.setEnabled(!busy);
        long remaining=ads==null?0:ads.deepRemaining();
        long seconds=(remaining==Long.MAX_VALUE?0:(remaining+999)/1000);
        String label=remaining==Long.MAX_VALUE?getString(R.string.deep_unlimited):
                remaining==0?getString(R.string.deep_locked):getString(R.string.deep_remaining,seconds/60,seconds%60);
        if(!label.contentEquals(deepRemainingView.getText()))deepRemainingView.setText(label);
        deepWatchButton.setVisibility(remaining==Long.MAX_VALUE?View.GONE:View.VISIBLE);
        boolean loading=ads!=null&&ads.rewardLoading();
        int rewardLabel=loading?R.string.cancel:remaining>0?R.string.deep_reward_renew:R.string.deep_reward_watch;
        String watch=getString(rewardLabel);
        if(!watch.contentEquals(deepWatchButton.getText()))deepWatchButton.setText(watch);
        deepWatchButton.setEnabled(loading||!busy&&ads!=null&&ads.isEnabled());
        if(remaining==0&&!loading&&(ads==null||!ads.isEnabled()))
            deepRemainingView.setText(R.string.deep_reward_unavailable);
        deepAnalyzeButton.setEnabled(!busy&&remaining>0);
        deepSavedButton.setEnabled(!busy);
        if(documentBatch!=null)documentBatch.refreshReward();
    }
    long workspaceRewardRemaining(){return ads==null?0:ads.deepRemaining();}
    boolean workspaceRewardAvailable(){return ads!=null&&ads.workspaceRewardReady()&&rewardScopeEligible();}
    /** Invoked only from the workspace's separate explicit confirmation. */
    void requestBatchReward(DocumentBatchUi batch){
        if(batch==null||batch!=documentBatch||!workspaceRewardAvailable()||workspaceRewardRemaining()==Long.MAX_VALUE||
                !batch.beginReward()){
            toast(getString(R.string.deep_reward_unavailable));return;
        }
        if(voice!=null)voice.cancel();
        ads.requestDeepReward(()->documentBatch==batch&&rewardScopeEligible()&&batch.rewardRequestValid(),outcome->{
            if(documentBatch==batch)batch.finishReward(outcome);
            refreshDeepMode();
        });
        refreshDeepMode();
    }
    private boolean rewardScopeEligible(){
        return foreground&&!isFinishing()&&!isDestroyed()&&!guestOnly&&!cloudMode&&deepMode&&activeTab==0
                &&!isUiWorkBusy(false)&&(billing==null||!billing.busy());
    }
    private void chooseDeepReward(){
        if(ads!=null&&ads.rewardLoading()){ads.cancelRewardLoad();refreshDeepMode();return;}
        if(!rewardScopeEligible()||ads==null||ads.rewardBusy())return;
        if(ads.deepRemaining()==Long.MAX_VALUE)return;
        if(currentModel.isEmpty()||!knownModels.contains(currentModel)){toast(getString(R.string.need_model));showTab(1);return;}
        AlertDialog d=new AlertDialog.Builder(this).setTitle(R.string.deep_reward_watch).setMessage(R.string.deep_reward_notice)
                .setNegativeButton(R.string.cancel,null)
                .setPositiveButton(R.string.deep_reward_watch,(x,w)->{
                    if(!rewardScopeEligible()||ads.rewardBusy())return;
                    if(voice!=null)voice.cancel();
                    ads.requestDeepReward(this::rewardScopeEligible,result->{
                        refreshDeepMode();
                        if(foreground&&!isFinishing()&&!isDestroyed())toast(getString(result==AdSupport.RewardOutcome.EARNED?
                                R.string.deep_reward_earned:result==AdSupport.RewardOutcome.CLOSED?
                                R.string.deep_reward_closed:R.string.deep_reward_unavailable));
                    });
                    refreshDeepMode();
                }).show();
        WorkbenchWindow.fitCompact(this,d);
    }

    private boolean workbenchOpen(){return workbenchDialog!=null&&workbenchDialog.isShowing();}
    private void closeWorkbench(){
        AlertDialog d=workbenchDialog;workbenchDialog=null;
        if(d!=null)d.dismiss();
    }
    private void showChatActions(){
        if(workbenchOpen())return;
        if(guestOnly||cloudMode||isUiBusy()||!foreground||activeTab!=0){toast(getString(R.string.busy));return;}
        LinearLayout body=column();body.setPadding(dp(16),dp(8),dp(16),dp(16));
        ScrollView scroll=new ScrollView(this);scroll.setSaveEnabled(false);scroll.addView(body);
        margin(text(getString(R.string.workbench_intro),13,MUTED,false),body,0,12);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(R.string.workbench_title).setView(scroll)
            .setNegativeButton(R.string.close,null).create();
        Runnable[] actions={this::openProjectWorkspace,this::openKnowledgeWorkspace,this::openLocalAutomation,
            this::openCloud,this::chooseChatExport,this::showComputeChoiceDialog,
            ()->fillStarter(getString(R.string.example_plan)),()->fillStarter(getString(R.string.example_code))};
        int[] titles={R.string.project_workspace,R.string.knowledge_workspace,R.string.auto_title,
            R.string.api_manager_title,R.string.chat_export,R.string.compute_select,
            R.string.workspace_starter_plan,R.string.workspace_starter_code};
        int[] details={R.string.workbench_project_detail,R.string.workbench_knowledge_detail,R.string.workbench_automation_detail,
            R.string.workbench_api_detail,R.string.workbench_export_detail,R.string.workbench_compute_detail,
            R.string.example_plan,R.string.example_code};
        OnHandGlyphs.Kind[] glyphs={OnHandGlyphs.Kind.PROJECT,OnHandGlyphs.Kind.KNOWLEDGE,OnHandGlyphs.Kind.FLOW,
            OnHandGlyphs.Kind.CLOUD,OnHandGlyphs.Kind.EXPORT,OnHandGlyphs.Kind.CHIP,
            OnHandGlyphs.Kind.PLAN,OnHandGlyphs.Kind.CODE};
        int[] groups={R.string.workbench_work_group,R.string.workbench_chat_group,R.string.brand_quick_actions};
        for(int g=0;g<groups.length;g++){
            TextView section=text(getString(groups[g]),16,WHITE,true);
            if(Build.VERSION.SDK_INT>=28)section.setAccessibilityHeading(true);
            margin(section,body,g==0?0:12,6);
            WorkbenchGrid tiles=new WorkbenchGrid(this,uiTextScale);
            for(int i=g*3;i<Math.min(g*3+3,titles.length);i++){
                final int index=i;
                tiles.addView(workbenchCard(getString(titles[i]),getString(details[i]),glyphs[i],()->{
                    if(workbenchDialog!=dialog||!dialog.isShowing()||isFinishing()||isDestroyed()||!foreground||activeTab!=0||isUiBusy()||guestOnly||cloudMode)return;
                    closeWorkbench();actions[index].run();
                }));
            }
            body.addView(tiles,lp(-1,-2));
        }
        workbenchDialog=dialog;
        dialog.setOnDismissListener(d->{if(workbenchDialog==dialog)workbenchDialog=null;});
        try{dialog.show();WorkbenchWindow.fit(this,dialog);}
        catch(RuntimeException e){closeWorkbench();toast(getString(R.string.busy));}
    }
    private View workbenchCard(String title,String detail,OnHandGlyphs.Kind glyph,Runnable action){
        // Flat list-style tools with a leading glyph; keep explanatory text visible.
        LinearLayout card=row();card.setPadding(dp(10),dp(8),dp(10),dp(8));card.setMinimumHeight(dp(56));
        card.setBackground(bg(CARD,12));card.setClickable(true);card.setFocusable(true);AdaptiveAnswerActions.feedback(card,12);
        TextView heading=text(title,15,WHITE,true),caption=text(detail,12,MUTED,false);
        LinearLayout labels=column();rowItem(card,OnHandGlyphs.tile(this,glyph),0,10);rowItem(card,labels,1,0);
        heading.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        caption.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        margin(heading,labels,0,0);margin(caption,labels,3,0);
        card.setContentDescription(title+" · "+detail);
        card.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            @Override public void onInitializeAccessibilityNodeInfo(View host,android.view.accessibility.AccessibilityNodeInfo info){
                super.onInitializeAccessibilityNodeInfo(host,info);info.setClassName(Button.class.getName());
            }
        });
        card.setOnClickListener(v->action.run());return card;
    }

    /** Reflow the same Spinner instances, retaining selections, adapters and listeners. */
    /** Keep all four native selectors on one line, with measured label widths. */
    private void addModelFilter(LinearLayout line,Spinner filter,int index){
        LinearLayout.LayoutParams params=lp(48,-2);
        if(index<3)params.setMarginEnd(dp(WorkspaceLayoutPolicy.FILTER_GAP_DP));
        line.addView(filter,params);
    }
    private void refreshModelFilterLabels(){
        Spinner[] filters={sourceFilter,sortFilter,familyFilter,quantizationFilter};
        int[] labels={R.string.model_filter_source,R.string.model_filter_sort,R.string.model_filter_family,R.string.model_filter_quant};
        String[] values={selectedSource,selectedSort,selectedModelFamily,selectedQuantization};
        android.text.TextPaint paint=new android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(Typeface.create(Typeface.DEFAULT,Typeface.BOLD));
        paint.setTextSize(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
            11*uiTextScale,getResources().getDisplayMetrics()));
        int viewport=modelFilterStrip==null?0:modelFilterStrip.getWidth();
        int maxChip=viewport>0?Math.min(dp(240),viewport):dp(240);
        for(int i=0;i<filters.length;i++){
            Spinner filter=filters[i];
            if(filter==null)continue;
            boolean active=SelectionPresentation.filterActive(i,values[i]);
            String localized=filterDisplay(values[i]);
            String value=SelectionPresentation.filterValue(localized,active),label=getString(labels[i])+" · "+localized+
                (active?" · "+getString(R.string.workspace_selected):"");
            OnHandGlyphs.filterSelection(filter,active);
            if(!TextUtils.equals(filter.getContentDescription(),label)){
                filter.setContentDescription(label);filter.setTooltipText(label);
            }
            ViewGroup.LayoutParams params=filter.getLayoutParams();
            if(params!=null){
                int width=WorkspaceLayoutPolicy.filterChipWidthPx(Math.max(paint.measureText(value),paint.measureText(getString(labels[i]))),dp(48),
                    filter.getPaddingStart()+filter.getPaddingEnd()+dp(4),maxChip);
                if(params.width!=width){params.width=width;filter.setLayoutParams(params);}
            }
        }
    }
    private void createModelPage() {
        modelPage=column();
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);
        LinearLayout content=column();content.setPadding(dp(4),dp(8),dp(4),dp(18));
        scroll.addView(content);modelPage.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));

        margin(text(getString(R.string.models),24,WHITE,true),content,0,3);
        margin(text(getString(R.string.recommend_basis),13,MUTED,false),
            content,0,10);
        LinearLayout top=row();
        modelListHeader=text(getString(R.string.recommended_six),18,WHITE,true);
        rowItem(top,modelListHeader,1,5);
        Button refresh=button(getString(R.string.refresh),false);rowItem(top,refresh,0,0);
        refresh.setOnClickListener(v->{refreshModels();if(modelFilter!=null&&!modelFilter.getText().toString().trim().isEmpty())onModelSearchChanged(modelFilter.getText().toString(),true);else loadRecommendedVariants(true);});
        OnHandGlyphs.label(refresh,OnHandGlyphs.Kind.REFRESH,false);
        LinearLayout viewModeRow=row();
        modelListViewButton=button(getString(R.string.list_view),modelListView);
        modelGridViewButton=button(getString(R.string.grid_view),!modelListView);
        rowItem(viewModeRow,modelListViewButton,1,6);
        rowItem(viewModeRow,modelGridViewButton,1,0);
        modelListViewButton.setOnClickListener(v->setModelViewMode(true));
        modelGridViewButton.setOnClickListener(v->setModelViewMode(false));
        updateModelViewButtons();
        LinearLayout searchPanel=brandSection(content,R.string.brand_model_filters,OnHandGlyphs.Kind.SEARCH);
        LinearLayout searchRow=row();
        modelFilter=edit(getString(R.string.model_search),"",false);
        rowItem(searchRow,modelFilter,1,6);
        Button submitSearch=button(getString(R.string.search),true);
        iconAction(submitSearch,OnHandGlyphs.Kind.SEARCH);submitSearch.setContentDescription(getString(R.string.search));
        rowItem(searchRow,submitSearch,0,0);margin(searchRow,searchPanel,0,8);
        submitSearch.setOnClickListener(v->onModelSearchChanged(modelFilter.getText().toString(),true));
        modelFilter.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        modelFilter.setOnEditorActionListener((v,action,event)->{
            if(action!=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)return false;
            onModelSearchChanged(modelFilter.getText().toString(),true);return true;
        });
        sourceFilter=new Spinner(this,Spinner.MODE_DROPDOWN);sourceFilter.setBackground(bg(FIELD,12));
        sourceFilter.setMinimumHeight(dp(48));
        sourceFilter.setAdapter(makeFilterAdapter(sourceFilter,R.string.model_filter_source,java.util.Arrays.asList("전체에서 찾기","Ollama에서 찾기","Hugging Face에서 찾기")));
        sortFilter=new Spinner(this,Spinner.MODE_DROPDOWN);sortFilter.setBackground(bg(FIELD,12));sortFilter.setMinimumHeight(dp(48));
        sortFilter.setAdapter(makeFilterAdapter(sortFilter,R.string.model_filter_sort,java.util.Arrays.asList("추천 순","용량 작은 순","용량 큰 순","이름 순")));
        OnHandGlyphs.compactFilterSpinner(sourceFilter);OnHandGlyphs.compactFilterSpinner(sortFilter);
        sourceFilter.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            @Override public void onNothingSelected(AdapterView<?> p){}
            @Override public void onItemSelected(AdapterView<?> p,View view,int pos,long id){
                String next=String.valueOf(p.getItemAtPosition(pos));
                if(!next.equals(selectedSource)){selectedSource=next;refreshModelFilterLabels();onModelSearchChanged(modelFilter.getText().toString());}
            }
        });
        sortFilter.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            @Override public void onNothingSelected(AdapterView<?> p){}
            @Override public void onItemSelected(AdapterView<?> p,View view,int pos,long id){
                String next=String.valueOf(p.getItemAtPosition(pos));
                if(!next.equals(selectedSort)){selectedSort=next;renderInstalledModels();}
            }
        });
        modelSearchStatus=text(getString(R.string.search_intro),11,MUTED,false);
        margin(modelSearchStatus,searchPanel,0,8);
        modelFilter.addTextChangedListener(new TextWatcher(){
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count){
                onModelSearchChanged(s.toString());
            }
            @Override public void afterTextChanged(Editable s){}
        });
        familyFilter=new Spinner(this,Spinner.MODE_DROPDOWN);
        familyFilter.setBackground(bg(FIELD,12));familyFilter.setMinimumHeight(dp(48));
        quantizationFilter=new Spinner(this,Spinner.MODE_DROPDOWN);
        quantizationFilter.setBackground(bg(FIELD,12));quantizationFilter.setMinimumHeight(dp(48));
        OnHandGlyphs.compactFilterSpinner(familyFilter);OnHandGlyphs.compactFilterSpinner(quantizationFilter);
        // Put result count, refresh and view-mode controls above the selector strip.
        margin(top,searchPanel,0,6);margin(viewModeRow,searchPanel,0,8);
        modelFilterStrip=new android.widget.HorizontalScrollView(this);
        modelFilterStrip.setFillViewport(true);modelFilterStrip.setHorizontalScrollBarEnabled(true);
        modelFilterStrip.setScrollbarFadingEnabled(false);
        modelFilterStrip.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(r-l!=or-ol)refreshModelFilterLabels();
        });
        LinearLayout filterRow=row();filterRow.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        addModelFilter(filterRow,sourceFilter,0);addModelFilter(filterRow,sortFilter,1);
        addModelFilter(filterRow,familyFilter,2);addModelFilter(filterRow,quantizationFilter,3);
        modelFilterStrip.addView(filterRow,new android.widget.HorizontalScrollView.LayoutParams(-2,-2));
        margin(modelFilterStrip,searchPanel,0,4);
        modelRows=column();margin(modelRows,searchPanel,0,7);
        populateModelFilters();refreshModelFilterLabels();
        modelRows.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int width=r-l;
            if(width>0&&width!=lastModelGridWidth){lastModelGridWidth=width;ui.post(this::renderInstalledModels);}
        });
        installedPickerButton=button(getString(R.string.installed_all),false);
        settingAction(installedPickerButton,OnHandGlyphs.Kind.CHIP);margin(installedPickerButton,content,0,16);
        installedPickerButton.setOnClickListener(v->showAllInstalledModels());
        margin(text(getString(R.string.import_other),18,WHITE,true),content,0,6);
        Button importButton=button(getString(R.string.import_gguf),false);
        settingAction(importButton,OnHandGlyphs.Kind.EXPORT);margin(importButton,content,0,8);
        importButton.setOnClickListener(v->{
            if(isUiBusy()){toast(getString(R.string.busy));return;}
            // The selected GGUF is the explicit import action; request startup after selection.
            Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");startActivityForResult(intent,PICK_GGUF);
        });
        // Keep the legacy direct-tag fallback, but do not duplicate the main search UI.
        Button manualToggle=button(getString(R.string.advanced_closed),false);
        margin(manualToggle,content,0,7);
        LinearLayout manualDownloadPanel=column();
        manualDownloadPanel.setVisibility(View.GONE);
        margin(text(getString(R.string.manual_tag_help),
            12,MUTED,false),manualDownloadPanel,0,7);
        String recommendedDefault="qwen2.5:0.5b";
        for(DeviceProfiler.Recommendation rec:DeviceProfiler.recommend(deviceProfile)){
            if(rec.selectable){recommendedDefault=rec.model;break;}
        }
        modelInput=edit(getString(R.string.model_tag_example),recommendedDefault,false);
        margin(modelInput,manualDownloadPanel,0,7);
        pullButton=button(getString(R.string.download_tag),true);
        margin(pullButton,manualDownloadPanel,0,8);
        pullButton.setOnClickListener(v->pullModel());
        margin(manualDownloadPanel,content,0,6);
        manualToggle.setOnClickListener(v->{
            boolean expanded=manualDownloadPanel.getVisibility()==View.VISIBLE;
            manualDownloadPanel.setVisibility(expanded?View.GONE:View.VISIBLE);
            manualToggle.setText(expanded?getString(R.string.advanced_closed):
                getString(R.string.advanced_open));
        });

        LinearLayout downloadStatusRow=row();
        progressStatus=text(getString(R.string.download_status_hint),12,MUTED,false);
        rowItem(downloadStatusRow,progressStatus,1,6);
        downloadRetryButton=button(getString(R.string.retry),false);
        rowItem(downloadStatusRow,downloadRetryButton,0,6);
        downloadRetryButton.setVisibility(View.GONE);
        downloadRetryButton.setOnClickListener(v->{
            if(lastFailedPullModel.isEmpty()||pullBusy)return;
            modelInput.setText(lastFailedPullModel);
            pullModel();
        });
        cancelPullButton=button(getString(R.string.cancel_download),false);
        rowItem(downloadStatusRow,cancelPullButton,0,0);
        cancelPullButton.setVisibility(View.GONE);
        cancelPullButton.setEnabled(false);
        cancelPullButton.setOnClickListener(v->{
            if(ggufImportBusy){cancelGgufImport();return;}
            pullCancelled=true;if(pullConnection!=null)pullConnection.disconnect();
        });
        margin(downloadStatusRow,content,0,5);
        downloadProgress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        downloadProgress.setMax(100);downloadProgress.setProgress(0);
        downloadProgress.setVisibility(View.GONE);
        margin(downloadProgress,content,0,8);
        margin(text(getString(BuildConfig.DEBUG?R.string.ad_test:R.string.ad_label),11,MUTED,false),content,0,3);
        downloadAdSlot=new FrameLayout(this);margin(downloadAdSlot,content,0,4);
        ads.register(downloadAdSlot,AdSupport.PLACEMENT_DOWNLOAD);
        margin(text(getString(R.string.network_data_notice),
            11,MUTED,false),content,0,15);
        // Lower duplicate "recommended models" section deliberately removed.
        // GGUF import stays visible; manual Ollama tags are a collapsed advanced option.
    }

    void registerHfDownloadAd(FrameLayout slot) {
        ads.register(slot,AdSupport.PLACEMENT_DOWNLOAD);
        ads.showBanner(slot);
        ads.prepareConsent();
    }
    void unregisterHfDownloadAd(FrameLayout slot) { ads.detach(slot); }

    private void createServerPage() {
        serverPage=column();
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);
        LinearLayout content=column();content.setPadding(dp(4),dp(8),dp(4),dp(20));
        scroll.addView(content);
        serverPage.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        margin(text(getString(R.string.settings),23,WHITE,true),content,0,5);
        margin(text(getString(R.string.settings_intro),13,MUTED,false),content,0,15);
        LinearLayout general=brandSection(content,R.string.brand_app_preferences,OnHandGlyphs.Kind.SETTINGS);
        Button language=button(getString(R.string.language),false);settingAction(language,OnHandGlyphs.Kind.LANGUAGE);
        WorkbenchStyle.settingValue(language,getString(R.string.language),OnHandsLocale.currentLabel(this));margin(language,general,0,8);
        language.setOnClickListener(v->{if(isUiBusy())toast(getString(R.string.busy));else OnHandsLocale.choose(this);});
        Button voiceModels=button(getString(R.string.voice_models_title),false);settingAction(voiceModels,OnHandGlyphs.Kind.MIC);margin(voiceModels,general,0,8);
        voiceModels.setOnClickListener(v->{if(isUiBusy())toast(getString(R.string.busy));else VoiceModelsUi.show(this);});
        Button cloud=button(getString(R.string.cloud),false);settingAction(cloud,OnHandGlyphs.Kind.CLOUD);margin(cloud,general,0,8);
        cloud.setOnClickListener(v->openCloud());
        Button guest=button(getString(R.string.guest),false);settingAction(guest,OnHandGlyphs.Kind.DEVICE);margin(guest,general,0,0);
        guest.setOnClickListener(v->enterGuestMode());

        LinearLayout display=brandSection(content,R.string.display,OnHandGlyphs.Kind.THEME);
        workspaceModeButton=button(getString(R.string.workspace_mode),false);
        workspaceModeButton.setMinHeight(dp(56));settingAction(workspaceModeButton,OnHandGlyphs.Kind.DEVICE);margin(workspaceModeButton,display,0,5);
        workspaceModeButton.setOnClickListener(v->chooseWorkspaceMode());
        refreshWorkspaceModeLabel();
        margin(text(getString(R.string.workspace_help),11,MUTED,false),display,0,12);
        String currentTheme=getString("auto".equals(themeMode)?R.string.theme_auto:activeThemeDark?R.string.theme_dark:R.string.theme_light);
        Button theme=button(getString(R.string.theme),false);
        settingAction(theme,OnHandGlyphs.Kind.THEME);WorkbenchStyle.settingValue(theme,getString(R.string.theme),currentTheme);
        margin(theme,display,0,6);
        String[] themes=new String[]{getString(R.string.theme_light_default),getString(R.string.theme_dark),getString(R.string.theme_auto_detail)};
        int themeIndex="auto".equals(themeMode)?2:activeThemeDark?1:0;
        theme.setOnClickListener(v->showCompactSettingsDialog(new AlertDialog.Builder(this)
            .setTitle(getString(R.string.theme))
            .setSingleChoiceItems(WorkbenchStyle.choiceRows(this,themes,themeIndex),themeIndex,
                (dialog,which)->{
                    dialog.dismiss();
                    applySetting("ui_theme",which==2?"auto":which==1?"dark":"light");
                }).setNegativeButton(getString(R.string.cancel),null)));
        margin(text(getString(R.string.theme_location),
            11,MUTED,false),display,0,8);
        String chosenCity=getPreferences(MODE_PRIVATE).getString("sunset_city","device");
        Button cityChoice=button(getString(R.string.theme_city),false);
        settingAction(cityChoice,OnHandGlyphs.Kind.LANGUAGE);
        WorkbenchStyle.settingValue(cityChoice,getString(R.string.theme_city),UiText.cityLabels(this)[SolarTheme.cityIndex(chosenCity)]);
        margin(cityChoice,display,0,12);
        cityChoice.setVisibility("auto".equals(themeMode)?View.VISIBLE:View.GONE);
        cityChoice.setOnClickListener(v->showCompactSettingsDialog(new AlertDialog.Builder(this)
            .setTitle(getString(R.string.theme_city_title))
            .setSingleChoiceItems(WorkbenchStyle.choiceRows(this,UiText.cityLabels(this),SolarTheme.cityIndex(chosenCity)),SolarTheme.cityIndex(chosenCity),
                (dialog,index)->{
                    dialog.dismiss();
                    applySetting("sunset_city",SolarTheme.CITY_CODES[index]);
                }).setNegativeButton(getString(R.string.cancel),null)));

        String f=getPreferences(MODE_PRIVATE).getString("font_size","normal");
        String sizeLabel=getString("large".equals(f)?R.string.font_large:"extra".equals(f)?R.string.font_extra:R.string.font_normal);
        Button typeSize=button(getString(R.string.font_size),false);
        settingAction(typeSize,OnHandGlyphs.Kind.FONT);WorkbenchStyle.settingValue(typeSize,getString(R.string.font_size),sizeLabel);
        margin(typeSize,display,0,8);
        String[] fontOptions=new String[]{getString(R.string.font_normal)+" (100%)",getString(R.string.font_large)+" (113%)",getString(R.string.font_extra)+" (126%)"};
        int fontIndex="large".equals(f)?1:"extra".equals(f)?2:0;
        typeSize.setOnClickListener(v->showCompactSettingsDialog(new AlertDialog.Builder(this)
            .setTitle(getString(R.string.font_size))
            .setSingleChoiceItems(WorkbenchStyle.choiceRows(this,fontOptions,fontIndex),fontIndex,
                (dialog,which)->{
                    dialog.dismiss();
                    applySetting("font_size",which==1?"large":which==2?"extra":"normal");
                }).setNegativeButton(getString(R.string.cancel),null)));

        Button hud=button(getString(R.string.hud_title),false);
        settingAction(hud,OnHandGlyphs.Kind.CHIP);WorkbenchStyle.settingValue(hud,getString(R.string.hud_title),getString(showHud?R.string.hud_visible:R.string.hud_hidden));
        margin(hud,display,0,8);
        hud.setOnClickListener(v->{
            if(isUiBusy()){toast(getString(R.string.busy));return;}
            getPreferences(MODE_PRIVATE).edit().putBoolean("show_hud",!showHud).apply();
            recreate();
        });
        Button motion=button(getString(R.string.motion),false);
        settingAction(motion,OnHandGlyphs.Kind.PLAY);WorkbenchStyle.settingValue(motion,getString(R.string.motion),getString(smoothMotion?R.string.on:R.string.off));
        margin(motion,display,0,14);
        motion.setOnClickListener(v->{
            if(isUiBusy()){toast(getString(R.string.busy));return;}
            getPreferences(MODE_PRIVATE).edit().putBoolean("smooth_motion",!smoothMotion).apply();
            recreate();
        });

        LinearLayout inference=brandSection(content,R.string.local_inference,OnHandGlyphs.Kind.CHIP);
        Button compute=button(getString(R.string.compute),false);
        computeChoiceControl=compute;
        settingAction(compute,OnHandGlyphs.Kind.CHIP);
        WorkbenchStyle.settingValue(compute,getString(R.string.compute),computeChoiceLabel());
        margin(compute,inference,0,8);
        compute.setOnClickListener(v->showComputeChoiceDialog(compute));
        serverStatus=text(getString(R.string.server_check),13,MUTED,true);
        margin(serverStatus,inference,0,8);
        LinearLayout controls=row();
        Button start=button(getString(R.string.server_start),true),stop=button(getString(R.string.server_stop),false);
        rowItem(controls,start,1,7);rowItem(controls,stop,1,0);
        margin(controls,inference,0,14);
        start.setOnClickListener(v->startServer());
        stop.setOnClickListener(v->stopServer());
        margin(text(getString(R.string.inference_notice),
            12,MUTED,false),inference,0,16);

        LinearLayout privacySection=brandSection(content,R.string.privacy,OnHandGlyphs.Kind.SHIELD);
        Button privacy=button(getString(R.string.privacy_settings),false);
        settingAction(privacy,OnHandGlyphs.Kind.SHIELD);
        margin(privacy,privacySection,0,7);
        privacy.setOnClickListener(v->ads.showPrivacyChoices());
        Button purchase=button(getString(R.string.billing_title),false);
        settingAction(purchase,OnHandGlyphs.Kind.SHIELD);margin(purchase,privacySection,0,7);
        purchase.setOnClickListener(v->{if(billing!=null)billing.show();});
        margin(text(getString(R.string.ad_notice),
            12,MUTED,false),privacySection,0,16);

        LinearLayout about=brandSection(content,R.string.about,OnHandGlyphs.Kind.BOOK);
        Button license=button(getString(R.string.license),false);
        settingAction(license,OnHandGlyphs.Kind.BOOK);
        margin(license,about,0,5);
        license.setOnClickListener(v->showCompactSettingsDialog(new AlertDialog.Builder(this)
            .setTitle(getString(R.string.license_title))
            .setMessage(R.string.license_notice)
            .setPositiveButton(getString(R.string.close),null)));
        margin(text(getString(R.string.independent_client),12,MUTED,false),about,8,0);
    }

    private boolean isUiBusy(){return isUiBusy(false);}
    // A reviewed project export may own the foreground modal, never the store's work lease.
    private boolean isUiBusy(boolean projectModal){return isUiWorkBusy(projectModal)||(ads!=null&&ads.rewardBusy());}
    private boolean isUiWorkBusy(boolean projectModal){
        return KnowledgeWorkspaceUi.busy()||(projectModal?ProjectWorkspaceUi.workBusy():ProjectWorkspaceUi.busy())||AutomationUi.busy()||DocumentBatchUi.busy()||attachmentReading||ggufImportBusy||chatBusy||pullBusy||diagnosticBusy||benchmarkBusy||ModelDownloadBudget.transferBusy()
               ||(cloudPanel!=null&&cloudPanel.isBusy())||HuggingFaceCatalog.isDownloading();
    }

    boolean canStartModelImport(){return !isFinishing()&&!isDestroyed()&&!isUiBusy();}

    private void applySetting(String key,String value){
        if(isUiBusy()){toast(getString(R.string.busy));return;}
        getPreferences(MODE_PRIVATE).edit().putString(key,value).apply();
        recreate(); // preserves active tab and draft via onSaveInstanceState.
    }

    private void createDiagnosticsPage(){
        diagnosticPage=column();
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);
        LinearLayout content=column();content.setPadding(dp(4),dp(8),dp(4),dp(20));
        scroll.addView(content);
        diagnosticPage.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        margin(text(getString(R.string.diag_title),23,WHITE,true),content,0,5);
        margin(text(getString(R.string.diag_intro),13,MUTED,false),
            content,0,12);

        LinearLayout ownTitle=row();
        rowItem(ownTitle,sectionTitle(R.string.own_device,OnHandGlyphs.Kind.DEVICE),1,5);
        Button refresh=button(getString(R.string.diag_refresh),false);
        rowItem(ownTitle,refresh,0,0);
        margin(ownTitle,content,0,7);
        deviceSummary=text(deviceProfile.description(this),13,WHITE,false);
        deviceSummary.setPadding(dp(14),dp(13),dp(14),dp(13));
        deviceSummary.setBackground(bg(CARD,14));
        margin(deviceSummary,content,0,7);
        margin(sectionTitle(R.string.diag_suitability,OnHandGlyphs.Kind.CHIP),content,0,7);
        suitabilitySummary=text(getString(R.string.diag_models_check),13,WHITE,false);
        suitabilitySummary.setPadding(dp(14),dp(13),dp(14),dp(13));
        suitabilitySummary.setBackground(bg(CARD,14));
        margin(suitabilitySummary,content,0,10);
        Button resourceAdvisor=button(getString(R.string.resource_title),false);
        settingAction(resourceAdvisor,OnHandGlyphs.Kind.CHIP);margin(resourceAdvisor,content,0,10);
        resourceAdvisor.setOnClickListener(v->showResourceAdvice());
        computeSummary=text(computeReport.description(this),12,MUTED,false);
        computeSummary.setPadding(dp(14),dp(12),dp(14),dp(12));
        computeSummary.setBackground(bg(CARD,14));
        margin(computeSummary,content,0,8);
        localConnectionStatus=text(getString(R.string.connection_check),12,MUTED,false);
        margin(localConnectionStatus,content,0,10);
        refresh.setOnClickListener(v->{
            deviceProfile=DeviceProfiler.scan(this);
            computeReport=ComputeProfiler.scan(this);
            refreshDiagnosticViews();
            populateModelFilters();
            renderInstalledModels();
        });
        margin(text(getString(R.string.permissions),16,WHITE,true),content,0,6);
        margin(text(getString(R.string.diag_permission_detail),
            12,MUTED,false),content,0,7);
        Button notification=button(getString(R.string.notification_permission),false);
        settingAction(notification,OnHandGlyphs.Kind.SHIELD);margin(notification,content,0,14);
        notification.setOnClickListener(v->{
            if(Build.VERSION.SDK_INT<33){
                toast(getString(R.string.notification_legacy));return;
            }
            if(checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    ==PackageManager.PERMISSION_GRANTED){
                toast(getString(R.string.notification_allowed));return;
            }
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},3);
        });

        margin(sectionTitle(R.string.session_diagnostics,OnHandGlyphs.Kind.FLOW),content,0,6);
        connectionSessionStatus=text(getString(R.string.session_check),13,WHITE,false);
        connectionSessionStatus.setPadding(dp(14),dp(12),dp(14),dp(12));
        connectionSessionStatus.setBackground(bg(CARD,14));
        margin(connectionSessionStatus,content,0,8);
        Button coop=button(getString(R.string.session_join_host),true);
        margin(coop,content,0,9);
        coop.setOnClickListener(v->CoopUi.show(this));
        nodeRows=column();margin(nodeRows,content,0,10);

        margin(text(getString(R.string.performance_tests),18,WHITE,true),content,5,7);
        Button benchmark=button(getString(R.string.model_benchmark),true);
        margin(benchmark,content,0,7);
        benchmark.setOnClickListener(v->{
            if(isUiBusy()){toast(getString(R.string.busy));return;}
            ModelBenchmark.show(this,currentModel,
                ()->benchmarkBusy=true,()->{
                    benchmarkBusy=false;
                    renderInstalledModels();
                    if(activeTab==3)refreshDiagnosticViews();
                });
        });
        Button test=button(getString(R.string.hardware_test),false);
        margin(test,content,0,6);
        diagnosticStatus=text(getString(R.string.hardware_test_help),
            12,MUTED,false);
        margin(diagnosticStatus,content,0,10);
        test.setOnClickListener(v->beginHardwareSelfTest());

        margin(text(getString(R.string.engine_logs),16,WHITE,true),content,0,6);
        logText=text(getString(R.string.logs_loading),11,MUTED,false);
        logText.setTextIsSelectable(true);
        logText.setPadding(dp(12),dp(10),dp(12),dp(10));
        logText.setBackground(bg(CARD,12));
        logText.setMaxLines(24);
        margin(logText,content,0,6);
        refreshDiagnosticViews();
    }

    private String networkDiagnostics(){
        try {
            android.net.ConnectivityManager manager=(android.net.ConnectivityManager)
                    getSystemService(Context.CONNECTIVITY_SERVICE);
            android.net.Network net=manager==null?null:manager.getActiveNetwork();
            android.net.NetworkCapabilities cap=net==null?null:manager.getNetworkCapabilities(net);
            if(cap==null)return getString(R.string.network_unavailable);
            String kind=cap.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                    ?"Wi-Fi":cap.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)
                    ?getString(R.string.network_mobile):getString(R.string.network_other);
            boolean internet=cap.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
            String ip=CoopSession.localIPv4();
            return getString(R.string.network_summary,kind,getString(internet?R.string.network_validated:R.string.network_unvalidated))
                    +(ip.isEmpty()?"":"\n"+getString(R.string.network_ip_address,ip));
        }catch(Exception ex){return getString(R.string.network_restricted);}
    }

    private void refreshDiagnosticViews(){
        if(deviceSummary==null||computeSummary==null||connectionSessionStatus==null)return;
        deviceSummary.setText(deviceProfile.description(this)+
            (lastHud==null?"":"\n\n"+getString(R.string.hud_live_detail,lastHud.detail(this))));
        computeSummary.setText(computeReport.description(this));
        if(suitabilitySummary!=null)suitabilitySummary.setText(suitabilityOverview());
        if(localConnectionStatus!=null)localConnectionStatus.setText(networkDiagnostics());
        CoopSession session=CoopSession.get(this);
        connectionSessionStatus.setText(session.status(this));
        if(nodeRows==null)return;
        nodeRows.removeAllViews();
        if("host".equals(session.role())&&!session.nodes().isEmpty()){
            for(CoopSession.Node node:session.nodes()){
                String info=CoopDiagnosticPresentation.host(this,node,false);
                TextView card=text(info,12,WHITE,false);
                card.setPadding(dp(14),dp(12),dp(14),dp(12));
                card.setBackground(bg(CARD,14));margin(card,nodeRows,0,8);
            }
        }else if("guest".equals(session.role())){
            String summary=session.peerDiagnostics(this);
            TextView text=text(summary,12,WHITE,false);
            text.setPadding(dp(14),dp(12),dp(14),dp(12));
            text.setBackground(bg(CARD,14));margin(text,nodeRows,0,7);
        }else{
            TextView none=text(getString(R.string.session_no_nodes),
                    13,MUTED,false);
            none.setPadding(dp(14),dp(14),dp(14),dp(14));
            none.setBackground(bg(CARD,14));margin(none,nodeRows,0,5);
        }
    }

    private void showResourceAdvice(){
        if(!foreground||isUiBusy()){toast(getString(R.string.busy));return;}
        final DeviceProfiler.Profile sampled;
        final ComputeProfiler.Report compute;
        try{sampled=DeviceProfiler.scan(this);compute=ComputeProfiler.scan(this);}
        catch(RuntimeException unavailable){toast(getString(R.string.metric_unavailable));return;}
        final long total=ModelResourceAdvice.sampledMiB(sampled.ramGb);
        final long available=ModelResourceAdvice.sampledMiB(sampled.availableRamGb);
        final String selected=currentModel==null?"":currentModel;
        final boolean installed=knownModels.contains(selected);
        final long weight=installed?modelBytes.getOrDefault(selected,0L):0L;
        int thermal=-1;
        if(Build.VERSION.SDK_INT>=29)try{
            android.os.PowerManager pm=(android.os.PowerManager)getSystemService(POWER_SERVICE);
            if(pm!=null)thermal=pm.getCurrentThermalStatus();
        }catch(RuntimeException ignored){}
        final ModelResourceAdvice.Result estimate=ModelResourceAdvice.assess(sampled.arm64,
            ModelResourceAdvice.sampledRisk(thermal,sampled.lowMemory),total,available,weight);
        String quant=installed?modelQuantization.get(selected):null;
        StringBuilder report=new StringBuilder(getString(R.string.resource_snapshot));
        report.append("\n\n").append(getString(R.string.resource_model,selected.isEmpty()?getString(R.string.unknown):selected,
            quant==null||quant.isEmpty()?getString(R.string.unknown):filterDisplay(quant)));
        report.append("\n").append(getString(R.string.resource_ram,total,available));
        if(estimate.weightMiB>0)report.append("\n").append(getString(R.string.resource_estimate,estimate.weightMiB,estimate.requiredMiB));
        else report.append("\n").append(getString(R.string.advisor_memory_unknown));
        int state;
        switch(estimate.state){
            case UNSUPPORTED:state=R.string.advisor_arm;break;
            case THERMAL:state=R.string.resource_hot;break;
            case LOW_MEMORY:state=R.string.resource_low;break;
            case SHORTFALL:state=R.string.resource_shortfall;break;
            case FIT_ESTIMATE:state=R.string.resource_fit;break;
            default:state=R.string.resource_unknown;
        }
        report.append("\n").append(getString(state));
        if(estimate.state==ModelResourceAdvice.State.SHORTFALL){
            String alternative=ModelResourceAdvice.alternative(estimate,selected,knownModels,modelBytes);
            if(alternative==null)report.append("\n").append(getString(R.string.resource_no_alternative));
            else{
                String altQuant=modelQuantization.get(alternative);
                ModelResourceAdvice.Result alt=ModelResourceAdvice.assess(sampled.arm64,InferenceSafetyPolicy.Reason.NONE,
                    total,available,modelBytes.getOrDefault(alternative,0L));
                report.append("\n").append(getString(R.string.resource_alternative,alternative,
                    altQuant==null||altQuant.isEmpty()?getString(R.string.unknown):filterDisplay(altQuant),alt.weightMiB));
            }
        }
        final String preference=computePreference();
        report.append("\n\n").append(getString(R.string.resource_preference,getString(
            "cooperative".equals(preference)?R.string.bench_rpc:"cpu".equals(preference)?R.string.compute_cpu:
            "gpu".equals(preference)?R.string.compute_gpu_try:R.string.compute_auto)));
        BenchmarkProfile profile=installed?recentBenchmark(selected):null;
        boolean gpu=compute.gpuCompute&&GpuRunner.packaged(this);
        ModelResourceAdvice.Route route=ModelResourceAdvice.route(estimate,gpu,profile);
        switch(route){
            case CPU_CANDIDATE:report.append("\n").append(getString(R.string.resource_cpu_candidate));break;
            case HISTORICAL_CPU:
            case HISTORICAL_GPU:
                report.append("\n").append(getString(R.string.resource_history_choice,
                    route==ModelResourceAdvice.Route.HISTORICAL_CPU?"CPU":"GPU"));break;
            case MEASURE_FIRST:report.append("\n").append(getString(R.string.resource_measure_first));break;
            default:report.append("\n").append(getString(R.string.resource_no_route));
        }
        if(profile!=null&&profile.cpu!=null&&profile.gpu!=null)
            report.append("\n").append(getString(R.string.resource_history_rates,localeDecimal(profile.cpu.decode),localeDecimal(profile.gpu.decode)));
        CoopSession session=CoopSession.get(this);
        int peers="host".equals(session.role())?session.readyNodes().size():0;
        report.append("\n").append(getString(R.string.resource_rpc,peers));
        if("host".equals(session.role()))report.append("\n").append(getString(R.string.rpc_advice_entry));
        new AlertDialog.Builder(this).setTitle(R.string.resource_title).setMessage(report.toString())
            .setPositiveButton(R.string.close,null).show();
    }

    private void beginHardwareSelfTest() {
        if (isUiBusy()) {
            toast(getString(R.string.busy)); return;
        }
        if (currentModel == null || currentModel.isEmpty() || knownModels.isEmpty()) {
            toast(getString(R.string.test_need_model)); showTab(1); return;
        }
        if (!OllamaForegroundService.isRunning()) {
            toast(getString(R.string.test_need_server)); return;
        }
        final String reviewedModel=currentModel;
        new AlertDialog.Builder(this)
            .setTitle(getString(R.string.verify_inference))
            .setMessage(getString(R.string.hardware_confirm,reviewedModel))
            .setNegativeButton(getString(R.string.cancel), null)
            .setPositiveButton(getString(R.string.test_start), (d,which) -> {
                if(!foreground||isUiBusy()||!reviewedModel.equals(currentModel)||!knownModels.contains(reviewedModel)||!OllamaForegroundService.isRunning()){toast(getString(R.string.busy));return;}
                if(voice!=null)voice.cancel();
                diagnosticBusy = true;
                diagnosticStatus.setText(getString(R.string.test_running));
                final String model = reviewedModel;
                io.execute(() -> {
                    String computed;
                    try {
                        computed = HardwareSelfTest.run(getApplicationContext(), model,
                            message -> ui.post(() -> {
                                if (!isFinishing() && diagnosticStatus != null)
                                    diagnosticStatus.setText(message);
                            }));
                    } catch (Throwable e) {
                        computed = getString(R.string.bench_failed,e.getClass().getSimpleName()+" · "+e.getMessage());
                    }
                    final String result = computed;
                    ui.post(() -> {
                        diagnosticBusy = false;
                        if (isFinishing()) return;
                        diagnosticStatus.setText(getString(R.string.test_finished));
                        new AlertDialog.Builder(this)
                            .setTitle(getString(R.string.test_report))
                            .setMessage(result)
                            .setNegativeButton(getString(R.string.close), null)
                            .setPositiveButton(getString(R.string.copy_result), (dialog, action) -> {
                                ClipboardManager clipboard = (ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
                                clipboard.setPrimaryClip(SensitiveClipboard.text(getString(R.string.test_report), result));
                                toast(getString(R.string.diag_copied));
                            }).show();
                    });
                });
            }).show();
    }

    private String computePreference() {
        return getPreferences(MODE_PRIVATE).getString("compute_preference", "auto");
    }

    private String computeChoiceLabel(){
        String pref=computePreference();return getString("cpu".equals(pref)?R.string.compute_cpu:"gpu".equals(pref)?R.string.compute_gpu_try:R.string.compute_auto);
    }
    private Button computeChoiceControl;
    private void showComputeChoiceDialog(){showComputeChoiceDialog(computeChoiceControl);}
    private void showComputeChoiceDialog(Button control) {
        computeReport = ComputeProfiler.scan(this);
        String gpuInfo = !GpuRunner.packaged(this) ? getString(R.string.compute_gpu_missing) :
            (computeReport.gpuCompute ? getString(R.string.compute_gpu_try) : getString(R.string.compute_gpu_unavailable));
        String npuInfo = computeReport.nnapiAccelerators > 0 ?
            getString(R.string.compute_npu_candidate) :
            getString(R.string.compute_npu_unsupported);
        String[] options = {getString(R.string.compute_auto), getString(R.string.compute_cpu), gpuInfo, npuInfo};
        int checked="cpu".equals(computePreference())?1:"gpu".equals(computePreference())?2:0;
        showCompactSettingsDialog(new AlertDialog.Builder(this).setTitle(getString(R.string.compute_select))
            .setSingleChoiceItems(WorkbenchStyle.choiceRows(this,options,checked),checked,
                (dialog, which) -> {
                    if (isUiBusy()) { ((AlertDialog)dialog).getListView().setItemChecked(checked,true);toast(getString(R.string.model_wait)); return; }
                    if (which == 3) {
                        ((AlertDialog)dialog).getListView().setItemChecked(checked,true);toast(getString(R.string.compute_npu_error)); return;
                    }
                    if (which == 2 && (!computeReport.gpuCompute || !GpuRunner.packaged(this))) {
                        ((AlertDialog)dialog).getListView().setItemChecked(checked,true);toast(getString(R.string.compute_gpu_error)); return;
                    }
                    String pref = which == 1 ? "cpu" : which == 2 ? "gpu" : "auto";
                    getPreferences(MODE_PRIVATE).edit().putString("compute_preference", pref).apply();
                    if (which == 1) GpuRunner.stop();
                    if (activeEngineLabel != null)
                        activeEngineLabel.setText(getString(R.string.compute_selected,pref));
                    if(control!=null)WorkbenchStyle.settingValue(control,getString(R.string.compute),computeChoiceLabel());
                    toast(getString(R.string.compute_saved));
                    dialog.dismiss();
                }).setNeutralButton(R.string.help,(d,w)->new AlertDialog.Builder(this).setMessage(R.string.compute_notice).setPositiveButton(R.string.ok,null).show()).setNegativeButton(getString(R.string.cancel), null));
    }

    private boolean animationsEnabled() {
        return smoothMotion && ValueAnimator.areAnimatorsEnabled();
    }

    private void showTab(int index) {
        int target=Math.max(0,Math.min(3,index));
        if(target!=0)closeWorkbench();
        if(target!=0&&cloudMode)returnToLocal();
        LinearLayout[] screens={chatPage,modelPage,serverPage,diagnosticPage};
        boolean alreadyShowing=screens[target].getVisibility()==View.VISIBLE;
        activeTab=target;
        for(int i=0;i<screens.length;i++){
            View page=screens[i];
            page.animate().cancel();
            if(i!=target){
                page.setVisibility(View.GONE);
                page.setAlpha(1f);
                page.setTranslationX(0f);
            }
        }
        View incoming=screens[target];
        incoming.setVisibility(View.VISIBLE);
        if(!alreadyShowing && animationsEnabled()){
            incoming.setAlpha(0f);
            incoming.setTranslationX(dp(14));
            incoming.animate().alpha(1f).translationX(0f)
                .setDuration(190)
                .setInterpolator(new DecelerateInterpolator())
                .withLayer().start();
        }else{
            incoming.setAlpha(1f);
            incoming.setTranslationX(0f);
        }
        if(activeTab!=0&&voice!=null)voice.cancel();
        if(topPageTitle!=null)topPageTitle.setText("OnHand AI");
        if(topPageSubtitle!=null&&activeTab!=0){
            int[] subtitles={R.string.chat,R.string.models,R.string.settings,R.string.devices};
            topPageSubtitle.setText(getString(subtitles[activeTab])+"  ·  "+getString(R.string.local));
            topPageSubtitle.setTooltipText(null);
        }
        refreshChatHeader();refreshHeaderAccess();updateTypingChrome();refreshLatestButton();refreshDeepMode();
        updateDockedDestinations();scheduleDockedHistoryRefresh();
        if(activeTab==1)loadRecommendedVariants(false);
        if(activeTab==3)refreshDiagnosticViews();
    }

    private void showFirstRunGuide() {
        if(isFinishing()||isDestroyed()||guestOnly||ads==null||getPreferences(MODE_PRIVATE).getBoolean("welcome_v2_seen",false))return;
        // Tutorial is now available on demand. Keep only the previously authorized first-run ad.
        if(!ads.isEnabled()){
            getPreferences(MODE_PRIVATE).edit().putBoolean("welcome_v2_seen",true).apply();
            ads.prepareConsent();return;
        }
        LinearLayout guide = column(); guide.setPadding(dp(20), dp(12), dp(20), dp(5));
        // Preserve the original first-run banner placement and ad unit; keep it separate from dialog controls.
        margin(text(getString(BuildConfig.DEBUG?R.string.ad_test:R.string.ad_label),11,MUTED,false),guide,0,4);
        FrameLayout guideAd = new FrameLayout(this);
        guideAd.setMinimumHeight(dp(56));
        margin(guideAd,guide,0,12);
        ads.register(guideAd,AdSupport.PLACEMENT_ONBOARDING);
        AlertDialog dialog = new AlertDialog.Builder(this).setView(guide)
            .setPositiveButton(R.string.close,null).create();
        dialog.setOnDismissListener(d -> {
            getPreferences(MODE_PRIVATE).edit().putBoolean("welcome_v2_seen", true).apply();
            ads.detach(guideAd);
        });
        dialog.show();
        ads.showBanner(guideAd);
        ads.prepareConsent();
    }

    private void showHelp(){
        if(isFinishing()||isDestroyed()||!foreground)return;
        ScrollView scroll=new ScrollView(this);LinearLayout body=column();
        body.setPadding(dp(16),dp(12),dp(16),dp(12));scroll.addView(body);
        TextView instructions=text(getString(R.string.onboarding_body)+"\n\n"+getString(R.string.help_body),14,WHITE,false);
        instructions.setTextIsSelectable(true);instructions.setAutoLinkMask(0);
        margin(instructions,body,0,0);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(R.string.help_title).setView(scroll)
            .setPositiveButton(R.string.close,null).create();
        dialog.show();WorkbenchWindow.fit(this,dialog);
    }
    private void startServer() {
        try {
            OllamaForegroundService.requestStart(this);
            toast(getString(R.string.local_start_requested));
        } catch (Exception e) { toast(getString(R.string.server_start_failed,e.getMessage())); }
    }
    private void cancelGgufImport(){
        ggufImportCancelled=true;
        Process registration=ggufRegistration;
        if(registration!=null)registration.destroyForcibly();
    }
    private void stopServer() {
        if(ggufImportBusy)cancelGgufImport();
        if (chatBusy) stopChat();
        GpuRunner.stop();
        if (pullBusy) { pullCancelled = true; if (pullConnection != null) pullConnection.disconnect(); }
        HuggingFaceCatalog.cancelFor(this);
        Intent intent = new Intent(this, OllamaForegroundService.class).setAction(OllamaForegroundService.ACTION_STOP);
        startService(intent);
    }
    private String installedSize(long bytes) {
        if(bytes<=0)return getString(R.string.storage_unknown);
        return String.format(getResources().getConfiguration().getLocales().get(0),"%.2f GB",bytes/1_000_000_000.0);
    }
    // UI mapping only; original suitability values remain stable for admission rules.
    private String suitabilityLabel(String value){
        if(value==null)return getString(R.string.unknown);
        switch(value){
            case "미지원":return getString(R.string.suitability_unsupported);
            case "원활":return getString(R.string.suitability_smooth);
            case "보통":return getString(R.string.suitability_moderate);
            case "느림":return getString(R.string.suitability_slow);
            case "메모리 주의":return getString(R.string.suitability_memory);
            case "권장하지 않음":return getString(R.string.suitability_not_recommended);
            case "주의":return getString(R.string.suitability_caution);
            case "실행 여유 예상":return getString(R.string.suitability_expected);
            default:return value;
        }
    }
    private String localizedLayerLabel(String status,long completed,long total){
        String raw=status==null?"":status;
        int stage=pullStageLabel(raw);
        if(stage!=0)return getString(stage);
        String label=raw;
        if(raw.isEmpty()||"진행 중".equals(raw))label=getString(R.string.pull_progress);
        else if(raw.startsWith("pulling "))label=getString(R.string.pull_data)+" · "+raw.substring(8);
        int percent=ModelDownloadBudget.layerPercent(completed,total);
        if(percent<0)return label;
        if("ko".equals(getResources().getConfiguration().getLocales().get(0).getLanguage()))
            return ModelDownloadBudget.layerLabel(label,completed,total);
        return getString(R.string.download_layer_percent,label,percent);
    }

    private void refreshModels(){refreshModels(null,null);}
    private void refreshModels(Runnable afterValidSnapshot,Runnable afterUnavailable) {
        final long sequence=++installedModelRefreshSerial;
        io.execute(()->{
            try {
                JSONObject result=OllamaHttp.get("/api/tags");
                JSONArray list=result.optJSONArray("models");
                List<String> names=new ArrayList<>(InstalledModelInventory.names(result));
                Map<String,String> descriptions=new HashMap<>();
                Map<String,String> quantizations=new HashMap<>();
                Map<String,Long> actualSizes=new HashMap<>();
                Map<String,String> actualDigests=new HashMap<>();
                for(int i=0;i<list.length();i++){
                    JSONObject item=list.optJSONObject(i);
                    String name=names.get(i);
                    JSONObject detail=item.optJSONObject("details");
                    String p=detail==null?"":detail.optString("parameter_size","");
                    String q=detail==null?"":detail.optString("quantization_level","");
                    String family=detail==null?"":detail.optString("family","");
                    quantizations.put(name, normalizeQuantization(q));
                    StringBuilder meta=new StringBuilder(installedSize(item.optLong("size",0)));
                    if(!p.isEmpty())meta.append("  ·  ").append(p);
                    if(!q.isEmpty())meta.append("  ·  ").append(q);
                    if(!family.isEmpty())meta.append("\n계열: ").append(family);
                    descriptions.put(name,meta.toString());
                    actualSizes.put(name,item.optLong("size",0));
                    actualDigests.put(name,BenchmarkProfile.normalizeDigest(item.optString("digest","")));
                }
                java.util.Collections.sort(names,String.CASE_INSENSITIVE_ORDER);
                ui.post(()->{
                    if(ModelTileCatalog.acceptSnapshot(sequence,installedModelRefreshSerial,isFinishing()||isDestroyed())){
                        updateModels(names,descriptions,quantizations,actualSizes,actualDigests);
                        if(afterValidSnapshot!=null)afterValidSnapshot.run();
                    }else if(!isFinishing()&&!isDestroyed()&&afterUnavailable!=null)afterUnavailable.run();
                });
            }catch(Exception error){
                ui.post(()->{
                    if(isFinishing()||isDestroyed())return;
                    if(modelRows!=null&&ModelTileCatalog.acceptSnapshot(sequence,installedModelRefreshSerial,false))
                        renderInstalledModels(); // Keep the last valid installed snapshot on an invalid or failed response.
                    if(afterUnavailable!=null)afterUnavailable.run();
                });
            }
        });
    }

    private void updateModels(List<String> names,Map<String,String> descriptions,
                              Map<String,String> quantizations,Map<String,Long> sizes,Map<String,String> digests) {
        ignoreSelection=true;
        knownModels.clear();knownModels.addAll(names);
        modelMetadata.clear();modelMetadata.putAll(descriptions);
        modelQuantization.clear();modelQuantization.putAll(quantizations);
        modelBytes.clear();modelBytes.putAll(sizes);
        modelDigests.clear();modelDigests.putAll(digests);
        int idx=names.indexOf(currentModel);
        if(!names.isEmpty()&&idx<0&&!isUiBusy()){
            saveLocalDraft();
            currentModel=names.get(0);
            getPreferences(MODE_PRIVATE).edit().putString("model",currentModel).apply();
            loadHistory();renderHistory();
        }
        refreshChatHeader();
        if(installedPickerButton!=null){
            installedPickerButton.setText(getString(R.string.installed_count,names.size()));
            installedPickerButton.setEnabled(!names.isEmpty());
            installedPickerButton.setAlpha(names.isEmpty()?0.55f:1f);
        }
        ignoreSelection=false;
        populateModelFilters();
        animateNextTileUpdate=true;
        renderInstalledModels();
        if(activeTab==0&&history.length()==0&&!isUiBusy()&&historyReadable&&starterNeedsModel!=knownModels.isEmpty())renderHistory(false);
        if(activeTab==3)refreshDiagnosticViews();
    }

    private static String normalizeQuantization(String raw) {
        return ModelListFilter.normalizeQuantization(raw);
    }
    private static String modelFamily(String name,String meta) {
        return ModelListFilter.family(name,meta);
    }
    private static String quantizationBand(String quant) {
        return ModelListFilter.band(quant);
    }

    // Only the display label is translated; model search/filter identifiers remain stable.
    private String filterDisplay(String value){
        if(value==null)return "";
        switch(value){
            case "전체에서 찾기":return getString(R.string.source_all);
            case "Ollama에서 찾기":return getString(R.string.source_ollama);
            case "Hugging Face에서 찾기":return getString(R.string.source_hf);
            case "추천 순":return getString(R.string.sort_recommend);
            case "용량 작은 순":return getString(R.string.sort_small);
            case "용량 큰 순":return getString(R.string.sort_large);
            case "이름 순":return getString(R.string.sort_name);
            case "전체 모델":return getString(R.string.family_all);
            case "전체 양자화":return getString(R.string.quant_all);
            case "기타":return getString(R.string.other);
            case "미확인":return getString(R.string.unknown);
            default:return value.endsWith(" 전체")?getString(R.string.quant_band,value.substring(0,value.length()-3)):value;
        }
    }
    private ArrayAdapter<String> makeFilterAdapter(Spinner spinner,int label,List<String> options) {
        return new ArrayAdapter<String>(this,android.R.layout.simple_spinner_item,options){
            @Override public View getView(int pos,View recycled,ViewGroup parent){
                LinearLayout item=column();item.setGravity(Gravity.CENTER_VERTICAL);
                TextView caption=text(getString(label),10,MUTED,false);
                caption.setSingleLine(true);caption.setEllipsize(TextUtils.TruncateAt.END);
                boolean active=pos>0;
                TextView value=text(SelectionPresentation.filterValue(filterDisplay(getItem(pos)),active),11,
                    active?WorkbenchStyle.palette(MainActivity.this).choiceInk(true):WHITE,true);
                value.setSingleLine(true);value.setEllipsize(TextUtils.TruncateAt.END);
                item.addView(caption,lp(-1,-2));item.addView(value,lp(-1,-2));
                return item;
            }
            @Override public View getDropDownView(int pos,View recycled,ViewGroup parent){
                return WorkbenchStyle.choiceRow(MainActivity.this,filterDisplay(getItem(pos)),pos==spinner.getSelectedItemPosition());
            }
        };
    }

    /** Max six locally admitted candidate tags, no unrelated installed or featured cards. */
    private List<ModelTileCatalog.Tile> baseRecommendedTiles() {
        List<String> ids=new ArrayList<>();
        Map<String,String> descriptions=new HashMap<>();
        Map<String,Long> expectedSizes=new HashMap<>();
        for(DeviceProfiler.Recommendation rec:DeviceProfiler.recommend(deviceProfile)) {
            if(!rec.selectable)continue;
            double gib=rec.downloadGb*1_000_000_000.0/(1024.0*1024.0*1024.0);
            ModelPerformanceAdvisor.Result estimate=advise(rec.model,gib);
            if("미지원".equals(estimate.suitability)
                    ||"권장하지 않음".equals(estimate.suitability))continue;
            if(ids.contains(rec.model))continue;
            ids.add(rec.model);
            descriptions.put(rec.model,rec.description+" · "+estimate.suitability);
            expectedSizes.put(rec.model,Math.max(0,(long)(rec.downloadGb*1_000_000_000L)));
        }
        return ModelTileCatalog.forDevice(ids,descriptions,expectedSizes,
            knownModels,modelBytes,modelQuantization,6);
    }

    private boolean variantInstalled(ModelVariantCatalog.Variant v){
        return !v.hf()&&knownModels.contains(v.model);
    }
    private long variantBytes(ModelVariantCatalog.Variant v){
        return ModelTileCatalog.displayBytes(variantInstalled(v),v.bytes,modelBytes.getOrDefault(v.model,0L));
    }
    private String variantQuant(ModelVariantCatalog.Variant v){
        return ModelTileCatalog.displayQuant(variantInstalled(v),v.quant,modelQuantization.get(v.model));
    }
    private double variantScore(ModelVariantCatalog.Variant v){
        return modelScore(v.id(),variantBytes(v),variantQuant(v),v.hf(),variantInstalled(v));
    }
    private double modelScore(String id,long bytes,String quant,boolean hf,boolean installed){
        double score=ModelVariantCatalog.score(bytes,quant,hf,installed,deviceProfile.arm64,
            deviceProfile.lowMemory,deviceProfile.ramGb,deviceProfile.availableRamGb,
            deviceProfile.freeStorageGb,deviceProfile.cores);
        if(!hf){
            BenchmarkProfile profile=recentBenchmark(id);
            if(profile!=null)score+=BenchmarkRecommendation.adjustment(profile.recommendableCpuRate(),profile.recommendableGpuRate());
        }
        return score;
    }
    private boolean recommendedFit(ModelVariantCatalog.Variant v){
        return variantBytes(v)>0&&ModelVariantCatalog.recommendableQuantization(variantQuant(v))&&
            ModelVariantCatalog.tier(variantBytes(v),v.hf(),variantInstalled(v),
                deviceProfile.arm64,deviceProfile.lowMemory,
                deviceProfile.ramGb,deviceProfile.availableRamGb,deviceProfile.freeStorageGb)==0;
    }
    private Map<String,ModelVariantCatalog.Variant> bestQuantizations(List<ModelVariantCatalog.Variant> list){
        Map<String,ModelVariantCatalog.Variant> best=new HashMap<>();
        for(ModelVariantCatalog.Variant v:list){
            if(!recommendedFit(v))continue;
            ModelVariantCatalog.Variant old=best.get(v.group());
            if(old==null||variantScore(v)<variantScore(old))best.put(v.group(),v);
        }
        return best;
    }
    private void loadRecommendedVariants(boolean force){
        if(recommendationLoading||(!force&&recommendationLoaded))return;
        recommendationLoading=true;recommendationError="";
        java.util.Set<String> families=new java.util.LinkedHashSet<>();
        for(ModelTileCatalog.Tile t:baseRecommendedTiles())families.add(t.id.split(":",2)[0]);
        updateModelSearchStatus();
        io.execute(()->{
            List<ModelVariantCatalog.Variant> results=Collections.emptyList();String error="";
            try{
                ModelVariantCatalog.SearchBatch batch=ModelVariantCatalog.fetchFamiliesDetailed(families);
                results=batch.values;
                if(!batch.complete())error=getString(R.string.search_partial_lookup,batch.failedLookups);
            }catch(Exception ex){error=UiText.error(this,ex.getMessage()==null?"온라인 확인 실패":ex.getMessage());}
            final List<ModelVariantCatalog.Variant> ready=results;final String problem=error;
            ui.post(()->{
                if(isDestroyed()||isFinishing())return;
                recommendationLoading=false;recommendationLoaded=true;recommendationError=problem;
                if(!ready.isEmpty()||problem.isEmpty()){recommendedVariants.clear();recommendedVariants.addAll(ready);}
                if(modelFilter.getText().toString().trim().isEmpty()){populateModelFilters();updateModelSearchStatus();renderInstalledModels();}
            });
        });
    }
    private List<ModelTileCatalog.Tile> deviceRecommendedTiles(){
        List<ModelTileCatalog.Tile> result=new ArrayList<>();
        visibleVariants.clear();
        for(ModelTileCatalog.Tile base:baseRecommendedTiles()){
            ModelVariantCatalog.Variant best=null;
            for(ModelVariantCatalog.Variant v:recommendedVariants){
                if(!OllamaQuantCatalog.belongsToModel(base.id,v.model)||!recommendedFit(v))continue;
                if(best==null||variantScore(v)<variantScore(best))best=v;
            }
            if(best==null){
                // Local installed quantization is verified by /api/tags, not by a fabricated tag.
                for(String installed:knownModels){
                    if(!OllamaQuantCatalog.belongsToModel(base.id,installed))continue;
                    String quant=modelQuantization.getOrDefault(installed,"미확인");
                    long bytes=modelBytes.getOrDefault(installed,0L);
                    if(!"미확인".equals(quant)&&bytes>0&&modelScore(installed,bytes,quant,false,true)<1000){
                        result.add(new ModelTileCatalog.Tile(installed,base.title,base.description,quant,bytes,true,true));
                        best=null;break;
                    }
                }
                if(!result.isEmpty()&&OllamaQuantCatalog.belongsToModel(base.id,result.get(result.size()-1).id))continue;
                // A candidate is not falsely labelled an exact recommended quantization offline.
                result.add(new ModelTileCatalog.Tile(base.id,base.title,"양자화 확인 필요","미확인",base.bytes,knownModels.contains(base.id),false));
                continue;
            }
            visibleVariants.put(best.id(),best);
            result.add(new ModelTileCatalog.Tile(best.id(),base.title,base.description,variantQuant(best),variantBytes(best),variantInstalled(best),true));
        }
        return result;
    }

    private void populateModelFilters(){
        if(familyFilter==null||quantizationFilter==null)return;
        List<String> families=new ArrayList<>();
        families.add("전체 모델");
        List<String> foundFamilies=new ArrayList<>();
        List<String> quantized=new ArrayList<>();
        String query=modelFilter==null?"":modelFilter.getText().toString().trim();
        List<ModelTileCatalog.Tile> filterTiles=query.isEmpty()?deviceRecommendedTiles():allSearchTiles(query);
        for(ModelTileCatalog.Tile entry:filterTiles){
            String name=entry.id;
            String family=modelFamily(name,modelMetadata.getOrDefault(name,entry.description));
            if(!foundFamilies.contains(family))foundFamilies.add(family);
            String q=ModelListFilter.normalizeQuantization(modelQuantization.getOrDefault(name,entry.quantization));
            if(!quantized.contains(q))quantized.add(q);
        }
        String[] priorities={"Qwen","Llama","Gemma","DeepSeek","Mistral","Phi","GLM","GPT-OSS","기타"};
        for(String family:priorities)if(foundFamilies.contains(family))families.add(family);
        List<String> quantOptions=new ArrayList<>();
        quantOptions.add("전체 양자화");
        for(String band:new String[]{"Q1","Q2","Q3","Q4","Q5","Q6","Q8","IQ1","IQ2","IQ3","IQ4","MXFP4","F16/BF16","기타","미확인"}){
            boolean exists=false;
            for(String q:quantized)if(band.equals(quantizationBand(q)))exists=true;
            if(exists)quantOptions.add(band+" 전체");
        }
        java.util.Collections.sort(quantized);
        for(String q:quantized)if(!"미확인".equals(q))quantOptions.add(q);
        int familyIndex=ModelListFilter.retainChoice(families,selectedModelFamily);
        int quantIndex=ModelListFilter.retainChoice(quantOptions,selectedQuantization);
        ignoreSelection=true;
        familyFilter.setAdapter(makeFilterAdapter(familyFilter,R.string.model_filter_family,families));
        quantizationFilter.setAdapter(makeFilterAdapter(quantizationFilter,R.string.model_filter_quant,quantOptions));
        familyFilter.setSelection(familyIndex);
        quantizationFilter.setSelection(quantIndex);
        ignoreSelection=false;
        familyFilter.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            @Override public void onNothingSelected(AdapterView<?> parent){}
            @Override public void onItemSelected(AdapterView<?> parent,View view,int position,long id){
                if(ignoreSelection)return;
                String next=String.valueOf(parent.getItemAtPosition(position));
                if(!next.equals(selectedModelFamily)){selectedModelFamily=next;renderInstalledModels();}
            }
        });
        quantizationFilter.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            @Override public void onNothingSelected(AdapterView<?> parent){}
            @Override public void onItemSelected(AdapterView<?> parent,View view,int position,long id){
                if(ignoreSelection)return;
                String next=String.valueOf(parent.getItemAtPosition(position));
                if(!next.equals(selectedQuantization)){selectedQuantization=next;renderInstalledModels();}
            }
        });
        refreshModelFilterLabels();
    }

    private boolean matchesQuantization(String quant) {
        return ModelListFilter.matchesQuantization(selectedQuantization,quant);
    }

    private BenchmarkProfile recentBenchmark(String model){
        if(benchmarkRuntime==null)benchmarkRuntime=ModelBenchmark.runtimeIdentity(getApplicationContext());
        String digest=modelDigests.get(model);
        if(digest==null||digest.isEmpty()||benchmarkRuntime.isEmpty())return null;
        return ModelBenchmark.freshProfile(getApplicationContext(),model,digest,benchmarkRuntime);
    }

    private ModelPerformanceAdvisor.Result advise(String model,double sizeGiB) {
        BenchmarkProfile own=recentBenchmark(model);
        Double ownTps=own==null?null:own.cpuRate();
        Double baselineTps=null;
        double baselineSize=0;
        if(ownTps==null&&sizeGiB>0){
            double bestDistance=Double.POSITIVE_INFINITY;
            for(String reference:knownModels){
                if(reference.equals(model))continue;
                long bytes=modelBytes.getOrDefault(reference,0L);
                if(bytes<=0)continue;
                BenchmarkProfile referenceProfile=recentBenchmark(reference);
                Double tps=referenceProfile==null?null:referenceProfile.recommendableCpuRate();
                double referenceSize=bytes/(1024.0*1024.0*1024.0);
                double ratio=sizeGiB/referenceSize;
                double distance=Math.abs(Math.log(ratio));
                if(tps!=null&&ratio>=0.2&&ratio<=5&&distance<bestDistance){
                    bestDistance=distance;baselineTps=tps;baselineSize=referenceSize;
                }
            }
        }
        return ModelPerformanceAdvisor.evaluate(
            deviceProfile.arm64,deviceProfile.lowMemory,
            deviceProfile.ramGb,deviceProfile.availableRamGb,
            sizeGiB,ownTps,baselineTps,baselineSize);
    }

    private String localeDecimal(double value){
        return Double.isFinite(value)?String.format(getResources().getConfiguration().getLocales().get(0),"%.1f",value):getString(R.string.metric_unavailable);
    }
    private String advisorSpeed(ModelPerformanceAdvisor.Result r){
        switch(r.reason){
            case UNSUPPORTED:return getString(R.string.advisor_no_speed);
            case MEASURED:return getString(R.string.advisor_measured,localeDecimal(r.measuredTps));
            case RANGE:return getString(R.string.advisor_range,localeDecimal(r.lowTps),localeDecimal(r.highTps));
            default:return getString(R.string.advisor_unmeasured);
        }
    }
    private String advisorSummary(ModelPerformanceAdvisor.Result r){
        String header=suitabilityLabel(r.suitability)+" · "+advisorSpeed(r);
        if(r.reason==ModelPerformanceAdvisor.Result.Reason.UNSUPPORTED)return header+"\n"+getString(R.string.advisor_arm);
        String memory=r.weightGiB>0?getString(R.string.advisor_memory_estimate,localeDecimal(r.weightGiB),localeDecimal(r.requiredGiB)):getString(R.string.advisor_memory_unknown);
        int reason=r.reason==ModelPerformanceAdvisor.Result.Reason.MEASURED?R.string.advisor_reason_measured:
            r.reason==ModelPerformanceAdvisor.Result.Reason.MEMORY?R.string.advisor_reason_memory:
            r.reason==ModelPerformanceAdvisor.Result.Reason.RANGE?R.string.advisor_reason_range:R.string.advisor_reason_unmeasured;
        return header+"\n"+memory+"\n"+getString(reason);
    }
    private String suitabilityOverview(){
        StringBuilder display=new StringBuilder(getString(R.string.advisor_device,deviceProfile.device,localeDecimal(deviceProfile.ramGb),deviceProfile.cores)).append('\n');
        if(!currentModel.isEmpty()&&modelBytes.containsKey(currentModel)){
            long weight=modelBytes.getOrDefault(currentModel,0L);
            ModelPerformanceAdvisor.Result current=advise(currentModel,weight/(1024.0*1024.0*1024.0));
            display.append('\n').append(getString(R.string.advisor_current,currentModel)).append('\n').append(advisorSummary(current)).append('\n');
        }else display.append('\n').append(getString(R.string.advisor_choose)).append('\n');
        display.append('\n').append(getString(R.string.advisor_recommendations));
        int shown=0;
        for(DeviceProfiler.Recommendation recommended:DeviceProfiler.recommend(deviceProfile)){
            if(!recommended.selectable)continue;
            ModelPerformanceAdvisor.Result score=advise(recommended.model,recommended.downloadGb*1_000_000_000/(1024.0*1024.0*1024.0));
            display.append("\n • ").append(recommended.model).append(" · ").append(suitabilityLabel(score.suitability)).append(" · ").append(advisorSpeed(score));
            if(++shown>=3)break;
        }
        if(shown==0)display.append('\n').append(getString(R.string.advisor_no_recommendations));
        return display.append("\n\n").append(getString(R.string.advisor_limit)).toString();
    }

    private void setModelViewMode(boolean listMode){
        if(modelListView==listMode)return;
        modelListView=listMode;
        getPreferences(MODE_PRIVATE).edit().putBoolean("model_list_view",listMode).apply();
        updateModelViewButtons();
        renderInstalledModels();
    }

    private void updateModelViewButtons(){
        if(modelListViewButton==null||modelGridViewButton==null)return;
        Button[] buttons={modelListViewButton,modelGridViewButton};
        boolean[] active={modelListView,!modelListView};
        for(int i=0;i<buttons.length;i++){
            WorkbenchStyle.choiceButton(this,buttons[i],active[i]);
            buttons[i].setText((active[i]?"✓  ":"")+getString(i==0?R.string.list_view:R.string.grid_view));
            buttons[i].setTypeface(Typeface.DEFAULT,active[i]?Typeface.BOLD:Typeface.NORMAL);
            buttons[i].setSelected(active[i]);
        }
        modelListViewButton.setContentDescription(getString(R.string.list_view)+(modelListView?" · "+getString(R.string.workspace_selected):""));
        modelGridViewButton.setContentDescription(getString(R.string.grid_view)+(!modelListView?" · "+getString(R.string.workspace_selected):""));
    }

    private int tileBackgroundColor(boolean selected){
        return selected?BUBBLE:CARD;
    }
    private int bubbleInk(){return WorkbenchVisualPolicy.palette(activeThemeDark).bubbleInk();}
    private int tileTextColor(boolean selected){return selected?bubbleInk():WHITE;}
    private int tileMutedColor(boolean selected){return selected?WorkbenchVisualPolicy.palette(activeThemeDark).bubbleMutedInk():MUTED;}
    private android.graphics.drawable.Drawable tileBackground(boolean selected){
        WorkbenchVisualPolicy.Palette palette=WorkbenchVisualPolicy.palette(activeThemeDark);
        GradientDrawable normal=bg(tileBackgroundColor(selected),18);
        normal.setStroke(dp(selected?2:1),selected?palette.focus:borderTone());
        GradientDrawable focused=bg(tileBackgroundColor(selected),18);
        focused.setStroke(dp(2),palette.focus);
        android.graphics.drawable.StateListDrawable states=new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},focused);
        states.addState(new int[]{},normal);
        return states;
    }

    private void tilePressEffect(View view){
        if(!animationsEnabled())return;
        view.setOnTouchListener((v,event)->{
            int action=event.getActionMasked();
            if(action==MotionEvent.ACTION_DOWN){
                v.animate().cancel();
                v.animate().scaleX(0.985f).scaleY(0.985f)
                    .setDuration(95).setInterpolator(new DecelerateInterpolator()).start();
            }else if(action==MotionEvent.ACTION_CANCEL||action==MotionEvent.ACTION_UP){
                v.animate().cancel();
                v.animate().scaleX(1f).scaleY(1f)
                    .setDuration(155).setInterpolator(new DecelerateInterpolator()).start();
            }
            return false;
        });
    }

    private ModelCardPresentation.Action modelCardAction(ModelTileCatalog.Tile item){
        return ModelCardPresentation.action(item.id.equals(downloadingCardId)&&pullBusy,
            visibleVariants.containsKey(item.id),item.installed&&knownModels.contains(item.id));
    }
    private void activateTile(ModelTileCatalog.Tile tile){
        ModelCardPresentation.Action action=modelCardAction(tile);
        if(action==ModelCardPresentation.Action.WAIT){toast(getString(R.string.model_downloading));return;}
        if(isUiBusy()){toast(getString(R.string.busy));return;}
        if(action==ModelCardPresentation.Action.OPEN_CHAT){selectModel(tile.id);showTab(0);return;}
        ModelVariantCatalog.Variant selected=visibleVariants.get(tile.id);
        if(selected!=null){
            List<ModelVariantCatalog.Variant> options=new ArrayList<>();
            List<ModelVariantCatalog.Variant> source=modelFilter.getText().toString().trim().isEmpty()?recommendedVariants:onlineVariants;
            for(ModelVariantCatalog.Variant v:source)
                if(v.source.equals(selected.source)&&v.family().equalsIgnoreCase(selected.family()))options.add(v);
            if(options.isEmpty())options.add(selected);
            Map<String,ModelVariantCatalog.Variant> best=bestQuantizations(options);
            options.sort(Comparator.comparingDouble(this::variantScore).thenComparing(v->v.label(),String.CASE_INSENSITIVE_ORDER));
            String[] labels=new String[options.size()];int activeIndex=-1;
            for(int i=0;i<labels.length;i++){
                ModelVariantCatalog.Variant v=options.get(i);
                boolean installed=variantInstalled(v);
                boolean active=WorkbenchVisualPolicy.activeModel(installed,v.model,currentModel);
                if(active)activeIndex=i;
                labels[i]=v.label()+"\n"+getString(active?R.string.model_active:installed?R.string.model_installed:R.string.model_not_installed)+" · "+filterDisplay(variantQuant(v))+" · "+(variantBytes(v)>0?installedSize(variantBytes(v)):getString(R.string.storage_unknown))+
                    (best.get(v.group())==v?" · "+getString(R.string.model_recommend_mark):"");
            }
            showCompactSettingsDialog(new AlertDialog.Builder(this).setTitle(getString(R.string.model_quant_title))
                .setAdapter(WorkbenchStyle.choiceRows(this,labels,activeIndex),(d,i)->{
                    if(isUiBusy())return;
                    ModelVariantCatalog.Variant choice=options.get(i);
                    if(choice.hf())HuggingFaceCatalog.openVariant(this,choice,this::refreshModels);
                    else if(knownModels.contains(choice.model)){selectModel(choice.model);showTab(0);}
                    else{modelInput.setText(choice.model);pullModel();}
                }).setNegativeButton(getString(R.string.close),null));
            return;
        }
        OllamaQuantPicker.show(this,tile.id,new ArrayList<>(knownModels),(tag,installed)->{
            if(isUiBusy())return;
            if(installed&&knownModels.contains(tag)){selectModel(tag);showTab(0);}
            else{modelInput.setText(tag);pullModel();}
        });
    }

    private String benchmarkLabel(String tag){
        BenchmarkProfile profile=recentBenchmark(tag);
        if(profile==null)return "";
        Double cpu=profile.cpuRate();
        Double gpu=profile.gpuRate();
        double speed=BenchmarkRecommendation.bestMeasured(cpu,gpu);
        if(speed<=0)return "";
        return " · "+getString(R.string.model_measured_badge,localeDecimal(speed),gpu!=null&&(cpu==null||gpu>cpu)?"GPU":"CPU");
    }

    private WorkbenchVisualPolicy.ModelStatus modelCardStatus(ModelTileCatalog.Tile item,boolean selected){
        return WorkbenchVisualPolicy.modelStatus(item.installed,selected,item.id.equals(downloadingCardId)&&pullBusy);
    }
    private String modelCardStatusLabel(WorkbenchVisualPolicy.ModelStatus status){
        switch(status){
            case ACTIVE:return getString(R.string.model_active);
            case INSTALLED:return getString(R.string.model_installed);
            case DOWNLOADING:return modelDownloadStatusLabel();
            default:return getString(R.string.model_not_installed);
        }
    }
    private static int pullStageLabel(String status){
        if(status==null)return 0;
        switch(status){
            case "pulling manifest": return R.string.pull_manifest;
            case "verifying sha256 digest": return R.string.pull_verify;
            case "writing manifest": return R.string.pull_write;
            case "success": return R.string.pull_install_verifying;
            default: return 0;
        }
    }
    /** The visible and spoken status describe the same stage or layer, not total progress. */
    private String modelDownloadStatusLabel(){
        if(downloadStageLabel!=0)return getString(downloadStageLabel);
        return downloadingPercent<0?getString(R.string.model_download_preparing):getString(R.string.tile_layer_percent,downloadingPercent);
    }
    private void registerModelDownloadAccessibility(ModelTileCatalog.Tile item,LinearLayout card){
        tileDownloadAccessibility.put(item.id,()->{
            String next=modelCardAccessibility(item,WorkbenchVisualPolicy.ModelStatus.DOWNLOADING);
            if(!TextUtils.equals(card.getContentDescription(),next))card.setContentDescription(next);
        });
    }
    private TextView modelStatusBadge(WorkbenchVisualPolicy.ModelStatus status,boolean compact){
        WorkbenchVisualPolicy.Palette p=WorkbenchStyle.palette(this);
        TextView badge=text(modelCardStatusLabel(status),compact?10:11,p.modelStatusInk(status),true);
        GradientDrawable badgeSurface=bg(p.modelStatusFill(status),10);
        if(status==WorkbenchVisualPolicy.ModelStatus.ACTIVE){badgeSurface.setStroke(dp(1),p.choiceBorder(true));
            OnHandGlyphs.label(badge,OnHandGlyphs.Kind.CHECK,false);}
        badge.setBackground(badgeSurface);
        badge.setPadding(dp(compact?4:10),dp(compact?0:5),dp(compact?4:10),dp(compact?0:5));
        return badge;
    }
    private String modelCardQuant(ModelTileCatalog.Tile item){
        String quant=filterDisplay(item.quantization);
        return quant.isEmpty()?getString(R.string.unknown):quant;
    }
    private String modelCardSize(ModelTileCatalog.Tile item){
        return item.bytes>0?installedSize(item.bytes):getString(R.string.storage_unknown);
    }
    private String modelCardProvider(ModelTileCatalog.Tile item){
        ModelVariantCatalog.Variant remote=visibleVariants.get(item.id);
        return ModelCardPresentation.provider(item.installed,remote==null?null:remote.source,getString(R.string.own_device),"Ollama");
    }
    private String modelCardActionLabel(ModelTileCatalog.Tile item){
        switch(modelCardAction(item)){
            case OPEN_CHAT:return getString(R.string.start_chat);
            case CHOOSE_VARIANT:return getString(R.string.model_quant_select);
            default:return "";
        }
    }
    private String modelCardAccessibility(ModelTileCatalog.Tile item,WorkbenchVisualPolicy.ModelStatus status){
        String metadata=ModelCardPresentation.summary(modelCardQuant(item),modelCardSize(item),modelCardProvider(item),benchmarkLabel(item.id));
        String action=modelCardActionLabel(item);
        return getString(R.string.model_card_access,item.title,item.id,modelCardStatusLabel(status),
            metadata+(item.featured?" · "+getString(R.string.model_recommend_mark):""))+" · "+UiText.modelDescription(this,item.description)+
            (action.isEmpty()?"":" · "+action);
    }
    /** The whole card is one actionable accessibility node; its summary contains all visual metadata. */
    private void finishModelCardAccessibility(ModelTileCatalog.Tile item,LinearLayout card){
        card.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        card.setTooltipText(item.id);
        if(Build.VERSION.SDK_INT>=28)card.setScreenReaderFocusable(true);
        card.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            @Override public void onInitializeAccessibilityNodeInfo(View host,android.view.accessibility.AccessibilityNodeInfo info){
                super.onInitializeAccessibilityNodeInfo(host,info);
                info.setClassName(Button.class.getName());
            }
        });
        for(int i=0;i<card.getChildCount();i++)
            card.getChildAt(i).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }
    private TextView modelCardActionHint(ModelTileCatalog.Tile item,boolean selected){
        String label=modelCardActionLabel(item);
        TextView hint=text(label,12,selected?bubbleInk():WorkbenchVisualPolicy.palette(activeThemeDark).primary,true);
        hint.setSingleLine(false);hint.setEllipsize(null);
        hint.setVisibility(label.isEmpty()?View.GONE:View.VISIBLE);
        return hint;
    }

    private int modelCardMinimumPx(){
        float scale=uiTextScale*Math.max(1f,getResources().getConfiguration().fontScale);
        return dp(WorkspaceLayoutPolicy.modelCardMinDp(scale));
    }
    /** Square at normal widths; reserve extra height if the viewport is narrower than the text budget. */
    private LinearLayout buildModelTile(ModelTileCatalog.Tile item,int sideDp) {
        boolean selected=WorkbenchVisualPolicy.activeModel(item.installed,item.id,currentModel);
        WorkbenchVisualPolicy.ModelStatus cardStatus=modelCardStatus(item,selected);
        int ink=tileTextColor(selected), secondary=tileMutedColor(selected);
        LinearLayout card=column();
        card.setPadding(dp(10),dp(9),dp(10),dp(9));
        card.setBackground(tileBackground(selected));
        card.setClickable(true);
        card.setFocusable(true);
        card.setElevation(0);
        card.setSelected(selected);
        card.setContentDescription(modelCardAccessibility(item,cardStatus));
        registerModelDownloadAccessibility(item,card);
        TypedValue ripple=new TypedValue();
        if(getTheme().resolveAttribute(android.R.attr.selectableItemBackground,ripple,true)
                &&ripple.resourceId!=0)
            card.setForeground(getDrawable(ripple.resourceId));
        tilePressEffect(card);

        TextView name=text(item.title,sideDp<168?16:18,ink,true);
        name.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        margin(name,card,0,4);

        ModelVariantCatalog.Variant remote=visibleVariants.get(item.id);
        String exact=remote==null?item.id:remote.label();
        TextView variant=text(exact,11,secondary,false);
        variant.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        variant.setSingleLine(true);
        variant.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        margin(variant,card,0,6);

        TextView statusText=modelStatusBadge(cardStatus,true);
        statusText.setSingleLine(false);statusText.setEllipsize(null);
        statusText.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        margin(statusText,card,0,4);tileStatusLabels.put(item.id,statusText);
        if(item.featured){
            TextView recommendation=text(getString(R.string.model_recommend_mark),10,secondary,true);
            recommendation.setSingleLine(false);recommendation.setEllipsize(null);
            margin(recommendation,card,0,4);
        }

        TextView details=text(modelCardQuant(item)+" · "+modelCardSize(item),12,ink,true);
        details.setSingleLine(false);details.setEllipsize(null);
        margin(details,card,0,2);
        TextView provenance=text(modelCardProvider(item)+benchmarkLabel(item.id),11,secondary,false);
        provenance.setSingleLine(false);provenance.setEllipsize(null);
        margin(provenance,card,0,4);

        ProgressBar progress=new ProgressBar(this,null,
            android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setVisibility(item.id.equals(downloadingCardId)&&pullBusy?
            View.VISIBLE:View.GONE);
        if(item.id.equals(downloadingCardId)&&pullBusy){
            progress.setIndeterminate(downloadingPercent<0);
            if(downloadingPercent>=0)progress.setProgress(downloadingPercent);
        }
        margin(progress,card,0,2);
        tileDownloadBars.put(item.id,progress);

        margin(modelCardActionHint(item,selected),card,3,0);
        finishModelCardAccessibility(item,card);
        card.setOnClickListener(v->activateTile(item));
        return card;
    }

    /** Full-width accessible model row. Uses the same selection and progress state as square cards. */
    private LinearLayout buildModelListRow(ModelTileCatalog.Tile item){
        boolean selected=WorkbenchVisualPolicy.activeModel(item.installed,item.id,currentModel);
        WorkbenchVisualPolicy.ModelStatus cardStatus=modelCardStatus(item,selected);
        int ink=tileTextColor(selected),secondary=tileMutedColor(selected);
        LinearLayout card=column();
        card.setPadding(dp(13),dp(11),dp(13),dp(11));
        card.setMinimumHeight(dp(90));
        card.setBackground(tileBackground(selected));
        card.setClickable(true);
        card.setFocusable(true);
        card.setElevation(0);
        card.setSelected(selected);
        card.setContentDescription(modelCardAccessibility(item,cardStatus));
        registerModelDownloadAccessibility(item,card);
        TypedValue ripple=new TypedValue();
        if(getTheme().resolveAttribute(android.R.attr.selectableItemBackground,ripple,true)
                &&ripple.resourceId!=0)card.setForeground(getDrawable(ripple.resourceId));
        tilePressEffect(card);

        LinearLayout line=row();
        rowItem(line,OnHandGlyphs.tile(this,OnHandGlyphs.Kind.CHIP),0,10);
        LinearLayout body=column();
        TextView title=text(item.title,16,ink,true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        margin(title,body,0,3);
        ModelVariantCatalog.Variant remote=visibleVariants.get(item.id);
        String exact=remote==null?item.id:remote.label();
        TextView identifier=text(exact,12,secondary,false);
        identifier.setSingleLine(true);
        identifier.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        margin(identifier,body,0,4);
        TextView details=text(modelCardQuant(item)+" · "+modelCardSize(item),12,ink,true);
        details.setSingleLine(false);details.setEllipsize(null);
        margin(details,body,0,2);
        TextView provenance=text(modelCardProvider(item)+benchmarkLabel(item.id),11,secondary,false);
        provenance.setSingleLine(false);provenance.setEllipsize(null);
        margin(provenance,body,0,0);
        rowItem(line,body,1,8);

        TextView chevron=OnHandGlyphs.tile(this,OnHandGlyphs.Kind.CHEVRON);
        rowItem(line,chevron,0,0);margin(line,card,0,6);
        AdaptiveAnswerActions badges=new AdaptiveAnswerActions(this);
        TextView status=modelStatusBadge(cardStatus,false);
        status.setSingleLine(false);status.setEllipsize(null);
        badges.addView(status,lp(-2,-2));
        if(item.featured){
            TextView recommended=text(getString(R.string.model_recommend_mark),11,bubbleInk(),true);
            recommended.setPadding(dp(10),dp(5),dp(10),dp(5));recommended.setBackground(bg(BUBBLE,10));
            badges.addView(recommended,lp(-2,-2));
        }
        card.addView(badges,lp(-1,-2));tileStatusLabels.put(item.id,status);

        ProgressBar progress=new ProgressBar(this,null,
            android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        boolean ongoing=item.id.equals(downloadingCardId)&&pullBusy;
        progress.setVisibility(ongoing?View.VISIBLE:View.GONE);
        if(ongoing){
            progress.setIndeterminate(downloadingPercent<0);
            if(downloadingPercent>=0)progress.setProgress(downloadingPercent);
        }
        margin(progress,card,7,0);
        tileDownloadBars.put(item.id,progress);
        margin(modelCardActionHint(item,selected),card,4,0);
        finishModelCardAccessibility(item,card);
        card.setOnClickListener(v->activateTile(item));
        return card;
    }

    private void updateTileDownloadProgress(){
        if(!pullBusy||downloadingModel.isEmpty())return;
        TextView status=tileStatusLabels.get(downloadingCardId);
        if(status!=null){
            String next=modelDownloadStatusLabel();
            if(!TextUtils.equals(status.getText(),next))status.setText(next);
        }
        Runnable refreshAccessibility=tileDownloadAccessibility.get(downloadingCardId);
        if(refreshAccessibility!=null)refreshAccessibility.run();
        ProgressBar bar=tileDownloadBars.get(downloadingCardId);
        if(bar!=null){
            bar.setVisibility(View.VISIBLE);
            bar.setIndeterminate(downloadingPercent<0);
            if(downloadingPercent>=0)bar.setProgress(downloadingPercent);
        }
    }

    /** Search both providers concurrently; render each provider as soon as it resolves. */
    private void onModelSearchChanged(String nextValue){
        onModelSearchChanged(nextValue,false);
    }
    private void onModelSearchChanged(String nextValue,boolean forceRefresh){
        long sequence=++onlineSearchSerial;
        if(onlineSearchRunnable!=null)ui.removeCallbacks(onlineSearchRunnable);
        onlineSearchWorkers.cancel();
        onlineSearchRunnable=null;
        onlineSearchError="";onlineSearchPending=false;
        String query=nextValue==null?"":nextValue.trim();
        String provider=selectedSource;
        searchParts.clear();searchFailures.clear();expandedGroups.clear();
        searchRequestsRemaining=0;
        String queryKey=query.toLowerCase(Locale.ROOT);
        if(!queryKey.equals(lastModelSearchQuery)){
            selectedModelFamily="전체 모델";selectedQuantization="전체 양자화";
            lastModelSearchQuery=queryKey;
        }
        if(query.isEmpty())loadRecommendedVariants(false);
        if(query.length()>=2&&query.length()<=120){
            long now=android.os.SystemClock.elapsedRealtime();
            if(!"Hugging Face에서 찾기".equals(provider)){
                List<ModelVariantCatalog.Variant> cached=searchCache.get(ModelSearchCache.key("Ollama",query),now);
                if(cached!=null)searchParts.put("Ollama",cached);
                if(forceRefresh||cached==null)searchRequestsRemaining++;
            }
            if(!"Ollama에서 찾기".equals(provider)){
                List<ModelVariantCatalog.Variant> cached=searchCache.get(ModelSearchCache.key("Hugging Face",query),now);
                if(cached!=null)searchParts.put("Hugging Face",cached);
                if(forceRefresh||cached==null)searchRequestsRemaining++;
            }
        }
        onlineSearchPending=searchRequestsRemaining>0;
        rebuildSearchParts();
        populateModelFilters();updateModelSearchStatus();renderInstalledModels();
        if(!onlineSearchPending)return;
        boolean needOllama=!"Hugging Face에서 찾기".equals(provider)&&
            (forceRefresh||!searchParts.containsKey("Ollama"));
        boolean needHf=!"Ollama에서 찾기".equals(provider)&&
            (forceRefresh||!searchParts.containsKey("Hugging Face"));
        onlineSearchRunnable=()->{
            if(isDestroyed()||sequence!=onlineSearchSerial)return;
            Object cacheEpoch=searchCache.writeEpoch();
            onlineSearchWorkers.replace(
                needOllama?()->fetchSearchSource(sequence,query,"Ollama",cacheEpoch):null,
                needHf?()->fetchSearchSource(sequence,query,"Hugging Face",cacheEpoch):null);
        };
        ui.postDelayed(onlineSearchRunnable,450);
    }
    private void fetchSearchSource(long sequence,String query,String provider,Object cacheEpoch){
        List<ModelVariantCatalog.Variant> ready=Collections.emptyList();
        String error="";
        try{
            ModelVariantCatalog.SearchBatch batch="Ollama".equals(provider)?
                ModelVariantCatalog.searchOllamaDetailed(query):HuggingFaceCatalog.searchVariantsDetailed(query);
            ready=batch.values;
            if(!batch.complete())error=provider+": "+getString(R.string.search_partial_lookup,batch.failedLookups);
        }catch(Exception ex){
            error=provider+": "+UiText.error(this,ex.getMessage()==null?"연결 오류":ex.getMessage());
        }
        if(Thread.currentThread().isInterrupted())return;
        final List<ModelVariantCatalog.Variant> result=ready;final String failure=error;
        ui.post(()->{
            if(isFinishing()||isDestroyed()||sequence!=onlineSearchSerial)return;
            if(failure.isEmpty()){
                searchParts.put(provider,result);
                // Cache only the active query and complete provider results.
                if(foreground)searchCache.putIfCurrent(cacheEpoch,ModelSearchCache.key(provider,query),result,android.os.SystemClock.elapsedRealtime());
            }else{
                if(!result.isEmpty())searchParts.put(provider,result);
                searchFailures.add(failure);
            }
            searchRequestsRemaining=Math.max(0,searchRequestsRemaining-1);
            onlineSearchPending=searchRequestsRemaining>0;
            onlineSearchError=android.text.TextUtils.join(" / ",searchFailures);
            rebuildSearchParts();
            populateModelFilters();updateModelSearchStatus();
            animateNextTileUpdate=true;renderInstalledModels();
        });
    }
    private void rebuildSearchParts(){
        onlineVariants.clear();
        java.util.Set<String> ids=new java.util.HashSet<>();
        for(List<ModelVariantCatalog.Variant> source:searchParts.values())
            for(ModelVariantCatalog.Variant v:source)
                if(ids.add(v.id().toLowerCase(Locale.ROOT)))onlineVariants.add(v);
    }
    private void updateModelSearchStatus(){
        if(modelSearchStatus==null)return;
        String query=modelFilter==null?"":modelFilter.getText().toString().trim();
        if(query.isEmpty()){
            modelSearchStatus.setText(recommendationLoading?getString(R.string.search_check_sizes):
                !recommendationError.isEmpty()?getString(R.string.search_recommend_fail):getString(R.string.search_estimate_notice));
        }else if(query.length()<2)modelSearchStatus.setText(getString(R.string.search_min_chars));
        else if(query.length()>120)modelSearchStatus.setText(getString(R.string.search_max_chars));
        else if(onlineSearchPending)modelSearchStatus.setText(getString(R.string.search_pending_count,filterDisplay(selectedSource),onlineVariants.size()));
        else modelSearchStatus.setText(getString(R.string.search_result_count,onlineVariants.size(),
            onlineSearchError.isEmpty()?getString(R.string.search_unknown_last):getString(R.string.search_error_retry,onlineSearchError)));
    }
    private List<ModelTileCatalog.Tile> allSearchTiles(String query){
        List<ModelTileCatalog.Tile> tiles=new ArrayList<>();
        visibleVariants.clear();
        java.util.Set<String> seen=new java.util.HashSet<>();
        Map<String,ModelVariantCatalog.Variant> best=bestQuantizations(onlineVariants);
        for(ModelVariantCatalog.Variant v:onlineVariants){
            if(!seen.add(v.id().toLowerCase(Locale.ROOT)))continue;
            visibleVariants.put(v.id(),v);
            tiles.add(new ModelTileCatalog.Tile(v.id(),v.hf()?v.model:ModelTileCatalog.familyName(v.model),
                v.source+" · "+v.label(),variantQuant(v),variantBytes(v),variantInstalled(v),best.get(v.group())==v));
        }
        for(String name:knownModels){
            String meta=modelMetadata.getOrDefault(name,"로컬 모델");
            String quant=modelQuantization.getOrDefault(name,"미확인");
            if(!ModelListFilter.matches(name,meta,quant,query,"전체 모델","전체 양자화"))continue;
            if(!seen.add(name.toLowerCase(Locale.ROOT)))continue;
            tiles.add(new ModelTileCatalog.Tile(name,ModelTileCatalog.familyName(name),"이 기기에 설치됨",
                quant,modelBytes.getOrDefault(name,0L),true,false));
        }
        return tiles;
    }
    private double tileScore(ModelTileCatalog.Tile item){
        ModelVariantCatalog.Variant v=visibleVariants.get(item.id);
        return modelScore(item.id,item.bytes,item.quantization,v!=null&&v.hf(),item.installed);
    }
    private void sortTiles(List<ModelTileCatalog.Tile> shown){
        Map<String,Double> scores=new HashMap<>();
        if("추천 순".equals(selectedSort))for(ModelTileCatalog.Tile item:shown)scores.put(item.id,tileScore(item));
        shown.sort((a,b)->{
            int c;
            if("용량 작은 순".equals(selectedSort))c=ModelVariantCatalog.compareSize(a.bytes,b.bytes,false);
            else if("용량 큰 순".equals(selectedSort))c=ModelVariantCatalog.compareSize(a.bytes,b.bytes,true);
            else if("이름 순".equals(selectedSort))c=a.title.compareToIgnoreCase(b.title);
            else c=Double.compare(scores.get(a.id),scores.get(b.id));
            return c!=0?c:a.id.compareToIgnoreCase(b.id);
        });
    }

    private String groupKey(ModelTileCatalog.Tile item){
        ModelVariantCatalog.Variant v=visibleVariants.get(item.id);
        return v!=null?ModelGroupings.key(v):ModelGroupings.localKey(item.id);
    }
    private void renderGroupedSearch(List<ModelTileCatalog.Tile> sorted){
        Map<String,List<ModelTileCatalog.Tile>> groups=new java.util.LinkedHashMap<>();
        for(ModelTileCatalog.Tile item:sorted)
            groups.computeIfAbsent(groupKey(item),key->new ArrayList<>()).add(item);
        for(Map.Entry<String,List<ModelTileCatalog.Tile>> section:groups.entrySet()){
            List<ModelTileCatalog.Tile> items=section.getValue();
            if(items.size()==1){
                LinearLayout single=buildModelListRow(items.get(0));
                margin(single,modelRows,0,8);
                continue;
            }
            String id=section.getKey();
            boolean opened=expandedGroups.contains(id);
            ModelTileCatalog.Tile best=items.get(0);
            for(ModelTileCatalog.Tile item:items)
                if(tileScore(item)<tileScore(best))best=item;
            LinearLayout heading=row();
            heading.setPadding(dp(12),dp(11),dp(12),dp(11));
            heading.setBackground(bg(CARD,14));
            heading.setElevation(0);
            heading.setClickable(true);heading.setFocusable(true);
            LinearLayout details=column();
            TextView label=text(best.title,15,WHITE,true);
            label.setSingleLine(true);label.setEllipsize(TextUtils.TruncateAt.END);
            margin(label,details,0,4);
            String source=section.getKey().startsWith("hf:")?"Hugging Face":"Ollama";
            String metadata=getString(R.string.model_group_count,items.size())+" · "+filterDisplay(best.quantization)+" · "+
                (best.bytes>0?installedSize(best.bytes):getString(R.string.storage_unknown))+" · "+source;
            if(items.stream().anyMatch(t->t.id.equals(downloadingCardId)&&pullBusy))
                metadata+=" · "+getString(R.string.model_downloading);
            TextView info=text(metadata,11,MUTED,false);
            info.setSingleLine(true);info.setEllipsize(TextUtils.TruncateAt.END);
            margin(info,details,0,0);
            rowItem(heading,details,1,6);
            TextView arrow=text(opened?"⌄":"›",22,MUTED,false);
            arrow.setGravity(Gravity.CENTER);
            rowItem(heading,arrow,0,0);
            heading.setContentDescription(getString(R.string.model_group_access,best.title,items.size(),getString(opened?R.string.collapse:R.string.expand)));
            heading.setOnClickListener(v->{
                if(!expandedGroups.add(id))expandedGroups.remove(id);
                renderInstalledModels();
            });
            tilePressEffect(heading);
            margin(heading,modelRows,0,opened?5:9);
            if(!opened)continue;
            if(modelListView){
                for(ModelTileCatalog.Tile item:items){
                    LinearLayout row=buildModelListRow(item);
                    LinearLayout.LayoutParams p=lp(-1,-2);
                    p.leftMargin=dp(10);p.bottomMargin=dp(6);
                    modelRows.addView(row,p);
                }
            }else{
                int space=modelRows.getWidth()-dp(10);
                if(space<=0)space=Math.max(1,getResources().getDisplayMetrics().widthPixels-dp(46));
                int gap=dp(8),minCard=modelCardMinimumPx(),columns=ModelVariantCatalog.columns(space,minCard,gap);
                int sidePx=Math.max(1,(space-gap*(columns-1))/columns);
                int sideDp=Math.round(sidePx/getResources().getDisplayMetrics().density);
                for(int pos=0;pos<items.size();pos+=columns){
                    LinearLayout groupRow=row();
                    groupRow.setGravity(Gravity.START|Gravity.TOP);
                    for(int c=0;c<columns&&pos+c<items.size();c++){
                        LinearLayout card=buildModelTile(items.get(pos+c),sideDp);
                        card.setMinimumHeight(WorkspaceLayoutPolicy.modelCardHeightPx(sidePx,minCard));
                        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(sidePx,ViewGroup.LayoutParams.WRAP_CONTENT);
                        if(c>0)p.leftMargin=gap;
                        groupRow.addView(card,p);
                    }
                    LinearLayout.LayoutParams p=lp(-1,-2);
                    p.leftMargin=dp(10);p.bottomMargin=dp(6);
                    modelRows.addView(groupRow,p);
                }
            }
        }
        updateTileDownloadProgress();
    }

    private void renderInstalledModels() {
        refreshModelFilterLabels();
        if(modelRows==null)return;
        modelRows.removeAllViews();
        tileStatusLabels.clear();
        tileDownloadAccessibility.clear();
        tileDownloadBars.clear();
        String filter=modelFilter==null?"":modelFilter.getText().toString().trim();
        boolean searching=!filter.isEmpty();
        List<ModelTileCatalog.Tile> all=searching?
            allSearchTiles(filter):deviceRecommendedTiles();
        List<ModelTileCatalog.Tile> shown=new ArrayList<>();
        for(ModelTileCatalog.Tile item:all){
            if(searching){
                if(ModelListFilter.matches(item.id,item.description+" "+item.title,item.quantization,"",
                    selectedModelFamily,selectedQuantization))shown.add(item);
            }else{
                String description=modelMetadata.getOrDefault(item.id,
                    item.description+" · "+installedSize(item.bytes));
                if(ModelListFilter.matches(item.id,description+" "+item.title,
                        modelQuantization.getOrDefault(item.id,item.quantization),
                        filter,selectedModelFamily,selectedQuantization))
                    shown.add(item);
            }
        }
        sortTiles(shown);
        if(modelListHeader!=null)
            modelListHeader.setText(searching?
                getString(R.string.model_result_header,shown.size(),filterDisplay(selectedSort)):
                getString(R.string.model_recommended_header,shown.size()));
        if(shown.isEmpty()){
            String emptyMessage=searching?
                (onlineSearchPending?getString(R.string.model_online_searching):
                getString(filter.length()<2?R.string.model_no_local_match:R.string.model_no_match)):
                getString(all.isEmpty()?R.string.model_no_safe:R.string.model_no_filtered);
            TextView empty=text(emptyMessage,
                14,MUTED,false);
            empty.setPadding(dp(16),dp(22),dp(16),dp(22));
            empty.setBackground(bg(CARD,14));
            margin(empty,modelRows,0,8);
            return;
        }

        boolean reveal=animateNextTileUpdate&&animationsEnabled();
        animateNextTileUpdate=false;
        if(searching){
            renderGroupedSearch(shown);
            return;
        }
        if(modelListView){
            for(int pos=0;pos<shown.size();pos++){
                LinearLayout item=buildModelListRow(shown.get(pos));
                margin(item,modelRows,0,8);
                if(reveal&&pos<6){
                    item.setAlpha(0f);
                    item.setTranslationY(dp(6));
                    item.animate().alpha(1f).translationY(0f)
                        .setDuration(170).setStartDelay(Math.min(120,pos*20))
                        .setInterpolator(new DecelerateInterpolator()).start();
                }
            }
            updateTileDownloadProgress();
            return;
        }
        int available=modelRows.getWidth();
        if(available<=0)available=Math.max(dp(120),getResources().getDisplayMetrics().widthPixels-dp(32));
        int gap=dp(10),minCard=modelCardMinimumPx();
        int columns=ModelVariantCatalog.columns(available,minCard,gap);
        int sidePx=Math.max(1,(available-gap*(columns-1))/columns);
        int sideDp=Math.max(1,(int)(sidePx/getResources().getDisplayMetrics().density));
        for(int pos=0;pos<shown.size();pos+=columns){
            LinearLayout group=row();
            group.setGravity(Gravity.TOP|Gravity.START);
            for(int col=0;col<columns;col++){
                if(pos+col>=shown.size())break;
                ModelTileCatalog.Tile item=shown.get(pos+col);
                LinearLayout tile=buildModelTile(item,sideDp);
                tile.setMinimumHeight(WorkspaceLayoutPolicy.modelCardHeightPx(sidePx,minCard));
                LinearLayout.LayoutParams tileParams=new LinearLayout.LayoutParams(sidePx,ViewGroup.LayoutParams.WRAP_CONTENT);
                if(col>0)tileParams.leftMargin=gap;
                group.addView(tile,tileParams);
                if(reveal&&pos+col<6){
                    tile.setAlpha(0f);
                    tile.setTranslationY(dp(8));
                    tile.animate().alpha(1f).translationY(0f)
                        .setDuration(185).setStartDelay(Math.min(100,(pos+col)*18))
                        .setInterpolator(new DecelerateInterpolator()).start();
                }
            }
            margin(group,modelRows,0,10);
        }
        updateTileDownloadProgress();
    }

    /** The title returns to an empty local home; only the subtitle selects models. */
    private void openHomeFromHeader(){
        if(!foreground||guestOnly||isFinishing()||isDestroyed())return;
        if(isUiBusy()){toast(getString(R.string.busy));return;}
        closeWorkbench();
        if(cloudMode)returnToLocal();
        // Keep an unsent draft when already on the empty home.
        if(historyReadable&&history.length()==0&&pendingLocalPrompt.isEmpty()){
            showTab(0);return;
        }
        // Reuse normal new-chat navigation, retaining the previous history and draft.
        newChat();
    }
    private void openHeaderModelPicker(){
        if(activeTab!=0||cloudMode||guestOnly||!foreground)return;
        if(isUiBusy()){toast(getString(R.string.model_wait));return;}
        if(knownModels.isEmpty()){showTab(1);return;}
        showAllInstalledModels();
    }
    private void showAllInstalledModels() {
        if(isUiBusy()||guestOnly||cloudMode||!foreground){toast(getString(R.string.busy));return;}
        if(knownModels.isEmpty()){
            toast(getString(R.string.model_none_installed));
            return;
        }
        String[] entries=knownModels.toArray(new String[0]);
        int checked=java.util.Arrays.asList(entries).indexOf(currentModel);
        showCompactSettingsDialog(new AlertDialog.Builder(this)
            .setTitle(getString(R.string.model_picker))
            .setSingleChoiceItems(WorkbenchStyle.choiceRows(this,entries,checked),checked,(dialog,index)->{
                dialog.dismiss();
                if(isUiBusy()||guestOnly||cloudMode||!foreground){
                    toast(getString(R.string.busy));return;
                }
                if(index<0||index>=entries.length||!knownModels.contains(entries[index])){
                    toast(getString(R.string.model_none_installed));return;
                }
                if(!entries[index].equals(currentModel)){
                    if(voice!=null)voice.cancel();
                    selectModel(entries[index]);
                }
                showTab(0);
            })
            .setNegativeButton(getString(R.string.close),null));
    }

    boolean isActiveLocalModel(String tag){return WorkbenchVisualPolicy.activeModel(knownModels.contains(tag),tag,currentModel);}
    private void selectModel(String name) {
        if(isUiBusy()||!knownModels.contains(name))return;
        saveLocalDraft();
        currentModel=name;
        getPreferences(MODE_PRIVATE).edit().putString("model",name).apply();
        loadHistory();renderHistory();renderInstalledModels();
        if(activeTab==3)refreshDiagnosticViews();
    }

    private void pullModel() {
        String model = modelInput.getText().toString().trim();
        if (model.isEmpty() || !model.matches("[a-zA-Z0-9][a-zA-Z0-9._:/-]{0,119}")) {
            toast(getString(R.string.model_tag_invalid)); return;
        }
        if (isUiBusy()) {
            toast(getString(R.string.busy));return;
        }
        confirmDownload(model);
    }

    private long downloadEstimate(String model){
        long bytes=modelBytes.getOrDefault(model,0L);
        if(bytes<=0)for(ModelVariantCatalog.Variant v:onlineVariants)if(!v.hf()&&v.model.equals(model)){bytes=v.bytes;break;}
        if(bytes<=0)for(ModelVariantCatalog.Variant v:recommendedVariants)
            if(!v.hf()&&v.model.equals(model)){bytes=v.bytes;break;}
        return Math.max(0L,bytes);
    }
    private boolean hasDownloadStorage(long bytes){
        long availableBytes;
        try{availableBytes=new StatFs(getFilesDir().getAbsolutePath()).getAvailableBytes();}
        catch(Exception e){availableBytes=-1;}
        if(availableBytes>=0&&bytes>0&&!ModelDownloadBudget.enough(availableBytes,bytes)){
            new AlertDialog.Builder(this).setTitle(getString(R.string.storage_low))
                .setMessage(getString(R.string.storage_required,installedSize(ModelDownloadBudget.requiredBytes(bytes)),installedSize(availableBytes)))
                .setPositiveButton(R.string.ok,null).show();
            return false;
        }
        return true;
    }
    private void confirmDownload(String model){
        final long featuredBytes=downloadEstimate(model);
        if(!hasDownloadStorage(featuredBytes))return;
        long reserved=ModelDownloadBudget.requiredBytes(featuredBytes);
        String storageHint=featuredBytes>0?getString(R.string.download_storage_hint,installedSize(featuredBytes),installedSize(reserved)):getString(R.string.download_size_unknown);
        String memoryHint=featuredBytes>0?getString(R.string.download_ram_hint,suitabilityLabel(advise(model,featuredBytes/(1024.0*1024.0*1024.0)).suitability)):"\n";
        new AlertDialog.Builder(this)
            .setTitle(getString(R.string.download_data_title))
            .setMessage(getString(R.string.download_confirm_body,model,storageHint,memoryHint))
            .setNegativeButton(getString(R.string.cancel), null)
            .setPositiveButton(getString(R.string.download_confirm), (d,w) -> beginDownload(model,featuredBytes))
            .show();
    }

    private void beginDownload(String model,long reviewedBytes) {
        if(isUiBusy()){toast(getString(R.string.busy));return;}
        long currentBytes=downloadEstimate(model);
        if(ModelDownloadBudget.requiresReconfirmation(reviewedBytes,currentBytes)){
            confirmDownload(model);return;
        }
        if(!hasDownloadStorage(Math.max(reviewedBytes,currentBytes)))return;
        final boolean starting=!OllamaForegroundService.isRunning();
        if(starting){
            try{OllamaForegroundService.requestStart(this);}
            catch(Exception failure){toast(getString(R.string.server_start_failed,failure.getMessage()));return;}
        }
        // The exact user-approved model survives the cold start; no second confirmation or duplicate pull.
        final long serial=++pullSerial;
        pullBusy = true; pullCancelled = false; downloadStageLabel=0;
        lastFailedPullModel="";
        if(downloadRetryButton!=null)downloadRetryButton.setVisibility(View.GONE);
        downloadingModel=model;
        downloadingCardId=model;
        if(modelFilter.getText().toString().trim().isEmpty()){
            for(ModelTileCatalog.Tile card:deviceRecommendedTiles()){
                if(card.id.equalsIgnoreCase(model)||ModelVariantCatalog.stripQuant(card.id).equalsIgnoreCase(ModelVariantCatalog.stripQuant(model))){
                    downloadingCardId=card.id;break;
                }
            }
        }
        downloadingPercent=-1;
        animateNextTileUpdate=false;
        renderInstalledModels();  // Immediately show the accurate downloading tile.
        downloadProgress.setVisibility(View.VISIBLE);
        downloadProgress.setIndeterminate(true);
        ads.showBanner(downloadAdSlot);
        pullButton.setEnabled(false); pullButton.setAlpha(0.5f);
        cancelPullButton.setEnabled(true); cancelPullButton.setVisibility(View.VISIBLE);
        progressStatus.setText(starting?getString(R.string.download_server_wait):getString(R.string.download_prepare_model,model));
        io.execute(() -> {
            String error = null,confirmedTag=null;
            ModelDownloadBudget.TransferGate.Lease transfer=null;
            try {
                LocalStreamCancellation.check(()->pullCancelled);
                transfer=ModelDownloadBudget.tryTransfer();
                if(transfer==null)throw new java.io.IOException(getString(R.string.busy));
                OllamaHttp.awaitReady(()->pullCancelled);
                LocalStreamCancellation.check(()->pullCancelled);
                ui.post(()->{
                    if(isFinishing()||isDestroyed()||serial!=pullSerial||pullCancelled||!pullBusy)return;
                    progressStatus.setText(getString(R.string.download_prepare_model,model));
                });
                HttpURLConnection connection = OllamaHttp.newPullConnection(); pullConnection = connection;
                OllamaHttp.streamPull(connection, OllamaHttp.pullBody(model), item -> {
                    String status = item.optString("status", "진행 중");
                    long total = item.optLong("total", 0), completed = item.optLong("completed", 0);
                    String info=model+" · "+localizedLayerLabel(status,completed,total);
                    ui.post(() -> {
                        if(isFinishing()||isDestroyed()||serial!=pullSerial||pullCancelled||!pullBusy||!model.equals(downloadingModel))return;
                        progressStatus.setText(info);
                        downloadStageLabel=pullStageLabel(status);
                        downloadingPercent=downloadStageLabel==0?ModelDownloadBudget.layerPercent(completed,total):-1;
                        updateTileDownloadProgress();
                        if (downloadingPercent>=0) {
                            downloadProgress.setIndeterminate(false);
                            downloadProgress.setProgress(downloadingPercent);
                        } else {
                            downloadProgress.setIndeterminate(true);
                        }
                    });
                },()->pullCancelled);
                confirmedTag=OllamaHttp.confirmInstalledTag(model,()->pullCancelled);
            } catch (Exception ex) {
                InferenceSafetyPolicy.restoreInterrupt(ex);
                error=ex.getMessage()==null?ex.getClass().getSimpleName():ex.getMessage();
            } finally { pullConnection = null;if(transfer!=null)transfer.close(); }
            final String failure = error,verifiedTag=confirmedTag;
            ui.post(() -> {
                pullBusy = false; downloadStageLabel=0;
                if(isFinishing()||isDestroyed()||serial!=pullSerial)return;
                downloadingModel="";
                downloadingCardId="";
                downloadingPercent=-1;
                renderInstalledModels();
                pullButton.setEnabled(true); pullButton.setAlpha(1f);
                cancelPullButton.setEnabled(false); cancelPullButton.setVisibility(View.GONE);
                boolean confirming=!pullCancelled&&failure==null;
                progressStatus.setText(pullCancelled?getString(R.string.download_stopped):failure!=null?
                    getString(R.string.download_failed,UiText.error(this,failure)):
                    model+" · "+getString(R.string.pull_install_verifying));
                lastFailedPullModel=!pullCancelled&&failure!=null?model:"";
                if(downloadRetryButton!=null)
                    downloadRetryButton.setVisibility(lastFailedPullModel.isEmpty()?View.GONE:View.VISIBLE);
                downloadProgress.setIndeterminate(confirming);
                if(!confirming)downloadProgress.setVisibility(View.GONE);
                if(confirming){
                    refreshModels(()->{
                        if(serial!=pullSerial||pullCancelled)return;
                        String installed=ModelTileCatalog.resolveInstalledTag(model,knownModels);
                        if(!verifiedTag.equals(installed)){
                            progressStatus.setText(getString(R.string.download_failed,getString(R.string.model_install_unconfirmed)));
                            lastFailedPullModel=model;
                            if(downloadRetryButton!=null)downloadRetryButton.setVisibility(View.VISIBLE);
                            downloadProgress.setIndeterminate(false);
                            downloadProgress.setVisibility(View.GONE);
                            return;
                        }
                        progressStatus.setText(getString(R.string.download_completed,installed));
                        downloadProgress.setIndeterminate(false);
                        downloadProgress.setProgress(100);
                        new AlertDialog.Builder(this).setTitle(getString(R.string.model_ready))
                            .setMessage(getString(R.string.download_ready_message,installed))
                            .setNegativeButton(getString(R.string.stay_models), null)
                            .setPositiveButton(getString(R.string.start_chat), (d,w) -> {
                                if(serial!=pullSerial||isUiBusy()||!knownModels.contains(installed)){toast(getString(R.string.need_model));return;}
                                selectModel(installed);showTab(0);
                            }).show();
                    },()->{
                        if(serial!=pullSerial||pullCancelled)return;
                        progressStatus.setText(getString(R.string.model_install_unconfirmed));
                        downloadProgress.setIndeterminate(false);
                        downloadProgress.setVisibility(View.GONE);
                    });
                }
            });
        });
    }

    private String sessionKey() { return "active_chat_" + currentModel; }
    private String currentSessionId() {
        String id = getPreferences(MODE_PRIVATE).getString(sessionKey(), "");
        if (id.isEmpty()) {
            id = freshSessionId();
            getPreferences(MODE_PRIVATE).edit().putString(sessionKey(), id).apply();
        }
        return id;
    }
    private String listKey() { return "chat_list_" + currentModel; }
    private String historyKey() { return "chat_v4_" + currentModel + "_" + currentSessionId(); }
    private String freshSessionId(){
        long id=System.currentTimeMillis();
        android.content.SharedPreferences prefs=getPreferences(MODE_PRIVATE);
        while(prefs.contains("chat_v4_"+currentModel+"_"+id)||Long.toString(id).equals(prefs.getString(sessionKey(),"")))id++;
        return Long.toString(id);
    }
    private String draftKey(String scope){return "chat_draft_v1_"+scope;}
    private boolean ownsLoadedScope(){
        return !loadedHistoryScope.isEmpty()&&loadedHistoryScope.equals(historyKey());
    }
    private boolean originalStillStored(String scope,String original)throws Exception{
        return new JSONArray(getPreferences(MODE_PRIVATE).getString(scope,"[]")).toString().equals(original);
    }
    private void persistLocalDraft(String scope,String session,String prompt)throws Exception{
        if(!ownsLoadedScope()||!scope.equals(loadedHistoryScope)||!historyReadable||
            !originalStillStored(scope,history.toString()))throw new IllegalStateException("Chat scope changed");
        android.content.SharedPreferences prefs=getPreferences(MODE_PRIVATE);
        JSONArray index=indexWith(session,shortTitle(prompt));
        android.content.SharedPreferences.Editor change=prefs.edit().putString(draftKey(scope),prompt)
            .putString(listKey(),index.toString());
        if(!prefs.contains(scope))change.putString(scope,history.toString());
        change.apply();
    }
    private void saveLocalDraft(){
        if(guestOnly||chatInput==null||currentModel.isEmpty()||!historyReadable||!ownsLoadedScope())return;
        String text=chatBusy?pendingLocalPrompt:chatInput.getText().toString();
        if(text.length()>LocalChatTurns.MAX_PROMPT)return;
        try{
            if(!originalStillStored(loadedHistoryScope,history.toString()))return;
            if(text.isEmpty())getPreferences(MODE_PRIVATE).edit().remove(draftKey(loadedHistoryScope)).apply();
            else persistLocalDraft(loadedHistoryScope,currentSessionId(),text);
        }catch(Exception ignored){
            // Preserve existing records; do not replace a damaged index or a newer conversation.
        }
    }
    private void newChat() {
        if(cloudMode){if(cloudPanel!=null)cloudPanel.newChat();return;}
        if (isUiBusy()) { toast(getString(R.string.new_chat_busy)); return; }
        deepMode=false;refreshDeepMode();
        if(voice!=null)voice.cancel();
        saveLocalDraft();
        String id=freshSessionId();
        getPreferences(MODE_PRIVATE).edit().putString(sessionKey(),id)
            .putString("chat_v4_"+currentModel+"_"+id,"[]").apply();
        history=new JSONArray();historyReadable=true;
        loadedHistoryScope="chat_v4_"+currentModel+"_"+id;
        if(chatInput!=null)chatInput.setText("");
        renderHistory();
        showTab(0);
    }
    private static final class DrawerChat {
        final String model,id,title,excerpt;
        final boolean pinned;
        final int matchIndex;
        final long created;
        DrawerChat(String model,String id,String title,boolean pinned){this(model,id,title,pinned,"",-1);}
        DrawerChat(String model,String id,String title,boolean pinned,String excerpt,int matchIndex) {
            this.model=model;this.id=id;this.title=title;this.pinned=pinned;this.excerpt=excerpt;this.matchIndex=matchIndex;
            long timestamp=0;
            try {timestamp=Long.parseLong(id);}catch(Exception ignored){}
            created=timestamp;
        }
    }

    /** Preserve all preexisting model-specific histories; show them in one list. */
    private List<DrawerChat> allSavedConversations(){
        List<DrawerChat> result=new ArrayList<>();
        Map<String,?> prefs=getPreferences(MODE_PRIVATE).getAll();
        for(Map.Entry<String,?> entry:prefs.entrySet()){
            String key=entry.getKey();
            if(!key.startsWith("chat_list_")||!(entry.getValue() instanceof String))continue;
            String model=key.substring("chat_list_".length());
            try {
                JSONArray records=new JSONArray((String)entry.getValue());
                for(int i=0;i<records.length();i++){
                    JSONObject obj=records.optJSONObject(i);
                    if(obj==null)continue;
                    String id=obj.optString("id","");
                    if(id.isEmpty()||id.length()>70)continue;
                    String label=obj.optString("title",getString(R.string.chat));
                    result.add(new DrawerChat(model,id,label,obj.optBoolean("pinned",false)));
                }
            }catch(Exception ignored){}
        }
        Collections.sort(result,(a,b)->ChatOrganization.compare(a.pinned,a.created,a.model+"\0"+a.id,
            b.pinned,b.created,b.model+"\0"+b.id));
        return result;
    }

    private TextView drawerRow(String title,String subtitle,boolean active){
        // Conversation labels are single-line; metadata stays in accessibility descriptions.
        TextView t=text(title,14,WHITE,active);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(dp(12),dp(8),dp(10),dp(8));
        t.setMinHeight(dp(44));
        t.setBackground(bg(active?FIELD:BG,10));
        return t;
    }

    private void openSavedConversation(DrawerChat entry,Dialog drawer){
        if(isUiBusy()){
            toast(getString(R.string.busy));
            return;
        }
        if(!knownModels.contains(entry.model)){
            if(drawer!=null)drawer.dismiss();
            toast(getString(R.string.workspace_missing_model,entry.model));
            showTab(1);
            return;
        }
        if(cloudMode)returnToLocal();
        deepMode=false;refreshDeepMode();
        saveLocalDraft();
        if(!entry.model.equals(currentModel))selectModel(entry.model);
        if(!entry.model.equals(currentModel))return;
        getPreferences(MODE_PRIVATE).edit()
            .putString("active_chat_"+entry.model,entry.id).apply();
        loadHistory();renderHistory(entry.matchIndex<0);
        if(drawer!=null)drawer.dismiss();
        showTab(0);
        if(entry.matchIndex>=0&&messages!=null&&messageScroll!=null){
            View hit=messages.findViewWithTag("chat-message-"+entry.matchIndex);
            if(hit!=null){
                followWanted=false;final long revision=++scrollRevision;
                hit.post(()->{
                    if(revision!=scrollRevision||hit.getParent()!=messages||isFinishing()||isDestroyed())return;
                    programmaticScroll=true;
                    try{messageScroll.scrollTo(0,hit.getTop());}finally{programmaticScroll=false;}
                    refreshLatestButton();
                });
            }
        }
    }

    private boolean navigationListActive(LinearLayout list,Dialog drawer){
        return drawer!=null?drawer.isShowing():dockedSidebar!=null&&dockedChatList==list;
    }
    private void renderDrawerChats(LinearLayout list,Dialog drawer,List<DrawerChat> conversations,String query){
        final long serial=++chatSearchSerial;
        if(chatSearchTask!=null){chatSearchTask.cancel(true);chatSearchTask=null;}
        String search=LocalChatLibrary.query(query);
        if(search.isEmpty()){
            renderDrawerChatItems(list,drawer,conversations,true,conversations.size()>LocalChatLibrary.MAX_RESULTS,false);
            return;
        }
        list.removeAllViews();
        margin(text(getString(R.string.chat_search_working),13,MUTED,false),list,5,5);
        android.content.SharedPreferences prefs=getPreferences(MODE_PRIVATE);
        ui.postDelayed(()->{
            if(isFinishing()||isDestroyed()||serial!=chatSearchSerial||!navigationListActive(list,drawer))return;
            chatSearchTask=chatSearchIo.submit(()->{
                List<DrawerChat> found=new ArrayList<>();long total=0;boolean incomplete=false,limited=false;
                for(DrawerChat entry:conversations){
                    if(Thread.currentThread().isInterrupted())return;
                    DrawerChat hit=null;
                    if(LocalChatLibrary.matches(entry.title,search)||LocalChatLibrary.matches(entry.model,search))hit=entry;
                    else{
                        try{
                            String raw=prefs.getString("chat_v4_"+entry.model+"_"+entry.id,"[]");
                            if(raw.length()>LocalChatLibrary.MAX_SEARCH_CONVERSATION||
                               total+raw.length()>LocalChatLibrary.MAX_SEARCH_TOTAL){incomplete=true;continue;}
                            total+=raw.length();
                            JSONArray saved=new JSONArray(raw);
                            for(int i=0;i<saved.length();i++){
                                if(Thread.currentThread().isInterrupted())return;
                                JSONObject item=saved.optJSONObject(i);if(item==null)continue;
                                String content=item.optString("content","");
                                if(LocalChatLibrary.matches(content,search)){
                                    hit=new DrawerChat(entry.model,entry.id,entry.title,entry.pinned,LocalChatLibrary.excerpt(content,search),i);break;
                                }
                            }
                        }catch(Exception e){incomplete=true;}
                    }
                    if(hit!=null){
                        if(found.size()==LocalChatLibrary.MAX_RESULTS){limited=true;break;}
                        found.add(hit);
                    }
                }
                final boolean partial=incomplete,capped=limited;
                ui.post(()->{
                    if(isFinishing()||isDestroyed()||serial!=chatSearchSerial||
                        !navigationListActive(list,drawer))return;
                    renderDrawerChatItems(list,drawer,found,false,capped,partial);
                });
            });
        },180);
    }
    private void renderDrawerChatItems(LinearLayout list,Dialog drawer,List<DrawerChat> conversations,boolean emptyQuery,boolean limited,boolean incomplete){
        list.removeAllViews();
        int count=0;
        for(DrawerChat entry:conversations){
            if(count>=LocalChatLibrary.MAX_RESULTS)break;
            count++;
            boolean active=!cloudMode&&entry.model.equals(currentModel)&&entry.id.equals(
                getPreferences(MODE_PRIVATE).getString("active_chat_"+entry.model,""));
            String display=(entry.pinned?"★  ":"")+entry.title;
            TextView item=drawerRow(display,"",active);
            if(!entry.excerpt.isEmpty()){
                item.setSingleLine(false);item.setMaxLines(3);
                item.setText(display+"\n"+entry.excerpt);
            }
            item.setContentDescription(getString(R.string.workspace_chat_model,entry.title,entry.model)+
                (entry.pinned?" · "+getString(R.string.chat_pinned):"")+
                (entry.excerpt.isEmpty()?"":". "+entry.excerpt)+
                (active?" · "+getString(R.string.workspace_selected):""));
            item.setSelected(active);markDrawerAction(item);
            LinearLayout line=row();
            rowItem(line,item,1,3);
            Button manage=button("⋯",false);manage.setTextSize(19);
            manage.setMinimumWidth(dp(48));manage.setMinWidth(dp(48));manage.setMinimumHeight(dp(48));
            manage.setContentDescription(getString(R.string.chat_manage)+" · "+entry.title);
            rowItem(line,manage,0,0);
            LinearLayout.LayoutParams p=lp(-1,-2);p.bottomMargin=dp(3);list.addView(line,p);
            item.setOnClickListener(v->openSavedConversation(entry,drawer));
            manage.setOnClickListener(v->manageConversation(entry,drawer));
        }
        if(count==0){
            TextView empty=text(getString(emptyQuery?R.string.workspace_no_history:R.string.workspace_no_results),13,MUTED,false);
            empty.setPadding(dp(13),dp(19),dp(10),dp(12));list.addView(empty,lp(-1,-2));
        }
        if(limited)margin(text(getString(R.string.chat_search_limited),11,MUTED,false),list,6,5);
        if(incomplete)margin(text(getString(R.string.chat_search_partial),11,MUTED,false),list,5,5);
    }

    /** Only updates title/pin metadata in the existing per-model index, never chat content. */
    private void updateConversationMetadata(DrawerChat entry,String title,Boolean pin,Dialog drawer){
        if(guestOnly||isUiBusy())return;
        if(title!=null&&!ChatOrganization.validTitle(title)){toast(getString(R.string.chat_title_invalid));return;}
        try{
            android.content.SharedPreferences prefs=getPreferences(MODE_PRIVATE);
            String key="chat_list_"+entry.model,raw=prefs.getString(key,"[]");
            JSONArray index=new JSONArray(raw);
            JSONObject selected=null;
            for(int i=0;i<index.length();i++){
                JSONObject obj=index.optJSONObject(i);
                if(obj!=null&&entry.id.equals(obj.optString("id"))){
                    if(selected!=null)throw new IllegalStateException("Duplicate conversation ID");
                    selected=obj;
                }
            }
            if(selected==null)throw new IllegalStateException("Conversation no longer exists");
            if(title!=null)selected.put("title",ChatOrganization.title(title));
            if(pin!=null)selected.put("pinned",pin);
            if(!raw.equals(prefs.getString(key,"[]")))throw new IllegalStateException("Conversation list changed");
            prefs.edit().putString(key,index.toString()).apply();
            if(drawer!=null)drawer.dismiss();
            refreshChatHeader();toast(getString(R.string.chat_manage_done));
        }catch(Exception e){toast(getString(R.string.chat_manage_failed));}
    }
    private void manageConversation(DrawerChat entry,Dialog drawer){
        if(guestOnly||isUiBusy()){toast(getString(R.string.busy));return;}
        String[] choices={getString(R.string.chat_rename),getString(entry.pinned?R.string.chat_unpin:R.string.chat_pin)};
        new AlertDialog.Builder(this).setTitle(entry.title).setItems(choices,(d,w)->{
            if(isUiBusy()||isFinishing()||isDestroyed())return;
            if(w==1){updateConversationMetadata(entry,null,!entry.pinned,drawer);return;}
            EditText title=edit(getString(R.string.chat_title_hint),entry.title,false);
            title.setSingleLine(true);
            title.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(ChatOrganization.MAX_TITLE)});
            LinearLayout form=column();form.setPadding(dp(16),dp(6),dp(16),dp(6));form.addView(title,lp(-1,-2));
            AlertDialog dialog=new AlertDialog.Builder(this).setTitle(R.string.chat_rename).setView(form)
                .setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.ok,null).create();
            dialog.show();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                String value=title.getText().toString();
                if(!ChatOrganization.validTitle(value)){toast(getString(R.string.chat_title_invalid));return;}
                dialog.dismiss();updateConversationMetadata(entry,value,null,drawer);
            });
        }).setNegativeButton(R.string.cancel,null).show();
    }

    private void markDrawerAction(TextView item){
        item.setMinHeight(dp(48));item.setFocusable(true);item.setClickable(true);
        item.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            @Override public void onInitializeAccessibilityNodeInfo(View host,android.view.accessibility.AccessibilityNodeInfo info){
                super.onInitializeAccessibilityNodeInfo(host,info);
                info.setClassName(Button.class.getName());
            }
        });
    }
    private void paintDrawerDestination(TextView item,boolean active){
        WorkbenchVisualPolicy.Palette p=WorkbenchVisualPolicy.palette(activeThemeDark);
        item.setTextColor(active?bubbleInk():WHITE);
        item.setTypeface(Typeface.DEFAULT,active?Typeface.BOLD:Typeface.NORMAL);
        GradientDrawable normal=bg(active?BUBBLE:BG,14);
        if(active)normal.setStroke(dp(1),p.choiceBorder(true));
        GradientDrawable focused=bg(active?BUBBLE:BG,14);
        focused.setStroke(dp(2),p.focus);
        android.graphics.drawable.StateListDrawable states=new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},focused);
        states.addState(new int[]{},normal);
        item.setBackground(states);AdaptiveAnswerActions.feedback(item,14);
        item.setSelected(active);
        item.setContentDescription(WorkspaceChromePolicy.selectionDescription(item.getText().toString(),active,getString(R.string.workspace_selected)));
        OnHandGlyphs.refresh(item);
    }
    private TextView drawerNavigationItem(int destination,String title,OnHandGlyphs.Kind glyph){
        boolean active=WorkspaceChromePolicy.selectedDestination(activeTab,destination);
        TextView item=text(title,14,active?bubbleInk():WHITE,active);
        item.setSingleLine(false);item.setEllipsize(null);
        item.setPadding(dp(12),dp(8),dp(12),dp(8));
        OnHandGlyphs.accentLabel(item,glyph);
        paintDrawerDestination(item,active);
        markDrawerAction(item);
        return item;
    }

    private TextView drawerHelpItem(){
        TextView item=text(getString(R.string.help),14,WHITE,false);
        item.setMinHeight(dp(48));item.setPadding(dp(12),dp(8),dp(12),dp(8));
        item.setBackground(bg(BG,14));markDrawerAction(item);
        AdaptiveAnswerActions.feedback(item,14);return item;
    }

    /**
     * Shared on-demand sidebar: one scroll surface from new chat to Help.
     * The previous bottom navigation strip is intentionally removed.
     */
    private void showNavigationDrawer(){
        if(navigationDrawer!=null&&navigationDrawer.isShowing())return;
        Dialog drawer=new Dialog(this);
        drawer.requestWindowFeature(Window.FEATURE_NO_TITLE);
        navigationDrawer=drawer;
        ScrollView drawerScroll=buildNavigationSidebar(drawer);
        drawer.setContentView(drawerScroll,new ViewGroup.LayoutParams(-1,-1));
        drawerScroll.getChildAt(0).requestFocus();
        drawer.setOnDismissListener(d->{
            chatSearchSerial++;
            if(chatSearchTask!=null)chatSearchTask.cancel(true);
            if(navigationDrawer==drawer)navigationDrawer=null;
        });
        Window window=drawer.getWindow();
        if(window!=null){
            window.setBackgroundDrawable(new ColorDrawable(BG));
            window.setStatusBarColor(BG);
            window.setNavigationBarColor(BG);
            window.getDecorView().setSystemUiVisibility(lightTheme()?
                (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR):0);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.22f);
            window.setGravity(Gravity.START|Gravity.TOP);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            if(animationsEnabled())window.setWindowAnimations(R.style.AiPocketDrawerMotion);
        }
        drawer.show();
        drawerScroll.post(()->{if(drawer.isShowing())drawerScroll.requestApplyInsets();});
        if(window!=null){
            int available=getWindow().getDecorView().getWidth();
            if(available<=0)available=getResources().getDisplayMetrics().widthPixels;
            int width=dp(WorkspaceLayoutPolicy.drawerWidthDp(workspaceMode,(int)(available/getResources().getDisplayMetrics().density)));
            window.setLayout(Math.max(1,width),WindowManager.LayoutParams.MATCH_PARENT);
            window.setGravity(Gravity.START|Gravity.TOP);
        }
    }
    /** Exactly the same destinations, history search and actions for modal and docked presentations. */
    private ScrollView buildNavigationSidebar(Dialog drawer){
        ScrollView drawerScroll=new ScrollView(this);
        drawerScroll.setFillViewport(true);drawerScroll.setVerticalScrollBarEnabled(true);
        LinearLayout shell=column();
        drawerScroll.addView(shell,new ScrollView.LayoutParams(-1,-2));
        shell.setFocusableInTouchMode(true);
        shell.setBackgroundColor(BG);
        shell.setElevation(drawer==null?0:dp(2));
        // New conversation and close controls must clear the top status/cutout.
        shell.setPadding(dp(10),dp(14),dp(10),dp(10));
        if(drawer!=null)shell.setOnApplyWindowInsetsListener((view,insets)->{
            int top,bottom,left=0,right=0,ime=0;
            if(Build.VERSION.SDK_INT>=30){
                android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.statusBars()|
                    WindowInsets.Type.navigationBars()|WindowInsets.Type.displayCutout());
                top=bars.top;bottom=bars.bottom;left=bars.left;right=bars.right;
                if(insets.isVisible(WindowInsets.Type.ime()))ime=insets.getInsets(WindowInsets.Type.ime()).bottom;
            }else{
                top=insets.getSystemWindowInsetTop();
                bottom=insets.getSystemWindowInsetBottom();
            }
            boolean edge=Build.VERSION.SDK_INT>=35;
            int extraTop=edge?top:0,extraBottom=edge?Math.max(bottom,ime):0;
            int safeLeft=dp(10)+(edge?left:0),safeRight=dp(10)+(edge?right:0);
            if(view.getPaddingLeft()!=safeLeft||view.getPaddingRight()!=safeRight||
                view.getPaddingTop()!=dp(14)+extraTop||view.getPaddingBottom()!=dp(10)+extraBottom)
                view.setPadding(safeLeft,dp(14)+extraTop,safeRight,dp(10)+extraBottom);
            return insets;
        });

        // No duplicate app title: the new-chat and close actions share the first row.
        LinearLayout heading=row();
        TextView newChatItem=drawerRow(getString(R.string.new_chat),"",false);
        newChatItem.setMinHeight(dp(48));markDrawerAction(newChatItem);
        OnHandGlyphs.accentLabel(newChatItem,OnHandGlyphs.Kind.PLUS);
        rowItem(heading,newChatItem,1,4);
        Button close=button("×",false);
        close.setTextSize(20);
        close.setContentDescription(getString(R.string.drawer_close));
        close.setMinWidth(dp(48));close.setMinimumWidth(dp(48));
        rowItem(heading,close,0,0);
        close.setOnClickListener(v->{if(drawer!=null)drawer.dismiss();else setDockedSidebarRequested(false);});
        heading.setMinimumHeight(dp(48));
        margin(heading,shell,0,8);
        newChatItem.setOnClickListener(v->{
            if(chatBusy){toast(getString(R.string.new_chat_busy));return;}
            if(drawer!=null)drawer.dismiss();
            newChat();
        });

        EditText search=edit(getString(R.string.chat_search_content),"",false);
        search.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(LocalChatLibrary.MAX_QUERY)});
        search.setSingleLine(true);
        search.setMinHeight(dp(44));
        margin(search,shell,0,9);
        margin(text(getString(R.string.recent_chats),12,MUTED,true),shell,0,5);
        LinearLayout chatList=column();
        chatList.setPadding(dp(0),dp(0),dp(2),dp(8));
        // History and every destination belong to the same scroll view.
        shell.addView(chatList,lp(-1,-2));
        if(drawer==null){dockedChatList=chatList;dockedChatSearch=search;}
        renderDrawerChats(chatList,drawer,allSavedConversations(),"");
        search.addTextChangedListener(new TextWatcher(){
            @Override public void beforeTextChanged(CharSequence s,int st,int count,int after){}
            @Override public void onTextChanged(CharSequence s,int st,int before,int count){
                renderDrawerChats(chatList,drawer,allSavedConversations(),s.toString());
            }
            @Override public void afterTextChanged(Editable s){}
        });

        // Short content fills the viewport; overflowing content scrolls to the last item.
        shell.addView(new View(this),new LinearLayout.LayoutParams(-1,0,1f));
        View separator=new View(this);
        separator.setBackgroundColor(FIELD);
        LinearLayout.LayoutParams separatorParams=lp(-1,1);
        separatorParams.topMargin=dp(4);
        separatorParams.bottomMargin=dp(6);
        shell.addView(separator,separatorParams);

        TextView models=drawerNavigationItem(1,getString(R.string.models),OnHandGlyphs.Kind.CHIP);
        TextView settings=drawerNavigationItem(2,getString(R.string.settings),OnHandGlyphs.Kind.SETTINGS);
        TextView diagnostics=drawerNavigationItem(3,getString(R.string.devices),OnHandGlyphs.Kind.DEVICE);
        margin(models,shell,0,3);
        margin(settings,shell,0,3);
        margin(diagnostics,shell,0,7);
        if(drawer==null)dockedDestinations=new TextView[]{models,settings,diagnostics};
        models.setOnClickListener(v->{if(drawer!=null)drawer.dismiss();showTab(1);});
        settings.setOnClickListener(v->{if(drawer!=null)drawer.dismiss();showTab(2);});
        diagnostics.setOnClickListener(v->{if(drawer!=null)drawer.dismiss();showTab(3);});
        TextView help=drawerHelpItem();margin(help,shell,0,0);
        help.setOnClickListener(v->{if(drawer!=null)drawer.dismiss();showHelp();});

        return drawerScroll;
    }

    private void ensureSessionListed(String firstMessage) {
        try {
            String id = currentSessionId();
            JSONArray sessions = new JSONArray(getPreferences(MODE_PRIVATE).getString(listKey(), "[]"));
            for (int i = 0; i < sessions.length(); i++)
                if (id.equals(sessions.getJSONObject(i).optString("id"))) return;
            String title = LocalChatLibrary.shortTitle(firstMessage);
            JSONArray newer = new JSONArray();
            newer.put(new JSONObject().put("id", id).put("title", title));
            for (int i = 0; i < sessions.length(); i++) newer.put(sessions.get(i));
            getPreferences(MODE_PRIVATE).edit().putString(listKey(), newer.toString()).apply();
        } catch (Exception ignored) { }
    }
    private void loadHistory() {
        clearAttachmentStatus();
        String nextScope=historyKey();
        if(voice!=null&&!nextScope.equals(loadedHistoryScope))voice.cancel();
        loadedHistoryScope=nextScope;
        if (!getPreferences(MODE_PRIVATE).contains(loadedHistoryScope)) {
            String legacy = getPreferences(MODE_PRIVATE).getString("chat_" + currentModel, "[]");
            if (!"[]".equals(legacy)) {
                getPreferences(MODE_PRIVATE).edit().putString(historyKey(), legacy).apply();
                try {
                    JSONArray previous = new JSONArray(legacy);
                    if (previous.length() > 0 && previous.optJSONObject(0) != null)
                        ensureSessionListed(previous.optJSONObject(0).optString("content",getString(R.string.legacy_chat_title)));
                } catch (Exception ignored) { }
            }
        }
        historyReadable=true;
        try { history = new JSONArray(getPreferences(MODE_PRIVATE).getString(loadedHistoryScope, "[]")); }
        catch (Exception ignored) { history = new JSONArray();historyReadable=false; }
        if(chatInput!=null){
            try{chatInput.setText(getPreferences(MODE_PRIVATE).getString(draftKey(loadedHistoryScope),""));}
            catch(Exception ignored){chatInput.setText("");}
        }
    }
    private static List<LocalChatTurns.Message> localMessages(JSONArray raw){
        List<LocalChatTurns.Message> out=new ArrayList<>();
        for(int i=0;i<raw.length();i++){
            JSONObject item=raw.optJSONObject(i);
            out.add(item==null?null:new LocalChatTurns.Message(item.optString("role",""),item.optString("content","")));
        }
        return out;
    }
    private static JSONArray modelContext(JSONArray source,String prompt)throws Exception{
        JSONArray request=new JSONArray();
        for(LocalChatTurns.Message item:LocalChatTurns.request(localMessages(source),prompt))
            request.put(new JSONObject().put("role",item.role).put("content",item.content));
        return request;
    }
    private static String shortTitle(String prompt){
        return LocalChatLibrary.shortTitle(prompt);
    }
    private JSONArray indexWith(String id,String title)throws Exception{
        JSONArray previous=new JSONArray(getPreferences(MODE_PRIVATE).getString(listKey(),"[]"));
        for(int i=0;i<previous.length();i++){
            JSONObject row=previous.optJSONObject(i);
            if(row!=null&&id.equals(row.optString("id")))return previous;
        }
        JSONArray next=new JSONArray();
        next.put(new JSONObject().put("id",id).put("title",title));
        for(int i=0;i<previous.length();i++)next.put(previous.get(i));
        return next;
    }
    private void completeLocalTurn(String scope,String session,String original,String prompt,String answer)throws Exception{
        if(!historyReadable||!ownsLoadedScope()||!scope.equals(loadedHistoryScope)||!original.equals(history.toString())||
            !originalStillStored(scope,original))throw new IllegalStateException("Chat scope changed");
        if(!LocalChatTurns.validPrompt(prompt)||!LocalChatTurns.validReply(answer))throw new IllegalArgumentException("Invalid conversation turn");
        JSONArray next=new JSONArray(original);
        next.put(new JSONObject().put("role","user").put("content",prompt));
        next.put(new JSONObject().put("role","assistant").put("content",answer));
        String encoded=next.toString();
        if(!LocalChatTurns.storageFits(next.length(),encoded.length()))throw new IllegalStateException("Chat storage limit");
        JSONArray index=indexWith(session,shortTitle(prompt));
        // One editor publishes the complete pair and index together; no provisional prompt in history.
        getPreferences(MODE_PRIVATE).edit().putString(scope,encoded)
            .putString(listKey(),index.toString()).remove(draftKey(scope)).apply();
        history=next;
    }
    private void branchMessage(int selected,boolean edit){
        if(guestOnly||cloudMode||isUiBusy()||!historyReadable||!ownsLoadedScope())return;
        final String scope=loadedHistoryScope,original=history.toString();
        final LocalChatTurns.Branch plan;
        try{plan=LocalChatTurns.branch(localMessages(history),selected);}
        catch(Exception e){toast(getString(R.string.chat_branch_invalid));return;}
        final EditText question;
        AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle(edit?R.string.chat_edit_question:R.string.chat_regenerate);
        if(edit){
            LinearLayout form=column();form.setPadding(dp(18),dp(8),dp(18),dp(8));
            margin(text(getString(R.string.chat_branch_notice),13,MUTED,false),form,0,8);
            question=edit(getString(R.string.message_hint),plan.prompt,true);
            question.setMinLines(3);question.setMaxLines(7);margin(question,form,0,4);
            builder.setView(form);
        }else{question=null;builder.setMessage(R.string.chat_branch_notice);}
        AlertDialog dialog=builder.setNegativeButton(R.string.cancel,null)
            .setPositiveButton(R.string.chat_branch_create,null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(isUiBusy()||cloudMode||!ownsLoadedScope()||!scope.equals(loadedHistoryScope)||!original.equals(history.toString())){
                dialog.dismiss();return;
            }
            String prompt=question==null?plan.prompt:question.getText().toString().trim();
            if(!LocalChatTurns.validPrompt(prompt)){toast(getString(R.string.chat_prompt_limit));return;}
            try{
                if(!originalStillStored(scope,original)){dialog.dismiss();toast(getString(R.string.chat_history_invalid));return;}
                JSONArray prefix=new JSONArray();
                JSONArray source=new JSONArray(original);
                for(int i=0;i<plan.prefixLength;i++)prefix.put(source.get(i));
                if(!LocalChatTurns.storageFits(prefix.length()+2,prefix.toString().length()+prompt.length())){
                    toast(getString(R.string.chat_storage_limit));return;
                }
                saveLocalDraft();
                String id=freshSessionId(),target="chat_v4_"+currentModel+"_"+id;
                JSONArray index=indexWith(id,getString(R.string.chat_branch_title,shortTitle(prompt)));
                getPreferences(MODE_PRIVATE).edit().putString(target,prefix.toString())
                    .putString(listKey(),index.toString()).putString(sessionKey(),id)
                    .putString(draftKey(target),prompt).apply();
                history=prefix;historyReadable=true;loadedHistoryScope=target;chatInput.setText(prompt);
                dialog.dismiss();renderHistory();showTab(0);sendChat();
            }catch(Exception e){toast(getString(R.string.chat_save_failed));}
        });
    }
    private void renderHistory(){renderHistory(true);}
    private void renderHistory(boolean follow) {
        if (messages == null) return;
        refreshChatHeader();
        if(chatActionsButton!=null)chatActionsButton.setEnabled(!chatBusy&&!KnowledgeWorkspaceUi.busy()&&!ProjectWorkspaceUi.busy()&&!AutomationUi.busy());
        int oldY=messageScroll==null?0:messageScroll.getScrollY();
        followWanted=follow;scrollRevision++;refreshStarterVisibility();
        messages.removeAllViews();
        messages.setGravity(Gravity.TOP);
        if(!historyReadable){
            margin(text(getString(R.string.chat_history_invalid),14,WHITE,false),messages,8,8);
            return;
        }
        if(history.length()==0){
            starterNeedsModel=knownModels.isEmpty();
            // Chat-first empty state: no branded hero or promotional artwork.
            messages.setGravity(Gravity.CENTER_VERTICAL);
            TextView greeting=text(getString(R.string.welcome),24,WHITE,true);
            greeting.setGravity(Gravity.CENTER);
            greeting.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
            if(Build.VERSION.SDK_INT>=28)greeting.setAccessibilityHeading(true);
            margin(greeting,messages,12,20);
            if(knownModels.isEmpty()){
                Button install=button(getString(R.string.install_model),true);
                install.setPaddingRelative(dp(16),dp(8),dp(16),dp(8));
                WorkbenchStyle.primaryButtonPaint(this,install,8);OnHandGlyphs.label(install,OnHandGlyphs.Kind.EXPORT,false);
                LinearLayout.LayoutParams installParams=lp(-2,-2);installParams.gravity=Gravity.CENTER_HORIZONTAL;
                installParams.bottomMargin=dp(10);messages.addView(install,installParams);
                install.setOnClickListener(v->{if(!isUiBusy())showTab(1);});
            }
            int width=localChatContent==null?0:(int)((localChatContent.getWidth()-localChatContent.getPaddingLeft()-localChatContent.getPaddingRight())/getResources().getDisplayMetrics().density);
            int columns=ChatWorkspacePolicy.starterColumns(width,uiTextScale*Math.max(1f,getResources().getConfiguration().fontScale));
            if(starterPanel!=null&&(starterPanel.getChildCount()==0||starterColumns!=columns))populateStarterCards(columns);
            refreshStarterVisibility();
            followWanted=false;scrollRevision++;
            if(messageScroll!=null)messageScroll.post(()->{if(isHomeConversation())messageScroll.scrollTo(0,0);});
            refreshChatHeader();updateDraftBudget();refreshLatestButton();return;
        }
        for (int i = 0; i < history.length(); i++) {
            JSONObject item = history.optJSONObject(i);
            if(item!=null)bubble(item.optString("role"),item.optString("content"),false,i);
        }
        if(follow)scrollBottom();
        else if(messageScroll!=null){
            final long revision=scrollRevision;
            messageScroll.post(()->{if(revision==scrollRevision){programmaticScroll=true;try{messageScroll.scrollTo(0,oldY);}finally{programmaticScroll=false;}refreshLatestButton();}});
        }
        refreshChatHeader();updateDraftBudget();
    }
    private TextView bubble(String role,String content){return bubble(role,content,false,-1);}
    private TextView bubble(String role,String content,boolean pending){return bubble(role,content,pending,-1);}
    private TextView bubble(String role,String content,boolean pending,int index) {
        boolean user="user".equals(role);
        TextView t=text(user?content:"",15,user?bubbleInk():WHITE,false);
        t.setTextIsSelectable(true);t.setLineSpacing(dp(3),1f);
        t.setPadding(dp(12),dp(12),dp(12),dp(12));
        t.setAutoLinkMask(0);
        LinearLayout wrapper=column();
        if(index>=0)wrapper.setTag("chat-message-"+index);
        wrapper.setGravity(user?Gravity.RIGHT:Gravity.LEFT);
        if(user){
            t.setMaxWidth(chatBubbleMaxWidth());
            t.setBackground(bg(BUBBLE,17));
            wrapper.addView(t,lp(-2,-2));
            if(index>=0){
                Button revise=button("✎",false);
                revise.setContentDescription(getString(R.string.chat_edit_question));revise.setTooltipText(getString(R.string.chat_edit_question));
                revise.setMinWidth(dp(48));revise.setMinimumWidth(dp(48));wrapper.addView(revise,lp(-2,-2));
                revise.setOnClickListener(v->branchMessage(index,true));
            }
        }else{
            t.setBackgroundColor(BG);
            wrapper.addView(t,lp(-1,-2));
            LinearLayout rich=column();rich.setTag("rich-answer-body");rich.setVisibility(View.GONE);
            wrapper.addView(rich,lp(-1,-2));
            LinearLayout actions=new AdaptiveAnswerActions(this);actions.setTag("rich-answer-actions");
            Button copy=button(getString(R.string.copy),false);
            Button read=button(getString(R.string.read_answer),false);
            copy.setMinHeight(dp(48));copy.setMinimumHeight(dp(48));
            read.setMinHeight(dp(48));read.setMinimumHeight(dp(48));
            rowItem(actions,copy,0,0);rowItem(actions,read,0,0);
            copy.setOnClickListener(v->{
                Object raw=t.getTag();if(!(raw instanceof String))return;
                ClipboardManager cb=(ClipboardManager)getSystemService(Context.CLIPBOARD_SERVICE);
                if(cb!=null){cb.setPrimaryClip(SensitiveClipboard.text(getString(R.string.app_name),(String)raw));toast(getString(R.string.copied));}
            });
            read.setOnClickListener(v->{
                Object raw=t.getTag();if(!(raw instanceof String)||isUiBusy()||!foreground||cloudMode)return;
                configureVoice();
                if(voice.speaking()){voice.cancel();return;}
                voice.cancel();voice.speak(ChatMarkup.parse((String)raw).text);
            });
            wrapper.addView(actions,lp(-1,-2));
            if(index>=0&&"assistant".equals(role)){
                Button regenerate=button("↻",false);
                regenerate.setContentDescription(getString(R.string.chat_regenerate));regenerate.setTooltipText(getString(R.string.chat_regenerate));
                regenerate.setMinWidth(dp(48));regenerate.setMinimumWidth(dp(48));rowItem(actions,regenerate,0,0);
                regenerate.setOnClickListener(v->branchMessage(index,false));
            }
            actions.setVisibility(pending?View.GONE:View.VISIBLE);
            if(pending)t.setText(getString(R.string.app_name)+"\n"+content);
            else showAssistant(t,content,"",true);
        }
        margin(wrapper,messages,5,9);
        return t;
    }
    private void showAssistant(TextView t,String raw,String suffix,boolean actionable){
        t.setTag(actionable?raw:null);
        boolean richShown=false;
        if(t.getParent() instanceof LinearLayout){
            LinearLayout wrapper=(LinearLayout)t.getParent();
            LinearLayout rich=wrapper.findViewWithTag("rich-answer-body");
            View actions=wrapper.findViewWithTag("rich-answer-actions");
            if(rich!=null){
                rich.removeAllViews();
                View formatted=actionable?ChatRichView.create(this,getString(R.string.app_name),raw,suffix,WHITE,FIELD,uiTextScale):null;
                if(formatted!=null){rich.addView(formatted,lp(-1,-2));richShown=true;}
                rich.setVisibility(richShown?View.VISIBLE:View.GONE);
            }
            if(actions!=null)actions.setVisibility(actionable?View.VISIBLE:View.GONE);
        }
        t.setVisibility(richShown?View.GONE:View.VISIBLE);
        if(!richShown)t.setText(ChatPresentation.format(getString(R.string.app_name)+"\n",raw,suffix,FIELD));
        else t.setText("");
    }
    private boolean followsLatest(){
        if(messageScroll==null||messageScroll.getChildCount()==0)return true;
        View content=messageScroll.getChildAt(0);
        return ChatWorkspacePolicy.nearLatest(content.getBottom(),messageScroll.getHeight(),messageScroll.getScrollY(),dp(96));
    }
    private void scrollBottom(){
        if(messageScroll==null)return;
        followWanted=true;final long revision=++scrollRevision;
        messageScroll.post(()->{
            if(revision!=scrollRevision||!followWanted||isFinishing()||isDestroyed()||messageScroll.getChildCount()==0)return;
            int end=Math.max(0,messageScroll.getChildAt(0).getBottom()-messageScroll.getHeight());
            programmaticScroll=true;try{messageScroll.scrollTo(0,end);}finally{programmaticScroll=false;}
            refreshLatestButton();
        });
    }
    private boolean isHomeConversation(){
        return ChatWorkspacePolicy.homeActionsVisible(true,historyReadable,history.length(),!pendingLocalPrompt.isEmpty(),chatBusy,false);
    }
    private void refreshStarterVisibility(){
        if(starterPanel==null)return;
        boolean show=ChatWorkspacePolicy.homeActionsVisible(activeTab==0&&!cloudMode,historyReadable,history.length(),
            !pendingLocalPrompt.isEmpty(),isUiBusy(),keyboardVisible||compactChatHeight);
        int visibility=show?View.VISIBLE:View.GONE;
        if(starterPanel.getVisibility()!=visibility)starterPanel.setVisibility(visibility);
    }
    private void refreshLatestButton(){
        if(latestButton!=null)latestButton.setVisibility(!isHomeConversation()&&!cloudMode&&activeTab==0&&!followsLatest()?View.VISIBLE:View.GONE);
    }
    private void clearAttachmentStatus(){
        attachmentStatusRes=0;attachmentStatusScope="";
        paintAttachmentStatus();
    }
    private void paintAttachmentStatus(){
        if(attachmentStatusView==null)return;
        boolean visible=attachmentStatusRes!=0&&activeTab==0&&!guestOnly&&!cloudMode&&!deepMode&&
            attachmentStatusScope.equals(loadedHistoryScope);
        attachmentStatusView.setVisibility(visible?View.VISIBLE:View.GONE);
        if(visible)attachmentStatusView.setText(attachmentStatusRes);
        else attachmentStatusView.setText("");
    }
    private void updateDraftBudget(){
        paintAttachmentStatus();
        if(chatInput==null||draftBudgetView==null)return;
        int chars=chatInput.length(),max=LocalChatTurns.MAX_PROMPT;
        boolean show=ChatWorkspacePolicy.showDraftBudget(chars,max);
        draftBudgetView.setVisibility(show?View.VISIBLE:View.GONE);
        if(show){draftBudgetView.setText(getString(R.string.workspace_draft_budget,Integer.toString(chars),Integer.toString(max)));
            draftBudgetView.setTextColor(chars>max?DANGER:MUTED);}
        if(sendButton!=null&&!chatBusy)sendButton.setEnabled(!isUiBusy()&&ChatWorkspacePolicy.canSend(chatInput.getText().toString(),max));
    }
    void refreshChatHeader(){
        if(topPageSubtitle==null||activeTab!=0)return;
        String selected=cloudMode?(cloudPanel==null?"":cloudPanel.selectedModelName()):
            (currentModel!=null&&knownModels.contains(currentModel)?currentModel:"");
        String label=selected.isEmpty()?getString(cloudMode?R.string.coop_select_model:R.string.models):selected;
        if(!TextUtils.equals(topPageSubtitle.getText(),label))topPageSubtitle.setText(label);
        topPageSubtitle.setTooltipText(selected.isEmpty()?null:selected);
        refreshHeaderAccess();
    }
    private void refreshHeaderEnabled(boolean busy){
        if(topPageTitle!=null&&topPageTitle.isEnabled()==busy)topPageTitle.setEnabled(!busy);
        if(topPageSubtitle!=null){
            boolean enabled=activeTab!=0||cloudMode||!busy;
            if(topPageSubtitle.isEnabled()!=enabled)topPageSubtitle.setEnabled(enabled);
        }
    }
    private void refreshHeaderAccess(){
        boolean local=activeTab==0&&!cloudMode;
        refreshHeaderEnabled(isUiBusy());
        if(topPageSubtitle!=null){
            topPageSubtitle.setClickable(local);topPageSubtitle.setFocusable(local);
            // Keep the picker indicator visible even when a long tag is ellipsized.
            topPageSubtitle.setCompoundDrawablesRelative(null,null,local?OnHandGlyphs.drawable(this,OnHandGlyphs.Kind.CARET,topPageSubtitle.getCurrentTextColor(),12):null,null);
            topPageSubtitle.setCompoundDrawablePadding(dp(4));
            String action=getString(knownModels.isEmpty()?R.string.install_model:R.string.model_picker);
            topPageSubtitle.setContentDescription(local?topPageSubtitle.getText()+" · "+action:null);
            topPageSubtitle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        }
        if(cloudShortcut!=null){
            int description=cloudMode?R.string.cloud_return:R.string.cloud;
            cloudShortcut.setContentDescription(getString(description));cloudShortcut.setTooltipText(getString(description));
            cloudShortcut.setSelected(cloudMode);
        }
    }
    private void fillStarter(String hint){
        if(!foreground||guestOnly||cloudMode||activeTab!=0||isUiBusy()||!historyReadable||!ownsLoadedScope())return;
        if(voice!=null&&(voice.continuous()||voice.listening()||voice.speaking())){toast(getString(R.string.busy));return;}
        final String scope=loadedHistoryScope,draft=chatInput.getText().toString(),next;
        try{next=ChatWorkspacePolicy.prependStarter(draft,hint,LocalChatTurns.MAX_PROMPT);}
        catch(IllegalArgumentException e){toast(getString(R.string.chat_prompt_limit));return;}
        Runnable apply=()->{
            if(!foreground||cloudMode||isUiBusy()||!ownsLoadedScope()||!scope.equals(loadedHistoryScope)||!draft.equals(chatInput.getText().toString()))return;
            chatInput.setText(next);chatInput.setSelection(Math.min(hint.trim().length(),chatInput.length()));saveLocalDraft();
            chatInput.requestFocus();updateDraftBudget();
        };
        if(draft.isEmpty())apply.run();
        else new AlertDialog.Builder(this).setTitle(R.string.workspace_starter_add).setMessage(R.string.workspace_starter_preserve)
            .setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.ok,(d,w)->apply.run()).show();
    }
    private void refreshQuickActionPaint(){
        if(starterPanel==null)return;
        for(int i=0;i<starterPanel.getChildCount();i++){
            View row=starterPanel.getChildAt(i);
            if(!(row instanceof LinearLayout))continue;
            LinearLayout line=(LinearLayout)row;
            for(int j=0;j<line.getChildCount();j++){
                View child=line.getChildAt(j);
                if(child instanceof Button)WorkbenchStyle.quickAction(this,(Button)child);
            }
        }
    }
    private Button starterChip(String title,String detail,OnHandGlyphs.Kind glyph,Runnable action){
        Button chip=button(title,false);
        chip.setMinHeight(dp(ChatWorkspacePolicy.starterMinHeightDp()));
        chip.setMinimumHeight(dp(ChatWorkspacePolicy.starterMinHeightDp()));
        chip.setMinWidth(dp(48));chip.setMinimumWidth(dp(48));
        chip.setSingleLine(false);chip.setEllipsize(null);
        chip.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        chip.setPaddingRelative(dp(12),dp(8),dp(12),dp(8));
        WorkbenchStyle.quickAction(this,chip);
        OnHandGlyphs.label(chip,glyph,false);
        chip.setContentDescription(detail.isEmpty()?title:title+" · "+detail);
        chip.setOnClickListener(v->action.run());return chip;
    }
    private void openKnowledgeWorkspace(){
        if(!foreground||guestOnly||cloudMode||isUiBusy()||activeTab!=0){toast(getString(R.string.busy));return;}
        if(voice!=null)voice.cancel();
        final String model=currentModel,scope=loadedHistoryScope;
        knowledgeWorkspaceUi=new KnowledgeWorkspaceUi(this,()->foreground&&!guestOnly&&!cloudMode&&activeTab==0,model,
            ()->foreground&&!guestOnly&&!cloudMode&&activeTab==0&&!model.isEmpty()&&model.equals(currentModel)&&knownModels.contains(model)
                &&ownsLoadedScope()&&scope.equals(loadedHistoryScope));
        knowledgeWorkspaceUi.open();
    }
    private void openProjectWorkspace(){
        if(!foreground||guestOnly||cloudMode||isUiBusy()||activeTab!=0){toast(getString(R.string.busy));return;}
        if(voice!=null)voice.cancel();
        if(projectWorkspaceUi==null)projectWorkspaceUi=new ProjectWorkspaceUi(this,()->foreground&&!guestOnly&&!cloudMode&&activeTab==0);
        if(chatInput==null||currentModel.isEmpty()||!historyReadable||!ownsLoadedScope()){
            projectWorkspaceUi.openContext(null,null,null,this::projectLinkStatus,this::openProjectLink);return;
        }
        final String scope=loadedHistoryScope,session=currentSessionId(),original=history.toString(),draft=chatInput.getText().toString();
        ProjectLibrary.Link current=null;
        try{
            ProjectLibrary.Link candidate=new ProjectLibrary.Link(currentModel,session);
            if(originalStillStored(scope,original)&&projectLinkStatus(candidate)==ProjectChatLinkPolicy.Status.AVAILABLE)current=candidate;
        }catch(Exception ignored){}
        projectWorkspaceUi.openContext(chosen->chosen.appendTo(draft),reviewed->{
            if(!foreground||guestOnly||cloudMode||isUiBusy()||activeTab!=0||chatInput==null||!historyReadable||!ownsLoadedScope()||
                !ProjectContext.sameDestination(scope,session,original,draft,loadedHistoryScope,currentSessionId(),history.toString(),chatInput.getText().toString())){
                toast(getString(R.string.project_context_changed));return;
            }
            try{
                if(!originalStillStored(scope,original)){toast(getString(R.string.project_context_changed));return;}
            }catch(Exception e){toast(getString(R.string.project_context_changed));return;}
            chatInput.setText(reviewed);chatInput.setSelection(reviewed.length());saveLocalDraft();updateDraftBudget();
            toast(getString(R.string.project_context_added));
        },current,this::projectLinkStatus,this::openProjectLink);
    }
    private ProjectChatLinkPolicy.Status projectLinkStatus(ProjectLibrary.Link link){
        try{
            android.content.SharedPreferences prefs=getPreferences(MODE_PRIVATE);
            return ProjectChatLinkPolicy.inspect(link,prefs.getString("chat_list_"+link.model,null),
                prefs.getString("chat_v4_"+link.model+"_"+link.session,null),knownModels.contains(link.model));
        }catch(RuntimeException e){return ProjectChatLinkPolicy.Status.UNREADABLE;}
    }
    private void openProjectLink(ProjectLibrary.Link link){
        if(!foreground||guestOnly||cloudMode||activeTab!=0||isUiBusy()||isFinishing()||isDestroyed()){
            toast(getString(R.string.busy));return;
        }
        ProjectChatLinkPolicy.Status status=projectLinkStatus(link);
        if(status!=ProjectChatLinkPolicy.Status.AVAILABLE){
            toast(getString(status==ProjectChatLinkPolicy.Status.MISSING?R.string.project_link_missing:
                status==ProjectChatLinkPolicy.Status.MODEL_UNAVAILABLE?R.string.project_link_model_missing:R.string.project_link_unreadable));return;
        }
        openSavedConversation(new DrawerChat(link.model,link.session,getString(R.string.chat),false),null);
    }
    void pickVisionForAutomation(){
        if(!foreground||guestOnly||cloudMode||isUiBusy()||activeTab!=0){toast(getString(R.string.busy));return;}
        if(visionPickerPending)return;
        Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("image/*");
        picker.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"image/jpeg","image/png"});
        visionPickerPending=true;
        try{startActivityForResult(picker,PICK_VISION);}
        catch(RuntimeException e){visionPickerPending=false;toast(getString(R.string.integration_execution_failed));}
    }
    private void openPickedVision(){
        if(!foreground||pendingVisionUri==null)return;
        Uri uri=pendingVisionUri;pendingVisionUri=null;
        if(guestOnly||cloudMode||isUiBusy()||activeTab!=0){toast(getString(R.string.busy));return;}
        if(voice!=null)voice.cancel();
        if(automationUi==null)automationUi=new AutomationUi(this);
        automationUi.openVision(uri);
    }
    private void openLocalAutomation(){
        if(!foreground||guestOnly||cloudMode||isUiBusy()||activeTab!=0){toast(getString(R.string.busy));return;}
        if(voice!=null)voice.cancel();
        if(automationUi==null)automationUi=new AutomationUi(this);automationUi.open(currentModel);
    }
    private void populateStarterCards(int columns){
        if(starterPanel==null)return;
        starterColumns=columns;starterPanel.removeAllViews();
        int[] names={R.string.workspace_starter_write,R.string.workspace_starter_docs,
            R.string.integration_vision,R.string.workspace_starter_automation};
        int[] details={R.string.example_write,R.string.workspace_starter_docs_detail,
            0,R.string.workspace_starter_automation_detail};
        OnHandGlyphs.Kind[] glyphs={OnHandGlyphs.Kind.WRITE,OnHandGlyphs.Kind.DOC,OnHandGlyphs.Kind.IMAGE,OnHandGlyphs.Kind.FLOW};
        for(int i=0;i<ChatWorkspacePolicy.STARTER_COUNT;){
            LinearLayout line=row();line.setGravity(Gravity.CENTER_VERTICAL);int count=Math.min(columns,ChatWorkspacePolicy.STARTER_COUNT-i);
            for(int j=0;j<count;j++){
                final int index=i+j;
                Button chip=starterChip(getString(names[index]),details[index]==0?"":getString(details[index]),glyphs[index],()->{
                    if(index==0)fillStarter(getString(R.string.example_write));
                    else if(index==1){if(!isUiBusy()&&ownsLoadedScope()&&!cloudMode){if(currentModel.isEmpty()){toast(getString(R.string.need_model));showTab(1);}else chooseDocumentBatch(loadedHistoryScope);}}
                    else if(index==2){if(historyReadable&&ownsLoadedScope())pickVisionForAutomation();else toast(getString(R.string.busy));}
                    else openLocalAutomation();
                });
                LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(0,-2,1f);
                if(j+1<count)cp.setMarginEnd(dp(ChatWorkspacePolicy.STARTER_GAP_DP));line.addView(chip,cp);
            }
            margin(line,starterPanel,0,ChatWorkspacePolicy.STARTER_GAP_DP);i+=count;
        }
    }
    private void setChatBusy(boolean busy) {
        chatBusy = busy;
        ui.removeCallbacks(inferenceWatch);
        if(busy)ui.post(inferenceWatch);
        if(chatInput!=null)chatInput.setEnabled(!busy);
        sendButton.setEnabled(!busy&&chatInput!=null&&ChatWorkspacePolicy.canSend(chatInput.getText().toString(),LocalChatTurns.MAX_PROMPT));sendButton.setVisibility(busy?View.GONE:View.VISIBLE);
        stopChatButton.setEnabled(busy);stopChatButton.setVisibility(busy?View.VISIBLE:View.GONE);
        if(cloudShortcut!=null)cloudShortcut.setEnabled(!busy);
        refreshHeaderEnabled(busy);
        if(voiceButton!=null)voiceButton.setEnabled(!busy||(voice!=null&&voice.continuous()));
        if(attachFileButton!=null)attachFileButton.setEnabled(!busy&&!attachmentReading);
        if(chatActionsButton!=null)chatActionsButton.setEnabled(!busy&&!KnowledgeWorkspaceUi.busy()&&!ProjectWorkspaceUi.busy()&&!AutomationUi.busy()&&!DocumentBatchUi.busy());
        updateTypingChrome();
    }
    private void sendChat(){sendChat(null);}
    private void confirmCooperativeTransfer(String fingerprint,JSONArray requestHistory,boolean speak,CoopSession.ApprovalRoster roster){
        if(!foreground||isFinishing()||isDestroyed()||cloudMode)return;
        if(localTransferDialog!=null&&localTransferDialog.isShowing())return;
        String preview;
        try{preview=TransferReview.text(localMessages(requestHistory),getString(R.string.chat_export_user),
            getString(R.string.chat_export_assistant),getString(R.string.chat_export_other));}
        catch(Exception e){toast(getString(R.string.transfer_review_failed));return;}
        ScrollView scroll=new ScrollView(this);LinearLayout panel=column();panel.setPadding(dp(16),dp(10),dp(16),dp(10));scroll.addView(panel);
        margin(text(getString(R.string.transfer_coop_notice)+"\n\n"+roster.display,13,WHITE,false),panel,0,10);
        TextView payload=text(preview,13,WHITE,false);payload.setAutoLinkMask(0);payload.setTextIsSelectable(false);payload.setSaveEnabled(false);
        panel.addView(payload,lp(-1,-2));
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(R.string.transfer_review).setView(scroll)
            .setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.send,(d,w)->{
                if(!foreground||isFinishing()||isDestroyed()||cloudMode)return;
                speakNextAnswer=speak;
                try{sendChat(fingerprint);}finally{speakNextAnswer=false;}
            }).create();
        localTransferDialog=dialog;
        dialog.setOnDismissListener(d->{if(localTransferDialog==dialog)localTransferDialog=null;if(!chatBusy&&voice!=null&&voice.continuous())voice.cancel();});
        dialog.show();
        if(dialog.getWindow()!=null)dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
    }
    private void sendChat(String approvedTransfer) {
        if(guestOnly||cloudMode||deepMode)return;
        String rawPrompt=chatInput.getText().toString();
        if(!ChatWorkspacePolicy.hasDraftText(rawPrompt))return;
        if(!ChatWorkspacePolicy.canSend(rawPrompt,LocalChatTurns.MAX_PROMPT)){toast(getString(R.string.chat_prompt_limit));return;}
        String prompt=rawPrompt.trim();
        if(!historyReadable||!ownsLoadedScope()){toast(getString(R.string.chat_history_invalid));return;}
        if(currentModel.isEmpty()||!knownModels.contains(currentModel)){toast(getString(R.string.need_model));showTab(1);return;}
        if(isUiBusy()){toast(getString(benchmarkBusy?R.string.benchmark_wait:R.string.busy));return;}
        final String modelAtStart=currentModel,sessionAtStart=currentSessionId(),scopeAtStart=historyKey(),original=history.toString();
        if(!LocalChatTurns.storageFits(history.length()+2,original.length()+prompt.length())){
            toast(getString(R.string.chat_storage_limit));return;
        }
        final JSONArray requestHistory;
        try{requestHistory=modelContext(history,prompt);}catch(Exception e){toast(getString(R.string.chat_history_invalid));return;}
        InferenceSafetyPolicy.Reason startupRisk=InferenceSafety.check(getApplicationContext());
        if(startupRisk!=InferenceSafetyPolicy.Reason.NONE){toast(getString(InferenceSafety.label(startupRisk)));return;}
        final String computeAtStart=computePreference();
        final boolean speakThisTurn=speakNextAnswer;speakNextAnswer=false;
        final CoopSession.ApprovalRoster approvedRoster="cooperative".equals(computeAtStart)?CoopSession.get(getApplicationContext()).approvalRoster():null;
        if(approvedRoster!=null||approvedTransfer!=null){
            if(approvedRoster==null||!approvedRoster.available()){toast(getString(R.string.session_no_nodes));return;}
            String fingerprint=TransferReview.fingerprint(scopeAtStart,modelAtStart,computeAtStart+"|"+approvedRoster.key,requestHistory.toString());
            if(approvedTransfer==null){confirmCooperativeTransfer(fingerprint,requestHistory,speakThisTurn,approvedRoster);return;}
            if(!fingerprint.equals(approvedTransfer)){toast(getString(R.string.transfer_changed));return;}
        }
        final boolean continueVoice=speakThisTurn&&voice!=null&&voice.continuous();
        if(voice!=null&&!continueVoice)voice.cancel();
        final int voiceToken=voice==null?-1:voice.sessionToken();
        try{persistLocalDraft(scopeAtStart,sessionAtStart,prompt);}
        catch(Exception e){if(voice!=null)voice.cancel();toast(getString(R.string.chat_history_invalid));return;}
        pendingLocalPrompt=prompt;
        forgetLastAttachment();chatInput.setText("");
        ((InputMethodManager)getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(chatInput.getWindowToken(),0);
        renderHistory();
        if(history.length()==0){refreshStarterVisibility();messages.removeAllViews();messages.setGravity(Gravity.TOP);}
        bubble("user",prompt);
        TextView assistant=bubble("assistant",getString(R.string.thinking),true);
        lastStreamUi=0;
        chatSafetyReason=InferenceSafetyPolicy.Reason.NONE;chatComputeRoute=computeAtStart;chatApprovedRosterKey=approvedRoster==null?"":approvedRoster.key;
        chatCancelled=false;setChatBusy(true);scrollBottom();
        io.execute(() -> {
            final StringBuilder answer = new StringBuilder();
            String error = null;
            try {
                checkChatCancelled();
                if(InferenceSafety.blocked(getApplicationContext()))throw new java.io.IOException("Unsafe inference resources");
                if ("cooperative".equals(computeAtStart)) {
                    StringBuilder reason = new StringBuilder();
                    ui.post(() -> activeEngineLabel.setText(getString(R.string.engine_rpc_load)));
                    java.util.function.BooleanSupplier invalid=()->chatCancelled||approvedRoster==null||!approvedRoster.key.equals(CoopSession.get(getApplicationContext()).approvalRoster().key);
                    if (!DistributedRunner.ensure(getApplicationContext(), modelAtStart, reason,invalid,approvedRoster.endpoints))
                        throw new java.io.IOException(invalid.getAsBoolean()?getString(R.string.transfer_changed):getString(R.string.coop_error_fallback,UiText.error(this,reason.toString())));
                    checkChatCancelled();
                    if(invalid.getAsBoolean()){DistributedRunner.stop();throw new java.io.IOException(getString(R.string.transfer_changed));}
                    HttpURLConnection connection = OllamaHttp.newCooperativeChatConnection();
                    publishChatConnection(connection);
                    ui.post(() -> activeEngineLabel.setText(getString(R.string.engine_rpc_test)));
                    OllamaHttp.streamGpuChat(connection, OllamaHttp.gpuChatBody(modelAtStart, requestHistory),
                        item -> appendAnswer(item, answer, assistant), () -> chatCancelled);
                } else {
                String choice = computeAtStart;
                String recentRoute=null;
                if("auto".equals(choice)&&computeReport.gpuCompute&&GpuRunner.packaged(getApplicationContext())){
                    recentRoute=ModelBenchmark.measuredAutoRoute(getApplicationContext(),modelAtStart);
                }
                final String measuredRoute=recentRoute;
                checkChatCancelled();
                boolean tryGpu = !"cpu".equals(choice) && !"cpu".equals(measuredRoute) && computeReport.gpuCompute &&
                    GpuRunner.packaged(getApplicationContext());
                boolean gpu = false;
                StringBuilder fallback = new StringBuilder();
                if (tryGpu && !chatCancelled) {
                    ui.post(() -> activeEngineLabel.setText(getString(R.string.engine_gpu_test)));
                    gpu = "auto".equals(choice)?GpuRunner.ensureAuto(getApplicationContext(),modelAtStart,fallback,()->chatCancelled):
                        GpuRunner.ensure(getApplicationContext(),modelAtStart,fallback,()->chatCancelled);
                }
                checkChatCancelled();
                final boolean verifiedGpu = gpu;
                final String failedReason = fallback.toString();
                final boolean deferredGpu=GpuRunner.AUTO_RETRY_DEFERRED.equals(failedReason);
                ui.post(() -> activeEngineLabel.setText((verifiedGpu ?
                    getString(R.string.engine_gpu_verified):
                    getString(R.string.engine_cpu_verified)+(failedReason.isEmpty()?"":" "+getString(deferredGpu?R.string.engine_gpu_retry_deferred:R.string.engine_gpu_failed)))+
                    (measuredRoute!=null&&measuredRoute.equals(verifiedGpu?"gpu":"cpu")?" · "+getString(R.string.bench_auto_profile,measuredRoute.toUpperCase(Locale.ROOT)):"")));
                if (gpu) {
                    final Integer streamGeneration=GpuRunner.streamGeneration(modelAtStart);
                    try {
                        if(streamGeneration==null)throw new java.io.IOException("GPU generation changed");
                        HttpURLConnection connection = OllamaHttp.newGpuChatConnection();
                        publishChatConnection(connection);
                        OllamaHttp.streamGpuChat(connection, OllamaHttp.gpuChatBody(modelAtStart, requestHistory),
                            item -> appendAnswer(item, answer, assistant),
                            () -> chatCancelled||!GpuRunner.ownsStream(modelAtStart,streamGeneration));
                        if(!LocalChatTurns.validReply(answer.toString()))throw new java.io.IOException("CHAT_EMPTY_ANSWER");
                        if(!GpuRunner.finishSuccessfulStream(getApplicationContext(),modelAtStart,streamGeneration,()->chatCancelled))
                            throw new java.io.IOException("GPU generation changed or inference stopped");
                    } catch (Exception gpuError) {
                        InferenceSafetyPolicy.restoreInterrupt(gpuError);
                        boolean retired=GpuRunner.stopFailedStream(getApplicationContext(),modelAtStart,streamGeneration,()->chatCancelled);
                        if(!retired)throw gpuError;
                        if(!InferenceSafetyPolicy.mayFallback(chatCancelled,Thread.currentThread().isInterrupted(),answer.length(),
                            InferenceSafetyPolicy.retainRisk(chatSafetyReason,InferenceSafety.check(getApplicationContext()))))throw gpuError;
                        ui.post(() -> activeEngineLabel.setText(getString(R.string.engine_cpu_fallback)));
                        HttpURLConnection connection = OllamaHttp.newChatConnection();
                        publishChatConnection(connection);
                        OllamaHttp.streamChat(connection, OllamaHttp.chatBody(modelAtStart, requestHistory),
                            item -> appendAnswer(item, answer, assistant), () -> chatCancelled);
                    }
                } else {
                    GpuRunner.stop();DistributedRunner.stop();
                    checkChatCancelled();
                    if(InferenceSafety.blocked(getApplicationContext()))throw new java.io.IOException("Unsafe inference resources");
                    HttpURLConnection connection = OllamaHttp.newChatConnection();
                    publishChatConnection(connection);
                    OllamaHttp.streamChat(connection, OllamaHttp.chatBody(modelAtStart, requestHistory),
                        item -> appendAnswer(item, answer, assistant), () -> chatCancelled);
                }
                }
                checkChatCancelled();
                if(!LocalChatTurns.validReply(answer.toString()))throw new java.io.IOException("CHAT_EMPTY_ANSWER");
            } catch (Exception ex) { error=ex.getMessage()==null?ex.getClass().getSimpleName():ex.getMessage(); }
            finally { chatConnection = null;
                if(chatSafetyReason!=InferenceSafetyPolicy.Reason.NONE){
                    GpuRunner.stop();DistributedRunner.stop();
                    try{OllamaHttp.post("/api/generate",new JSONObject().put("model",modelAtStart).put("keep_alive",0).put("stream",false),"POST");}catch(Exception ignored){}
                }
            }
            String finalError=error,finalAnswer=answer.toString();
            ui.post(()->{
                if(isFinishing()||isDestroyed())return;
                boolean follow=followsLatest();
                boolean sameScope=modelAtStart.equals(currentModel)&&ownsLoadedScope()&&scopeAtStart.equals(loadedHistoryScope);
                boolean saved=false;String problem=finalError;
                if(sameScope&&!chatCancelled&&problem==null){
                    try{completeLocalTurn(scopeAtStart,sessionAtStart,original,prompt,finalAnswer);saved=true;}
                    catch(Exception e){problem="CHAT_SAVE_FAILED";}
                }
                pendingLocalPrompt="";setChatBusy(false);
                if(saved){
                    renderHistory(follow);
                    if(speakThisTurn&&foreground&&activeTab==0&&!cloudMode&&voice!=null&&voice.sessionToken()==voiceToken){
                         if(continueVoice&&voice.continuous())voice.speakThen(ChatMarkup.parse(finalAnswer).text,()->listenVoiceTurn(true));
                         else voice.speak(ChatMarkup.parse(finalAnswer).text);
                     }
                }else if(sameScope){
                    if(voice!=null&&voice.sessionToken()==voiceToken)voice.cancel();
                    chatInput.setText(prompt);
                    String notice=chatSafetyReason!=InferenceSafetyPolicy.Reason.NONE?getString(InferenceSafety.label(chatSafetyReason)):chatCancelled?getString(R.string.generation_cancelled):localChatError(problem);
                    String suffix="\n\n"+getString(R.string.chat_draft_recovered);
                    if(!finalAnswer.isEmpty())showAssistant(assistant,finalAnswer,"\n\n"+notice+suffix,true);
                    else showAssistant(assistant,notice,suffix,false);
                    if(follow)scrollBottom();
                }else{
                    if(voice!=null&&voice.sessionToken()==voiceToken)voice.cancel();
                    // Original draft remains stored under its captured scope.
                    renderHistory(follow);
                }
            });
        });
    }
    private String localChatError(String error){
        if("CHAT_STREAM_INCOMPLETE".equals(error))return getString(R.string.chat_stream_incomplete);
        if("LOCAL_ENGINE_PROTOCOL".equals(error))return getString(R.string.engine_invalid_response);
        if("CHAT_STREAM_LIMIT".equals(error))return getString(R.string.chat_stream_size_limit);
        if("CHAT_CANCELLED".equals(error))return getString(R.string.chat_request_cancelled);
        if("CHAT_REPLY_LIMIT".equals(error))return getString(R.string.chat_reply_limit);
        if("CHAT_EMPTY_ANSWER".equals(error))return getString(R.string.chat_empty_answer);
        if("CHAT_SAVE_FAILED".equals(error))return getString(R.string.chat_save_failed);
        return getString(R.string.error_label)+UiText.error(this,error);
    }
    private void checkChatCancelled()throws java.io.InterruptedIOException{
        if(chatCancelled||Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException("CHAT_CANCELLED");
    }
    private void publishChatConnection(HttpURLConnection connection)throws Exception{
        chatConnection=connection;
        InferenceSafetyPolicy.Reason risk=InferenceSafetyPolicy.retainRisk(chatSafetyReason,InferenceSafety.check(getApplicationContext()));
        if(risk!=InferenceSafetyPolicy.Reason.NONE)chatSafetyReason=risk;
        if(!InferenceSafetyPolicy.mayStart(chatCancelled,Thread.currentThread().isInterrupted(),risk)){
            connection.disconnect();
            checkChatCancelled();
            throw new java.io.IOException("Unsafe inference resources");
        }
    }
    private void appendAnswer(JSONObject item,StringBuilder answer,TextView assistant)throws Exception{
        checkChatCancelled();
        JSONObject message = item.optJSONObject("message");
        if (message == null) return;
        String part = message.optString("content", "");
        if (part.isEmpty()) return;
        if((long)answer.length()+part.length()>LocalChatTurns.MAX_REPLY)throw new java.io.IOException("CHAT_REPLY_LIMIT");
        answer.append(part);
        long now=android.os.SystemClock.elapsedRealtime();
        if(lastStreamUi!=0&&now-lastStreamUi<80)return;
        lastStreamUi=now;
        String display=answer.toString();
        ui.post(()->{if(isFinishing()||isDestroyed()||chatCancelled)return;boolean follow=followWanted;assistant.setText(getString(R.string.app_name)+"\n"+display);if(follow)scrollBottom();else refreshLatestButton();});
    }
    private void stopChat() {
        chatCancelled = true;
        if(voice!=null)voice.cancel();
        HttpURLConnection c = chatConnection;
        if (c != null) c.disconnect();
    }

    private boolean canRemoveLastAttachment(){
        if(!ownsLoadedScope()||!loadedHistoryScope.equals(lastAttachmentScope)||lastAttachmentLength<=0||chatInput==null)return false;
        String draft=chatInput.getText().toString();
        return draft.length()>=lastAttachmentLength&&LocalChatLibrary.digest(draft.substring(draft.length()-lastAttachmentLength)).equals(lastAttachmentDigest);
    }
    private void forgetLastAttachment(){
        lastAttachmentScope="";lastAttachmentDigest="";lastAttachmentLength=0;
    }
    private void removeLastAttachment(){
        if(!canRemoveLastAttachment()||isUiBusy()||cloudMode){toast(getString(R.string.attachment_scope_changed));return;}
        final String scope=loadedHistoryScope,hash=lastAttachmentDigest;
        final int length=lastAttachmentLength;
        AlertDialog confirmation=new AlertDialog.Builder(this).setTitle(R.string.attachment_remove_last).setMessage(R.string.attachment_remove_confirm)
            .setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.ok,(d,w)->{
                if(isUiBusy()||cloudMode||!scope.equals(loadedHistoryScope)||length!=lastAttachmentLength||
                    !hash.equals(lastAttachmentDigest)||!canRemoveLastAttachment())return;
                String draft=chatInput.getText().toString();
                chatInput.setText(draft.substring(0,draft.length()-length));chatInput.setSelection(chatInput.length());
                forgetLastAttachment();saveLocalDraft();toast(getString(R.string.attachment_removed));
            }).show();
        WorkbenchWindow.fitCompact(this,confirmation);
    }
    private boolean normalAttachmentPresent(){
        if(chatInput==null)return false;
        String draft=chatInput.getText().toString();
        if(draft.trim().isEmpty()){forgetLastAttachment();return false;}
        return (loadedHistoryScope.equals(lastAttachmentScope)&&lastAttachmentLength>0)||draft.contains("[Attached file excerpt: ");
    }
    private boolean hasAvailableAttachmentModel(){
        return currentModel!=null&&!currentModel.isEmpty()&&knownModels.contains(currentModel);
    }
    private boolean ownsReviewedAttachmentScope(String scope){
        return foreground&&!isFinishing()&&!isDestroyed()&&!guestOnly&&!cloudMode&&!deepMode
            &&activeTab==0&&historyReadable&&ownsLoadedScope()&&scope.equals(loadedHistoryScope)
            &&hasAvailableAttachmentModel();
    }
    private boolean canUseReviewedAttachment(String scope){
        return ownsReviewedAttachmentScope(scope)&&!isUiBusy();
    }
    private void pickChatAttachment(){
        if(guestOnly||cloudMode||isUiBusy()||!historyReadable||!ownsLoadedScope()){toast(getString(R.string.busy));return;}
        if(deepMode){chooseDocumentBatch(loadedHistoryScope);return;}
        final String scope=loadedHistoryScope;
        // A plain local preview does not need inference or a model-bound draft.
        if(!hasAvailableAttachmentModel()){
            if(foreground&&activeTab==0){
                // A formerly installed model can disappear while its local draft still has a reviewed excerpt.
                if(!canRemoveLastAttachment())chooseAttachmentRange(scope);
                else {
                    AlertDialog unavailable=new AlertDialog.Builder(this).setTitle(R.string.attachment_pick)
                        .setItems(new String[]{getString(R.string.attachment_select_range),getString(R.string.attachment_remove_last)},(d,w)->{
                            if(w==0)chooseAttachmentRange(scope);else if(w==1)removeLastAttachment();
                        }).setNegativeButton(R.string.cancel,null).show();
                    WorkbenchWindow.fitCompact(this,unavailable);
                }
            }
            return;
        }
        String[] items=canRemoveLastAttachment()?new String[]{getString(R.string.attachment_select_range),getString(R.string.chat_mode_deep),getString(R.string.attachment_ocr),getString(R.string.integration_vision),getString(R.string.attachment_remove_last)}:
            new String[]{getString(R.string.attachment_select_range),getString(R.string.chat_mode_deep),getString(R.string.attachment_ocr),getString(R.string.integration_vision)};
        AlertDialog chooser=new AlertDialog.Builder(this).setTitle(R.string.attachment_pick).setItems(items,(d,w)->{
            if(w>=1&&w<=3&&!canUseReviewedAttachment(scope)){toast(getString(R.string.attachment_scope_changed));return;}
            if(w==0)chooseAttachmentRange(scope);else if(w==1)chooseDocumentBatch(scope);else if(w==2)chooseAttachmentOcr(scope);
            else if(w==3){if(scope.equals(loadedHistoryScope)&&ownsLoadedScope())pickVisionForAutomation();}
            else if(w==4)removeLastAttachment();
        }).setNegativeButton(R.string.cancel,null).show();
        WorkbenchWindow.fitCompact(this,chooser);
    }
    private void chooseDocumentBatch(String scope){
        if(isUiBusy()||cloudMode||guestOnly||!foreground||activeTab!=0||!ownsLoadedScope()||!scope.equals(loadedHistoryScope))return;
        if(!deepMode)selectChatMode(true);
        if(!deepAuthorized()){refreshDeepMode();return;}
        if(currentModel.isEmpty()||!knownModels.contains(currentModel)){toast(getString(R.string.need_model));showTab(1);return;}
        String[] encodings={getString(R.string.attachment_encoding_auto),"CP949 / MS949","Windows-31J (Shift-JIS)","GB18030","Big5"};
        LinearLayout panel=column();panel.setPadding(dp(16),dp(8),dp(16),dp(8));
        margin(text(getString(R.string.batch_notice),13,WHITE,false),panel,0,8);
        Spinner encoding=new Spinner(this);
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,encodings);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);encoding.setAdapter(adapter);encoding.setMinimumHeight(dp(48));
        OnHandGlyphs.spinner(encoding);WorkbenchStyle.fieldLabel(this,panel,R.string.attachment_encoding,encoding);margin(encoding,panel,0,4);
        AlertDialog setup=new AlertDialog.Builder(this).setTitle(R.string.batch_title).setView(panel).setNegativeButton(R.string.cancel,null)
            .setPositiveButton(R.string.ok,(d,w)->{
                if(isUiBusy()||cloudMode||guestOnly||!foreground||!deepMode||!deepAuthorized()||!ownsLoadedScope()||!scope.equals(loadedHistoryScope))return;
                if(voice!=null)voice.cancel();
                batchScope=scope;batchModel=currentModel;batchEncoding=encoding.getSelectedItemPosition();
                try{
                    Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);
                    picker.setType("*/*");picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
                    // Source extensions and provider MIME mappings vary. Actual admission is
                    // performed by the bounded, read-only document parsers, not picker MIME.
                    startActivityForResult(picker,PICK_DOCUMENT_BATCH);
                }catch(Exception e){batchScope="";batchModel="";toast(getString(R.string.chat_export_unavailable));}
            }).show();
        WorkbenchWindow.fitCompact(this,setup);
    }
    private void finishDocumentBatch(int result,Intent data){
        final String scope=batchScope,model=batchModel;final int encoding=batchEncoding;
        batchScope="";batchModel="";
        if(result!=RESULT_OK||data==null)return;
        if(guestOnly||cloudMode||!deepMode||!deepAuthorized()||isUiBusy()||!ownsLoadedScope()||!scope.equals(loadedHistoryScope)||!model.equals(currentModel)
            ||model.isEmpty()||encoding<0||encoding>=AttachmentText.Encoding.values().length){
            toast(getString(R.string.attachment_scope_changed));return;
        }
        java.util.LinkedHashSet<Uri> unique=new java.util.LinkedHashSet<>();
        ClipData selected=data.getClipData();
        if(selected!=null){
            if(selected.getItemCount()>DocumentBatchPolicy.MAX_SOURCES){toast(getString(R.string.batch_file_limit));return;}
            for(int i=0;i<selected.getItemCount();i++)unique.add(selected.getItemAt(i).getUri());
        }else if(data.getData()!=null)unique.add(data.getData());
        if(unique.isEmpty()||unique.size()>DocumentBatchPolicy.MAX_SOURCES||selected!=null&&unique.size()!=selected.getItemCount()){
            toast(getString(R.string.batch_file_limit));return;
        }
        for(Uri uri:unique)if(uri==null||!"content".equals(uri.getScheme())){toast(getString(R.string.attachment_unsupported));return;}
        pendingDeepBatch=new PendingDeepBatch(scope,model,encoding,new ArrayList<>(unique));
        ui.post(this::openPendingDeepBatch);
    }
    private void openPendingDeepBatch(){
        if(!foreground||pendingDeepBatch==null)return;
        PendingDeepBatch picked=pendingDeepBatch;pendingDeepBatch=null;
        String scope=picked.scope,model=picked.model;
        if(!deepMode||!deepAuthorized()||guestOnly||cloudMode||isUiBusy()||activeTab!=0||!ownsLoadedScope()||
                !scope.equals(loadedHistoryScope)||!model.equals(currentModel)||!knownModels.contains(model)){
            toast(getString(R.string.deep_locked));return;
        }
        if(voice!=null)voice.cancel();
        documentBatch=new DocumentBatchUi(this,model,AttachmentText.Encoding.values()[picked.encoding],
                ()->foreground&&!guestOnly&&!cloudMode&&deepMode&&!isUiBusy()&&activeTab==0&&ownsLoadedScope()
                &&scope.equals(loadedHistoryScope)&&model.equals(currentModel)&&knownModels.contains(model),
                this::deepAuthorized);
        documentBatch.show(picked.files);
    }
    private void openSavedDocumentBatch(String scope){
        if(!foreground||isFinishing()||isDestroyed()||!deepMode||guestOnly||cloudMode||isUiBusy()||activeTab!=0||
                !ownsLoadedScope()||!scope.equals(loadedHistoryScope))return;
        final String model=currentModel;
        if(model.isEmpty()||!knownModels.contains(model)){toast(getString(R.string.need_model));showTab(1);return;}
        if(voice!=null)voice.cancel();
        if(documentBatch!=null){documentBatch.pause();documentBatch=null;}
        documentBatch=new DocumentBatchUi(this,model,AttachmentText.Encoding.UNICODE,
            ()->foreground&&!guestOnly&&!cloudMode&&deepMode&&!isUiBusy()&&activeTab==0&&ownsLoadedScope()&&
                scope.equals(loadedHistoryScope)&&model.equals(currentModel)&&knownModels.contains(model),
            this::deepAuthorized);
        documentBatch.showSaved();
    }
    private void chooseAttachmentRange(String scope){
        if(isUiBusy()||cloudMode||!ownsLoadedScope()||!scope.equals(loadedHistoryScope))return;
        ScrollView scroll=new ScrollView(this);LinearLayout panel=column();panel.setPadding(dp(16),dp(8),dp(16),dp(8));scroll.addView(panel);
        if(normalAttachmentPresent()){toast(getString(R.string.normal_one_attachment));return;}
        margin(text(getString(R.string.normal_attachment_formats),12,WHITE,false),panel,0,6);
        margin(text(getString(R.string.normal_range_help),12,MUTED,false),panel,0,8);
        EditText segment=edit(getString(R.string.attachment_segment),"1",false);
        segment.setHint(R.string.normal_segment);
        segment.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);segment.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(3)});
        WorkbenchStyle.fieldLabel(this,panel,R.string.attachment_segment,segment);margin(segment,panel,0,6);
        EditText page=edit(getString(R.string.attachment_pdf_first),"1",false);
        page.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);page.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(5)});
        WorkbenchStyle.fieldLabel(this,panel,R.string.attachment_pdf_first,page);margin(page,panel,0,6);
        Spinner encoding=new Spinner(this);
        String[] encodings={getString(R.string.attachment_encoding_auto),"CP949 / MS949","Windows-31J (Shift-JIS)","GB18030","Big5"};
        ArrayAdapter<String> encAdapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,encodings);
        encAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);encoding.setAdapter(encAdapter);
        OnHandGlyphs.spinner(encoding);WorkbenchStyle.fieldLabel(this,panel,R.string.attachment_encoding,encoding);margin(encoding,panel,0,6);
        AlertDialog d=new AlertDialog.Builder(this).setTitle(R.string.attachment_select_range).setView(scroll)
            .setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.ok,null).create();
        d.show();WorkbenchWindow.fitCompact(this,d);d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                int seg=Integer.parseInt(segment.getText().toString().trim()),first=Integer.parseInt(page.getText().toString().trim());
                if(!DeepChatPolicy.normalSegment(seg)||!OcrPolicy.validPage(first))throw new NumberFormatException();
                d.dismiss();openAttachmentPicker(scope,false,0,first,seg,encoding.getSelectedItemPosition());
            }catch(NumberFormatException e){toast(getString(R.string.attachment_range_invalid));}
        });
    }
    private void chooseAttachmentOcr(String scope){
        if(isUiBusy()||cloudMode||!ownsLoadedScope()||!scope.equals(loadedHistoryScope))return;
        LinearLayout panel=column();panel.setPadding(dp(16),dp(8),dp(16),dp(8));
        margin(text(getString(R.string.attachment_ocr_notice),12,WHITE,false),panel,0,8);
        Spinner language=new Spinner(this);
        String[] choices={"English / Latin","한국어","中文","日本語"};
        ArrayAdapter<String> adapter=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,choices);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);language.setAdapter(adapter);
        String locale=getResources().getConfiguration().getLocales().get(0).getLanguage();
        language.setSelection("ko".equals(locale)?1:"zh".equals(locale)?2:"ja".equals(locale)?3:0);
        OnHandGlyphs.spinner(language);WorkbenchStyle.fieldLabel(this,panel,R.string.attachment_ocr_language,language);panel.addView(language,lp(-1,-2));
        EditText page=edit(getString(R.string.attachment_ocr_page),"1",false);
        page.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        page.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(5)});
        WorkbenchStyle.fieldLabel(this,panel,R.string.attachment_ocr_page,page);margin(page,panel,0,4);
        AlertDialog d=new AlertDialog.Builder(this).setTitle(R.string.attachment_ocr).setView(panel)
            .setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.attachment_ocr_image_pick,null).create();
        d.show();WorkbenchWindow.fitCompact(this,d);d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            int number;
            try{number=Integer.parseInt(page.getText().toString().trim());if(!OcrPolicy.validPage(number))throw new NumberFormatException();}
            catch(NumberFormatException e){toast(getString(R.string.attachment_ocr_bad_page));return;}
            int script=language.getSelectedItemPosition();d.dismiss();openAttachmentPicker(scope,true,script,number,1,0);
        });
    }
    private void openAttachmentPicker(String scope,boolean ocr,int script,int page,int segment,int encoding){
        clearAttachmentStatus();
        if(guestOnly||isUiBusy()||cloudMode||deepMode||!ownsLoadedScope()||!scope.equals(loadedHistoryScope))return;
        if(normalAttachmentPresent()){toast(getString(R.string.normal_one_attachment));return;}
        attachmentScope=scope;attachmentOcr=ocr;attachmentOcrScript=script;attachmentOcrPage=page;attachmentSegment=segment;attachmentEncoding=encoding;
        try{
            Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT);
            picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("*/*");picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if(ocr)picker.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"image/jpeg","image/png","image/webp","application/pdf"});
            startActivityForResult(picker,PICK_ATTACHMENT);
        }catch(Exception e){attachmentScope="";attachmentOcr=false;toast(getString(R.string.chat_export_unavailable));}
    }
    private void finishChatAttachment(int result,Intent data){
        String scope=attachmentScope;attachmentScope="";
        final boolean ocr=attachmentOcr;attachmentOcr=false;
        final int script=attachmentOcrScript,page=attachmentOcrPage,segment=attachmentSegment,encoding=attachmentEncoding;
        if(result!=RESULT_OK||data==null||data.getData()==null)return;
        Uri uri=data.getData();
        if(guestOnly||cloudMode||deepMode||isUiBusy()||!ownsLoadedScope()||!scope.equals(loadedHistoryScope)||!"content".equals(uri.getScheme())){
            toast(getString(R.string.attachment_scope_changed));return;
        }
        attachmentReading=true;long serial=++attachmentSerial;
        if(attachFileButton!=null)attachFileButton.setEnabled(false);
        if(sendButton!=null)sendButton.setEnabled(false);
        toast(getString(R.string.attachment_reading));
        try{io.execute(()->{
            AttachmentText.Result extracted=null;int error=R.string.attachment_invalid;
            try{
                String name=null;long bytes=-1;
                try(Cursor cursor=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)){
                    if(cursor!=null&&cursor.moveToFirst()){
                        int ni=cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME),si=cursor.getColumnIndex(OpenableColumns.SIZE);
                        if(ni>=0)name=cursor.getString(ni);
                        if(si>=0&&!cursor.isNull(si))bytes=cursor.getLong(si);
                    }
                }
                boolean pdf=PdfExcerpt.supports(name);
                boolean image=OcrPolicy.image(name);
                if(ocr&&(!pdf&&!image||script<0||script>=OcrPolicy.Script.values().length))throw new AttachmentText.Failure(AttachmentText.Problem.UNSUPPORTED);
                if(pdf&&Build.VERSION.SDK_INT<35)throw new AttachmentText.Failure(AttachmentText.Problem.PDF_VERSION);
                boolean office=OfficeText.supports(name);
                if(!ocr&&(!pdf&&!office&&!AttachmentText.supportsPlain(name)||name!=null&&name.toLowerCase(java.util.Locale.ROOT).endsWith(".zip")))
                    throw new AttachmentText.Failure(AttachmentText.Problem.UNSUPPORTED);
                int cap=DeepChatPolicy.normalLimit(pdf||image||office);
                if(bytes>cap||!DeepChatPolicy.normalSegment(segment))throw new AttachmentText.Failure(AttachmentText.Problem.TOO_LARGE);
                try(InputStream raw=getContentResolver().openInputStream(uri)){
                    if(raw==null)throw new AttachmentText.Failure(AttachmentText.Problem.INVALID);
                    InputStream in=new AttachmentText.BoundedSource(raw,cap);
                    if(ocr){
                        OcrPolicy.Script chosen=OcrPolicy.Script.values()[script];
                        extracted=pdf?PdfTextClient.ocr(this,name,in,chosen,page):ImageOcr.read(name,in,chosen);
                    }else {
                        if(encoding<0||encoding>=AttachmentText.Encoding.values().length)throw new AttachmentText.Failure(AttachmentText.Problem.INVALID);
                        extracted=pdf?PdfTextClient.read(this,name,in,page):AttachmentText.read(name,in,segment,AttachmentText.Encoding.values()[encoding]);
                    }
                }
            }catch(AttachmentText.Failure e){
                extracted=null;error=e.problem==AttachmentText.Problem.UNSUPPORTED?R.string.attachment_unsupported:
                    e.problem==AttachmentText.Problem.TOO_LARGE?R.string.attachment_too_large:
                    e.problem==AttachmentText.Problem.EMPTY?R.string.attachment_empty:
                    e.problem==AttachmentText.Problem.PDF_VERSION?R.string.attachment_pdf_version:
                    e.problem==AttachmentText.Problem.PDF_NO_TEXT?R.string.attachment_pdf_no_text:
                    e.problem==AttachmentText.Problem.PDF_PROTECTED?R.string.attachment_pdf_protected:
                    e.problem==AttachmentText.Problem.PDF_TIMEOUT?R.string.attachment_pdf_timeout:
                    e.problem==AttachmentText.Problem.OCR_NO_TEXT?R.string.attachment_ocr_empty:
                    e.problem==AttachmentText.Problem.OCR_BUSY?R.string.attachment_ocr_busy:
                    e.problem==AttachmentText.Problem.OCR_TIMEOUT?R.string.attachment_ocr_timeout:
                    e.problem==AttachmentText.Problem.OCR_PAGE?R.string.attachment_ocr_bad_page:
                    e.problem==AttachmentText.Problem.OCR_FAILED?R.string.attachment_ocr_failed:
                    e.problem==AttachmentText.Problem.RANGE?R.string.attachment_range_invalid:R.string.attachment_invalid;
            }catch(java.net.SocketTimeoutException e){
                extracted=null;error=R.string.batch_input_deadline;
            }catch(OutOfMemoryError e){
                extracted=null;error=R.string.attachment_too_large;
            }catch(Exception ignored){extracted=null;}
            final AttachmentText.Result preview=extracted;final int fail=error;
            ui.post(()->{
                if(isFinishing()||isDestroyed()||serial!=attachmentSerial)return;
                attachmentReading=false;
                if(attachFileButton!=null)attachFileButton.setEnabled(!chatBusy);
                updateDraftBudget();
                if(!foreground)return;
                if(guestOnly||cloudMode||deepMode||isUiBusy()||!ownsLoadedScope()||!scope.equals(loadedHistoryScope)||activeTab!=0){
                    toast(getString(R.string.attachment_scope_changed));return;
                }
                if(preview==null){
                    if(fail==R.string.attachment_too_large&&attachmentStatusView!=null){
                        attachmentStatusRes=fail;attachmentStatusScope=scope;paintAttachmentStatus();
                    }else toast(getString(fail));
                    return;
                }
                showAttachmentPreview(scope,preview);
            });
        });}catch(RuntimeException rejected){
            if(serial==attachmentSerial){
                attachmentReading=false;
                refreshWorkspaceControls();updateDraftBudget();
                if(foreground&&!isFinishing()&&!isDestroyed())toast(getString(R.string.attachment_invalid));
            }
        }
    }
    private void showAttachmentPreview(String scope,AttachmentText.Result preview){
        ScrollView scroll=new ScrollView(this);
        LinearLayout panel=column();panel.setPadding(dp(16),dp(8),dp(16),dp(8));scroll.addView(panel);
        margin(text(preview.name,15,WHITE,true),panel,0,6);
        margin(text(getString(R.string.attachment_notice),12,WHITE,false),panel,0,6);
        margin(text(getString(R.string.attachment_rpc_notice),12,MUTED,false),panel,0,6);
        if(preview.office)margin(text(getString(preview.name.toLowerCase(java.util.Locale.ROOT).endsWith(".zip")?
            R.string.attachment_source_zip_note:R.string.attachment_office_note),12,MUTED,false),panel,0,6);
        if(preview.segment>0)margin(text(getString(R.string.attachment_range_note,preview.segment,preview.rangeStart+1,preview.rangeEnd),12,MUTED,false),panel,0,6);
        if(preview.pdf){
            margin(text(getString(R.string.attachment_pdf_note,preview.pdfFirst,preview.pdfFirst+preview.pdfExamined-1,preview.pdfPages,preview.pdfTextPages),12,MUTED,false),panel,0,6);
            margin(text(getString(R.string.attachment_pdf_privacy),12,MUTED,false),panel,0,6);
        }
        if(preview.ocr){
            margin(text(getString(R.string.attachment_ocr_note),12,MUTED,false),panel,0,6);
            if(preview.ocrPage>0){
                margin(text(getString(R.string.attachment_ocr_pdf_page,preview.ocrPage,preview.ocrPages),12,MUTED,false),panel,0,6);
                margin(text(getString(R.string.attachment_pdf_privacy),12,MUTED,false),panel,0,6);
            }
        }
        if(preview.partial)margin(text(getString(R.string.attachment_partial),12,MUTED,true),panel,0,6);
        if (!hasAvailableAttachmentModel()){
            margin(text(getString(R.string.need_model),12,MUTED,false),panel,0,6);
            TextView readOnly=text(preview.text,14,WHITE,false);
            readOnly.setTextIsSelectable(false);
            readOnly.setSaveEnabled(false);
            readOnly.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            panel.addView(readOnly,lp(-1,-2));
            AlertDialog dialog=new AlertDialog.Builder(this).setTitle(R.string.attachment_preview)
                .setView(scroll).setPositiveButton(R.string.close,null).create();
            attachmentPreviewDialog=dialog;
            dialog.setOnDismissListener(d->{if(attachmentPreviewDialog==dialog)attachmentPreviewDialog=null;});
            if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            dialog.show();
            WorkbenchWindow.fit(this,dialog);
            return;
        }
        margin(text(getString(R.string.attachment_edited_scope),12,MUTED,false),panel,0,6);
        EditText excerpt=edit(getString(R.string.attachment_preview),preview.text,true);
        excerpt.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(AttachmentText.MAX_EXCERPT)});
        excerpt.setMinLines(4);excerpt.setMaxLines(10);excerpt.setSaveEnabled(false);excerpt.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);panel.addView(excerpt,lp(-1,-2));
        Button saveKnowledge=button(getString(R.string.knowledge_import_action),false);panel.addView(saveKnowledge,lp(-1,-2));
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(R.string.attachment_preview).setView(scroll)
            .setNegativeButton(R.string.cancel,null).setNeutralButton(R.string.attachment_copy_excerpt,null)
            .setPositiveButton(R.string.attachment_insert,null).create();
        attachmentPreviewDialog=dialog;
        dialog.setOnDismissListener(d->{if(attachmentPreviewDialog==dialog)attachmentPreviewDialog=null;});
        dialog.show();if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        WorkbenchWindow.fit(this,dialog);
        saveKnowledge.setOnClickListener(v->{
            if(attachmentPreviewDialog!=dialog||!canUseReviewedAttachment(scope))return;
            if(!preview.text.equals(excerpt.getText().toString())){toast(getString(R.string.knowledge_import_edited));return;}
            dialog.dismiss();if(voice!=null)voice.cancel();
            knowledgeWorkspaceUi=new KnowledgeWorkspaceUi(this,()->ownsReviewedAttachmentScope(scope));
            knowledgeWorkspaceUi.open(preview);
        });
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{
            if(!canUseReviewedAttachment(scope))return;
            final String reviewed=excerpt.getText().toString();
            if(reviewed.trim().isEmpty())return;
            AlertDialog copyReview=new AlertDialog.Builder(this).setTitle(R.string.attachment_copy_excerpt).setMessage(R.string.attachment_copy_notice)
                .setNegativeButton(R.string.cancel,null).setPositiveButton(R.string.ok,(d,w)->{
                    if(!canUseReviewedAttachment(scope))return;
                    android.content.ClipboardManager cb=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
                    if(cb!=null)cb.setPrimaryClip(SensitiveClipboard.text(preview.sourceName(),preview.sourceName()+"\n"+reviewed));
                }).show();
            WorkbenchWindow.fitCompact(this,copyReview);
        });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(!canUseReviewedAttachment(scope)){
                dialog.dismiss();toast(getString(R.string.attachment_scope_changed));return;
            }
            try{
                if(deepMode||normalAttachmentPresent()){toast(getString(R.string.normal_one_attachment));return;}
                String previous=chatInput.getText().toString();
                String combined=AttachmentText.includeReviewed(previous,preview,excerpt.getText().toString());
                String suffix=combined.substring(previous.length());
                lastAttachmentScope=scope;lastAttachmentLength=suffix.length();lastAttachmentDigest=LocalChatLibrary.digest(suffix);
                chatInput.setText(combined);chatInput.setSelection(combined.length());saveLocalDraft();
                dialog.dismiss();toast(getString(R.string.attachment_added));
            }catch(IllegalArgumentException e){toast(getString(R.string.attachment_context_limit));}
        });
    }

    private void clearExportRequest(){exportScope="";exportDigest="";exportModel="";exportJson=false;}
    private boolean chatExportOccupied(){
        return !exportScope.isEmpty()||chatExportWriting||artifactExportPending!=null||artifactExportWriting||artifactExportReview!=null||projectExportPending!=null;
    }
    private void chooseChatExport(){
        if(chatExportOccupied()){toast(getString(R.string.busy));return;}
        if(isUiBusy()||cloudMode||guestOnly||!ownsLoadedScope()||!historyReadable)return;
        if(history.length()==0){toast(getString(R.string.chat_export_empty));return;}
        AlertDialog chooser=new AlertDialog.Builder(this).setTitle(R.string.chat_export).setMessage(R.string.chat_export_notice)
            .setNegativeButton(R.string.cancel,null).setNeutralButton("JSON",(d,w)->beginChatExport(true))
            .setPositiveButton("Markdown",(d,w)->beginChatExport(false)).show();
        WorkbenchWindow.fitCompact(this,chooser);
    }
    private void beginChatExport(boolean json){
        if(chatExportOccupied()){toast(getString(R.string.busy));return;}
        if(!foreground||guestOnly||isUiBusy()||cloudMode||!ownsLoadedScope()||!historyReadable||history.length()==0)return;
        try{
            String raw=getPreferences(MODE_PRIVATE).getString(loadedHistoryScope,"");
            if(raw.length()>LocalChatLibrary.MAX_EXPORT){toast(getString(R.string.chat_export_large));return;}
            if(raw.isEmpty()||!new JSONArray(raw).toString().equals(history.toString())){
                toast(getString(R.string.chat_export_changed));return;
            }
            exportScope=loadedHistoryScope;exportDigest=LocalChatLibrary.digest(raw);exportModel=currentModel;exportJson=json;
            Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);
            picker.addCategory(Intent.CATEGORY_OPENABLE);
            picker.setType(json?"application/json":"text/markdown");
            picker.putExtra(Intent.EXTRA_TITLE,"OnHand-AI-"+System.currentTimeMillis()+(json?".json":".md"));
            startActivityForResult(picker,EXPORT_CHAT);
        }catch(Exception e){clearExportRequest();toast(getString(R.string.chat_export_unavailable));}
    }
    private void finishChatExport(int result,Intent data){
        String scope=exportScope,hash=exportDigest,model=exportModel;boolean json=exportJson;
        clearExportRequest();
        if(result!=RESULT_OK||data==null||data.getData()==null)return;
        if(guestOnly||isFinishing()||isDestroyed()||chatExportWriting||artifactExportPending!=null||projectExportPending!=null||artifactExportWriting||
            !"content".equals(data.getData().getScheme())||scope.isEmpty()||model.isEmpty()||
            !scope.startsWith("chat_v4_"+model+"_")||hash.length()!=64){
            toast(getString(R.string.chat_export_changed));return;
        }
        Uri destination=data.getData();
        android.content.SharedPreferences prefs=getPreferences(MODE_PRIVATE);
        final String user=getString(R.string.chat_export_user),assistant=getString(R.string.chat_export_assistant),other=getString(R.string.chat_export_other);
        chatExportWriting=true;
        try{
            io.execute(()->{
                int message=R.string.chat_export_failed;
                try{
                    String raw=prefs.getString(scope,"");
                    if(raw.length()>LocalChatLibrary.MAX_EXPORT)message=R.string.chat_export_large;
                    else if(raw.isEmpty()||!LocalChatLibrary.digest(raw).equals(hash))message=R.string.chat_export_changed;
                    else{
                        JSONArray snapshot=new JSONArray(raw);
                        String content=json?raw:LocalChatLibrary.markdown(model,localMessages(snapshot),user,assistant,other);
                        if(content.length()>LocalChatLibrary.MAX_EXPORT)message=R.string.chat_export_large;
                        else{
                            // Share the bounded provider write path without shrinking the existing chat export cap.
                            try(java.io.OutputStream out=getContentResolver().openOutputStream(destination,"wt")){
                                ArtifactFileExport.writeSnapshot(out,content.getBytes(StandardCharsets.UTF_8));
                            }
                            if(!Thread.currentThread().isInterrupted())message=R.string.chat_export_done;
                        }
                    }
                }catch(Exception ignored){}
                final int state=message;
                ui.post(()->{chatExportWriting=false;if(!isFinishing()&&!isDestroyed())toast(getString(state));});
            });
        }catch(RuntimeException rejected){chatExportWriting=false;toast(getString(R.string.chat_export_failed));}
    }
    /** Export one explicitly chosen rendered artifact; never run its contents or request broad storage access. */
    private boolean canExportArtifact(){
        return canExportArtifact(false,()->true);
    }
    private boolean canExportArtifact(boolean projectModal,java.util.function.BooleanSupplier guard){
        return foreground&&!guestOnly&&!isFinishing()&&!isDestroyed()&&activeTab==0&&!isUiBusy(projectModal)&&
            artifactExportPending==null&&!artifactExportWriting&&exportScope.isEmpty()&&!chatExportWriting&&guard.getAsBoolean()&&projectExportPending==null;
    }
    void requestArtifactExport(ArtifactFileExport payload){
        requestArtifactExport(payload,()->true,false,false,null);
    }
    void requestWorkspaceArtifactExport(ArtifactFileExport payload,java.util.function.BooleanSupplier guard,boolean projectModal){
        if(cloudMode||guard==null){toast(getString(R.string.busy));return;}
        requestArtifactExport(payload,()->!cloudMode&&guard.getAsBoolean(),projectModal,true,null);
    }
    void requestProjectVersionFile(ArtifactFileExport payload,PendingProjectExport source,java.util.function.BooleanSupplier guard){
        if(cloudMode||guard==null||source==null){toast(getString(R.string.busy));return;}
        requestArtifactExport(payload,()->!cloudMode&&guard.getAsBoolean(),true,true,source);
    }
    private void requestArtifactExport(ArtifactFileExport payload,java.util.function.BooleanSupplier guard,
            boolean projectModal,boolean workspace,PendingProjectExport source){
        if(payload==null||artifactExportReview!=null||!canExportArtifact(projectModal,guard)){toast(getString(R.string.busy));return;}
        final String filename=payload.filename(Math.max(0L,System.currentTimeMillis()));
        AlertDialog review=new AlertDialog.Builder(this).setTitle(R.string.artifact_file_export_title)
            .setMessage(getString(workspace?R.string.workspace_file_export_notice:R.string.artifact_file_export_notice,filename,payload.size()))
            .setNegativeButton(R.string.cancel,null)
            .setPositiveButton(R.string.ok,(d,w)->{
                if(artifactExportReview!=d||!canExportArtifact(projectModal,guard)){toast(getString(R.string.busy));return;}
                artifactExportPending=payload;projectExportPending=source;
                try{
                    Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType(payload.format.mime);
                    picker.putExtra(Intent.EXTRA_TITLE,filename);
                    startActivityForResult(picker,EXPORT_ARTIFACT);
                }catch(RuntimeException e){artifactExportPending=null;projectExportPending=null;toast(getString(R.string.chat_export_unavailable));}
            }).create();
        artifactExportReview=review;
        review.setOnDismissListener(d->{if(artifactExportReview==d)artifactExportReview=null;});
        if(review.getWindow()!=null)review.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        review.show();
        if(review.getWindow()!=null)review.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        WorkbenchWindow.fitCompact(this,review);
    }
    private void finishArtifactExport(int result,Intent data){
        final ArtifactFileExport inMemory=artifactExportPending;
        final PendingProjectExport source=projectExportPending;
        artifactExportPending=null;projectExportPending=null;
        if(result!=RESULT_OK)return;
        if((inMemory==null&&source==null)||(source!=null&&cloudMode)||guestOnly||isFinishing()||isDestroyed()||artifactExportWriting||
            chatExportWriting||!exportScope.isEmpty()||data==null||data.getData()==null||!"content".equals(data.getData().getScheme())){
            toast(getString(R.string.artifact_file_export_expired));return;
        }
        final Uri destination=data.getData();artifactExportWriting=true;
        try{
            io.execute(()->{
                int message=R.string.artifact_file_export_failed;
                try{
                    ArtifactFileExport payload=inMemory;
                    if(payload==null){
                        ProjectLibrary.State snapshot=new ProjectStore(getApplicationContext()).read().value;
                        ProjectLibrary.Version exact=snapshot.project(source.projectId)
                            .artifact(source.artifactId).version(source.ordinal);
                        payload=source.verify(exact.text);
                    }
                    if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException("Export interrupted");
                    try(java.io.OutputStream out=getContentResolver().openOutputStream(destination,"wt")){
                        payload.writeTo(out);
                    }
                    // Closing the provider is part of the operation; interrupted work is not success.
                    if(!Thread.currentThread().isInterrupted())message=R.string.artifact_file_export_done;
                }catch(Exception e){message=R.string.artifact_file_export_failed;}
                final int state=message;
                ui.post(()->{artifactExportWriting=false;if(!isFinishing()&&!isDestroyed())toast(getString(state));});
            });
        }catch(RuntimeException e){artifactExportWriting=false;toast(getString(R.string.artifact_file_export_failed));}
    }
    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if(code==PICK_VISION){
            boolean requested=visionPickerPending;visionPickerPending=false;
            if(requested&&result==RESULT_OK&&data!=null&&data.getData()!=null){
                pendingVisionUri=data.getData();ui.post(this::openPickedVision);
            }
            return;
        }
        if(code==PICK_ATTACHMENT){finishChatAttachment(result,data);return;}
        if(code==PICK_DOCUMENT_BATCH){finishDocumentBatch(result,data);return;}
        if(code==EXPORT_CHAT){finishChatExport(result,data);return;}
        if(code==EXPORT_ARTIFACT){finishArtifactExport(result,data);return;}
        if (code != PICK_GGUF || result != RESULT_OK || data == null || data.getData() == null) return;
        if(!canStartModelImport()){toast(getString(R.string.busy));return;}
        Uri uri = data.getData();
        String displayName = "model.gguf";
        try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) displayName = cursor.getString(idx);
            }
        } catch (Exception ignored) { }
        if (displayName == null || !displayName.toLowerCase().endsWith(".gguf")) {
            toast(getString(R.string.gguf_pick)); return;
        }
        final boolean starting=!OllamaForegroundService.isRunning();
        if(starting){
            try{OllamaForegroundService.requestStart(this);}
            catch(Exception failure){toast(getString(R.string.server_start_failed,failure.getMessage()));return;}
        }
        final String modelName = "imported-" + System.currentTimeMillis();
        ggufImportBusy=true;ggufImportCancelled=false;
        lastFailedPullModel="";
        if(downloadRetryButton!=null)downloadRetryButton.setVisibility(View.GONE);
        cancelPullButton.setEnabled(true);cancelPullButton.setVisibility(View.VISIBLE);
        downloadProgress.setVisibility(View.VISIBLE);downloadProgress.setIndeterminate(true);
        progressStatus.setText(getString(starting?R.string.download_server_wait:R.string.gguf_importing));
        io.execute(() -> {
            File copied = null, modelfile = null;
            Process registration=null;
            ModelDownloadBudget.TransferGate.Lease transfer=null;
            String importStatus = "";
            try {
                LocalStreamCancellation.check(()->ggufImportCancelled);
                transfer=ModelDownloadBudget.tryTransfer();
                if(transfer==null)throw new java.io.IOException(getString(R.string.busy));
                OllamaHttp.awaitReady(()->ggufImportCancelled);
                LocalStreamCancellation.check(()->ggufImportCancelled);
                ui.post(()->{if(!isFinishing()&&!isDestroyed()&&ggufImportBusy&&!ggufImportCancelled)
                    progressStatus.setText(getString(R.string.gguf_importing));});
                File imports = new File(getFilesDir(), "imports");
                if (!imports.exists() && !imports.mkdirs()) throw new Exception(getString(R.string.file_directory_failed));
                copied = new File(imports, modelName + ".gguf");
                modelfile = new File(imports, modelName + ".Modelfile");
                long available = new StatFs(imports.getAbsolutePath()).getAvailableBytes();
                long total = 0;
                try (InputStream in = getContentResolver().openInputStream(uri);
                     FileOutputStream out = new FileOutputStream(copied)) {
                    if (in == null) throw new Exception(getString(R.string.file_open_failed));
                    byte[] buf = new byte[1024 * 1024];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if(ggufImportCancelled||Thread.currentThread().isInterrupted())throw new InterruptedException("Import cancelled");
                        if(n>Long.MAX_VALUE-total)throw new java.io.IOException(getString(R.string.storage_low));
                        total += n;
                        if(available<ModelDownloadBudget.importRequiredBytes(total))
                            throw new java.io.IOException(getString(R.string.storage_low));
                        out.write(buf, 0, n);
                    }
                }
                if(ggufImportCancelled||Thread.currentThread().isInterrupted())throw new InterruptedException("Import cancelled");
                if(!NativeWeightPreflight.validGguf(copied,total))throw new java.io.IOException(getString(R.string.gguf_pick));
                if(new StatFs(imports.getAbsolutePath()).getAvailableBytes()<ModelDownloadBudget.registrationRequiredBytes(total))
                    throw new java.io.IOException(getString(R.string.storage_low));
                try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(modelfile), StandardCharsets.UTF_8)) {
                    w.write("FROM " + copied.getAbsolutePath() + "\n");
                }
                OllamaHttp.awaitReady(()->ggufImportCancelled);
                LocalStreamCancellation.check(()->ggufImportCancelled);
                ProcessBuilder pb = new ProcessBuilder(OllamaForegroundService.ollamaBinary(this).getAbsolutePath(),
                    "create", modelName, "-f", modelfile.getAbsolutePath());
                OllamaForegroundService.configureEnvironment(this, pb);
                LocalStreamCancellation.check(()->ggufImportCancelled);
                Process p = pb.start();registration=p;ggufRegistration=p;
                LocalStreamCancellation.check(()->ggufImportCancelled);
                StringBuilder output = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = GpuOffloadEvidence.readDiagnosticLine(reader)) != null) {
                        if(ggufImportCancelled||Thread.currentThread().isInterrupted())throw new InterruptedException("Import cancelled");
                        output.append(line).append('\n');
                        if(output.length()>3500)output.delete(0,output.length()-3500);
                        String now = line;
                        ui.post(() -> {if(!isFinishing()&&!isDestroyed()&&ggufImportBusy&&!ggufImportCancelled)progressStatus.setText(getString(R.string.gguf_register_progress,now));});
                    }
                }
                int exit = p.waitFor();
                if (exit != 0) throw new Exception(getString(R.string.error_create_exit,exit,output.toString()));
                String installed=OllamaHttp.confirmInstalledTag(modelName,()->ggufImportCancelled);
                importStatus = getString(R.string.gguf_register_done,installed);
                // The created Ollama model has its own blob, so remove the temporary copy.
                if (copied != null) copied.delete();
            } catch (Exception e) {
                InferenceSafetyPolicy.restoreInterrupt(e);
                importStatus = getString(R.string.gguf_import_error,UiText.error(this,e.getMessage()));
            } finally {
                if(registration!=null&&registration.isAlive())registration.destroyForcibly();
                ggufRegistration=null;
                if (modelfile != null) modelfile.delete();
                if (copied != null) copied.delete();
                if(transfer!=null)transfer.close();
            }
            String finalResult = importStatus;
            ui.post(() -> {
                ggufImportBusy=false;
                if(isFinishing()||isDestroyed())return;
                cancelPullButton.setEnabled(false);cancelPullButton.setVisibility(View.GONE);
                downloadProgress.setIndeterminate(false);downloadProgress.setVisibility(View.GONE);
                progressStatus.setText(ggufImportCancelled?getString(R.string.download_stopped):finalResult);
                refreshModels();
            });
        });
    }

    private void toast(String value) { Toast.makeText(this, value, Toast.LENGTH_SHORT).show(); }
}
