package com.jeyemz.typefx;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.RectF;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/** Rounded slider with a floating value bubble while you drag. */
final class FxSlider extends View {

    interface Listener { void onChange(float value, boolean fromUser); }
    interface Fmt { String format(float value); }

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final float dp;
    private final int accent;
    private final float min, max, step;
    private final Fmt fmt;

    private float value;
    private boolean held;
    private Listener listener;

    FxSlider(Context c, int accent, float min, float max, float step, Fmt fmt) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        this.accent = accent;
        this.min = min;
        this.max = max;
        this.step = step;
        this.fmt = fmt;
        value = min;
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(12f * dp);
        setClickable(true);
    }

    void setListener(Listener l) { listener = l; }

    float getValue() { return value; }

    void setValue(float v) {
        value = clamp(snap(v));
        invalidate();
    }

    private float snap(float v) {
        return min + Math.round((v - min) / step) * step;
    }

    private float clamp(float v) { return Math.max(min, Math.min(max, v)); }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(View.MeasureSpec.getSize(w), Math.round(36 * dp));
    }

    private static final int PINK = 0xFFFF8FD1;
    private LinearGradient grad;
    private int gradW = -1;

    private static int mix(int a, int b, float f) {
        int ar = a >> 16 & 255, ag = a >> 8 & 255, ab = a & 255, br = b >> 16 & 255, bg = b >> 8 & 255, bb = b & 255;
        return 0xFF000000 | Math.round(ar + (br - ar) * f) << 16 | Math.round(ag + (bg - ag) * f) << 8 | Math.round(ab + (bb - ab) * f);
    }

    // r58: rounded pill track, peach-to-pink fill, round thumb with a coloured centre
    @Override
    protected void onDraw(Canvas c) {
        float left = 11f * dp, right = getWidth() - 11f * dp;
        float cy = getHeight() / 2f;
        float frac = max > min ? (value - min) / (max - min) : 0f;
        float tx = left + (right - left) * frac;
        float th = 16f * dp, tl = 2f * dp, tr2 = getWidth() - 2f * dp;

        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF2A303B);
        r.set(tl, cy - th / 2f, tr2, cy + th / 2f);
        c.drawRoundRect(r, th / 2f, th / 2f, p);

        if (grad == null || gradW != getWidth()) {
            grad = new LinearGradient(tl, 0, tr2, 0, accent, PINK, Shader.TileMode.CLAMP);
            gradW = getWidth();
        }
        p.setShader(grad);
        r.set(tl, cy - th / 2f, tx, cy + th / 2f);
        float rad = Math.min(th / 2f, (tx - tl) / 2f);
        c.drawRoundRect(r, rad, rad, p);
        p.setShader(null);

        float rr = (held ? 11f : 9f) * dp;
        p.setColor(0x55000000);
        c.drawCircle(tx, cy + dp, rr, p);
        p.setColor(0xFFFFFFFF);
        c.drawCircle(tx, cy, rr, p);
        p.setColor(mix(accent, PINK, frac));
        c.drawCircle(tx, cy, rr - 3.5f * dp, p);
    }

    // r52: a touch no longer grabs the page straight away. It only becomes a slider drag once the finger
    // moves sideways (past the touch slop); if it moves up or down first, the ScrollView takes over and
    // the slider value is left alone. A plain tap still jumps to the tapped spot, and touching right on the
    // thumb grabs it at once.
    private float downX, downY;
    private boolean dragging;

    private boolean onThumb(float x) {
        float left = 11f * dp, right = getWidth() - 11f * dp;
        float frac = max > min ? (value - min) / (max - min) : 0f;
        return Math.abs(x - (left + frac * (right - left))) < 30f * dp;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                dragging = false;
                if (onThumb(downX)) {
                    dragging = true;
                    held = true;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging) {
                    float slop = android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
                    float dx = Math.abs(e.getX() - downX), dy = Math.abs(e.getY() - downY);
                    if (dx > slop && dx > dy) {
                        dragging = true;
                        held = true;
                        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    } else {
                        return true;
                    }
                }
                update(e.getX());
                return true;
            case MotionEvent.ACTION_UP:
                if (!dragging) update(e.getX());
                held = false;
                dragging = false;
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                held = false;
                dragging = false;
                invalidate();
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    private void update(float x) {
        float left = 11f * dp, right = getWidth() - 11f * dp;
        float frac = Math.max(0f, Math.min(1f, (x - left) / (right - left)));
        float v = clamp(snap(min + frac * (max - min)));
        if (v != value) {
            value = v;
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            if (listener != null) listener.onChange(v, true);
        }
        invalidate();
    }
}
