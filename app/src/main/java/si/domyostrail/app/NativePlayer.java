package si.domyostrail.app;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.webkit.JavascriptInterface;

import java.nio.ByteBuffer;
import org.json.JSONObject;

/**
 * Vgrajen predvajalnik: dekoder naprave riše naravnost na SurfaceView pod prosojno stranjo (kot VLC ali Kodi).
 * Potreben je za posnetke, ki jih WebView ne zna prikazati (4K, HEVC, 10 bitov). Brez zvoka.
 * Hitrost je poljubna: vsaka sličica se prikaže ob času, ki ga določa ura (base, baseNs, rate).
 */
public class NativePlayer implements SurfaceHolder.Callback {
    /** Prikaz (glavna nit): pokaži sliko danih mer ali jo skrij. */
    interface Host { void showVideo(int w, int h); void hideVideo(); }

    private final Context ctx;
    private final Host host;
    private final Object lock = new Object();
    private Surface surface;                                              // null, dokler ni pripravljena
    private Session cur;

    NativePlayer(Context ctx, Host host) { this.ctx = ctx; this.host = host; }

    // ------------------------------------------------------------------ klici s strani
    @JavascriptInterface
    public void open(String uri) {
        close();
        Session s = new Session(Uri.parse(uri));
        synchronized (lock) { cur = s; }
        s.start();
    }

    @JavascriptInterface
    public void close() {
        Session s;
        synchronized (lock) { s = cur; cur = null; if (s != null) { s.quit = true; lock.notifyAll(); } }
        if (s != null) {
            try { s.join(1500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            host.hideVideo();
        }
    }

    @JavascriptInterface
    public void play() { synchronized (lock) { if (cur != null && !cur.playing) { cur.playing = true; cur.baseNs = System.nanoTime(); lock.notifyAll(); } } }

    @JavascriptInterface
    public void pause() { synchronized (lock) { if (cur != null && cur.playing) { cur.base = cur.pos(); cur.playing = false; lock.notifyAll(); } } }

    @JavascriptInterface
    public void rate(double r) {
        if (!(r > 0)) return;
        synchronized (lock) { if (cur != null) { cur.base = cur.pos(); cur.baseNs = System.nanoTime(); cur.rate = Math.min(Math.max(r, 0.02), 8); lock.notifyAll(); } }
    }

    @JavascriptInterface
    public void seek(double ms) {
        if (!(ms >= 0)) return;
        synchronized (lock) {
            if (cur == null) return;
            long us = (long) (ms * 1000);
            if (cur.durUs > 0) us = Math.min(us, Math.max(cur.durUs - 100000, 0));
            cur.base = us; cur.baseNs = System.nanoTime(); cur.seekUs = us; cur.seeking = true; cur.ended = false;
            lock.notifyAll();
        }
    }

    @JavascriptInterface
    public String state() {
        JSONObject o = new JSONObject();
        try {
            synchronized (lock) {
                Session s = cur;
                if (s == null) return "{\"s\":\"idle\"}";
                o.put("s", s.error != null ? "error" : s.ready ? "ready" : "opening");
                if (s.error != null) o.put("err", s.error);
                o.put("pos", s.pos() / 1000.0); o.put("dur", s.durUs / 1000.0); o.put("w", s.w); o.put("h", s.h);
                o.put("playing", s.playing); o.put("seeking", s.seeking); o.put("ended", s.ended);
                o.put("frames", s.frames); o.put("dropped", s.dropped); o.put("codec", s.codecName); o.put("mime", s.mime);
            }
        } catch (Exception ignored) { }
        return o.toString();
    }

    // ------------------------------------------------------------------ površina (glavna nit)
    @Override public void surfaceCreated(SurfaceHolder h) { setSurface(h.getSurface()); }
    @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) { }
    @Override public void surfaceDestroyed(SurfaceHolder h) { setSurface(null); }

    void setSurface(Surface s) {
        synchronized (lock) {
            surface = s;
            lock.notifyAll();
            long end = System.nanoTime() + 1000000000L;                   // dekoder mora površino spustiti, preden izgine
            while (s == null && cur != null && cur.usesSurface) {
                long ms = (end - System.nanoTime()) / 1000000L;
                if (ms <= 0) break;
                try { lock.wait(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
        }
    }

    // ------------------------------------------------------------------ dekodiranje v svoji niti
    private class Session extends Thread {
        final Uri uri;
        boolean quit, ready, playing, seeking, ended, usesSurface;        // vse pod ključavnico
        long base, baseNs = System.nanoTime(), seekUs = -1, durUs;
        double rate = 1;
        int w, h, frames, dropped;
        String error, codecName = "", mime = "";

        Session(Uri u) { super("NativePlayer"); uri = u; }

        /** Trenutni čas v µs (pod ključavnico). */
        long pos() {
            if (ended) return durUs;
            if (!playing || seeking || !usesSurface) return base;
            long p = base + (long) ((System.nanoTime() - baseNs) / 1000.0 * rate);
            return durUs > 0 ? Math.min(p, durUs) : p;
        }

        @Override public void run() {
            MediaExtractor ex = null;
            try {
                ex = new MediaExtractor();
                ex.setDataSource(ctx, uri, null);
                int track = -1; long best = -1; MediaFormat fmt = null;
                for (int i = 0; i < ex.getTrackCount(); i++) {              // kamere dodajo še sličico (mjpeg) in podatkovne sledi
                    MediaFormat f = ex.getTrackFormat(i);
                    String m = f.getString(MediaFormat.KEY_MIME);
                    if (m == null || !m.startsWith("video/") || m.contains("jpeg")) continue;
                    long area = (long) num(f, MediaFormat.KEY_WIDTH) * num(f, MediaFormat.KEY_HEIGHT);
                    if (area > best) { best = area; track = i; fmt = f; }
                }
                if (track < 0) throw new Exception("no video track");
                ex.selectTrack(track);
                int rot = num(fmt, "rotation-degrees"), fw = num(fmt, MediaFormat.KEY_WIDTH), fh = num(fmt, MediaFormat.KEY_HEIGHT);
                boolean turned = rot == 90 || rot == 270;
                synchronized (lock) {
                    mime = fmt.getString(MediaFormat.KEY_MIME);
                    durUs = fmt.containsKey(MediaFormat.KEY_DURATION) ? fmt.getLong(MediaFormat.KEY_DURATION) : 0;
                    w = turned ? fh : fw; h = turned ? fw : fh;
                    if (seekUs < 0) { seekUs = 0; seeking = true; }
                    ready = true;
                    if (quit) return;
                }
                host.showVideo(w, h);
                while (true) {
                    Surface s;
                    synchronized (lock) {
                        while (!quit && surface == null) lock.wait();
                        if (quit) return;
                        s = surface; usesSurface = true;
                        if (seekUs < 0) { seekUs = base; seeking = true; }  // površina je nova: nadaljuj na istem mestu
                    }
                    try { decode(ex, fmt, s); }
                    finally { synchronized (lock) { if (playing && !seeking) base = pos(); usesSurface = false; lock.notifyAll(); } }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                synchronized (lock) { if (error == null) error = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()); lock.notifyAll(); }
            } finally {
                if (ex != null) ex.release();
            }
        }

        private int num(MediaFormat f, String k) { return f.containsKey(k) ? f.getInteger(k) : 0; }

        /** Dekodira do zaprtja ali izgube površine. */
        private void decode(MediaExtractor ex, MediaFormat fmt, Surface s) throws Exception {
            MediaCodec c = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            try {
                c.configure(fmt, s, null, 0);
                c.start();
                synchronized (lock) { codecName = c.getName(); }
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                boolean inEos = false, outEos = false, first = true, fed = false, got = false;
                int held = -1;                                               // sličica, ki čaka na svoj čas
                long skipTo = 0, lastNs = 0;
                while (true) {
                    long target = -1;
                    synchronized (lock) {
                        if (quit || surface != s) return;
                        if (seekUs >= 0) { target = seekUs; seekUs = -1; }
                    }
                    if (target >= 0) {
                        if (fed && !got) {                                   // flush pred prvo sličico bi izbrisal nastavitve dekoderja: raje nov dekoder
                            synchronized (lock) { if (seekUs < 0) seekUs = target; }
                            return;
                        }
                        ex.seekTo(target, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                        if (fed) c.flush();                                  // tudi zadržana sličica s tem ne velja več
                        held = -1; inEos = false; outEos = false; first = true; skipTo = target;
                    }
                    for (int n = 0; !inEos && n < 8; n++) {
                        int i = c.dequeueInputBuffer(0);
                        if (i < 0) break;
                        ByteBuffer b = c.getInputBuffer(i);
                        int size = ex.readSampleData(b, 0);
                        fed = true;
                        if (size < 0) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEos = true; }
                        else { c.queueInputBuffer(i, 0, size, ex.getSampleTime(), 0); ex.advance(); }
                    }
                    if (held < 0 && !outEos) {
                        int o = c.dequeueOutputBuffer(info, 8000);
                        if (o >= 0 || o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) got = true;
                        if (o >= 0) {
                            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outEos = true;
                            if (outEos && info.size == 0) c.releaseOutputBuffer(o, false);
                            else if (first && info.presentationTimeUs < skipTo && !outEos) c.releaseOutputBuffer(o, false);   // od ključne sličice do cilja
                            else held = o;
                        }
                    }
                    if (held >= 0 && first) {                                 // prva po preskoku: takoj, ura začne teči od nje
                        c.releaseOutputBuffer(held, true);
                        held = -1; first = false; lastNs = System.nanoTime();
                        synchronized (lock) { frames++; if (seekUs < 0) { base = info.presentationTimeUs; baseNs = lastNs; seeking = false; } lock.notifyAll(); }
                        continue;
                    }
                    if (held >= 0) {
                        long now, wait; boolean run;
                        synchronized (lock) {
                            now = System.nanoTime(); run = playing;
                            wait = run ? baseNs + (long) ((info.presentationTimeUs - base) * 1000.0 / rate) - now : 0;
                            if (!run || wait > 20000000L) {                    // še ni čas: počakaj, ukaz s strani prekine čakanje
                                if (!quit && surface == s && seekUs < 0) lock.wait(run ? Math.max(1, Math.min(wait / 1000000L - 12, 50)) : 50);
                                continue;
                            }
                            if (wait < -400000000L) { base = info.presentationTimeUs; baseNs = now; }   // dekoder ne dohaja: ura počaka nanj
                        }
                        boolean late = wait < -45000000L && now - lastNs < 120000000L;
                        if (late) c.releaseOutputBuffer(held, false);
                        else { c.releaseOutputBuffer(held, now + Math.max(wait, 0)); lastNs = now; }
                        held = -1;
                        synchronized (lock) { frames++; if (late) dropped++; }
                        continue;
                    }
                    if (outEos) synchronized (lock) {
                        if (first && seekUs < 0) { first = false; seeking = false; }
                        ended = seekUs < 0;
                        if (!quit && surface == s && seekUs < 0) lock.wait(200);
                    }
                }
            } finally {
                try { c.stop(); } catch (Exception ignored) { }
                c.release();
            }
        }
    }
}
