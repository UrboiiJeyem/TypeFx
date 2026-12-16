package com.jeyemz.typefx;

import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.view.Choreographer;
import android.view.ViewGroup;
import android.view.inputmethod.CursorAnchorInfo;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.text.Layout;
import android.view.View;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;


/**
 * EXPERIMENTAL: typing/deleting effect for text drawn through android.text.Layout by
 * Jetpack Compose (and other custom views). There is no view object to attach to, so
 * "which field is this" is guessed from canvas position + layout width + text size, and
 * "is the user typing" from text growing/shrinking by one char right after IME activity.
 */
final class ComposeFx {
    private ComposeFx() {}

    /** Set by the Layout.draw hook; >0 while the outermost Layout.draw is running. */
    static int depth = 0;
    private static volatile long lastIme = 0;
    /** Last time the keyboard reported a real edit (IMM.updateSelection) and where the caret was. */
    private static volatile long lastEdit = 0;
    private static volatile int lastSelEnd = -1;
    private static WeakReference<View> composeView;
    private static FxEntry current;
    private static int dbgCalls, dbgChanges, dbgStats;
    /** The field that is typing/animating right now: kept out of the LRU so other texts can't evict it. */
    private static FxEntry activeEntry;
    private static long activeKey, activeUntil;

    private static final Matrix M = new Matrix();
    private static final float[] V = new float[9];
    private static final RectF R = new RectF();
    private static final Paint P = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Random RND = new Random();

    private static final LinkedHashMap<Long, FxEntry> MAP = new LinkedHashMap<Long, FxEntry>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, FxEntry> e) { return size() > 256; }
    };

    private static final class Anim {
        final int index; long start;
        boolean overlay;
        Anim(int i, long s) { index = i; start = s; }
    }

    private static final class Particle {
        float x, y, vx, vy, size; long born; int life;
    }

    private static final class FxEntry {
        String last = "";
        String prev = "";
        final ArrayList<Anim> anims = new ArrayList<>();
        final ArrayList<Particle> parts = new ArrayList<>();
        final ArrayList<Integer> bursts = new ArrayList<>();
        long animStart;
        int drawsSince;
        boolean redrawWorks;
        boolean logged;
        long changedAt;
        long lastDrawAt, sumGap, maxGap;
        int actFrames;
        boolean restorePending;
        float tx, size;
        long lastSeen;
    }

    // ------------------------------------------------------------------ IME

    static void onSelection(int selEnd) {
        lastEdit = SystemClock.uptimeMillis();
        lastSelEnd = selEnd;
    }

    /**
     * Is this text change plausibly the user typing into it? Counters, badges and list texts that
     * change right after the keyboard was used (Facebook reaction counts, Threads counters) must not
     * be treated as typing. A real edit comes with a fresh selection report whose caret sits at the end of that text.
     */
    private static boolean edited(long now, int len, boolean firstLetter) {
        if (lastEdit == 0) {
            // This app never sent a selection report (Compose text fields in Threads, for example).
            // Real typing comes with a keyboard call and a fresh caret report within a few ms; labels
            // and badges that change on their own half a second later have neither.
            if (now - lastIme > 450) return false;
            if (anchorAt == 0) return true;
            if (now - anchorAt >= 400) return false;
            // the keyboard's own caret must be at the end of this text; a badge or counter that
            // changed while the search box (with another text length) is still focused never is
            int s = anchorSelEnd;
            if (s < 0) return true;
            return firstLetter ? s == 1 : Math.abs(s - len) <= 1;
        }
        if (now - lastEdit > 450) return false;
        // typing and deleting both happen at the end of the text, so the caret sits right after the
        // last letter; counters and other texts that changed on their own never line up like that
        return lastSelEnd == len && (!firstLetter || len == 1);
    }

    static void onIme(Object v) {
        lastIme = SystemClock.uptimeMillis();
        if (!(v instanceof View)) return;
        String n = v.getClass().getName();
        boolean compose = n.contains("ComposeView");
        if (!compose && v instanceof android.view.ViewGroup && !(v instanceof android.widget.TextView)
                && !n.contains("WebView") && !n.contains("Flutter") && !n.contains("RecyclerView")) {
            // Apps that obfuscate their classes (for example the Claude app) hide the AndroidComposeView
            // under a name like m4.b2. A plain ViewGroup that receives keyboard input is Compose's host.
            compose = true;
        }
        if (compose) composeView = new WeakReference<>((View) v);
    }

    // ------------------------------------------------------------- Layout hooks

    /** @return true if canvas.save() was called (finish() must restore). */
    static boolean prepare(Layout l, Canvas c) {
        Config.maybeReload();
        current = null;
        if (!Config.COMPOSE_FX) return false;
        CharSequence cs = l.getText();
        int len = cs.length();
        long now = SystemClock.uptimeMillis();
        // Texts over 300 letters are only handled while the keyboard is in use (a long message being typed);
        // long texts that are just shown, like message bubbles, are left alone so they cost nothing.
        if (len > 300 && (len > 20000 || now - lastIme > 3000L)) return false;
        // nobody typed lately and nothing is animating: don't touch the (many) other texts at all
        if (activeEntry == null && now - lastIme > 30000) return false;
        dbgCalls++;
        if (Config.DEBUG_LOG && (dbgCalls == 1 || dbgCalls == 30 || dbgCalls == 300)) {
            Xp.log("TypeFx[compose]: Layout.draw seen x" + dbgCalls + " len=" + len
                    + " imeAge=" + (now - lastIme) + "ms view=" + (composeView != null));
        }
        long key = keyOf(l, c);
        float size = l.getPaint().getTextSize();
        if (!OG.isEmpty()) markRestoredByField(now, curTx, size);
        FxEntry e = (activeEntry != null && key == activeKey) ? activeEntry : MAP.get(key);
        if (e == null) {
            // The key contains the layout width, which grows with every letter once the field is wider
            // than its minimum. Same field = same x + text size + text one char longer/shorter.
            e = findContinuation(cs, curTx, size, now);
            if (e != null) {
                MAP.put(key, e);
                if (e == activeEntry) activeKey = key;
            } else {
                // Long single-line text that scrolls sideways moves the field's x with every letter, so
                // it looks like a new field each time. Same size, text one letter longer/shorter and a
                // long text: it is the same field, scrolling. Stop animating it and release its letters.
                FxEntry sc = findScrolling(cs, size, now);
                if (sc != null && FOLLOW_SCROLL) {
                    // same field, its content scrolled: keep animating and let refreshGlyphs() move the letters
                    if (Config.DEBUG_LOG && dbgScroll < 40) {
                        dbgScroll++;
                        Xp.log("TypeFx[compose]: follow scroll tx " + sc.tx + "->" + curTx + " len=" + len);
                    }
                    sc.tx = curTx;
                    sc.size = size;
                    MAP.put(key, sc);
                    if (sc == activeEntry) activeKey = key;
                    e = sc;
                } else if (sc != null) {
                    dropGlyphsOf(sc, now);
                    sc.tx = curTx;
                    sc.size = size;
                    sc.prev = sc.last;
                    sc.last = cs.toString();
                    sc.changedAt = now;
                    sc.lastSeen = now;
                    MAP.put(key, sc);
                    if (sc == activeEntry) activeKey = key;
                    return false;
                }
            }
        }
        long prevSeen = now;
        if (e == null) {
            e = new FxEntry();
            // First letter typed into a field we have never drawn (the bar swaps to a new field when
            // focused): start from an empty text so this letter animates too.
            boolean first = len == 1 && edited(now, len, true);
            e.last = first ? "" : cs.toString();
            e.tx = curTx;
            e.size = size;
            e.lastSeen = now;
            MAP.put(key, e);
            if (!first) return false;
        } else {
            prevSeen = e.lastSeen;
            adopt(e, cs, size, now);
            if (activeEntry == e) activeKey = key;
        }
        e.lastSeen = now;
        current = e;
        // field was cleared / not drawn for a moment and now holds a single new letter: that is a first letter
        if (len == 1 && e.last.length() != 0 && !sameText(e.last, cs)
                && now - prevSeen > 250 && edited(now, len, true)) {
            e.last = "";
            e.prev = "";
        }

        // A single line that is wider than its box scrolls sideways while you type. The animated letter
        // can't follow that scrolling, so it ended up doubled over its neighbours: leave those alone.
        boolean ovf = !FOLLOW_SCROLL && (!OG.isEmpty() || !sameText(e.last, cs)) && overflowing(l, c);
        if (ovf && !OG.isEmpty()) dropGlyphsOf(e, now);

        if (!sameText(e.last, cs)) {
            String cur = cs.toString();
            if (Config.DEBUG_LOG && dbgChanges < 30) {
                dbgChanges++;
                Xp.log("TypeFx[compose]: text " + e.last.length() + "->" + len
                        + " imeAge=" + (now - lastIme) + "ms");
            }
            if (!ovf && edited(now, len, false) && !(cur.equals(e.prev) && now - e.changedAt < 120)) {
                int ll = e.last.length();
                if (len == ll + 1 && cur.startsWith(e.last)) {
                    probe(l, c, len);
                    if (!Config.COMPOSE_TYPING_ANIM) { e.prev = e.last; e.last = cur; return false; }
                    Anim na = new Anim(ll, now);
                    e.anims.add(na);
                    if (Config.COMPOSE_OVERLAY && Config.TYPING_ANIM) na.overlay = startOverlay(e, na, l, c, cs, now);
                    e.animStart = now;
                    e.drawsSince = 0;
                    debug(e, "typing detected (redrawWorks=" + e.redrawWorks + ")");
                    activeEntry = e; activeKey = key; activeUntil = now + 2500;
                } else if (len < ll && ll - len <= 4 && e.last.startsWith(cur)) {
                    boolean ov = Config.COMPOSE_OVERLAY && Config.DELETE_PARTICLES
                            && startBurst(l, c, cs, len, ll - len, now);
                    if (!ov) { for (int k = len; k < ll; k++) e.bursts.add(len); }
                    activeEntry = e; activeKey = key; activeUntil = now + 2500;
                    if (Config.DEBUG_LOG && dbgDel < 40) {
                        dbgDel++;
                        Xp.log("TypeFx[compose]: delete detected at " + len + " (x" + (ll - len) + ") overlay=" + ov);
                    }
                } else {
                    if (!OG.isEmpty() && !related(cur, e.last)) dropGlyphsOf(e, now);
                    if (Config.DEBUG_LOG && dbgIgn < 60) {
                        dbgIgn++;
                        Xp.log("TypeFx[compose]: change not typing/delete " + ll + "->" + len);
                    }
                }
            } else {
                if (!OG.isEmpty() && !related(cur, e.last)) dropGlyphsOf(e, now);
                if (Config.DEBUG_LOG && dbgIgn < 60) {
                    dbgIgn++;
                    Xp.log("TypeFx[compose]: change ignored " + e.last.length() + "->" + len
                            + " imeAge=" + (now - lastIme) + "ms anchorAge=" + (now - anchorAt)
                            + "ms caret=" + anchorSelEnd + " lastEdit=" + (lastEdit == 0 ? -1 : now - lastEdit) + "ms");
                }
            }
            e.prev = e.last;
            e.last = cur;
            e.changedAt = now;
        }

        for (Iterator<Anim> it = e.anims.iterator(); it.hasNext(); ) {
            if (now - it.next().start >= Config.TYPE_DURATION_MS) it.remove();
        }
        if (!OG.isEmpty()) {
            markRestored(e, now);
            refreshGlyphs(e, l, c, cs);
        }
        if (e.anims.isEmpty() && e.actFrames > 0) {
            if (Config.DEBUG_LOG && dbgStats < 40) {
                dbgStats++;
                Xp.log("TypeFx[compose]: frame stats draws=" + e.actFrames + " avgGap="
                        + (e.sumGap / e.actFrames) + "ms maxGap=" + e.maxGap + "ms");
            }
            e.actFrames = 0; e.sumGap = 0; e.maxGap = 0; e.lastDrawAt = 0;
        }
        if (e.anims.isEmpty() || !Config.TYPING_ANIM) return false;
        if (e.lastDrawAt != 0 && now - e.lastDrawAt < 400) {
            long gap = now - e.lastDrawAt;
            e.sumGap += gap;
            if (gap > e.maxGap) e.maxGap = gap;
            e.actFrames++;
        }
        e.lastDrawAt = now;

        e.drawsSince++;
        if (!e.redrawWorks && e.drawsSince >= 3 && now - e.animStart >= 30) {
            e.redrawWorks = true;
            Xp.log("TypeFx[compose]: redraw works, hiding the real glyph during the animation");
        }
        if (!e.redrawWorks) {
            // The counting above never reached 3 draws on the new Instagram, yet the video shows the
            // animated copy moving every frame, so the host does redraw. Trust the compose view.
            View cv = composeView != null ? composeView.get() : null;
            if (cv == null) return false; // can't safely hide the real char yet
            e.redrawWorks = true;
            if (Config.DEBUG_LOG) Xp.log("TypeFx[compose]: hiding the real glyph (compose view known)");
        }

        c.save();
        for (Anim a : e.anims) {
            if (!drawable(cs, a.index)) continue;
            charRect(l, a.index, R);
            c.clipOutRect(R);
        }
        return true;
    }

    static void finish(Layout l, Canvas c, boolean saved) {
        if (saved) c.restore();
        FxEntry e = current;
        current = null;
        if (e == null) return;

        long now = SystemClock.uptimeMillis();
        CharSequence cs = l.getText();
        float dp = Resources.getSystem().getDisplayMetrics().density;
        int color = l.getPaint().getColor();
        if ((color >>> 24) == 0) color = 0xFFFFFFFF;
        boolean inCanvasAnim = false, overlayAnim = false;
        for (Anim a : e.anims) { if (a.overlay) overlayAnim = true; else inCanvasAnim = true; }
        boolean more = saved && !(overlayAnim && !inCanvasAnim);

        if (!e.bursts.isEmpty()) {
            if (Config.DELETE_PARTICLES) {
                P.set(l.getPaint());
                float w = P.measureText("n") * 0.5f;
                for (int idx : e.bursts) {
                    int i = Math.max(0, Math.min(idx, cs.length()));
                    int line = l.getLineForOffset(i);
                    float cx = l.getPrimaryHorizontal(i) + w;
                    float cy = (l.getLineTop(line) + l.getLineBottom(line)) * 0.5f;
                    for (int k = 0; k < Config.PARTICLES_PER_CHAR; k++) {
                        Particle p = new Particle();
                        p.x = cx + (RND.nextFloat() - 0.5f) * w;
                        p.y = cy + (RND.nextFloat() - 0.5f) * dp * 6f;
                        p.vx = (RND.nextFloat() - 0.5f) * 2f * Config.PARTICLE_SPEED_DP * dp;
                        p.vy = (-RND.nextFloat() * Config.PARTICLE_SPEED_DP - 8f) * dp;
                        p.size = (Config.PARTICLE_SIZE_MIN_DP + RND.nextFloat()
                                * (Config.PARTICLE_SIZE_MAX_DP - Config.PARTICLE_SIZE_MIN_DP)) * dp;
                        p.born = now;
                        p.life = Config.PARTICLE_LIFE_MIN_MS + RND.nextInt(Math.max(1,
                                Config.PARTICLE_LIFE_MAX_MS - Config.PARTICLE_LIFE_MIN_MS));
                        e.parts.add(p);
                    }
                }
            }
            e.bursts.clear();
        }

        if (Config.TYPING_ANIM) {
            for (Anim a : e.anims) {
                if (a.overlay || !drawable(cs, a.index)) continue;
                float t = Math.min(1f, (now - a.start) / (float) Config.TYPE_DURATION_MS);
                int line = l.getLineForOffset(a.index);
                float x = l.getPrimaryHorizontal(a.index);
                float base = l.getLineBaseline(line);
                P.set(l.getPaint());
                float w = P.measureText(cs, a.index, a.index + 1);
                int n = Config.TRAIL_GHOSTS;
                for (int g = n; g >= 1; g--) {
                    float tg = t - g * Config.TRAIL_STEP;
                    if (tg <= 0f) continue;
                    float am = Config.TRAIL_ALPHA * ((n - g + 1) / (float) (n + 1)) * (1f - t);
                    TextFx.glyph(c, P, cs, a.index, x, base, w, tg, am, dp, color);
                }
                TextFx.glyph(c, P, cs, a.index, x, base, w, t, 1f, dp, color);
                more = true;
            }
        }

        if (!e.parts.isEmpty()) {
            float g = Config.PARTICLE_GRAVITY_DP * dp;
            P.reset();
            P.setAntiAlias(true);
            for (Iterator<Particle> it = e.parts.iterator(); it.hasNext(); ) {
                Particle pt = it.next();
                float age = now - pt.born;
                if (age >= pt.life) { it.remove(); continue; }
                float s = age / 1000f;
                float f = 1f - age / pt.life;
                P.setColor(color);
                P.setAlpha((int) ((color >>> 24) * f * 0.9f));
                FxShapes.draw(c, P, pt.x + pt.vx * s, pt.y + pt.vy * s + 0.5f * g * s * s,
                        pt.size * (0.5f + 0.5f * f), pt.vx, pt.vy + g * s, pt);
                more = true;
            }
        }

        if (!more && activeEntry == e && now > activeUntil) activeEntry = null;
        if (more) {
            final View v = composeView != null ? composeView.get() : null;
            if (v != null) {
                v.postInvalidateOnAnimation();
                if (saved && !e.restorePending) {
                    // safety: one more redraw after the animation so the hidden glyph always comes back
                    e.restorePending = true;
                    final FxEntry fe = e;
                    v.postDelayed(new Runnable() {
                        @Override public void run() { fe.restorePending = false; v.invalidate(); }
                    }, Config.TYPE_DURATION_MS + 120L);
                }
            }
        }
    }

    // ------------------------------------------------------------ overlay layer
    //
    // Compose only re-records its text a few times a second, so an animation drawn inside the text
    // can't be smooth. Instead the animated letter is drawn in a ViewOverlay on top of the window
    // (its own 60 fps clock) while Compose only has to hide the real letter once and bring it back.

    /** Debug: draw a thin red box around where the overlay thinks the letter is. */
    private static final boolean OVERLAY_DEBUG = false;

    /**
     * A single line that is wider than its box scrolls sideways while you type. true: keep animating and
     * move the animated letters with the scrolling text. false: pause the animation once the text scrolls
     * (the behaviour before this switch existed). If the letters ever look doubled at the right end of a
     * long text, set this to false.
     */
    private static final boolean FOLLOW_SCROLL = true;
    private static int dbgScroll;

    private static volatile float[] anchorVals;
    private static volatile long anchorAt;

    /** Called with every CursorAnchorInfo the app sends to the keyboard: matrix = field -> screen. */
    private static volatile int anchorSelEnd = -1;
    private static volatile float anchorCaretH, anchorCaretBottom;
    private static volatile boolean anchorCaretOk;

    static void onAnchor(CursorAnchorInfo info) {
        try {
            float[] v = new float[9];
            info.getMatrix().getValues(v);
            float h = info.getInsertionMarkerHorizontal();
            float bt = info.getInsertionMarkerBottom();
            anchorCaretH = h;
            anchorCaretBottom = bt;
            anchorCaretOk = !Float.isNaN(h) && !Float.isNaN(bt);
            anchorVals = v;
            anchorAt = SystemClock.uptimeMillis();
            anchorSelEnd = info.getSelectionEnd();
        } catch (Throwable ignored) { }
    }

    private static final float[] CAL = new float[2];
    private static final float[] CPT = new float[2];
    private static int dbgCalib;

    /**
     * Where the keyboard says the caret is (field space, from the newest anchor) against where our layout
     * and canvas matrix put it. The difference is whatever the scrolling of a tall or long field adds on top
     * of the canvas matrix. Result in CAL (field space px). False: keep the old placement.
     */
    private static boolean calibrate(Layout l, CharSequence cs, Matrix m) {
        try {
            long now = SystemClock.uptimeMillis();
            if (!anchorCaretOk || now - anchorAt > 400L) return false;
            int off = anchorSelEnd;
            if (off < 0 || off > cs.length()) return false;
            int line = l.getLineForOffset(off);
            CPT[0] = l.getPrimaryHorizontal(off);
            CPT[1] = l.getLineBottom(line);
            m.mapPoints(CPT);
            float dx = anchorCaretH - CPT[0];
            float dy = anchorCaretBottom - CPT[1];
            float size = l.getPaint().getTextSize();
            if (Math.abs(dx) > l.getWidth() + size || Math.abs(dy) > l.getHeight() + size) return false;
            CAL[0] = dx;
            CAL[1] = dy;
            if (Config.DEBUG_LOG && dbgCalib < 70 && (dbgCalib < 8 || Math.abs(dx) > 2f || Math.abs(dy) > 2f)) {
                dbgCalib++;
                Xp.log("TypeFx[calib]: dx=" + dx + " dy=" + dy + " off=" + off + " len=" + cs.length()
                        + " lines=" + l.getLineCount() + " caretH=" + anchorCaretH + " caretBottom=" + anchorCaretBottom
                        + " lineBottom=" + l.getLineBottom(line) + " mapped=" + CPT[0] + "," + CPT[1]
                        + " layoutH=" + l.getHeight() + " anchorAge=" + (now - anchorAt) + "ms");
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static final class OGlyph {
        FxEntry entry; Anim anim;
        String ch; Paint paint;
        float x, base, w, dp; int color;
        long start, created, restoredAt; boolean restored;
        float tx, size, ax, nw, nh, cdx, cdy;
        final RectF clip = new RectF(); boolean hasClip;
        final float[] cm = new float[9];
        final RectF local = new RectF();
        final float[] vals = new float[9];
        final RectF sr = new RectF();
    }

    private static final ArrayList<OGlyph> OG = new ArrayList<>();
    private static OverlayDrawable overlay;
    private static ViewGroup overlayHost, wantHost;
    private static boolean frameQueued;
    private static int dbgOverlay;
    private static final Matrix OM = new Matrix();
    private static final Matrix CM2 = new Matrix();
    private static final Matrix TM = new Matrix();
    private static final Paint BP = new Paint(Paint.ANTI_ALIAS_FLAG);

    /**
     * field -> screen with the LATEST keyboard anchor, so the overlay follows a field that is still
     * moving (the message bar grows by a line when the text wraps). Falls back to the matrix from
     * when the effect started if the newest anchor belongs to a different field.
     */
    private static void liveMatrix(float[] cm, float ax, float[] frozen, float cdx, float cdy, Matrix out) {
        float[] av = anchorVals;
        if (av != null && Math.abs(av[Matrix.MTRANS_X] - ax) < 4f) {
            out.setValues(av);
            out.preTranslate(cdx, cdy);
            CM2.setValues(cm);
            out.preConcat(CM2);
        } else {
            out.setValues(frozen);
        }
    }

    private static final class OBurst {
        final ArrayList<Particle> parts = new ArrayList<>();
        final float[] cm = new float[9], vals = new float[9];
        float ax, dp, cdx, cdy; int color, maxLife; long start;
        final RectF local = new RectF(), sr = new RectF();
    }

    private static final ArrayList<OBurst> OB = new ArrayList<>();
    private static int dbgDel, dbgIgn;

    private static ViewGroup overlayRoot(long now) {
        if (Looper.myLooper() != Looper.getMainLooper()) return null;
        float[] av = anchorVals;
        if (av == null || now - anchorAt > 30000) return null;
        View cv = composeView != null ? composeView.get() : null;
        if (cv == null) return null;
        View rv = cv.getRootView();
        return rv instanceof ViewGroup ? (ViewGroup) rv : null;
    }

    /** Deletion particles in the overlay: 60 fps, not clipped by the text box, no Compose redraws needed. */
    private static boolean startBurst(Layout l, Canvas c, CharSequence cs, int idx, int count, long now) {
        try {
            ViewGroup root = overlayRoot(now);
            if (root == null) return false;
            float[] av = anchorVals;
            OBurst b = new OBurst();
            b.start = now;
            b.dp = Resources.getSystem().getDisplayMetrics().density;
            b.color = l.getPaint().getColor();
            if ((b.color >>> 24) == 0) b.color = 0xFFFFFFFF;
            P.set(l.getPaint());
            float w = P.measureText("n") * 0.5f;
            int i = Math.max(0, Math.min(idx, cs.length()));
            int line = l.getLineForOffset(i);
            float cx = l.getPrimaryHorizontal(i) + w;
            float cy = (l.getLineTop(line) + l.getLineBottom(line)) * 0.5f;
            for (int k = 0; k < count; k++) {
                for (int n = 0; n < Config.PARTICLES_PER_CHAR; n++) {
                    Particle p = new Particle();
                    p.x = cx + k * w * 2f + (RND.nextFloat() - 0.5f) * w;
                    p.y = cy + (RND.nextFloat() - 0.5f) * b.dp * 6f;
                    p.vx = (RND.nextFloat() - 0.5f) * 2f * Config.PARTICLE_SPEED_DP * b.dp;
                    p.vy = (-RND.nextFloat() * Config.PARTICLE_SPEED_DP - 8f) * b.dp;
                    p.size = (Config.PARTICLE_SIZE_MIN_DP + RND.nextFloat()
                            * (Config.PARTICLE_SIZE_MAX_DP - Config.PARTICLE_SIZE_MIN_DP)) * b.dp;
                    p.born = now;
                    p.life = Config.PARTICLE_LIFE_MIN_MS + RND.nextInt(Math.max(1,
                            Config.PARTICLE_LIFE_MAX_MS - Config.PARTICLE_LIFE_MIN_MS));
                    if (p.life > b.maxLife) b.maxLife = p.life;
                    b.parts.add(p);
                }
            }
            c.getMatrix(M);
            M.getValues(b.cm);
            if (calibrate(l, cs, M)) { b.cdx = CAL[0]; b.cdy = CAL[1]; }
            Matrix total = new Matrix();
            total.setValues(av);
            total.preTranslate(b.cdx, b.cdy);
            total.preConcat(M);
            total.getValues(b.vals);
            b.ax = av[Matrix.MTRANS_X];
            float r = 110f * b.dp;
            b.local.set(cx - r, cy - r, cx + r + count * w * 2f, cy + r);
            b.sr.set(b.local);
            total.mapRect(b.sr);
            OB.add(b);
            wantHost = root;
            queueFrame(0);
            return true;
        } catch (Throwable t) {
            Xp.log("TypeFx[overlay]: burst failed " + t);
            return false;
        }
    }
    private static final Paint DP = new Paint(Paint.ANTI_ALIAS_FLAG);

    private static final Choreographer.FrameCallback FRAME = new Choreographer.FrameCallback() {
        @Override public void doFrame(long frameTimeNanos) { frameQueued = false; tickOverlay(); }
    };

    private static void queueFrame(long delayMs) {
        if (frameQueued) return;
        frameQueued = true;
        if (delayMs <= 0) Choreographer.getInstance().postFrameCallback(FRAME);
        else Choreographer.getInstance().postFrameCallbackDelayed(FRAME, delayMs);
    }

    private static boolean startOverlay(FxEntry e, Anim a, Layout l, Canvas c, CharSequence cs, long now) {
        try {
            if (Looper.myLooper() != Looper.getMainLooper()) return false;
            float[] av = anchorVals;
            if (av == null || now - anchorAt > 30000) return false;
            View cv = composeView != null ? composeView.get() : null;
            if (cv == null) return false;
            View rv = cv.getRootView();
            if (!(rv instanceof ViewGroup)) return false;
            if (!drawable(cs, a.index)) return false;

            Matrix am = new Matrix();
            am.setValues(av);
            c.getMatrix(M);
            OGlyph g = new OGlyph();
            if (calibrate(l, cs, M)) { g.cdx = CAL[0]; g.cdy = CAL[1]; }
            Matrix total = new Matrix(am);
            total.preTranslate(g.cdx, g.cdy);
            total.preConcat(M);

            g.entry = e; g.anim = a; g.start = now; g.created = now;
            g.tx = curTx; g.size = l.getPaint().getTextSize();
            g.ch = String.valueOf(cs.charAt(a.index));
            int line = l.getLineForOffset(a.index);
            g.x = l.getPrimaryHorizontal(a.index);
            g.base = l.getLineBaseline(line);
            g.paint = new Paint(l.getPaint());
            g.paint.setAntiAlias(true);
            g.w = g.paint.measureText(g.ch);
            g.dp = Resources.getSystem().getDisplayMetrics().density;
            g.color = l.getPaint().getColor();
            if ((g.color >>> 24) == 0) g.color = 0xFFFFFFFF;
            total.getValues(g.vals);
            M.getValues(g.cm);
            g.nw = c.getWidth();
            g.nh = c.getHeight();
            if (c.getClipBounds(CLIP)) { g.clip.set(CLIP); g.hasClip = true; }
            g.ax = av[Matrix.MTRANS_X];
            float size = g.paint.getTextSize();
            g.local.set(g.x - g.w, g.base - size * 2.2f, g.x + g.w * 2f, g.base + size * 0.9f);
            g.sr.set(g.local);
            total.mapRect(g.sr);

            holdUntilVisible(g, now);
            OG.add(g);
            wantHost = (ViewGroup) rv;
            queueFrame(0);

            final View vv = cv;
            Runnable inval = new Runnable() { @Override public void run() { vv.invalidate(); } };
            vv.postDelayed(inval, Config.TYPE_DURATION_MS + 100L);
            vv.postDelayed(inval, Config.TYPE_DURATION_MS + 500L);

            if (Config.DEBUG_LOG && dbgOverlay < 6) {
                dbgOverlay++;
                Xp.log("TypeFx[overlay]: start idx=" + a.index + " ch=" + g.ch + " x=" + g.x + " base=" + g.base
                        + " screenRect=" + g.sr + " anchorTy=" + av[Matrix.MTRANS_Y] + " anchorAge=" + (now - anchorAt) + "ms");
            }
            return true;
        } catch (Throwable t) {
            Xp.log("TypeFx[overlay]: start failed " + t);
            return false;
        }
    }

    /**
     * The text box scrolls a little behind the caret, so a freshly typed letter can be laid out past the
     * right edge of the box for the first fraction of a second, where nothing is visible. Start its
     * animation (and keep the real letter hidden) only once it has come into view, otherwise the whole
     * animation plays unseen and the letter just pops in.
     */
    private static void holdUntilVisible(OGlyph g, long now) {
        if (!FOLLOW_SCROLL || !g.hasClip || g.restored) return;
        if (now - g.created > 900L) return;
        if (g.x + g.w * 0.5f > g.clip.right) {
            g.start = now;
            g.anim.start = now;
        }
    }

    /**
     * Word wrap moves letters that were typed a moment ago to the next line. Follow the real layout
     * on every redraw, otherwise the animated copy is left behind at its old spot.
     */
    private static void refreshGlyphs(FxEntry e, Layout l, Canvas c, CharSequence cs) {
        boolean got = false;
        for (OGlyph g : OG) {
            if (g.entry != e || g.restored) continue;
            int i = g.anim.index;
            if (i >= cs.length() || cs.charAt(i) != g.ch.charAt(0)) continue;
            if (!got) { c.getMatrix(M); got = true; }
            int line = l.getLineForOffset(i);
            g.x = l.getPrimaryHorizontal(i);
            g.base = l.getLineBaseline(line);
            M.getValues(g.cm);
            if (c.getClipBounds(CLIP)) { g.clip.set(CLIP); g.hasClip = true; }
            holdUntilVisible(g, SystemClock.uptimeMillis());
            if (calibrate(l, cs, M)) { g.cdx = CAL[0]; g.cdy = CAL[1]; }
            if (FOLLOW_SCROLL) {
                g.tx = curTx;
                // the field moved (scrolled): rebuild the field->screen matrix from the newest keyboard anchor
                float[] av = anchorVals;
                if (av != null && SystemClock.uptimeMillis() - anchorAt < 600L) {
                    TM.setValues(av);
                    TM.preTranslate(g.cdx, g.cdy);
                    TM.preConcat(M);
                    TM.getValues(g.vals);
                    g.ax = av[Matrix.MTRANS_X];
                }
            }
            g.nw = c.getWidth();
            g.nh = c.getHeight();
            float size = g.paint.getTextSize();
            g.local.set(g.x - g.w, g.base - size * 2.2f, g.x + g.w * 2f, g.base + size * 0.9f);
        }
    }

    /** A Layout.draw of this field without clipping out the glyph means the real letter is back. */
    private static void markRestored(FxEntry e, long now) {
        for (OGlyph g : OG) {
            if (g.entry != e || g.restored) continue;
            boolean still = false;
            for (Anim a : e.anims) { if (a == g.anim) { still = true; break; } }
            if (!still) { g.restored = true; g.restoredAt = now; }
        }
    }

    /**
     * The field's text changed in a way we can't follow (long single-line text that switches to a
     * shortened "abc...xyz" form, or a screen that rebuilt the field). Glyphs we still hold for it
     * would stay on screen at their old position, so release them.
     */
    /** One text is the other one with letters added or removed at the end (typing, batches, deletes). */
    private static boolean related(String a, String b) {
        return a.startsWith(b) || b.startsWith(a);
    }

    private static final android.graphics.Rect CLIP = new android.graphics.Rect();

    /** True when the text is wider than the visible box, i.e. the field scrolls sideways. */
    private static boolean overflowing(Layout l, Canvas c) {
        try {
            float vis = c.getWidth();
            if (c.getClipBounds(CLIP) && CLIP.width() > 0) vis = Math.min(vis, CLIP.width());
            int last = l.getLineCount() - 1;
            float dp = Resources.getSystem().getDisplayMetrics().density;
            return l.getLineWidth(last) > vis + 1f * dp;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void dropGlyphsOf(FxEntry e, long now) {
        for (OGlyph g : OG) {
            if (g.entry == e && !g.restored) { g.restored = true; g.restoredAt = now - 100L; }
        }
        // the real letters were hidden for these animations; show them again right away,
        // otherwise there is a gap in the text until the animation time runs out
        e.anims.clear();
    }

    /** Fallback: any later draw of this same field (same x, same text size) shows the real letter again. */
    private static void markRestoredByField(long now, float tx, float size) {
        for (OGlyph g : OG) {
            if (g.restored || now - g.start < Config.TYPE_DURATION_MS + 60L) continue;
            if (Math.abs(g.tx - tx) < 1.5f && Math.abs(g.size - size) < 0.5f) {
                g.restored = true;
                g.restoredAt = now;
            }
        }
    }

    private static FxEntry findContinuation(CharSequence cs, float tx, float size, long now) {
        int len = cs.length();
        FxEntry best = null;
        for (FxEntry c : MAP.values()) {
            if (now - c.lastSeen > 15000L) continue;
            if (Math.abs(c.tx - tx) >= 1.5f || Math.abs(c.size - size) >= 0.5f) continue;
            int cl = c.last.length();
            if (Math.abs(cl - len) > 1) continue;
            boolean related = len >= cl ? startsWith(cs, c.last) : c.last.startsWith(cs.toString());
            if (related) best = better(best, c);
        }
        return best;
    }

    /** Several entries can describe the same field; the one seen last (or the active one) is the live one. */
    private static FxEntry better(FxEntry best, FxEntry c) {
        if (best == null) return c;
        if (c.lastSeen > best.lastSeen) return c;
        if (c.lastSeen == best.lastSeen && c == activeEntry) return c;
        return best;
    }

    private static boolean ownsGlyph(FxEntry o) {
        for (OGlyph g : OG) { if (g.entry == o) return true; }
        return false;
    }

    /**
     * A fast jump of several letters, or a scroll step, can leave an older entry for the same field that
     * still owns animated letters. Nobody hides, moves or releases those letters any more, so they show
     * doubled next to the real text. Move everything of such an entry over to the live one.
     */
    private static void adopt(FxEntry e, CharSequence cs, float size, long now) {
        if (!FOLLOW_SCROLL) return;
        int len = cs.length();
        if (len < 8) return;
        for (FxEntry o : MAP.values()) {
            if (o == e || now - o.lastSeen > 1500L || Math.abs(o.size - size) >= 0.5f) continue;
            if (o.anims.isEmpty() && o.parts.isEmpty() && o.bursts.isEmpty() && !ownsGlyph(o)) continue;
            int ol = o.last.length();
            if (ol < 8 || Math.abs(ol - len) > 6) continue;
            boolean rel = len >= ol ? startsWith(cs, o.last) : o.last.startsWith(cs.toString());
            if (!rel) continue;
            e.anims.addAll(o.anims); o.anims.clear();
            e.parts.addAll(o.parts); o.parts.clear();
            e.bursts.addAll(o.bursts); o.bursts.clear();
            for (OGlyph g : OG) { if (g.entry == o) g.entry = e; }
            if (activeEntry == o) activeEntry = e;
            if (Config.DEBUG_LOG && dbgScroll < 24) {
                dbgScroll++;
                Xp.log("TypeFx[compose]: merged a duplicate field entry len=" + len);
            }
        }
    }

    /** Same field after its content scrolled sideways: long text, one letter more or less, same size. */
    private static FxEntry findScrolling(CharSequence cs, float size, long now) {
        int len = cs.length();
        if (len < 8) return null;
        int tol = FOLLOW_SCROLL ? 4 : 1;
        FxEntry best = null;
        for (FxEntry c : MAP.values()) {
            if (now - c.lastSeen > 2000L) continue;
            if (Math.abs(c.size - size) >= 0.5f) continue;
            int cl = c.last.length();
            if (cl < 8 || Math.abs(cl - len) > tol) continue;
            boolean related = len >= cl ? startsWith(cs, c.last) : c.last.startsWith(cs.toString());
            if (related) best = better(best, c);
        }
        return best;
    }

    private static boolean startsWith(CharSequence cs, String prefix) {
        if (prefix.length() > cs.length()) return false;
        for (int i = 0; i < prefix.length(); i++) {
            if (cs.charAt(i) != prefix.charAt(i)) return false;
        }
        return true;
    }

    private static void ensureOverlay() {
        ViewGroup host = wantHost;
        if (host == null) return;
        if (overlay != null && overlayHost == host) return;
        if (overlay != null && overlayHost != null) {
            try { overlayHost.getOverlay().remove(overlay); } catch (Throwable ignored) { }
        }
        overlay = new OverlayDrawable(host);
        overlayHost = host;
        overlay.updateBounds();
        host.getOverlay().add(overlay);
    }

    private static void tickOverlay() {
        try {
            long now = SystemClock.uptimeMillis();
            ensureOverlay();
            boolean moving = false;
            for (Iterator<OGlyph> it = OG.iterator(); it.hasNext(); ) {
                OGlyph g = it.next();
                long age = now - g.start;
                if ((g.restored && now - g.restoredAt > 80) || age > Config.TYPE_DURATION_MS + 1200L) {
                    it.remove();
                    continue;
                }
                if (age < Config.TYPE_DURATION_MS) moving = true;
            }
            for (Iterator<OBurst> it = OB.iterator(); it.hasNext(); ) {
                OBurst b = it.next();
                if (now - b.start > b.maxLife + 30L) it.remove(); else moving = true;
            }
            OverlayDrawable od = overlay;
            if (od == null) { OG.clear(); OB.clear(); return; }
            od.invalidateSelf(); // old bounds still cover glyphs that were just removed
            if (OG.isEmpty() && OB.isEmpty()) {
                try { overlayHost.getOverlay().remove(od); } catch (Throwable ignored) { }
                overlay = null; overlayHost = null; wantHost = null;
                return;
            }
            od.updateBounds();
            queueFrame(moving ? 0 : 50);
        } catch (Throwable t) {
            Xp.log("TypeFx[overlay]: tick failed " + t);
            OG.clear();
            OB.clear();
            overlay = null; overlayHost = null; wantHost = null;
        }
    }

    private static final class OverlayDrawable extends Drawable {
        final ViewGroup host;
        final int[] loc = new int[2];
        OverlayDrawable(ViewGroup h) { host = h; }

        void updateBounds() {
            if (OG.isEmpty() && OB.isEmpty()) return;
            host.getLocationOnScreen(loc);
            int l = Integer.MAX_VALUE, t = Integer.MAX_VALUE, r = Integer.MIN_VALUE, b = Integer.MIN_VALUE;
            for (OGlyph g : OG) {
                liveMatrix(g.cm, g.ax, g.vals, g.cdx, g.cdy, OM);
                g.sr.set(g.local);
                OM.mapRect(g.sr);
                l = Math.min(l, (int) Math.floor(g.sr.left) - loc[0] - 8);
                t = Math.min(t, (int) Math.floor(g.sr.top) - loc[1] - 8);
                r = Math.max(r, (int) Math.ceil(g.sr.right) - loc[0] + 8);
                b = Math.max(b, (int) Math.ceil(g.sr.bottom) - loc[1] + 8);
            }
            for (OBurst bu : OB) {
                liveMatrix(bu.cm, bu.ax, bu.vals, bu.cdx, bu.cdy, OM);
                bu.sr.set(bu.local);
                OM.mapRect(bu.sr);
                l = Math.min(l, (int) Math.floor(bu.sr.left) - loc[0] - 8);
                t = Math.min(t, (int) Math.floor(bu.sr.top) - loc[1] - 8);
                r = Math.max(r, (int) Math.ceil(bu.sr.right) - loc[0] + 8);
                b = Math.max(b, (int) Math.ceil(bu.sr.bottom) - loc[1] + 8);
            }
            setBounds(new Rect(l, t, r, b));
        }

        @Override public void draw(Canvas c) {
            if (OG.isEmpty() && OB.isEmpty()) return;
            long now = SystemClock.uptimeMillis();
            host.getLocationOnScreen(loc);
            for (OGlyph g : OG) {
                float t = Math.min(1f, (now - g.start) / (float) Config.TYPE_DURATION_MS);
                c.save();
                c.translate(-loc[0], -loc[1]);
                liveMatrix(g.cm, g.ax, g.vals, g.cdx, g.cdy, OM);
                c.concat(OM);
                if (g.nw > 0f && g.nh > 0f) {
                    // keep the letter fully visible while it rises from below; the bar has about this much
                    // padding under the text, so it still can't float outside the bar
                    float m = 4f * g.dp;
                    float clipTop = -2f * g.dp;
                    float clipBottom = g.nh;
                    if (g.hasClip) {
                        clipTop = Math.min(clipTop, g.clip.top - 2f * g.dp);
                        clipBottom = Math.max(clipBottom, g.clip.bottom);
                    }
                    c.clipRect(-m, clipTop, Math.max(g.nw, g.x + g.w * 3f) + m, clipBottom + (Config.TYPE_DROP_DP + 6f) * g.dp);
                }
                // The text box scrolls a little behind the caret, so a new letter can be laid out past the right
                // edge for a moment. The real text is clipped there, the overlay must be too (horizontally only,
                // the rising letter still comes up from below the line).
                if (FOLLOW_SCROLL && g.hasClip) {
                    c.clipRect(g.clip.left - 2f * g.dp, -100000f, g.clip.right + 2f * g.dp, 100000f);
                }
                if (t < 1f) {
                    int n = Config.TRAIL_GHOSTS;
                    for (int k = n; k >= 1; k--) {
                        float tg = t - k * Config.TRAIL_STEP;
                        if (tg <= 0f) continue;
                        float am = Config.TRAIL_ALPHA * ((n - k + 1) / (float) (n + 1)) * (1f - t);
                        TextFx.glyph(c, g.paint, g.ch, 0, g.x, g.base, g.w, tg, am, g.dp, g.color);
                    }
                }
                TextFx.glyph(c, g.paint, g.ch, 0, g.x, g.base, g.w, t, 1f, g.dp, g.color);
                if (OVERLAY_DEBUG) {
                    DP.setStyle(Paint.Style.STROKE);
                    DP.setStrokeWidth(2f);
                    DP.setColor(0xFFFF2020);
                    float size = g.paint.getTextSize();
                    c.drawRect(g.x, g.base - size * 0.9f, g.x + g.w, g.base + size * 0.25f, DP);
                }
                c.restore();
            }
            for (OBurst b : OB) {
                float grav = Config.PARTICLE_GRAVITY_DP * b.dp;
                c.save();
                c.translate(-loc[0], -loc[1]);
                liveMatrix(b.cm, b.ax, b.vals, b.cdx, b.cdy, OM);
                c.concat(OM);
                BP.reset();
                BP.setAntiAlias(true);
                for (Particle pt : b.parts) {
                    float age = now - pt.born;
                    if (age < 0 || age >= pt.life) continue;
                    float sec = age / 1000f;
                    float f = 1f - age / pt.life;
                    BP.setColor(b.color);
                    BP.setAlpha((int) ((b.color >>> 24) * f * 0.9f));
                    FxShapes.draw(c, BP, pt.x + pt.vx * sec, pt.y + pt.vy * sec + 0.5f * grav * sec * sec,
                            pt.size * (0.5f + 0.5f * f), pt.vx, pt.vy + grav * sec, pt);
                }
                c.restore();
            }
        }

        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // -------------------------------------------------------------- helpers

    private static int dbgProbe;

    /** Debug: where is the text field on screen, in which coordinates is this canvas? */
    private static void probe(Layout l, Canvas c, int len) {
        if (!Config.DEBUG_LOG || dbgProbe >= 6) return;
        dbgProbe++;
        try {
            View cv = composeView != null ? composeView.get() : null;
            int[] scr = new int[2], win = new int[2];
            int vw = -1, vh = -1;
            if (cv != null) { cv.getLocationOnScreen(scr); cv.getLocationInWindow(win); vw = cv.getWidth(); vh = cv.getHeight(); }
            c.getMatrix(M);
            M.getValues(V);
            Xp.log("TypeFx[probe]: canvasTx=" + V[Matrix.MTRANS_X] + " canvasTy=" + V[Matrix.MTRANS_Y]
                    + " scale=" + V[Matrix.MSCALE_X] + " canvas=" + c.getWidth() + "x" + c.getHeight()
                    + " layout=" + l.getWidth() + "x" + l.getHeight() + " baseline=" + l.getLineBaseline(0)
                    + " caretX=" + l.getPrimaryHorizontal(len) + " size=" + l.getPaint().getTextSize()
                    + " viewScreen=" + scr[0] + "," + scr[1] + " viewWin=" + win[0] + "," + win[1]
                    + " viewSize=" + vw + "x" + vh);
        } catch (Throwable t) {
            Xp.log("TypeFx[probe]: failed " + t);
        }
    }

    private static void debug(FxEntry e, String msg) {
        if (Config.DEBUG_LOG && !e.logged) {
            e.logged = true;
            Xp.log("TypeFx[compose]: " + msg + " view="
                    + (composeView != null && composeView.get() != null));
        }
    }

    private static float curTx, curTy;

    private static long keyOf(Layout l, Canvas c) {
        float tx = 0, ty = 0;
        try {
            c.getMatrix(M);
            M.getValues(V);
            tx = V[Matrix.MTRANS_X];
            ty = V[Matrix.MTRANS_Y];
        } catch (Throwable ignored) { }
        curTx = tx;
        curTy = ty;
        long h = Math.round(tx);
        h = h * 31 + Math.round(ty);
        h = h * 31 + l.getWidth();
        h = h * 31 + Math.round(l.getPaint().getTextSize() * 10f);
        return h;
    }

    private static boolean sameText(String last, CharSequence cs) {
        return last.length() == cs.length() && last.contentEquals(cs);
    }

    private static boolean drawable(CharSequence text, int i) {
        if (i < 0 || i >= text.length()) return false;
        char ch = text.charAt(i);
        return !Character.isWhitespace(ch) && !Character.isSurrogate(ch) && !Character.isISOControl(ch);
    }

    private static void charRect(Layout l, int i, RectF out) {
        int line = l.getLineForOffset(i);
        float x0 = l.getPrimaryHorizontal(i);
        float x1;
        if (l.getLineForOffset(Math.min(i + 1, l.getText().length())) == line && l.getLineEnd(line) >= i + 1) {
            x1 = l.getPrimaryHorizontal(i + 1);
        } else {
            P.set(l.getPaint());
            x1 = x0 + P.measureText(l.getText(), i, i + 1);
        }
        out.set(Math.min(x0, x1) - 1f, l.getLineTop(line), Math.max(x0, x1) + 1f, l.getLineBottom(line));
    }
}
