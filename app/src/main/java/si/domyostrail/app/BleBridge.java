package si.domyostrail.app;

import android.Manifest;
import android.annotation.SuppressLint;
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
import android.bluetooth.BluetoothStatusCodes;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.ArrayAdapter;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Most med stranjo in Androidovim Bluetooth LE. Na strani ga android-bridge.js predstavi kot navigator.bluetooth
 * (Web Bluetooth), zato trakorama.html ostane enak kot v Chromu.
 * Vsi klici iz strani so asinhroni: rezultat se vrne s window.__ble._res(id, ok, podatki).
 */
@SuppressLint("MissingPermission")
public class BleBridge {
    static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    final MainActivity act;
    final WebView web;
    final Handler ui = new Handler(Looper.getMainLooper());
    final BluetoothAdapter adapter;
    final SharedPreferences prefs;
    final Map<String, Conn> conns = new HashMap<>();
    Runnable permOk, permDenied;

    interface Starter { boolean start(); }

    static class Op {
        final String callId; final Starter starter;
        Op(String callId, Starter starter) { this.callId = callId; this.starter = starter; }
    }

    class Conn {
        final String id; BluetoothGatt gatt; String connectCall; boolean connected; int tries; BluetoothDevice dev;
        final ArrayDeque<Op> q = new ArrayDeque<>(); Op cur;
        final Runnable opTimeout = () -> finishOp(this, false, act.t("Naprava ni odgovorila", "The device did not respond"));
        Conn(String id) { this.id = id; }
    }

    BleBridge(MainActivity act, WebView web) {
        this.act = act;
        this.web = web;
        BluetoothManager m = (BluetoothManager) act.getSystemService(Context.BLUETOOTH_SERVICE);
        this.adapter = m != null ? m.getAdapter() : null;
        this.prefs = act.getSharedPreferences("ble", Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------------ pomožno: odgovori strani
    void js(final String code) { ui.post(() -> web.evaluateJavascript(code, null)); }

    void resolve(String callId, Object data) {
        js("window.__ble&&window.__ble._res(" + JSONObject.quote(callId) + ",true," + (data == null ? "null" : data.toString()) + ")");
    }

    void reject(String callId, String name, String message) {
        JSONObject e = new JSONObject();
        try { e.put("name", name); e.put("message", message); } catch (Exception ignored) { }
        js("window.__ble&&window.__ble._res(" + JSONObject.quote(callId) + ",false," + e + ")");
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder(b.length * 2);
        for (byte x : b) s.append(String.format(Locale.ROOT, "%02x", x & 0xff));
        return s.toString();
    }

    static byte[] unhex(String h) {
        byte[] b = new byte[h.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(h.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    /** Jezik oken in sporočil (stran ga pošlje ob zagonu). */
    @JavascriptInterface
    public void setLang(final String lang) { act.en = !"sl".equals(lang); }

    // ------------------------------------------------------------------ dovoljenja
    String[] perms() {
        if (Build.VERSION.SDK_INT >= 31) return new String[]{"android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT"};
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
    }

    void withPerms(Runnable ok, Runnable denied) {
        if (act.granted(perms())) { ok.run(); return; }
        permOk = ok; permDenied = denied;
        act.requestPermissions(perms(), MainActivity.REQ_PERM_BLE);
    }

    void onPermissionResult(boolean ok) {
        Runnable r = ok ? permOk : permDenied;
        permOk = permDenied = null;
        if (r != null) r.run();
    }

    // ------------------------------------------------------------------ izbira naprave (iskanje)
    @JavascriptInterface
    public void requestDevice(final String callId, final String optsJson) {
        ui.post(() -> withPerms(() -> showChooser(callId, optsJson),
                () -> reject(callId, "NotAllowedError", act.t("Dovoljenje za Bluetooth ni bilo odobreno", "Bluetooth permission was not granted"))));
    }

    static class Found { String id, name; boolean ok; Found(String id, String name) { this.id = id; this.name = name; } }

    void showChooser(final String callId, String optsJson) {
        if (adapter == null) { reject(callId, "NotFoundError", act.t("Ta naprava nima Bluetootha", "This device has no Bluetooth")); return; }
        if (!adapter.isEnabled()) { reject(callId, "NotFoundError", act.t("Bluetooth je izklopljen. Vklopi ga v nastavitvah.", "Bluetooth is off. Turn it on in the settings.")); return; }
        final BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) { reject(callId, "NotFoundError", act.t("Iskanje Bluetooth naprav ni na voljo", "Bluetooth scanning is not available")); return; }

        boolean acceptAll = false;
        final List<String> prefixes = new ArrayList<>(), names = new ArrayList<>();
        final List<List<String>> services = new ArrayList<>();
        try {
            JSONObject o = new JSONObject(optsJson);
            acceptAll = o.optBoolean("acceptAllDevices", false);
            JSONArray fs = o.optJSONArray("filters");
            if (fs != null) for (int i = 0; i < fs.length(); i++) {
                JSONObject f = fs.getJSONObject(i);
                prefixes.add(f.isNull("namePrefix") ? null : f.optString("namePrefix", null));
                names.add(f.isNull("name") ? null : f.optString("name", null));
                List<String> sv = new ArrayList<>();
                JSONArray a = f.optJSONArray("services");
                if (a != null) for (int k = 0; k < a.length(); k++) sv.add(a.getString(k).toLowerCase(Locale.ROOT));
                services.add(sv);
            }
        } catch (Exception ignored) { }
        final boolean[] all = { acceptAll || prefixes.isEmpty() };
        final List<Found> seen = new ArrayList<>();                         // vse najdene (za »Pokaži vse«)

        final List<Found> found = new ArrayList<>();
        final ArrayAdapter<String> list = new ArrayAdapter<>(act, android.R.layout.select_dialog_item, new ArrayList<>());
        final boolean[] done = {false};
        final AlertDialog[] dh = { null };
        final AddFn add = (f) -> {
            for (Found x : found) if (x.id.equals(f.id)) return;
            found.add(f);
            list.add((f.name != null && !f.name.isEmpty() ? f.name : act.t("(brez imena)", "(no name)")) + "   " + f.id);
            if (found.size() == 1 && dh[0] != null) {                     // daljinec: fokus takoj na seznam
                final android.widget.ListView lv = dh[0].getListView();
                lv.post(() -> { lv.requestFocus(); lv.setSelection(0); });
            }
        };

        final ScanCallback cb = new ScanCallback() {
            @Override
            public void onScanResult(int type, final ScanResult r) {
                final BluetoothDevice d = r.getDevice();
                ScanRecord rec = r.getScanRecord();
                String n = rec != null && rec.getDeviceName() != null ? rec.getDeviceName() : null;
                if (n == null) { try { n = d.getName(); } catch (Exception ignored) { } }
                final List<String> uuids = new ArrayList<>();
                if (rec != null && rec.getServiceUuids() != null)
                    for (ParcelUuid p : rec.getServiceUuids()) uuids.add(p.getUuid().toString().toLowerCase(Locale.ROOT));
                final boolean ok = prefixes.isEmpty() || matches(false, prefixes, names, services, n, uuids);
                final String name = n;
                ui.post(() -> {
                    if (done[0]) return;
                    Found nf = null;
                    for (Found f : seen) if (f.id.equals(d.getAddress())) nf = f;
                    if (nf == null) { nf = new Found(d.getAddress(), name); seen.add(nf); }
                    else if (nf.name == null && name != null) nf.name = name;
                    nf.ok = nf.ok || ok;
                    if (nf.ok || (all[0] && nf.name != null)) add.run(nf);
                });
            }

            @Override
            public void onScanFailed(int code) {
                ui.post(() -> { if (!done[0]) list.add(act.t("Iskanje ni uspelo (koda ", "Scan failed (code ") + code + ")"); });
            }
        };

        final AlertDialog dlg = new AlertDialog.Builder(act)
                .setTitle(act.t("Iščem naprave …", "Searching for devices …"))
                .setAdapter(list, null)
                .setNegativeButton(act.t("Prekliči", "Cancel"), null)
                .setNeutralButton(act.t("Pokaži vse", "Show all"), null)
                .create();
        dh[0] = dlg;
        final Runnable stop = () -> { try { scanner.stopScan(cb); } catch (Exception ignored) { } };
        dlg.setOnShowListener(x -> {
            final android.widget.Button nb = dlg.getButton(AlertDialog.BUTTON_NEUTRAL);
            if (all[0]) nb.setVisibility(android.view.View.GONE);
            nb.setOnClickListener(v -> {                                    // ne zapre okna: doda še ostale naprave z imenom
                all[0] = true; nb.setVisibility(android.view.View.GONE);
                for (Found f : seen) if (f.name != null) add.run(f);
                dlg.setTitle(act.t("Vse naprave v bližini", "All nearby devices"));
            });
            dlg.getListView().setOnItemClickListener((p, v, pos, id) -> {
            if (pos >= found.size()) return;
            Found f = found.get(pos);
            done[0] = true; stop.run(); dlg.dismiss();
            remember(f.id, f.name);
            JSONObject o = new JSONObject();
            try { o.put("id", f.id); o.put("name", f.name == null ? "" : f.name); } catch (Exception ignored) { }
            resolve(callId, o);
            });
        });
        dlg.setOnDismissListener(x -> {
            stop.run();
            if (!done[0]) { done[0] = true; reject(callId, "NotFoundError", "User cancelled the requestDevice() chooser."); }
        });
        dlg.show();

        ScanSettings st = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build();
        try { scanner.startScan(null, st, cb); }
        catch (Exception e) { list.add(act.t("Iskanje ni uspelo: ", "Scan failed: ") + e.getMessage()); }

        ui.postDelayed(() -> {                                             // nič najdenega: namig
            if (done[0] || !found.isEmpty()) return;
            String t = act.t("Ne najdem naprave. Je vklopljena in ni povezana z drugo aplikacijo? Poskusi »Pokaži vse«.", "No device found. Is it on and not connected to another app? Try Show all.");
            if (Build.VERSION.SDK_INT < 31 && !locationOn()) t = act.t("Ne najdem naprave: na tej različici Androida mora biti vklopljena lokacija.", "No device found: this Android version needs location turned on.");
            dlg.setTitle(t);
        }, 10000);
        ui.postDelayed(() -> { if (!done[0]) stop.run(); }, 60000);         // iskanje ne teče v nedogled
    }

    interface AddFn { void run(Found f); }

    boolean locationOn() {
        try {
            LocationManager lm = (LocationManager) act.getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return true;
            if (Build.VERSION.SDK_INT >= 28) return lm.isLocationEnabled();
            return lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
        } catch (Exception e) { return true; }
    }

    static boolean matches(boolean all, List<String> prefixes, List<String> names, List<List<String>> services, String name, List<String> uuids) {
        if (all) return true;
        for (int i = 0; i < prefixes.size(); i++) {
            String pre = prefixes.get(i), nm = names.get(i);
            List<String> sv = services.get(i);
            boolean ok = true;
            if (pre != null && (name == null || !name.startsWith(pre))) ok = false;
            if (nm != null && (name == null || !name.equals(nm))) ok = false;
            for (String s : sv) if (!uuids.contains(s)) ok = false;
            if (ok) return true;
        }
        return false;
    }

    void remember(String id, String name) {
        try {
            JSONObject o = new JSONObject(prefs.getString("devices", "{}"));
            o.put(id, name == null ? "" : name);
            prefs.edit().putString("devices", o.toString()).apply();
        } catch (Exception ignored) { }
    }

    /** Prej izbrane naprave (kot navigator.bluetooth.getDevices v Chromu). */
    @JavascriptInterface
    public String getDevices() {
        JSONArray a = new JSONArray();
        try {
            JSONObject o = new JSONObject(prefs.getString("devices", "{}"));
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String id = it.next();
                JSONObject d = new JSONObject();
                d.put("id", id); d.put("name", o.optString(id, ""));
                a.put(d);
            }
        } catch (Exception ignored) { }
        return a.toString();
    }

    // ------------------------------------------------------------------ povezava
    @JavascriptInterface
    public void connect(final String callId, final String id) {
        ui.post(() -> withPerms(() -> doConnect(callId, id),
                () -> reject(callId, "NotAllowedError", act.t("Dovoljenje za Bluetooth ni bilo odobreno", "Bluetooth permission was not granted"))));
    }

    void doConnect(final String callId, final String id) {
        if (adapter == null || !adapter.isEnabled()) { reject(callId, "NetworkError", act.t("Bluetooth je izklopljen", "Bluetooth is off")); return; }
        Conn old = conns.get(id);
        if (old != null) closeConn(old, false);
        final Conn c = new Conn(id);
        conns.put(id, c);
        c.connectCall = callId;
        BluetoothDevice d;
        try { d = adapter.getRemoteDevice(id); }
        catch (Exception e) { c.connectCall = null; reject(callId, "NotFoundError", "Neveljavna naprava"); return; }
        c.dev = d;
        open(c);
        ui.postDelayed(() -> {                                              // naprava se ne odzove (z vsemi ponovitvami)
            if (c.connectCall != null && conns.get(id) == c) {
                String cid = c.connectCall; c.connectCall = null;
                closeConn(c, false);
                reject(cid, "NetworkError", act.t("Povezava z napravo ni uspela (ni odziva)", "Could not connect to the device (no response)"));
            }
        }, 40000);
    }

    void open(Conn c) {
        BluetoothDevice d = c.dev;
        c.gatt = Build.VERSION.SDK_INT >= 23 ? d.connectGatt(act, false, callback(c), BluetoothDevice.TRANSPORT_LE) : d.connectGatt(act, false, callback(c));
    }

    /** Koda 133 (GATT_ERROR) ipd. je na Androidu pogosto prehodna: zapri, počakaj, poskusi znova (največ dvakrat). */
    boolean retry(final Conn c, int status) {
        if (c.connectCall == null || c.tries >= 2 || conns.get(c.id) != c) return false;
        if (status != 133 && status != 8 && status != 62 && status != 147 && status != 257) return false;
        c.tries++;
        try { if (c.gatt != null) { c.gatt.disconnect(); c.gatt.close(); } } catch (Exception ignored) { }
        c.gatt = null;
        long wait = 1000L * c.tries;                                   // brez samodejne seznanitve: okno za seznanitev ugrabi daljinec
        ui.postDelayed(() -> { if (c.connectCall != null && conns.get(c.id) == c && c.gatt == null) open(c); }, wait);
        return true;
    }

    BluetoothGattCallback callback(final Conn c) {
        return new BluetoothGattCallback() {
            @Override
            public void onConnectionStateChange(final BluetoothGatt g, final int status, final int state) {
                ui.post(() -> {
                    if (c.gatt != g) return;
                    if (state == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                        if (!g.discoverServices() && c.connectCall != null) {
                            String cid = c.connectCall; c.connectCall = null;
                            closeConn(c, false);
                            reject(cid, "NetworkError", "Iskanje storitev ni uspelo");
                        }
                    } else if (state == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                        if (!c.connected && retry(c, status)) return;
                        String cid = c.connectCall; c.connectCall = null;
                        boolean was = c.connected;
                        closeConn(c, false);
                        if (cid != null) reject(cid, "NetworkError", act.t("Povezava ni uspela (koda ", "Connection failed (code ") + status + ")" + (status == 133 ? act.t(". Naprava je morda povezana z drugo napravo (ura, telefon) ali je preveč hkratnih povezav Bluetooth.", ". The device may be connected elsewhere (watch, phone) or there are too many Bluetooth connections.") : ""));
                        else if (was) js("window.__ble&&window.__ble._disc(" + JSONObject.quote(c.id) + ")");
                    }
                });
            }

            @Override
            public void onServicesDiscovered(final BluetoothGatt g, final int status) {
                ui.post(() -> {
                    if (c.gatt != g || c.connectCall == null) return;
                    String cid = c.connectCall; c.connectCall = null;
                    if (status == BluetoothGatt.GATT_SUCCESS) { c.connected = true; resolve(cid, null); }
                    else { closeConn(c, false); reject(cid, "NetworkError", "Storitev ni najdena (koda " + status + ")"); }
                });
            }

            @Override
            @SuppressWarnings("deprecation")
            public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) {
                byte[] v = ch.getValue();
                if (v == null) return;
                final String h = hex(v.clone());                                    // kopija takoj: naslednje obvestilo jo prepiše
                final String u = ch.getUuid().toString().toLowerCase(Locale.ROOT);
                js("window.__ble&&window.__ble._notify(" + JSONObject.quote(c.id) + "," + JSONObject.quote(u) + "," + JSONObject.quote(h) + ")");
            }

            @Override
            public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic ch, final int status) {
                ui.post(() -> finishOp(c, status == BluetoothGatt.GATT_SUCCESS, "Pisanje ni uspelo (koda " + status + ")"));
            }

            @Override
            public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, final int status) {
                ui.post(() -> finishOp(c, status == BluetoothGatt.GATT_SUCCESS, "Vklop obvestil ni uspel (koda " + status + ")"));
            }
        };
    }

    void closeConn(Conn c, boolean notify) {
        c.connected = false;
        ui.removeCallbacks(c.opTimeout);
        if (c.cur != null) { reject(c.cur.callId, "NetworkError", "Povezava prekinjena"); c.cur = null; }
        while (!c.q.isEmpty()) reject(c.q.poll().callId, "NetworkError", "Povezava prekinjena");
        if (c.gatt != null) {
            try { c.gatt.disconnect(); } catch (Exception ignored) { }
            try { c.gatt.close(); } catch (Exception ignored) { }
            c.gatt = null;
        }
        if (notify) js("window.__ble&&window.__ble._disc(" + JSONObject.quote(c.id) + ")");
    }

    @JavascriptInterface
    public void disconnect(final String id) {
        ui.post(() -> {
            Conn c = conns.remove(id);
            if (c != null) {
                boolean was = c.connected;
                c.connectCall = null;
                closeConn(c, was);
            }
        });
    }

    // ------------------------------------------------------------------ storitve, karakteristike
    BluetoothGattCharacteristic find(String id, String svc, String ch) {
        Conn c = conns.get(id);
        if (c == null || c.gatt == null) return null;
        try {
            BluetoothGattService s = c.gatt.getService(UUID.fromString(svc));
            return s == null ? null : s.getCharacteristic(UUID.fromString(ch));
        } catch (Exception e) { return null; }
    }

    @JavascriptInterface
    public boolean hasService(String id, String svc) {
        Conn c = conns.get(id);
        if (c == null || c.gatt == null) return false;
        try { return c.gatt.getService(UUID.fromString(svc)) != null; } catch (Exception e) { return false; }
    }

    /** Lastnosti karakteristike (bitna maska Androida) ali -1, če je ni. */
    @JavascriptInterface
    public int charProps(String id, String svc, String ch) {
        BluetoothGattCharacteristic c = find(id, svc, ch);
        return c == null ? -1 : c.getProperties();
    }

    // ------------------------------------------------------------------ vrsta operacij (Bluetooth zmore eno naenkrat)
    void enqueue(Conn c, Op op) { c.q.add(op); next(c); }

    void next(Conn c) {
        if (c.cur != null || c.q.isEmpty()) return;
        Op op = c.q.poll();
        c.cur = op;
        boolean started;
        try { started = c.gatt != null && op.starter.start(); } catch (Exception e) { started = false; }
        if (!started) { c.cur = null; reject(op.callId, "NetworkError", "Ukaza ni bilo mogoče poslati"); next(c); return; }
        ui.postDelayed(c.opTimeout, 3000);
    }

    void finishOp(Conn c, boolean ok, String err) {
        ui.removeCallbacks(c.opTimeout);
        Op op = c.cur;
        c.cur = null;
        if (op != null) { if (ok) resolve(op.callId, null); else reject(op.callId, "NetworkError", err); }
        next(c);
    }

    @JavascriptInterface
    public void startNotify(final String callId, final String id, final String svc, final String ch) {
        ui.post(() -> {
            final Conn c = conns.get(id);
            final BluetoothGattCharacteristic k = find(id, svc, ch);
            if (c == null || k == null) { reject(callId, "NotFoundError", "Karakteristika ni najdena"); return; }
            if (!c.gatt.setCharacteristicNotification(k, true)) { reject(callId, "NetworkError", "Obvestil ni mogoče vklopiti"); return; }
            final BluetoothGattDescriptor d = k.getDescriptor(CCCD);
            if (d == null) { resolve(callId, null); return; }
            final byte[] val = (k.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
                    ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE : BluetoothGattDescriptor.ENABLE_INDICATION_VALUE;
            enqueue(c, new Op(callId, () -> writeDescriptor(c.gatt, d, val)));
        });
    }

    @SuppressWarnings("deprecation")
    static boolean writeDescriptor(BluetoothGatt g, BluetoothGattDescriptor d, byte[] val) {
        if (Build.VERSION.SDK_INT >= 33) return g.writeDescriptor(d, val) == BluetoothStatusCodes.SUCCESS;
        d.setValue(val);
        return g.writeDescriptor(d);
    }

    @JavascriptInterface
    public void write(final String callId, final String id, final String svc, final String ch, final String hexData, final boolean withResponse) {
        ui.post(() -> {
            final Conn c = conns.get(id);
            final BluetoothGattCharacteristic k = find(id, svc, ch);
            if (c == null || k == null) { reject(callId, "NetworkError", act.t("Ni povezave s stezo", "Not connected to the device")); return; }
            final byte[] data = unhex(hexData);
            int p = k.getProperties();
            final int type = (withResponse && (p & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) || (p & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) == 0
                    ? BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT : BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;
            enqueue(c, new Op(callId, () -> writeChar(c.gatt, k, data, type)));
        });
    }

    @SuppressWarnings("deprecation")
    static boolean writeChar(BluetoothGatt g, BluetoothGattCharacteristic k, byte[] data, int type) {
        if (Build.VERSION.SDK_INT >= 33) return g.writeCharacteristic(k, data, type) == BluetoothStatusCodes.SUCCESS;
        k.setWriteType(type);
        k.setValue(data);
        return g.writeCharacteristic(k);
    }

    void shutdown() {
        for (Conn c : new ArrayList<>(conns.values())) closeConn(c, false);
        conns.clear();
    }

    static boolean hasPermission(Context ctx, String p) {
        return Build.VERSION.SDK_INT < 23 || ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }
}
