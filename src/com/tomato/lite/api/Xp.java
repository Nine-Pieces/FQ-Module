package com.tomato.lite.api;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

import com.tomato.lite.core.Host;
import com.tomato.lite.core.Log;

/**
 * libxposed API 102 的薄适配层。
 *
 * 原来模块用的是 2016 年的老 XposedBridge API 82（de.robv.android.xposed.*），
 * 现在框架主推的是 libxposed（API 102），它的 hook 是「环绕式」的：
 * 在 {@code intercept(chain)} 里自己调 {@code chain.proceed()} 才会执行原方法。
 *
 * 这里把环绕式包回 before/after，这样几十个 hook 的业务代码一行都不用动：
 *   before → 改参数 / setResult 短路 → proceed() → after → 按 after 的结论返回。
 * 老 API 的语义细节（setResult 后不再执行原方法、after 里能改返回值）都按原样保留。
 */
public final class Xp {

    /** 每个进程注入时由 MainHook 写入；hook / log 都要靠它。 */
    public static XposedModule MOD;

    private Xp() {
    }

    // ================= 日志 =================
    public static void log(String msg) {
        XposedModule m = MOD;
        if (m == null) {
            return;
        }
        try {
            m.log(android.util.Log.INFO, "FqLite", msg);
        } catch (Throwable ignored) {
        }
    }

    private static XposedModule require() {
        XposedModule m = MOD;
        if (m == null) {
            throw new IllegalStateException("框架实例还没就绪（onModuleLoaded 未调用）");
        }
        return m;
    }

    // ================= 反射工具 =================
    public static Class<?> findClassIfExists(String name, ClassLoader cl) {
        try {
            return Class.forName(name, false, cl);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 调对象上的方法：按名字 + 参数个数 + 可赋值匹配，找不到就抛。 */
    public static Object callMethod(Object obj, String name, Object... args) {
        if (obj == null) {
            return null;
        }
        Object[] a = args == null ? new Object[0] : args;
        Method m = findMethod(obj.getClass(), name, a);
        if (m == null) {
            throw new NoSuchMethodError(obj.getClass().getName() + "#" + name);
        }
        try {
            m.setAccessible(true);
            return m.invoke(obj, a);
        } catch (InvocationTargetException e) {
            throw new RuntimeException(e.getCause() == null ? e : e.getCause());
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    /** 读对象字段（含父类私有字段），读不到返回 null。 */
    public static Object getObjectField(Object obj, String name) {
        if (obj == null) {
            return null;
        }
        for (Class<?> k = obj.getClass(); k != null; k = k.getSuperclass()) {
            try {
                Field f = k.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(obj);
            } catch (NoSuchFieldException e) {
                // 继续往上找
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    /** 调「没被 hook 的原方法」，也就是老 API 的 XposedBridge.invokeOriginalMethod。 */
    public static Object invokeOriginalMethod(Method m, Object thisObject, Object[] args) throws Throwable {
        return require().getInvoker(m)
                .setType(XposedInterface.Invoker.Type.ORIGIN)
                .invoke(thisObject, args == null ? new Object[0] : args);
    }

    // ================= 挂 hook =================

    /** 挂单个方法。 */
    public static void hookMethod(Method m, XpHook hook) {
        if (m == null) {
            throw new IllegalArgumentException("method == null");
        }
        require().hook(m).intercept(new Bridge(hook));
    }

    /**
     * 把某名字的**全部重载**都挂上（含父类里的同名方法），对应老 API 的 hookAllMethods。
     * 一个都没找到时安静返回——调用方（Host）本来就会先数一遍再挂。
     */
    public static void hookAllMethods(Class<?> c, String name, XpHook hook) {
        if (c == null) {
            throw new IllegalArgumentException("class == null");
        }
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            Method[] ms;
            try {
                ms = k.getDeclaredMethods();
            } catch (Throwable t) {
                continue;
            }
            for (Method m : ms) {
                if (!m.getName().equals(name)) {
                    continue;
                }
                if (Modifier.isAbstract(m.getModifiers())) {
                    continue;
                }
                hookMethod(m, hook);
            }
        }
    }

    /**
     * 老 API 的 XposedHelpers.findAndHookMethod：
     * 前几个是参数类型，最后一个是回调。
     */
    public static void findAndHookMethod(String className, ClassLoader cl, String methodName,
                                  Object... typesAndHook) throws Throwable {
        Class<?> c = findClassIfExists(className, cl);
        if (c == null) {
            throw new ClassNotFoundException(className);
        }
        int n = typesAndHook == null ? 0 : typesAndHook.length;
        if (n == 0 || !(typesAndHook[n - 1] instanceof XpHook)) {
            throw new IllegalArgumentException("最后一个参数必须是 XpHook");
        }
        XpHook hook = (XpHook) typesAndHook[n - 1];
        Class<?>[] types = new Class<?>[n - 1];
        for (int i = 0; i < n - 1; i++) {
            types[i] = (Class<?>) typesAndHook[i];
        }
        Method m = findExact(c, methodName, types);
        if (m == null) {
            throw new NoSuchMethodException(className + "#" + methodName);
        }
        hookMethod(m, hook);
    }

    // ================= 内部实现 =================
    private static Method findExact(Class<?> c, String name, Class<?>[] types) {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            try {
                return k.getDeclaredMethod(name, types);
            } catch (NoSuchMethodException e) {
                // 继续往上找
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    private static Method findMethod(Class<?> c, String name, Object[] args) {
        int want = args.length;
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            Method[] ms;
            try {
                ms = k.getDeclaredMethods();
            } catch (Throwable t) {
                continue;
            }
            for (Method m : ms) {
                if (!m.getName().equals(name)) {
                    continue;
                }
                Class<?>[] ps = m.getParameterTypes();
                if (ps.length != want) {
                    continue;
                }
                boolean ok = true;
                for (int i = 0; i < want; i++) {
                    if (!compatible(ps[i], args[i])) {
                        ok = false;
                        break;
                    }
                }
                if (ok) {
                    return m;
                }
            }
        }
        return null;
    }

    private static boolean compatible(Class<?> p, Object v) {
        if (v == null) {
            return !p.isPrimitive();
        }
        if (p.isInstance(v)) {
            return true;
        }
        if (!p.isPrimitive()) {
            return false;
        }
        Class<?> boxed;
        if (p == Boolean.TYPE) {
            boxed = Boolean.class;
        } else if (p == Integer.TYPE) {
            boxed = Integer.class;
        } else if (p == Long.TYPE) {
            boxed = Long.class;
        } else if (p == Float.TYPE) {
            boxed = Float.class;
        } else if (p == Double.TYPE) {
            boxed = Double.class;
        } else if (p == Short.TYPE) {
            boxed = Short.class;
        } else if (p == Byte.TYPE) {
            boxed = Byte.class;
        } else if (p == Character.TYPE) {
            boxed = Character.class;
        } else {
            return false;
        }
        return boxed.isInstance(v);
    }

    private static String nameOf(Member m) {
        if (m instanceof Method) {
            Method mm = (Method) m;
            return mm.getDeclaringClass().getSimpleName() + "#" + mm.getName();
        }
        return String.valueOf(m);
    }

    /** 环绕式 hook → before/after 的桥。 */
    private static final class Bridge implements XposedInterface.Hooker {

        private final XpHook hook;

        Bridge(XpHook h) {
            hook = h;
        }

        @Override
        public Object intercept(XposedInterface.Chain chain) throws Throwable {
            XpHook.MethodHookParam p = new XpHook.MethodHookParam();
            p.method = chain.getExecutable();
            p.thisObject = chain.getThisObject();
            List<Object> raw = chain.getArgs();
            p.args = raw == null ? new Object[0] : raw.toArray();

            try {
                hook.beforeHookedMethod(p);
            } catch (Throwable t) {
                Log.e("[hook] before 回调异常 " + nameOf(p.method), t);
            }

            // before 里 setResult / setThrowable：不再执行原方法
            if (p.isReturnEarly()) {
                if (p.hasThrowable()) {
                    throw p.getThrowable();
                }
                return p.getResult();
            }

            // 整体替换：原方法不执行
            if (hook.replacement) {
                return hook.replaceHookedMethod(p);
            }

            Object ret;
            try {
                ret = chain.proceed(p.args);
            } catch (Throwable t) {
                // 原方法抛了：交给 after 决定要不要吞掉
                p.markThrowable(t);
                try {
                    hook.afterHookedMethod(p);
                } catch (Throwable t2) {
                    Log.e("[hook] after 回调异常 " + nameOf(p.method), t2);
                }
                if (p.isReturnEarly()) {
                    if (p.hasThrowable()) {
                        throw p.getThrowable();
                    }
                    return p.getResult();
                }
                throw t;
            }

            p.markResult(ret);
            try {
                hook.afterHookedMethod(p);
            } catch (Throwable t2) {
                Log.e("[hook] after 回调异常 " + nameOf(p.method), t2);
            }
            if (p.isReturnEarly()) {
                if (p.hasThrowable()) {
                    throw p.getThrowable();
                }
                return p.getResult();
            }
            return ret;
        }
    }
}
