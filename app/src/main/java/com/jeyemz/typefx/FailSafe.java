package com.jeyemz.typefx;

import android.os.SystemClock;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Safety net inside every hooked app. If the hooks keep throwing errors, TypeFx switches itself
 * off in that app until it restarts, so a bug can never make an app unusable. It also keeps a few
 * counters and writes them to a small file in the app's cache, which the Diagnostics screen reads.
 */
final class FailSafe {
    private FailSafe() {}

    static final String DIAG_FILE = "typefx_diag.txt";

    /** This many errors inside WINDOW_MS turns TypeFx off for the rest of the process. */
    private static final int MAX_ERRORS = 120;
    private static final long WINDOW_MS = 5000;

    static volatile boolean off;

    static final AtomicInteger editorDraws = new AtomicInteger();
    static final AtomicInteger composeDraws = new AtomicInteger();
    static final AtomicInteger imeEvents = new AtomicInteger();

    private static final ArrayList<String> hooks = new ArrayList<>();
    private static String pkg = "?";
    private static String offReason = "";
    private static String lastError = "";
    private static int errors;
    private static long windowStart;
    private static int windowCount;
    private static long lastWrite;
    private static int lastSum = -1;
    private static ExecutorService io;

    static synchronized void init(String packageName) {
        if (packageName != null) pkg = packageName;
    }

    static synchronized void hookResult(String name, boolean ok, Throwable t) {
        hooks.add(name + ": " + (ok ? "ok" : "FAILED " + t));
    }

    /** Logs an error (only the first few, to keep the log readable) and counts it. */
    static void report(String where, Throwable t) {
        boolean tripped = false;
        synchronized (FailSafe.class) {
            errors++;
            lastError = where + ": " + t;
            if (errors <= 5) Xp.log(lastError);
            long now = SystemClock.uptimeMillis();
            if (now - windowStart > WINDOW_MS) {
                windowStart = now;
                windowCount = 0;
            }
            windowCount++;
            if (windowCount >= MAX_ERRORS && !off) {
                off = true;
                offReason = "too many errors, last: " + lastError;
                tripped = true;
            }
        }
        if (tripped) {
            Xp.log("too many errors, TypeFx is off in " + pkg + " until it restarts");
            write(true);
        }
    }

    /** Cheap; call from draw hooks. Writes the diagnostics file at most every 10 s, and only if something changed. */
    static void tick() {
        long now = SystemClock.uptimeMillis();
        if (now - lastWrite < 10000) return;
        int sum = editorDraws.get() + composeDraws.get() + imeEvents.get() + errors;
        if (sum == lastSum) return;
        lastWrite = now;
        lastSum = sum;
        write(false);
    }

    private static void write(final boolean force) {
        try {
            if (io == null) io = Executors.newSingleThreadExecutor();
            io.execute(() -> {
                try {
                    Object app = Class.forName("android.app.ActivityThread")
                            .getMethod("currentApplication").invoke(null);
                    if (app == null) {
                        if (Config.DEBUG_LOG) Xp.log("diag write skipped in " + pkg + ": no application object yet");
                        lastSum = -1;          // try again on the next draw instead of waiting for a counter to change
                        return;
                    }
                    File dir = ((android.content.Context) app).getCacheDir();
                    try (FileOutputStream out = new FileOutputStream(new File(dir, DIAG_FILE))) {
                        out.write(snapshot().getBytes("UTF-8"));
                    }
                } catch (Throwable t) {
                    if (Config.DEBUG_LOG) Xp.log("diag write failed in " + pkg + ": " + t);
                    lastSum = -1;
                }
            });
        } catch (Throwable ignored) { }
    }

    private static synchronized String snapshot() {
        StringBuilder sb = new StringBuilder();
        sb.append("package: ").append(pkg).append('\n');
        sb.append("failsafe: ").append(off ? "OFF (" + offReason + ")" : "ok").append('\n');
        sb.append("switches: app_off=").append(Config.APP_OFF)
                .append(" compose_off=").append(Config.APP_COMPOSE_OFF).append('\n');
        for (String h : hooks) sb.append("hook ").append(h).append('\n');
        sb.append("normal text fields drawn: ").append(editorDraws.get()).append('\n');
        sb.append("compose/custom text drawn: ").append(composeDraws.get()).append('\n');
        sb.append("keyboard events: ").append(imeEvents.get()).append('\n');
        sb.append("errors: ").append(errors);
        if (errors > 0) sb.append(" (last: ").append(lastError).append(')');
        sb.append('\n');
        return sb.toString();
    }
}
