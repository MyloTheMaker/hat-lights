package app.hatlights;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.graphics.PixelFormat;
import android.os.Build;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

/**
 * Optional. Hears the controller while another app is in front, can keep it from reaching that app,
 * and can black out the screen on top of anything. It asks for no screen content.
 */
public class PadService extends AccessibilityService {
    static PadService instance;
    private Blackout cover;

    @Override protected void onServiceConnected() {
        instance = this;
        refresh();
        if (Hat.peek() != null) Hat.peek().padChanged();
    }

    private boolean swallowing() {
        Hat hat = Hat.peek();
        return hat != null && hat.pad.swallow && hat.connected();
    }

    /** From Android 14, sticks can be taken over too. Only do it while the hat is connected. */
    void refresh() {
        if (Build.VERSION.SDK_INT < 34) return;
        AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) return;
        int wanted = swallowing() ? InputDevice.SOURCE_JOYSTICK : 0;
        if (info.getMotionEventSources() == wanted) return;
        info.setMotionEventSources(wanted);
        setServiceInfo(info);
    }

    @Override protected boolean onKeyEvent(KeyEvent event) {
        Hat hat = Hat.peek();
        if (hat == null || hat.inFront() || cover != null || !hat.connected()) return false; // the window in front handles it
        boolean remote = hat.pad.isRemote(event);
        boolean swallow = hat.pad.swallow && remote && event.getKeyCode() != KeyEvent.KEYCODE_POWER;
        boolean bound = hat.pad.bound.contains(Pad.name(event));
        if (!bound && !swallow) return false;
        hat.pad.key(event);
        return swallow || !Pad.fromController(event);
    }

    @Override public void onMotionEvent(MotionEvent event) {
        if (Hat.peek() != null) Hat.peek().pad.motion(event);
    }

    void blackout() {
        if (cover != null) {
            Blackout old = cover;
            cover = null;
            getSystemService(WindowManager.class).removeView(old);
            if (Hat.peek() != null) Hat.peek().pad.release();
            return;
        }
        if (Build.VERSION.SDK_INT >= 31) performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.OPAQUE);
        p.screenBrightness = 0.01f;
        if (Build.VERSION.SDK_INT >= 30) p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        else if (Build.VERSION.SDK_INT >= 28) p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        Blackout made = new Blackout(this, () -> {
            if (cover != null) blackout();
        });
        getSystemService(WindowManager.class).addView(made, p);
        cover = made;
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        // not used
    }

    @Override public void onInterrupt() {
        // nothing to stop
    }

    @Override public void onDestroy() {
        if (cover != null) blackout();
        instance = null;
        if (Hat.peek() != null) Hat.peek().padChanged();
        super.onDestroy();
    }
}
