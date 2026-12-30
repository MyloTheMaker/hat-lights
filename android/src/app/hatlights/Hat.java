package app.hatlights;

import android.Manifest;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.MutableContextWrapper;
import android.content.pm.PackageManager;
import android.hardware.input.InputManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ArrayAdapter;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Owns the page and the Bluetooth link. Everything here runs on the main thread. */
final class Hat {
    private static final String HOST = "appassets.androidplatform.net";
    private static final UUID SERVICE = UUID.fromString("0000fee9-0000-1000-8000-00805f9b34fb");
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final String CHARS = "d44bc439-abfd-45a2-b575-9254161296";
    private static final int MAGIC_DISPLAY = 0x5254;
    private static Hat instance;

    static Hat get(Context c) {
        if (instance == null) instance = new Hat(c.getApplicationContext());
        return instance;
    }

    /** The hat if the app has been opened, otherwise null. Doesn't load the page. */
    static Hat peek() {
        return instance;
    }

    /** One Bluetooth request. Android only allows one at a time, so they wait in line. */
    private static final class Op {
        int id, tries;
        BluetoothGattCharacteristic target;
        byte[] data;
        boolean ack, notify;
    }

    final Context app;
    private final MutableContextWrapper context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayDeque<Op> queue = new ArrayDeque<>();
    private final Map<String, BluetoothGattCharacteristic> chars = new HashMap<>();
    private MainActivity activity;
    private BluetoothGatt gatt;
    private Op current;
    private int connecting;
    private Runnable stopScan;
    WebView web;
    String status = "Connected to your hat";
    boolean mic;
    final Pad pad;
    private final WiiLink wii = new WiiLink(this);
    private final WiiShell shell;
    private boolean wantAddress;

    private Hat(Context app) {
        this.app = app;
        pad = new Pad(this);
        context = new MutableContextWrapper(app);
        makePage();
        shell = new WiiShell(this);
        ((InputManager) app.getSystemService(Context.INPUT_SERVICE)).registerInputDeviceListener(new InputManager.InputDeviceListener() {
            @Override public void onInputDeviceAdded(int id) {
                pad.devices();
            }

            @Override public void onInputDeviceRemoved(int id) {
                pad.release(); // a button may have been down when it went
                pad.devices();
            }

            @Override public void onInputDeviceChanged(int id) {
                // the same controller as before
            }
        }, main);
    }

    void returned() {
        shell.tell();
        pad.devices();
    }

    /** The address was copied from Android's settings, so pick it up when the person comes back. */
    void focused() {
        if (!wantAddress) return;
        ClipData clip = ((ClipboardManager) app.getSystemService(Context.CLIPBOARD_SERVICE)).getPrimaryClip();
        String text = clip == null || clip.getItemCount() == 0 ? "" : String.valueOf(clip.getItemAt(0).coerceToText(app));
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}").matcher(text);
        String found = m.find() ? m.group().toUpperCase(java.util.Locale.ROOT) : "";
        if (!found.isEmpty()) wantAddress = false;
        js("window.wiiAddress&&wiiAddress('" + found + "')");
    }

    // ---- the page ----

    private void makePage() {
        web = new WebView(context) {
            // Keep the page at full speed when another app is in front.
            @Override protected void onWindowVisibilityChanged(int visibility) {
                super.onWindowVisibilityChanged(View.VISIBLE);
            }
        };
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setTextZoom(100);
        web.setBackgroundColor(0xFFFFCF24);
        web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
        web.addJavascriptInterface(new Bridge(), "HatNative");
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                if (!HOST.equals(r.getUrl().getHost())) return null;
                if ("/index.html".equals(r.getUrl().getPath())) {
                    try {
                        return new WebResourceResponse("text/html", "utf-8", app.getAssets().open("index.html"));
                    } catch (IOException ignored) {
                        // falls through to the empty answer
                    }
                }
                return new WebResourceResponse("text/plain", "utf-8", null);
            }

            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return !HOST.equals(r.getUrl().getHost()); // only our own page may open here
            }

            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                disconnect();
                if (v.getParent() != null) ((ViewGroup) v.getParent()).removeView(v);
                v.destroy();
                makePage();
                if (activity != null) activity.recreate();
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> callback, FileChooserParams p) {
                if (activity == null) return false;
                activity.chooseFile(callback, p.getAcceptTypes());
                return true;
            }

            @Override public void onPermissionRequest(PermissionRequest request) {
                main.post(() -> allowMic(request));
            }
        });
        web.loadUrl("https://" + HOST + "/index.html");
    }

    private void allowMic(PermissionRequest request) {
        boolean audio = false;
        for (String r : request.getResources()) audio |= PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r);
        if (!audio || !HOST.equals(request.getOrigin().getHost())) {
            request.deny();
            return;
        }
        need(new String[]{Manifest.permission.RECORD_AUDIO}, () -> {
            mic = true;
            request.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
            if (gatt != null) service(true);
        }, request::deny);
    }

    void attach(MainActivity a) {
        activity = a;
        context.setBaseContext(a);
        if (web.getParent() != null) ((ViewGroup) web.getParent()).removeView(web);
    }

    void detach(MainActivity a) {
        if (activity != a) return;
        if (stopScan != null) stopScan.run();
        if (web.getParent() != null) ((ViewGroup) web.getParent()).removeView(web);
        activity = null;
        context.setBaseContext(app);
    }

    boolean inFront() {
        return activity != null && activity.inFront;
    }

    /** The background controller helper was switched on or off, or the link changed. */
    void padChanged() {
        pad.status();
        if (PadService.instance != null) PadService.instance.refresh();
        if (gatt != null) service(true); // redraws the notification's buttons
    }

    void pocket() {
        if (PadService.instance != null) PadService.instance.blackout();
        else if (activity != null) activity.pocket();
    }

    boolean connected() {
        return gatt != null;
    }

    void js(String code) {
        web.evaluateJavascript(code, null);
    }

    private void answer(int id, boolean ok, String value) {
        if (id != 0) js("__hatCb(" + id + "," + ok + "," + JSONObject.quote(value) + ")");
    }

    private final class Bridge {
        @JavascriptInterface public void call(int id, String method, String json) {
            main.post(() -> {
                try {
                    run(id, method, new JSONObject(json));
                } catch (JSONException | RuntimeException e) {
                    answer(id, false, String.valueOf(e.getMessage()));
                }
            });
        }
    }

    private void run(int id, String method, JSONObject a) throws JSONException {
        switch (method) {
            case "pick": pick(id, a.getBoolean("all")); break;
            case "connect": connect(id, a.getString("address")); break;
            case "write": write(id, a.getString("c"), a.getString("d"), a.getBoolean("ack")); break;
            case "notify": listen(id); break;
            case "disconnect": closeLink(); answer(id, true, ""); break;
            case "idle": disconnect(); answer(id, true, ""); break;
            case "keys":
                pad.learning = a.getBoolean("learn");
                pad.swallow = a.getBoolean("swallow");
                if (WiiMotion.sideways != a.getBoolean("sideways")) {
                    pad.release();
                    WiiMotion.sideways = !WiiMotion.sideways;
                }
                WiiMotion.steer = a.getBoolean("tilt");
                WiiMotion.flip = a.getBoolean("flip");
                if (PadService.instance != null) PadService.instance.refresh();
                pad.bound = new HashSet<>();
                for (int i = 0; i < a.getJSONArray("names").length(); i++) pad.bound.add(a.getJSONArray("names").getString(i));
                answer(id, true, "");
                break;
            case "rumble": pad.rumble(a.getInt("ms"), a.getDouble("strong")); answer(id, true, ""); break;
            case "save":
                if (activity != null) activity.saveFile(a.getString("name"), a.getString("text"));
                answer(id, true, "");
                break;
            case "wiiPair": pairWii(a.getString("phone")); answer(id, true, ""); break;
            case "wiiMotion": shell.next(activity); answer(id, true, ""); break;
            case "wiiState": shell.tell(); pad.devices(); answer(id, true, ""); break;
            case "wiiFind":
                if (!shell.address.isEmpty()) js("window.wiiAddress&&wiiAddress('" + shell.address + "')");
                else if (activity != null) {
                    wantAddress = true;
                    activity.startActivity(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS));
                }
                answer(id, true, "");
                break;
            case "wiiStop": wii.stop(); answer(id, true, ""); break;
            case "bluetooth":
                if (activity != null) activity.startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
                answer(id, true, "");
                break;
            case "padStatus": pad.status(); answer(id, true, ""); break;
            case "padSettings":
                if (activity != null) activity.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                answer(id, true, "");
                break;
            case "pocket":
                pocket();
                answer(id, true, "");
                break;
            default: answer(id, false, "unknown request");
        }
    }

    // ---- permissions and the background service ----

    private void need(String[] wanted, Runnable yes, Runnable no) {
        List<String> missing = new ArrayList<>();
        for (String p : wanted) if (app.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) missing.add(p);
        if (missing.isEmpty()) yes.run();
        else if (activity == null) no.run();
        else activity.ask(missing.toArray(new String[0]), yes, no);
    }

    private void service(boolean on) {
        Intent intent = new Intent(app, HatService.class);
        if (!on) {
            app.stopService(intent);
            return;
        }
        try {
            app.startForegroundService(intent);
        } catch (RuntimeException ignored) {
            // Android refused because the app is in the background. The hat still works while the app is open.
        }
    }

    // ---- finding the hat ----

    private void pick(int id, boolean all) {
        String[] wanted;
        if (Build.VERSION.SDK_INT >= 33) wanted = new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS};
        else if (Build.VERSION.SDK_INT >= 31) wanted = new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT};
        else wanted = new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        Runnable no = () -> answer(id, false, "Bluetooth permission was refused");
        // Notifications are optional, so go ahead when only that one is missing.
        need(wanted, () -> scan(id, all), no);
    }

    private void pairWii(String phone) {
        String[] wanted = Build.VERSION.SDK_INT >= 31 ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT} : new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        need(wanted, () -> {
            BluetoothAdapter adapter = adapter();
            if (adapter != null && adapter.isEnabled()) {
                wii.start(adapter, phone.isEmpty() ? shell.address : phone);
                return;
            }
            js("window.wiiSay&&wiiSay('off')");
            if (adapter != null && activity != null) activity.startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
        }, () -> js("window.wiiSay&&wiiSay('denied')"));
    }

    private BluetoothAdapter adapter() {
        BluetoothManager m = (BluetoothManager) app.getSystemService(Context.BLUETOOTH_SERVICE);
        return m == null ? null : m.getAdapter();
    }

    private void scan(int id, boolean all) {
        BluetoothAdapter adapter = adapter();
        if (activity == null || adapter == null) {
            answer(id, false, "Bluetooth isn't available");
            return;
        }
        BluetoothLeScanner scanner = adapter.isEnabled() ? adapter.getBluetoothLeScanner() : null;
        if (scanner == null) {
            activity.startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
            answer(id, false, "Bluetooth was off. Turn it on and try again");
            return;
        }
        List<BluetoothDevice> found = new ArrayList<>();
        List<String> names = new ArrayList<>();
        ArrayAdapter<String> list = new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1, names);
        ScanCallback callback = new ScanCallback() {
            @Override public void onScanResult(int type, ScanResult r) {
                main.post(() -> {
                    ScanRecord record = r.getScanRecord();
                    String name = record == null ? null : record.getDeviceName();
                    boolean hat = name != null && name.startsWith("DSD-") || record != null && record.getManufacturerSpecificData(MAGIC_DISPLAY) != null;
                    if (!all && !hat || found.contains(r.getDevice())) return;
                    found.add(r.getDevice());
                    names.add((name == null ? "Unnamed device" : name) + (hat ? "  (Magic Display)" : ""));
                    list.notifyDataSetChanged();
                });
            }

            @Override public void onScanFailed(int error) {
                main.post(() -> js("window.hatLog&&hatLog('Scan error " + error + "')"));
            }
        };
        boolean[] answered = {false};
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(all ? "Pick your hat" : "Looking for your hat…")
                .setAdapter(list, (d, i) -> {
                    answered[0] = true;
                    JSONObject o = new JSONObject();
                    try {
                        o.put("address", found.get(i).getAddress()).put("name", names.get(i).replace("  (Magic Display)", ""));
                    } catch (JSONException ignored) {
                        // plain strings can't fail
                    }
                    answer(id, true, o.toString());
                })
                .setNegativeButton("Cancel", null)
                .create();
        stopScan = () -> {
            stopScan = null;
            try {
                scanner.stopScan(callback);
            } catch (RuntimeException ignored) {
                // Bluetooth was switched off meanwhile
            }
            if (!answered[0]) {
                answered[0] = true;
                answer(id, false, "cancelled");
            }
            dialog.dismiss();
        };
        dialog.setOnDismissListener(d -> {
            if (stopScan != null) stopScan.run();
        });
        scanner.startScan(null, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback);
        dialog.show();
    }

    // ---- the link ----

    private void connect(int id, String address) {
        closeLink();
        connecting = id;
        BluetoothAdapter adapter = adapter();
        if (adapter == null || !adapter.isEnabled()) {
            connecting = 0;
            answer(id, false, "Bluetooth is off");
            return;
        }
        BluetoothGatt[] mine = {null};
        mine[0] = gatt = adapter.getRemoteDevice(address).connectGatt(app, false, new Link(), BluetoothDevice.TRANSPORT_LE);
        main.postDelayed(() -> {
            if (connecting == id && gatt == mine[0]) lost("the hat did not answer");
        }, 15000);
    }

    private final class Link extends BluetoothGattCallback {
        private void ifCurrent(BluetoothGatt g, Runnable r) {
            main.post(() -> {
                if (g == gatt) r.run();
            });
        }

        @Override public void onConnectionStateChange(BluetoothGatt g, int result, int state) {
            ifCurrent(g, () -> {
                if (state == BluetoothProfile.STATE_CONNECTED && result == BluetoothGatt.GATT_SUCCESS) g.discoverServices();
                else if (state == BluetoothProfile.STATE_DISCONNECTED || result != BluetoothGatt.GATT_SUCCESS) lost("the connection dropped (" + result + ")");
            });
        }

        @Override public void onServicesDiscovered(BluetoothGatt g, int result) {
            ifCurrent(g, () -> ready(g));
        }

        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int result) {
            ifCurrent(g, () -> finish(result == BluetoothGatt.GATT_SUCCESS, "write failed (" + result + ")"));
        }

        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int result) {
            ifCurrent(g, () -> finish(result == BluetoothGatt.GATT_SUCCESS, "listening failed (" + result + ")"));
        }

        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            byte[] v = c.getValue();
            if (v == null) return;
            StringBuilder hex = new StringBuilder();
            for (byte b : v) hex.append(String.format("%02x", b & 255));
            ifCurrent(g, () -> js("__hatEvent('note','" + hex + "')"));
        }
    }

    private void ready(BluetoothGatt g) {
        BluetoothGattService service = g.getService(SERVICE);
        int id = connecting;
        if (id == 0) return;
        if (service == null) {
            lost("this is not a Magic Display device");
            return;
        }
        connecting = 0;
        g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH); // faster refresh
        JSONObject all = new JSONObject();
        for (BluetoothGattCharacteristic c : service.getCharacteristics()) {
            String uuid = c.getUuid().toString();
            if (!uuid.startsWith(CHARS)) continue;
            String key = uuid.substring(uuid.length() - 2);
            chars.put(key, c);
            int p = c.getProperties();
            try {
                all.put(key, new JSONObject()
                        .put("write", (p & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0)
                        .put("writeWithoutResponse", (p & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0));
            } catch (JSONException ignored) {
                // booleans can't fail
            }
        }
        status = "Connected to your hat";
        padChanged();
        answer(id, true, all.toString());
    }

    private void write(int id, String key, String hex, boolean ack) {
        Op op = new Op();
        op.id = id;
        op.target = chars.get(key);
        op.ack = ack;
        op.data = new byte[hex.length() / 2];
        for (int i = 0; i < op.data.length; i++) op.data[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        add(op);
    }

    private void listen(int id) {
        Op op = new Op();
        op.id = id;
        op.target = chars.get("01");
        op.notify = true;
        add(op);
    }

    private void add(Op op) {
        if (gatt == null || op.target == null) {
            answer(op.id, false, "the hat is not connected");
            return;
        }
        queue.add(op);
        next();
    }

    private void next() {
        if (current != null || queue.isEmpty()) return;
        current = queue.poll();
        start(current);
    }

    @SuppressWarnings("deprecation")
    private void start(Op op) {
        if (op != current || gatt == null) return;
        boolean started;
        if (op.notify) {
            gatt.setCharacteristicNotification(op.target, true);
            BluetoothGattDescriptor d = op.target.getDescriptor(CCCD);
            if (d == null) {
                finish(true, "");
                return;
            }
            d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            started = gatt.writeDescriptor(d);
        } else {
            op.target.setWriteType(op.ack ? BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT : BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
            op.target.setValue(op.data);
            started = gatt.writeCharacteristic(op.target);
        }
        if (started) {
            main.postDelayed(() -> {
                if (op == current) finish(false, "the hat did not answer in time");
            }, 5000);
        } else if (++op.tries < 40) {
            main.postDelayed(() -> start(op), 8);
        } else {
            finish(false, "Bluetooth is busy");
        }
    }

    private void finish(boolean ok, String error) {
        Op op = current;
        if (op == null) return;
        current = null;
        answer(op.id, ok, ok ? "" : error);
        next();
    }

    /** The link ended by itself. The page decides whether to try again, so the service stays up. */
    private void lost(String why) {
        int id = connecting;
        connecting = 0;
        closeLink();
        status = "Looking for your hat again";
        if (id != 0) answer(id, false, why);
        else js("__hatEvent('gone','')");
    }

    private void closeLink() {
        if (gatt != null) {
            BluetoothGatt old = gatt;
            gatt = null;
            old.disconnect();
            old.close();
        }
        Op op = current;
        current = null;
        chars.clear();
        if (PadService.instance != null) PadService.instance.refresh();
        if (op != null) answer(op.id, false, "the hat disconnected");
        while (!queue.isEmpty()) answer(queue.poll().id, false, "the hat disconnected");
    }

    void disconnect() {
        closeLink();
        service(false);
    }
}
