package com.jeyemz.typefx;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.util.Map;

import io.github.libxposed.service.XposedService;

/**
 * Settings storage. A local copy keeps the screen working; every change is also mirrored to
 * LSPosed's remote preferences, which is what hooked apps read.
 */
final class Store {
    private Store() {}

    private static volatile XposedService service;
    private static SharedPreferences local;
    private static Runnable listener;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    static void init(Context c) {
        if (local == null) local = c.getApplicationContext().getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE);
    }

    static boolean connected() { return service != null; }

    /** Called when the connection state changes (on the main thread). */
    static void setListener(Runnable r) { listener = r; }

    static void onService(XposedService s) {
        service = s;
        if (s != null) pushAll();
        MAIN.post(() -> { if (listener != null) listener.run(); });
    }

    /** The LSPosed connection, or null when not connected. */
    static XposedService service() { return service; }

    /** Packages ticked for TypeFx in LSPosed (empty when not connected). */
    static java.util.List<String> scope() {
        XposedService s = service;
        if (s == null) return java.util.Collections.emptyList();
        try {
            java.util.List<String> l = s.getScope();
            return l != null ? l : java.util.Collections.<String>emptyList();
        } catch (Throwable t) {
            return java.util.Collections.emptyList();
        }
    }

    private static SharedPreferences remote() {
        XposedService s = service;
        if (s == null) return null;
        try { return s.getRemotePreferences(Config.PREFS); } catch (Throwable t) { return null; }
    }

    /** Copies everything saved locally to LSPosed. */
    @SuppressWarnings("unchecked")
    static void pushAll() {
        SharedPreferences r = remote();
        if (r == null || local == null) return;
        try {
            SharedPreferences.Editor e = r.edit();
            for (Map.Entry<String, ?> en : local.getAll().entrySet()) {
                Object v = en.getValue();
                if (v instanceof Boolean) e.putBoolean(en.getKey(), (Boolean) v);
                else if (v instanceof Integer) e.putInt(en.getKey(), (Integer) v);
                else if (v instanceof Float) e.putFloat(en.getKey(), (Float) v);
            }
            e.apply();
        } catch (Throwable ignored) { }
    }

    static boolean getBoolean(String k, boolean d) { return local.getBoolean(k, d); }
    static int getInt(String k, int d) { return local.getInt(k, d); }
    static float getFloat(String k, float d) { return local.getFloat(k, d); }

    static void putBoolean(String k, boolean v) {
        local.edit().putBoolean(k, v).apply();
        Config.applyFrom(local);
        SharedPreferences r = remote();
        if (r != null) try { r.edit().putBoolean(k, v).apply(); } catch (Throwable ignored) { }
    }

    static void putInt(String k, int v) {
        local.edit().putInt(k, v).apply();
        Config.applyFrom(local);
        SharedPreferences r = remote();
        if (r != null) try { r.edit().putInt(k, v).apply(); } catch (Throwable ignored) { }
    }

    static void putFloat(String k, float v) {
        local.edit().putFloat(k, v).apply();
        Config.applyFrom(local);
        SharedPreferences r = remote();
        if (r != null) try { r.edit().putFloat(k, v).apply(); } catch (Throwable ignored) { }
    }

    static void clear() {
        local.edit().clear().apply();
        Config.applyFrom(local);
        SharedPreferences r = remote();
        if (r != null) try { r.edit().clear().apply(); } catch (Throwable ignored) { }
    }
}
