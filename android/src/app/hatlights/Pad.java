package app.hatlights;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.VibrationEffect;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.util.HashSet;
import java.util.Set;

/** Turns controller keys, sticks and triggers into plain names such as "A" or "L stick up". */
final class Pad {
    private final Hat hat;
    private final Set<String> keys = new HashSet<>();
    private Set<String> axes = new HashSet<>();
    private Set<String> pressed = new HashSet<>();
    private String shown = "";
    private int lastDevice = -1;
    Set<String> bound = new HashSet<>();
    boolean learning, swallow = true;
    /** Wii Remote held on its side, with the arrow pad on the left. */
    static boolean sideways;
    private final SharedPreferences saved;
    private Set<String> remotes;

    Pad(Hat hat) {
        this.hat = hat;
        saved = hat.app.getSharedPreferences("pad", Context.MODE_PRIVATE);
        remotes = new HashSet<>(saved.getStringSet("remotes", new HashSet<>()));
    }

    /** Controllers, plus any other outside device that was used to set up a button, such as a camera remote. */
    boolean isRemote(KeyEvent e) {
        InputDevice d = e.getDevice();
        return fromController(e) || d != null && remotes.contains(d.getDescriptor());
    }

    private void remember(InputDevice d) {
        if (d == null || d.isVirtual() || Build.VERSION.SDK_INT < 29 || !d.isExternal() || !remotes.add(d.getDescriptor())) return;
        saved.edit().putStringSet("remotes", new HashSet<>(remotes)).apply();
    }

    static boolean fromController(KeyEvent e) {
        int s = e.getSource();
        return KeyEvent.isGamepadButton(e.getKeyCode()) || WiiLink.isWii(e.getDevice())
                || (s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
    }

    /** Android has no names for some Wii Remote buttons, so go by the codes its driver sends. */
    private static String wiiName(int code) {
        switch (code) {
            case 103: return sideways ? "Left" : "Up";
            case 108: return sideways ? "Right" : "Down";
            case 105: return sideways ? "Down" : "Left";
            case 106: return sideways ? "Up" : "Right";
            case 304: return sideways ? "X" : "A";
            case 305: return sideways ? "Y" : "B";
            case 257: return sideways ? "B" : "X"; // 1
            case 258: return sideways ? "A" : "Y"; // 2
            case 407: return "Start"; // plus
            case 412: return "Select"; // minus
            case 316: return "Home";
            case 306: return "LB"; // Nunchuk C
            case 309: return "RB"; // Nunchuk Z
            default: return null;
        }
    }

    static String name(KeyEvent e) {
        if (WiiLink.isWii(e.getDevice())) {
            String wii = wiiName(e.getScanCode());
            if (wii != null) return wii;
        }
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_BUTTON_A: return "A";
            case KeyEvent.KEYCODE_BUTTON_B: return "B";
            case KeyEvent.KEYCODE_BUTTON_X: return "X";
            case KeyEvent.KEYCODE_BUTTON_Y: return "Y";
            case KeyEvent.KEYCODE_BUTTON_L1: return "LB";
            case KeyEvent.KEYCODE_BUTTON_R1: return "RB";
            case KeyEvent.KEYCODE_BUTTON_L2: return "LT";
            case KeyEvent.KEYCODE_BUTTON_R2: return "RT";
            case KeyEvent.KEYCODE_BUTTON_SELECT: return "Select";
            case KeyEvent.KEYCODE_BUTTON_START: return "Start";
            case KeyEvent.KEYCODE_BUTTON_THUMBL: return "L3";
            case KeyEvent.KEYCODE_BUTTON_THUMBR: return "R3";
            case KeyEvent.KEYCODE_BUTTON_MODE: return "Home";
            case KeyEvent.KEYCODE_VOLUME_UP: return "Volume up";
            case KeyEvent.KEYCODE_VOLUME_DOWN: return "Volume down";
            default:
        }
        if (fromController(e)) {
            switch (e.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_UP: return "Up";
                case KeyEvent.KEYCODE_DPAD_DOWN: return "Down";
                case KeyEvent.KEYCODE_DPAD_LEFT: return "Left";
                case KeyEvent.KEYCODE_DPAD_RIGHT: return "Right";
                default:
            }
        }
        String raw = KeyEvent.keyCodeToString(e.getKeyCode()).replace("KEYCODE_", "").replace('_', ' ');
        return "Key " + (raw.length() < 2 ? raw : raw.charAt(0) + raw.substring(1).toLowerCase(java.util.Locale.ROOT));
    }

    private static boolean system(int code) {
        return code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_HOME || code == KeyEvent.KEYCODE_POWER || code == KeyEvent.KEYCODE_APP_SWITCH;
    }

    /** Returns true when the key was ours, so nothing else should react to it. */
    boolean key(KeyEvent e) {
        String name = name(e);
        boolean controller = fromController(e);
        if (system(e.getKeyCode()) && !controller) return false;
        if (!controller && !learning && !bound.contains(name) && !keys.contains(name)) return false;
        if (!controller && learning) remember(e.getDevice());
        if (e.getAction() == KeyEvent.ACTION_DOWN) keys.add(name);
        else if (e.getAction() == KeyEvent.ACTION_UP) keys.remove(name);
        seen(e.getDevice());
        update();
        return true;
    }

    boolean motion(MotionEvent e) {
        if ((e.getSource() & InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK || e.getAction() != MotionEvent.ACTION_MOVE) return false;
        Set<String> now = new HashSet<>();
        if (WiiLink.isWii(e.getDevice())) {
            // Only the Nunchuk has a stick, and it counts upwards. The rest is motion data.
            if (!e.getDevice().getName().contains("Nunchuk")) return true;
            stick(now, "L stick ", e.getAxisValue(MotionEvent.AXIS_HAT_X), -e.getAxisValue(MotionEvent.AXIS_HAT_Y));
            axes = now;
            seen(e.getDevice());
            update();
            return true;
        }
        stick(now, "L stick ", e.getAxisValue(MotionEvent.AXIS_X), e.getAxisValue(MotionEvent.AXIS_Y));
        stick(now, "R stick ", e.getAxisValue(MotionEvent.AXIS_Z), e.getAxisValue(MotionEvent.AXIS_RZ));
        float x = e.getAxisValue(MotionEvent.AXIS_HAT_X), y = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
        if (x < -.5f) now.add("Left");
        if (x > .5f) now.add("Right");
        if (y < -.5f) now.add("Up");
        if (y > .5f) now.add("Down");
        if (Math.max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE)) > .5f) now.add("LT");
        if (Math.max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS)) > .5f) now.add("RT");
        axes = now;
        seen(e.getDevice());
        update();
        return true;
    }

    private static void stick(Set<String> now, String side, float x, float y) {
        if (x < -.6f) now.add(side + "left");
        if (x > .6f) now.add(side + "right");
        if (y < -.6f) now.add(side + "up");
        if (y > .6f) now.add(side + "down");
    }

    /** Lets go of everything, for when Android stops telling us about releases. */
    void release() {
        keys.clear();
        axes = new HashSet<>();
        update();
    }

    private void update() {
        Set<String> now = new HashSet<>(keys);
        now.addAll(axes);
        for (String n : pressed) if (!now.contains(n)) send(n, false);
        for (String n : now) if (!pressed.contains(n)) send(n, true);
        pressed = now;
    }

    private void send(String name, boolean on) {
        hat.js("window.hatInput&&hatInput(" + org.json.JSONObject.quote(name) + "," + on + ")");
    }

    void rumble(int ms, double strong) {
        InputDevice d = InputDevice.getDevice(lastDevice);
        if (d == null || !d.getVibrator().hasVibrator()) return;
        d.getVibrator().vibrate(VibrationEffect.createOneShot(Math.max(1, Math.min(1000, ms)), Math.max(1, Math.min(255, (int) (strong * 255)))));
    }

    private void seen(InputDevice d) {
        if (d != null) lastDevice = d.getId();
        String name = d == null ? shown : WiiLink.isWii(d) ? "Nintendo Wii Remote" : d.getName();
        if (name.equals(shown)) return;
        shown = name;
        status();
    }

    void status() {
        if (shown.isEmpty()) {
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice d = InputDevice.getDevice(id);
                if (d != null && (d.getSources() & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD && !d.isVirtual()) shown = d.getName();
            }
        }
        hat.js("window.hatPad&&hatPad(" + org.json.JSONObject.quote(shown) + "," + (PadService.instance != null) + ")");
    }
}
