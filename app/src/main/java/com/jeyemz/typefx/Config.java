package com.jeyemz.typefx;

import android.content.SharedPreferences;

/**
 * Live settings. Defaults are below; the TypeFx app (settings screen) writes overrides to
 * shared preferences and hooked apps re-read them every few seconds.
 */
final class Config {
    private Config() {}

    static final String MODULE_PKG = "com.jeyemz.typefx";
    static final String PREFS = "typefx_prefs";

    /** Writes TypeFx lines to the LSPosed log (Logs > Modules). Turn off when done. */
    static final boolean DEBUG_LOG = false;

    /** EXPERIMENTAL: deletion particles for Jetpack Compose / custom-drawn text. */
    static final boolean COMPOSE_FX = true;
    /** Typing animation in Compose text. Off: Compose doesn't redraw per frame, so it can't animate properly. */
    static final boolean COMPOSE_TYPING_ANIM = true;
    /** Compose typing animation drawn in a window overlay (60 fps) instead of inside Compose's text. */
    static final boolean COMPOSE_OVERLAY = true;

    /** Package of the app this process belongs to (null inside the settings app). */
    static volatile String pkg;
    /** Per-app switches from the Per-app screen: TypeFx fully off here / only the Compose overlay off here. */
    static volatile boolean APP_OFF, APP_COMPOSE_OFF;

    static volatile boolean TYPING_ANIM = true;
    static volatile boolean DELETE_PARTICLES = true;
    static volatile boolean SMOOTH_CARET = true;

    static volatile int TYPE_DURATION_MS = 280;
    static volatile float TYPE_START_SCALE = 0.45f;
    static volatile float TYPE_DROP_DP = 9f;
    static volatile float TYPE_START_ALPHA = 0.3f;
    static volatile float TYPE_ALPHA_SPEED = 1.1f;
    static volatile float TYPE_OVERSHOOT = 1.2f;

    static volatile int TRAIL_GHOSTS = 3;
    static volatile float TRAIL_ALPHA = 0.35f;
    static volatile float TRAIL_STEP = 0.07f;

    static volatile int PARTICLES_PER_CHAR = 7;
    static volatile float PARTICLE_SPEED_DP = 45f;
    static volatile int PARTICLE_SHAPE = 0, PARTICLE_COLOR = 0;
    static final int PARTICLE_LIFE_MIN_MS = 220;
    static final int PARTICLE_LIFE_MAX_MS = 380;
    static final float PARTICLE_GRAVITY_DP = 90f;
    static final float PARTICLE_SIZE_MIN_DP = 0.8f;
    static final float PARTICLE_SIZE_MAX_DP = 1.7f;

    /** Ignore changes bigger than this (paste, setText, autofill). */
    static final int MAX_BATCH = 3;

    /** A deleted block spreads at most this many particle spots / particles over the lines you can SEE, so it never lags. */
    static final int BLOCK_SITES = 240;
    static final int BLOCK_PARTICLES = 480;

    // ---------------------------------------------------------------- loading

    private static SharedPreferences rp;

    /** Call once per hooked process, after the module is loaded. */
    static void init() {
        try {
            rp = Xp.mod.getRemotePreferences(PREFS);
            rp.registerOnSharedPreferenceChangeListener((p, key) -> apply());
            apply();
        } catch (Throwable t) {
            rp = null;
            Xp.log("remote prefs unavailable, using defaults: " + t);
        }
    }

    private static long lastCheck;

    /** Cheap safety net: re-reads the remote values about once a second. */
    static void maybeReload() {
        if (rp == null) return;
        long now = android.os.SystemClock.uptimeMillis();
        if (now - lastCheck < 1000) return;
        lastCheck = now;
        apply();
    }

    private static void apply() {
        applyFrom(rp);
    }

    /** Also used by the settings screen so its own live preview reacts immediately. */
    static void applyFrom(SharedPreferences p) {
        if (p == null) return;
        String pk = pkg;
        if (pk != null) {
            APP_OFF = p.getBoolean("app_off." + pk, false);
            APP_COMPOSE_OFF = p.getBoolean("app_compose_off." + pk, false);
        }
        boolean on = p.getBoolean("enabled", true) && !APP_OFF;
        TYPING_ANIM = on && p.getBoolean("typing_anim", true);
        DELETE_PARTICLES = on && p.getBoolean("delete_particles", true);
        SMOOTH_CARET = on && p.getBoolean("smooth_caret", true);
        TYPE_DURATION_MS = p.getInt("type_duration", 280);
        // r50: one dial that makes every effect stronger or calmer together. 100% leaves every value exactly as set.
        float k = p.getFloat("effect_strength", 1f);
        if (k < 0.5f) k = 0.5f; else if (k > 1.5f) k = 1.5f;
        if (Math.abs(k - 1f) < 0.001f) k = 1f;
        TYPE_START_SCALE = p.getFloat("type_start_scale", 0.45f);
        if (k != 1f) TYPE_START_SCALE = Math.max(0.1f, Math.min(1f, 1f - (1f - TYPE_START_SCALE) * k));
        TYPE_DROP_DP = p.getFloat("type_drop_dp", 9f) * k;
        TYPE_START_ALPHA = p.getFloat("type_start_alpha", 0.3f);
        TYPE_ALPHA_SPEED = p.getFloat("type_alpha_speed", 1.1f);
        TYPE_OVERSHOOT = p.getFloat("type_overshoot", 1.2f) * k;
        TRAIL_GHOSTS = p.getBoolean("trail_on", true) ? p.getInt("trail_ghosts", 3) : 0;
        TRAIL_ALPHA = Math.max(0f, Math.min(1f, p.getFloat("trail_alpha", 0.35f) * k));
        PARTICLES_PER_CHAR = k == 1f ? p.getInt("particles_per_char", 7) : Math.round(p.getInt("particles_per_char", 7) * k);
        PARTICLE_SPEED_DP = p.getFloat("particle_speed", 45f);
        PARTICLE_SHAPE = p.getInt("particle_shape", 0);
        PARTICLE_COLOR = p.getInt("particle_color", 0);
    }
}
