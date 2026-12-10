package com.jeyemz.typefx;

import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Build;

/** Draws one deletion particle in the chosen shape and color. */
final class FxShapes {

    static void draw(Canvas c, Paint p, float x, float y, float r, float vx, float vy, Object seed) {
        int alpha = p.getAlpha();
        if (Config.PARTICLE_COLOR == 1) {
            int accent = Build.VERSION.SDK_INT >= 31
                    ? Resources.getSystem().getColor(android.R.color.system_accent1_200, null)
                    : 0xFFB3C7F0;
            p.setColor(accent);
            p.setAlpha(alpha);
        } else if (Config.PARTICLE_COLOR == 2) {
            float hue = (System.identityHashCode(seed) & 0x7fffffff) % 360;
            p.setColor(Color.HSVToColor(alpha, new float[]{hue, 0.7f, 1f}));
        }
        if (Config.PARTICLE_SHAPE == 1) {
            c.drawRect(x - r, y - r, x + r, y + r, p);
        } else if (Config.PARTICLE_SHAPE == 2) {
            // spark: a short streak along the direction of travel
            float len = (float) Math.hypot(vx, vy);
            float k = len > 0 ? r * 3f / len : 0;
            p.setStrokeWidth(r * 0.8f);
            p.setStrokeCap(Paint.Cap.ROUND);
            c.drawLine(x, y, x - vx * k, y - vy * k, p);
        } else {
            c.drawCircle(x, y, r, p);
        }
    }
}
