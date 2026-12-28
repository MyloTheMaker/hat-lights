package app.hatlights;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/** Tells Android that the hat is in use, so it keeps the app running in the background. */
public class HatService extends Service {
    private static final String CHANNEL = "hat";
    private PowerManager.WakeLock awake;
    private int shown = -1;

    @Override public void onCreate() {
        super.onCreate();
        NotificationChannel channel = new NotificationChannel(CHANNEL, "Hat connection", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HatLights:hat");
        awake.setReferenceCounted(false);
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        String action = intent == null ? null : intent.getAction();
        Hat hat = Hat.get(this);
        show(hat);
        if ("next".equals(action)) hat.js("window.hatNext&&hatNext()");
        else if ("dark".equals(action)) hat.pocket();
        else if ("stop".equals(action)) {
            hat.js("window.hatBye&&hatBye()");
            hat.disconnect();
        }
        return START_NOT_STICKY;
    }

    private void show(Hat hat) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.note)
                .setContentTitle(hat.status)
                .setContentText("Your hat keeps playing while you use other apps")
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(button("Next look", "next", 1));
        if (PadService.instance != null) builder.addAction(button("Black out", "dark", 3));
        Notification note = builder.addAction(button("Disconnect", "stop", 2)).build();
        int type = 0;
        if (Build.VERSION.SDK_INT >= 29) type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE;
        if (Build.VERSION.SDK_INT >= 30 && hat.mic) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        if (shown == type) {
            // Asking again from the background would make Android take the microphone away, so only redraw it.
            getSystemService(NotificationManager.class).notify(1, note);
            return;
        }
        shown = type;
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, note, type);
            else startForeground(1, note);
        } catch (RuntimeException e) {
            // Android won't add the microphone from the background. Carry on with the hat alone.
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        }
        awake.acquire(12 * 60 * 60 * 1000L);
    }

    private Notification.Action button(String label, String action, int code) {
        Intent intent = new Intent(this, HatService.class).setAction(action);
        return new Notification.Action.Builder(null, label, PendingIntent.getService(this, code, intent, PendingIntent.FLAG_IMMUTABLE)).build();
    }

    @Override public void onDestroy() {
        if (awake.isHeld()) awake.release();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
