package si.domyostrail.app;

import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Majhen spletni strežnik samo na 127.0.0.1, ki predvajalniku streže video neposredno z ključka ali iz mape
 * (brez kopiranja), z deli datoteke (Range, 206). Dostop zahteva naključen ključ, ki ga pozna le aplikacija.
 * Zakaj: vgrajeni brskalnik (WebView) ima pri prestrezanju zahtev za video v različnih različicah napake
 * (velikost datoteke 0, vedno status 200), pravi HTTP strežnik pa deluje povsod enako.
 */
public class MediaServer implements Runnable {
    private final Context ctx;
    private final String token;
    private ServerSocket ss;
    private volatile boolean running;

    MediaServer(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format(Locale.ROOT, "%02x", x & 0xff));
        token = s.toString();
    }

    void start() throws IOException {
        ss = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        running = true;
        Thread t = new Thread(this, "media-server");
        t.setDaemon(true);
        t.start();
    }

    /** Začetek naslova; dodaš še kodiran uri datoteke. */
    String base() { return ss == null ? "" : "http://127.0.0.1:" + ss.getLocalPort() + "/m?k=" + token + "&u="; }

    void stop() {
        running = false;
        try { if (ss != null) ss.close(); } catch (IOException ignored) { }
    }

    @Override
    public void run() {
        while (running) {
            try {
                final Socket s = ss.accept();
                Thread t = new Thread(() -> handle(s), "media-conn");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (!running) break;
            }
        }
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') sb.append((char) c);
            if (sb.length() > 8192) throw new IOException("line too long");
        }
        return c == -1 && sb.length() == 0 ? null : sb.toString();
    }

    private static void head(OutputStream out, int code, String reason, Map<String, String> h) throws IOException {
        StringBuilder sb = new StringBuilder("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n");
        h.put("Access-Control-Allow-Origin", "*");
        h.put("Access-Control-Allow-Headers", "Range");
        h.put("Access-Control-Expose-Headers", "Content-Range, Content-Length, Accept-Ranges");
        h.put("Cache-Control", "no-store");
        h.put("Connection", "close");
        for (Map.Entry<String, String> e : h.entrySet()) sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
        sb.append("\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
    }

    private void handle(Socket sock) {
        try (Socket s = sock) {
            s.setSoTimeout(30000);
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = new BufferedOutputStream(s.getOutputStream(), 65536);
            String req = readLine(in);
            if (req == null) return;
            String[] parts = req.split(" ");
            if (parts.length < 2) return;
            String method = parts[0], target = parts[1];
            Map<String, String> rq = new HashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int i = line.indexOf(':');
                if (i > 0) rq.put(line.substring(0, i).trim().toLowerCase(Locale.ROOT), line.substring(i + 1).trim());
            }
            Map<String, String> h = new HashMap<>();
            if ("OPTIONS".equals(method)) { head(out, 204, "No Content", h); out.flush(); return; }
            Uri t = Uri.parse("http://127.0.0.1" + target);
            if (!"/m".equals(t.getPath()) || !token.equals(t.getQueryParameter("k")) || t.getQueryParameter("u") == null) {
                h.put("Content-Length", "0"); head(out, 403, "Forbidden", h); out.flush(); return;
            }
            Uri u = Uri.parse(t.getQueryParameter("u"));
            FileInputStream fis;
            long size;
            if ("file".equals(u.getScheme())) {
                File f = new File(u.getPath());
                size = f.length();
                fis = new FileInputStream(f);
            } else {
                ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(u, "r");
                if (pfd == null) throw new IOException("no file");
                size = pfd.getStatSize();
                fis = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
            }
            try (FileInputStream file = fis) {
                h.put("Content-Type", mime(u));
                h.put("Accept-Ranges", "bytes");
                long start = 0, end = size - 1;
                boolean partial = false;
                String range = rq.get("range");
                if (range != null && range.startsWith("bytes=") && size > 0) {
                    String[] p = range.substring(6).split(",")[0].trim().split("-", -1);
                    try {
                        if (p[0].isEmpty()) start = Math.max(0, size - Long.parseLong(p[1]));
                        else { start = Long.parseLong(p[0]); if (p.length > 1 && !p[1].isEmpty()) end = Math.min(end, Long.parseLong(p[1])); }
                        partial = true;
                    } catch (NumberFormatException ignored) { start = 0; end = size - 1; }
                    if (start >= size || start > end) {
                        h.put("Content-Range", "bytes */" + size); h.put("Content-Length", "0");
                        head(out, 416, "Range Not Satisfiable", h); out.flush(); return;
                    }
                }
                long len = size > 0 ? end - start + 1 : -1;
                if (len >= 0) h.put("Content-Length", String.valueOf(len));
                if (partial) h.put("Content-Range", "bytes " + start + "-" + end + "/" + size);
                head(out, partial ? 206 : 200, partial ? "Partial Content" : "OK", h);
                if (!"HEAD".equals(method)) {
                    FileChannel ch = file.getChannel();
                    if (start > 0) ch.position(start);
                    byte[] buf = new byte[65536];
                    long left = len < 0 ? Long.MAX_VALUE : len;
                    while (left > 0) {
                        int n = file.read(buf, 0, (int) Math.min(buf.length, left));
                        if (n <= 0) break;
                        out.write(buf, 0, n);
                        left -= n;
                    }
                }
                out.flush();
            }
        } catch (Exception ignored) {
            // predvajalnik je prekinil povezavo (npr. ob preskoku) ali datoteka ni dosegljiva
        }
    }

    private String mime(Uri u) {
        String t = null;
        try { if (!"file".equals(u.getScheme())) t = ctx.getContentResolver().getType(u); } catch (Exception ignored) { }
        if (t != null && t.startsWith("video/")) return t;
        String n = String.valueOf(u.getLastPathSegment()).toLowerCase(Locale.ROOT);
        if (n.endsWith(".webm")) return "video/webm";
        if (n.endsWith(".mkv")) return "video/x-matroska";
        if (n.endsWith(".mov")) return "video/quicktime";
        return "video/mp4";
    }
}
