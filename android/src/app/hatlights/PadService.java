package app.hatlights;

import android.accessibilityservice.AccessibilityService;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/**
 * Optional. Hears controller buttons while another app is in front.
 * It asks for no screen content, and ignores every key that isn't in the person's own list.
 */
public class PadService extends AccessibilityService {
    static boolean running;

    @Override protected void onServiceConnected() {
        running = true;
        Hat.get(this).pad.status();
    }

    @Override protected boolean onKeyEvent(KeyEvent event) {
        Hat hat = Hat.get(this);
        if (hat.inFront() || !hat.connected() || !hat.pad.bound.contains(Pad.name(event))) return false;
        boolean ours = hat.pad.key(event);
        // Other apps, such as games, still get controller buttons. Volume keys and the like stop here.
        return ours && !Pad.fromController(event);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        // not used
    }

    @Override public void onInterrupt() {
        // nothing to stop
    }

    @Override public void onDestroy() {
        running = false;
        super.onDestroy();
    }
}
