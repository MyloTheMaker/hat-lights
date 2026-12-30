package app.hatlights;

import android.app.Activity;
import android.content.Intent;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.ViewGroup;
import android.webkit.ValueCallback;
import android.widget.Toast;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** The window. The page itself lives in {@link Hat}, so closing this window doesn't stop the hat. */
public class MainActivity extends Activity {
    private static final int PICTURE = 1, SAVE = 2;
    private String saving;
    private ValueCallback<Uri[]> picture;
    private Runnable granted, refused;
    private Blackout cover;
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
        Hat.get(this).returned();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) Hat.get(this).focused();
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

    /** Without the background helper, the black screen only covers this app. */
    void pocket() {
        if (cover != null) {
            ((ViewGroup) cover.getParent()).removeView(cover);
            cover = null;
            look(false);
            return;
        }
        cover = new Blackout(this, () -> {
            if (cover != null) pocket();
        });
        addContentView(cover, new ViewGroup.LayoutParams(-1, -1));
        cover.requestFocus();
        look(true);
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

    void chooseFile(ValueCallback<Uri[]> callback, String[] accept) {
        if (picture != null) picture.onReceiveValue(null);
        picture = callback;
        try {
            String type = accept != null && accept.length > 0 && accept[0].contains("/") ? accept[0].split(",")[0] : "*/*";
            // Phones label backup files in different ways, so let the person see every file for those.
            if (type.endsWith("json")) type = "*/*";
            startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType(type).addCategory(Intent.CATEGORY_OPENABLE), PICTURE);
        } catch (RuntimeException e) {
            picture = null;
            callback.onReceiveValue(null);
        }
    }

    void saveFile(String name, String text) {
        saving = text;
        try {
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, name), SAVE);
        } catch (RuntimeException e) {
            saving = null;
            Toast.makeText(this, "This phone has nowhere to save files", Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request == SAVE) {
            String text = saving;
            saving = null;
            if (result != RESULT_OK || data == null || data.getData() == null || text == null) return;
            try (OutputStream out = getContentResolver().openOutputStream(data.getData())) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
                Toast.makeText(this, "Backup saved", Toast.LENGTH_SHORT).show();
            } catch (IOException | RuntimeException e) {
                Toast.makeText(this, "The backup couldn't be saved", Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (request != PICTURE || picture == null) return;
        Uri uri = result == RESULT_OK && data != null ? data.getData() : null;
        picture.onReceiveValue(uri == null ? null : new Uri[]{uri});
        picture = null;
    }
}
