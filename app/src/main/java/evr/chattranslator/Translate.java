package evr.chattranslator;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.LruCache;
import com.google.mlkit.nl.languageid.LanguageIdentification;
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions;
import com.google.mlkit.nl.languageid.LanguageIdentifier;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Translates on the phone when the language is downloaded. While it isn't (or if that fails),
 * uses the online backup, unless the user switched it off. Everything here runs on the main thread.
 */
final class Translate {
    interface Done { void result(String text, String error); }   // both null = nothing to translate

    private static final String TAG = "ChatTranslator";
    private static final Pattern NOISE = Pattern.compile("https?://\\S+|[@#]\\S+|:\\w+:");
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LanguageIdentifier ID = LanguageIdentification.getClient(
            new LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.4f).build());
    private static final Map<String, Translator> TRANSLATORS = new HashMap<>();
    private static final Set<String> READY = new HashSet<>(), SLOW = new HashSet<>();
    private static final LruCache<String, String> CACHE = new LruCache<>(800);
    static String lastDetected;

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("settings", Context.MODE_PRIVATE); }

    static String deviceLanguage() {
        String l = TranslateLanguage.fromLanguageTag(Locale.getDefault().getLanguage());
        return l == null ? TranslateLanguage.ENGLISH : l;
    }
    static String to(Context c) { return prefs(c).getString("to", deviceLanguage()); }
    static String reply(Context c) {
        return prefs(c).getString("reply", deviceLanguage().equals("en") ? "es" : "en");
    }
    static String name(String code) { return new Locale(code).getDisplayLanguage(); }

    static int letters(String s) {
        return (int) NOISE.matcher(s).replaceAll("").codePoints().filter(Character::isLetter).count();
    }

    static void run(Context c, String text, String to, Done done) {
        lastDetected = null;
        if (letters(text) < 2) { done.result(null, null); return; }
        String key = to + "|" + text;
        String hit = CACHE.get(key);
        if (hit != null) { done.result(hit.isEmpty() ? null : hit, null); return; }
        boolean online = prefs(c).getBoolean("online", true);
        ID.identifyLanguage(text).addOnCompleteListener(task -> {
            if (!task.isSuccessful()) Log.w(TAG, "language id failed", task.getException());
            String tag = task.isSuccessful() ? task.getResult() : "und";
            String from = "und".equals(tag) ? null : TranslateLanguage.fromLanguageTag(tag);
            lastDetected = from;
            if (from != null && from.equals(to)) { CACHE.put(key, ""); done.result(null, null); return; }
            new Job(key, text, from, to, online, done).start();
        });
    }

    /** One message. Reports exactly once, whichever way finishes first. */
    private static final class Job {
        final String key, text, from, to; final boolean online; final Done done;
        boolean finished, onlineStarted; String localError, onlineError;

        Job(String key, String text, String from, String to, boolean online, Done done) {
            this.key = key; this.text = text; this.from = from; this.to = to; this.online = online; this.done = done;
        }

        void start() {
            if (from == null) {
                if (online) goOnline(); else { finished = true; done.result(null, null); }
                return;
            }
            String pair = from + ">" + to;
            goLocal(pair);
            if (READY.contains(pair)) return;
            if (SLOW.contains(pair) && online) { goOnline(); return; }
            MAIN.postDelayed(() -> {
                if (finished) return;
                SLOW.add(pair);
                if (online) goOnline();
                else { localError = "Still downloading " + name(from) + ". Stay on Wi-Fi and try again."; settle(); }
            }, online ? 4000 : 90000);
        }

        void goLocal(String pair) {
            Translator t = TRANSLATORS.computeIfAbsent(pair, k -> Translation.getClient(
                    new TranslatorOptions.Builder().setSourceLanguage(from).setTargetLanguage(to).build()));
            t.downloadModelIfNeeded().addOnCompleteListener(d -> {
                if (!d.isSuccessful()) { localFailed("Couldn't download " + name(from), d.getException()); return; }
                READY.add(pair);
                t.translate(text).addOnCompleteListener(r -> {
                    if (r.isSuccessful()) finish(r.getResult());
                    else localFailed("Phone translation failed", r.getException());
                });
            });
        }

        void localFailed(String what, Exception e) {
            Log.w(TAG, what, e);
            localError = what + (e == null ? "" : " (" + e.getMessage() + ")");
            if (online) goOnline();
            settle();
        }

        void goOnline() {
            if (onlineStarted || finished) return;
            onlineStarted = true;
            Online.run(text, to, (out, err) -> {
                if (err == null) finish(out);
                else { onlineError = err; if (from == null) localError = "Language not recognized"; settle(); }
            });
        }

        /** Gives up only when every way that was tried has failed. */
        void settle() {
            if (finished || localError == null || (online && onlineError == null)) return;
            finished = true;
            done.result(null, localError + (onlineError == null ? "" : ". " + onlineError));
        }

        void finish(String out) {
            String s = out == null || out.trim().equalsIgnoreCase(text.trim()) ? "" : out.trim();
            CACHE.put(key, s);
            if (finished) return;
            finished = true;
            done.result(s.isEmpty() ? null : s, null);
        }
    }

    private Translate() { }
}
