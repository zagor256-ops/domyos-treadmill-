package si.domyostrail.app;

import android.content.Context;
import android.speech.tts.TextToSpeech;
import android.webkit.JavascriptInterface;

import java.util.Locale;

/** Glasovna obvestila prek Androidovega govora (WebView nima speechSynthesis). */
public class TtsBridge implements TextToSpeech.OnInitListener {
    private final TextToSpeech tts;
    private volatile boolean ready;
    private int n;

    TtsBridge(Context ctx) { tts = new TextToSpeech(ctx, this); }

    @Override
    public void onInit(int status) {
        if (status != TextToSpeech.SUCCESS) return;
        int r = tts.setLanguage(new Locale("sl", "SI"));
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) tts.setLanguage(Locale.getDefault());
        ready = true;
    }

    @JavascriptInterface
    public void speak(String text, String lang, float rate) {
        if (!ready || text == null || text.isEmpty()) return;
        tts.setSpeechRate(rate > 0.3f && rate < 3f ? rate : 1f);
        tts.speak(text, TextToSpeech.QUEUE_ADD, null, "dt" + (n++));
    }

    @JavascriptInterface
    public void cancel() { if (ready) tts.stop(); }

    @JavascriptInterface
    public boolean available() { return ready; }

    void shutdown() { try { tts.stop(); tts.shutdown(); } catch (Exception ignored) { } }
}
