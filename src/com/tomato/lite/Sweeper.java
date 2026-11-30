package com.tomato.lite;

import android.app.Activity;
import android.app.Dialog;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.PopupWindow;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * 界面层净化：去广告控件、去营销浮层。
 *
 * 这里的核心不是「每隔几秒扫一遍」，而是**跟宿主同步触发**：
 *   Activity 切换 → 扫一遍；
 *   TextView 落文案（网络数据回来）→ 命中词表就当场收掉；
 *   ViewGroup.addView（广告位 / 悬浮挂件插进来）→ 插的瞬间收掉；
 *   WindowManager 加窗（全局红包球）→ 加窗瞬间移除。
 * 番茄的广告大多是**数据回来之后**才渲染的，只靠定时扫描会一直漏。
 */
public final class Sweeper {

    static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** 营销 / 激励类文案（浮层、卡片、气泡上的字）。 */
    static final String[] PROMO_WORDS = {
            "恭喜获得", "立即领取", "开心收下", "立即提现", "去提现", "做任务领",
            "看视频领", "看广告得", "打开宝箱", "新人礼包", "限时优惠", "领取红包",
            "立即开通", "开通会员", "免广告特权", "翻倍领取", "幸运大转盘",
            "邀请好友", "限时福利", "签到领", "看视频得", "领金币", "领现金",
            "赚金币", "去赚更多", "赚更多", "金币翻倍", "看视频赚"
    };

    /** 广告 / 挂件的类名特征（命中即整棵收掉）。 */
    static final String[] AD_CLASS_WORDS = {
            "pendant", "bannerad", "nativead", "feedad", "adview", "adcard",
            "adslot", "rewardvideo", "splashad", "adfloat", "onestopad", "adcontainer"
    };

    /** 番茄广告位类的包名前缀。 */
    static final String AD_PKG = "com.dragon.read.ad.";

    /** 底栏 tab 的文案，不属于营销词，不能当浮层收掉。 */
    private static final String[] TAB_TEXTS = {
            "书架", "书城", "我的", "赚钱", "福利", "短剧", "剧场", "商城", "听书", "社区", "首页"
    };

    private static final ConcurrentHashMap<String, Boolean> CLASS_CACHE =
            new ConcurrentHashMap<String, Boolean>();

    private static WeakReference<Activity> lastSwept;
    private static long lastSweepAt;

    /** 最近一次 resume 的 Activity：配置变了要按新设置重扫它。 */
    private static WeakReference<Activity> current;

    private Sweeper() {
    }

    /** 最近一次 resume 的 Activity（DecorView 的 Context 不一定是 Activity，靠它兜底）。 */
    static Activity currentActivity() {
        return current == null ? null : current.get();
    }

    static void install(ClassLoader cl) {
        hookApplication(cl);
        hookResume(cl);
        hookDialog();
        hookPopupWindow();
        hookAddView();
        hookWindowManager(cl);
        hookSetText();
        hookSetVisibility();
        startCleanTick();
        Log.i("界面净化 hook 已注册");
    }

    /**
     * 尽早拿到 Application 上下文：配置要在这里就开始拉，
     * 否则第一屏的广告可能在配置到位之前就渲染出来了。
     */
    private static void hookApplication(ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod("android.app.Instrumentation", cl,
                    "callApplicationOnCreate", android.app.Application.class,
                    new XC_MethodHook() {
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

    // ---------------- 触发点 ----------------

    /** 每个 Activity 真正 resume 时都会经过这里，比 hook Activity.onResume 更可靠。 */
    private static void hookResume(ClassLoader cl) {
        try {
            XposedHelpers.findAndHookMethod("android.app.Instrumentation", cl,
                    "callActivityOnResume", Activity.class, new XC_MethodHook() {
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
            XposedBridge.hookAllMethods(Dialog.class, "show", new XC_MethodHook() {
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
        XC_MethodHook hook = new XC_MethodHook() {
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
            XposedBridge.hookAllMethods(PopupWindow.class, "showAsDropDown", hook);
            XposedBridge.hookAllMethods(PopupWindow.class, "showAtLocation", hook);
            Host.ok("PopupWindow 检查");
        } catch (Throwable t) {
            Host.miss("PopupWindow#show");
        }
    }

    /** 这些类整个不许进视图树：宿主想插进来时当场拦下，控件等于不存在。 */
    private static final String[] DROP_CLASSES = {"mk5.m", "jx6.q"};

    static boolean isDropClass(String name) {
        for (String d : DROP_CLASSES) {
            if (d.equals(name)) {
                return true;
            }
        }
        return false;
    }

    /** 广告位 / 浮件插进视图树的那一瞬间就收掉。 */
    private static void hookAddView() {
        XC_MethodHook hook = new XC_MethodHook() {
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
            XposedBridge.hookAllMethods(ViewGroup.class, "addView", hook);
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
            XposedBridge.hookAllMethods(View.class, "setVisibility", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (inVisibility || !(param.thisObject instanceof View)) {
                        return;
                    }
                    View v = (View) param.thisObject;
                    if (v.getVisibility() == View.GONE) {
                        return;
                    }
                    if (!Clean.isGoned(v)) {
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
            XposedBridge.hookAllMethods(wmi, "addView", new XC_MethodHook() {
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
                        XposedHelpers.callMethod(param.thisObject, "removeViewImmediate", v);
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
            XposedBridge.hookAllMethods(TextView.class, "setText", new XC_MethodHook() {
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

    // ---------------- 整页清扫 ----------------

    static void sweep(Activity a) {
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

    /** 模块 App 里改了开关：按新配置重扫当前页面，不用等下次切页。 */
    static void onConfigChanged() {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                Activity a = current == null ? null : current.get();
                if (a != null && !a.isFinishing()) {
                    sweepForce(a);
                }
            }
        });
    }

    /** 设置里改完开关立刻按新配置重扫（跳过去抖）。 */
    static void sweepForce(Activity a) {
        if (a == null) {
            return;
        }
        lastSwept = new WeakReference<Activity>(a);
        lastSweepAt = System.currentTimeMillis();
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

    // ---------------- 工具 ----------------

    static boolean isAdClass(String name) {
        if (name == null || name.length() == 0) {
            return false;
        }
        Boolean cached = CLASS_CACHE.get(name);
        if (cached != null) {
            return cached.booleanValue();
        }
        boolean r = computeAd(name);
        if (CLASS_CACHE.size() < 2048) {
            CLASS_CACHE.put(name, Boolean.valueOf(r));
        }
        return r;
    }

    private static boolean computeAd(String name) {
        if (name.startsWith(AD_PKG)) {
            return true;
        }
        String low = name.toLowerCase();
        // 番茄自己的广告 SDK 容器类常见命名
        if (low.contains(".ad.") || low.endsWith(".ad")) {
            return true;
        }
        for (String k : AD_CLASS_WORDS) {
            if (hasWord(name, k)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 关键词必须落在「单词开头」才算命中：类名是驼峰的，LoadView / ContinueReadView 里的
     * "adview" 只是 lo-ad-view、re-ad-view 的巧合。实测 7.4.7.32：漫画章末的「继续阅读」
     * （ComicBookEndContinueReadView）就是这样被当成广告收掉的。
     * 单词开头 = 类名开头、紧跟 "."、或前一个字母是大写。
     */
    private static boolean hasWord(String name, String word) {
        String low = name.toLowerCase();
        int i = low.indexOf(word);
        while (i >= 0) {
            if (i == 0 || name.charAt(i - 1) == '.' || Character.isUpperCase(name.charAt(i - 1))) {
                return true;
            }
            i = low.indexOf(word, i + 1);
        }
        return false;
    }

    /**
     * 精确匹配的金币 / 福利小胶囊文案。
     * 这些是固定短标签，永远不会是正文，所以不受「列表内不收敛」那条限制。
     */
    private static final String[] EXACT_PROMO = {
            "阅读赚金币", "去赚更多", "赚金币", "看视频赚钱", "领金币", "开宝箱"
    };

    static boolean isExactPromo(String s) {
        for (String w : EXACT_PROMO) {
            if (w.equals(s)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 番茄把阅读页那个金币入口做成了会变的倒计时胶囊：
     * 「阅读赚金币」→「05:00得29金币」→「去赚更多」，文案一直在变，精确匹配抓不住。
     * 但它们一定带「金币」两个字、而且都很短，就按这个特征认。
     *
     * 注意：这条判据很宽（书名、章节名里都可能有「金币」），
     * 所以调用方必须再排除「列表里的内容项」——见 {@link #insideList}。
     */
    static boolean isCoinChip(String s) {
        return s.length() <= 12 && s.contains("金币");
    }

    /**
     * 收掉一个小胶囊：只往上走「尺寸小、子项少」的包装层。
     * 不能被带到整条工具栏上——阅读页顶栏也才 3 个子项，误伤就把章节标题一起收没了。
     */
    static void hideSmallPromo(View v) {
        if (v == null) {
            return;
        }
        View target = v;
        ViewParent p = v.getParent();
        int guard = 0;
        while (p instanceof ViewGroup && guard < 4) {
            ViewGroup g = (ViewGroup) p;
            int w = g.getWidth() > 0 ? g.getWidth() : g.getMeasuredWidth();
            if (g.getChildCount() > 4 || w > 420) {
                break;
            }
            target = g;
            p = g.getParent();
            guard++;
        }
        hide(target, "金币胶囊");
    }

    static boolean looksLikeMarketing(String text) {
        if (text == null || text.length() == 0) {
            return false;
        }
        // 有推广文案，同时不能只是个 tab 名
        if (isTabText(text.trim())) {
            return false;
        }
        return containsAny(text, PROMO_WORDS);
    }

    static boolean containsAny(String text, String[] words) {
        if (text == null || text.length() == 0) {
            return false;
        }
        for (String w : words) {
            if (text.contains(w)) {
                return true;
            }
        }
        return false;
    }

    static boolean isTabText(String s) {
        for (String t : TAB_TEXTS) {
            if (t.equals(s)) {
                return true;
            }
        }
        return false;
    }

    static void hide(View v, String why) {
        if (v == null) {
            return;
        }
        try {
            if (v.getVisibility() != View.GONE) {
                v.setVisibility(View.GONE);
                Log.d("[去广告] " + why + "：" + shortName(v.getClass().getName()));
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 命中文案的节点往上找 1~3 层，把整张卡片一起收掉。
     * 约束：只在小容器里往上走，避免把整个页面收掉。
     */
    static void hidePromoNode(View v) {
        if (v == null) {
            return;
        }
        View target = v;
        ViewParent p = v.getParent();
        int guard = 0;
        while (p instanceof ViewGroup && guard < 3) {
            ViewGroup g = (ViewGroup) p;
            if (g.getChildCount() > 4) {
                break;
            }
            target = g;
            p = g.getParent();
            guard++;
        }
        hide(target, "营销节点");
    }

    /**
     * 是不是列表里的内容项。
     * 列表里的是正文/卡片（比如会员页那些按钮），不是浮层，不能按文案收掉，
     * 否则会把正常页面点掉一块。
     */
    static boolean insideList(View v) {
        return insideList(v, 8);
    }

    /**
     * 同上，maxUp = 往上找几层。
     * 类名忽略大小写：书架列表是 NestedBookshelfRecyclerview（小写 v），区分大小写会认不出来 ——
     * 后果是带「金币」的书名被当胶囊收、每加一格书都白排一个底栏检查任务。
     */
    static boolean insideList(View v, int maxUp) {
        View cur = v;
        for (int i = 0; i < maxUp && cur != null; i++) {
            String n = cur.getClass().getName().toLowerCase();
            if (n.contains("recyclerview") || n.contains("listview")) {
                return true;
            }
            ViewParent p = cur.getParent();
            cur = (p instanceof View) ? (View) p : null;
        }
        return false;
    }

    static String allText(View v, int depth) {
        StringBuilder sb = new StringBuilder();
        collect(v, sb, depth);
        return sb.toString();
    }

    private static void collect(View v, StringBuilder sb, int depth) {
        if (v == null || depth > 12) {
            return;
        }
        if (v instanceof TextView) {
            CharSequence cs = ((TextView) v).getText();
            if (cs != null && cs.length() > 0 && cs.length() < 80) {
                sb.append(cs).append('\n');
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            int c = g.getChildCount();
            for (int i = 0; i < c; i++) {
                collect(g.getChildAt(i), sb, depth + 1);
            }
        }
    }

    static void collectTextViews(View v, List<TextView> out, int depth) {
        if (v == null || depth > 16) {
            return;
        }
        if (v instanceof TextView) {
            out.add((TextView) v);
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            int c = g.getChildCount();
            for (int i = 0; i < c; i++) {
                collectTextViews(g.getChildAt(i), out, depth + 1);
            }
        }
    }

    static String shortName(String fqcn) {
        int i = fqcn.lastIndexOf('.');
        return i < 0 ? fqcn : fqcn.substring(i + 1);
    }
}
