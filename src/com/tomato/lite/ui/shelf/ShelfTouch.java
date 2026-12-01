package com.tomato.lite.ui.shelf;

import android.view.View;

import java.lang.ref.WeakReference;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.WeakHashMap;

import com.tomato.lite.core.Log;
import com.tomato.lite.purify.Hide;

/**
 * 书架列表上的触摸拦截。
 *
 * 【为什么需要】
 * 书架最后一格「导入本地书」是宿主列表里的一项，宿主自己是**按坐标**判断按了哪一项的
 * （不是靠那一项控件的点击回调）。所以把那一格收起来以后，肉眼是看不见了，
 * 可它那圈边界还在，手指按上去照样弹「从电脑导入 / 从本机导入」。
 * 试过 GONE、INVISIBLE、LayoutParams.height=0、直接 layout() 压平——都不行：
 * 宿主下一次布局会把高度重新算回 711，压平只能压一帧。
 *
 * 所以换到事件层解决：listener 加在宿主自己那两个监听之后，
 * RecyclerView 是从后往前问的，我们第一个被问到；命中被收起的格子就直接吃掉这一下。
 *
 * 【接口不能硬编码】
 * 模块里没有 androidx 依赖，宿主也不一定保留原始类名，
 * 所以从 addOnItemTouchListener 的参数类型上把接口取出来，用动态代理实现。
 */
public final class ShelfTouch {

    private static final Map<View, Boolean> ATTACHED = new WeakHashMap<View, Boolean>();

    private ShelfTouch() {
    }

    /** 给一个列表挂上拦截（重复调用只会挂一次）。 */
    public static void attach(View list) {
        if (list == null) {
            return;
        }
        synchronized (ATTACHED) {
            if (ATTACHED.containsKey(list)) {
                return;
            }
        }
        try {
            Method add = null;
            Class<?> itf = null;
            Class<?> c = list.getClass();
            while (c != null && add == null) {
                Method[] ms = c.getDeclaredMethods();
                for (Method m : ms) {
                    if (m.getName().equals("addOnItemTouchListener")
                            && m.getParameterTypes().length == 1
                            && m.getParameterTypes()[0].isInterface()) {
                        add = m;
                        itf = m.getParameterTypes()[0];
                        break;
                    }
                }
                c = c.getSuperclass();
            }
            if (add == null || itf == null) {
                return;
            }
            Object proxy = Proxy.newProxyInstance(itf.getClassLoader(),
                    new Class<?>[]{itf}, new Handler(list));
            add.setAccessible(true);
            add.invoke(list, proxy);
            synchronized (ATTACHED) {
                ATTACHED.put(list, Boolean.TRUE);
            }
            Log.i("[净化] 已给书架列表挂上触摸拦截");
        } catch (Throwable t) {
            Log.e("[净化] 挂触摸拦截失败", t);
        }
    }

    private static final class Handler implements InvocationHandler {
        private final WeakReference<View> ref;

        Handler(View v) {
            ref = new WeakReference<View>(v);
        }

        @Override
        public Object invoke(Object proxy, Method m, Object[] args) {
            String n = m.getName();
            if ("onInterceptTouchEvent".equals(n)) {
                View list = ref.get();
                Object ev = (args == null || args.length < 2) ? null : args[1];
                if (list != null && ev instanceof android.view.MotionEvent) {
                    android.view.MotionEvent e = (android.view.MotionEvent) ev;
                    // 只在按下那一下判定：命中就吃掉整段手势（点空白不再弹导入框）。
                    // MOVE 不判——否则列表正滑着、手指扫过这一格，会把滑动拦腰掐断。
                    if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                        try {
                            if (Hide.blocksTouch(e)) {
                                return Boolean.TRUE;
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                }
                return Boolean.FALSE;
            }
            if ("equals".equals(n)) {
                return Boolean.valueOf(proxy == (args == null ? null : args[0]));
            }
            if ("hashCode".equals(n)) {
                return Integer.valueOf(System.identityHashCode(proxy));
            }
            if ("toString".equals(n)) {
                return "ShelfTouch";
            }
            // onTouchEvent / onRequestDisallowInterceptTouchEvent 都是 void，返回 null 就够。
            // 但接口要是多出一个返回基本类型的方法，代理拿到 null 会直接抛 NPE（拆箱失败），
            // 那一下就崩在宿主里了。所以按返回类型给个默认值兜住。
            Class<?> rt = m.getReturnType();
            if (rt == boolean.class) {
                return Boolean.FALSE;
            }
            if (rt == int.class) {
                return Integer.valueOf(0);
            }
            if (rt == long.class) {
                return Long.valueOf(0L);
            }
            if (rt == float.class) {
                return Float.valueOf(0f);
            }
            if (rt == double.class) {
                return Double.valueOf(0d);
            }
            if (rt == short.class) {
                return Short.valueOf((short) 0);
            }
            if (rt == byte.class) {
                return Byte.valueOf((byte) 0);
            }
            if (rt == char.class) {
                return Character.valueOf('\0');
            }
            return null;
        }
    }
}
