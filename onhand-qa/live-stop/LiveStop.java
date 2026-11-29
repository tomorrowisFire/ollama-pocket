package dot.qa.onhandstop;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayDeque;

/** Self-instrumented helper for the disposable offline test device, not app code. */
public final class LiveStop extends Instrumentation {
    static final String APP="io.github.tomorrowisfire.aiinpocket";
    static final String QUESTION="Once upon a time.";
    private final Bundle evidence=new Bundle();
    @Override public void onCreate(Bundle b){super.onCreate(b);start();}
    static boolean has(CharSequence x,String expect){return x!=null&&expect.contentEquals(x);}
    static boolean own(AccessibilityNodeInfo n){return n!=null&&has(n.getPackageName(),APP);}
    static boolean label(AccessibilityNodeInfo n,String s){return has(n.getText(),s)||has(n.getContentDescription(),s);}
    static final class View {
        boolean ownRoot, normal, cloud, prompt, reply;
        AccessibilityNodeInfo send, stop; int sendCount,stopCount,editCount;
    }
    static View observe(UiAutomation ua) {
        View out=new View();
        AccessibilityNodeInfo root=ua.getRootInActiveWindow();
        out.ownRoot=own(root);
        if(!out.ownRoot)return out;
        ArrayDeque<AccessibilityNodeInfo> queue=new ArrayDeque<>(); queue.add(root);
        int visit=0;
        while(!queue.isEmpty()&&visit++<1800){
            AccessibilityNodeInfo node=queue.remove();
            if(!own(node)||!node.isVisibleToUser())continue;
            out.normal|=label(node,"Normal chat");
            out.cloud|=label(node,"API manager");
            out.reply|=label(node,"Regenerate");
            if(has(node.getClassName(),"android.widget.EditText")&&node.isEnabled()){
                out.editCount++;
                out.prompt|=has(node.getText(),QUESTION);
            }
            if(node.isEnabled()&&node.isClickable()){
                if(label(node,"Send")){out.send=node;out.sendCount++;}
                if(label(node,"Stop")){out.stop=node;out.stopCount++;}
            }
            final int length=Math.min(128,node.getChildCount());
            for(int i=0;i<length;i++){AccessibilityNodeInfo n=node.getChild(i);if(n!=null)queue.add(n);}
        }
        if(!queue.isEmpty()){out.sendCount=0;out.stopCount=0;}
        return out;
    }
    void finishWith(String reason,boolean pass){
        evidence.putString("qa_outcome",reason);
        finish(pass?Activity.RESULT_OK:Activity.RESULT_CANCELED,evidence);
    }
    @Override public void onStart(){
        // The runner independently verifies the emulator identity and network lock.
        if(android.provider.Settings.Global.getInt(getContext().getContentResolver(),"airplane_mode_on",0)!=1||
           android.provider.Settings.Global.getInt(getContext().getContentResolver(),"wifi_on",1)!=0||
           android.provider.Settings.Global.getInt(getContext().getContentResolver(),"mobile_data",1)!=0){
            finishWith("offline_guard_failed",false);return;
        }
        try {
            final UiAutomation ua=getUiAutomation();
            View start=observe(ua);
            if(!(start.ownRoot&&start.normal&&!start.cloud&&!start.reply&&start.editCount==1&&start.prompt&&start.sendCount==1)){
                finishWith("exact_ready_scene_not_visible",false);return;
            }
            evidence.putBoolean("exact_draft_before",true);
            if(!start.send.performAction(AccessibilityNodeInfo.ACTION_CLICK)){
                finishWith("send_action_not_accepted",false);return;
            }
            final long latest=SystemClock.uptimeMillis()+5500;
            boolean sawStop=false,stopped=false;
            while(SystemClock.uptimeMillis()<latest){
                View seen=observe(ua);
                if(!seen.ownRoot||seen.cloud){finishWith("left_local_screen",false);return;}
                if(seen.reply&&seen.stopCount==0){finishWith("reply_completed_before_stop",false);return;}
                if(seen.stopCount==1){
                    sawStop=true;
                    stopped=seen.stop.performAction(AccessibilityNodeInfo.ACTION_CLICK);break;
                }
                SystemClock.sleep(12);
            }
            evidence.putBoolean("stop_observed",sawStop);evidence.putBoolean("stop_action_accepted",stopped);
            if(!stopped){finishWith("unique_stop_not_acted",false);return;}
            final long deadline=SystemClock.uptimeMillis()+9500;
            while(SystemClock.uptimeMillis()<deadline){
                View v=observe(ua);
                if(!v.ownRoot||v.cloud){finishWith("left_local_screen",false);return;}
                if(v.reply){finishWith("unexpected_completed_turn",false);return;}
                if(v.normal&&v.prompt&&v.stopCount==0&&v.editCount==1){
                    evidence.putBoolean("exact_draft_returned",true);
                    finishWith("returned_draft_same_process",true);return;
                }
                SystemClock.sleep(20);
            }
            finishWith("draft_not_observed_after_stop",false);
        }catch(RuntimeException e){finishWith("accessibility_observer_" + e.getClass().getSimpleName(),false);}
    }
}
