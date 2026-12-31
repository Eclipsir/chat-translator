package evr.chattranslator;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Finds messages on Discord's screen and draws their translations on top. */
public class OverlayService extends AccessibilityService {
    static final String DISCORD = "com.discord";
    private static final int TEAL = 0xFF2FB8A0, DARK = 0xFF1A282B, LIGHT = 0xFFEEF5F4;
    private static final Pattern TIME = Pattern.compile("\\d{1,2}[:.]\\d{2}(\\s?[AaPp]\\.?\\s?[Mm]\\.?)?\\s*$");

    private static final class Item {
        final String text; final Rect at; final boolean inline;
        Item(String text, Rect at, boolean inline) { this.text = text; this.at = at; this.inline = inline; }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, String> done = new HashMap<>();    // text -> translation, "" = none needed
    private final Map<String, Long> failed = new HashMap<>();
    private final Set<String> busy = new HashSet<>();
    private List<Item> items = new ArrayList<>();
    private String language = "", error, listShown = "";
    private WindowManager wm;
    private InlineView inline;
    private TextView bubble;
    private ScrollView panel;
    private LinearLayout list;
    private boolean shown, panelShown;
    private float dp;

    private final Runnable scan = this::scan;
    private final Runnable watch = new Runnable() {
        @Override public void run() {
            if (!shown) return;
            if (discordRoot() == null) hide(); else main.postDelayed(this, 500);
        }
    };

    @Override protected void onServiceConnected() {
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        dp = getResources().getDisplayMetrics().density;
        later(300);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (wm == null) return;
        if (e.getEventType() == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            if (inline != null) inline.set(new ArrayList<>());   // positions are stale while moving
            main.removeCallbacks(scan);
            later(250);
        } else if (!main.hasCallbacks(scan)) later(300);
    }

    @Override public void onInterrupt() { }

    @Override public void onDestroy() {
        hide();
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void later(long ms) { main.postDelayed(scan, ms); }

    /** Discord's screen, only while it is the app in front (keyboard open is fine). */
    private AccessibilityNodeInfo discordRoot() {
        for (AccessibilityWindowInfo w : getWindows()) {
            if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION && w.isFocused()) return ifDiscord(w.getRoot());
        }
        return ifDiscord(getRootInActiveWindow());
    }

    private static AccessibilityNodeInfo ifDiscord(AccessibilityNodeInfo n) {
        return n != null && DISCORD.contentEquals(n.getPackageName() == null ? "" : n.getPackageName()) ? n : null;
    }

    // ---------- reading the screen ----------
    private int visited;
    private boolean hasComposer;
    private List<Rect> times;

    private void scan() {
        AccessibilityNodeInfo root = discordRoot();
        if (root == null) { hide(); return; }
        show();
        String to = Translate.to(this);
        if (!to.equals(language)) { language = to; done.clear(); failed.clear(); }
        if (done.size() > 1500) done.clear();
        visited = 0; hasComposer = false; times = new ArrayList<>();
        List<Item> found = new ArrayList<>();
        walk(root, false, 0, found);

        items = new ArrayList<>();
        for (Item it : found) {
            // Outside a chat (server list, settings) only translate real sentences.
            if (!hasComposer && it.text.trim().split("\\s+").length < 3) continue;
            if (it.inline && besideTime(it.at)) continue;        // user name line
            items.add(it);
            request(it.text, to);
        }
        items.sort((a, b) -> Integer.compare(a.at.top, b.at.top));
        render();
    }

    /** @return true if message text was found in this node or under it */
    private boolean walk(AccessibilityNodeInfo n, boolean inList, int depth, List<Item> out) {
        if (n == null || depth > 60 || ++visited > 2500 || !n.isVisibleToUser()) return false;
        if (n.isEditable()) { hasComposer = true; return false; }
        String cls = String.valueOf(n.getClassName());
        if (cls.endsWith("Button")) return false;
        boolean insideList = inList || n.isScrollable();
        boolean got = false;
        CharSequence text = n.getText();
        if (!TextUtils.isEmpty(text)) {
            String s = text.toString().trim();
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            if (TIME.matcher(s).find() && s.length() < 40) times.add(r);
            else if (insideList && Translate.letters(s) >= 2) { out.add(new Item(s, r, true)); got = true; }
        }
        for (int i = 0; i < n.getChildCount(); i++) got |= walk(n.getChild(i), insideList, depth + 1, out);
        // Some versions describe the whole message on its row. The list can show that; drawing over it can't.
        CharSequence desc = n.getContentDescription();
        if (!got && insideList && !TextUtils.isEmpty(desc) && desc.toString().trim().split("\\s+").length >= 3) {
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            out.add(new Item(desc.toString().trim(), r, false));
            got = true;
        }
        return got;
    }

    private boolean besideTime(Rect r) {
        if (r.height() > 36 * dp) return false;
        for (Rect t : times) if (Math.abs(t.centerY() - r.centerY()) < 10 * dp) return true;
        return false;
    }

    private void request(String text, String to) {
        Long f = failed.get(text);
        if (done.containsKey(text) || busy.contains(text) || (f != null && SystemClock.elapsedRealtime() - f < 30000)) return;
        busy.add(text);
        Translate.run(this, text, to, (out, err) -> {
            busy.remove(text);
            if (!to.equals(language)) return;
            if (err != null) { failed.put(text, SystemClock.elapsedRealtime()); error = err; }
            else { done.put(text, out == null ? "" : out); if (out != null) error = null; }
            render();
        });
    }

    // ---------- drawing ----------
    private void render() {
        if (!shown) return;
        boolean draw = Translate.prefs(this).getBoolean("inline", true);
        List<Box> boxes = new ArrayList<>();
        List<String[]> rows = new ArrayList<>();
        for (Item it : items) {
            String t = done.get(it.text);
            if (TextUtils.isEmpty(t)) continue;
            rows.add(new String[] {t, it.text});
            if (draw && it.inline) boxes.add(new Box(it.at, t));
        }
        // Boxes only change on a scan, so a scroll in progress is never drawn over.
        if (!main.hasCallbacks(scan) || boxes.isEmpty()) inline.set(boxes);
        bubble.setText(error != null ? "!" : rows.isEmpty() ? "あA" : String.valueOf(rows.size()));
        if (panelShown) fillList(rows);
    }

    private void fillList(List<String[]> rows) {
        StringBuilder sig = new StringBuilder(error + status());
        for (String[] r : rows) sig.append('\n').append(r[0]);
        if (sig.toString().equals(listShown)) return;
        listShown = sig.toString();
        list.removeAllViews();
        if (error != null) list.addView(line(error, 14, 0xFFFFC27A));
        if (rows.isEmpty()) list.addView(line(status(), 15, LIGHT));
        for (String[] r : rows) {
            list.addView(line(r[0], 16, LIGHT));
            TextView o = line(r[1], 13, 0xFFA9BDBA);
            o.setPadding(0, 0, 0, px(12));
            list.addView(o);
        }
        panel.post(() -> panel.fullScroll(View.FOCUS_DOWN));
    }

    private String status() {
        int waiting = 0;
        for (Item it : items) if (busy.contains(it.text)) waiting++;
        if (items.isEmpty()) return "No messages found on this screen.";
        return "Read " + items.size() + " pieces of text. "
                + (waiting > 0 ? waiting + " still translating." : "None needed translating to " + Translate.name(language) + ".");
    }

    private TextView line(String s, int sp, int color) {
        TextView v = new TextView(this);
        v.setText(s); v.setTextSize(sp); v.setTextColor(color);
        return v;
    }

    private int px(float d) { return Math.round(d * dp); }

    private GradientDrawable round(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(radius * dp);
        return g;
    }

    private WindowManager.LayoutParams params(int w, int h, int flags) {
        return new WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | flags, PixelFormat.TRANSLUCENT);
    }

    private void show() {
        if (shown) return;
        shown = true;
        inline = new InlineView(this);
        WindowManager.LayoutParams ip = params(-1, -1, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        if (Build.VERSION.SDK_INT >= 28) {
            ip.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        wm.addView(inline, ip);

        bubble = new TextView(this);
        bubble.setText("あA");
        bubble.setContentDescription("Show translations");
        bubble.setTextColor(0xFF06201B);
        bubble.setTextSize(15);
        bubble.setGravity(Gravity.CENTER);
        bubble.setBackground(round(TEAL, 24));
        WindowManager.LayoutParams bp = params(px(48), px(48), 0);
        bp.gravity = Gravity.TOP | Gravity.END;
        bp.x = Translate.prefs(this).getInt("bx", px(6));
        bp.y = Translate.prefs(this).getInt("by", px(220));
        bubble.setOnTouchListener(new Drag(bp));
        bubble.setOnClickListener(v -> togglePanel());
        wm.addView(bubble, bp);
        main.postDelayed(watch, 500);
    }

    private final class Drag implements View.OnTouchListener {
        final WindowManager.LayoutParams p; float x, y; int px, py; boolean moved;
        Drag(WindowManager.LayoutParams p) { this.p = p; }
        @Override public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x = e.getRawX(); y = e.getRawY(); px = p.x; py = p.y; moved = false; return true;
                case MotionEvent.ACTION_MOVE:
                    if (Math.hypot(e.getRawX() - x, e.getRawY() - y)
                            > ViewConfiguration.get(OverlayService.this).getScaledTouchSlop()) moved = true;
                    if (moved) {
                        p.x = Math.max(0, px - (int) (e.getRawX() - x));   // measured from the right edge
                        p.y = Math.max(0, py + (int) (e.getRawY() - y));
                        wm.updateViewLayout(v, p);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (moved) Translate.prefs(OverlayService.this).edit().putInt("bx", p.x).putInt("by", p.y).apply();
                    else v.performClick();
                    return true;
                default: return false;
            }
        }
    }

    private void togglePanel() {
        if (panelShown) { wm.removeView(panel); panelShown = false; return; }
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(px(16), px(14), px(16), px(8));
        panel = new ScrollView(this);
        panel.setBackground(round(DARK, 14));
        panel.addView(list);
        WindowManager.LayoutParams p = params(getResources().getDisplayMetrics().widthPixels - px(16),
                getResources().getDisplayMetrics().heightPixels * 2 / 5, 0);
        p.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        p.y = px(56);
        wm.addView(panel, p);
        wm.removeView(bubble);                      // keep the bubble above the list
        wm.addView(bubble, bubble.getLayoutParams());
        panelShown = true;
        listShown = "";
        render();
    }

    private void hide() {
        if (!shown) return;
        shown = false;
        main.removeCallbacks(watch);
        wm.removeView(inline);
        wm.removeView(bubble);
        if (panelShown) { wm.removeView(panel); panelShown = false; }
    }

    private static final class Box {
        final Rect at; final String text;
        Box(Rect at, String text) { this.at = at; this.text = text; }
    }

    /** Draws each translation over the message it belongs to. Touches pass straight through to Discord. */
    private static final class InlineView extends View {
        private List<Box> boxes = new ArrayList<>();
        private final TextPaint ink = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint back = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint();
        private final int[] origin = new int[2];
        private final float dp, sp;

        InlineView(Context c) {
            super(c);
            dp = c.getResources().getDisplayMetrics().density;
            sp = dp * c.getResources().getConfiguration().fontScale;
            ink.setColor(LIGHT); back.setColor(DARK); edge.setColor(TEAL);
        }

        void set(List<Box> b) {
            if (b.isEmpty() && boxes.isEmpty()) return;
            boxes = b;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            getLocationOnScreen(origin);
            for (Box b : boxes) {
                float left = b.at.left - origin[0], top = b.at.top - origin[1];
                int width = (int) (getWidth() - left - 20 * dp);
                if (width < 60 * dp || b.at.height() < 10 * dp) continue;
                StaticLayout l = null;
                for (float size = 15; size >= 11; size--) {     // shrink until it fits
                    ink.setTextSize(size * sp);
                    l = StaticLayout.Builder.obtain(b.text, 0, b.text.length(), ink, width)
                            .setAlignment(Layout.Alignment.ALIGN_NORMAL).build();
                    if (l.getHeight() <= b.at.height()) break;
                }
                if (l.getHeight() > b.at.height()) {            // the full text is in the list
                    int lines = Math.max(1, b.at.height() / Math.max(1, l.getLineBottom(0)));
                    l = StaticLayout.Builder.obtain(b.text, 0, b.text.length(), ink, width)
                            .setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END).build();
                }
                float bottom = top + Math.max(b.at.height(), l.getHeight());
                c.drawRoundRect(left - 8 * dp, top - dp, getWidth() - 8 * dp, bottom + dp, 4 * dp, 4 * dp, back);
                c.drawRect(left - 8 * dp, top - dp, left - 5 * dp, bottom + dp, edge);
                c.save();
                c.translate(left, top);
                l.draw(c);
                c.restore();
            }
        }
    }
}
