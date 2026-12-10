package com.jeyemz.typefx;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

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
    private float downX, downY;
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
        setMeasuredDimension(View.MeasureSpec.getSize(w), Math.round(44 * dp));
    }

    @Override
    protected void onDraw(Canvas c) {
        float left = 14f * dp, right = getWidth() - 14f * dp;
        float cy = getHeight() / 2f;
        float frac = (value - min) / (max - min);
        float tx = left + (right - left) * frac;
        float th = 6f * dp;

        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF2A303B);
        r.set(left, cy - th / 2f, right, cy + th / 2f);
        c.drawRoundRect(r, th / 2f, th / 2f, p);

        p.setColor(accent);
        r.set(left, cy - th / 2f, tx, cy + th / 2f);
        c.drawRoundRect(r, th / 2f, th / 2f, p);

        float tr = (held ? 13f : 10f) * dp;
        p.setColor(0x44000000);
        c.drawCircle(tx, cy + dp, tr, p);
        p.setColor(0xFFFFFFFF);
        c.drawCircle(tx, cy, tr, p);
        p.setColor(accent);
        c.drawCircle(tx, cy, tr - 4f * dp, p);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                held = false;
                return true;
            case MotionEvent.ACTION_MOVE: {
                float mx = Math.abs(e.getX() - downX), my = Math.abs(e.getY() - downY);
                if (!held && mx > ViewConfiguration.get(getContext()).getScaledTouchSlop() && mx > my) {
                    held = true;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                }
                if (held) update(e.getX());
                return true;
            }
            case MotionEvent.ACTION_UP: {
                int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
                if (held || (Math.abs(e.getX() - downX) <= slop && Math.abs(e.getY() - downY) <= slop))
                    update(e.getX());
                held = false;
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                held = false;
                invalidate();
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    private void update(float x) {
        float left = 14f * dp, right = getWidth() - 14f * dp;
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
