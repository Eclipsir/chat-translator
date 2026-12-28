package evr.chattranslator;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.LruCache;
import com.google.mlkit.nl.languageid.LanguageIdentification;
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions;
import com.google.mlkit.nl.languageid.LanguageIdentifier;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** On-device translation. ML Kit calls every listener on the main thread, so no locking is needed. */
final class Translate {
    interface Done { void result(String text, String error); }   // both null = nothing to translate

    private static final Pattern NOISE = Pattern.compile("https?://\\S+|[@#]\\S+|:\\w+:");
    private static final LanguageIdentifier ID = LanguageIdentification.getClient(
            new LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.4f).build());
    private static final Map<String, Translator> TRANSLATORS = new HashMap<>();
    private static final LruCache<String, String> CACHE = new LruCache<>(800);

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("settings", Context.MODE_PRIVATE); }

    static String deviceLanguage() {
        String l = TranslateLanguage.fromLanguageTag(Locale.getDefault().getLanguage());
        return l == null ? TranslateLanguage.ENGLISH : l;
    }
    static String to(Context c) { return prefs(c).getString("to", deviceLanguage()); }
    static String reply(Context c) {
        return prefs(c).getString("reply", deviceLanguage().equals("en") ? "es" : "en");
    }

    static int letters(String s) {
        return (int) NOISE.matcher(s).replaceAll("").codePoints().filter(Character::isLetter).count();
    }

    static void run(String text, String to, Done done) {
        if (letters(text) < 2) { done.result(null, null); return; }
        String key = to + "|" + text;
        String hit = CACHE.get(key);
        if (hit != null) { done.result(hit.isEmpty() ? null : hit, null); return; }
        ID.identifyLanguage(text).addOnSuccessListener(tag -> {
            String from = "und".equals(tag) ? null : TranslateLanguage.fromLanguageTag(tag);
            if (from == null || from.equals(to)) { CACHE.put(key, ""); done.result(null, null); return; }
            Translator t = TRANSLATORS.computeIfAbsent(from + ">" + to, k -> Translation.getClient(
                    new TranslatorOptions.Builder().setSourceLanguage(from).setTargetLanguage(to).build()));
            t.downloadModelIfNeeded()
                    .addOnSuccessListener(v -> t.translate(text)
                            .addOnSuccessListener(out -> {
                                String s = out.trim().equalsIgnoreCase(text.trim()) ? "" : out;
                                CACHE.put(key, s);
                                done.result(s.isEmpty() ? null : s, null);
                            })
                            .addOnFailureListener(e -> done.result(null, "Couldn't translate this one")))
                    .addOnFailureListener(e -> done.result(null,
                            "Couldn't download " + new Locale(from).getDisplayLanguage() + ". Check your connection."));
        }).addOnFailureListener(e -> done.result(null, "Couldn't detect the language"));
    }

    private Translate() { }
}
