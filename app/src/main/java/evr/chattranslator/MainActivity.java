package evr.chattranslator;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import com.google.mlkit.nl.translate.TranslateLanguage;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    private LinearLayout page;
    private TextView screenState, notifState;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int p = (int) (20 * getResources().getDisplayMetrics().density);
        page.setPadding(p, p, p, p);
        ScrollView s = new ScrollView(this);
        s.addView(page);
        setContentView(s);

        text("Chat Translator", 26);
        text("Translates Discord messages. It downloads each language once, then translates on this phone.", 15);

        text("Try it", 19);
        EditText box = new EditText(this);
        box.setHint("Type something in another language");
        page.addView(box);
        TextView out = new TextView(this);
        button("Translate", v -> {
            out.setText("Translating…");
            Translate.run(this, box.getText().toString(), Translate.to(this), (t, err) ->
                    out.setText(t != null ? t : err != null ? err : Translate.lastDetected == null
                            ? "Type a few words first." : "This looks like " + name(Translate.lastDetected)
                            + ", which is the language you translate to. Change it under Languages."));
        });
        out.setTextSize(17);
        page.addView(out);

        text("Set up", 19);
        screenState = text("", 15);
        button("Turn on screen translation", v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        notifState = text("", 15);
        button("Turn on notification translation", v -> {
            if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 1);
            else openListenerSettings();
        });
        text("Says \"Restricted setting\"? Open app info, tap the ⋮ menu, choose \"Allow restricted settings\", then try again.", 14);
        button("Open app info", v -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", getPackageName(), null))));

        text("Languages", 19);
        text("Translate messages to", 14);
        language("to", Translate.to(this));
        text("Translate my replies to", 14);
        language("reply", Translate.reply(this));
        text("To translate a reply, type it in Discord, select it, then choose Translate in the pop-up menu.", 14);

        toggle("inline", "Draw translations over messages");
        toggle("notifications", "Translate notifications");
        toggle("online", "Use online backup");
        text("When a language isn't downloaded yet or isn't recognized, the message is sent to Google Translate or MyMemory. Turn this off to keep everything on this phone.", 14);
    }

    private void openListenerSettings() { startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) { openListenerSettings(); }

    @Override protected void onResume() {
        super.onResume();
        screenState.setText(enabled("enabled_accessibility_services", OverlayService.class)
                ? "✓ Screen translation is on" : "Screen translation is off");
        notifState.setText(enabled("enabled_notification_listeners", NotificationService.class)
                ? "✓ Notification translation is on" : "Notification translation is off");
    }

    private boolean enabled(String setting, Class<?> service) {
        String on = Settings.Secure.getString(getContentResolver(), setting);
        if (on == null) return false;
        ComponentName me = new ComponentName(this, service);
        for (String s : on.split(":")) if (me.equals(ComponentName.unflattenFromString(s))) return true;
        return false;
    }

    private TextView text(String s, int sp) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextSize(sp);
        v.setPadding(0, sp > 18 ? 48 : 12, 0, 12);
        page.addView(v);
        return v;
    }

    private void button(String s, View.OnClickListener c) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(c);
        page.addView(b);
    }

    private void toggle(String key, String label) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setTextSize(16);
        s.setPadding(0, 32, 0, 32);
        s.setChecked(Translate.prefs(this).getBoolean(key, true));
        s.setOnCheckedChangeListener((v, on) -> Translate.prefs(this).edit().putBoolean(key, on).apply());
        page.addView(s);
    }

    private void language(String key, String current) {
        List<String> codes = new ArrayList<>(TranslateLanguage.getAllLanguages());
        codes.sort((a, b) -> name(a).compareToIgnoreCase(name(b)));
        List<String> names = new ArrayList<>();
        for (String c : codes) names.add(name(c));
        Spinner s = new Spinner(this);
        s.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names));
        s.setSelection(Math.max(0, codes.indexOf(current)));
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> a, View v, int i, long id) {
                Translate.prefs(MainActivity.this).edit().putString(key, codes.get(i)).apply();
            }
            @Override public void onNothingSelected(AdapterView<?> a) { }
        });
        page.addView(s);
    }

    private static String name(String code) { return Translate.name(code); }
}
