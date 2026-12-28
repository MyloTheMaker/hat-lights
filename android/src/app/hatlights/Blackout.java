package app.hatlights;

import android.content.Context;
import android.graphics.Color;
import android.media.AudioManager;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

/** A black sheet that ignores touches until it gets five quick taps. The screen stays on underneath, so controllers keep working. */
final class Blackout extends TextView {
    private static final int GREY = 0xFF777777;
    private final Runnable leave;
    private int taps;
    private long firstTap;

    Blackout(Context context, Runnable leave) {
        super(context);
        this.leave = leave;
        setBackgroundColor(Color.BLACK);
        setTextSize(20);
        setGravity(Gravity.CENTER);
        setText("Your controller still works\n\nTap five times quickly to bring the screen back");
        setFocusable(true);
        setFocusableInTouchMode(true);
        hint();
    }

    private final Runnable fade = () -> setTextColor(Color.BLACK);

    private void hint() {
        setTextColor(GREY);
        removeCallbacks(fade);
        postDelayed(fade, 4000);
    }

    private final Runnable watchCalls = new Runnable() {
        @Override public void run() {
            // Never hide an incoming call.
            if (getContext().getSystemService(AudioManager.class).getMode() == AudioManager.MODE_RINGTONE) leave.run();
            else postDelayed(this, 1000);
        }
    };

    @SuppressWarnings("deprecation")
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        requestFocus();
        post(watchCalls);
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(watchCalls);
        removeCallbacks(fade);
        super.onDetachedFromWindow();
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        // Only fingers count, not clicks from a controller's touchpad.
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN && e.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER && !e.isFromSource(InputDevice.SOURCE_MOUSE)) {
            if (e.getEventTime() - firstTap > 2000) {
                taps = 0;
                firstTap = e.getEventTime();
                hint();
            }
            if (++taps >= 5) post(leave);
        }
        return true;
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        return Hat.get(getContext()).pad.motion(e) || super.dispatchGenericMotionEvent(e);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        if (Hat.get(getContext()).pad.key(e)) return true;
        // The phone's own volume keys still work. Everything else stops here.
        return code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN || super.dispatchKeyEvent(e);
    }
}
