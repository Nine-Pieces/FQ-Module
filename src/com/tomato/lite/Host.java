package com.tomato.lite;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * 宿主适配层：所有「找类 / 挂方法」都从这里走。
 *
 * 关键点：番茄每个版本类名、方法名都可能变，所以
 *   1. 类名给**候选数组**，找一个能用的；
 *   2. 挂之前先数一遍方法在不在（hookAllMethods 对不存在的方法不报错，
 *      不检查的话日志会假装成功，排查时被自己骗）；
 *   3. 每条结果都记 [OK]/[--]，最后汇总一行「命中 N / 缺失 M」，
 *      看日志一眼就能知道是「适配没对上」还是「逻辑没生效」。
 */
final class Host {

    private static int okCount;
    private static int missCount;

    private Host() {
    }

    static void ok(String what) {
        synchronized (Host.class) {
            okCount++;
        }
        Log.i("  [OK] " + what);
    }

    static void miss(String what) {
        synchronized (Host.class) {
            missCount++;
        }
        Log.i("  [--] " + what + "（本版本没有，已跳过）");
    }

    static void summary(String tag) {
        int ok;
        int miss;
        synchronized (Host.class) {
            ok = okCount;
            miss = missCount;
        }
        Log.i("[" + tag + "] hook 结果：命中 " + ok + " 项，缺失 " + miss + " 项");
    }

    static Class<?> cls(ClassLoader cl, String name) {
        try {
            return XposedHelpers.findClassIfExists(name, cl);
        } catch (Throwable t) {
            return null;
        }
    }

    static Class<?> firstCls(ClassLoader cl, String... names) {
        for (String n : names) {
            Class<?> c = cls(cl, n);
            if (c != null) {
                return c;
            }
        }
        return null;
    }

    /** 该类上有没有这个名字的方法（重载只算一个）。 */
    static int count(Class<?> c, String name) {
        if (c == null) {
            return 0;
        }
        int n = 0;
        try {
            for (Method m : c.getDeclaredMethods()) {
                if (m.getName().equals(name)) {
                    n++;
                }
            }
        } catch (Throwable ignored) {
        }
        return n;
    }

    static boolean isBool(Method m) {
        return m != null && m.getReturnType() == Boolean.TYPE;
    }

    /**
     * 把某方法（含全部重载）的返回值改成固定布尔。
     * 只在返回类型确实是 boolean 时才改，避免把 void/对象方法改坏。
     */
    static boolean hookBool(Class<?> c, String method, final boolean value, final String featureKey) {
        if (c == null) {
            miss(method);
            return false;
        }
        if (count(c, method) == 0) {
            miss(c.getSimpleName() + "#" + method);
            return false;
        }
        try {
            XposedBridge.hookAllMethods(c, method, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!Config.on(featureKey)) {
                        return;
                    }
                    if (param.method instanceof Method && isBool((Method) param.method)) {
                        param.setResult(value ? Boolean.TRUE : Boolean.FALSE);
                    }
                }
            });
            ok(c.getSimpleName() + "#" + method + " -> " + value);
            return true;
        } catch (Throwable t) {
            Log.e("挂 " + c.getName() + "#" + method + " 失败", t);
            return false;
        }
    }

    /** 直接把方法掐断（返回 null / false / 0，按返回类型给默认值）。 */
    static boolean hookKill(Class<?> c, String method, final String featureKey, final String why) {
        if (c == null) {
            miss(method);
            return false;
        }
        if (count(c, method) == 0) {
            miss(c.getSimpleName() + "#" + method);
            return false;
        }
        try {
            XposedBridge.hookAllMethods(c, method, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!Config.on(featureKey)) {
                        return;
                    }
                    param.setResult(defaultOf(param.method));
                    Log.d("  [" + why + "] 已阻断 " + nameOf(param.method));
                }
            });
            ok(c.getSimpleName() + "#" + method + "（阻断）");
            return true;
        } catch (Throwable t) {
            Log.e("挂 " + c.getName() + "#" + method + " 失败", t);
            return false;
        }
    }

    /** 按返回类型给一个「空结果」，避免把 void 方法设成 null 之外的怪东西。 */
    static Object defaultOf(Object member) {
        if (!(member instanceof Method)) {
            return null;
        }
        Class<?> r = ((Method) member).getReturnType();
        if (r == Void.TYPE) {
            return null;
        }
        if (r == Boolean.TYPE) {
            return Boolean.FALSE;
        }
        if (r == Integer.TYPE) {
            return Integer.valueOf(0);
        }
        if (r == Long.TYPE) {
            return Long.valueOf(0L);
        }
        if (r == Float.TYPE) {
            return Float.valueOf(0f);
        }
        if (r == Double.TYPE) {
            return Double.valueOf(0d);
        }
        return null;
    }

    static String nameOf(Object member) {
        if (member instanceof Method) {
            Method m = (Method) member;
            return m.getDeclaringClass().getSimpleName() + "#" + m.getName();
        }
        return String.valueOf(member);
    }

    /** 参数列表里第一个类型等于 type 的下标，没有则 -1。 */
    static int indexOfParam(Method m, Class<?> type) {
        Class<?>[] ps = m.getParameterTypes();
        for (int i = 0; i < ps.length; i++) {
            if (ps[i] == type) {
                return i;
            }
        }
        return -1;
    }

    static boolean isStatic(Method m) {
        return Modifier.isStatic(m.getModifiers());
    }
}
