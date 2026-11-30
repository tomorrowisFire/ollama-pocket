package dot.qa.offlinetts;

import android.app.Activity;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Comparator;
import java.util.Set;

public final class VoiceControl extends Activity {
    private static final String ENGINE = "com.google.android.tts";
    private static final String ID = "offline.synthetic.control.v1";
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextToSpeech tts;
    private boolean finished;
    private boolean sawStart;
    private boolean boundOnlineOff() {
        return Settings.Global.getInt(getContentResolver(), "airplane_mode_on", -1) == 1 &&
               Settings.Global.getInt(getContentResolver(), "wifi_on", -1) == 0 &&
               Settings.Global.getInt(getContentResolver(), "mobile_data", -1) == 0;
    }
    private void result(String value) {
        if (finished) return;
        finished = true;
        try {
          var resultDir=getFilesDir().toPath();
          var staged=resultDir.resolve("result.tmp");
          Files.writeString(staged,"DOTQA_TTS_1:"+value+"\n",StandardCharsets.US_ASCII);
          Files.move(staged,resultDir.resolve("result.txt"),java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (java.io.IOException ignored) { }
        if (tts != null) tts.shutdown();
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (!boundOnlineOff()) { result("NOT_OFFLINE"); return; }
        try {
            ApplicationInfo info = getPackageManager().getApplicationInfo(ENGINE,0);
            if ((info.flags & (ApplicationInfo.FLAG_SYSTEM|ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))==0) {
                result("NO_TRUSTED_STOCK_ENGINE"); return;
            }
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            result("NO_TRUSTED_STOCK_ENGINE"); return;
        }
        tts = new TextToSpeech(this, status -> main.post(() -> ready(status)), ENGINE);
        main.postDelayed(() -> result("NO_COMPLETION_WITHIN_15S"),15000);
    }
    private void ready(int status) {
        if (finished) return;
        if (!boundOnlineOff() || status != TextToSpeech.SUCCESS || tts==null ||
            !ENGINE.equals(tts.getDefaultEngine())) { result("ENGINE_NOT_READY"); return; }
        Set<Voice> voices = tts.getVoices();
        if (voices == null) { result("NO_INSTALLED_LOCAL_EN_VOICE"); return; }
        Voice v=voices.stream()
            .filter(x -> "en".equals(x.getLocale().getLanguage()))
            .filter(x -> !x.isNetworkConnectionRequired())
            .filter(x -> x.getFeatures()!=null && !x.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED))
            .sorted(Comparator.comparing(Voice::getName)).findFirst().orElse(null);
        if (v==null || tts.setVoice(v)!=TextToSpeech.SUCCESS || !v.equals(tts.getVoice())) {
            result("NO_INSTALLED_LOCAL_EN_VOICE"); return;
        }
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { if(ID.equals(id)) main.post(() -> sawStart=true); }
            @Override public void onError(String id) { if(ID.equals(id)) main.post(() -> result("SYNTHESIS_ERROR")); }
            @Override public void onDone(String id) {
                if (ID.equals(id)) main.post(() -> result(sawStart && boundOnlineOff() ?
                    "CALLBACK_READY_CHECK_WAV" : "CALLBACK_SCOPE_INVALID"));
            }
        });
        if (tts.synthesizeToFile("Rain tapped the little blue window.",new Bundle(),
            new File(getFilesDir(),"known.wav"),ID)!=TextToSpeech.SUCCESS) result("SYNTHESIS_NOT_QUEUED");
    }
    @Override protected void onDestroy() { if (tts!=null) tts.shutdown(); super.onDestroy(); }
}
