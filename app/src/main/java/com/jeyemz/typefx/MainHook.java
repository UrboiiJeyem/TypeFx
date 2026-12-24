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

    // ------------------------------------------------------------ hook lookup

    private static boolean usedFallback;
    private static final java.util.HashSet<Method> ATTACHED = new java.util.HashSet<>();

    /**
     * Finds a method by name and leading parameter types. If the exact signature is gone (a newer
     * Android or a ROM changed it), falls back to the closest overload that starts with the same
     * parameters, and then to the parent classes, so one changed method does not lose the hook.
     */
    private static Method find(Class<?> c, String name, Class<?>... params) throws NoSuchMethodException {
        usedFallback = false;
        try {
            return c.getDeclaredMethod(name, params);
        } catch (NoSuchMethodException ignored) {
        }
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            Method best = null;
            for (Method m : k.getDeclaredMethods()) {
                if (!m.getName().equals(name)) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length < params.length) continue;
                boolean ok = true;
                for (int i = 0; i < params.length && ok; i++) ok = p[i] == params[i];
                if (!ok) continue;
                if (best == null || p.length < best.getParameterTypes().length) best = m;
            }
            if (best != null) {
                usedFallback = true;
                return best;
            }
        }
        throw new NoSuchMethodException(c.getName() + "." + name);
    }

    private static String alt() {
        boolean f = usedFallback;
        usedFallback = false;
        return f ? " (alt signature)" : "";
    }

    /** Hooks a method once, even if two lookups ended up on the same one. */
    private void attach(Method m, XposedInterface.Hooker h) {
        synchronized (ATTACHED) {
            if (!ATTACHED.add(m)) return;
        }
        hook(m).intercept(h);
    }

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        Xp.mod = this;
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (hooked) return;           // hook once per process
        hooked = true;
        Xp.mod = this;
        Config.pkg = param.getPackageName();
        FailSafe.init(Config.pkg);
        Config.init();
        if (Config.DEBUG_LOG) Xp.log("loaded in " + param.getPackageName());
        hookTextView();
        hookIme();
        if (Config.COMPOSE_FX) { hookLayout(); hookTouch(); }
    }

    // ------------------------------------------------------ normal text fields

    private void hookTextView() {
        try {
            Method m = find(TextView.class, "onDraw", Canvas.class);
            hook(m).intercept(chain -> {
                if (FailSafe.off || Config.APP_OFF) return chain.proceed();
                FailSafe.tick();
                Object self = chain.getThisObject();
                Canvas canvas = (Canvas) chain.getArg(0);
                boolean saved = false;
                boolean editor = false;
                try {
                    tvDepth++;
                    tvEnter = SystemClock.uptimeMillis();
                    editor = TextFx.isEditor(self);
                    if (editor) FailSafe.editorDraws.incrementAndGet();
                    logView(self, editor);
                    if (editor) saved = TextFx.before((TextView) self, canvas);
                } catch (Throwable t) {
                    FailSafe.report("before", t);
                }
                try {
                    return chain.proceed();
                } finally {
                    try {
                        if (tvDepth > 0) tvDepth--;
                        if (editor) TextFx.after((TextView) self, canvas, saved);
                    } catch (Throwable t) {
                        FailSafe.report("after", t);
                    }
                }
            });
            FailSafe.hookResult("TextView.onDraw" + alt(), true, null);
        } catch (Throwable t) {
            Xp.log("hook failed in TextView.onDraw: " + t);
            FailSafe.hookResult("TextView.onDraw", false, t);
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
        if (FailSafe.off || Config.APP_OFF) return chain.proceed();
        FailSafe.tick();
        // Nothing typed lately and no effect running: this draw is just some text on screen, skip all work.
        if (tvDepth == 0 && ComposeFx.idle()) return chain.proceed();
        Object self = chain.getThisObject();
        boolean outer = false;
        boolean saved = false;
        Canvas canvas = null;
        try {
            if (tvDepth > 0 && SystemClock.uptimeMillis() - tvEnter > 250) tvDepth = 0; // stale
            if (!chain.getArgs().isEmpty() && chain.getArg(0) instanceof Canvas) {
                if (tvDepth > 0) TextFx.noteLayoutDraw((Layout) self, (Canvas) chain.getArg(0));
            }
            if (tvDepth == 0 && ComposeFx.depth == 0 && !Config.APP_COMPOSE_OFF && !chain.getArgs().isEmpty()
                    && chain.getArg(0) instanceof Canvas) {
                canvas = (Canvas) chain.getArg(0);
                ComposeFx.depth = 1;
                outer = true;
                saved = ComposeFx.prepare((Layout) self, canvas);
                FailSafe.composeDraws.incrementAndGet();
            }
        } catch (Throwable t) {
            FailSafe.report("[compose] before", t);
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
                    FailSafe.report("[compose] after", t);
                }
            }
        }
    };

    /** Layout.drawText(Canvas): what the editor really uses to draw text; tells TextFx where. */
    private final XposedInterface.Hooker textHooker = chain -> {
        if (FailSafe.off || Config.APP_OFF) return chain.proceed();
        try {
            if (!chain.getArgs().isEmpty() && chain.getArg(0) instanceof Canvas) {
                if (tvDepth > 0) TextFx.noteLayoutDraw((Layout) chain.getThisObject(), (Canvas) chain.getArg(0));
            }
        } catch (Throwable t) {
            FailSafe.report("[text]", t);
        }
        return chain.proceed();
    };

    private void hookLayout() {
        try {
            attach(find(Layout.class, "drawText", Canvas.class), textHooker);
            FailSafe.hookResult("Layout.drawText(Canvas)" + alt(), true, null);
        } catch (Throwable t) {
            Xp.log("hook failed Layout.drawText(Canvas): " + t);
            FailSafe.hookResult("Layout.drawText(Canvas)", false, t);
        }
        try {
            attach(find(Layout.class, "draw", Canvas.class), layoutHooker);
            FailSafe.hookResult("Layout.draw(Canvas)" + alt(), true, null);
        } catch (Throwable t) {
            Xp.log("hook failed Layout.draw(Canvas): " + t);
            FailSafe.hookResult("Layout.draw(Canvas)", false, t);
        }
        try {
            attach(find(Layout.class, "draw", Canvas.class, Path.class, Paint.class, int.class), layoutHooker);
            FailSafe.hookResult("Layout.draw(4 args)" + alt(), true, null);
        } catch (Throwable t) {
            Xp.log("hook failed Layout.draw(4): " + t);
            FailSafe.hookResult("Layout.draw(4 args)", false, t);
        }
    }

    // ------------------------------------------------------------ IME tracking

    private static final java.util.HashSet<String> SEEN_IME = new java.util.HashSet<>();

    private final XposedInterface.Hooker imeHooker = chain -> {
        if (FailSafe.off || Config.APP_OFF || Config.APP_COMPOSE_OFF) return chain.proceed();
        try {
            if (!chain.getArgs().isEmpty() && chain.getArg(0) instanceof View) {
                Object v = chain.getArg(0);
                FailSafe.imeEvents.incrementAndGet();
                ComposeFx.onIme(v);
                if (Config.DEBUG_LOG) logIme(v);
            }
        } catch (Throwable t) {
            FailSafe.report("ime", t);
        }
        return chain.proceed();
    };

    private final XposedInterface.Hooker selHooker = chain -> {
        if (FailSafe.off || Config.APP_OFF || Config.APP_COMPOSE_OFF) return chain.proceed();
        try {
            if (chain.getArgs().size() >= 3 && chain.getArg(0) instanceof View) {
                Object v = chain.getArg(0);
                ComposeFx.onIme(v);
                ComposeFx.onSelection((Integer) chain.getArg(1), (Integer) chain.getArg(2));
                if (Config.DEBUG_LOG) logIme(v);
            }
        } catch (Throwable t) {
            FailSafe.report("sel", t);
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
        if (FailSafe.off || Config.APP_OFF || Config.APP_COMPOSE_OFF) return chain.proceed();
        try {
            if (chain.getArgs().size() >= 2 && chain.getArg(1) instanceof CursorAnchorInfo) {
                ComposeFx.onAnchor((CursorAnchorInfo) chain.getArg(1));
            }
        } catch (Throwable t) {
            FailSafe.report("anchor", t);
        }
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

    private XposedInterface.Hooker icHooker(final String name) {
        return chain -> {
            if (FailSafe.off || Config.APP_OFF || Config.APP_COMPOSE_OFF) return chain.proceed();
            try {
                CharSequence t = null;
                boolean key = false;
                for (Object a : chain.getArgs()) {
                    if (a instanceof CharSequence) { t = (CharSequence) a; break; }
                    if (a instanceof android.view.KeyEvent) {
                        int kc = ((android.view.KeyEvent) a).getKeyCode();
                        if (kc == android.view.KeyEvent.KEYCODE_DEL || kc == android.view.KeyEvent.KEYCODE_FORWARD_DEL) key = true;
                        if (kc == android.view.KeyEvent.KEYCODE_ENTER && ((android.view.KeyEvent) a).getAction() == android.view.KeyEvent.ACTION_UP) ComposeFx.onSendLike(true);
                    }
                }
                if (name.equals("performEditorAction")) ComposeFx.onSendLike(true);
                else if (name.equals("sendKeyEvent")) { if (key) ComposeFx.onKeyDelete(); }
                else ComposeFx.onImeEdit(name, t);
            } catch (Throwable e) {
                FailSafe.report("ic", e);
            }
            return chain.proceed();
        };
    }

    /**
     * The keyboard's edits (a suggestion replacing a word, autocorrect) reach the app through this framework class
     * before the app changes its text, so the animated copies of the old letters can go away in time.
     */
    /**
     * Tapping Send clears the field a few frames after the tap. The animated copies of the last letters were
     * left on screen until the keyboard reported the new caret, about 80 ms later. A finger lifting inside
     * the app while those copies are alive releases them first (the real letters are shown instead).
     */
    private void hookTouch() {
        try {
            Method m = find(android.app.Activity.class, "dispatchTouchEvent", android.view.MotionEvent.class);
            attach(m, chain -> {
                try {
                    if (!FailSafe.off && !Config.APP_OFF && !Config.APP_COMPOSE_OFF) {
                        Object a = chain.getArg(0);
                        if (a instanceof android.view.MotionEvent && ((android.view.MotionEvent) a).getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                            ComposeFx.onSendLike(false);
                        }
                    }
                } catch (Throwable e) {
                    FailSafe.report("touch", e);
                }
                return chain.proceed();
            });
            FailSafe.hookResult("Activity.dispatchTouchEvent" + alt(), true, null);
        } catch (Throwable t) {
            Xp.log("touch hook failed: " + t);
            FailSafe.hookResult("Activity.dispatchTouchEvent", false, t);
        }
    }

    private void hookInputConnection() {
        try {
            Class<?> k = Class.forName("android.view.inputmethod.RemoteInputConnectionImpl");
            int n = 0;
            for (Method m : k.getDeclaredMethods()) {
                String nm = m.getName();
                if (!(nm.equals("setComposingText") || nm.equals("commitText")
                        || nm.equals("replaceText") || nm.equals("finishComposingText")
                        || nm.equals("deleteSurroundingText") || nm.equals("deleteSurroundingTextInCodePoints")
                        || nm.equals("sendKeyEvent") || nm.equals("performEditorAction"))) continue;
                attach(m, icHooker(nm));
                n++;
            }
            FailSafe.hookResult("RemoteInputConnectionImpl edits x" + n, n > 0, null);
        } catch (Throwable t) {
            Xp.log("ime hook failed (RemoteInputConnectionImpl): " + t);
            FailSafe.hookResult("RemoteInputConnectionImpl", false, t);
        }
    }

    private void hookIme() {
        try {
            attach(find(InputMethodManager.class, "updateCursorAnchorInfo",
                    View.class, CursorAnchorInfo.class), cursorHooker);
            FailSafe.hookResult("InputMethodManager.updateCursorAnchorInfo" + alt(), true, null);
        } catch (Throwable t) {
            Xp.log("ime hook failed (updateCursorAnchorInfo): " + t);
            FailSafe.hookResult("InputMethodManager.updateCursorAnchorInfo", false, t);
        }
        try {
            attach(find(InputMethodManager.class, "updateSelection",
                    View.class, int.class, int.class, int.class, int.class), selHooker);
            FailSafe.hookResult("InputMethodManager.updateSelection" + alt(), true, null);
        } catch (Throwable t) {
            Xp.log("ime hook failed (updateSelection): " + t);
            FailSafe.hookResult("InputMethodManager.updateSelection", false, t);
        }
        try {
            attach(find(InputMethodManager.class, "restartInput", View.class), imeHooker);
            FailSafe.hookResult("InputMethodManager.restartInput" + alt(), true, null);
        } catch (Throwable t) {
            Xp.log("ime hook failed (restartInput): " + t);
            FailSafe.hookResult("InputMethodManager.restartInput", false, t);
        }
        try {
            attach(find(InputMethodManager.class, "showSoftInput", View.class, int.class), imeHooker);
            FailSafe.hookResult("InputMethodManager.showSoftInput" + alt(), true, null);
        } catch (Throwable t) {
            Xp.log("ime hook failed (showSoftInput): " + t);
            FailSafe.hookResult("InputMethodManager.showSoftInput", false, t);
        }
        hookInputConnection();
    }
}
