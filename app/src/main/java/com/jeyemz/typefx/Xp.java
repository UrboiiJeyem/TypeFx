package com.jeyemz.typefx;

import android.util.Log;

import java.lang.reflect.Method;

import io.github.libxposed.api.XposedModule;

/** Small helpers around the modern Xposed API (logging and reflection). */
final class Xp {
    private Xp() {}

    static volatile XposedModule mod;

    static void log(String msg) {
        XposedModule m = mod;
        if (m != null) m.log(Log.INFO, "TypeFx", msg);
        else Log.i("TypeFx", msg);
    }

    static Object callMethod(Object o, String name, Object... args) throws Exception {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (!m.getName().equals(name) || m.getParameterCount() != args.length) continue;
                Class<?>[] pt = m.getParameterTypes();
                boolean ok = true;
                for (int i = 0; i < pt.length && ok; i++) {
                    Object a = args[i];
                    if (pt[i].isPrimitive()) {
                        ok = (pt[i] == boolean.class && a instanceof Boolean)
                                || (pt[i] == int.class && a instanceof Integer)
                                || (pt[i] == float.class && a instanceof Float)
                                || (pt[i] == long.class && a instanceof Long);
                    } else ok = a == null || pt[i].isInstance(a);
                }
                if (!ok) continue;
                m.setAccessible(true);
                return m.invoke(o, args);
            }
        }
        throw new NoSuchMethodException(name);
    }
}
