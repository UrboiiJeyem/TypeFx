package com.jeyemz.typefx;

import android.content.res.Resources;
import android.graphics.Canvas;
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
    private static WeakReference<View> composeView;
    private static FxEntry current;

    private static final Matrix M = new Matrix();
    private static final float[] V = new float[9];
    private static final RectF R = new RectF();
    private static final Paint P = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Random RND = new Random();

    private static final LinkedHashMap<Long, FxEntry> MAP = new LinkedHashMap<Long, FxEntry>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, FxEntry> e) { return size() > 64; }
    };

    private static final class Anim {
        final int index; final long start;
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
    }

    // ------------------------------------------------------------------ IME

    static void onIme(Object v) {
        lastIme = SystemClock.uptimeMillis();
        if (v instanceof View && v.getClass().getName().contains("ComposeView")) {
            composeView = new WeakReference<>((View) v);
        }
    }

    // ------------------------------------------------------------- Layout hooks

    /** @return true if canvas.save() was called (finish() must restore). */
    static boolean prepare(Layout l, Canvas c) {
        Config.maybeReload();
        current = null;
        if (!Config.COMPOSE_FX) return false;
        CharSequence cs = l.getText();
        int len = cs.length();
        if (len > 300) return false;
        long now = SystemClock.uptimeMillis();
        long key = keyOf(l, c);
        FxEntry e = MAP.get(key);
        if (e == null) {
            e = new FxEntry();
            e.last = cs.toString();
            MAP.put(key, e);
            return false;
        }
        current = e;

        if (!sameText(e.last, cs)) {
            String cur = cs.toString();
            if (now - lastIme < 3000 && !cur.equals(e.prev)) {
                int ll = e.last.length();
                if (len == ll + 1 && cur.startsWith(e.last)) {
                    if (!Config.COMPOSE_TYPING_ANIM) { e.prev = e.last; e.last = cur; return false; }
                    e.anims.add(new Anim(ll, now));
                    e.animStart = now;
                    e.drawsSince = 0;
                    debug(e, "typing detected (redrawWorks=" + e.redrawWorks + ")");
                } else if (len == ll - 1 && e.last.startsWith(cur)) {
                    e.bursts.add(len);
                }
            }
            e.prev = e.last;
            e.last = cur;
        }

        for (Iterator<Anim> it = e.anims.iterator(); it.hasNext(); ) {
            if (now - it.next().start >= Config.TYPE_DURATION_MS) it.remove();
        }
        if (e.anims.isEmpty() || !Config.TYPING_ANIM) return false;

        e.drawsSince++;
        if (!e.redrawWorks && e.drawsSince >= 3 && now - e.animStart >= 30) {
            e.redrawWorks = true;
            Xp.log("TypeFx[compose]: redraw works, hiding the real glyph during the animation");
        }
        if (!e.redrawWorks) return false; // can't safely hide the real char yet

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
        boolean more = saved;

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
                if (!drawable(cs, a.index)) continue;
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

        if (more) {
            View v = composeView != null ? composeView.get() : null;
            if (v != null) v.postInvalidateOnAnimation();
        }
    }

    // -------------------------------------------------------------- helpers

    private static void debug(FxEntry e, String msg) {
        if (Config.DEBUG_LOG && !e.logged) {
            e.logged = true;
            Xp.log("TypeFx[compose]: " + msg + " view="
                    + (composeView != null && composeView.get() != null));
        }
    }

    private static long keyOf(Layout l, Canvas c) {
        float tx = 0, ty = 0;
        try {
            c.getMatrix(M);
            M.getValues(V);
            tx = V[Matrix.MTRANS_X];
            ty = V[Matrix.MTRANS_Y];
        } catch (Throwable ignored) { }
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
