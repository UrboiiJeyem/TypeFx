package com.jeyemz.typefx;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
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
    private EditText preview;
    private boolean replaying;
    private final Runnable replay = this::replay;

    private boolean motion = true;          // false when the phone has animations turned off
    private int pageIdx = 0;                // 0 Effects, 1 Apps, 2 Diagnostics, 3 More
    private int openSection = -1;           // which effect card is expanded (-1 = none)
    private final View[] pages = new View[4];

    // effects page
    private LinearLayout sections;
    private ScrollView effectsScroll;
    private FrameLayout chipBar;
    private View chipIndicator;
    private final TextView[] chips = new TextView[4];
    private final View[] cards4 = new View[4];
    private final View[] bodies = new View[4];
    private final View[] chevrons = new View[4];

    // apps + diagnostics pages
    private LinearLayout appsBox, diagBox;
    private boolean diagLoaded;
    private Rep lastRep;

    // header + navigation
    private GlowView glow;
    private AuraView aura;      // r56: slow drifting colour behind the whole app
    private LinearLayout headerCol;
    private int statusH;
    private FrameLayout navFrame;
    private View navIndicator;
    private final android.widget.ImageView[] navItems = new android.widget.ImageView[4];

    private static final String[] SECTION_NAMES = {"Typing", "Trail", "Particles", "Caret"};
    private static final String[] SECTION_SUB = {
            "Letters pop in as you type",
            "Ghost copies that follow new letters",
            "A burst when you delete text",
            "The cursor glides between letters"};
    private static final String[] SECTION_KEY = {"typing_anim", "trail_on", "delete_particles", "smooth_caret"};
    private static final int[] SECTION_ICON = {Icon.TYPE, Icon.TRAIL, Icon.PARTICLES, Icon.CARET};
    private static final String[] NAV_NAMES = {"Effects", "Apps", "Diagnostics", "More"};
    private static final int[] NAV_ICON = {Icon.SPARKLE, Icon.APPS, Icon.PULSE, Icon.PRESETS};

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        if (Build.VERSION.SDK_INT >= 31) {
            try { accent = getColor(android.R.color.system_accent1_200); } catch (Throwable ignored) { }
        }
        motion = animationsOn();
        requestHighRefresh();
        try {
            int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
            if (id > 0) statusH = getResources().getDimensionPixelSize(id);
        } catch (Throwable ignored) { }
        if (getActionBar() != null) getActionBar().hide();
        getWindow().getDecorView().setBackgroundColor(BG);
        try {
            // draw behind the status bar so the header glow runs up into the notch area
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
            getWindow().setNavigationBarColor(BG);
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        } catch (Throwable ignored) { }

        Store.init(this);
        Config.applyFrom(getSharedPreferences(Config.PREFS, MODE_PRIVATE));
        if (b != null) {
            openSection = b.getInt("tab", -1);
            pageIdx = b.getInt("page", 0);
        }

        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setOnApplyWindowInsetsListener((v, in) -> {
            v.setPadding(in.getSystemWindowInsetLeft(), 0,
                    in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            if (headerCol != null && statusH == 0) {
                headerCol.setPadding(px(18), px(12) + in.getSystemWindowInsetTop(), px(18), px(8));
            }
            return in;
        });
        // r56: the drifting colour sits behind every page, the screen content is drawn on top of it
        FrameLayout root = new FrameLayout(this);
        aura = new AuraView(this, accent, 0xFFFF8FD1, 0xFFB3C7F0, motion);
        root.addView(aura, new FrameLayout.LayoutParams(-1, -1));
        root.addView(screen, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        screen.addView(header(), new LinearLayout.LayoutParams(-1, -2));

        FrameLayout frame = new FrameLayout(this);
        screen.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1f));
        pages[0] = buildEffectsPage();
        pages[1] = buildAppsShell();
        pages[2] = buildDiagShell();
        pages[3] = buildMoreShell();
        for (View v : pages) {
            v.setVisibility(View.GONE);
            frame.addView(v, new FrameLayout.LayoutParams(-1, -1));
        }

        View nav = navBar();
        FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        np.bottomMargin = px(14);
        frame.addView(nav, np);
        if (motion) {
            nav.setAlpha(0f);
            nav.setTranslationY(px(70));
            nav.animate().alpha(1f).translationY(0f).setStartDelay(250).setDuration(500)
                    .setInterpolator(new OvershootInterpolator(0.8f)).start();
        }
        selectPage(pageIdx, false);
        if (pageIdx == 0) reveal(sections);
        // collect the diagnostics report in the background so the page is ready when opened
        screen.postDelayed(this::collectReport, 900);
        screen.postDelayed(() -> {
            long last = appPrefs().getLong("upd_last", 0);
            if (appPrefs().getBoolean("auto_update", true) && System.currentTimeMillis() - last > 12L * 3600_000L) {
                checkUpdates(false);
            }
        }, 2500);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", openSection);
        out.putInt("page", pageIdx);
    }

    /** Asks for the display's highest refresh rate (120 Hz where the phone has it). */
    private void requestHighRefresh() {
        try {
            android.view.Display d = getWindowManager().getDefaultDisplay();
            android.view.Display.Mode cur = d.getMode();
            float best = 60f;
            for (android.view.Display.Mode m : d.getSupportedModes()) {
                if (m.getPhysicalWidth() == cur.getPhysicalWidth() && m.getPhysicalHeight() == cur.getPhysicalHeight()) {
                    best = Math.max(best, m.getRefreshRate());
                }
            }
            android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.preferredRefreshRate = best;
            getWindow().setAttributes(lp);
        } catch (Throwable ignored) { }
    }

    @Override
    protected void onResume() {
        super.onResume();
        requestHighRefresh();
        if (glow != null) glow.run(true);
        if (aura != null) aura.run(true);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (glow != null) glow.run(false);
        if (aura != null) aura.run(false);
    }

    private boolean animationsOn() {
        try {
            return android.provider.Settings.Global.getFloat(getContentResolver(),
                    android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f;
        } catch (Throwable t) {
            return true;
        }
    }

    /** Gentle squish on touch with a springy release, for anything tappable. */
    private void pressable(View v) {
        v.setOnTouchListener((x, e) -> {
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    x.animate().scaleX(0.97f).scaleY(0.97f).setStartDelay(0).setDuration(90).start();
                    break;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    x.animate().scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(260)
                            .setInterpolator(new OvershootInterpolator(2.4f)).start();
                    break;
                default:
                    break;
            }
            return false;
        });
    }

    private void tick(View v) {
        try { v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); } catch (Throwable ignored) { }
    }

    /** Fades and slides a container's children in, one after another. */
    private void reveal(ViewGroup g) { reveal(g, 0); }

    private void reveal(ViewGroup g, int from) {
        if (!motion) return;
        for (int i = from; i < g.getChildCount(); i++) {
            View v = g.getChildAt(i);
            float a = v.getAlpha();
            v.setAlpha(0f);
            v.setTranslationY(px(18));
            v.animate().alpha(a).translationY(0f).setStartDelay(Math.min(i - from, 9) * 55L).setDuration(380)
                    .setInterpolator(new DecelerateInterpolator(1.6f)).withLayer().start();
        }
    }

    // ------------------------------------------------------------------ pages

    private void selectPage(final int idx, boolean animate) {
        final int from = pageIdx;
        pageIdx = idx;
        moveNav(idx, animate);
        if (idx == 1) buildAppsPage(false);
        if (idx == 2 && !diagLoaded) loadDiagnostics();
        final boolean fancy = animate && motion && from != idx;
        for (int i = 0; i < pages.length; i++) {
            final View v = pages[i];
            v.animate().cancel();
            if (i == idx) {
                v.setVisibility(View.VISIBLE);
                if (fancy) {
                    // fade-through: wait for the old page to leave, then rise in with a soft scale
                    v.setAlpha(0f);
                    v.setScaleX(0.97f);
                    v.setScaleY(0.97f);
                    v.setTranslationY(px(10));
                    v.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setStartDelay(45).setDuration(260)
                            .setInterpolator(new DecelerateInterpolator(1.8f)).withLayer().start();
                } else {
                    v.setAlpha(1f);
                    v.setScaleX(1f);
                    v.setScaleY(1f);
                    v.setTranslationY(0f);
                }
            } else if (v.getVisibility() == View.VISIBLE) {
                if (fancy) {
                    v.animate().alpha(0f).scaleX(0.98f).scaleY(0.98f).setStartDelay(0).setDuration(80)
                            .setInterpolator(new android.view.animation.LinearInterpolator()).withLayer()
                            .withEndAction(() -> {
                                if (pages[pageIdx] != v) v.setVisibility(View.GONE);
                            }).start();
                } else {
                    v.setVisibility(View.GONE);
                }
            }
        }
    }

    /** Small floating pill with one icon per page. */
    private View navBar() {
        navFrame = new FrameLayout(this);
        navFrame.setBackground(round(0xF2181C24, 30, ROW_LINE));
        navFrame.setPadding(px(6), px(6), px(6), px(6));
        navFrame.setElevation(px(10));
        navIndicator = new FillView(this);
        navIndicator.setBackground(round((accent & 0x00FFFFFF) | 0x38000000, 24, 0));
        navFrame.addView(navIndicator, new FrameLayout.LayoutParams(0, -1));
        LinearLayout row = new LinearLayout(this);
        for (int i = 0; i < 4; i++) {
            final int n = i;
            android.widget.ImageView t = new android.widget.ImageView(this);
            t.setScaleType(android.widget.ImageView.ScaleType.CENTER);
            t.setContentDescription(NAV_NAMES[i]);
            t.setOnClickListener(v -> { if (pageIdx != n) selectPage(n, true); });   // for accessibility
            t.setOnTouchListener((x, e) -> {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        x.animate().scaleX(0.9f).scaleY(0.9f).setStartDelay(0).setDuration(80).start();
                        if (pageIdx != n) {
                            tick(x);
                            selectPage(n, true);   // switch immediately on touch
                        }
                        break;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        x.animate().scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(240)
                                .setInterpolator(new OvershootInterpolator(2.4f)).start();
                        break;
                    default:
                        break;
                }
                return true;
            });
            navItems[i] = t;
            row.addView(t, new LinearLayout.LayoutParams(px(64), px(46)));
        }
        navFrame.addView(row, new FrameLayout.LayoutParams(-2, -2));
        navFrame.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> moveNav(pageIdx, false));
        paintNav(pageIdx);
        return navFrame;
    }

    private void paintNav(int idx) {
        for (int i = 0; i < 4; i++) {
            navItems[i].setImageDrawable(new Icon(NAV_ICON[i], i == idx ? accent : MUTED, px(24)));
        }
    }

    private void moveNav(int idx, boolean animate) {
        paintNav(idx);
        int w = (navFrame.getWidth() - navFrame.getPaddingLeft() - navFrame.getPaddingRight()) / 4;
        if (w <= 0) return;
        ViewGroup.LayoutParams lp = navIndicator.getLayoutParams();
        if (lp.width != w) {
            lp.width = w;
            navIndicator.setLayoutParams(lp);
        }
        if (animate && motion) {
            navIndicator.animate().translationX(idx * w).setDuration(300)
                    .setInterpolator(new OvershootInterpolator(0.9f)).start();
        } else {
            navIndicator.animate().cancel();
            navIndicator.setTranslationX(idx * w);
        }
    }

    // ----------------------------------------------------------- effects page

    private View buildEffectsPage() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(px(18), px(4), px(18), 0);

        EditText tryBox = new FxEditText(this);
        preview = tryBox;
        tryBox.setHint("Type or delete to preview…");
        tryBox.setHintTextColor(MUTED);
        tryBox.setTextColor(TEXT);
        tryBox.setTextSize(19);
        tryBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        tryBox.setMinLines(2);                       // r48: two lines
        tryBox.setMaxLines(2);
        tryBox.setGravity(Gravity.TOP | Gravity.START);
        tryBox.setBackground(round(CARD, 14, STROKE));
        tryBox.setPadding(px(14), px(16), px(56), px(16));
        FrameLayout box = new FrameLayout(this);
        box.addView(tryBox, new FrameLayout.LayoutParams(-1, -2));
        TextView play = text("▶", 18, accent);
        play.setGravity(Gravity.CENTER);
        play.setContentDescription("Play preview");
        play.setOnClickListener(v -> { tick(v); replay(); });
        pressable(play);
        box.addView(play, new FrameLayout.LayoutParams(px(48), px(48), Gravity.END | Gravity.TOP));
        p.addView(box, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, -2);
        cl.setMargins(0, px(12), 0, px(10));
        buildChipBar();      // r47: still built because opening a card updates it, but no longer shown (the cards do the same job)
        p.addView(buildStyleRow(), cl);

        effectsScroll = new ScrollView(this);
        effectsScroll.setVerticalScrollBarEnabled(false);
        sections = new LinearLayout(this);
        sections.setOrientation(LinearLayout.VERTICAL);
        sections.setPadding(0, 0, 0, px(100));
        effectsScroll.addView(sections, new ViewGroup.LayoutParams(-1, -2));
        p.addView(effectsScroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        buildSections();
        return p;
    }

    // r48: the four styles under the preview: duration, start size, drop, bounce, ghosts, ghost alpha, particles
    private static final String[] STYLE_NAMES = {"Subtle", "Default", "Bouncy", "Chaos"};
    private static final float[][] STYLES = {
            {180, 0.8f, 3, 0.3f, 1, 0.2f, 4},
            {280, 0.45f, 9, 1.2f, 3, 0.35f, 7},
            {350, 0.45f, 14, 2.4f, 3, 0.35f, 7},
            {500, 0.2f, 20, 3f, 6, 0.8f, 16}};
    private final TextView[] styleChips = new TextView[4];

    /** Which style the current settings are exactly, or -1 when they have been changed by hand. */
    private int matchStyle() {
        if (!Store.getBoolean("typing_anim", true) || !Store.getBoolean("trail_on", true)
                || !Store.getBoolean("delete_particles", true)) return -1;
        float[] cur = {Store.getInt("type_duration", 280), Store.getFloat("type_start_scale", 0.45f),
                Store.getFloat("type_drop_dp", 9f), Store.getFloat("type_overshoot", 1.2f),
                Store.getInt("trail_ghosts", 3), Store.getFloat("trail_alpha", 0.35f),
                Store.getInt("particles_per_char", 7)};
        for (int i = 0; i < STYLES.length; i++) {
            boolean same = true;
            for (int k = 0; k < cur.length && same; k++) same = Math.abs(cur[k] - STYLES[i][k]) < 0.02f;
            if (same) return i;
        }
        return -1;
    }

    /** Fills the chip of the style that is active right now. */
    private void paintStyle() {
        if (styleChips[0] == null) return;
        int cur = matchStyle();
        for (int i = 0; i < styleChips.length; i++) {
            boolean sel = i == cur;
            styleChips[i].setTextColor(sel ? BG : accent);
            styleChips[i].setBackground(sel ? round(accent, 12, 0) : null);
        }
    }

    private void doStyle(int n) {
        float[] v = STYLES[n];
        preset((int) v[0], v[1], v[2], v[3], (int) v[4], v[5], (int) v[6]);
    }

    private void applyStyle(final int n) {
        int cur = matchStyle();
        if (cur == n) return;                       // already this one
        if (cur >= 0) { doStyle(n); return; }       // still one of the built-in looks: switching loses nothing
        cardDialog("Apply " + STYLE_NAMES[n] + "?",
                msgBox("This replaces the effect settings you changed. "
                        + "To keep a copy first, use More > Presets > Save preset."),
                new String[]{"Cancel", "Apply"}, new Runnable[]{null, () -> doStyle(n)}, 1, null);
    }

    /** One-tap styles under the preview: the same presets as More > Presets, plus the default look. */
    private View buildStyleRow() {
        LinearLayout row = new LinearLayout(this);
        row.setBackground(round(CARD, 16, STROKE));
        row.setPadding(px(4), px(4), px(4), px(4));
        for (int i = 0; i < STYLE_NAMES.length; i++) {
            final int n = i;
            TextView t = text(STYLE_NAMES[i], 13.5f, accent);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setPadding(0, px(9), 0, px(9));
            t.setOnClickListener(v -> { tick(v); applyStyle(n); });
            pressable(t);
            styleChips[i] = t;
            row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        paintStyle();
        return row;
    }

    private View buildChipBar() {
        chipBar = new FrameLayout(this);
        chipBar.setBackground(round(CARD, 16, STROKE));
        chipBar.setPadding(px(4), px(4), px(4), px(4));
        chipIndicator = new FillView(this);
        chipIndicator.setBackground(round(accent, 12, 0));
        chipBar.addView(chipIndicator, new FrameLayout.LayoutParams(0, -1));
        LinearLayout row = new LinearLayout(this);
        for (int i = 0; i < 4; i++) {
            final int n = i;
            TextView t = text(SECTION_NAMES[i], 13.5f, TEXT);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setPadding(0, px(9), 0, px(9));
            t.setOnClickListener(v -> { tick(v); setOpen(n, true, true); });
            pressable(t);
            chips[i] = t;
            row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        chipBar.addView(row, new FrameLayout.LayoutParams(-1, -2));
        chipBar.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> moveChip(openSection, false));
        return chipBar;
    }

    private void moveChip(int idx, boolean animate) {
        for (int i = 0; i < 4; i++) chips[i].setTextColor(i == idx ? BG : 0xFFC4CAD6);
        // no highlight while every card is closed
        float target = idx >= 0 ? 1f : 0f;
        if (animate && motion) chipIndicator.animate().alpha(target).setDuration(200).start();
        else chipIndicator.setAlpha(target);
        if (idx < 0) idx = 0;
        int w = (chipBar.getWidth() - chipBar.getPaddingLeft() - chipBar.getPaddingRight()) / 4;
        if (w <= 0) return;
        ViewGroup.LayoutParams lp = chipIndicator.getLayoutParams();
        if (lp.width != w) {
            lp.width = w;
            chipIndicator.setLayoutParams(lp);
        }
        if (animate && motion) {
            chipIndicator.animate().translationX(idx * w).setDuration(300)
                    .setInterpolator(new OvershootInterpolator(0.9f)).start();
        } else {
            chipIndicator.animate().cancel();
            chipIndicator.setTranslationX(idx * w);
        }
    }

    /** (Re)builds the four effect cards and the action rows, keeping the open card open. */
    private void buildSections() {
        sections.removeAllViews();
        for (int i = 0; i < 4; i++) {
            final int n = i;
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(round(CARD, 22, STROKE));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = px(12);
            sections.addView(card, lp);

            LinearLayout head = new LinearLayout(this);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setPadding(px(14), px(14), px(14), px(14));
            head.addView(tile(SECTION_ICON[i], null), new LinearLayout.LayoutParams(px(40), px(40)));
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.addView(text(SECTION_NAMES[i], 16, TEXT));
            TextView sub = text(SECTION_SUB[i], 12, MUTED);
            sub.setPadding(0, px(2), 0, 0);
            col.addView(sub);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -2, 1f);
            cp.setMargins(px(12), 0, px(10), 0);
            head.addView(col, cp);
            final FxSwitch sw = new FxSwitch(this, accent);
            sw.setChecked(Store.getBoolean(SECTION_KEY[i], true), false);
            sw.setOnChange(on -> {
                Store.putBoolean(SECTION_KEY[n], on);
                tick(sw);
                applyDim();
                preview.removeCallbacks(replay);
                preview.postDelayed(replay, 450);
            });
            head.addView(sw);
            android.widget.ImageView chev = new android.widget.ImageView(this);
            chev.setImageDrawable(new Icon(Icon.CHEVRON, MUTED, px(16)));
            LinearLayout.LayoutParams chp = new LinearLayout.LayoutParams(px(22), px(22));
            chp.setMargins(px(6), 0, 0, 0);
            head.addView(chev, chp);
            head.setOnClickListener(v -> { tick(v); setOpen(openSection == n ? -1 : n, true, openSection != n); });
            pressable(head);
            card.addView(head);

            LinearLayout body = new LinearLayout(this);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(px(16), 0, px(16), px(14));
            fillSection(n, body);
            card.addView(body, new LinearLayout.LayoutParams(-1, -2));

            cards4[i] = card;
            bodies[i] = body;
            chevrons[i] = chev;
        }

        // r51: the strength dial as a card of its own, same look as the effect cards (always open, no switch)
        LinearLayout sCard = new LinearLayout(this);
        strengthCard = sCard;
        sCard.setOrientation(LinearLayout.VERTICAL);
        sCard.setBackground(round(CARD, 22, STROKE));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.bottomMargin = px(12);
        sections.addView(sCard, slp);
        LinearLayout sHead = new LinearLayout(this);
        sHead.setGravity(Gravity.CENTER_VERTICAL);
        sHead.setPadding(px(14), px(14), px(14), px(2));
        sHead.addView(tile(Icon.PRESETS, null), new LinearLayout.LayoutParams(px(40), px(40)));
        LinearLayout sCol = new LinearLayout(this);
        sCol.setOrientation(LinearLayout.VERTICAL);
        sCol.addView(text("Strength", 16, TEXT));
        TextView sSub = text("Make every effect calmer or stronger", 12, MUTED);
        sSub.setPadding(0, px(2), 0, 0);
        sCol.addView(sSub);
        LinearLayout.LayoutParams scp = new LinearLayout.LayoutParams(0, -2, 1f);
        scp.setMargins(px(12), 0, 0, 0);
        sHead.addView(sCol, scp);
        sCard.addView(sHead);
        LinearLayout sBody = new LinearLayout(this);
        sBody.setOrientation(LinearLayout.VERTICAL);
        sBody.setPadding(px(16), 0, px(16), px(14));
        slider(sBody, "Level", "effect_strength", 0.5f, 1.5f, 0.1f, 1f, false, v -> Math.round(v * 100f) + "%");
        sCard.addView(sBody, new LinearLayout.LayoutParams(-1, -2));

        for (int i = 0; i < 4; i++) bodies[i].setTag(null);
        setOpen(openSection, false, false);
        applyDim();
    }

    private void fillSection(int i, LinearLayout c) {
        if (i == 0) {
            slider(c, "Duration", "type_duration", 100, 600, 10, 280, true, v -> Math.round(v) + " ms");
            slider(c, "Start size", "type_start_scale", 0.2f, 1f, 0.05f, 0.45f, false, v -> pct(v));
            slider(c, "Start drop", "type_drop_dp", 0, 20, 1, 9, false, v -> Math.round(v) + " dp");
            slider(c, "Start opacity", "type_start_alpha", 0, 1, 0.05f, 0.3f, false, v -> pct(v));
            slider(c, "Opacity speed", "type_alpha_speed", 0.5f, 3f, 0.1f, 1.1f, false, v -> f1(v) + "x");
            slider(c, "Bounce", "type_overshoot", 0, 3, 0.1f, 1.2f, false, v -> f1(v));
        } else if (i == 1) {
            slider(c, "Ghost count", "trail_ghosts", 1, 6, 1, 3, true, v -> String.valueOf(Math.round(v)));
            slider(c, "Ghost opacity", "trail_alpha", 0, 1, 0.05f, 0.35f, false, v -> pct(v));
            TextView n = text("The trail needs Typing animation turned on.", 12, MUTED);
            n.setPadding(0, px(10), 0, 0);
            c.addView(n);
        } else if (i == 2) {
            slider(c, "Per letter", "particles_per_char", 0, 16, 1, 7, true, v -> String.valueOf(Math.round(v)));
            slider(c, "Speed", "particle_speed", 10, 100, 5, 45, false, v -> Math.round(v) + " dp/s");
            choice(c, "Shape", "particle_shape", "Dots", "Squares", "Sparks");
            choice(c, "Color", "particle_color", "Text", "Accent", "Rainbow");
        } else {
            TextView n = text("Makes the blinking cursor glide from letter to letter instead of jumping. There is nothing to tune here, just switch it on or off.", 13, MUTED);
            n.setLineSpacing(0, 1.15f);
            c.addView(n);
        }
    }

    /** Opens one effect card (or none with -1), closing the others. */
    private void setOpen(int idx, boolean animate, boolean scrollTo) {
        openSection = idx;
        boolean anim = animate && motion;
        for (int i = 0; i < 4; i++) {
            boolean open = i == idx;
            cards4[i].setBackground(round(open ? 0xFF181D26 : CARD, 22,
                    open ? (accent & 0x00FFFFFF) | 0x70000000 : STROKE));
            animateBody(bodies[i], open, anim);
            chevrons[i].animate().rotation(open ? 90f : 0f).setDuration(anim ? 220 : 0).start();
        }
        moveChip(idx, anim);
        if (scrollTo && idx >= 0) {
            final int n = idx;
            effectsScroll.postDelayed(() -> effectsScroll.smoothScrollTo(0, Math.max(0, cards4[n].getTop() - px(4))),
                    anim ? 300 : 0);
        }
    }

    private void animateBody(final View body, final boolean open, boolean anim) {
        Object tag = body.getTag();
        if (tag instanceof Boolean && (Boolean) tag == open) return;
        body.setTag(open);
        final ViewGroup.LayoutParams lp = body.getLayoutParams();
        if (!anim) {
            lp.height = open ? ViewGroup.LayoutParams.WRAP_CONTENT : 0;
            body.setVisibility(open ? View.VISIBLE : View.GONE);
            body.setLayoutParams(lp);
            return;
        }
        int width = ((View) body.getParent()).getWidth();
        if (width <= 0) width = getResources().getDisplayMetrics().widthPixels - px(36);
        body.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int full = body.getMeasuredHeight();
        int from = open ? 0 : body.getHeight();
        int to = open ? full : 0;
        body.setVisibility(View.VISIBLE);
        lp.height = from;
        body.setLayoutParams(lp);
        ValueAnimator va = ValueAnimator.ofInt(from, to);
        va.setDuration(300);
        va.setInterpolator(new DecelerateInterpolator(1.4f));
        va.addUpdateListener(a -> {
            lp.height = (Integer) a.getAnimatedValue();
            body.setLayoutParams(lp);
        });
        va.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator an) {
                if (open) lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                else body.setVisibility(View.GONE);
                body.setLayoutParams(lp);
            }
        });
        va.start();
    }

    /** Fades a card's settings when its switch, or the master switch, is off. */
    private LinearLayout strengthCard;

    private void applyDim() {
        boolean master = Store.getBoolean("enabled", true);
        if (strengthCard != null) strengthCard.setAlpha(master ? 1f : 0.5f);
        for (int i = 0; i < 4; i++) {
            if (cards4[i] == null) continue;
            boolean on = Store.getBoolean(SECTION_KEY[i], true)
                    && (i != 1 || Store.getBoolean("typing_anim", true));
            bodies[i].setAlpha(on ? 1f : 0.4f);
            cards4[i].setAlpha(master ? 1f : 0.5f);
        }
    }

    /** Types a sample word into the preview, then deletes it, without opening the keyboard. */
    private void replay() {
        paintStyle();         // r48: sliders end up here a moment after a change, so the highlight follows them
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
        buildSections();
        replay();
        Toast.makeText(this, "Preset loaded", Toast.LENGTH_SHORT).show();
    }

    private void presetMenu() {
        final AlertDialog[] dl = new AlertDialog[1];
        LinearLayout box = dialogBox();
        LinearLayout styles = rowCard();
        addRow(styles, tile(Icon.SUBTLE, null), "Subtle", "Quick and gentle", null,
                () -> { dl[0].dismiss(); preset(180, 0.8f, 3, 0.3f, 1, 0.2f, 4); });
        addRow(styles, tile(Icon.BOUNCY, null), "Bouncy", "Playful drop with a bounce", null,
                () -> { dl[0].dismiss(); preset(350, 0.45f, 14, 2.4f, 3, 0.35f, 7); });
        addRow(styles, tile(Icon.CHAOS, null), "Chaos", "Big, wild, lots of particles", null,
                () -> { dl[0].dismiss(); preset(500, 0.2f, 20, 3f, 6, 0.8f, 16); });
        box.addView(styles);
        LinearLayout files = rowCard();
        addRow(files, tile(Icon.SAVE, null), "Save preset", "Export your settings to a file", null,
                () -> { dl[0].dismiss(); savePreset(); });
        addRow(files, tile(Icon.LOAD, null), "Load preset", "Import settings from a file", null,
                () -> { dl[0].dismiss(); loadPreset(); });
        box.addView(files);
        dl[0] = cardDialog("Presets", box, new String[]{"Close"}, new Runnable[]{null}, 0, null);
    }

    // ------------------------------------------------------- card rows used inside dialogs

    private static final int ROW_BG = 0xFF21252D;
    private static final int ROW_LINE = 0xFF2E333D;

    // r62: every dialog is a card with centred pill buttons instead of the plain text buttons in the corner

    /** A text message inside a card, as the body of a dialog. */
    private LinearLayout msgBox(String msg) {
        LinearLayout box = dialogBox();
        LinearLayout card = rowCard();
        card.setPadding(px(16), px(14), px(16), px(14));
        TextView t = text(msg, 14, TEXT);
        t.setLineSpacing(0f, 1.1f);
        card.addView(t);
        box.addView(card);
        return box;
    }

    /** One pill button: filled with the accent when it is the main action, a plain card otherwise. */
    private TextView dlgButton(String label, boolean primary) {
        TextView b = text(label, 15, primary ? BG : accent);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setPadding(px(36), px(12), px(36), px(12));
        b.setBackground(primary ? round(accent, 16, 0) : round(ROW_BG, 16, STROKE));
        pressable(b);
        return b;
    }

    /** Shows a dialog made of a title, the given card box and centred pill buttons (one or two). */
    private AlertDialog cardDialog(String title, LinearLayout box, String[] labels, final Runnable[] acts,
                                   int primary, android.content.DialogInterface.OnDismissListener onDismiss) {
        final AlertDialog[] dl = new AlertDialog[1];
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        for (int i = 0; i < labels.length; i++) {
            final Runnable act = acts[i];
            TextView b = dlgButton(labels[i], i == primary);
            b.setOnClickListener(v -> {
                dl[0].dismiss();
                if (act != null) act.run();
            });
            LinearLayout.LayoutParams lp = labels.length > 1
                    ? new LinearLayout.LayoutParams(0, -2, 1f) : new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(px(5), 0, px(5), 0);
            row.addView(b, lp);
        }
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = px(14);
        rlp.bottomMargin = px(10);
        box.addView(row, rlp);
        AlertDialog.Builder bd = new AlertDialog.Builder(this).setView(scroll(box));
        if (title != null) bd.setTitle(title);
        if (onDismiss != null) bd.setOnDismissListener(onDismiss);
        dl[0] = bd.create();
        dl[0].show();
        return dl[0];
    }

    private LinearLayout dialogBox() {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(px(18), px(6), px(18), px(2));
        return b;
    }

    private ScrollView scroll(View v) {
        ScrollView sv = new ScrollView(this);
        sv.addView(v);
        return sv;
    }

    private LinearLayout rowCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(ROW_BG, 18, ROW_LINE));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = px(10);
        c.setLayoutParams(lp);
        return c;
    }

    /** Rounded accent-tinted square holding an icon, or a letter when there is no icon. */
    // r54: "Made by" line with a drawn sparkle in front of it (crisp at any size, unlike the text glyph)
    private LinearLayout creditLine(int topDp, int bottomDp) {
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER);
        line.setPadding(0, px(topDp), 0, px(bottomDp));
        android.widget.ImageView star = new android.widget.ImageView(this);
        star.setImageDrawable(new SparkMark(accent));
        line.addView(star, new LinearLayout.LayoutParams(px(14), px(14)));
        TextView credit = text("Made by: Jeyemz", 13, accent);
        credit.setLetterSpacing(0.05f);
        credit.setPadding(px(7), 0, px(7), 0);
        line.addView(credit, new LinearLayout.LayoutParams(-2, -2));
        android.widget.ImageView star2 = new android.widget.ImageView(this);   // r55: second sparkle after the name
        star2.setImageDrawable(new SparkMark(accent));
        line.addView(star2, new LinearLayout.LayoutParams(px(14), px(14)));
        return line;
    }

    /** Filled four-point sparkle, same shape as the Sparkle icon. */
    private static final class SparkMark extends android.graphics.drawable.Drawable {
        private final Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path q = new android.graphics.Path();
        SparkMark(int color) { pt.setColor(color); pt.setStyle(Paint.Style.FILL); }
        @Override public void draw(Canvas c) {
            android.graphics.Rect b = getBounds();
            float u = Math.min(b.width(), b.height()) / 16f;
            c.save();
            c.translate(b.left, b.top);
            q.reset();
            q.moveTo(8 * u, 1f * u);
            q.quadTo(8.8f * u, 7.2f * u, 15f * u, 8 * u);
            q.quadTo(8.8f * u, 8.8f * u, 8 * u, 15f * u);
            q.quadTo(7.2f * u, 8.8f * u, 1f * u, 8 * u);
            q.quadTo(7.2f * u, 7.2f * u, 8 * u, 1f * u);
            c.drawPath(q, pt);
            c.restore();
        }
        @Override public void setAlpha(int a) { pt.setAlpha(a); }
        @Override public void setColorFilter(android.graphics.ColorFilter f) { pt.setColorFilter(f); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    /** The launcher icon's "TFx" mark (blue to pink gradient) drawn in code, for the About page. */
    private static final class LogoMark extends android.graphics.drawable.Drawable {
        private final Paint st = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fl = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path q = new android.graphics.Path();
        LogoMark() {
            st.setStyle(Paint.Style.STROKE);
            st.setStrokeCap(Paint.Cap.ROUND);
            st.setStrokeJoin(Paint.Join.ROUND);
            fl.setStyle(Paint.Style.FILL);
            LinearGradient g = new LinearGradient(30, 40, 78, 70, 0xFFB3C7F0, 0xFFFF8FD1, Shader.TileMode.CLAMP);
            st.setShader(g);
            fl.setShader(g);
        }
        @Override public void draw(Canvas c) {
            android.graphics.Rect b = getBounds();
            // the mark lives in x 28..80, y 28..74 of the 108 x 108 launcher canvas
            float sc = Math.min(b.width() / 52f, b.height() / 46f);
            c.save();
            c.translate(b.left + (b.width() - 52f * sc) / 2f, b.top + (b.height() - 46f * sc) / 2f);
            c.scale(sc, sc);
            c.translate(-28f, -28f);
            st.setStrokeWidth(7f);
            c.drawLine(33, 40, 51, 40, st);
            c.drawLine(42, 40, 42, 70, st);
            st.setStrokeWidth(5.5f);
            q.reset(); q.moveTo(56, 70); q.lineTo(56, 48); q.lineTo(66, 48);
            c.drawPath(q, st);
            c.drawLine(56, 58, 63, 58, st);
            st.setStrokeWidth(4.5f);
            c.drawLine(66, 60, 76, 70, st);
            c.drawLine(76, 60, 66, 70, st);
            c.drawCircle(63f, 36f, 2.8f, fl);
            c.drawCircle(71f, 43f, 2.1f, fl);
            c.drawCircle(74f, 32f, 1.6f, fl);
            c.restore();
        }
        @Override public void setAlpha(int a) { st.setAlpha(a); fl.setAlpha(a); }
        @Override public void setColorFilter(android.graphics.ColorFilter f) { st.setColorFilter(f); fl.setColorFilter(f); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    private View tile(int icon, String letter) {
        int bg = (accent & 0x00FFFFFF) | 0x26000000;
        if (icon != 0) {
            android.widget.ImageView v = new android.widget.ImageView(this);
            v.setScaleType(android.widget.ImageView.ScaleType.CENTER);
            v.setImageDrawable(new Icon(icon, accent, px(20)));
            v.setBackground(round(bg, 12, 0));
            return v;
        }
        TextView t = text(letter == null ? "?" : letter, 17, accent);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setBackground(round(bg, 12, 0));
        return t;
    }

    private void addRow(LinearLayout card, View tile, String title, String sub, View trailing, Runnable click) {
        if (card.getChildCount() > 0) {
            View d = new View(this);
            d.setBackgroundColor(ROW_LINE);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, Math.max(1, px(1)));
            dl.setMargins(px(14), 0, px(14), 0);
            card.addView(d, dl);
        }
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(14), px(12), px(14), px(12));
        row.addView(tile, new LinearLayout.LayoutParams(px(40), px(40)));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView tt = text(title, 15, TEXT);
        tt.setSingleLine(true);
        tt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(tt);
        if (sub != null) {
            TextView st = text(sub, 12, MUTED);
            st.setPadding(0, px(2), 0, 0);
            col.addView(st);
        }
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, -2, 1f);
        cl.setMargins(px(12), 0, px(10), 0);
        row.addView(col, cl);
        if (trailing != null) row.addView(trailing);
        if (click != null) {
            row.setClickable(true);
            row.setOnClickListener(v -> click.run());
            pressable(row);
        }
        card.addView(row);
    }

    private View chevron() {
        android.widget.ImageView v = new android.widget.ImageView(this);
        v.setImageDrawable(new Icon(Icon.CHEVRON, MUTED, px(16)));
        return v;
    }

    private TextView pill(String s, int color) {
        TextView t = text(s, 11.5f, color);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setSingleLine(true);
        t.setPadding(px(10), px(4), px(10), px(4));
        t.setBackground(round((color & 0x00FFFFFF) | 0x26000000, 20, 0));
        return t;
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
        buildSections();
        paintStyle();
        replay();
        Toast.makeText(this, "Preset applied", Toast.LENGTH_SHORT).show();
    }

    private void choice(LinearLayout card, String label, final String key, String... options) {
        TextView t = text(label, 15, TEXT);
        t.setPadding(0, px(14), 0, px(8));
        card.addView(t);
        LinearLayout row = new LinearLayout(this);
        card.addView(row);
        final TextView[] cs = new TextView[options.length];
        final Runnable paint = () -> {
            int cur = Store.getInt(key, 0);
            for (int i = 0; i < cs.length; i++) {
                boolean sel = i == cur;
                cs[i].setTextColor(sel ? BG : accent);
                cs[i].setBackground(round(sel ? accent : ROW_BG, 14, sel ? 0 : STROKE));
            }
        };
        for (int i = 0; i < options.length; i++) {
            final int n = i;
            TextView c = text(options[i], 14, accent);
            c.setGravity(Gravity.CENTER);
            c.setSingleLine(true);
            c.setPadding(0, px(11), 0, px(11));
            c.setOnClickListener(v -> {
                Store.putInt(key, n);
                paint.run();
                tick(v);
                preview.removeCallbacks(replay);
                preview.postDelayed(replay, 250);
            });
            pressable(c);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            lp.setMargins(px(3), 0, px(3), 0);
            row.addView(c, lp);
            cs[i] = c;
        }
        paint.run();
    }

    // ------------------------------------------------------- per-app + diagnostics

    private static final java.util.regex.Pattern PKG = java.util.regex.Pattern.compile("[A-Za-z0-9_.]+");

    private View buildAppsShell() {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        appsBox = new LinearLayout(this);
        appsBox.setOrientation(LinearLayout.VERTICAL);
        appsBox.setPadding(px(18), px(8), px(18), px(100));
        sv.addView(appsBox, new ViewGroup.LayoutParams(-1, -2));
        return sv;
    }

    private void pageTitle(LinearLayout box, String title, String sub) {
        TextView h = text(title, 22, TEXT);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(h);
        TextView s = text(sub, 13, MUTED);
        s.setPadding(0, px(4), 0, px(14));
        box.addView(s);
    }

    /** Lists the apps ticked in LSPosed; tap one to switch TypeFx (or just the Compose overlay) off for it. */
    private void buildAppsPage(boolean animate) {
        appsBox.removeAllViews();
        final java.util.List<String> pk = Store.scope();
        int onCount = 0;
        for (String q : pk) if (!Store.getBoolean("app_off." + q, false)) onCount++;
        pageTitle(appsBox, "Apps", pk.isEmpty()
                ? "Choose where TypeFx runs. These are the apps you ticked in LSPosed."
                : pk.size() + (pk.size() == 1 ? " app" : " apps") + " ticked in LSPosed  ·  " + onCount + " running TypeFx");
        if (pk.isEmpty()) {
            LinearLayout card = rowCard();
            addRow(card, tile(Icon.APPS, null), Store.connected() ? "No apps ticked yet" : "Not connected to LSPosed",
                    Store.connected() ? "Open LSPosed › Modules › TypeFx and tick your apps" : "Enable TypeFx in LSPosed, then reopen this app",
                    null, null);
            appsBox.addView(card);
        } else {
            LinearLayout card = rowCard();
            for (final String p : pk) {
                final String label = labelOf(p);
                final String name = label != null ? label : p;
                addRow(card, appTile(p, label), name, appStatus(p), chevron(), () -> perApp(p, name));
            }
            appsBox.addView(card);
        }
        if (animate) reveal(appsBox);
    }

    private final java.util.concurrent.ConcurrentHashMap<String, String> labelCache = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String, android.graphics.drawable.Drawable> iconCache = new java.util.concurrent.ConcurrentHashMap<>();
    private static final android.graphics.drawable.Drawable NO_ICON = new android.graphics.drawable.ColorDrawable(0);

    private String labelOf(String pkg) {
        String c = labelCache.get(pkg);
        if (c != null) return c.isEmpty() ? null : c;
        String v = "";
        try {
            v = String.valueOf(getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0)));
        } catch (Throwable ignored) { }
        labelCache.put(pkg, v);
        return v.isEmpty() ? null : v;
    }

    private android.graphics.drawable.Drawable iconOf(String pkg) {
        android.graphics.drawable.Drawable d = iconCache.get(pkg);
        if (d == null) {
            try {
                d = getPackageManager().getApplicationIcon(pkg);
            } catch (Throwable t) {
                d = NO_ICON;
            }
            iconCache.put(pkg, d);
        }
        return d == NO_ICON ? null : d;
    }

    /** Loads names and icons of the ticked apps in the background so the Apps page opens instantly. */
    private void prewarm() {
        new Thread(() -> {
            try {
                for (String p : Store.scope()) {
                    labelOf(p);
                    iconOf(p);
                }
            } catch (Throwable ignored) { }
        }).start();
    }

    private String appStatus(String p) {
        if (Store.getBoolean("app_off." + p, false)) return "TypeFx off";
        if (Store.getBoolean("app_compose_off." + p, false)) return "Compose overlay off";
        return "On";
    }

    /** The app's own icon when Android lets us see it, otherwise a letter tile. */
    private View appTile(String pkg, String label) {
        android.graphics.drawable.Drawable d = iconOf(pkg);
        if (d != null) {
            android.widget.ImageView v = new android.widget.ImageView(this);
            android.graphics.drawable.Drawable.ConstantState cs = d.getConstantState();
            v.setImageDrawable(cs != null ? cs.newDrawable().mutate() : d);
            v.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            return v;
        }
        String seg = pkg;
        String[] parts = pkg.split("\\.");
        if (parts.length > 1) seg = parts[1];
        String src = label != null && !label.isEmpty() ? label : seg;
        return tile(0, src.substring(0, 1).toUpperCase(Locale.ROOT));
    }

    private void perApp(final String pkg, String title) {
        LinearLayout box = dialogBox();
        LinearLayout card = rowCard();
        appSwitchRow(card, Icon.POWER, "TypeFx in this app", "Typing animation, particles and caret", "app_off." + pkg);
        appSwitchRow(card, Icon.LAYERS, "Compose overlay", "For apps that draw their own text", "app_compose_off." + pkg);
        box.addView(card);
        cardDialog(title, box, new String[]{"Done"}, new Runnable[]{null}, 0,
                d -> { if (pageIdx == 1) buildAppsPage(false); });
    }

    /** One card row with a switch; the stored key means "off", so the switch shows the inverse. */
    private void appSwitchRow(LinearLayout card, int icon, String label, String sub, final String offKey) {
        final FxSwitch sw = new FxSwitch(this, accent);
        sw.setChecked(!Store.getBoolean(offKey, false), false);
        sw.setOnChange(on -> Store.putBoolean(offKey, !on));
        addRow(card, tile(icon, null), label, sub, sw, () -> sw.performClick());
    }

    private View buildMoreShell() {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        moreBox = new LinearLayout(this);
        moreBox.setOrientation(LinearLayout.VERTICAL);
        moreBox.setPadding(px(18), px(8), px(18), px(100));
        sv.addView(moreBox, new ViewGroup.LayoutParams(-1, -2));
        pageTitle(moreBox, "More", "Presets, updates and info");

        LinearLayout tools = rowCard();
        addRow(tools, tile(Icon.PRESETS, null), "Presets", "Subtle, Bouncy, Chaos, or your own files", chevron(), this::presetMenu);
        addRow(tools, tile(Icon.RESET, null), "Reset to defaults", "Restore every setting", chevron(),
                () -> cardDialog("Reset all settings?", msgBox("Your current values will be lost."),
                        new String[]{"Cancel", "Reset"}, new Runnable[]{null, () -> { Store.clear(); recreate(); }}, 1, null));
        moreBox.addView(tools);

        LinearLayout app = rowCard();
        final FxSwitch autoUpd = new FxSwitch(this, accent);
        autoUpd.setContentDescription("Check for updates automatically");
        autoUpd.setChecked(appPrefs().getBoolean("auto_update", true), false);
        autoUpd.setOnChange(on -> {
            appPrefs().edit().putBoolean("auto_update", on).apply();
            tick(autoUpd);
            refreshUpdateSub();
        });
        addRow(app, tile(Icon.SPARKLE, null), "Check for updates", updateSubText(), autoUpd, () -> checkUpdates(true));
        updateSub = rowSub(app);
        addRow(app, tile(Icon.PULSE, null), "Report a bug", "Copies your device and hook info, then opens GitHub", chevron(), this::reportBug);
        addRow(app, tile(Icon.INFO, null), "About", "Version and credits", chevron(), this::about);
        moreBox.addView(app);

        moreBox.addView(creditLine(14, 0), new LinearLayout.LayoutParams(-1, -2));
        return sv;
    }

    private LinearLayout moreBox;

    private View buildDiagShell() {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        diagBox = new LinearLayout(this);
        diagBox.setOrientation(LinearLayout.VERTICAL);
        diagBox.setPadding(px(18), px(8), px(18), px(100));
        sv.addView(diagBox, new ViewGroup.LayoutParams(-1, -2));
        return sv;
    }

    /** Gathers device, LSPosed and per-app hook details; the first open asks for root once. */
    private volatile boolean diagBusy;
    private boolean diagSilent;

    /** Starts collecting the report in the background; safe to call any time. */
    private void collectReport() {
        if (diagBusy) return;
        diagBusy = true;
        new Thread(() -> {
            Rep r = null;
            try { r = buildReport(); } catch (Throwable ignored) { }
            final Rep rep = r;
            runOnUiThread(() -> {
                diagBusy = false;
                if (isFinishing() || rep == null) return;
                boolean changed = forceRender || lastRep == null || !lastRep.text.toString().equals(rep.text.toString());
                forceRender = false;
                lastRep = rep;
                if (diagLoaded && changed) {
                    diagSilent = lastRep != null && diagBox.getChildCount() > 2 && !skeletonShown;
                    renderDiag(rep);
                    diagSilent = false;
                }
            });
        }).start();
    }

    private boolean skeletonShown;
    private boolean forceRender;

    /** Shows the last report instantly and refreshes it quietly in the background. */
    private void loadDiagnostics() {
        diagLoaded = true;
        stopPulses();
        diagBox.removeAllViews();
        if (lastRep != null) {
            skeletonShown = false;
            pageTitle(diagBox, "Diagnostics", "Tap an app to see its full log.");
            diagSilent = false;
            renderDiag(lastRep);
        } else {
            skeletonShown = true;
            pageTitle(diagBox, "Diagnostics", "Checking your apps… allow root if it asks.");
            skeleton(diagBox);
        }
        collectReport();
    }

    private final java.util.ArrayList<android.animation.ObjectAnimator> pulses = new java.util.ArrayList<>();

    private void stopPulses() {
        for (android.animation.ObjectAnimator a : pulses) a.cancel();
        pulses.clear();
    }

    /** Grey placeholder cards that gently pulse while the report is being collected. */
    private void skeleton(LinearLayout box) {
        int[] heights = {150, 70, 70};
        for (int i = 0; i < heights.length; i++) {
            View v = new View(this);
            v.setBackground(round(ROW_BG, 18, ROW_LINE));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, px(heights[i]));
            lp.bottomMargin = px(10);
            box.addView(v, lp);
            if (motion) {
                android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofFloat(v, "alpha", 0.3f, 0.8f);
                a.setDuration(900);
                a.setRepeatMode(ValueAnimator.REVERSE);
                a.setRepeatCount(ValueAnimator.INFINITE);
                a.start();
                pulses.add(a);
            } else {
                v.setAlpha(0.6f);
            }
        }
    }

    private void renderDiag(final Rep rep) {
        skeletonShown = false;
        stopPulses();
        // keep the title and subtitle, swap the skeleton for the real cards
        while (diagBox.getChildCount() > 2) diagBox.removeViewAt(2);
        if (diagBox.getChildCount() == 2) ((TextView) diagBox.getChildAt(1)).setText("Tap an app to see its full log.");
        final int firstNew = diagBox.getChildCount();

        LinearLayout hero = new LinearLayout(this);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setPadding(px(16), px(16), px(16), px(16));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2);
        hp.bottomMargin = px(12);
        diagBox.addView(hero, hp);

        LinearLayout actions = new LinearLayout(this);
        actions.setPadding(0, 0, 0, px(12));
        chipButton(actions, "Refresh", Icon.RESET, false, () -> {
            forceRender = true;
            Toast.makeText(this, "Refreshing…", Toast.LENGTH_SHORT).show();
            collectReport();
        });
        chipButton(actions, "Copy all", Icon.COPY, false, () -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("TypeFx diagnostics", rep.text.toString()));
            Toast.makeText(this, "Copied full report", Toast.LENGTH_SHORT).show();
        });
        diagBox.addView(actions);
        int[] st = renderReport(diagBox, rep);   // {working, problems, waiting, off}

        int total = rep.apps.size();
        String head, sub;
        int col;
        if (total == 0) { head = "No apps yet"; sub = "Tick apps for TypeFx in LSPosed"; col = MUTED; }
        else if (st[1] > 0) { head = st[1] + (st[1] == 1 ? " app needs attention" : " apps need attention"); sub = "Tap it below to see what failed"; col = 0xFFFF7A7A; }
        else if (st[0] == 0 && !rep.denied.isEmpty()) { head = "Root can't read the apps"; sub = "Check TypeFx's permissions in your root manager, then Refresh"; col = 0xFFFF9A5A; }
        else if (st[0] == 0 && st[2] > 0) { head = "Waiting for data"; sub = "Open your apps once, then tap Refresh"; col = 0xFFFFC857; }
        else {
            head = "All good";
            sub = st[0] + " of " + total + " apps running TypeFx";
            if (st[2] > 0) sub += "  ·  " + st[2] + " not opened yet";
            col = 0xFF7DDC9A;
        }
        GradientDrawable hg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{(col & 0x00FFFFFF) | 0x30000000, (col & 0x00FFFFFF) | 0x0C000000});
        hg.setCornerRadius(20 * dp);
        hg.setStroke(Math.max(1, px(1)), (col & 0x00FFFFFF) | 0x55000000);
        hero.setBackground(hg);
        long period = st[1] > 0 ? 900 : (st[0] == 0 ? 2000 : 1600);
        PulseView dot = new PulseView(this, col, motion && col != MUTED, period);
        hero.addView(dot, new LinearLayout.LayoutParams(px(44), px(44)));
        LinearLayout hc = new LinearLayout(this);
        hc.setOrientation(LinearLayout.VERTICAL);
        TextView ht = text(head, 18, TEXT);
        ht.setTypeface(Typeface.DEFAULT_BOLD);
        hc.addView(ht);
        TextView hs = text(sub, 13, MUTED);
        hs.setPadding(0, px(2), 0, 0);
        hc.addView(hs);
        LinearLayout.LayoutParams hcp = new LinearLayout.LayoutParams(0, -2, 1f);
        hcp.setMargins(px(10), 0, 0, 0);
        hero.addView(hc, hcp);
        if (!diagSilent) reveal(diagBox, firstNew);
    }

    /** Collected diagnostics: plain text for Copy, plus the pieces the dialog draws as cards. */
    private static final class Rep {
        final StringBuilder text = new StringBuilder();
        final ArrayList<String[]> kv = new ArrayList<>();
        final ArrayList<String[]> apps = new ArrayList<>();   // {pkg, switchesNote, diagText or ""}
        final java.util.HashSet<String> denied = new java.util.HashSet<>();   // root ran, but could not read this app's folder
        boolean root;
    }

    private Rep buildReport() {
        Rep rep = new Rep();
        StringBuilder sb = rep.text;
        String ver = "?";
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            ver = pi.versionName + " (" + (Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode) + ")";
        } catch (Throwable ignored) { }
        sb.append("TypeFx ").append(ver).append('\n');
        rep.kv.add(new String[]{"TypeFx", ver});
        String dev = Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE
                + " (API " + Build.VERSION.SDK_INT + ")";
        sb.append("Device: ").append(dev).append('\n');
        rep.kv.add(new String[]{"Device", dev});
        io.github.libxposed.service.XposedService s = Store.service();
        String fw;
        if (s == null) {
            fw = "not connected";
        } else {
            try {
                fw = s.getFrameworkName() + " " + s.getFrameworkVersion()
                        + " (" + s.getFrameworkVersionCode() + "), API " + s.getApiVersion();
            } catch (Throwable t) {
                fw = String.valueOf(t);
            }
        }
        sb.append("LSPosed: ").append(fw).append('\n');
        rep.kv.add(new String[]{"LSPosed", fw});
        java.util.List<String> scope = Store.scope();
        sb.append("Ticked apps: ").append(scope.size()).append('\n');
        String running = null;
        if (s != null) {
            try {
                java.util.List<io.github.libxposed.service.HookedTarget> run = s.getRunningTargets();
                StringBuilder r = new StringBuilder();
                for (int i = 0; i < run.size(); i++) {
                    if (i > 0) r.append(", ");
                    r.append(run.get(i).getProcessName());
                }
                running = run.isEmpty() ? "none" : r.toString();
            } catch (Throwable t) {
                running = "not available on this LSPosed";
            }
            sb.append("Running with TypeFx now: ").append(running).append('\n');
        }
        String master = Store.getBoolean("enabled", true) ? "on" : "off";
        sb.append("Master switch: ").append(master).append("\n\n");
        rep.kv.add(new String[]{"Master switch", master});
        rep.kv.add(new String[]{"Ticked apps", String.valueOf(scope.size())});
        if (running != null) rep.kv.add(new String[]{"Running now", running});

        boolean root = false;
        if (!scope.isEmpty()) {
            int[] ex = new int[1];
            String id = rootRun("id", ex);
            root = id != null && ex[0] == 0 && id.contains("uid=0");
            if (!root) sb.append("(no root access: hook details per app are skipped)\n\n");
            else {
                String idl = id.trim().replace('\n', ' ');
                sb.append("Root: ").append(idl).append('\n');
                rep.kv.add(new String[]{"Root", idl.length() > 110 ? idl.substring(0, 110) + "…" : idl});
            }
        }
        rep.root = root;
        // One root call for every ticked app. The report used to stop after the first 10 apps, so with many
        // ticked apps the ones you actually use were never read and the page stayed on "Waiting for data".
        int user = android.os.Process.myUid() / 100000;
        java.util.HashMap<String, String> data = new java.util.HashMap<>();
        if (root) {
            StringBuilder cmd = new StringBuilder();
            for (String p : scope) {
                if (!PKG.matcher(p).matches()) continue;
                // r44: root started from an app can land in that app's own mount view, where other apps' folders are
                // hidden (Android isolates app data). If the file is not visible, look through init's view instead.
                cmd.append("echo '@@TFX ").append(p).append("'; f=/data/user/").append(user).append('/')
                        .append(p).append("/cache/").append(FailSafe.DIAG_FILE)
                        .append("; [ -e \"$f\" ] || f=/proc/1/root$f; cat \"$f\" 2>&1; ");
            }
            if (cmd.length() > 0) {
                int[] ex = new int[1];
                long t0 = android.os.SystemClock.uptimeMillis();
                String all = rootRunBig(cmd.toString(), ex);
                long took = android.os.SystemClock.uptimeMillis() - t0;
                // r43: show what the root read really returned, so a silent failure is visible
                String rd;
                if (all == null) rd = "failed after " + took + " ms (timeout or error)";
                else {
                    String first = all.trim().replace('\n', ' ');
                    int at = first.indexOf("@@TFX");
                    rd = all.length() + " bytes in " + took + " ms, exit " + ex[0];
                    if (first.length() > 0) rd += " | " + (first.length() > 140 ? first.substring(0, 140) + "…" : first);
                }
                rep.kv.add(new String[]{"Root read", all == null ? "failed after " + took + " ms" : "OK, " + (all.length() / 1024) + " KB in " + took + " ms"});
                sb.append("Root read: ").append(rd).append('\n');
                if (all != null) {
                    String cur = null;
                    StringBuilder buf = new StringBuilder();
                    for (String line : all.split("\n", -1)) {
                        if (line.startsWith("@@TFX ")) {
                            if (cur != null) data.put(cur, buf.toString());
                            cur = line.substring(6).trim();
                            buf.setLength(0);
                        } else if (cur != null) {
                            buf.append(line).append('\n');
                        }
                    }
                    if (cur != null) data.put(cur, buf.toString());
                }
            }
        }
        for (String p : scope) {
            String note = Store.getBoolean("app_off." + p, false) ? "TypeFx off" : "on";
            if (Store.getBoolean("app_compose_off." + p, false)) note += ", Compose overlay off";
            String diag = "";
            if (root && PKG.matcher(p).matches()) {
                String out = data.get(p);
                if (out != null && !out.trim().isEmpty()) {
                    // r42: the command now keeps cat's error text. "No such file" = the app has not written yet;
                    // "Permission denied" = root ran but this root profile may not read the app's private folder
                    String ot = out.trim();
                    if (ot.startsWith("cat:")) { if (ot.contains("Permission denied")) rep.denied.add(p); }
                    else diag = out;
                }
            }
            sb.append("== ").append(p).append('\n');
            sb.append("switches: ").append(note).append('\n');
            if (root && PKG.matcher(p).matches()) {
                if (rep.denied.contains(p)) sb.append("permission denied: root could not read this app's folder\n");
                else if (diag.isEmpty()) sb.append("no data yet: force-stop the app, use it for a moment, then try again\n");
                else sb.append(diag);
                sb.append('\n');
            }
            rep.apps.add(new String[]{p, note, diag});
        }
        // apps that have data first, the ones not opened yet after them
        java.util.Collections.sort(rep.apps, (x, y) -> Integer.compare(x[2].isEmpty() ? 1 : 0, y[2].isEmpty() ? 1 : 0));
        return rep;
    }

    /** Same as rootRun for a long command that prints a lot (one call for all apps). */
    private static String rootRunBig(String cmd, int[] exit) {
        try {
            Process p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[8192];
            java.io.InputStream in = p.getInputStream();
            int r;
            while ((r = in.read(b)) > 0 && buf.size() < 600000) buf.write(b, 0, r);
            if (!p.waitFor(20, java.util.concurrent.TimeUnit.SECONDS)) {
                p.destroy();
                return null;
            }
            exit[0] = p.exitValue();
            return buf.toString("UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }

    /** Runs a command as root; null if it couldn't run or timed out. */
    private static String rootRun(String cmd, int[] exit) {
        try {
            Process p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[2048];
            java.io.InputStream in = p.getInputStream();
            int r;
            while ((r = in.read(b)) > 0 && buf.size() < 4096) buf.write(b, 0, r);
            if (!p.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)) {
                p.destroy();
                return null;
            }
            exit[0] = p.exitValue();
            return buf.toString("UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }

    /** Full log of one app, selectable, with its own Copy button. */
    private void appLog(String title, final String pkg, String note, String diag, boolean root) {
        final StringBuilder sb = new StringBuilder();
        sb.append("TypeFx ").append(versionName()).append(" - ").append(title).append('\n');
        sb.append("package: ").append(pkg).append('\n');
        sb.append("Per-app switches: ").append(note).append('\n');
        if (diag.isEmpty() && lastRep != null && lastRep.denied.contains(pkg)) {
            sb.append("\nRoot is on, but it could not read this app's folder (permission denied).\n")
              .append("Your root manager may give TypeFx a limited root profile. Open it, find TypeFx and allow full root.\n");
        } else if (diag.isEmpty()) {
            sb.append(root ? "\nNo data yet: force-stop the app, use it for a moment, then open Diagnostics again.\n"
                    : "\nNo root access, so the app's log can't be read.\n");
        } else {
            sb.append('\n').append(diag);
        }
        TextView tv = text(sb.toString(), 12, TEXT);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        LinearLayout box = dialogBox();
        LinearLayout card = rowCard();
        card.setPadding(px(14), px(12), px(14), px(12));
        card.addView(tv);
        box.addView(card);
        cardDialog(title, box, new String[]{"Close", "Copy"}, new Runnable[]{null, () -> {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(android.content.ClipData.newPlainText("TypeFx log " + pkg, sb.toString()));
            }
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
        }}, 1, null);
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    private static int grab(String diag, String key) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?m)^" + java.util.regex.Pattern.quote(key) + ": (\\d+)").matcher(diag);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    // r46: which folded sections of the Diagnostics page are open: 0 = Details, 1 = Working, 2 = Not opened yet
    private final boolean[] diagOpen = new boolean[3];

    private static final class AppRow {
        String pkg, title, sub, pillText, note, diag;
        int color;
    }

    /** A card with a tappable header row that folds a list of rows in and out. */
    private LinearLayout foldCard(LinearLayout box, String title, int count, final int slot, LinearLayout body) {
        final LinearLayout card = rowCard();
        addRow(card, tile(0, title.substring(0, 1)), title + " (" + count + ")", null, chevron(), null);
        final View header = card.getChildAt(card.getChildCount() - 1);
        card.addView(body);
        body.setVisibility(diagOpen[slot] ? View.VISIBLE : View.GONE);
        final LinearLayout fb = body;
        final ViewGroup fbox = box;
        header.setClickable(true);
        header.setOnClickListener(v -> {
            diagOpen[slot] = !diagOpen[slot];
            if (motion) android.transition.TransitionManager.beginDelayedTransition(fbox);
            fb.setVisibility(diagOpen[slot] ? View.VISIBLE : View.GONE);
        });
        pressable(header);
        box.addView(card);
        return card;
    }

    private int[] renderReport(LinearLayout box, final Rep rep) {
        final int[] counts = new int[4];
        final int GREEN = 0xFF7DDC9A, AMBER = 0xFFFFC857, RED = 0xFFFF7A7A;

        // the short version: only what most people need. The rest sits behind "Details" and in Copy all.
        LinearLayout sum = rowCard();
        sum.setPadding(px(14), px(6), px(14), px(6));
        LinearLayout more = new LinearLayout(this);
        more.setOrientation(LinearLayout.VERTICAL);
        for (String[] kv : rep.kv) {
            boolean basic = kv[0].equals("TypeFx") || kv[0].equals("Device") || kv[0].equals("LSPosed") || kv[0].equals("Master switch");
            LinearLayout r = new LinearLayout(this);
            r.setPadding(0, px(6), 0, px(6));
            TextView k = text(kv[0], 13, MUTED);
            r.addView(k, new LinearLayout.LayoutParams(px(104), -2));
            TextView v = text(kv[1], 13, TEXT);
            r.addView(v, new LinearLayout.LayoutParams(0, -2, 1f));
            (basic ? sum : more).addView(r);
        }
        if (more.getChildCount() > 0) {
            LinearLayout hd = new LinearLayout(this);
            hd.setGravity(Gravity.CENTER_VERTICAL);
            hd.setPadding(0, px(8), 0, px(8));
            hd.addView(text("Details", 13, accent), new LinearLayout.LayoutParams(0, -2, 1f));
            hd.addView(chevron());
            hd.setClickable(true);
            final LinearLayout fm = more;
            final ViewGroup fbox = box;
            hd.setOnClickListener(v -> {
                diagOpen[0] = !diagOpen[0];
                if (motion) android.transition.TransitionManager.beginDelayedTransition(fbox);
                fm.setVisibility(diagOpen[0] ? View.VISIBLE : View.GONE);
            });
            pressable(hd);
            sum.addView(hd);
            more.setVisibility(diagOpen[0] ? View.VISIBLE : View.GONE);
            sum.addView(more);
        }
        box.addView(sum);

        if (!rep.apps.isEmpty() && !rep.root) {
            TextView t = text("No root access, so hook details can't be read. Per-app switches are still listed.", 12, MUTED);
            t.setPadding(px(4), 0, px(4), px(8));
            box.addView(t);
        }

        // work out every app's row first, then show them in three groups
        final ArrayList<AppRow> attention = new ArrayList<>(), working = new ArrayList<>(), idle = new ArrayList<>();
        for (String[] a : rep.apps) {
            AppRow ar = new AppRow();
            String p = a[0], diag = a[2];
            String label = labelOf(p);
            ar.pkg = p; ar.note = a[1]; ar.diag = diag;
            ar.title = label != null ? label : p;
            boolean off = a[1].startsWith("TypeFx off");
            String pillText; int pillColor; String sub;
            if (off) {
                pillText = "Off"; pillColor = MUTED; sub = "Switched off in Apps";
            } else if (!rep.root) {
                pillText = "Unknown"; pillColor = MUTED; sub = a[1].contains("Compose") ? "Compose overlay off" : "Root needed to read details";
            } else if (rep.denied.contains(p)) {
                pillText = "No access"; pillColor = AMBER; sub = "Root is on, but it can't read this app's folder (permission denied)";
            } else if (diag.isEmpty()) {
                pillText = "Not opened"; pillColor = AMBER; sub = "Force-stop the app, use it briefly, then refresh";
            } else {
                int ok = 0, bad = 0;
                StringBuilder failed = new StringBuilder();
                for (String line : diag.split("\n")) {
                    if (!line.startsWith("hook ")) continue;
                    if (line.endsWith(": ok")) ok++;
                    else {
                        bad++;
                        int c = line.indexOf(": ");
                        if (failed.length() > 0) failed.append(", ");
                        failed.append(line.substring(5, c > 0 ? c : line.length()));
                    }
                }
                int errs = grab(diag, "errors");
                boolean fs = diag.contains("failsafe: OFF");
                int text = grab(diag, "normal text fields drawn"), comp = grab(diag, "compose/custom text drawn"), keys = grab(diag, "keyboard events");
                if (fs) { pillText = "Fail-safe"; pillColor = RED; }
                else if (bad > 0) { pillText = "Hook failed"; pillColor = RED; }
                else if (errs > 0) { pillText = errs + " errors"; pillColor = AMBER; }
                else if (text + comp > 0) { pillText = "Working"; pillColor = GREEN; }
                else { pillText = "Loaded"; pillColor = GREEN; }
                sub = "Hooks " + ok + "/" + (ok + bad) + "  \u00b7  Text " + text + "  \u00b7  Compose " + comp + "  \u00b7  Keys " + keys;
                if (fs) sub += "\nTypeFx switched itself off here after repeated errors";
                if (bad > 0) sub += "\nFailed: " + failed;
                if (a[1].contains("Compose")) sub += "\nCompose overlay off";
            }
            ar.pillText = pillText; ar.color = pillColor; ar.sub = sub;
            if (pillColor == GREEN) { counts[0]++; working.add(ar); }
            else if (pillColor == RED || pillText.endsWith("errors")) { counts[1]++; attention.add(ar); }
            else if (pillText.equals("No access")) { counts[2]++; attention.add(ar); }
            else if (pillText.equals("Off")) { counts[3]++; idle.add(ar); }
            else { counts[2]++; idle.add(ar); }
        }
        if (!attention.isEmpty()) {
            LinearLayout card = rowCard();
            for (AppRow ar : attention) addAppRow(card, ar, rep);
            box.addView(card);
        }
        if (!working.isEmpty()) {
            LinearLayout body = new LinearLayout(this);
            body.setOrientation(LinearLayout.VERTICAL);
            for (AppRow ar : working) addAppRow(body, ar, rep);
            foldCard(box, "Working", working.size(), 1, body);
        }
        if (!idle.isEmpty()) {
            LinearLayout body = new LinearLayout(this);
            body.setOrientation(LinearLayout.VERTICAL);
            for (AppRow ar : idle) addAppRow(body, ar, rep);
            foldCard(box, rep.root ? "Not opened yet" : "Not checked", idle.size(), 2, body);
        }
        return counts;
    }

    private void addAppRow(LinearLayout target, AppRow ar, final Rep rep) {
        final String fTitle = ar.title, fPkg = ar.pkg, fNote = ar.note, fDiag = ar.diag;
        addRow(target, appTile(ar.pkg, labelOf(ar.pkg)), ar.title, ar.sub, pill(ar.pillText, ar.color),
                () -> appLog(fTitle, fPkg, fNote, fDiag, rep.root));
    }

    private TextView updatePill;
    private TextView updateSub;
    private Updater.Result updateRes;
    private boolean updateBusy;

    private android.content.SharedPreferences appPrefs() {
        return getSharedPreferences("typefx_app", MODE_PRIVATE);
    }

    private TextView rowSub(LinearLayout card) {
        try {
            LinearLayout row = (LinearLayout) card.getChildAt(card.getChildCount() - 1);
            LinearLayout col = (LinearLayout) row.getChildAt(1);
            return (TextView) col.getChildAt(1);
        } catch (Throwable t) {
            return null;
        }
    }

    private String updateSubText() {
        String auto = appPrefs().getBoolean("auto_update", true) ? "Auto-check on" : "Auto-check off";
        if (updateBusy) return "Checking…";
        if (updateRes != null && updateRes.ok) {
            return updateRes.newer ? "v" + updateRes.version + " is available · tap to view" : "You're up to date · " + auto;
        }
        return "Tap to check · " + auto;
    }

    private void refreshUpdateSub() {
        if (updateSub != null) updateSub.setText(updateSubText());
    }

    private void checkUpdates(final boolean manual) {
        if (updateBusy) return;
        if (manual && updateRes != null && updateRes.ok && updateRes.newer) {
            showUpdate();
            return;
        }
        updateBusy = true;
        refreshUpdateSub();
        Updater.check(versionName(), r -> {
            updateBusy = false;
            if (isFinishing()) return;
            if (r.ok) {
                updateRes = r;
                appPrefs().edit().putLong("upd_last", System.currentTimeMillis()).apply();
            }
            if (updatePill != null) {
                if (r.ok && r.newer) {
                    updatePill.setText("✦  Update v" + r.version + " available");
                    updatePill.setVisibility(View.VISIBLE);
                    if (motion) {
                        updatePill.setAlpha(0f);
                        updatePill.animate().alpha(1f).setDuration(300).start();
                    }
                } else {
                    updatePill.setVisibility(View.GONE);
                }
            }
            refreshUpdateSub();
            if (manual) {
                if (!r.ok) Toast.makeText(this, "Couldn't reach GitHub. Check your internet.", Toast.LENGTH_SHORT).show();
                else if (r.newer) showUpdate();
                else Toast.makeText(this, "You're on the latest version", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void showUpdate() {
        final Updater.Result r = updateRes;
        if (r == null) return;
        String msg = "v" + r.version + " is out. You have v" + versionName() + "."
                + (r.notes.isEmpty() ? "" : "\n\n" + r.notes);
        cardDialog("Update available", msgBox(msg), new String[]{"Later", "Download"},
                new Runnable[]{null, () -> openUrl(r.url)}, 1, null);
    }

    private void openUrl(String url) {
        try {
            startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)));
        } catch (Throwable t) {
            Toast.makeText(this, "No browser found", Toast.LENGTH_SHORT).show();
        }
    }

    private void reportBug() {
        StringBuilder sb = new StringBuilder();
        sb.append("TypeFx ").append(versionName()).append('\n');
        sb.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" · Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n\n");
        sb.append("What happened:\n\nApp affected:\n\n");
        sb.append("--- hook report ---\n");
        sb.append(lastRep != null ? lastRep.text.toString() : "(open the Diagnostics page first to include hook details)");
        android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("TypeFx bug report", sb.toString()));
        Toast.makeText(this, "Report copied. Paste it into the GitHub issue.", Toast.LENGTH_LONG).show();
        openUrl(Updater.ISSUES);
    }

    private void about() {
        final AlertDialog[] dl = new AlertDialog[1];
        LinearLayout box = dialogBox();
        box.setPadding(px(18), px(16), px(18), px(16));   // r61: even space above the hero and below the Close button

        // hero card: gradient name, version pill, tagline
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        hero.setPadding(px(18), px(22), px(18), px(20));
        GradientDrawable hb = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{(accent & 0x00FFFFFF) | 0x3A000000, 0x00000000, 0x22FF8FD1});
        hb.setCornerRadius(px(18));
        hb.setStroke(Math.max(1, px(1)), ROW_LINE);
        hero.setBackground(new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{round(ROW_BG, 18, 0), hb}));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
        hlp.bottomMargin = px(10);

        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageDrawable(new LogoMark());   // r54: the app's own icon mark instead of the plain T
        logo.setPadding(px(10), px(10), px(10), px(10));
        logo.setBackground(round((accent & 0x00FFFFFF) | 0x26000000, 20, 0));
        hero.addView(logo, new LinearLayout.LayoutParams(px(60), px(60)));

        TextView name = text("TypeFx", 26, TEXT);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.getPaint().setShader(new LinearGradient(0, 0, name.getPaint().measureText("TypeFx"), 0,
                accent, 0xFFFF8FD1, Shader.TileMode.CLAMP));
        name.setPadding(0, px(10), 0, 0);
        name.setGravity(Gravity.CENTER);
        hero.addView(name, new LinearLayout.LayoutParams(-1, -2));

        TextView ver = pill("v" + versionName(), MUTED);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(-2, -2);
        vp.topMargin = px(6);
        hero.addView(ver, vp);

        TextView tag = text("Typing effects for your text fields", 13, MUTED);
        tag.setGravity(Gravity.CENTER);
        tag.setPadding(0, px(10), 0, 0);
        hero.addView(tag);
        box.addView(hero, hlp);

        // links
        LinearLayout links = rowCard();
        addRow(links, tile(Icon.LAYERS, null), "Source code", "github.com/UrboiiJeyem/TypeFx", chevron(),
                () -> openUrl("https://github.com/UrboiiJeyem/TypeFx"));
        addRow(links, tile(Icon.SPARKLE, null), "Telegram channel", "Get new releases as soon as they land", chevron(),
                () -> openUrl("https://t.me/TypeFxOfficial"));
        addRow(links, tile(Icon.INFO, null), "Release notes", "See what changed in each version", chevron(),
                () -> openUrl(Updater.RELEASES));
        box.addView(links);

        // device / framework facts, handy for bug reports
        LinearLayout facts = rowCard();
        String fw = Store.connected() ? "Connected" : "Not connected";
        addRow(facts, tile(Icon.PULSE, null), "LSPosed", fw, null, null);
        addRow(facts, tile(Icon.APPS, null), "Device", Build.MANUFACTURER + " " + Build.MODEL + " · Android "
                + Build.VERSION.RELEASE, null, null);
        box.addView(facts);

        box.addView(creditLine(6, 4), new LinearLayout.LayoutParams(-1, -2));

        // r61: Close is a centred pill inside the card instead of the corner text button
        TextView close = dlgButton("Close", false);
        close.setOnClickListener(v -> dl[0].dismiss());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
        clp.gravity = Gravity.CENTER_HORIZONTAL;
        clp.topMargin = px(14);
        box.addView(close, clp);

        dl[0] = new AlertDialog.Builder(this)
                .setView(scroll(box))
                .create();
        dl[0].show();
        if (motion) reveal(box);
    }

    private void chipButton(LinearLayout row, String s, boolean selected, Runnable action) {
        chipButton(row, s, 0, selected, action);
    }

    private void chipButton(LinearLayout row, String s, int icon, boolean selected, Runnable action) {
        int col = selected ? BG : accent;
        TextView t = text(s, icon == 0 ? 14 : 12.5f, col);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setPadding(px(icon == 0 ? 0 : 6), px(11), px(icon == 0 ? 0 : 6), px(11));
        if (icon != 0) {
            t.setCompoundDrawablesRelativeWithIntrinsicBounds(new Icon(icon, col, px(16)), null, null, null);
            t.setCompoundDrawablePadding(px(6));
        }
        t.setBackground(round(selected ? accent : CARD, 14, selected ? 0 : STROKE));
        t.setOnClickListener(v -> action.run());
        pressable(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.setMargins(px(3), 0, px(3), 0);
        row.addView(t, lp);
    }

    // ------------------------------------------------------------------ pieces

    private View header() {
        FrameLayout wrap = new FrameLayout(this);
        // r56: the header's own glow is gone, AuraView draws it (and the rest of the background) now

        LinearLayout col = new LinearLayout(this);
        headerCol = col;
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(px(18), px(12) + statusH, px(18), px(8));

        TextView title = text("TypeFx", 28, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.getPaint().setShader(new LinearGradient(0, 0, title.getPaint().measureText("TypeFx"), 0,
                accent, 0xFFFF8FD1, Shader.TileMode.CLAMP));
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout holder = new LinearLayout(this);
        holder.setGravity(Gravity.CENTER_VERTICAL);
        holder.addView(title);
        TextView ver = pill("v" + versionName(), MUTED);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(-2, -2);
        vp.setMargins(px(10), px(4), 0, 0);
        holder.addView(ver, vp);
        top.addView(holder, new LinearLayout.LayoutParams(0, -2, 1f));
        final FxSwitch master = new FxSwitch(this, accent);
        master.setContentDescription("Enable TypeFx");
        master.setChecked(Store.getBoolean("enabled", true), false);
        master.setOnChange(on -> {
            Store.putBoolean("enabled", on);
            tick(master);
            applyDim();
        });
        top.addView(master);
        col.addView(top);

        final TextView chip = text("", 12, 0xFF7DDC9B);
        final TextView how = text("LSPosed › Modules › TypeFx: enable and tick your apps, then force-stop them once.", 12, MUTED);
        Runnable update = () -> {
            prewarm();
            updateChip(chip);
            how.setVisibility(Store.connected() ? View.GONE : View.VISIBLE);
        };
        update.run();
        Store.setListener(update);
        chip.setPadding(px(12), px(5), px(12), px(5));
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, -2);
        cl.setMargins(0, px(6), 0, px(8));
        col.addView(chip, cl);
        how.setPadding(0, 0, 0, px(8));
        col.addView(how);
        updatePill = text("", 12, BG);
        updatePill.setTypeface(Typeface.DEFAULT_BOLD);
        updatePill.setPadding(px(12), px(5), px(12), px(5));
        updatePill.setBackground(round(accent, 20, 0));
        updatePill.setVisibility(View.GONE);
        updatePill.setOnClickListener(v -> showUpdate());
        pressable(updatePill);
        LinearLayout.LayoutParams upl = new LinearLayout.LayoutParams(-2, -2);
        upl.setMargins(0, 0, 0, px(8));
        col.addView(updatePill, upl);
        if (motion) {
            android.animation.ObjectAnimator pulse = android.animation.ObjectAnimator.ofFloat(chip, "alpha", 1f, 0.6f);
            pulse.setDuration(1400);
            pulse.setRepeatMode(ValueAnimator.REVERSE);
            pulse.setRepeatCount(ValueAnimator.INFINITE);
            pulse.start();
        }
        wrap.addView(col, new FrameLayout.LayoutParams(-1, -2));
        return wrap;
    }

    private void updateChip(TextView chip) {
        boolean on = Store.connected();
        chip.setText(on ? "●  Connected to LSPosed" : "●  Not connected: enable TypeFx in LSPosed, then reopen this app");
        chip.setTextColor(on ? 0xFF7DDC9B : 0xFFFFC266);
        chip.setBackground(round(on ? 0x221F9D55 : 0x22FFA726, 20, 0));
    }

    /** A solid dot with rings that spread out and fade, like a radar ping. */
    private static final class PulseView extends View {
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean moving;
        private final long period;
        private float t;
        private ValueAnimator anim;

        PulseView(Context c, int color, boolean moving, long period) {
            super(c);
            this.moving = moving;
            this.period = period;
            dot.setColor(color);
            ring.setColor(color);
            ring.setStyle(Paint.Style.STROKE);
        }

        @Override protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = Math.min(cx, cy);
            float core = r * 0.30f;
            c.drawCircle(cx, cy, core, dot);
            if (!moving) return;
            ring.setStrokeWidth(r * 0.12f);
            for (int k = 0; k < 2; k++) {
                float p = (t + k * 0.5f) % 1f;
                ring.setAlpha((int) (255 * 0.6f * (1f - p)));
                c.drawCircle(cx, cy, core + (r - core) * p, ring);
            }
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (!moving) return;
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(period);
            anim.setInterpolator(new android.view.animation.LinearInterpolator());
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.addUpdateListener(a -> { t = (Float) a.getAnimatedValue(); invalidate(); });
            anim.start();
        }

        @Override protected void onDetachedFromWindow() {
            if (anim != null) anim.cancel();
            anim = null;
            super.onDetachedFromWindow();
        }
    }

    /** A highlight that fills whatever space its parent already has but never asks for height itself. */
    private static final class FillView extends View {
        FillView(Context c) { super(c); }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            int h = MeasureSpec.getMode(hSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(hSpec) : 0;
            int w = MeasureSpec.getMode(wSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(wSpec) : 0;
            setMeasuredDimension(w, h);
        }
    }

    /** r56: slow drifting colour behind the whole app. Three soft blobs on seamless loops; still when animations are off. */
    private static final class AuraView extends View {
        private final Paint[] ps = {new Paint(), new Paint(), new Paint()};
        private final RadialGradient[] gs = new RadialGradient[3];
        private final int[] cols;
        private final int[] alphas = {0x3C, 0x2E, 0x26};
        private final Matrix m = new Matrix();
        private final boolean moving;
        private float t = 0.6f;
        private ValueAnimator anim;

        AuraView(Context c, int a, int b, int d, boolean moving) {
            super(c);
            this.cols = new int[]{a, b, d};
            this.moving = moving;
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            float[] r = {w * 1.05f, w * 0.9f, w * 1.15f};
            for (int i = 0; i < 3; i++) {
                int rgb = cols[i] & 0x00FFFFFF;
                gs[i] = new RadialGradient(0, 0, r[i], (alphas[i] << 24) | rgb, rgb, Shader.TileMode.CLAMP);
                ps[i].setShader(gs[i]);
            }
        }

        @Override protected void onDraw(Canvas c) {
            if (gs[0] == null) return;
            float w = getWidth(), h = getHeight();
            float s1 = (float) Math.sin(t), c1 = (float) Math.cos(t);
            float s2 = (float) Math.sin(2 * t), c2 = (float) Math.cos(2 * t);
            place(0, w * (0.20f + 0.18f * s1), h * (0.08f + 0.07f * c1));
            place(1, w * (0.88f + 0.12f * c1), h * (0.38f + 0.14f * s2));
            place(2, w * (0.28f + 0.22f * s2), h * (0.88f + 0.06f * c2));
            for (int i = 0; i < 3; i++) c.drawRect(0, 0, w, h, ps[i]);
        }

        private void place(int i, float x, float y) {
            m.setTranslate(x, y);
            gs[i].setLocalMatrix(m);
            ps[i].setShader(gs[i]);
        }

        void run(boolean on) {
            if (!moving) return;
            if (on) {
                if (anim != null) return;
                anim = ValueAnimator.ofFloat(0f, (float) (Math.PI * 2));
                anim.setDuration(28000);
                anim.setInterpolator(new android.view.animation.LinearInterpolator());
                anim.setRepeatCount(ValueAnimator.INFINITE);
                anim.addUpdateListener(a -> { t = (Float) a.getAnimatedValue(); invalidate(); });
                anim.start();
            } else if (anim != null) {
                anim.cancel();
                anim = null;
            }
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            run(true);
        }

        @Override protected void onDetachedFromWindow() {
            run(false);
            super.onDetachedFromWindow();
        }
    }

    /** Slow drifting colour glow behind the header; stands still when animations are off. */
    private static final class GlowView extends View {
        private final Paint pa = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pb = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pf = new Paint();
        private final Matrix m = new Matrix();
        private final int ca, cb;
        private final boolean moving;
        private RadialGradient ga, gb;
        private float t = 0.6f;
        private ValueAnimator anim;

        GlowView(Context c, int a, int b, boolean moving) {
            super(c);
            this.ca = a;
            this.cb = b;
            this.moving = moving;
        }

        /** Takes the header's height, never asks for any itself (otherwise it fills the whole screen). */
        @Override protected void onMeasure(int wSpec, int hSpec) {
            int h = MeasureSpec.getMode(hSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(hSpec) : 0;
            setMeasuredDimension(MeasureSpec.getSize(wSpec), h);
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            float r = Math.max(w * 0.7f, h * 1.6f);
            ga = new RadialGradient(0, 0, r, (ca & 0x00FFFFFF) | 0x40000000, ca & 0x00FFFFFF, Shader.TileMode.CLAMP);
            gb = new RadialGradient(0, 0, r, (cb & 0x00FFFFFF) | 0x30000000, cb & 0x00FFFFFF, Shader.TileMode.CLAMP);
            pf.setShader(new LinearGradient(0, h * 0.5f, 0, h, 0x000D1015, 0xFF0D1015, Shader.TileMode.CLAMP));
        }

        @Override protected void onDraw(Canvas c) {
            if (ga == null) return;
            float w = getWidth(), h = getHeight();
            m.setTranslate(w * (0.25f + 0.2f * (float) Math.sin(t)), h * (0.3f + 0.25f * (float) Math.cos(t * 0.8f)));
            ga.setLocalMatrix(m);
            pa.setShader(ga);
            c.drawRect(0, 0, w, h, pa);
            m.setTranslate(w * (0.8f + 0.15f * (float) Math.cos(t * 0.7f)), h * (0.5f + 0.3f * (float) Math.sin(t * 1.1f)));
            gb.setLocalMatrix(m);
            pb.setShader(gb);
            c.drawRect(0, 0, w, h, pb);
            c.drawRect(0, h * 0.5f, w, h, pf);
        }

        void run(boolean on) {
            if (!moving) return;
            if (on) {
                if (anim != null) return;
                anim = ValueAnimator.ofFloat(0f, (float) (Math.PI * 2));
                anim.setDuration(16000);
                anim.setInterpolator(new android.view.animation.LinearInterpolator());
                anim.setRepeatCount(ValueAnimator.INFINITE);
                anim.addUpdateListener(a -> { t = (Float) a.getAnimatedValue(); invalidate(); });
                anim.start();
            } else if (anim != null) {
                anim.cancel();
                anim = null;
            }
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            run(true);
        }

        @Override protected void onDetachedFromWindow() {
            run(false);
            super.onDetachedFromWindow();
        }
    }

    private interface Fmt2 { String f(float v); }

    private void slider(LinearLayout parent, final String name, final String key, float min, float max,
                        float step, final float def, final boolean isInt, final Fmt2 fmt) {
        // r58: one line per setting: name, pill slider, value
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, px(2), 0, px(2));
        TextView n = text(name, 14, TEXT);
        n.setSingleLine(true);
        n.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(n, new LinearLayout.LayoutParams(0, -2, 0.30f));
        final TextView val = text("", 13, accent);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        val.setSingleLine(true);
        val.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));

        final FxSlider sl = new FxSlider(this, accent, min, max, step, v -> fmt.f(v));
        float cur = isInt ? Store.getInt(key, (int) def) : Store.getFloat(key, def);
        sl.setValue(cur);
        val.setText(fmt.f(sl.getValue()));
        final int[] lastStep = {Integer.MIN_VALUE};
        final float stepSize = step;
        sl.setListener((v, fromUser) -> {
            val.setText(fmt.f(v));
            if (!fromUser) return;
            if (isInt) Store.putInt(key, Math.round(v));
            else Store.putFloat(key, v);
            int st = Math.round(v / stepSize);
            if (st != lastStep[0]) {
                lastStep[0] = st;
                tick(sl);
            }
            preview.removeCallbacks(replay);
            preview.postDelayed(replay, 450);
        });
        row.addView(sl, new LinearLayout.LayoutParams(0, px(36), 0.54f));
        row.addView(val, new LinearLayout.LayoutParams(0, -2, 0.16f));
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

    /** Tiny line icons for chips and row tiles, drawn in one color. */
    private static final class Icon extends android.graphics.drawable.Drawable {
        static final int PRESETS = 1, APPS = 2, PULSE = 3, SUBTLE = 4, BOUNCY = 5, CHAOS = 6,
                SAVE = 7, LOAD = 8, POWER = 9, LAYERS = 10, CHEVRON = 11,
                TYPE = 12, TRAIL = 13, PARTICLES = 14, CARET = 15, SPARKLE = 16, RESET = 17, INFO = 18, COPY = 19;
        private final int kind, size;
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

        Icon(int kind, int color, int size) {
            this.kind = kind;
            this.size = size;
            p.setColor(color);
            p.setStrokeWidth(size / 11f);
            p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            p.setStrokeJoin(android.graphics.Paint.Join.ROUND);
        }

        @Override public void draw(android.graphics.Canvas c) {
            android.graphics.Rect b = getBounds();
            float u = b.width() / 16f;
            c.save();
            c.translate(b.left, b.top);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            android.graphics.Path q = new android.graphics.Path();
            switch (kind) {
                case PRESETS: {
                    float[] y = {3.5f, 8f, 12.5f};
                    float[] k = {10f, 5f, 9f};
                    for (int i = 0; i < 3; i++) {
                        p.setStyle(android.graphics.Paint.Style.STROKE);
                        c.drawLine(2 * u, y[i] * u, 14 * u, y[i] * u, p);
                        p.setStyle(android.graphics.Paint.Style.FILL);
                        c.drawCircle(k[i] * u, y[i] * u, 1.9f * u, p);
                    }
                    break;
                }
                case APPS: {
                    float[] o = {2f, 9f};
                    for (float x : o) for (float y : o)
                        c.drawRoundRect(x * u, y * u, (x + 5) * u, (y + 5) * u, 1.4f * u, 1.4f * u, p);
                    break;
                }
                case PULSE:
                    q.moveTo(1.5f * u, 8.5f * u);
                    q.lineTo(5 * u, 8.5f * u);
                    q.lineTo(7 * u, 3.5f * u);
                    q.lineTo(9.5f * u, 13 * u);
                    q.lineTo(11 * u, 8.5f * u);
                    q.lineTo(14.5f * u, 8.5f * u);
                    c.drawPath(q, p);
                    break;
                case SUBTLE:
                    q.moveTo(1.5f * u, 8 * u);
                    q.cubicTo(4 * u, 2.5f * u, 6 * u, 2.5f * u, 8 * u, 8 * u);
                    q.cubicTo(10 * u, 13.5f * u, 12 * u, 13.5f * u, 14.5f * u, 8 * u);
                    c.drawPath(q, p);
                    break;
                case BOUNCY:
                    p.setStyle(android.graphics.Paint.Style.FILL);
                    c.drawCircle(8 * u, 5 * u, 2.4f * u, p);
                    p.setStyle(android.graphics.Paint.Style.STROKE);
                    c.drawLine(3 * u, 13.5f * u, 13 * u, 13.5f * u, p);
                    c.drawLine(8 * u, 9.2f * u, 8 * u, 11 * u, p);
                    break;
                case CHAOS:
                    q.moveTo(9 * u, 1.5f * u);
                    q.lineTo(3.5f * u, 9 * u);
                    q.lineTo(7.5f * u, 9 * u);
                    q.lineTo(6.5f * u, 14.5f * u);
                    q.lineTo(12.5f * u, 7 * u);
                    q.lineTo(8.5f * u, 7 * u);
                    q.close();
                    c.drawPath(q, p);
                    break;
                case SAVE:
                case LOAD: {
                    boolean down = kind == SAVE;
                    c.drawLine(8 * u, 2.5f * u, 8 * u, 10 * u, p);
                    if (down) {
                        q.moveTo(4.8f * u, 7 * u); q.lineTo(8 * u, 10.2f * u); q.lineTo(11.2f * u, 7 * u);
                    } else {
                        q.moveTo(4.8f * u, 5.5f * u); q.lineTo(8 * u, 2.3f * u); q.lineTo(11.2f * u, 5.5f * u);
                    }
                    c.drawPath(q, p);
                    android.graphics.Path t = new android.graphics.Path();
                    t.moveTo(2.5f * u, 10.5f * u); t.lineTo(2.5f * u, 13.5f * u);
                    t.lineTo(13.5f * u, 13.5f * u); t.lineTo(13.5f * u, 10.5f * u);
                    c.drawPath(t, p);
                    break;
                }
                case POWER:
                    c.drawArc(new android.graphics.RectF(3.5f * u, 3.5f * u, 12.5f * u, 12.5f * u), -50, 280, false, p);
                    c.drawLine(8 * u, 1.8f * u, 8 * u, 7.5f * u, p);
                    break;
                case LAYERS:
                    q.moveTo(8 * u, 2 * u); q.lineTo(14 * u, 5.5f * u); q.lineTo(8 * u, 9 * u); q.lineTo(2 * u, 5.5f * u); q.close();
                    c.drawPath(q, p);
                    android.graphics.Path l = new android.graphics.Path();
                    l.moveTo(2 * u, 8.7f * u); l.lineTo(8 * u, 12.2f * u); l.lineTo(14 * u, 8.7f * u);
                    c.drawPath(l, p);
                    break;
                case TYPE:
                    c.drawLine(3 * u, 3.5f * u, 13 * u, 3.5f * u, p);
                    c.drawLine(8 * u, 3.5f * u, 8 * u, 13 * u, p);
                    break;
                case TRAIL: {
                    int a0 = p.getAlpha();
                    p.setStyle(android.graphics.Paint.Style.FILL);
                    p.setAlpha(a0 * 35 / 100);
                    c.drawCircle(3.2f * u, 8 * u, 1.3f * u, p);
                    p.setAlpha(a0 * 65 / 100);
                    c.drawCircle(7 * u, 8 * u, 2f * u, p);
                    p.setAlpha(a0);
                    c.drawCircle(12 * u, 8 * u, 2.8f * u, p);
                    break;
                }
                case PARTICLES:
                    p.setStyle(android.graphics.Paint.Style.FILL);
                    c.drawCircle(4 * u, 4 * u, 1.1f * u, p);
                    c.drawCircle(11 * u, 3.5f * u, 1.4f * u, p);
                    c.drawCircle(7.5f * u, 8 * u, 1.7f * u, p);
                    c.drawCircle(12.5f * u, 9.5f * u, 1.1f * u, p);
                    c.drawCircle(4.5f * u, 12.5f * u, 1.3f * u, p);
                    c.drawCircle(10 * u, 13 * u, 1.5f * u, p);
                    break;
                case CARET:
                    c.drawLine(8 * u, 2.5f * u, 8 * u, 13.5f * u, p);
                    c.drawLine(5.8f * u, 2.5f * u, 10.2f * u, 2.5f * u, p);
                    c.drawLine(5.8f * u, 13.5f * u, 10.2f * u, 13.5f * u, p);
                    break;
                case SPARKLE:
                    q.moveTo(8 * u, 1.5f * u);
                    q.quadTo(8.8f * u, 7.2f * u, 14.5f * u, 8 * u);
                    q.quadTo(8.8f * u, 8.8f * u, 8 * u, 14.5f * u);
                    q.quadTo(7.2f * u, 8.8f * u, 1.5f * u, 8 * u);
                    q.quadTo(7.2f * u, 7.2f * u, 8 * u, 1.5f * u);
                    c.drawPath(q, p);
                    break;
                case RESET:
                    c.drawArc(new android.graphics.RectF(3 * u, 3 * u, 13 * u, 13 * u), -60, 300, false, p);
                    q.moveTo(3.8f * u, 1.8f * u); q.lineTo(5.9f * u, 3.6f * u); q.lineTo(3.6f * u, 4.7f * u);
                    c.drawPath(q, p);
                    break;
                case INFO:
                    c.drawCircle(8 * u, 8 * u, 6 * u, p);
                    c.drawLine(8 * u, 7.3f * u, 8 * u, 11.3f * u, p);
                    p.setStyle(android.graphics.Paint.Style.FILL);
                    c.drawCircle(8 * u, 5 * u, 0.8f * u, p);
                    break;
                case COPY: {
                    c.drawRoundRect(5.5f * u, 5.5f * u, 13 * u, 13 * u, 1.6f * u, 1.6f * u, p);
                    android.graphics.Path cp = new android.graphics.Path();
                    cp.moveTo(3 * u, 10.5f * u); cp.lineTo(3 * u, 3 * u); cp.lineTo(10.5f * u, 3 * u);
                    c.drawPath(cp, p);
                    break;
                }
                default:
                    q.moveTo(6 * u, 3.5f * u); q.lineTo(10.5f * u, 8 * u); q.lineTo(6 * u, 12.5f * u);
                    c.drawPath(q, p);
            }
            c.restore();
        }

        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(android.graphics.ColorFilter f) { p.setColorFilter(f); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }
}
