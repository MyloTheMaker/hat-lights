package app.hatlights;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Turns controller keys, sticks and triggers into plain names such as "A" or "L stick up". */
final class Pad {
    private final Hat hat;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** What is held down, by where it came from. Names from a second controller start with "2:". */
    private final Map<String, Set<String>> down = new HashMap<>();
    private final WiiMotion[] moves = {new WiiMotion(), new WiiMotion()};
    /** Who is player one and two, among Wii Remotes and among other controllers. */
    private final int[] wiis = {-1, -1}, others = {-1, -1};
    /** Remotes that WiiEyes is reading. Android's own events for them are then ignored. */
    private final boolean[] raw = new boolean[2];
    private Set<String> pressed = new HashSet<>();
    private String shown = "";
    private int lastDevice = -1;
    Set<String> bound = new HashSet<>();
    boolean learning, swallow = true;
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
        boolean sideways = WiiMotion.sideways; // the arrow pad is on the left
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
        String base = name(e), name = who(e.getDevice(), fromController(e)) + base;
        boolean controller = fromController(e);
        if (reading() && WiiLink.isWii(e.getDevice())) return true; // it arrives another way
        Set<String> keys = from("keys");
        if (system(e.getKeyCode()) && !controller) return false;
        if (!controller && !learning && !bound.contains(base) && !keys.contains(name)) return false;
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
            if (reading()) return true;
            String who = who(e.getDevice(), true);
            stick(now, who + "L stick ", e.getAxisValue(MotionEvent.AXIS_HAT_X), -e.getAxisValue(MotionEvent.AXIS_HAT_Y));
            down.put(who + "stick", now);
            // Android does pass on the Nunchuk's own motion sensor. 500 is its full range, and 204 is 1 g.
            double g = 500 / 204.0;
            moves[who.isEmpty() ? 0 : 1].feel(e.getAxisValue(MotionEvent.AXIS_RX) * g, e.getAxisValue(MotionEvent.AXIS_RY) * g, e.getAxisValue(MotionEvent.AXIS_RZ) * g, 2.1, SystemClock.uptimeMillis());
            seen(e.getDevice());
            moved();
            return true;
        }
        String who = who(e.getDevice(), true);
        stick(now, "L stick ", e.getAxisValue(MotionEvent.AXIS_X), e.getAxisValue(MotionEvent.AXIS_Y));
        stick(now, "R stick ", e.getAxisValue(MotionEvent.AXIS_Z), e.getAxisValue(MotionEvent.AXIS_RZ));
        float x = e.getAxisValue(MotionEvent.AXIS_HAT_X), y = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
        if (x < -.5f) now.add("Left");
        if (x > .5f) now.add("Right");
        if (y < -.5f) now.add("Up");
        if (y > .5f) now.add("Down");
        if (Math.max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE)) > .5f) now.add("LT");
        if (Math.max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS)) > .5f) now.add("RT");
        Set<String> named = new HashSet<>();
        for (String n : now) named.add(who + n);
        down.put(who + "axes", named);
        seen(e.getDevice());
        update();
        return true;
    }

    // ---- two controllers ----

    private Set<String> from(String source) {
        Set<String> s = down.get(source);
        if (s == null) down.put(source, s = new HashSet<>());
        return s;
    }

    private static boolean gone(int id) {
        return id < 0 || InputDevice.getDevice(id) == null;
    }

    /** "" for the first controller and "2:" for the second. */
    private String who(InputDevice d, boolean controller) {
        if (d == null || !controller) return "";
        int id = d.getId();
        if (WiiLink.isWii(d) && d.getName().contains("Nunchuk")) {
            // It has its own number, given out just after the remote it is plugged into.
            return !gone(wiis[1]) && wiis[1] < id && (gone(wiis[0]) || wiis[0] > id || wiis[0] < wiis[1]) ? "2:" : "";
        }
        int[] slots = WiiLink.isWii(d) ? wiis : others;
        for (int i = 0; i < 2; i++) if (slots[i] == id) return i == 0 ? "" : "2:";
        for (int i = 0; i < 2; i++) {
            if (!gone(slots[i])) continue;
            slots[i] = id;
            return i == 0 ? "" : "2:";
        }
        return "2:";
    }

    boolean isBound(KeyEvent e) {
        String n = name(e);
        return bound.contains(n) || bound.contains("2:" + n) && "2:".equals(who(e.getDevice(), fromController(e)));
    }

    boolean reading() {
        return raw[0] || raw[1];
    }

    /** Something was plugged in or went away. */
    void devices() {
        int wii = 0, other = 0;
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d == null || d.isVirtual()) continue;
            if (WiiLink.isRemote(d)) {
                wii++;
                who(d, true);
            } else if (!WiiLink.isWii(d) && (d.getSources() & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD) other++;
        }
        if (!reading() && (gone(wiis[0]) && wiis[0] >= 0 || gone(wiis[1]) && wiis[1] >= 0 || gone(others[0]) && others[0] >= 0 || gone(others[1]) && others[1] >= 0)) {
            for (int[] s : new int[][]{wiis, others}) for (int i = 0; i < 2; i++) if (gone(s[i])) s[i] = -1;
            release(); // a button may have been down when it went
        }
        if (reading()) wii = (raw[0] ? 1 : 0) + (raw[1] ? 1 : 0);
        hat.js("window.padCount&&padCount(" + wii + "," + Math.max(wii, other) + ")");
    }

    // ---- Wii Remotes read by WiiEyes ----

    void wii(int what, int player, int a, int b, int c) {
        if (what == WiiEyes.PARTS) {
            boolean before = reading();
            for (int i = 0; i < 2; i++) {
                boolean on = (i == 0 ? a : b) > 0;
                if (raw[i] && !on) down.keySet().removeIf(k -> k.startsWith("wii"));
                raw[i] = on;
            }
            if (before != reading()) release();
            update();
            devices();
            return;
        }
        if (!hat.inFront() && !hat.connected()) return;
        String who = player == 0 ? "" : "2:";
        if (what == WiiEyes.KEY) {
            String name = wiiName(a);
            if (name == null) return;
            if (b == 0) from("wii keys").remove(who + name);
            else from("wii keys").add(who + name);
            seenWii();
            update();
        } else if (what == WiiEyes.STICK) {
            Set<String> now = new HashSet<>();
            stick(now, who + "L stick ", a / 100f, -b / 100f);
            down.put("wii stick" + player, now);
            update();
        } else {
            double g = what == WiiEyes.MOVE ? 104 : 204;
            WiiMotion m = moves[player];
            m.feel(a / g, b / g, c / g, what == WiiEyes.MOVE ? 2.4 : 2.1, SystemClock.uptimeMillis());
            if (what == WiiEyes.MOVE) m.lean(a / g, b / g);
            moved();
        }
    }

    private void moved() {
        Set<String> now = new HashSet<>();
        long t = SystemClock.uptimeMillis();
        for (int i = 0; i < 2; i++) moves[i].names(now, i == 0 ? "" : "2:", t);
        if (now.equals(from("move"))) return;
        down.put("move", now);
        update();
        main.removeCallbacks(still);
        if (!now.isEmpty()) main.postDelayed(still, 60);
    }

    /** Ends a shake even if the remote goes quiet straight after. */
    private final Runnable still = new Runnable() {
        @Override public void run() {
            moved();
            main.removeCallbacks(this);
            if (!from("move").isEmpty()) main.postDelayed(this, 60);
        }
    };

    private static void stick(Set<String> now, String side, float x, float y) {
        if (x < -.6f) now.add(side + "left");
        if (x > .6f) now.add(side + "right");
        if (y < -.6f) now.add(side + "up");
        if (y > .6f) now.add(side + "down");
    }

    /** Lets go of everything, for when Android stops telling us about releases. */
    void release() {
        down.clear();
        update();
    }

    private void update() {
        Set<String> now = new HashSet<>();
        for (Set<String> s : down.values()) now.addAll(s);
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

    private void seenWii() {
        for (int id : InputDevice.getDeviceIds()) if (WiiLink.isRemote(InputDevice.getDevice(id))) lastDevice = id;
        if (shown.equals("Nintendo Wii Remote")) return;
        shown = "Nintendo Wii Remote";
        status();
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
