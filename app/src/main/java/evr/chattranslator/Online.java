package evr.chattranslator;

import android.os.Handler;
import android.os.Looper;
import android.text.Html;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/** Backup translators that need no API key: Google Translate's web address, then MyMemory. */
final class Online {
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static void run(String text, String to, Translate.Done done) {
        POOL.execute(() -> {
            String out = null, error = null;
            try { out = google(text, to); }
            catch (Exception g) {
                Log.w("ChatTranslator", "google", g);
                try { out = myMemory(text, to); }
                catch (Exception m) {
                    Log.w("ChatTranslator", "mymemory", m);
                    error = "Online translation failed (" + g.getMessage() + "; " + m.getMessage() + ")";
                }
            }
            String o = out, e = error;
            MAIN.post(() -> done.result(o, e));
        });
    }

    /** @return the translation, or null if the text is already in that language */
    static String google(String text, String to) throws Exception {
        String tl = to.equals("zh") ? "zh-CN" : to;
        JSONArray j = new JSONArray(fetch("https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&dt=t&tl=" + tl,
                "q=" + enc(text)));
        if (to.equals(j.optString(2))) return null;
        StringBuilder s = new StringBuilder();
        JSONArray parts = j.getJSONArray(0);
        for (int i = 0; i < parts.length(); i++) if (!parts.getJSONArray(i).isNull(0)) s.append(parts.getJSONArray(i).getString(0));
        if (s.length() == 0) throw new Exception("empty reply");
        return s.toString();
    }

    static String myMemory(String text, String to) throws Exception {
        if (text.getBytes(StandardCharsets.UTF_8).length > 500) throw new Exception("message too long for backup");
        JSONObject j = new JSONObject(fetch("https://api.mymemory.translated.net/get?langpair="
                + enc("Autodetect|" + (to.equals("zh") ? "zh-CN" : to)) + "&q=" + enc(text), null));
        if (j.optInt("responseStatus") != 200 || j.optBoolean("quotaFinished")) throw new Exception("daily limit reached");
        JSONObject d = j.getJSONObject("responseData");
        if (to.equals(d.optString("detectedLanguage"))) return null;
        return Html.fromHtml(d.getString("translatedText"), Html.FROM_HTML_MODE_LEGACY).toString();
    }

    private static String enc(String s) throws Exception { return URLEncoder.encode(s, "UTF-8"); }

    private static String fetch(String url, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8");
                try (OutputStream o = c.getOutputStream()) { o.write(body.getBytes(StandardCharsets.UTF_8)); }
            }
            if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
            }
            return b.toString("UTF-8");
        } finally { c.disconnect(); }
    }

    private Online() { }
}
