package com.jeyemz.typefx;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Locale;

/** Settings screen. Values are saved to shared prefs that the hooked apps read. */
public class MainActivity extends Activity {

    private static final int BG = 0xFF0D1015;
    private static final int CARD = 0xFF161A21;
    private static final int STROKE = 0xFF232934;
    private static final int TEXT = 0xFFEDEFF3;
    private static final int MUTED = 0xFF8A93A3;

    private float dp;
    private int accent = 0xFF8AA4FF;
    private LinearLayout root;
    private int tab;
    private EditText preview;
    private boolean replaying;
    private final Runnable replay = this::replay;
    private LinearLayout tabs, page;
    private static final String[] TABS = {"Typing", "Trail", "Particles", "Caret"};

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        if (Build.VERSION.SDK_INT >= 31) {
            try { accent = getColor(android.R.color.system_accent1_200); } catch (Throwable ignored) { }
        }
        if (getActionBar() != null) getActionBar().hide();
        getWindow().getDecorView().setBackgroundColor(BG);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        if (getActionBar() != null) getActionBar().hide();
        try {
            getWindow().setStatusBarColor(BG);
            getWindow().setNavigationBarColor(BG);
        } catch (Throwable ignored) { }

        Store.init(this);
        Config.applyFrom(getSharedPreferences(Config.PREFS, MODE_PRIVATE));

        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setOnApplyWindowInsetsListener((v, in) -> {
            v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                    in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            return in;
        });
        setContentView(screen);

        // pinned: header, preview, tabs
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(px(18), px(12), px(18), 0);
        screen.addView(root, new LinearLayout.LayoutParams(-1, -2));
        header();

        EditText tryBox = new FxEditText(this);
        preview = tryBox;
        tryBox.setHint("Type or delete to preview…");
        tryBox.setHintTextColor(MUTED);
        tryBox.setTextColor(TEXT);
        tryBox.setTextSize(17);
        tryBox.setInputType(InputType.TYPE_CLASS_TEXT);
        tryBox.setBackground(round(CARD, 14, STROKE));
        tryBox.setPadding(px(14), px(14), px(56), px(14));
        android.widget.FrameLayout box = new android.widget.FrameLayout(this);
        box.addView(tryBox, new android.widget.FrameLayout.LayoutParams(-1, -2));
        TextView play = text("▶", 18, accent);
        play.setGravity(Gravity.CENTER);
        play.setContentDescription("Play preview");
        play.setOnClickListener(v -> replay());
        box.addView(play, new android.widget.FrameLayout.LayoutParams(px(48), px(48),
                Gravity.END | Gravity.CENTER_VERTICAL));
        root.addView(box, new LinearLayout.LayoutParams(-1, -2));

        tabs = new LinearLayout(this);
        tabs.setPadding(0, px(10), 0, px(10));
        root.addView(tabs);

        // scrolling settings
        ScrollView scroll = new ScrollView(this);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(px(18), 0, px(18), px(24));
        scroll.addView(page, new ViewGroup.LayoutParams(-1, -2));
        screen.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        if (b != null) tab = b.getInt("tab");
        showTab();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
    }

    private void showTab() {
        tabs.removeAllViews();
        for (int i = 0; i < TABS.length; i++) {
            final int n = i;
            chipButton(tabs, TABS[i], i == tab, () -> { tab = n; showTab(); });
        }
        page.removeAllViews();
        LinearLayout c = card();
        if (tab == 0) {
            toggle(c, "Typing animation", "typing_anim");
            slider(c, "Duration", "type_duration", 100, 600, 10, 280, true, v -> Math.round(v) + " ms");
            slider(c, "Start size", "type_start_scale", 0.2f, 1f, 0.05f, 0.45f, false, v -> pct(v));
            slider(c, "Start drop", "type_drop_dp", 0, 20, 1, 9, false, v -> Math.round(v) + " dp");
            slider(c, "Start opacity", "type_start_alpha", 0, 1, 0.05f, 0.3f, false, v -> pct(v));
            slider(c, "Opacity speed", "type_alpha_speed", 0.5f, 3f, 0.1f, 1.1f, false, v -> f1(v) + "x");
            slider(c, "Bounce", "type_overshoot", 0, 3, 0.1f, 1.2f, false, v -> f1(v));
        } else if (tab == 1) {
            toggle(c, "Ghost trail", "trail_on");
            slider(c, "Ghost count", "trail_ghosts", 1, 6, 1, 3, true, v -> String.valueOf(Math.round(v)));
            slider(c, "Ghost opacity", "trail_alpha", 0, 1, 0.05f, 0.35f, false, v -> pct(v));
            c.addView(text("The trail needs Typing animation turned on.", 12, MUTED));
        } else if (tab == 2) {
            toggle(c, "Deletion particles", "delete_particles");
            slider(c, "Per letter", "particles_per_char", 0, 16, 1, 7, true, v -> String.valueOf(Math.round(v)));
            slider(c, "Speed", "particle_speed", 10, 100, 5, 45, false, v -> Math.round(v) + " dp/s");
            choice(c, "Shape", "particle_shape", "Dots", "Squares", "Sparks");
            choice(c, "Color", "particle_color", "Text", "Accent", "Rainbow");
        } else {
            toggle(c, "Smooth caret", "smooth_caret");
        }

        dim(c);

        LinearLayout pr = new LinearLayout(this);
        pr.setPadding(0, 0, 0, px(10));
        page.addView(pr);
        chipButton(pr, "Presets", false, this::presetMenu);

        LinearLayout reset = new LinearLayout(this);
        page.addView(reset);
        chipButton(reset, "Reset to defaults", false, () -> new AlertDialog.Builder(this)
                .setTitle("Reset all settings?")
                .setMessage("Your current values will be lost.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Reset", (d, w) -> { Store.clear(); recreate(); })
                .show());

        LinearLayout info = new LinearLayout(this);
        info.setPadding(0, px(10), 0, 0);
        page.addView(info);
        chipButton(info, "About", false, this::about);

        TextView credit = text("Made by: Jeyemz ✦", 13, accent);
        credit.setGravity(Gravity.CENTER);
        credit.setLetterSpacing(0.05f);
        credit.setPadding(0, px(22), 0, 0);
        page.addView(credit, new LinearLayout.LayoutParams(-1, -2));
    }

    /** Types a sample word into the preview, then deletes it, without opening the keyboard. */
    private void replay() {
        if (replaying) return;
        replaying = true;
        final boolean hadFocus = preview.hasFocus();
        if (!hadFocus) {
            preview.setShowSoftInputOnFocus(false);
            preview.requestFocus();
        }
        final String word = "TypeFx";
        final int base = preview.length();
        preview.setSelection(base);
        for (int i = 0; i < word.length(); i++) {
            final int n = i;
            preview.postDelayed(() -> preview.getText().append(word.charAt(n)), 150L + 140L * i);
        }
        for (int i = 0; i < word.length(); i++) {
            preview.postDelayed(() -> {
                int len = preview.length();
                if (len > base) preview.getText().delete(len - 1, len);
            }, 1500L + 140L * i);
        }
        preview.postDelayed(() -> {
            if (!hadFocus) {
                preview.clearFocus();
                preview.setShowSoftInputOnFocus(true);
            }
            replaying = false;
        }, 2800L);
    }

    private static final String[] INTS = {"type_duration", "trail_ghosts", "particles_per_char", "particle_shape", "particle_color"};
    private static final String[] FLOATS = {"type_start_scale", "type_drop_dp", "type_start_alpha",
            "type_alpha_speed", "type_overshoot", "trail_alpha", "particle_speed"};
    private static final String[] BOOLS = {"typing_anim", "trail_on", "delete_particles", "smooth_caret"};
    private static final int[] INT_DEF = {280, 3, 7, 0, 0};
    private static final float[] FLOAT_DEF = {0.45f, 9f, 0.3f, 1.1f, 1.2f, 0.35f, 45f};

    private static final int REQ_SAVE = 1, REQ_LOAD = 2;

    /** Saves to a file you pick in internal storage, so no storage permission is needed. */
    private void savePreset() {
        startActivityForResult(new android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(android.content.Intent.CATEGORY_OPENABLE)
                .setType("application/json")
                .putExtra(android.content.Intent.EXTRA_TITLE, "typefx-preset.json"), REQ_SAVE);
    }

    private void loadPreset() {
        startActivityForResult(new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(android.content.Intent.CATEGORY_OPENABLE)
                .setType("*/*"), REQ_LOAD);
    }

    @Override
    protected void onActivityResult(int req, int result, android.content.Intent data) {
        super.onActivityResult(req, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        try {
            if (req == REQ_SAVE) writePreset(data.getData());
            else if (req == REQ_LOAD) readPreset(data.getData());
        } catch (Exception e) {
            Toast.makeText(this, req == REQ_SAVE ? "Couldn't save preset" : "Not a valid TypeFx preset",
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void writePreset(android.net.Uri uri) throws Exception {
        org.json.JSONObject o = new org.json.JSONObject();
        for (int i = 0; i < INTS.length; i++) o.put(INTS[i], Store.getInt(INTS[i], INT_DEF[i]));
        for (int i = 0; i < FLOATS.length; i++) o.put(FLOATS[i], (double) Store.getFloat(FLOATS[i], FLOAT_DEF[i]));
        for (String k : BOOLS) o.put(k, Store.getBoolean(k, true));
        try (java.io.OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
            out.write(o.toString(2).getBytes("UTF-8"));
        }
        Toast.makeText(this, "Preset saved", Toast.LENGTH_SHORT).show();
    }

    private void readPreset(android.net.Uri uri) throws Exception {
        java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
        try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0) {
                buf.write(b, 0, n);
                if (buf.size() > 65536) throw new java.io.IOException("too big");
            }
        }
        org.json.JSONObject o = new org.json.JSONObject(buf.toString("UTF-8"));
        if (!o.has("type_duration")) throw new IllegalArgumentException("not a preset");
        for (int i = 0; i < INTS.length; i++) Store.putInt(INTS[i], o.optInt(INTS[i], INT_DEF[i]));
        for (int i = 0; i < FLOATS.length; i++) Store.putFloat(FLOATS[i], (float) o.optDouble(FLOATS[i], FLOAT_DEF[i]));
        for (String k : BOOLS) Store.putBoolean(k, o.optBoolean(k, true));
        showTab();
        replay();
        Toast.makeText(this, "Preset loaded", Toast.LENGTH_SHORT).show();
    }

    private void presetMenu() {
        String[] items = {"Subtle", "Bouncy", "Chaos", "Save Preset", "Load Preset"};
        new AlertDialog.Builder(this)
                .setTitle("Presets")
                .setItems(items, (d, which) -> {
                    if (which == 0) preset(180, 0.8f, 3, 0.3f, 1, 0.2f, 4);
                    else if (which == 1) preset(350, 0.45f, 14, 2.4f, 3, 0.35f, 7);
                    else if (which == 2) preset(500, 0.2f, 20, 3f, 6, 0.8f, 16);
                    else if (which == 3) savePreset();
                    else loadPreset();
                })
                .show();
    }

    /** Fades a card's settings when its switch, or the master switch, is off. */
    private void dim(LinearLayout card) {
        String[] keys = {"typing_anim", "trail_on", "delete_particles", "smooth_caret"};
        boolean master = Store.getBoolean("enabled", true);
        boolean on = master && Store.getBoolean(keys[tab], true)
                && (tab != 1 || Store.getBoolean("typing_anim", true));
        card.getChildAt(0).setAlpha(master ? 1f : 0.4f);
        for (int i = 1; i < card.getChildCount(); i++) card.getChildAt(i).setAlpha(on ? 1f : 0.4f);
    }

    private void preset(int ms, float size, float drop, float bounce, int ghosts, float alpha, int particles) {
        Store.putBoolean("typing_anim", true);
        Store.putBoolean("trail_on", true);
        Store.putBoolean("delete_particles", true);
        Store.putInt("type_duration", ms);
        Store.putFloat("type_start_scale", size);
        Store.putFloat("type_drop_dp", drop);
        Store.putFloat("type_overshoot", bounce);
        Store.putInt("trail_ghosts", ghosts);
        Store.putFloat("trail_alpha", alpha);
        Store.putInt("particles_per_char", particles);
        showTab();
        replay();
        Toast.makeText(this, "Preset applied", Toast.LENGTH_SHORT).show();
    }

    private void choice(LinearLayout card, String label, String key, String... options) {
        TextView t = text(label, 15, TEXT);
        t.setPadding(0, px(10), 0, px(8));
        card.addView(t);
        LinearLayout row = new LinearLayout(this);
        card.addView(row);
        int current = Store.getInt(key, 0);
        for (int i = 0; i < options.length; i++) {
            final int n = i;
            chipButton(row, options[i], i == current, () -> {
                Store.putInt(key, n);
                showTab();
                replay();
            });
        }
    }

    private void about() {
        String version = "?";
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        new AlertDialog.Builder(this)
                .setTitle("About TypeFx")
                .setMessage("Version " + version + "\nTyping effects for your text fields.\n\nMade by: Jeyemz")
                .setPositiveButton("Close", null)
                .show();
    }

    private void chipButton(LinearLayout row, String s, boolean selected, Runnable action) {
        TextView t = text(s, 14, selected ? BG : accent);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, px(11), 0, px(11));
        t.setBackground(round(selected ? accent : CARD, 14, selected ? 0 : STROKE));
        t.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.setMargins(px(3), 0, px(3), 0);
        row.addView(t, lp);
    }

    // ------------------------------------------------------------------ pieces

    private void header() {
        TextView title = text("TypeFx", 26, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.getPaint().setShader(new LinearGradient(0, 0, title.getPaint().measureText("TypeFx"), 0,
                accent, 0xFFFF8FD1, Shader.TileMode.CLAMP));
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout holder = new LinearLayout(this);
        holder.addView(title);
        top.addView(holder, new LinearLayout.LayoutParams(0, -2, 1f));
        FxSwitch master = new FxSwitch(this, accent);
        master.setContentDescription("Enable TypeFx");
        master.setChecked(Store.getBoolean("enabled", true), false);
        master.setOnChange(on -> {
            Store.putBoolean("enabled", on);
            // page is null only while the screen is still being built
            if (page != null && page.getChildCount() > 0) dim((LinearLayout) page.getChildAt(0));
        });
        top.addView(master);
        root.addView(top);

        final TextView chip = text("", 12, 0xFF7DDC9B);
        final TextView how = text("LSPosed › Modules › TypeFx: enable and tick your apps, then force-stop them once.", 12, MUTED);
        Runnable update = () -> {
            updateChip(chip);
            how.setVisibility(Store.connected() ? View.GONE : View.VISIBLE);
        };
        update.run();
        Store.setListener(update);
        chip.setPadding(px(12), px(5), px(12), px(5));
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, -2);
        cl.setMargins(0, px(6), 0, px(8));
        root.addView(chip, cl);
        how.setPadding(0, 0, 0, px(8));
        root.addView(how);
    }

    private void updateChip(TextView chip) {
        boolean on = Store.connected();
        chip.setText(on ? "●  Connected to LSPosed" : "●  Not connected: enable TypeFx in LSPosed, then reopen this app");
        chip.setTextColor(on ? 0xFF7DDC9B : 0xFFFFC266);
        chip.setBackground(round(on ? 0x221F9D55 : 0x22FFA726, 20, 0));
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(CARD, 22, STROKE));
        c.setPadding(px(16), px(10), px(16), px(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = px(14);
        page.addView(c, lp);
        return c;
    }

    private void toggle(LinearLayout parent, String name, final String key) {
        final boolean def = true;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, px(8), 0, px(8));
        TextView t = text(name, 16, TEXT);
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        final FxSwitch s = new FxSwitch(this, accent);
        s.setChecked(Store.getBoolean(key, def), false);
        s.setOnChange(on -> {
            Store.putBoolean(key, on);
            dim(parent);
        });
        row.addView(s);
        row.setOnClickListener(v -> s.performClick());
        parent.addView(row);
    }

    private interface Fmt2 { String f(float v); }

    private void slider(LinearLayout parent, final String name, final String key, float min, float max,
                        float step, final float def, final boolean isInt, final Fmt2 fmt) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, px(10), 0, 0);
        TextView n = text(name, 15, TEXT);
        row.addView(n, new LinearLayout.LayoutParams(0, -2, 1f));
        final TextView val = text("", 14, accent);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(val);
        parent.addView(row);

        final FxSlider sl = new FxSlider(this, accent, min, max, step, v -> fmt.f(v));
        float cur = isInt ? Store.getInt(key, (int) def) : Store.getFloat(key, def);
        sl.setValue(cur);
        val.setText(fmt.f(sl.getValue()));
        sl.setListener((v, fromUser) -> {
            val.setText(fmt.f(v));
            if (!fromUser) return;
            if (isInt) Store.putInt(key, Math.round(v));
            else Store.putFloat(key, v);
            preview.removeCallbacks(replay);
            preview.postDelayed(replay, 600);
        });
        parent.addView(sl, new LinearLayout.LayoutParams(-1, -2));
    }

    // ----------------------------------------------------------------- helpers

    private TextView text(String s, float sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private GradientDrawable round(int fill, float radiusDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radiusDp * dp);
        if (stroke != 0) g.setStroke(Math.max(1, px(1)), stroke);
        return g;
    }

    private int px(float v) { return Math.round(v * dp); }

    private static String pct(float v) { return Math.round(v * 100) + "%"; }

    private static String f1(float v) { return String.format(Locale.US, "%.1f", v); }
}
