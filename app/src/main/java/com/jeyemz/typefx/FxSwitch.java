package com.jeyemz.typefx;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.OvershootInterpolator;

/** Pill toggle: tap it, or drag the knob and let go. */
final class FxSwitch extends View {

    interface OnChange { void onChange(boolean checked); }

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final float dp;
    private final int onColor;
    private final int offColor = 0xFF3A4150;
    private final int slop;

    private boolean checked;
    private float progress;           // 0 = off, 1 = on (may overshoot a little while animating)
    private ValueAnimator anim;
    private OnChange cb;

    private float downX;
    private boolean dragging;

    FxSwitch(Context c, int accent) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        onColor = accent;
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        setClickable(true);
    }

    void setOnChange(OnChange cb) { this.cb = cb; }

    boolean isChecked() { return checked; }

    void setChecked(boolean v, boolean animate) {
        checked = v;
        animateTo(v ? 1f : 0f, animate);
    }

    private void animateTo(float target, boolean animate) {
        if (anim != null) anim.cancel();
        if (!animate) {
            progress = target;
            invalidate();
            return;
        }
        anim = ValueAnimator.ofFloat(progress, target);
        anim.setDuration(220);
        anim.setInterpolator(new OvershootInterpolator(1.3f));
        anim.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            invalidate();
        });
        anim.start();
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(Math.round(56 * dp), Math.round(34 * dp));
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float t = Math.max(0f, Math.min(1f, progress));

        p.setStyle(Paint.Style.FILL);
        p.setColor(blend(offColor, onColor, t));
        r.set(0, 0, w, h);
        c.drawRoundRect(r, h / 2f, h / 2f, p);

        float pad = h / 2f;
        float radius = (9f + 3.5f * t) * dp;
        float cx = pad + (w - 2f * pad) * progress;
        float cy = h / 2f;
        p.setColor(0x33000000);
        c.drawCircle(cx, cy + dp, radius, p);
        p.setColor(0xFFFFFFFF);
        c.drawCircle(cx, cy, radius, p);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float w = getWidth(), h = getHeight();
        float pad = h / 2f;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                dragging = false;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging && Math.abs(e.getX() - downX) > slop) {
                    dragging = true;
                    if (anim != null) anim.cancel();
                }
                if (dragging) {
                    progress = Math.max(0f, Math.min(1f, (e.getX() - pad) / (w - 2f * pad)));
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
                boolean next = dragging ? progress > 0.5f : !checked;
                dragging = false;
                commit(next);
                return true;
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                animateTo(checked ? 1f : 0f, true);
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    private void commit(boolean next) {
        boolean changed = next != checked;
        checked = next;
        animateTo(next ? 1f : 0f, true);
        if (changed) {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            if (cb != null) cb.onChange(next);
        }
    }

    static int blend(int a, int b, float t) {
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        return 0xFF000000
                | (Math.round(ar + (br - ar) * t) << 16)
                | (Math.round(ag + (bg - ag) * t) << 8)
                | Math.round(ab + (bb - ab) * t);
    }
}
