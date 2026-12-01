package com.tomato.lite.purify;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import java.lang.ref.WeakReference;
import java.util.List;
import com.tomato.lite.api.Xp;
import com.tomato.lite.api.XpHook;
import com.tomato.lite.core.Config;
import com.tomato.lite.core.Host;
import com.tomato.lite.core.Log;
import com.tomato.lite.ad.PopupGate;
import com.tomato.lite.ui.bottom.BottomBar;

import static com.tomato.lite.tools.Kit.*;
import static com.tomato.lite.purify.SweepRules.*;
import static com.tomato.lite.purify.Hide.*;
import android.widget.PopupWindow;
import android.widget.TextView;
import java.util.ArrayList;

/**
 * 界面净化的触发层：什么时候去扫、扫完交给谁。
 *
 * 一共八个触发点 + 一个兜底巡检，按「从早到晚」排：
 *   1. Application 起来 —— 拿上下文、拉一次配置；
 *   2. Activity resume —— 整页扫一遍（切页、返回都走这里）；
 *   3. addView / setVisibility / setText —— 视图进树、又冒出来、文案落地，当场判；
 *   4. Dialog / PopupWindow / WindowManager —— 弹窗和全局浮层；
 *   5. 定时巡检 —— 以上都没经过时的兜底。
 *
 * 判定规则在 {@link SweepRules}，收起动作在 {@link Hide}，页面级规则在 {@link Clean}。
 */
public final class Sweeper {

    public static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static WeakReference<Activity> lastSwept;

    private static long lastSweepAt;

    /** 最近一次 resume 的 Activity：配置变了要按新设置重扫它。 */
    private static WeakReference<Activity> current;

    private Sweeper() {
    }

    /** 最近一次 resume 的 Activity（DecorView 的 Context 不一定是 Activity，靠它兜底）。 */
    public static Activity currentActivity() {
        return current == null ? null : current.get();
    }

    /**
     * 界面净化的总入口：按「从触发到兜底」的顺序装钩子。
     * 这里就是这一层的功能目录，加新规则时对号入座即可。
     */
    public static void install(ClassLoader cl) {
        // ===== 一、配置 + 生命周期：先拿到 Application，页面出现时才有的扫 =====
        hookApplication(cl);
        hookResume(cl);

        // ===== 二、进树即判：新视图 / 重新显示的视图 / 文案落地 =====
        hookAddView();
        hookSetVisibility();
        hookSetText();

        // ===== 三、弹窗与浮层：Dialog / PopupWindow / 全局挂件 =====
        hookDialog();
        hookPopupWindow();
        hookWindowManager(cl);

        // ===== 四、兜底巡检：切 tab 不经过上面任何一条时靠它 =====
        startCleanTick();

        Log.i("界面净化 hook 已注册（8 个触发点 + 1 个兜底巡检）");
    }

    /**
     * 尽早拿到 Application 上下文：配置要在这里就开始拉，
     * 否则第一屏的广告可能在配置到位之前就渲染出来了。
     */
    private static void hookApplication(ClassLoader cl) {
        try {
            Xp.findAndHookMethod("android.app.Instrumentation", cl,
                    "callApplicationOnCreate", android.app.Application.class,
                    new XpHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.args != null && param.args.length > 0
                                    && param.args[0] instanceof android.app.Application) {
                                Config.boot((android.app.Application) param.args[0]);
                            }
                        }
                    });
            Host.ok("Application 上下文 + 配置拉取");
        } catch (Throwable t) {
            Host.miss("Instrumentation#callApplicationOnCreate");
        }
    }

    /** 每个 Activity 真正 resume 时都会经过这里，比 hook Activity.onResume 更可靠。 */
    private static void hookResume(ClassLoader cl) {
        try {
            Xp.findAndHookMethod("android.app.Instrumentation", cl,
                    "callActivityOnResume", Activity.class, new XpHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.args.length < 1 || !(param.args[0] instanceof Activity)) {
                                return;
                            }
                            final Activity a = (Activity) param.args[0];
                            Config.boot(a);
                            current = new WeakReference<Activity>(a);
                            // 兜底：番茄换掉 SplashActivity 类名时，按类名特征也能跳开屏
                            if (Config.on(Config.K_PURIFY)
                                    && a.getClass().getName().toLowerCase().contains("splash")) {
                                PopupGate.clickSkipLater(a);
                            }
                            final WeakReference<Activity> wr = new WeakReference<Activity>(a);
                            MAIN.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    Activity act = wr.get();
                                    if (act != null) {
                                        sweep(act);
                                    }
                                }
                            }, 260L);
                            MAIN.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    Activity act = wr.get();
                                    if (act != null) {
                                        sweep(act);
                                    }
                                }
                            }, 1100L);
                            MAIN.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    Activity act = wr.get();
                                    if (act != null) {
                                        sweep(act);
                                    }
                                }
                            }, 2400L);
                        }
                    });
            Host.ok("Activity 切换触发清扫");
        } catch (Throwable t) {
            Host.miss("Instrumentation#callActivityOnResume");
            Log.e("挂 Activity 触发失败", t);
        }
    }

    /**
     * 切 tab 不会触发 Activity resume，页面也没重新 addView，
     * 所以页面级规则（频道栏、书架卡片）靠一个低频轮询兜住。
     * 1.8 秒一次，只在宿主在前台且有焦点时跑，只走 Clean，很轻。
     */
    private static void startCleanTick() {
        MAIN.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    Activity a = current == null ? null : current.get();
                    if (a != null && !a.isFinishing() && a.hasWindowFocus()
                            && a.getWindow() != null) {
                        Clean.process(a.getWindow().getDecorView());
                    }
                } catch (Throwable ignored) {
                }
                MAIN.postDelayed(this, 1800L);
            }
        }, 1800L);
    }

    private static void hookDialog() {
        try {
            Xp.hookAllMethods(Dialog.class, "show", new XpHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof Dialog) {
                        checkDialog((Dialog) param.thisObject);
                    }
                }
            });
            Host.ok("Dialog 弹窗检查");
        } catch (Throwable t) {
            Host.miss("Dialog#show");
        }
    }

    private static void checkDialog(final Dialog d) {
        if (d == null || !Config.on(Config.K_PURIFY)) {
            return;
        }
        try {
            if (d.getWindow() == null) {
                return;
            }
            View decor = d.getWindow().getDecorView();
            if (decor == null) {
                return;
            }
            String text = allText(decor, 0);
            if (text.length() == 0) {
                return;
            }
            if (looksLikeMarketing(text)) {
                dismiss(d, "营销");
            }
        } catch (Throwable t) {
            Log.e("checkDialog", t);
        }
    }

    private static void dismiss(final Dialog d, final String why) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                try {
                    d.dismiss();
                    Log.i("[去" + why + "] 已关闭弹窗");
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static void hookPopupWindow() {
        XpHook hook = new XpHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (!Config.on(Config.K_PURIFY)) {
                    return;
                }
                if (!(param.thisObject instanceof PopupWindow)) {
                    return;
                }
                final PopupWindow pw = (PopupWindow) param.thisObject;
                try {
                    View c = pw.getContentView();
                    if (c == null) {
                        return;
                    }
                    if (isAdClass(c.getClass().getName()) || looksLikeMarketing(allText(c, 0))) {
                        MAIN.post(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    pw.dismiss();
                                } catch (Throwable ignored) {
                                }
                            }
                        });
                        Log.i("[去弹窗] 已关闭 PopupWindow");
                    }
                } catch (Throwable t) {
                    Log.e("PopupWindow", t);
                }
            }
        };
        try {
            Xp.hookAllMethods(PopupWindow.class, "showAsDropDown", hook);
            Xp.hookAllMethods(PopupWindow.class, "showAtLocation", hook);
            Host.ok("PopupWindow 检查");
        } catch (Throwable t) {
            Host.miss("PopupWindow#show");
        }
    }

    /** 广告位 / 浮件插进视图树的那一瞬间就收掉。 */
    private static void hookAddView() {
        XpHook hook = new XpHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                // 发帖钮 / 听书钮正常在 Entrances 里就让宿主不创建了；
                // 这里是兜底：万一那边的判断点在哪个版本变了名，也不让它真的挂上来。
                if (!Config.on(Config.K_PURIFY) || param.args == null || param.args.length < 1
                        || !(param.args[0] instanceof View)) {
                    return;
                }
                View v = (View) param.args[0];
                if (isDropClass(v.getClass().getName())) {
                    param.setResult(null);
                    Log.i("[已删除] 不让插入 " + v.getClass().getName());
                }
            }

            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (!Config.on(Config.K_PURIFY)) {
                    return;
                }
                if (param.args == null || param.args.length < 1) {
                    return;
                }
                if (!(param.args[0] instanceof View)) {
                    return;
                }
                // ViewGroup 有 5 个 addView 重载，它们是层层转调的：
                //   addView(v) -> addView(v,-1) -> addView(v,-1,lp) 才是真正插入
                // 全部 hook 的话一次添加会被处理 2~3 遍（Clean 的文本遍历也跟着做 2~3 遍）。
                // 这里只认真正的插入点：三个参数、第三个是 LayoutParams。
                // 这条路一定经过 —— 子类重写最终也是调 super 的这个重载。
                if (param.args.length != 3
                        || !(param.args[2] instanceof ViewGroup.LayoutParams)) {
                    return;
                }
                View v = (View) param.args[0];
                if (isAdClass(v.getClass().getName())) {
                    hide(v, "插入即收");
                }
                // 底栏也在这里判断（统一一个钩子，避免重复挂钩互相覆盖）
                BottomBar.onAddView(v);
                // 页面规则（频道栏 / 书架卡片 / 悬浮钮）：只置脏标记，下一次绘制前处理
                Clean.onAdd(v);
            }
        };
        try {
            Xp.hookAllMethods(ViewGroup.class, "addView", hook);
            Host.ok("addView 即时拦截");
        } catch (Throwable t) {
            Host.miss("ViewGroup#addView");
        }
    }

    /**
     * 已经判定「整块删掉」的节点，宿主再调 setVisibility(VISIBLE) 想把它显示出来时，
     * 当场按回 GONE。这样既不用轮询，也不会出现「显示一帧再消失」。
     */
    private static void hookSetVisibility() {
        try {
            Xp.hookAllMethods(View.class, "setVisibility", new XpHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (inVisibility || !(param.thisObject instanceof View)) {
                        return;
                    }
                    View v = (View) param.thisObject;
                    if (v.getVisibility() == View.GONE) {
                        return;
                    }
                    if (!Hide.isGoned(v)) {
                        return;
                    }
                    inVisibility = true;
                    try {
                        v.setVisibility(View.GONE);
                    } catch (Throwable ignored) {
                    } finally {
                        inVisibility = false;
                    }
                }
            });
            Host.ok("显示即按回 GONE");
        } catch (Throwable t) {
            Host.miss("View#setVisibility");
        }
    }

    private static boolean inVisibility;

    /** 全局叠加层（红包球、福利浮标走 WindowManager，不在任何页面树里）。 */
    private static void hookWindowManager(ClassLoader cl) {
        Class<?> wmi = Host.cls(cl, "android.view.WindowManagerImpl");
        if (wmi == null) {
            Host.miss("WindowManagerImpl");
            return;
        }
        try {
            Xp.hookAllMethods(wmi, "addView", new XpHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!Config.on(Config.K_PURIFY)) {
                        return;
                    }
                    if (param.args == null || param.args.length < 1
                            || !(param.args[0] instanceof View)) {
                        return;
                    }
                    View v = (View) param.args[0];
                    if (!isAdClass(v.getClass().getName())) {
                        return;
                    }
                    try {
                        Xp.callMethod(param.thisObject, "removeViewImmediate", v);
                    } catch (Throwable ignored) {
                    }
                    Log.i("[去悬浮] 已移除叠加层 " + shortName(v.getClass().getName()));
                }
            });
            Host.ok("WindowManager 叠加层拦截");
        } catch (Throwable t) {
            Host.miss("WindowManagerImpl#addView");
            Log.e("挂 WindowManager 失败", t);
        }
    }

    /**
     * 文案落地即判定：番茄的广告卡片、红包气泡、福利浮层都是数据回来后 setText 才有的，
     * 在这个时机收掉，比定时扫准得多。
     */
    private static void hookSetText() {
        try {
            Xp.hookAllMethods(TextView.class, "setText", new XpHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!(param.thisObject instanceof TextView)) {
                        return;
                    }
                    Object a0 = (param.args == null || param.args.length < 1) ? null : param.args[0];
                    if (!(a0 instanceof CharSequence)) {
                        return;
                    }
                    // 先看长度：正文、长描述的 setText 直接跳过，不做字符串拷贝
                    if (((CharSequence) a0).length() > 24) {
                        return;
                    }
                    String s = a0.toString().trim();
                    if (s.length() == 0 || s.length() > 24) {
                        return;
                    }
                    TextView tv = (TextView) param.thisObject;
                    // 冷启动闪现：文案刚落地就把搜索栏 / 书架收藏圈子藏掉，
                    // 不等后面的 preDraw 真删（那之间会绘制一两帧，肉眼是闪）。
                    Clean.hideShortTextEarly(tv, s);
                    if (BottomBar.onShortText(tv, s)) {
                        return;
                    }
                    if (isTabText(s)) {
                        return;
                    }
                    if (Config.on(Config.K_PURIFY) && isAdClass(tv.getClass().getName())) {
                        hide(tv, "文案落地");
                        return;
                    }
                    if (Config.on(Config.K_PURIFY) && isExactPromo(s)) {
                        // 「阅读赚金币」这种小胶囊：精确文案 + 按尺寸收，不动整条工具栏
                        hideSmallPromo(tv);
                        Log.i("[去浮层] 已收起「" + s + "」");
                        return;
                    }
                    if (Config.on(Config.K_PURIFY) && isCoinChip(s) && !insideList(tv)) {
                        // 倒计时胶囊的文案一直在变，只能按「短 + 带金币」认。
                        // 但这个判据太宽：书名 / 章节名里出现「金币」也会中，
                        // 列表里的是内容不是浮层，所以列表内一律不按这条收。
                        hideSmallPromo(tv);
                        Log.i("[去浮层] 已收起「" + s + "」");
                        return;
                    }
                    if (Config.on(Config.K_PURIFY) && looksLikeMarketing(s) && !insideList(tv)) {
                        hidePromoNode(tv);
                        Log.i("[去浮层] 已收起「" + s + "」");
                    }
                }
            });
            Host.ok("TextView 文案即时判定");
        } catch (Throwable t) {
            Host.miss("TextView#setText");
        }
    }

    private static void sweep(Activity a) {
        if (a == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (lastSwept != null && lastSwept.get() == a && now - lastSweepAt < 800L) {
            return;
        }
        lastSwept = new WeakReference<Activity>(a);
        lastSweepAt = now;
        doSweep(a);
    }

    private static void doSweep(Activity a) {
        View root;
        try {
            root = a.getWindow() == null ? null : a.getWindow().getDecorView();
        } catch (Throwable t) {
            return;
        }
        if (root == null) {
            return;
        }
        try {
            boolean wantAds = Config.on(Config.K_PURIFY);
            boolean wantBar = Config.on(Config.K_BOTTOM);
            boolean wantLabel = Config.on(Config.K_ENTRY);

            Scan scan = new Scan(wantAds, wantBar);
            scan.run(root);

            if (wantBar) {
                BottomBar.applyBar(scan.bar, root);
            }
            if (wantLabel) {
                BottomBar.injectSettingsLabel(a);
            }
            Clean.process(root);
        } catch (Throwable t) {
            Log.e("sweep", t);
        }
    }

    /** 一遍遍历同时找：广告节点、底栏。 */
    private static final class Scan {
        final boolean wantAds;
        final boolean wantBar;

        final List<View> ads = new ArrayList<View>();
        View bar;

        Scan(boolean wantAds, boolean wantBar) {
            this.wantAds = wantAds;
            this.wantBar = wantBar;
        }

        void run(View root) {
            walk(root, 0);
            for (View v : ads) {
                hide(v, "清扫");
            }
            if (!ads.isEmpty()) {
                Log.d("[去广告] 已收掉 " + ads.size() + " 个广告节点");
            }
        }

        void walk(View v, int depth) {
            if (v == null || depth > 16) {
                return;
            }
            String cls = v.getClass().getName();

            if (wantBar && bar == null && BottomBar.isBar(cls)) {
                bar = v;
            }
            if (wantAds && isAdClass(cls)) {
                if (v.getVisibility() != View.GONE) {
                    ads.add(v);
                }
                return; // 广告节点整棵收掉，不再往下走
            }
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                int c = g.getChildCount();
                for (int i = 0; i < c; i++) {
                    walk(g.getChildAt(i), depth + 1);
                }
            }
        }
    }

}
