package com.ollamapocket.app;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Reproducible, on-device decode/prefill benchmark; never uploads prompts,
 * device information, results or the user's conversation.
 * The warmup is excluded from scores. Native engine timings, not character
 * count, determine actual token rates.
 *
 * Limitations: not a 30-minute thermal test, prompt caching can differ between
 * engines, and an APK build cannot validate physical device performance.
 */
public final class ModelBenchmark {
    private static final int TOKENS = 72;
    private static final int WARMUP_TOKENS = 12;
    private static final int REPEATS = 3;
    private static final int TIMEOUT_MS = 180_000;
    private static final String PROMPT =
            "Explain how the memory hierarchy of a computer works, including CPU caches, " +
            "system RAM, GPU shared memory, storage, latency, bandwidth, and energy use. " +
            "Explain how an autoregressive transformer generates tokens and why KV cache " +
            "and quantized model weights affect throughput. Include two clear examples. " +
            "Write a complete, continuous technical explanation of at least 180 words. " +
            "Continue explaining details and do not stop after a single sentence.";

    private volatile boolean canceled;
    private volatile Thread worker;
    private volatile HttpURLConnection activeConnection;
    private static AutoReasonReview autoReasonReview;
    private static final java.util.concurrent.atomic.AtomicBoolean AUTO_REASON_QUERY=new java.util.concurrent.atomic.AtomicBoolean();

    private static final class Sample {
        double promptTps;
        double decodeTps;
        long firstTokenMs = -1;
        long elapsedMs;
        long generated;
        long promptCount;
        long minFreeMiB=Long.MAX_VALUE;
    }

    private static final class Reading {
        long freeMiB;
        float batteryC = Float.NaN;
        int thermal = -1;

        static Reading capture(Context context) {
            Reading r = new Reading();
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(info);
                r.freeMiB = info.availMem >> 20;
            }
            Intent battery = context.registerReceiver(null,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (battery != null) {
                int x = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
                if (x >= 0) r.batteryC = x / 10f;
            }
            if (Build.VERSION.SDK_INT >= 29) {
                PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
                if (pm != null) r.thermal = pm.getCurrentThermalStatus();
            }
            return r;
        }
    }

    private static String engineLabel(Context c,String mode){
        return "cpu".equals(mode)?"CPU · Ollama":"gpu".equals(mode)?"GPU · Vulkan":c.getString(R.string.bench_rpc);
    }
    private static String decimal(Context c,double value,int digits){
        return Double.isFinite(value)?String.format(c.getResources().getConfiguration().getLocales().get(0),"%."+digits+"f",value):c.getString(R.string.metric_unavailable);
    }
    private static String metricTemperature(Context c,double value){
        return Double.isFinite(value)?decimal(c,value,1)+"℃":c.getString(R.string.metric_unavailable);
    }
    private static String metricThermal(Context c,int value){
        return value>=0?Integer.toString(value):c.getString(R.string.metric_unavailable);
    }
    private static String errorLabel(Context c,String error){
        if(error==null||error.isEmpty())return c.getString(R.string.metric_unavailable);
        switch(error){
            case "검사 취소":return c.getString(R.string.bench_cancelled_error);
            case "기기가 심하게 뜨거워져 안전을 위해 검사 중단":return c.getString(R.string.bench_hot);
            case "Android 저메모리 경고로 검사 중단":return c.getString(R.string.bench_memory);
            case "Ollama 서버 중지":return c.getString(R.string.test_need_server);
            case "Vulkan 실행 파일 없음":return c.getString(R.string.compute_gpu_missing);
            case "기기 Vulkan compute 미보고":return c.getString(R.string.compute_gpu_unavailable);
            case "호스트 세션·활성 보조 노드 없음":return c.getString(R.string.coop_connect_first);
            default:return UiText.error(c,error);
        }
    }
    public static final class EngineResult {
        public final String mode;
        public final String name;
        public String error = "";
        public double decodeTps;
        public double prefillTps;
        public double ttftMs;
        public double decayPct;
        public long minFreeMiB;
        public float batteryStartC = Float.NaN, batteryEndC = Float.NaN;
        public int thermalStart = -1, thermalEnd = -1;
        public int passes;
        final int expectedPasses;
        EngineResult(String mode,String name){this(mode,name,REPEATS);}
        EngineResult(String mode,String name,int expectedPasses) {
            this.mode=mode;this.name=name;this.expectedPasses=expectedPasses;
        }
        public boolean valid() {
            return passes==expectedPasses&&Double.isFinite(decodeTps)&&decodeTps>0&&
                Double.isFinite(ttftMs)&&ttftMs>=0&&Double.isFinite(decayPct)&&decayPct>=0&&decayPct<=100&&
                thermalStart<3&&thermalEnd<3&&error.isEmpty();
        }
        boolean recommendable(){
            return valid()&&BenchmarkProfile.recommendableResources(minFreeMiB,thermalStart,thermalEnd,decayPct);
        }
        String localizedSummary(Context c){
            String name=engineLabel(c,mode);
            if(!valid())return c.getString(R.string.bench_unmeasured,name,errorLabel(c,error));
            return c.getString(R.string.bench_rates,name,decimal(c,decodeTps,1),prefillTps>0?decimal(c,prefillTps,1):c.getString(R.string.metric_unavailable))+"\n"+
                c.getString(R.string.bench_latency,decimal(c,ttftMs,0),decimal(c,decayPct,1),passes,expectedPasses)+"\n"+
                c.getString(R.string.bench_resources,minFreeMiB,metricTemperature(c,batteryStartC),metricTemperature(c,batteryEndC),
                    metricThermal(c,thermalStart),metricThermal(c,thermalEnd));
        }
        JSONObject structured()throws Exception{
            return new JSONObject().put("mode",mode).put("error",error).put("decode",decodeTps)
                .put("prefill",prefillTps).put("ttft",ttftMs).put("decay",decayPct).put("ram",minFreeMiB)
                .put("batteryStart",Float.isFinite(batteryStartC)?(Object)Double.valueOf(batteryStartC):JSONObject.NULL)
                .put("batteryEnd",Float.isFinite(batteryEndC)?(Object)Double.valueOf(batteryEndC):JSONObject.NULL)
                .put("thermalStart",thermalStart).put("thermalEnd",thermalEnd).put("passes",passes);
        }
        static EngineResult fromStructured(JSONObject o,int repeats)throws Exception{
            String mode=o.getString("mode");
            if(!Arrays.asList("cpu","gpu","cooperative").contains(mode))throw new IOException("Invalid engine");
            EngineResult e=new EngineResult(mode,mode,repeats);
            e.error=o.getString("error");e.decodeTps=o.getDouble("decode");e.prefillTps=o.getDouble("prefill");
            e.ttftMs=o.getDouble("ttft");e.decayPct=o.getDouble("decay");e.minFreeMiB=o.getLong("ram");
            e.batteryStartC=o.isNull("batteryStart")?Float.NaN:(float)o.getDouble("batteryStart");
            e.batteryEndC=o.isNull("batteryEnd")?Float.NaN:(float)o.getDouble("batteryEnd");
            e.thermalStart=o.getInt("thermalStart");e.thermalEnd=o.getInt("thermalEnd");e.passes=o.getInt("passes");
            if(e.passes<0||e.passes>repeats||e.minFreeMiB<0||!Double.isFinite(e.decodeTps)||!Double.isFinite(e.prefillTps)||
                !Double.isFinite(e.ttftMs)||!Double.isFinite(e.decayPct))throw new IOException("Invalid benchmark");
            return e;
        }
        public String summary() {
            if (!valid()) return name + ": 미측정 · " + error;
            return String.format(Locale.KOREA,
                    "%s: 생성 %.1f tok/s · 프롬프트 %.1f tok/s\n" +
                    "첫 출력 %.0fms · 반복 속도 저하 %.1f%% · 완료 %d/%d\n" +
                    "최소 가용 RAM %d MiB · 배터리 %.1f→%.1f℃ · 열 상태 %d→%d",
                    name, decodeTps, prefillTps, ttftMs, decayPct,
                    passes, expectedPasses, minFreeMiB,
                    batteryStartC, batteryEndC, thermalStart, thermalEnd);
        }
    }

    public static final class Report {
        public final String model;
        public final List<EngineResult> results = new ArrayList<>();
        public String recommendedMode;
        public String recommendedName;
        public boolean interrupted;
        BenchmarkProfile profile;
        final int repeats;
        Report(String model){this(model,REPEATS);}
        Report(String model,int repeats){this.model=model;this.repeats=repeats;}
        String localizedText(Context c){
            StringBuilder s=new StringBuilder(c.getString(R.string.bench_header,model,WARMUP_TOKENS,TOKENS,repeats)).append("\n\n");
            for(EngineResult result:results)s.append(result.localizedSummary(c)).append("\n\n");
            s.append(c.getString(R.string.bench_npu)).append('\n');
            s.append(recommendedMode==null?c.getString(R.string.bench_no_best):
                c.getString(R.string.bench_best,engineLabel(c,recommendedMode))).append('\n');
            if(interrupted)s.append(c.getString(R.string.bench_interrupted)).append('\n');
            return s.append('\n').append(c.getString(R.string.bench_limitations)).toString();
        }
        String structured()throws Exception{
            org.json.JSONArray values=new org.json.JSONArray();
            for(EngineResult e:results)values.put(e.structured());
            return new JSONObject().put("schema",repeats==2?1:2).put("repeats",repeats).put("model",model).put("results",values)
                .put("recommended",recommendedMode==null?JSONObject.NULL:recommendedMode).put("interrupted",interrupted).toString();
        }
        static Report fromStructured(String value,String expectedModel)throws Exception{
            if(value==null||value.length()>120000)throw new IOException("Invalid report");
            JSONObject o=new JSONObject(value);
            int repeats=BenchmarkStats.reportRepeats(o.getInt("schema"),o.optInt("repeats",0));
            if(!expectedModel.equals(o.getString("model")))throw new IOException("Invalid report scope");
            Report r=new Report(expectedModel,repeats);org.json.JSONArray list=o.getJSONArray("results");
            if(list.length()>3)throw new IOException("Invalid report size");
            for(int i=0;i<list.length();i++)r.results.add(EngineResult.fromStructured(list.getJSONObject(i),repeats));
            r.recommendedMode=o.isNull("recommended")?null:o.getString("recommended");
            if(r.recommendedMode!=null&&!Arrays.asList("cpu","gpu","cooperative").contains(r.recommendedMode))throw new IOException("Invalid recommendation");
            r.interrupted=o.getBoolean("interrupted");
            if(r.recommendedMode!=null){
                boolean eligible=false;
                for(EngineResult e:r.results)if(r.recommendedMode.equals(e.mode)&&e.recommendable())eligible=true;
                if(!eligible||r.interrupted)r.recommendedMode=null;
            }
            return r;
        }
        public String text() {
            StringBuilder s = new StringBuilder();
            s.append("OnHand AI · 모델 최적화 벤치마크\n")
                .append("모델: ").append(model).append("\n")
                .append("측정: 각 엔진 준비 후 워밍업 ").append(WARMUP_TOKENS)
                .append("토큰(점수 제외), 본 측정 ").append(TOKENS)
                .append("토큰 × ").append(repeats).append("회\n")
                .append("동일 RAW 프롬프트 · 컨텍스트 2048 · 온도 0 · 시드 7\n\n");
            for (EngineResult result: results) {
                s.append(result.summary()).append("\n\n");
            }
            s.append("NPU: 실제 추론 백엔드 미탑재, 점수 미산정\n");
            if (recommendedMode != null)
                s.append("가장 빠른 확인된 모드: ").append(recommendedName).append("\n");
            else s.append("통과한 비교 결과 없음\n");
            if (interrupted) s.append("사용자가 검사를 중단했습니다.\n");
            s.append("\n참고: 토큰 속도는 엔진이 반환한 실제 생성·평가 통계입니다. " +
                "배터리 온도는 SoC 온도가 아니며, 속도 저하는 짧은 반복 측정의 변화량이지 " +
                "30분 안정성 인증이 아닙니다. 앱 버전·모델·기기 상태에 따라 달라집니다.\n" +
                "이 결과는 기기에만 저장되며 자동 업로드되지 않습니다.");
            return s.toString();
        }
    }

    public interface Progress { void update(String message); }

    public void cancel() {
        canceled = true;
        HttpURLConnection conn = activeConnection;
        if (conn != null) conn.disconnect();
        Thread t = worker;
        if (t != null) t.interrupt();
        GpuRunner.stop();
        DistributedRunner.stop();
    }

    private void check(Context context) throws Exception {
        if (canceled || Thread.currentThread().isInterrupted())
            throw new InterruptedIOException("검사 취소");
        Reading reading = Reading.capture(context);
        if (Build.VERSION.SDK_INT >= 29 &&
                reading.thermal >= PowerManager.THERMAL_STATUS_SEVERE)
            throw new IOException("기기가 심하게 뜨거워져 안전을 위해 검사 중단");
        ActivityManager am = (ActivityManager)context.getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null) {
            ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(m);
            if (m.lowMemory)
                throw new IOException("Android 저메모리 경고로 검사 중단");
        }
    }

    private static JSONObject requestBody(String mode, String model, int predict) throws Exception {
        JSONObject body = new JSONObject();
        if ("cpu".equals(mode)) {
            body.put("model", model);
            body.put("prompt", PROMPT);
            body.put("raw", true);
            body.put("stream", true);
            body.put("keep_alive", "5m");
            body.put("options", new JSONObject()
                    .put("num_ctx", 2048).put("num_predict", predict)
                    .put("num_gpu", 0)
                    .put("num_thread", Math.max(1, Math.min(6,
                            Runtime.getRuntime().availableProcessors())))
                    .put("temperature", 0).put("seed", 7));
        } else {
            body.put("prompt", PROMPT);
            body.put("stream", true);
            body.put("cache_prompt", false);
            body.put("n_predict", predict);
            body.put("temperature", 0);
            body.put("seed", 7);
        }
        return body;
    }

    private Sample measure(Context context, String model, String mode, int tokens)
            throws Exception {
        check(context);
        String endpoint = "cpu".equals(mode)
                ? "http://127.0.0.1:11434/api/generate"
                : ("gpu".equals(mode) ? GpuRunner.url()
                   : DistributedRunner.url()) + "/completion";
        HttpURLConnection conn = (HttpURLConnection)new URL(endpoint).openConnection(java.net.Proxy.NO_PROXY);
        activeConnection = conn;
        conn.setRequestMethod("POST");
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout(4000);
        conn.setReadTimeout(TIMEOUT_MS);
        conn.setUseCaches(false);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setRequestProperty("Accept", "cpu".equals(mode) ?
                "application/x-ndjson" : "text/event-stream");
        long started = SystemClock.elapsedRealtime();
        Sample sample = new Sample();
        final long[] lastCheck={0};
        try {
            byte[] bytes = requestBody(mode,model,tokens).toString()
                    .getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(bytes.length);
            try(OutputStream out = conn.getOutputStream()) { out.write(bytes); }
            int responseCode = conn.getResponseCode();
            if (responseCode < 200 || responseCode >= 300)
                throw new IOException(mode + " 추론 HTTP " + responseCode);
            try(BufferedReader reader=LocalInferenceStream.strictUtf8(conn.getInputStream())) {
                BenchmarkSampleProtocol.Measurement measured=BenchmarkSampleProtocol.read(
                    reader,"cpu".equals(mode),tokens,()->canceled,hasText->{
                        if(canceled||Thread.currentThread().isInterrupted())throw new InterruptedIOException("검사 취소");
                        long now=SystemClock.elapsedRealtime();
                        if(now-started>300_000)throw new java.net.SocketTimeoutException("Benchmark deadline");
                        if(now-lastCheck[0]>=1000){
                            check(context);
                            if("cooperative".equals(mode)&&!DistributedRunner.peersAvailable(context))
                                throw new IOException("RPC peer disconnected");
                            sample.minFreeMiB=Math.min(sample.minFreeMiB,Reading.capture(context).freeMiB);
                            lastCheck[0]=now;
                        }
                        if(hasText&&sample.firstTokenMs<0)sample.firstTokenMs=now-started;
                    });
                sample.generated=measured.generated;
                sample.promptCount=measured.promptCount;
                sample.decodeTps=measured.decodeTps;
                sample.promptTps=measured.promptTps;
            }
            check(context);
            if("cooperative".equals(mode)&&!DistributedRunner.peersAvailable(context))throw new IOException("RPC peer disconnected");
            sample.minFreeMiB=Math.min(sample.minFreeMiB,Reading.capture(context).freeMiB);
            sample.elapsedMs = SystemClock.elapsedRealtime() - started;
            if(!BenchmarkProfile.adequateTokens(sample.generated,tokens) || !Double.isFinite(sample.decodeTps) || sample.decodeTps <= 0
                    || sample.firstTokenMs < 0)
                throw new IOException("토큰 통계 부족 또는 첫 출력 누락: " +
                        sample.generated + " tokens");
            return sample;
        } finally {
            activeConnection = null;
            conn.disconnect();
        }
    }

    private EngineResult measureEngine(Context context, String model, String mode,
                                       Progress progress) {
        EngineResult result = new EngineResult(mode,
                "cpu".equals(mode) ? "CPU · Ollama" :
                ("gpu".equals(mode) ? "GPU · Vulkan" : "협력 RPC"));
        Context locale=OnHandsLocale.wrap(context);
        String displayEngine=engineLabel(locale,mode);
        Reading before=Reading.capture(context);
        result.batteryStartC=before.batteryC;
        result.thermalStart=before.thermal;
        result.minFreeMiB=before.freeMiB;
        Integer gpuGeneration=null;
        try {
            progress.update(locale.getString(R.string.bench_preparing,displayEngine));
            check(context);
            if("cpu".equals(mode)) {
                GpuRunner.stop();DistributedRunner.stop();
                if(!OllamaForegroundService.isRunning()) throw new IOException("Ollama 서버 중지");
            } else if("gpu".equals(mode)) {
                DistributedRunner.stop();
                if(!GpuRunner.packaged(context)) throw new IOException("Vulkan 실행 파일 없음");
                if(!ComputeProfiler.scan(context).gpuCompute)
                    throw new IOException("기기 Vulkan compute 미보고");
                StringBuilder reason=new StringBuilder();
                if(!GpuRunner.ensure(context,model,reason,()->canceled))
                    throw new IOException("GPU 오프로드 불가: "+reason);
                gpuGeneration=GpuRunner.streamGeneration(model);
                if(gpuGeneration==null)throw new IOException("GPU generation changed");
            } else {
                GpuRunner.stop();
                CoopSession session=CoopSession.get(context);
                if(!"host".equals(session.role()) || session.connectedRpcEndpoints().isEmpty())
                    throw new IOException("호스트 세션·활성 보조 노드 없음");
                StringBuilder reason=new StringBuilder();
                if(!DistributedRunner.ensure(context,model,reason,()->canceled))
                    throw new IOException("분산 모델 로딩 실패: "+reason);
            }

            progress.update(locale.getString(R.string.bench_warmup,displayEngine));
            Sample warmup=measure(context,model,mode,WARMUP_TOKENS);
            result.minFreeMiB=Math.min(result.minFreeMiB,warmup.minFreeMiB);
            List<Double> tgs=new ArrayList<>(), pps=new ArrayList<>(), firsts=new ArrayList<>();
            for(int i=0;i<REPEATS;i++) {
                check(context);
                progress.update(locale.getString(R.string.bench_measuring,displayEngine,i+1,REPEATS));
                Sample m=measure(context,model,mode,TOKENS);
                result.passes++;
                result.minFreeMiB=Math.min(result.minFreeMiB,m.minFreeMiB);
                tgs.add(m.decodeTps);
                pps.add(m.promptTps);
                firsts.add((double)m.firstTokenMs);
                Reading now=Reading.capture(context);
                result.minFreeMiB=Math.min(result.minFreeMiB,now.freeMiB);
            }
            double decode=BenchmarkStats.strictMedian(tgs,REPEATS,false);
            double first=BenchmarkStats.strictMedian(firsts,REPEATS,true);
            double prefill=BenchmarkStats.strictMedian(pps,REPEATS,false);
            double decay=BenchmarkStats.worstDrop(tgs,REPEATS);
            if(!Double.isFinite(decode)||!Double.isFinite(first)||!Double.isFinite(decay))
                throw new IOException("Incomplete benchmark samples");
            result.decodeTps=decode;
            result.prefillTps=Double.isFinite(prefill)?prefill:0; // unavailable if any prefill measurement is absent
            result.ttftMs=first;
            result.decayPct=decay;
            if("gpu".equals(mode)&&!GpuRunner.finishSuccessfulStream(context,model,gpuGeneration,()->canceled))
                throw new IOException("GPU generation changed or inference stopped");
        } catch (Exception e) {
            result.error=e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();
        } finally {
            Reading after=Reading.capture(context);
            result.minFreeMiB=Math.min(result.minFreeMiB,after.freeMiB);
            result.batteryEndC=after.batteryC;
            result.thermalEnd=after.thermal;
            if("gpu".equals(mode))GpuRunner.stop();
            if("cooperative".equals(mode))DistributedRunner.stop();
        }
        return result;
    }

    static String modelDigest(Context context,String model){
        try{
            org.json.JSONArray list=OllamaHttp.get("/api/tags").optJSONArray("models");
            if(list==null||list.length()>4096)return "";
            for(int i=0;i<list.length();i++){
                JSONObject row=list.optJSONObject(i);
                if(row!=null&&model.equals(row.optString("name","")))return BenchmarkProfile.normalizeDigest(row.optString("digest",""));
            }
        }catch(Exception ignored){}
        return "";
    }
    static String runtimeIdentity(Context context){
        try{
            android.content.pm.PackageInfo info=context.getPackageManager().getPackageInfo(context.getPackageName(),0);
            return LocalChatLibrary.digest(context.getPackageName()+"|"+info.versionName+"|"+info.lastUpdateTime+"|"+Build.FINGERPRINT+"|profile-v1");
        }catch(Exception e){return "";}
    }
    static BenchmarkProfile freshProfile(Context context,String model,String digest,String runtime){
        String raw=context.getSharedPreferences("ai_pocket_bench",Context.MODE_PRIVATE).getString("routing_"+model,null);
        return BenchmarkProfile.read(raw,model,digest,runtime,System.currentTimeMillis());
    }
    static String measuredAutoRoute(Context context,String model){
        return measuredAutoDecision(context,model).route;
    }
    /** Worker only: both inference and the explicit read-only explanation use this exact lookup. */
    static BenchmarkProfile.Decision measuredAutoDecision(Context context,String model){
        try{
            String raw=context.getSharedPreferences("ai_pocket_bench",Context.MODE_PRIVATE).getString("routing_"+model,null);
            return BenchmarkProfile.measuredDecision(raw,model,()->runtimeIdentity(context),()->modelDigest(context,model),System::currentTimeMillis);
        }catch(RuntimeException e){return BenchmarkProfile.unavailable(model);}
    }
    /** UI-thread lifecycle hook. A canceled metadata lookup may finish, but cannot republish its window. */
    static void cancelAutoReason(Activity owner){
        AutoReasonReview current=autoReasonReview;if(current!=null&&current.owner==owner)current.close();
    }
    static void showAutoReason(Activity owner,String model,String selectedMode,java.util.function.BooleanSupplier eligible){
        if(owner==null||owner.isFinishing()||owner.isDestroyed()||eligible==null||!eligible.getAsBoolean())return;
        if(model==null||model.isEmpty()||selectedMode==null){
            android.widget.Toast.makeText(owner,R.string.test_need_model,android.widget.Toast.LENGTH_SHORT).show();return;
        }
        AutoReasonReview old=autoReasonReview;if(old!=null)old.close();
        if(!AUTO_REASON_QUERY.compareAndSet(false,true)){
            android.widget.Toast.makeText(owner,R.string.busy,android.widget.Toast.LENGTH_SHORT).show();return;
        }
        AutoReasonReview next=null;
        try{next=new AutoReasonReview(owner,model,selectedMode,eligible);autoReasonReview=next;next.show();}
        catch(RuntimeException|OutOfMemoryError failure){
            AUTO_REASON_QUERY.set(false);if(next!=null)next.close();
            android.widget.Toast.makeText(owner,R.string.bench_reason_metadata,android.widget.Toast.LENGTH_SHORT).show();
        }
    }
    private static int autoReasonLabel(BenchmarkProfile.Reason reason){
        switch(reason){
            case NO_PROFILE:return R.string.bench_reason_no_profile;
            case INVALID_PROFILE:return R.string.bench_reason_invalid;
            case INCOMPLETE_COMPARISON:return R.string.bench_reason_incomplete;
            case MODEL_MISMATCH:return R.string.bench_reason_model;
            case EXPIRED:return R.string.bench_reason_expired;
            case CLOCK:return R.string.bench_reason_clock;
            case CPU_UNSAFE:return R.string.bench_reason_cpu_unsafe;
            case CPU_THERMAL_UNKNOWN:return R.string.bench_reason_cpu_thermal;
            case GPU_THERMAL_UNKNOWN:return R.string.bench_reason_gpu_thermal;
            case GPU_RESOURCES:return R.string.bench_reason_gpu_resources;
            case GPU_GAIN:return R.string.bench_reason_gpu_gain;
            case GPU_TTFT:return R.string.bench_reason_gpu_ttft;
            case GPU_SELECTED:return R.string.bench_reason_gpu_selected;
            case RUNTIME_MISMATCH:return R.string.bench_reason_runtime;
            case MODEL_DIGEST_MISMATCH:return R.string.bench_reason_digest;
            default:return R.string.bench_reason_metadata;
        }
    }
    private static String autoReasonText(Context context,BenchmarkProfile.Decision value){
        String title=value.route==null?context.getString(R.string.bench_reason_held):
            context.getString(R.string.bench_reason_route,value.route.toUpperCase(Locale.ROOT));
        StringBuilder text=new StringBuilder(title).append("\n\n").append(context.getString(autoReasonLabel(value.reason)));
        java.text.DateFormat date=java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.MEDIUM,
            context.getResources().getConfiguration().getLocales().get(0));
        if(value.measuredAt>0)text.append("\n\n").append(context.getString(R.string.bench_reason_measured,date.format(new Date(value.measuredAt))));
        if(value.checkedAt>0)text.append("\n").append(context.getString(R.string.bench_reason_checked,date.format(new Date(value.checkedAt))));
        return text.toString();
    }
    /** Owns only a read-only dialog and one bounded metadata query, never an engine or benchmark run. */
    private static final class AutoReasonReview {
        final Activity owner;
        final Context app;
        final String model,mode;
        final java.util.function.BooleanSupplier eligible;
        volatile boolean closed;
        volatile android.content.SharedPreferences watchedPreferences;
        Thread worker;
        AlertDialog dialog;
        final android.content.SharedPreferences.OnSharedPreferenceChangeListener changed;
        AutoReasonReview(Activity owner,String model,String mode,java.util.function.BooleanSupplier eligible){
            this.owner=owner;this.app=owner.getApplicationContext();this.model=model;this.mode=mode;this.eligible=eligible;
            changed=(preferences,key)->{if(key==null||"compute_preference".equals(key))owner.runOnUiThread(this::close);};
        }
        void show(){
            LinearLayout panel=new LinearLayout(owner);panel.setOrientation(LinearLayout.VERTICAL);
            int pad=(int)(16*owner.getResources().getDisplayMetrics().density);panel.setPadding(pad,pad,pad,pad);
            TextView notice=new TextView(owner);notice.setSaveEnabled(false);notice.setAutoLinkMask(0);
            notice.setText(owner.getString(R.string.model_label)+": "+model+"\n\n"+owner.getString(R.string.bench_reason_notice));
            WorkbenchStyle.label(owner,notice,14,false,false);panel.addView(notice,WorkbenchStyle.row(owner));
            ProgressBar spinner=new ProgressBar(owner);panel.addView(spinner,WorkbenchStyle.row(owner));
            TextView status=new TextView(owner);status.setSaveEnabled(false);status.setAutoLinkMask(0);
            status.setText(R.string.bench_reason_loading);status.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
            WorkbenchStyle.label(owner,status,14,false,false);panel.addView(status,WorkbenchStyle.row(owner));
            ScrollView scroll=new ScrollView(owner);scroll.setSaveEnabled(false);scroll.addView(panel);
            dialog=new AlertDialog.Builder(owner).setTitle(R.string.bench_reason_title).setView(scroll)
                .setNegativeButton(R.string.close,null).create();
            dialog.setOnDismissListener(d->close());
            if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            dialog.show();
            if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            WorkbenchWindow.fit(owner,dialog);
            worker=new Thread(()->{
                BenchmarkProfile.Decision answer=null;
                android.content.SharedPreferences preferences=null;
                try{
                    if(closed||Thread.currentThread().isInterrupted())return;
                    // Obtain/read preferences on the worker; the listener only invalidates ownership.
                    preferences=owner.getPreferences(Context.MODE_PRIVATE);
                    watchedPreferences=preferences;preferences.registerOnSharedPreferenceChangeListener(changed);
                    if(closed||Thread.currentThread().isInterrupted())return;
                    if(mode.equals(preferences.getString("compute_preference","auto")))answer=measuredAutoDecision(app,model);
                    // A preference change while metadata was read cannot publish the old inspection.
                    if(!mode.equals(preferences.getString("compute_preference","auto")))answer=null;
                }catch(RuntimeException|OutOfMemoryError failure){answer=BenchmarkProfile.unavailable(model);}
                finally{
                    AUTO_REASON_QUERY.set(false);
                    if(closed&&preferences!=null)preferences.unregisterOnSharedPreferenceChangeListener(changed);
                }
                final BenchmarkProfile.Decision result=answer;
                owner.runOnUiThread(()->{
                    worker=null;
                    if(closed||autoReasonReview!=this||owner.isFinishing()||owner.isDestroyed()||
                            dialog==null||!dialog.isShowing()||!eligible.getAsBoolean()||result==null){close();return;}
                    // Do not require the parent Activity window to have focus: a dialog owns focus.
                    spinner.setVisibility(android.view.View.GONE);status.setText(autoReasonText(owner,result));
                });
            },"onhand-auto-reason");
            worker.start();
        }
        void close(){
            if(closed)return;
            closed=true;if(autoReasonReview==this)autoReasonReview=null;
            Thread current=worker;if(current!=null)current.interrupt();
            android.content.SharedPreferences preferences=watchedPreferences;watchedPreferences=null;
            if(preferences!=null)preferences.unregisterOnSharedPreferenceChangeListener(changed);
            AlertDialog shown=dialog;dialog=null;if(shown!=null&&shown.isShowing())shown.dismiss();
        }
    }
    private static BenchmarkProfile.Measurement measurement(EngineResult e){
        if(!e.valid())return null;
        try{return new BenchmarkProfile.Measurement(e.decodeTps,e.ttftMs,e.decayPct,e.minFreeMiB,e.thermalStart,e.thermalEnd);}
        catch(IllegalArgumentException ignored){return null;}
    }

    private Report run(Context context,String model,boolean compare,String selected,Progress progress) {
        worker=Thread.currentThread();
        Report report=new Report(model);
        String digest=modelDigest(context,model),runtime=runtimeIdentity(context);
        List<String> modes=new ArrayList<>();
        if(compare) modes.addAll(Arrays.asList("cpu","gpu","cooperative"));
        else modes.add("cooperative".equals(selected) ? "cooperative" :
                "gpu".equals(selected) ? "gpu" : "cpu");
        double bestRate=0;
        try {
            for(String mode:modes) {
                if(canceled||InferenceSafety.blocked(context))break;
                EngineResult result=measureEngine(context,model,mode,progress);
                report.results.add(result);
                if(result.recommendable()) {
                    String best=BenchmarkStats.winner(report.recommendedMode,bestRate,
                            mode,result.decodeTps);
                    if(!mode.equals(best))continue;
                    report.recommendedMode=mode;
                    report.recommendedName=result.name;
                    bestRate=result.decodeTps;
                }
                if(canceled)break;
            }
        } finally {
            GpuRunner.stop();DistributedRunner.stop();
            report.interrupted=canceled;
        }
        if(!report.interrupted&&!digest.isEmpty()&&digest.equals(modelDigest(context,model))&&runtime.equals(runtimeIdentity(context))){
            BenchmarkProfile.Measurement cpu=null,gpu=null;
            for(EngineResult e:report.results){
                if("cpu".equals(e.mode))cpu=measurement(e);
                if("gpu".equals(e.mode))gpu=measurement(e);
            }
            try{report.profile=new BenchmarkProfile(model,digest,runtime,System.currentTimeMillis(),cpu,gpu);}
            catch(IllegalArgumentException ignored){}
        }
        return report;
    }

    public static void showSaved(Activity activity,String model) {
        android.content.SharedPreferences prefs=activity.getSharedPreferences("ai_pocket_bench",Context.MODE_PRIVATE);
        String old=prefs.getString("model_"+model,null);
        String structured=prefs.getString("structured_"+model,null);
        if(structured!=null)try{
            Report report=Report.fromStructured(structured,model);
            showReport(activity,report.localizedText(activity),null);return;
        }catch(Exception ignored){}
        showReport(activity,old==null?activity.getString(R.string.bench_none):
            activity.getString(R.string.bench_legacy)+"\n\n"+old,null);
    }

    private static void showReport(Activity activity,String content,String best) {
        TextView view=new TextView(activity);
        view.setText(content);
        view.setTextSize(13);
        view.setTextIsSelectable(true);
        int pad=(int)(16*activity.getResources().getDisplayMetrics().density);
        view.setPadding(pad,pad,pad,pad);
        ScrollView scroll=new ScrollView(activity);
        scroll.addView(view);
        AlertDialog.Builder builder=new AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.bench_title))
                .setView(scroll)
                .setNegativeButton(activity.getString(R.string.close),null)
                .setNeutralButton(activity.getString(R.string.copy_result),(d,w)->{
                    ClipboardManager clipboard=(ClipboardManager)activity.getSystemService(Context.CLIPBOARD_SERVICE);
                    if(clipboard!=null)clipboard.setPrimaryClip(
                            SensitiveClipboard.text(activity.getString(R.string.bench_title),content));
                });
        if(best!=null)builder.setPositiveButton(activity.getString(R.string.bench_apply),(d,w)->
                activity.getPreferences(Context.MODE_PRIVATE).edit()
                        .putString("compute_preference",best).apply());
        builder.show();
    }

    public static void show(Activity activity, String model, Runnable started,
                            Runnable finished) {
        if(model==null||model.isEmpty()) {
            new AlertDialog.Builder(activity).setMessage(activity.getString(R.string.test_need_model))
                    .setPositiveButton(activity.getString(R.string.ok),null).show();return;
        }
        new AlertDialog.Builder(activity).setTitle(activity.getString(R.string.bench_speed))
                .setItems(new String[]{
                    activity.getString(R.string.bench_compare),
                    activity.getString(R.string.bench_current),
                    activity.getString(R.string.bench_previous)
                },(d,which)->{
                    if(which==2){showSaved(activity,model);return;}
                    ModelBenchmark bench=new ModelBenchmark();
                    LinearLayout panel=new LinearLayout(activity);
                    panel.setPadding(30,24,30,16);
                    panel.setOrientation(LinearLayout.VERTICAL);
                    ProgressBar spinner=new ProgressBar(activity);
                    panel.addView(spinner);
                    TextView status=new TextView(activity);
                    status.setText(activity.getString(R.string.bench_intro,model));
                    status.setPadding(0,14,0,10);
                    panel.addView(status);
                    AlertDialog dialog=new AlertDialog.Builder(activity)
                            .setTitle(activity.getString(R.string.bench_running))
                            .setView(panel)
                            .setNegativeButton(activity.getString(R.string.stop),(b,w)->bench.cancel())
                            .create();
                    dialog.setCanceledOnTouchOutside(false);
                    dialog.setOnCancelListener(x->bench.cancel());
                    started.run();
                    activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    dialog.show();
                    Thread t=new Thread(()->{
                        Report report=null;
                        String failure=null;
                        try {
                            String selected=activity.getPreferences(Context.MODE_PRIVATE).getString("compute_preference","auto");
                            report=bench.run(activity.getApplicationContext(),model,which==0,selected,
                                    message->activity.runOnUiThread(()->{
                                        if(dialog.isShowing())status.setText(message+"\n" +
                                            activity.getString(R.string.bench_repeat_note,TOKENS,REPEATS));
                                    }));
                        }catch(Exception e){failure=e.getMessage();}
                        final Report done=report;
                        final String problem=failure;
                        activity.runOnUiThread(()->{
                            activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                            if(dialog.isShowing())dialog.dismiss();
                            if(done!=null&&!done.interrupted){
                                android.content.SharedPreferences.Editor edit=activity.getSharedPreferences("ai_pocket_bench",Context.MODE_PRIVATE).edit()
                                    .putString("model_"+model,done.text()).remove("structured_"+model).remove("routing_"+model);
                                try{edit.putString("structured_"+model,done.structured());}catch(Exception ignored){}
                                try{if(done.profile!=null)edit.putString("routing_"+model,done.profile.encode());}catch(Exception ignored){}
                                edit.apply();
                            }
                            finished.run();
                            if(activity.isFinishing()||activity.isDestroyed())return;
                            if(done!=null){
                                String route=done.profile==null?null:done.profile.preferredLocalMode();
                                String note=route==null?activity.getString(R.string.bench_auto_no_profile):
                                    activity.getString(R.string.bench_auto_profile,route.toUpperCase(Locale.ROOT));
                                showReport(activity,done.localizedText(activity)+"\n\n"+note,done.interrupted?null:done.recommendedMode);
                            }else showReport(activity,activity.getString(R.string.bench_failed,errorLabel(activity,problem)),null);
                        });
                    },"model-benchmark");
                    bench.worker=t;
                    t.start();
                }).show();
    }
}
