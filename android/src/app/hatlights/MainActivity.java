package app.hatlights;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import android.net.Uri;
import android.os.Bundle;
import android.view.ViewGroup;
import android.webkit.ValueCallback;

/** The window. The page itself lives in {@link Hat}, so closing this window doesn't stop the hat. */
public class MainActivity extends Activity {
    private static final int PICTURE = 1;
    private ValueCallback<Uri[]> picture;
    private Runnable granted, refused;
    private TextView cover;
    boolean inFront;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Hat hat = Hat.get(this);
        hat.attach(this);
        setContentView(hat.web, new ViewGroup.LayoutParams(-1, -1));
    }

    @Override protected void onDestroy() {
        Hat.get(this).detach(this);
        super.onDestroy();
    }

    @Override protected void onResume() {
        super.onResume();
        inFront = true;
        Hat.get(this).pad.status();
    }

    @Override protected void onPause() {
        inFront = false;
        Hat.get(this).pad.release();
        super.onPause();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        return Hat.get(this).pad.key(event) || super.dispatchKeyEvent(event);
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        return Hat.get(this).pad.motion(event) || super.dispatchGenericMotionEvent(event);
    }

    /** A black, touch-proof screen that keeps the app in front, so the whole controller works in a pocket. */
    void pocket() {
        if (cover != null) return;
        cover = new TextView(this);
        cover.setBackgroundColor(Color.BLACK);
        cover.setTextColor(0xFF777777);
        cover.setTextSize(20);
        cover.setGravity(Gravity.CENTER);
        cover.setText("Pocket mode\n\nPress and hold to leave");
        cover.setOnClickListener(v -> hint());
        cover.setOnLongClickListener(v -> {
            leavePocket();
            return true;
        });
        addContentView(cover, new ViewGroup.LayoutParams(-1, -1));
        hint();
        look(true);
    }

    private void hint() {
        TextView c = cover;
        c.setTextColor(0xFF777777);
        c.postDelayed(() -> c.setTextColor(Color.BLACK), 4000);
    }

    private void leavePocket() {
        ((ViewGroup) cover.getParent()).removeView(cover);
        cover = null;
        look(false);
    }

    @SuppressWarnings("deprecation")
    private void look(boolean dark) {
        WindowManager.LayoutParams p = getWindow().getAttributes();
        p.screenBrightness = dark ? 0.01f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        getWindow().setAttributes(p);
        int on = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        getWindow().setFlags(dark ? on : 0, on);
        getWindow().getDecorView().setSystemUiVisibility(dark
                ? View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
    }

    @Override public void onBackPressed() {
        if (cover != null) return;
        moveTaskToBack(true);
    }

    void ask(String[] permissions, Runnable yes, Runnable no) {
        granted = yes;
        refused = no;
        requestPermissions(permissions, 7);
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        Runnable yes = granted, no = refused;
        granted = refused = null;
        boolean ok = results.length > 0;
        for (int i = 0; i < results.length; i++) {
            // The app works without notifications, so a no there is fine.
            if (results[i] != 0 && !names[i].endsWith("POST_NOTIFICATIONS")) ok = false;
        }
        Runnable next = ok ? yes : no;
        if (next != null) next.run();
    }

    void choosePicture(ValueCallback<Uri[]> callback) {
        if (picture != null) picture.onReceiveValue(null);
        picture = callback;
        try {
            startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), PICTURE);
        } catch (RuntimeException e) {
            picture = null;
            callback.onReceiveValue(null);
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request != PICTURE || picture == null) return;
        Uri uri = result == RESULT_OK && data != null ? data.getData() : null;
        picture.onReceiveValue(uri == null ? null : new Uri[]{uri});
        picture = null;
    }
}
