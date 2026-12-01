package com.tomato.lite.ad;

import android.app.Activity;
import android.view.View;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

import com.tomato.lite.api.Xp;
import com.tomato.lite.api.XpHook;
import com.tomato.lite.core.Config;
import com.tomato.lite.core.Host;
import com.tomato.lite.core.Log;
import com.tomato.lite.tools.Kit;
import com.tomato.lite.purify.Sweeper;


/**
 * 弹窗总闸 + 开屏广告。
 *
 * 【弹窗】番茄所有运营弹窗（红包、提现、抽奖、新人礼、挽留、半登录、优惠券、开宝箱…）
 * 都从 `com.dragon.read.pop.PopProxy` 的 enqueue/popup 两个入口下发，参数里带一个
 * `IProperties`，用 getID() 能拿到这个弹窗的身份 ID。
 * 所以正确做法是：在入口按 ID 拦，而不是等它弹出来再从文案猜。
 * —— 文案猜的版本会漏（自绘弹窗没有 TextView 文案节点、或者文案不在词表里），
 *    也会误杀（把「退出确认」当成营销弹窗）。
 *
 * 【开屏】SplashActivity 起来后自动点「跳过」，连点几次防止按钮延迟出现。
 */
public final class PopupGate {

    /** 开屏「跳过」的文案。 */
    private static final String[] SKIP_WORDS = {"跳过", "跳過", "SKIP", "Skip", "skip"};

    /** 同一个 SplashActivity 在短时间内只排一轮点击（onCreate/onResume 都会触发）。 */
    private static final WeakHashMap<Activity, Long> SPLASH_SCHEDULED =
            new WeakHashMap<Activity, Long>();

    private PopupGate() {
    }

    public static void install(ClassLoader cl) {
        hookPopProxy(cl);
        hookSplash(cl);
    }

    // ================= 弹窗总闸 =================
    private static void hookPopProxy(ClassLoader cl) {
        Class<?> proxy = Host.cls(cl, "com.dragon.read.pop.PopProxy");
        Class<?> props = Host.cls(cl, "com.dragon.read.pop.IProperties");
        if (proxy == null || props == null) {
            Host.miss("PopProxy / IProperties 弹窗入口");
            return;
        }
        int hooked = 0;
        try {
            for (Method m : proxy.getDeclaredMethods()) {
                String n = m.getName();
                if (!"enqueue".equals(n) && !"popup".equals(n)) {
                    continue;
                }
                int idx = Host.indexOfParam(m, props);
                if (idx < 0) {
                    continue;
                }
                if (hookOne(m, idx)) {
                    hooked++;
                }
            }
        } catch (Throwable t) {
            Log.e("扫描 PopProxy 失败", t);
        }
        if (hooked > 0) {
            Host.ok("PopProxy 弹窗入口 x" + hooked + "（ID 表 " + PopIds.size() + " 条）");
        } else {
            Host.miss("PopProxy 弹窗入口");
        }
    }

    private static boolean hookOne(Method m, final int argIndex) {
        try {
            Xp.hookMethod(m, new XpHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!Config.on(Config.K_PURIFY)) {
                        return;
                    }
                    if (param.args == null || param.args.length <= argIndex) {
                        return;
                    }
                    Object p = param.args[argIndex];
                    if (p == null) {
                        return;
                    }
                    String id = idOf(p);
                    if (!PopIds.blocked(id)) {
                        Log.d("[弹窗] 放行 " + id);
                        return;
                    }
                    param.setResult(Host.defaultOf(param.method));
                    Log.i("[弹窗] 已拦截 " + (id == null ? "（无 ID）" : id));
                }
            });
            return true;
        } catch (Throwable t) {
            Log.e("挂 PopProxy 失败", t);
            return false;
        }
    }

    /** IProperties.getID()。不同版本可能叫 getID / getId，两个都试。 */
    private static String idOf(Object p) {
        String[] names = {"getID", "getId"};
        for (String n : names) {
            try {
                Object r = Xp.callMethod(p, n);
                if (r instanceof String) {
                    return (String) r;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    // ================= 开屏 =================
    private static void hookSplash(ClassLoader cl) {
        Class<?> splash = Host.firstCls(cl,
                "com.dragon.read.pages.splash.SplashActivity",
                "com.dragon.read.pages.splash.SplashNewActivity");
        if (splash == null) {
            Host.miss("SplashActivity");
            return;
        }
        boolean done = false;
        for (String m : new String[]{"onCreate", "onResume"}) {
            if (Host.count(splash, m) == 0) {
                continue;
            }
            try {
                Xp.hookAllMethods(splash, m, new XpHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!Config.on(Config.K_PURIFY)) {
                            return;
                        }
                        if (!(param.thisObject instanceof Activity)) {
                            return;
                        }
                        scheduleSkips((Activity) param.thisObject);
                    }
                });
                done = true;
            } catch (Throwable t) {
                Log.e("挂 SplashActivity#" + m + " 失败", t);
            }
        }
        if (done) {
            Host.ok("SplashActivity 开屏跳过");
        } else {
            Host.miss("SplashActivity#onCreate/onResume");
        }
    }

    /** 迟到的开屏（番茄换类名时由 Sweeper 兜底调用）。 */
    public static void clickSkipLater(final Activity a) {
        scheduleSkips(a);
    }

    private static void scheduleSkips(final Activity a) {
        if (a == null) {
            return;
        }
        // onCreate 和 onResume 都会调到这里，原来一轮会排 8 个点击任务；
        // 3 秒内只排一轮，既去掉重复，又保留「按钮迟到时再试一次」的机会。
        long now = System.currentTimeMillis();
        synchronized (SPLASH_SCHEDULED) {
            Long last = SPLASH_SCHEDULED.get(a);
            if (last != null && now - last.longValue() < 3000L) {
                return;
            }
            SPLASH_SCHEDULED.put(a, Long.valueOf(now));
        }
        final WeakReference<Activity> wr = new WeakReference<Activity>(a);
        long[] delays = {120L, 400L, 800L, 1500L};
        for (long d : delays) {
            Sweeper.MAIN.postDelayed(new Runnable() {
                @Override
                public void run() {
                    Activity act = wr.get();
                    if (act == null || act.isFinishing()) {
                        return;
                    }
                    clickSkip(act);
                }
            }, d);
        }
    }

    /** 在整棵视图树里找「跳过」并点击。 */
    private static boolean clickSkip(Activity a) {
        try {
            View root = a.getWindow() == null ? null : a.getWindow().getDecorView();
            if (root == null) {
                return false;
            }
            List<TextView> list = new ArrayList<TextView>();
            Kit.collectTextViews(root, list, 0);
            for (TextView tv : list) {
                CharSequence cs = tv.getText();
                if (cs == null) {
                    continue;
                }
                String s = cs.toString().trim();
                if (s.length() == 0 || s.length() > 8) {
                    continue;
                }
                for (String w : SKIP_WORDS) {
                    if (s.contains(w)) {
                        tv.performClick();
                        Log.i("[开屏] 已点「" + s + "」");
                        return true;
                    }
                }
            }
        } catch (Throwable t) {
            Log.e("clickSkip", t);
        }
        return false;
    }
}
