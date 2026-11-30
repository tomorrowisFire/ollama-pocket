package dot.qa.syntheticfocus;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class FocusProbe extends Instrumentation {
    private static final String MARK = "Synthetic accessibility focus control";
    private static final String PKG = "dot.qa.syntheticfocus";
    private boolean expectFocus;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        expectFocus = "1".equals(args.getString("talkback"));
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        String status = "NOT_OBSERVED";
        UiAutomation ui = null;
        Activity activity = null;
        try {
            ui = getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
            if (ui == null) throw new IllegalStateException();
            Intent request = new Intent(getTargetContext(), SyntheticControl.class);
            request.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            activity = startActivitySync(request);
            waitForIdleSync();
            SystemClock.sleep(380);
            AccessibilityNodeInfo root = ui.getRootInActiveWindow();
            if (root == null || !PKG.contentEquals(root.getPackageName())) throw new IllegalStateException();
            java.util.List<AccessibilityNodeInfo> choices = root.findAccessibilityNodeInfosByText(MARK);
            if (choices.size() != 1) throw new IllegalStateException();
            Rect bounds = new Rect();
            choices.get(0).getBoundsInScreen(bounds);
            if (bounds.width() < 40 || bounds.height() < 35) throw new IllegalStateException();
            final UiAutomation harness = ui;
            boolean seen = false;
            for (int i = 0; i < 3 && !seen; i++) {
                try {
                    AccessibilityEvent matched = ui.executeAndWaitForEvent(
                        () -> touch(harness, bounds.centerX(), bounds.centerY()), FocusProbe::knownEvent, 1100);
                    seen = matched != null;
                } catch (java.util.concurrent.TimeoutException normal) {}
            }
            // Companion never calls performAction and its label has no click or focus handler.
            status = (seen == expectFocus) ? (seen ? "ACTUAL_TOUCH_FOCUS_EVENT" : "NO_EVENT_CONTROL") : "NOT_OBSERVED";
        } catch (Exception ignored) {
            status = "NOT_OBSERVED";
        } finally {
            if (activity != null) {
                final Activity close = activity;
                runOnMainSync(close::finish);
            }
        }
        result.putString("probe_status",status);
        finish(Activity.RESULT_OK,result);
    }

    private static boolean knownEvent(AccessibilityEvent e) {
        if (e.getEventType() != AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED ||
                !PKG.contentEquals(e.getPackageName())) return false;
        AccessibilityNodeInfo source = e.getSource();
        return source != null && source.isAccessibilityFocused() && MARK.contentEquals(source.getText());
    }

    private static void touch(UiAutomation ui, float x, float y) {
        long now = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}) {
            MotionEvent e = MotionEvent.obtain(now,SystemClock.uptimeMillis(),action,x,y,0);
            e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            boolean accepted = ui.injectInputEvent(e,true);
            e.recycle();
            if(!accepted) throw new IllegalStateException();
            SystemClock.sleep(45);
        }
    }

    public static final class SyntheticControl extends Activity {
        @Override public void onCreate(Bundle state) {
            super.onCreate(state);
            LinearLayout layout = new LinearLayout(this);
            layout.setOrientation(LinearLayout.VERTICAL);
            TextView first = new TextView(this);
            first.setText("Synthetic start marker");
            first.setImportantForAccessibility(TextView.IMPORTANT_FOR_ACCESSIBILITY_YES);
            first.setPadding(25,20,25,20);
            layout.addView(first,new LinearLayout.LayoutParams(-1,100));
            TextView mark = new TextView(this);
            mark.setText(MARK);
            mark.setImportantForAccessibility(TextView.IMPORTANT_FOR_ACCESSIBILITY_YES);
            mark.setPadding(25,20,25,20);
            layout.addView(mark,new LinearLayout.LayoutParams(-1,100));
            setContentView(layout);
        }
    }
}
