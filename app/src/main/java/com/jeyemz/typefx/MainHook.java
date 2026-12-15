package com.jeyemz.typefx;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;
import android.text.Layout;
import android.view.View;
import android.view.inputmethod.CursorAnchorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.TextView;


import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/** Modern Xposed API entry point (listed in META-INF/xposed/java_init.list). */
public class MainHook extends XposedModule {

    /** >0 while a TextView.onDraw is running (those are handled by TextFx, not ComposeFx). */
    static int tvDepth = 0;
    static long tvEnter = 0;

    private boolean hooked;

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        Xp.mod = this;
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (hooked) return;           // hook once per process
        hooked = true;
        Xp.mod = this;
        Config.init();
        if (Config.DEBUG_LOG) Xp.log("loaded in " + param.getPackageName());
        hookTextView();
        hookIme();
        if (Config.COMPOSE_FX) hookLayout();
    }

    // ------------------------------------------------------ normal text fields

    private void hookTextView() {
        try {
            Method m = TextView.class.getDeclaredMethod("onDraw", Canvas.class);
            hook(m).intercept(chain -> {
                Object self = chain.getThisObject();
                Canvas canvas = (Canvas) chain.getArg(0);
                boolean saved = false;
                boolean editor = false;
                try {
                    tvDepth++;
                    tvEnter = SystemClock.uptimeMillis();
                    editor = TextFx.isEditor(self);
                    logView(self, editor);
                    if (editor) saved = TextFx.before((TextView) self, canvas);
                } catch (Throwable t) {
                    Xp.log("before: " + t);
                }
                try {
                    return chain.proceed();
                } finally {
                    try {
                        if (tvDepth > 0) tvDepth--;
                        if (editor) TextFx.after((TextView) self, canvas, saved);
                    } catch (Throwable t) {
                        Xp.log("after: " + t);
                    }
                }
            });
        } catch (Throwable t) {
            Xp.log("hook failed in TextView.onDraw: " + t);
        }
    }

    private static final java.util.HashSet<String> SEEN_VIEWS = new java.util.HashSet<>();

    /** Debug: which EditText classes actually reach our onDraw hook. */
    private static void logView(Object self, boolean editor) {
        if (!Config.DEBUG_LOG) return;
        String n = self.getClass().getName();
        if (!editor && !n.contains("EditText")) return;
        synchronized (SEEN_VIEWS) {
            if (SEEN_VIEWS.size() > 20 || !SEEN_VIEWS.add(n)) return;
        }
        Xp.log("onDraw seen: " + n + " editor=" + editor);
    }

    // ------------------------------------------- Compose / custom Layout drawing

    private final XposedInterface.Hooker layoutHooker = chain -> {
        Object self = chain.getThisObject();
        boolean outer = false;
        boolean saved = false;
        Canvas canvas = null;
        try {
            if (tvDepth > 0 && SystemClock.uptimeMillis() - tvEnter > 250) tvDepth = 0; // stale
            if (!chain.getArgs().isEmpty() && chain.getArg(0) instanceof Canvas) {
                if (tvDepth > 0) TextFx.noteLayoutDraw((Layout) self, (Canvas) chain.getArg(0));
            }
            if (tvDepth == 0 && ComposeFx.depth == 0 && !chain.getArgs().isEmpty()
                    && chain.getArg(0) instanceof Canvas) {
                canvas = (Canvas) chain.getArg(0);
                ComposeFx.depth = 1;
                outer = true;
                saved = ComposeFx.prepare((Layout) self, canvas);
            }
        } catch (Throwable t) {
            Xp.log("[compose] before: " + t);
        }
        try {
            return chain.proceed();
        } finally {
            if (outer) {
                try {
                    ComposeFx.depth = 0;
                    ComposeFx.finish((Layout) self, canvas, saved);
                } catch (Throwable t) {
                    ComposeFx.depth = 0;
                    Xp.log("[compose] after: " + t);
                }
            }
        }
    };

    /** Layout.drawText(Canvas): what the editor really uses to draw text; tells TextFx where. */
    private final XposedInterface.Hooker textHooker = chain -> {
        try {
            if (!chain.getArgs().isEmpty() && chain.getArg(0) instanceof Canvas) {
                if (tvDepth > 0) TextFx.noteLayoutDraw((Layout) chain.getThisObject(), (Canvas) chain.getArg(0));
            }
        } catch (Throwable t) {
            Xp.log("[text] " + t);
        }
        return chain.proceed();
    };

    private void hookLayout() {
        try {
            hook(Layout.class.getDeclaredMethod("drawText", Canvas.class)).intercept(textHooker);
        } catch (Throwable t) {
            Xp.log("hook failed Layout.drawText(Canvas): " + t);
        }
        try {
            hook(Layout.class.getDeclaredMethod("draw", Canvas.class)).intercept(layoutHooker);
        } catch (Throwable t) {
            Xp.log("hook failed Layout.draw(Canvas): " + t);
        }
        try {
            hook(Layout.class.getDeclaredMethod("draw", Canvas.class, Path.class, Paint.class, int.class))
                    .intercept(layoutHooker);
        } catch (Throwable t) {
            Xp.log("hook failed Layout.draw(4): " + t);
        }
    }

    // ------------------------------------------------------------ IME tracking

    private static final java.util.HashSet<String> SEEN_IME = new java.util.HashSet<>();

    private final XposedInterface.Hooker imeHooker = chain -> {
        try {
            if (!chain.getArgs().isEmpty() && chain.getArg(0) instanceof View) {
                Object v = chain.getArg(0);
                ComposeFx.onIme(v);
                if (Config.DEBUG_LOG) logIme(v);
            }
        } catch (Throwable t) {
            Xp.log("ime: " + t);
        }
        return chain.proceed();
    };

    private final XposedInterface.Hooker selHooker = chain -> {
        try {
            if (chain.getArgs().size() >= 3 && chain.getArg(0) instanceof View) {
                Object v = chain.getArg(0);
                ComposeFx.onIme(v);
                ComposeFx.onSelection((Integer) chain.getArg(2));
                if (Config.DEBUG_LOG) logIme(v);
            }
        } catch (Throwable t) {
            Xp.log("sel: " + t);
        }
        return chain.proceed();
    };

    private static void logIme(Object v) {
        StringBuilder sb = new StringBuilder();
        Class<?> c = v.getClass();
        for (int i = 0; c != null && i < 7; i++, c = c.getSuperclass()) {
            if (i > 0) sb.append(" > ");
            sb.append(c.getName());
            if (c == View.class) break;
        }
        String chain = sb.toString();
        synchronized (SEEN_IME) {
            if (!SEEN_IME.add(chain)) return;
        }
        Xp.log("IME typing into " + chain + " | TextView=" + (v instanceof TextView)
                + " editor=" + TextFx.isEditor(v));
    }

    private static int cursorLogs;

    /** Debug: does the keyboard get told where the caret is on screen? (would give us exact coordinates) */
    private final XposedInterface.Hooker cursorHooker = chain -> {
        try {
            if (chain.getArgs().size() >= 2 && chain.getArg(1) instanceof CursorAnchorInfo) {
                ComposeFx.onAnchor((CursorAnchorInfo) chain.getArg(1));
            }
        } catch (Throwable ignored) { }
        try {
            if (Config.DEBUG_LOG && cursorLogs < 6 && chain.getArgs().size() >= 2
                    && chain.getArg(1) instanceof CursorAnchorInfo) {
                cursorLogs++;
                CursorAnchorInfo ci = (CursorAnchorInfo) chain.getArg(1);
                float[] mv = new float[9];
                ci.getMatrix().getValues(mv);
                Xp.log("TypeFx[probe]: cursorAnchor x=" + ci.getInsertionMarkerHorizontal()
                        + " top=" + ci.getInsertionMarkerTop() + " base=" + ci.getInsertionMarkerBaseline()
                        + " bottom=" + ci.getInsertionMarkerBottom() + " matrixTx=" + mv[2] + " matrixTy=" + mv[5]);
            }
        } catch (Throwable ignored) { }
        return chain.proceed();
    };

    private void hookIme() {
        try {
            hook(InputMethodManager.class.getDeclaredMethod("updateCursorAnchorInfo",
                    View.class, CursorAnchorInfo.class)).intercept(cursorHooker);
        } catch (Throwable t) {
            Xp.log("ime hook failed (updateCursorAnchorInfo): " + t);
        }
        try {
            hook(InputMethodManager.class.getDeclaredMethod("updateSelection",
                    View.class, int.class, int.class, int.class, int.class)).intercept(selHooker);
        } catch (Throwable t) {
            Xp.log("ime hook failed (updateSelection): " + t);
        }
        try {
            hook(InputMethodManager.class.getDeclaredMethod("restartInput", View.class)).intercept(imeHooker);
        } catch (Throwable t) {
            Xp.log("ime hook failed (restartInput): " + t);
        }
        try {
            hook(InputMethodManager.class.getDeclaredMethod("showSoftInput", View.class, int.class))
                    .intercept(imeHooker);
        } catch (Throwable t) {
            Xp.log("ime hook failed (showSoftInput): " + t);
        }
    }
}
