package si.domyostrail.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.UiModeManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.database.Cursor;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONObject;

/**
 * Trakorama (prej Domyos Trail) za Android TV: stran (trakorama.html) teče v vgrajenem brskalniku (WebView).
 * Stran se naloži z varnega naslova https://appassets.androidplatform.net/, zato delujejo shranjevanje
 * in ploščice OpenStreetMap. Bluetooth (WebView ga nima) in govor priskrbi aplikacija sama.
 */
public class MainActivity extends Activity implements NativePlayer.Host {
    static final String HOST = "appassets.androidplatform.net";
    static final String ORIGIN = "https://" + HOST;
    static final int REQ_FILE = 11, REQ_MEDIA = 12, REQ_SAVE_AS = 13, REQ_PERM_BLE = 21, REQ_PERM_FILES = 22;

    WebView web;
    BleBridge ble;
    TtsBridge tts;
    MediaServer media;
    NativePlayer player;                                                  // video neposredno na zaslon (pod stranjo)
    FrameLayout root;
    SurfaceView videoView;
    int videoW, videoH;
    ValueCallback<Uri[]> fileCb;
    boolean fileVideo;
    boolean pickingHtml;                                                  // izbira nove različice strani (HTML)
    volatile boolean en = true;                                                    // jezik sporočil aplikacije
    String mediaCall;                                                     // izbira videa za stran (zapomni si ga)
    byte[] saveAsData;                                                    // podatki za »Shrani kot …«

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);   // zaslon med tekom ne ugasne
        hideSystemUi();

        WebView.setWebContentsDebuggingEnabled(true);
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> { if (r - l != or - ol || b - t != ob - ot) root.post(this::fitVideo); });
        setContentView(root);
        web.requestFocus();

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);   // video z lokalnega strežnika (http://127.0.0.1)
        media = new MediaServer(this);
        try { media.start(); } catch (Exception e) { media = null; }

        ble = new BleBridge(this, web);
        tts = new TtsBridge(this);
        web.addJavascriptInterface(ble, "AndroidBle");
        web.addJavascriptInterface(tts, "AndroidTts");
        web.addJavascriptInterface(new AppBridge(), "AndroidApp");
        player = new NativePlayer(this, this);
        web.addJavascriptInterface(player, "AndroidPlayer");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (HOST.equals(u.getHost()) && "/__media".equals(u.getPath())) return serveMedia(req);
                return serve(u);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (HOST.equals(u.getHost())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                return chooseFile(cb, p);
            }

            @Override
            public Bitmap getDefaultVideoPoster() {                       // brez sivega znaka »predvajaj« pred začetkom videa
                return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
            }
        });

        dropOldHtml();                                                    // pred nalaganjem, sicer se po posodobitvi še enkrat odpre stara stran
        if (state != null) web.restoreState(state);
        else web.loadUrl(ORIGIN + "/index.html");
    }

    // ------------------------------------------------------------------ vgrajen predvajalnik: slika pod prosojno stranjo
    @Override
    public void showVideo(int w, int h) {
        runOnUiThread(() -> {
            videoW = w; videoH = h;
            if (videoView == null) {
                videoView = new SurfaceView(this);
                videoView.setFocusable(false);
                videoView.getHolder().addCallback(player);
                root.addView(videoView, 0, new FrameLayout.LayoutParams(1, 1, Gravity.CENTER));
            }
            fitVideo();
            web.setBackgroundColor(Color.TRANSPARENT);
        });
    }

    @Override
    public void hideVideo() {
        runOnUiThread(() -> {
            if (videoView != null) { root.removeView(videoView); videoView = null; }
            web.setBackgroundColor(Color.BLACK);
        });
    }

    /** Cela slika na sredini, brez obrezovanja. */
    void fitVideo() {
        int W = root.getWidth(), H = root.getHeight();
        if (videoView == null || W <= 0 || H <= 0 || videoW <= 0 || videoH <= 0) return;
        double k = Math.min((double) W / videoW, (double) H / videoH);
        videoView.setLayoutParams(new FrameLayout.LayoutParams((int) Math.round(videoW * k), (int) Math.round(videoH * k), Gravity.CENTER));
    }

    boolean isTv() {
        UiModeManager m = (UiModeManager) getSystemService(Context.UI_MODE_SERVICE);
        return m != null && m.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;
    }

    /** Datoteke strani iz assets/www; v index.html vstavimo most za Bluetooth in govor. */
    WebResourceResponse serve(Uri u) {
        if (!HOST.equals(u.getHost())) return null;                      // vse ostalo (npr. ploščice zemljevida) gre na splet
        String path = u.getPath();
        if (path == null || path.isEmpty() || path.equals("/")) path = "/index.html";
        try {
            File custom = customHtml();
            InputStream in = path.equals("/index.html") && custom.exists()
                    ? new java.io.FileInputStream(custom) : getAssets().open("www" + path);
            String mime = mimeOf(path);
            if (path.equals("/index.html")) {
                String html = new String(readAll(in), StandardCharsets.UTF_8);
                int i = html.toLowerCase(Locale.ROOT).indexOf("<head>");
                String tag = "<script src=\"/android-bridge.js\"></script>";
                html = i >= 0 ? html.substring(0, i + 6) + tag + html.substring(i + 6) : tag + html;
                in = new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8));
            }
            WebResourceResponse r = new WebResourceResponse(mime, "utf-8", in);
            Map<String, String> h = new HashMap<>();
            h.put("Cache-Control", "no-cache");
            r.setResponseHeaders(h);
            return r;
        } catch (IOException e) {
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", new HashMap<>(), new ByteArrayInputStream(new byte[0]));
        }
    }

    // ------------------------------------------------------------------ video: neposredno z ključa ali mape (brez kopiranja), po delih (Range)
    /** Tok, ki se ustavi po n bajtih (šteto od začetka datoteke, tudi preskočene). */
    static class Limited extends FilterInputStream {
        long left;
        Limited(InputStream in, long n) { super(in); left = n; }
        @Override public long skip(long n) throws IOException { long k = super.skip(Math.min(n, Math.max(left, 0))); if (k > 0) left -= k; return k; }
        @Override public int available() throws IOException { return (int) Math.min(super.available(), Math.max(left, 0)); }
        @Override public int read() throws IOException { if (left <= 0) return -1; int b = super.read(); if (b >= 0) left--; return b; }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (left <= 0) return -1;
            int n = super.read(b, off, (int) Math.min(len, left));
            if (n > 0) left -= n;
            return n;
        }
    }

    WebResourceResponse serveMedia(WebResourceRequest req) {
        Map<String, String> h = new HashMap<>();
        try {
            Uri u = Uri.parse(req.getUrl().getQueryParameter("u"));
            FileInputStream fis;
            long size;
            if ("file".equals(u.getScheme())) {
                File f = new File(u.getPath());
                size = f.length();
                fis = new FileInputStream(f);
            } else {
                ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(u, "r");
                if (pfd == null) throw new IOException("no file");
                size = pfd.getStatSize();
                fis = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
            }
            String mime = mediaMime(u);
            h.put("Accept-Ranges", "bytes");
            h.put("Cache-Control", "no-store");
            Map<String, String> rq = req.getRequestHeaders();
            String range = rq == null ? null : (rq.containsKey("Range") ? rq.get("Range") : rq.get("range"));
            if (range != null && range.startsWith("bytes=") && size > 0) {
                String[] p = range.substring(6).split(",")[0].trim().split("-", -1);
                long start, end = size - 1;
                if (p[0].isEmpty()) { start = Math.max(0, size - Long.parseLong(p[1])); }
                else { start = Long.parseLong(p[0]); if (p.length > 1 && !p[1].isEmpty()) end = Math.min(end, Long.parseLong(p[1])); }
                if (start >= size || start > end) {
                    fis.close();
                    h.put("Content-Range", "bytes */" + size);
                    return new WebResourceResponse(mime, null, 416, "Range Not Satisfiable", h, new ByteArrayInputStream(new byte[0]));
                }
                // Pozor: WebView sam preskoči začetek obsega (start) v vrnjenem toku, zato tok vrnemo od začetka datoteke
                // in ga le omejimo na konec obsega. Če bi ga tudi mi premaknili na start, bi bil začetek preskočen dvakrat.
                long len = end - start + 1;
                h.put("Content-Range", "bytes " + start + "-" + end + "/" + size);
                h.put("Content-Length", String.valueOf(len));
                return new WebResourceResponse(mime, null, 206, "Partial Content", h, new Limited(fis, end + 1));
            }
            if (size > 0) h.put("Content-Length", String.valueOf(size));
            return new WebResourceResponse(mime, null, 200, "OK", h, fis);
        } catch (Exception e) {
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", h, new ByteArrayInputStream(new byte[0]));
        }
    }

    String mediaMime(Uri u) {
        String t = null;
        try { if (!"file".equals(u.getScheme())) t = getContentResolver().getType(u); } catch (Exception ignored) { }
        if (t != null && t.startsWith("video/")) return t;
        String n = String.valueOf(u.getLastPathSegment()).toLowerCase(Locale.ROOT);
        if (n.endsWith(".webm")) return "video/webm";
        if (n.endsWith(".mkv")) return "video/x-matroska";
        if (n.endsWith(".mov")) return "video/quicktime";
        return "video/mp4";
    }

    void pickMedia(String callId) {
        if (mediaCall != null) resolveMedia(null, null, 0, false);
        if (fileCb != null) { fileCb.onReceiveValue(null); fileCb = null; }
        mediaCall = callId;
        pickingHtml = false;
        fileVideo = true;
        if (isTv()) { browseFiles(); return; }                               // na TV vgrajen izbirnik: sistemskega (Datoteke) ni mogoče upravljati z daljincem
        if (!systemMediaPicker()) browseFiles();                              // vgrajen izbirnik: pot do datoteke ostane veljavna
    }

    /** Izbira videa prek sistema ali druge aplikacije; false, če na napravi ni nobene. */
    boolean systemMediaPicker() {
        Intent o = new Intent(Intent.ACTION_OPEN_DOCUMENT);                 // trajno dovoljenje: video se naloži tudi po ponovnem zagonu
        o.addCategory(Intent.CATEGORY_OPENABLE);
        o.setType("*/*");                                                    // tudi .lrf (DJI), ki ga sistem ne pozna kot video
        o.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"video/*", "application/octet-stream"});
        if (!isTv() && o.resolveActivity(getPackageManager()) != null) {     // na TV raje GET_CONTENT: ponudi tudi druge aplikacije (npr. File Manager+)
            try { startActivityForResult(o, REQ_MEDIA); return true; } catch (ActivityNotFoundException ignored) { }
        }
        Intent g = new Intent(Intent.ACTION_GET_CONTENT);
        g.addCategory(Intent.CATEGORY_OPENABLE);
        g.setType("video/*");
        if (g.resolveActivity(getPackageManager()) != null) {
            try { startActivityForResult(Intent.createChooser(g, t("Izberi video", "Choose video")), REQ_MEDIA); return true; } catch (ActivityNotFoundException ignored) { }
        }
        return false;
    }

    void mediaChosen(Uri u) {
        if (u == null) { resolveMedia(null, null, 0, false); return; }
        boolean persist = false;
        try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); persist = true; } catch (Exception ignored) { }
        String name = null;
        long size = 0;
        try (Cursor c = getContentResolver().query(u, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME), si = c.getColumnIndex(OpenableColumns.SIZE);
                if (ni >= 0) name = c.getString(ni);
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si);
            }
        } catch (Exception ignored) { }
        if (name == null) name = u.getLastPathSegment();
        resolveMedia(u.toString(), name, size, persist);
    }

    void resolveMedia(String uri, String name, long size, boolean persist) {
        String id = mediaCall;
        mediaCall = null;
        if (id == null) return;
        String data = "null";
        if (uri != null) {
            JSONObject o = new JSONObject();
            try { o.put("uri", uri); o.put("name", name == null ? "video" : name); o.put("size", size); o.put("persist", persist); } catch (Exception ignored) { }
            data = o.toString();
        }
        final String js = "window.__app&&window.__app._res(" + JSONObject.quote(id) + ",true," + data + ")";
        runOnUiThread(() -> web.evaluateJavascript(js, null));
    }

    boolean mediaOk(String us) {
        try {
            Uri u = Uri.parse(us);
            if ("file".equals(u.getScheme())) { File f = new File(u.getPath()); return f.isFile() && f.canRead(); }
            ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(u, "r");
            if (pfd == null) return false;
            pfd.close();
            return true;
        } catch (Exception e) { return false; }
    }

    // ------------------------------------------------------------------ izvoz: Prenosi, Deli, Shrani kot (npr. na USB ključek)
    static String safeName(String n) {
        String s = n == null ? "" : n.replaceAll("[^A-Za-z0-9._-]", "_");
        if (s.isEmpty() || s.startsWith(".")) s = "trakorama" + s;
        return s;
    }

    /** Shrani v Prenosi/Trakorama in ponudi Deli ali Shrani kot. Vrne opis mesta ali null. */
    String saveToDownloads(String name, String mime, byte[] data) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                android.content.ContentValues cv = new android.content.ContentValues();
                cv.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name);
                cv.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime);
                cv.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Trakorama");
                Uri u = getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (u == null) return null;
                try (java.io.OutputStream o = getContentResolver().openOutputStream(u)) { if (o == null) return null; o.write(data); }
                return "Download/Trakorama/" + name;
            }
            File d = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (d == null) return null;
            d.mkdirs();
            File f = new File(d, name);
            try (FileOutputStream o = new FileOutputStream(f)) { o.write(data); }
            return f.getAbsolutePath();
        } catch (Exception e) { return null; }
    }

    void saveFile(String name, String mime, String text) {
        final String n = safeName(name);
        final byte[] data = text.getBytes(StandardCharsets.UTF_8);
        String where = saveToDownloads(n, mime, data);
        try (FileOutputStream o = new FileOutputStream(new File(ShareProvider.dir(this), n))) { o.write(data); }
        catch (Exception ignored) { }
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(where != null ? t("Shranjeno", "Saved") : t("Datoteka je pripravljena", "File ready"))
                .setMessage(where != null ? where : n)
                .setPositiveButton(t("Deli …", "Share …"), (d, w) -> share(n, mime))
                .setNeutralButton(t("Shrani kot …", "Save as …"), (d, w) -> saveAs(n, mime, data))
                .setNegativeButton(t("V redu", "OK"), null);
        b.show();
    }

    void share(String name, String mime) {
        Uri u = Uri.parse("content://" + ShareProvider.AUTHORITY + "/" + Uri.encode(name));
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType(mime.endsWith("json") ? "application/json" : "application/octet-stream");   // več aplikacij (Strava, Garmin) sprejme splošen tip
        i.putExtra(Intent.EXTRA_STREAM, u);
        i.putExtra(Intent.EXTRA_SUBJECT, name);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(Intent.createChooser(i, t("Deli z …", "Share with …"))); }
        catch (Exception e) { toast(t("Ni aplikacije za deljenje.", "No app to share with.")); }
    }

    void saveAs(String name, String mime, byte[] data) {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(mime);
        i.putExtra(Intent.EXTRA_TITLE, name);
        if (i.resolveActivity(getPackageManager()) == null) { toast(t("Na tej napravi ni izbirnika za shranjevanje; datoteka je v mapi Prenosi.", "No save dialog on this device; the file is in Downloads.")); return; }
        saveAsData = data;
        try { startActivityForResult(i, REQ_SAVE_AS); } catch (Exception e) { saveAsData = null; }
    }

    // ------------------------------------------------------------------ naložena različica strani (HTML z USB ključka ali iz mape)
    File customHtml() { return new File(getFilesDir(), "page.html"); }

    int versionCode() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode; } catch (Exception e) { return 0; }
    }

    /** Ob novi različici aplikacije (APK) ima prednost vgrajena stran, ker je verjetno novejša. */
    void dropOldHtml() {
        android.content.SharedPreferences sp = getSharedPreferences("page", MODE_PRIVATE);
        if (customHtml().exists() && sp.getInt("apk", 0) != versionCode()) {
            customHtml().delete();
            sp.edit().clear().apply();
        }
    }

    String t(String sl, String enText) { return en ? enText : sl; }

    void toast(String msg) { runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show()); }

    void pickHtml() {
        if (fileCb != null) { fileCb.onReceiveValue(null); fileCb = null; }
        pickingHtml = true;
        fileVideo = false;
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        if (i.resolveActivity(getPackageManager()) != null) {
            try { startActivityForResult(Intent.createChooser(i, t("Izberi trakorama.html", "Choose trakorama.html")), REQ_FILE); return; }
            catch (ActivityNotFoundException ignored) { }
        }
        browseFiles();
    }

    void loadHtmlFrom(Uri u) {
        pickingHtml = false;
        if (u == null) return;
        try {
            InputStream in = "file".equals(u.getScheme()) ? new java.io.FileInputStream(new File(u.getPath())) : getContentResolver().openInputStream(u);
            byte[] b = readAll(in);
            String html = new String(b, StandardCharsets.UTF_8);
            String low = html.toLowerCase(Locale.ROOT);
            if (b.length > 8 * 1024 * 1024 || !low.contains("<html") || !low.contains("domyoslink")) {
                toast(t("To ni datoteka Trakorama (trakorama.html).", "This is not a Trakorama file (trakorama.html)."));
                return;
            }
            FileOutputStream o = new FileOutputStream(customHtml());
            o.write(b);
            o.close();
            String name = u.getLastPathSegment();
            if (name != null && name.contains("/")) name = name.substring(name.lastIndexOf('/') + 1);
            getSharedPreferences("page", MODE_PRIVATE).edit()
                    .putInt("apk", versionCode()).putString("name", name == null ? "trakorama.html" : name)
                    .putLong("time", System.currentTimeMillis()).apply();
            toast(t("Nova različica strani je naložena.", "The new page version is loaded."));
            web.clearCache(false);
            web.loadUrl(ORIGIN + "/index.html");
        } catch (Exception e) {
            toast(t("Datoteke ni mogoče prebrati: ", "Cannot read the file: ") + e.getMessage());
        }
    }

    void resetHtml() {
        customHtml().delete();
        getSharedPreferences("page", MODE_PRIVATE).edit().clear().apply();
        toast(t("Vrnjena je vgrajena različica strani.", "The built-in page version is restored."));
        web.clearCache(false);
        web.loadUrl(ORIGIN + "/index.html");
    }

    static String mimeOf(String p) {
        p = p.toLowerCase(Locale.ROOT);
        if (p.endsWith(".html")) return "text/html";
        if (p.endsWith(".js")) return "text/javascript";
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".json")) return "application/json";
        return "application/octet-stream";
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        int n;
        while ((n = in.read(b)) > 0) o.write(b, 0, n);
        in.close();
        return o.toByteArray();
    }

    // ------------------------------------------------------------------ izbira datotek
    boolean chooseFile(ValueCallback<Uri[]> cb, WebChromeClient.FileChooserParams p) {
        if (fileCb != null) fileCb.onReceiveValue(null);
        fileCb = cb;
        fileVideo = false;
        pickingHtml = false;
        if (mediaCall != null) resolveMedia(null, null, 0, false);
        String[] acc = p.getAcceptTypes();
        if (acc != null) for (String a : acc) if (a != null && a.contains("video")) fileVideo = true;

        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(fileVideo ? "video/*" : "*/*");
        if (i.resolveActivity(getPackageManager()) != null) {
            try {
                startActivityForResult(Intent.createChooser(i, fileVideo ? t("Izberi video", "Choose video") : t("Izberi GPX", "Choose GPX")), REQ_FILE);
                return true;
            } catch (ActivityNotFoundException ignored) { }
        }
        browseFiles();                                                       // na TV pogosto ni sistemskega izbirnika
        return true;
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_MEDIA) { mediaChosen(res == RESULT_OK && data != null ? data.getData() : null); return; }
        if (req == REQ_SAVE_AS) {
            byte[] b = saveAsData; saveAsData = null;
            if (res == RESULT_OK && data != null && data.getData() != null && b != null) {
                try (java.io.OutputStream o = getContentResolver().openOutputStream(data.getData())) { if (o != null) o.write(b); toast(t("Shranjeno.", "Saved.")); }
                catch (Exception e) { toast(t("Shranjevanje ni uspelo: ", "Saving failed: ") + e.getMessage()); }
            }
            return;
        }
        if (req != REQ_FILE) return;
        if (pickingHtml) { loadHtmlFrom(res == RESULT_OK && data != null ? data.getData() : null); return; }
        if (fileCb == null) return;
        Uri[] r = (res == RESULT_OK && data != null && data.getData() != null) ? new Uri[]{data.getData()} : null;
        fileCb.onReceiveValue(r);
        fileCb = null;
    }

    String[] filePerms() {
        if (Build.VERSION.SDK_INT >= 33) return new String[]{"android.permission.READ_MEDIA_VIDEO"};
        return new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
    }

    boolean granted(String[] perms) {
        if (Build.VERSION.SDK_INT < 23) return true;
        for (String x : perms) if (checkSelfPermission(x) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    /** Preprost izbirnik datotek (mape na napravi in USB ključkih). */
    void browseFiles() {
        if (!granted(filePerms()) && Build.VERSION.SDK_INT >= 23) {
            requestPermissions(filePerms(), REQ_PERM_FILES);
            return;
        }
        List<File> roots = new ArrayList<>();
        File ext = Environment.getExternalStorageDirectory();
        if (ext != null) roots.add(ext);
        File storage = new File("/storage");
        File[] vols = storage.listFiles();
        if (vols != null) for (File v : vols) {
            String n = v.getName();
            if (!n.equals("self") && !n.equals("emulated") && v.canRead() && !roots.contains(v)) roots.add(v);
        }
        if (Build.VERSION.SDK_INT >= 30) {                                    // USB ključki in diski tudi, kadar mape /storage ni mogoče prebrati
            android.os.storage.StorageManager sm = (android.os.storage.StorageManager) getSystemService(Context.STORAGE_SERVICE);
            if (sm != null) for (android.os.storage.StorageVolume v : sm.getStorageVolumes()) {
                File d = v.getDirectory();
                if (d != null && d.canRead() && !roots.contains(d)) roots.add(d);
            }
        }
        showDir(null, roots);
    }

    void showDir(final File dir, List<File> rootList) {
        final List<File> items = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        if (dir == null) {
            for (File r : rootList) { items.add(r); labels.add("📁 " + r.getAbsolutePath()); }
        } else {
            File parent = dir.getParentFile();
            items.add(parent != null && parent.canRead() ? parent : null);
            labels.add("⬆ ..");
            File[] fs = dir.listFiles();
            if (fs != null) {
                Arrays.sort(fs, (a, b) -> a.isDirectory() != b.isDirectory() ? (a.isDirectory() ? -1 : 1) : a.getName().compareToIgnoreCase(b.getName()));
                for (File f : fs) {
                    if (f.getName().startsWith(".")) continue;
                    if (f.isDirectory()) { items.add(f); labels.add("📁 " + f.getName()); }
                    else if (wanted(f.getName())) { items.add(f); labels.add(f.getName()); }
                }
            }
        }
        final List<File> roots = rootList;
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(dir == null ? (mediaCall != null ? t("Izberi video", "Choose video") : pickingHtml ? t("Izberi trakorama.html", "Choose trakorama.html") : fileVideo ? t("Izberi video", "Choose video") : t("Izberi GPX", "Choose GPX")) : dir.getAbsolutePath())
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    File f = items.get(which);
                    if (f == null) showDir(null, roots);
                    else if (f.isDirectory()) showDir(f, roots);
                    else if (pickingHtml) loadHtmlFrom(Uri.fromFile(f));
                    else if (mediaCall != null) resolveMedia(Uri.fromFile(f).toString(), f.getName(), f.length(), true);
                    else if (fileCb != null) { fileCb.onReceiveValue(new Uri[]{Uri.fromFile(f)}); fileCb = null; }
                })
                .setNegativeButton(t("Prekliči", "Cancel"), (d, w) -> cancelFile())
                .setOnCancelListener(d -> cancelFile());
        if (mediaCall != null && isTv()) b.setNeutralButton(t("Druga aplikacija …", "Other app …"), (d, w) -> { if (!systemMediaPicker()) { toast(t("Ni druge aplikacije za izbiro datotek.", "No other app to choose files with.")); browseFiles(); } });
        b.show();
    }

    boolean wanted(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (pickingHtml) return n.endsWith(".html") || n.endsWith(".htm");
        if (fileVideo) return n.endsWith(".mp4") || n.endsWith(".m4v") || n.endsWith(".mov") || n.endsWith(".webm") || n.endsWith(".mkv") || n.endsWith(".lrf");
        return n.endsWith(".gpx") || n.endsWith(".tcx") || n.endsWith(".kml") || n.endsWith(".xml");
    }

    void cancelFile() {
        pickingHtml = false;
        if (mediaCall != null) resolveMedia(null, null, 0, false);
        if (fileCb != null) { fileCb.onReceiveValue(null); fileCb = null; }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        boolean ok = res.length > 0;
        for (int r : res) if (r != PackageManager.PERMISSION_GRANTED) ok = false;
        if (req == REQ_PERM_BLE) ble.onPermissionResult(ok);
        else if (req == REQ_PERM_FILES) {
            if (ok) browseFiles();
            else {                                                            // brez dovoljenja: video še vedno lahko poda druga aplikacija
                boolean other = mediaCall != null && systemMediaPicker();
                toast(other ? t("Brez dostopa do datotek izberi video z drugo aplikacijo.", "Without file access, choose the video with another app.")
                        : t("Dostop do datotek ni dovoljen. Vklopi ga v nastavitvah naprave: Aplikacije → Trakorama → Dovoljenja.", "File access is not allowed. Turn it on in the device settings: Apps → Trakorama → Permissions."));
                if (!other) cancelFile();
            }
        }
    }

    // ------------------------------------------------------------------ zaslon, tipka Nazaj
    void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    /** Nazaj: stran ima svojo logiko (zgodovina brskalnika); šele ko je ni več, se aplikacija zapre. */
    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (web != null) web.saveState(out);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
        hideSystemUi();
    }

    @Override
    protected void onPause() {
        if (web != null) web.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (ble != null) ble.shutdown();
        if (tts != null) tts.shutdown();
        if (media != null) media.stop();
        if (player != null) player.close();
        if (web != null) web.destroy();
        super.onDestroy();
    }

    class AppBridge {
        @JavascriptInterface
        public void exit() { runOnUiThread(MainActivity.this::finish); }

        @JavascriptInterface
        public void pickHtml(String lang) { en = !"sl".equals(lang); runOnUiThread(MainActivity.this::pickHtml); }

        @JavascriptInterface
        public void resetHtml(String lang) { en = !"sl".equals(lang); runOnUiThread(MainActivity.this::resetHtml); }

        @JavascriptInterface
        public void pickMedia(String callId, String kind, String lang) { en = !"sl".equals(lang); runOnUiThread(() -> MainActivity.this.pickMedia(callId)); }

        @JavascriptInterface
        public boolean mediaOk(String uri) { return MainActivity.this.mediaOk(uri); }

        /** Naslov lokalnega strežnika za video (prazno, če ne teče). */
        @JavascriptInterface
        public String mediaBase() { return media == null ? "" : media.base(); }

        @JavascriptInterface
        public void saveFile(String name, String mime, String text, String lang) {
            en = !"sl".equals(lang);
            runOnUiThread(() -> MainActivity.this.saveFile(name, mime == null ? "application/octet-stream" : mime, text == null ? "" : text));
        }

        @JavascriptInterface
        public String htmlInfo() {
            JSONObject o = new JSONObject();
            try {
                android.content.SharedPreferences sp = getSharedPreferences("page", MODE_PRIVATE);
                boolean custom = customHtml().exists();
                o.put("custom", custom);
                if (custom) { o.put("name", sp.getString("name", "trakorama.html")); o.put("time", sp.getLong("time", 0)); }
            } catch (Exception ignored) { }
            return o.toString();
        }

        @JavascriptInterface
        public String version() {
            try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
            catch (Exception e) { return ""; }
        }
    }
}
