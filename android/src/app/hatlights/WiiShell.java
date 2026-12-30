package app.hatlights;

import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;

import org.json.JSONObject;

import rikka.shizuku.Shizuku;

/** Starts WiiEyes through the free Shizuku app, if the person has set that up, and hands its messages to Pad. */
final class WiiShell {
    private static final String SHIZUKU = "moe.shizuku.privileged.api";
    private final Hat hat;
    private final Handler main = new Handler(Looper.getMainLooper());
    private IBinder eyes;
    private boolean starting, refused;
    String address = "";

    WiiShell(Hat hat) {
        this.hat = hat;
        Shizuku.addBinderReceivedListenerSticky(() -> main.post(this::start));
        Shizuku.addBinderDeadListener(() -> main.post(this::gone));
        Shizuku.addRequestPermissionResultListener((code, result) -> main.post(() -> {
            refused = result != PackageManager.PERMISSION_GRANTED;
            start();
        }));
    }

    private final ServiceConnection link = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n, IBinder b) {
            main.post(() -> connected(b));
        }

        @Override public void onServiceDisconnected(ComponentName n) {
            main.post(WiiShell.this::gone);
        }
    };

    private final Binder ears = new Binder() {
        @Override protected boolean onTransact(int code, Parcel in, Parcel out, int flags) throws RemoteException {
            if (code < WiiEyes.KEY || code > WiiEyes.PARTS) return super.onTransact(code, in, out, flags);
            int player = in.readInt(), a = in.readInt(), b = in.readInt(), c = in.readInt();
            main.post(() -> hat.pad.wii(code, player, a, b, c));
            return true;
        }
    };

    private void gone() {
        eyes = null;
        starting = false;
        hat.pad.wii(WiiEyes.PARTS, 0, 0, 0, 0);
        tell();
    }

    private static boolean allowed() {
        return Shizuku.pingBinder() && !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
    }

    private void start() {
        try {
            if (eyes == null && !starting && allowed()) {
                starting = true;
                long version = hat.app.getPackageManager().getPackageInfo(hat.app.getPackageName(), 0).lastUpdateTime / 1000;
                Shizuku.bindUserService(new Shizuku.UserServiceArgs(new ComponentName(hat.app.getPackageName(), WiiEyes.class.getName()))
                        .daemon(false).processNameSuffix("wii").tag("wii").version((int) version), link);
                main.postDelayed(() -> {
                    if (eyes == null) starting = false;
                    tell();
                }, 15000);
            }
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            starting = false;
            log(e);
        }
        tell();
    }

    private void log(Exception e) {
        hat.js("window.hatLog&&hatLog('Shizuku error:'," + JSONObject.quote(String.valueOf(e)) + ")");
    }

    private void connected(IBinder b) {
        starting = false;
        eyes = b;
        new Thread(() -> {
            Parcel in = Parcel.obtain(), ask = Parcel.obtain(), out = Parcel.obtain();
            try {
                in.writeStrongBinder(ears);
                b.transact(WiiEyes.WATCH, in, null, IBinder.FLAG_ONEWAY);
                b.transact(WiiEyes.ADDRESS, ask, out, 0);
                String found = out.readString();
                main.post(() -> {
                    address = found == null ? "" : found;
                    tell();
                });
            } catch (RemoteException | RuntimeException e) {
                main.post(() -> log(e));
            } finally {
                in.recycle();
                ask.recycle();
                out.recycle();
            }
        }, "wii-ask").start();
        tell();
    }

    private Intent open() {
        return hat.app.getPackageManager().getLaunchIntentForPackage(SHIZUKU);
    }

    private String state() {
        try {
            if (eyes != null) return "ready";
            if (starting) return "starting";
            if (Shizuku.pingBinder()) return allowed() ? "failed" : refused ? "denied" : "ask";
        } catch (RuntimeException e) {
            log(e);
        }
        return open() == null ? "none" : "stopped";
    }

    void tell() {
        hat.js("window.wiiMotion&&wiiMotion('" + state() + "','" + address + "')");
    }

    /** The one button does whatever comes next. */
    void next(MainActivity activity) {
        String s = state();
        if (s.equals("ask") || s.equals("denied")) {
            if (s.equals("denied") && Shizuku.shouldShowRequestPermissionRationale()) launch(activity, open());
            else Shizuku.requestPermission(5);
        } else if (s.equals("stopped")) launch(activity, open());
        else if (s.equals("none")) launch(activity, new Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")));
        else start();
    }

    private static void launch(MainActivity activity, Intent i) {
        if (activity != null && i != null) activity.startActivity(i);
    }
}
