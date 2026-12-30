package app.hatlights;

import java.util.Set;

/** Turns one Wii Remote's movement into names the page knows: Shake, Swing (once per jerk, for games) and Tilt left or right. */
final class WiiMotion {
    static boolean steer, flip, sideways;
    private long shake = -9999, swing = -9999;
    private String tilt = "";

    /** Movement in g. The Nunchuk's sensor tops out earlier, so it needs a gentler limit. */
    void feel(double x, double y, double z, double limit, long now) {
        if (Math.sqrt(x * x + y * y + z * z) <= limit) return;
        shake = now;
        if (now - swing > 130) swing = now;
    }

    void lean(double x, double y) {
        double v = (sideways ? -y : x) * (flip ? -1 : 1), edge = tilt.isEmpty() ? .34 : .2;
        tilt = !steer ? "" : v < -edge ? "Tilt left" : v > edge ? "Tilt right" : "";
    }

    void names(Set<String> out, String who, long now) {
        if (now - shake < 220) out.add(who + "Shake");
        if (now - swing < 60) out.add(who + "Swing");
        if (!tilt.isEmpty()) out.add(who + tilt);
    }
}
