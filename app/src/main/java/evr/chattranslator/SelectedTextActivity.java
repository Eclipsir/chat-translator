package evr.chattranslator;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.TextView;

/** "Translate" in the text-selection menu. Text you typed is replaced; text you can't edit is shown translated. */
public class SelectedTextActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        CharSequence in = getIntent().getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
        boolean fixed = getIntent().getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false);
        TextView v = new TextView(this);
        int p = (int) (20 * getResources().getDisplayMetrics().density);
        v.setPadding(p, p, p, p);
        v.setTextSize(17);
        v.setTextIsSelectable(true);
        v.setText("Translating…");
        setContentView(v);
        if (in == null) { finish(); return; }
        Translate.run(this, in.toString(), fixed ? Translate.to(this) : Translate.reply(this), (out, err) -> {
            if (isFinishing()) return;
            if (out == null) v.setText(err != null ? err : "This is already in that language, or it's too short to tell.");
            else if (fixed) v.setText(out);
            else { setResult(RESULT_OK, new Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, out)); finish(); }
        });
    }
}
