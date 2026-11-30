package com.ollamapocket.app;

import java.util.Arrays;

/** Fail-closed enablement for one reviewed synthetic run; no arbitrary prompts or identifiers. */
final class WorkflowTransportQa {
    private static final String TAG="OnHandWorkflowQA";
    static WorkflowTransportProbe open(String plan,String model,int attempt,boolean priorTruncated){
        try{
            if(BuildConfig.DEBUG && "ranchu".equals(android.os.Build.HARDWARE)
                    && android.os.Build.FINGERPRINT!=null && android.os.Build.FINGERPRINT.contains("sdk_gphone")
                    && Arrays.asList(android.os.Build.SUPPORTED_ABIS).contains("x86_64")
                    && android.util.Log.isLoggable(TAG,android.util.Log.DEBUG)
                    && "Once upon a time. | @minchars:1".equals(plan)
                    && model!=null && model.matches("imported-[0-9]{10,15}(:latest)?")
                    && attempt==2 && priorTruncated) return new WorkflowTransportProbe();
        }catch(RuntimeException ignored){ /* no trace if the environment cannot be verified */ }
        return null;
    }
    static void finish(WorkflowTransportProbe p,Exception failure) {
        if(p==null)return;
        try{android.util.Log.d(TAG,"attempt=2 "+(failure==null?p.returned():p.failed(failure)));}
        catch(RuntimeException ignored){ /* diagnostics never affect the caller */ }
    }
}
