package app.hatlights;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.InputDevice;

import org.json.JSONObject;

/**
 * Pairs a Wii Remote. It wants a PIN made of raw bytes that can't be typed: a Bluetooth address, backwards.
 * With 1+2 that's the remote's own address. With the red SYNC button it's this phone's address, and the remote then remembers the phone.
 */
final class WiiLink {
    private static final long GIVE_UP = 75000;
    private final Hat hat;
    private final Handler main = new Handler(Looper.getMainLooper());
    private BluetoothAdapter adapter;
    private BluetoothDevice remote;
    private String phone;
    private boolean running, bonding, paired;
    private int run, before, tries;

    WiiLink(Hat hat) {
        this.hat = hat;
    }

    static boolean isWii(InputDevice d) {
        return d != null && (d.getVendorId() == 0x057e && (d.getProductId() == 0x0306 || d.getProductId() == 0x0330) || d.getName().startsWith("Nintendo Wii Remote"));
    }

    /** The remote itself, not a Nunchuk or another part of it. */
    static boolean isRemote(InputDevice d) {
        return isWii(d) && (d.getName().equals("Nintendo Wii Remote") || !d.getName().startsWith("Nintendo Wii Remote"));
    }

    static int count() {
        int n = 0;
        for (int id : InputDevice.getDeviceIds()) if (isRemote(InputDevice.getDevice(id))) n++;
        return n;
    }

    private void say(String step) {
        hat.js("window.wiiSay&&wiiSay(" + JSONObject.quote(step) + ")");
    }

    /** @param phoneAddress this phone's Bluetooth address for SYNC pairing, or empty for 1+2 */
    void start(BluetoothAdapter a, String phoneAddress) {
        stop();
        before = count();
        if (before > 1) {
            say("full");
            return;
        }
        adapter = a;
        phone = phoneAddress;
        tries = 0;
        remote = null;
        bonding = paired = false;
        running = true;
        int mine = ++run;
        IntentFilter f = new IntentFilter(BluetoothDevice.ACTION_FOUND);
        f.addAction(BluetoothDevice.ACTION_NAME_CHANGED);
        f.addAction(BluetoothDevice.ACTION_PAIRING_REQUEST);
        f.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        f.setPriority(IntentFilter.SYSTEM_HIGH_PRIORITY - 1);
        if (Build.VERSION.SDK_INT >= 33) hat.app.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED);
        else hat.app.registerReceiver(receiver, f);
        say("looking");
        if (!adapter.startDiscovery()) end("noscan");
        main.postDelayed(() -> {
            if (running && run == mine && !paired) end(remote == null ? "notfound" : "refused");
        }, GIVE_UP);
    }

    void stop() {
        if (!running) return;
        running = false;
        run++;
        try {
            hat.app.unregisterReceiver(receiver);
            adapter.cancelDiscovery();
        } catch (RuntimeException ignored) {
            // Bluetooth went away meanwhile
        }
    }

    private void end(String step) {
        stop();
        say(step);
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @SuppressWarnings("deprecation")
        @Override public void onReceive(Context c, Intent i) {
            if (!running) return;
            try {
                BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                String action = String.valueOf(i.getAction());
                switch (action) {
                    case BluetoothDevice.ACTION_FOUND:
                    case BluetoothDevice.ACTION_NAME_CHANGED:
                        String name = i.getStringExtra(BluetoothDevice.EXTRA_NAME);
                        if (name == null && d != null) name = d.getName();
                        if (remote == null && d != null && name != null && name.startsWith("Nintendo RVL-CNT")) found(d);
                        break;
                    case BluetoothAdapter.ACTION_DISCOVERY_FINISHED:
                        if (remote == null) adapter.startDiscovery(); // keep looking until the time is up
                        break;
                    case BluetoothDevice.ACTION_PAIRING_REQUEST:
                        if (d == null || !d.equals(remote)) break;
                        // After SYNC it wants our address, and after 1+2 its own. We can't tell which was pressed, so try both.
                        d.setPin(backwards(phone.isEmpty() || tries > 0 ? d.getAddress() : phone));
                        if (isOrderedBroadcast()) abortBroadcast(); // we have answered, so no PIN box is needed
                        say("answering");
                        break;
                    case BluetoothDevice.ACTION_BOND_STATE_CHANGED:
                        if (d == null || !d.equals(remote)) break;
                        int state = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR);
                        if (state == BluetoothDevice.BOND_BONDING) bonding = true;
                        else if (state == BluetoothDevice.BOND_BONDED && bonding) bonded();
                        else if (state == BluetoothDevice.BOND_NONE) {
                            if (bonding && !phone.isEmpty() && tries++ == 0) bond();
                            else if (bonding) end("refused");
                            else bond(); // an old pairing has just been cleared
                        }
                        break;
                    default:
                }
            } catch (RuntimeException e) {
                hat.js("window.hatLog&&hatLog('Wii Remote error:'," + JSONObject.quote(String.valueOf(e)) + ")");
                end("refused");
            }
        }
    };

    private void found(BluetoothDevice d) {
        remote = d;
        adapter.cancelDiscovery();
        say("found");
        if (d.getBondState() != BluetoothDevice.BOND_BONDED) {
            bond();
            return;
        }
        // After 1+2 the remote forgets us, but the phone doesn't. Clear the old pairing so a new one can be made.
        boolean cleared = false;
        try {
            cleared = Boolean.TRUE.equals(BluetoothDevice.class.getMethod("removeBond").invoke(d));
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // this phone doesn't let apps do it
        }
        if (!cleared) end("forget");
    }

    private void bond() {
        bonding = false;
        int mine = run;
        main.postDelayed(() -> {
            if (!running || run != mine) return;
            bonding = true;
            if (!remote.createBond()) end("refused");
        }, 400);
    }

    private void bonded() {
        paired = true;
        say("paired");
        waitForButtons(run, 0);
    }

    private void waitForButtons(int mine, int tries) {
        if (!running || run != mine) return;
        if (count() > before) end("done");
        else if (tries > 40) end("nobuttons");
        else main.postDelayed(() -> waitForButtons(mine, tries + 1), 500);
    }

    private static byte[] backwards(String address) {
        String[] p = address.split(":");
        byte[] pin = new byte[6];
        for (int i = 0; i < 6; i++) pin[i] = (byte) Integer.parseInt(p[5 - i], 16);
        return pin;
    }
}
