package app.hatlights;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Runs outside the app, started by Shizuku, because Android hides the Wii Remote's motion sensor from normal apps.
 * It does two things only: passes on what Wii Remotes send, and looks up this phone's Bluetooth address.
 */
public final class WiiEyes extends Binder {
    static final int WATCH = 1, ADDRESS = 2;
    /** Messages back to the app. */
    static final int KEY = 1, STICK = 2, MOVE = 3, NUNCHUK_MOVE = 4, PARTS = 5;
    private static final int DESTROY = 16777115; // the number Shizuku uses to stop us
    private static final String TITLE = "Nintendo Wii Remote";

    private volatile IBinder app;
    private final Map<String, String> names = new ConcurrentHashMap<>();
    private final Set<String> open = new HashSet<>();
    private final String[] players = new String[2];
    private final int[] mains = new int[2];

    public WiiEyes() {
        Thread t = new Thread(this::look, "wii-look");
        t.setDaemon(true);
        t.start();
    }

    @Override protected boolean onTransact(int code, Parcel in, Parcel out, int flags) throws RemoteException {
        switch (code) {
            case WATCH:
                app = in.readStrongBinder();
                tellParts();
                return true;
            case ADDRESS:
                out.writeString(address());
                return true;
            case DESTROY:
                System.exit(0);
                return true;
            default:
                return super.onTransact(code, in, out, flags);
        }
    }

    private void send(int what, int player, int a, int b, int c) {
        IBinder to = app;
        if (to == null) return;
        Parcel p = Parcel.obtain();
        try {
            p.writeInt(player);
            p.writeInt(a);
            p.writeInt(b);
            p.writeInt(c);
            to.transact(what, p, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException e) {
            app = null;
        } finally {
            p.recycle();
        }
    }

    private synchronized void tellParts() {
        send(PARTS, 0, mains[0] > 0 ? 1 : 0, mains[1] > 0 ? 1 : 0, 0);
    }

    private static String address() {
        String s = run("settings", "get", "secure", "bluetooth_address").trim();
        return s.matches("([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}") ? s.toUpperCase(java.util.Locale.ROOT) : "";
    }

    private static String run(String... command) {
        StringBuilder all = new StringBuilder();
        try {
            java.lang.Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                for (String line; (line = r.readLine()) != null; ) all.append(line).append('\n');
            }
        } catch (IOException ignored) {
            // nothing to read
        }
        return all.toString();
    }

    // ---- finding the remotes ----

    @SuppressWarnings("BusyWait")
    private void look() {
        while (true) {
            try {
                scan();
                Thread.sleep(1500);
            } catch (InterruptedException e) {
                return;
            } catch (RuntimeException ignored) {
                // try again next time
            }
        }
    }

    private void scan() {
        String[] list = new File("/dev/input").list();
        if (list == null) return;
        TreeMap<Integer, String> nodes = new TreeMap<>();
        for (String n : list) if (n.matches("event\\d+")) nodes.put(Integer.parseInt(n.substring(5)), n);
        names.keySet().retainAll(nodes.values());
        boolean asked = false;
        String remote = null;
        for (String node : nodes.values()) {
            String name = names.get(node);
            if (name == null) {
                name = line("/sys/class/input/" + node + "/device/name");
                if (name == null && !asked) {
                    asked = true;
                    askNames();
                    name = names.get(node);
                }
                if (name == null) name = "";
                names.put(node, name);
            }
            if (!name.startsWith(TITLE)) continue;
            String id = owner(node);
            // The parts of one remote follow its buttons, which helps when Android hides who owns what.
            if (id == null) id = name.equals(TITLE) ? node : remote;
            if (name.equals(TITLE)) remote = id;
            int part = name.equals(TITLE) ? KEY : name.endsWith("Accelerometer") ? MOVE : name.endsWith("Nunchuk") ? NUNCHUK_MOVE : 0;
            if (part == 0 || id == null) continue;
            int player;
            synchronized (this) {
                if (open.contains(node)) continue;
                player = id.equals(players[0]) ? 0 : id.equals(players[1]) ? 1 : part != KEY ? -1 : mains[0] == 0 ? 0 : mains[1] == 0 ? 1 : -1;
                if (player < 0) continue;
                players[player] = id;
                open.add(node);
            }
            Thread t = new Thread(() -> read(node, part, player), "wii-" + node);
            t.setDaemon(true);
            t.start();
        }
    }

    private void askNames() {
        String node = null;
        for (String l : run("getevent", "-p").split("\n")) {
            int at = l.indexOf("/dev/input/");
            if (l.startsWith("add device") && at > 0) node = l.substring(at + 11).trim();
            else if (node != null && l.trim().startsWith("name:")) names.put(node, l.substring(l.indexOf(':') + 1).trim().replace("\"", ""));
        }
    }

    /** The remote's own address if the phone shows it, or else its place in the device tree. */
    private static String owner(String node) {
        File dev = new File("/sys/class/input/" + node + "/device/device");
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(new File(dev, "uevent"))))) {
            for (String l; (l = r.readLine()) != null; ) if (l.startsWith("HID_UNIQ=") && l.length() > 9) return l.substring(9);
        } catch (IOException ignored) {
            // hidden on this phone
        }
        try {
            String path = dev.getCanonicalPath();
            return path.contains("057E:") || path.contains("057e:") ? path : null;
        } catch (IOException e) {
            return null;
        }
    }

    private static String line(String path) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(path)))) {
            return r.readLine();
        } catch (IOException e) {
            return null;
        }
    }

    // ---- reading them ----

    private void read(String node, int part, int player) {
        int time = Process.is64Bit() ? 16 : 8;
        byte[] b = new byte[time + 8];
        ByteBuffer v = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        int[] move = new int[3], stick = new int[2];
        boolean counted = false;
        try (DataInputStream in = new DataInputStream(new FileInputStream("/dev/input/" + node))) {
            if (part == KEY) {
                counted = true;
                count(player, 1);
            }
            boolean moved = false, pushed = false;
            while (true) {
                in.readFully(b);
                int type = v.getShort(time) & 0xffff, code = v.getShort(time + 2) & 0xffff, value = v.getInt(time + 4);
                if (type == 1 && value != 2) send(KEY, player, code, value, 0);
                else if (type == 3 && code >= 3 && code <= 5) {
                    move[code - 3] = value;
                    moved = true;
                } else if (type == 3 && part == NUNCHUK_MOVE && (code == 16 || code == 17)) {
                    stick[code - 16] = value;
                    pushed = true;
                } else if (type == 0) {
                    if (moved) send(part, player, move[0], move[1], move[2]);
                    if (pushed) send(STICK, player, stick[0], stick[1], 0);
                    moved = pushed = false;
                }
            }
        } catch (IOException ignored) {
            // the remote or the Nunchuk went away
        }
        if (part == NUNCHUK_MOVE) {
            send(STICK, player, 0, 0, 0);
            send(KEY, player, 306, 0, 0);
            send(KEY, player, 309, 0, 0);
        }
        if (counted) count(player, -1);
        try {
            Thread.sleep(1000);
        } catch (InterruptedException ignored) {
            // carry on
        }
        synchronized (this) {
            names.remove(node);
            open.remove(node);
        }
    }

    private void count(int player, int by) {
        synchronized (this) {
            mains[player] += by;
        }
        tellParts();
    }
}
