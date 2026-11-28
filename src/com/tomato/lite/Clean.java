package com.tomato.lite;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

import de.robv.android.xposed.XposedHelpers;

/**
 * 页面净化：书城频道栏（从 adapter 数据源里删掉多余频道页）、书架顶部横带 / 追更横幅 / 末尾推广格 / 推荐块、
 * 阅读页底部的「发讨论 / 圈子」。
 *
 * 书城搜索框的热搜词、右下角发帖圆钮、阅读页右下角那个「听」圆钮都是自绘浮层，
 * 视图树这一层认不准，按需求不碰。
 *
 * 【为什么全靠结构，不靠宿主方法】
 * 实测 7.4.7.32：
 *  - UIServiceImpl#hasVideoTab 那三个方法返回 false 也不影响底栏；
 *  - TextView#setText 挂了 6 个方法、全部注册成功，但一次都没被调用
 *    （番茄的文本控件重写了 setText，钩 android.widget.TextView 抓不到）；
 *  - 稳定能用的触发点只有 ViewGroup#addView 和 Activity resume。
 * 所以规则一律写成「看容器里有哪几个文字」，宿主改类名、改 id 都不影响，
 * 番茄升级后换了文案也只需要改下面的词表。
 *
 * 【不闪：必须在布局之前就收掉】
 * 只要让宿主先量一次，整条横带的高度就会被算进布局：横带自己闪一帧，
 * 阅读页那个「听」圆钮也会跟着底栏高度重新落位（看着像跳一下）。
 * 所以 onAdd 里先做一次「无需宽高」的判定：容器子项 ≤ 8 且文案对得上，
 * 当场把高度置 0 + INVISIBLE —— 这时它还没参与测量，第一帧就不存在，绝不闪。
 * 认不出时才退回 OnPreDraw（有宽高，按「满宽 + 矮」认）。
 *
 * 【收起方式（能删就删）】
 * 1. 数据源那层是真的删：频道页从 adapter 的三个 List 里裁掉，pager 只剩两页，
 *    后面的页连 Fragment 都不会创建（trimChannel）。
 * 2. 视图层的节点（横带、底栏那一行、列表里的推广格）不能 removeView —— 实测宿主
 *    会崩：书架 Fragment 的 lateinit 字段靠 findViewById 拿节点，SlidingTabLayout
 *    会按下标回读 tab。所以这些只能 GONE（不测量 / 不占位 / 不可点）。
 * 3. 列表里的格子用 INVISIBLE + 高度归零，并记进 SLOTS：列表复用时要能还原，
 *    免得出现「隐形书格」。固定不动的区块标 permanent，永不还原。
 *
 * 【「看不见但点得动」】
 * 导入本地书那一格是宿主列表里的一项，宿主**按坐标**判断按了哪一项。
 * 所以光把这一格藏起来没用：它那圈边界还在，手指按上去照样弹「从电脑导入 / 从本机导入」。
 * GONE、INVISIBLE、height=0、直接 layout() 压平都试过，宿主下一次布局会把高度算回 711。
 * 最后是在列表的触摸事件上拦一刀（见 ShelfTouch），命中被收起的格子就吃掉这一下。
 */
public final class Clean {

    /** 书城顶部频道行里可能出现的文案。 */
    private static final String[] CHANNEL = {
            "推荐", "小说", "经典", "知识", "听书", "看剧", "视频", "短篇", "出版", "漫画", "有声", "短剧"
    };

    /** 频道行只保留这两个。 */
    private static final String[] CHANNEL_KEEP = {"推荐", "小说"};

    /** 书架顶部那条横带：左边「今日听读 / 打卡」，右边「筛选 / 编辑」。 */
    private static final String[] BAND_CONTAINS = {"今日听读"};

    /** 阅读页底部那条：发讨论 + 圈子。 */
    private static final String[] READER_ROW = {"发讨论", "圈子"};

    /** 书架底部推荐 / 最近看过这一整块：按列表项整块收，不只收标题。 */
    private static final String[] BLOCK_WORDS = {
            "为你推荐", "猜你喜欢", "根据你的喜好", "书荒急救", "大家正在看", "最近看过"
    };

    /** 书架末尾那一格推广卡（本地书导入 / 听书推广），要连格子一起收。 */
    private static final String[] CELL_TEXTS = {"导入本地书", "畅享免费听书", "免费听书"};

    /** 这些格子收起来以后必须连点击一起断掉（宿主是按坐标找项的）。 */
    private static final String[] TOUCH_DEAD = {
            "导入本地书", "畅享免费听书", "免费听书",
            "为你推荐", "猜你喜欢", "根据你的喜好", "书荒急救", "大家正在看", "最近看过"
    };

    /** 已被收起、等待复用检查的块。 */
    private static final List<Slot> SLOTS = new ArrayList<Slot>();

    private static WeakReference<View> preRoot;
    private static boolean dirty;
    private static boolean pending;
    /** 书城频道 pager：「推荐 / 小说」之后那几页就是从它身上删掉的。 */
    private static WeakReference<View> channelPager;
    /** 已经裁过的频道 adapter，省得每轮轮询都反射一遍。 */
    private static WeakReference<Object> trimmedAdapter;

    private Clean() {
    }

    // ---------------- 入口 ----------------

    static void process(View root) {
        if (root == null) {
            return;
        }
        try {
            restoreReused();
            scan(root, 0);
        } catch (Throwable t) {
            Log.e("Clean.process", t);
        }
    }

    /**
     * addView 里不要直接扫整棵子树：页面构建时 addView 一秒能来几百次，
     * 每次都扫一遍会很卡。
     *
     * 但「先置脏标记、等下次绘制前再处理」会让横带先被量一次布局 —— 横带闪一帧，
     * 阅读页的「听」圆钮还会跟着底栏高度重新落位。所以这里先做一次轻量判定：
     * 新增的这块要是就是个「小容器 + 文案对得上」的横条，当场收掉（此刻还没测量，
     * 第一帧就不存在）；认不出才退回 preDraw / 定时扫描。
     */
    static void onAdd(View any) {
        if (any == null) {
            return;
        }
        try {
            killEarly(any);
        } catch (Throwable ignored) {
        }
        try {
            hideEarly(any);
        } catch (Throwable ignored) {
        }
        dirty = true;
        installPreDraw();
        schedule(any);
    }

    /**
     * 认得出容器的，直接在 addView 里 GONE —— 这时还没测量，
     * 宿主第一次布局就没有这块，既不闪、也不会把下面的东西顶一下。
     *
     * 两处实测（番茄 7.4.7.32）：
     *  - 书架顶部那条「今日听读 / 筛选 / 编辑」整个装在书架页的 AppBarLayout 里（id/anx），
     *    里面只有这一条带子，GONE 掉不会牵连书架列表；
 *  - 阅读页的「发讨论 / 圈子」在 com.dragon.read.social.pagehelper.reader.helper 包下：
 *    底栏里那个是 g$a，顶栏右侧那组是 ReaderFansClubEntryHelper$b，
 *    而这个 $b 容器里第一项是「加入书架」(AddBookShelfView)，只能收后两项、不能收容器。
 *    顶栏那组晚一帧收掉，右下角「听」圆钮就会按旧高度落位再跳一次 —— 所以在 addView 里先收。
     */
    private static void killEarly(View v) {
        if (v == null) {
            return;
        }
        String cn = v.getClass().getName();
        if (cn.endsWith("BookShelfReadTimeBarView")
                || cn.endsWith("BookshelfDurationProfileView")
                || cn.endsWith("BookshelfCoinBarView")) {
            // 这几个是书架顶部那条横带里的部件，类名没混淆。
            // 从它往上找装它的 AppBar —— 不管 AppBar 是先挂进书架页、还是后挂，都能找到，
            // 免得只按「父容器是不是书架 CoordinatorLayout」判断而漏掉一半情况。
            View app = ancestorOf(v, "AppBarLayout", 9);
            killView(app == null ? v : app, "书架听读横带");
            return;
        }
        // 阅读页「加入书架 / 发讨论 / 圈子」那一组：容器是 ReaderFansClubEntryHelper$b，
        // 第一个子项是 AddBookShelfView（加入书架），后两个才是要收的。
        // 不能整块收容器 —— 之前就是这么把「加入书架」一起带没了。
        ViewParent parent = v.getParent();
        if (parent != null && parent.getClass().getName().equals(ENTRY_BOX)) {
            trimEntryChild(v);
            return;
        }
        if (!(v instanceof ViewGroup)) {
            return;
        }
        if (cn.equals("com.google.android.material.appbar.AppBarLayout")) {
            ViewParent p = v.getParent();
            String pn = p == null ? "" : p.getClass().getName().toLowerCase();
            if (pn.contains("bookshelf") || hasChildClass(v, "BookShelfReadTimeBarView", 4)) {
                killView(v, "书架顶部 AppBar");
            }
            return;
        }
        if (cn.equals(ENTRY_BOX)) {
            // 容器自己进树：把里面已经有的子项按「留加入书架、收其它」过一遍；
            // 之后再加进来的子项，走上面「父容器是 ENTRY_BOX」那条分支。
            trimEntry((ViewGroup) v);
            return;
        }
        if (cn.startsWith(ENTRY_PKG)) {
            killView(v, "阅读页发讨论/圈子");
        }
    }

    private static final String ENTRY_PKG = "com.dragon.read.social.pagehelper.reader.helper.";
    private static final String ENTRY_BOX = ENTRY_PKG + "ReaderFansClubEntryHelper$b";
    /** 容器里要留的那一项：类名没混淆，直接认。 */
    private static final String KEEP_IN_BOX = "AddBookShelfView";

    private static void trimEntry(ViewGroup box) {
        for (int i = 0; i < box.getChildCount(); i++) {
            trimEntryChild(box.getChildAt(i));
        }
    }

    private static void trimEntryChild(View child) {
        if (child == null || hasChildClass(child, KEEP_IN_BOX, 3)) {
            return;
        }
        killView(child, "阅读页发讨论/圈子");
    }

    /**
     * 收起的统一入口。
     *
     * 试过直接 removeView（真从树上摘掉），宿主会崩，两条都实测过：
     *  - 摘 AppBarLayout → BookshelfTabFragmentV2 里 lateinit 字段没初始化就抛异常
     *    （它靠 findViewById 拿节点，节点没了）；
     *  - 摘频道标签 → SlidingTabLayout 在 onPageScrolled 里对 null 取宽，NPE。
     *
     * 所以这里一律 GONE：不测量、不占位、不接收触摸（对该页面而言等于不存在），
     * 但对象仍在树上，宿主按 id 回读时还找得到。真正能「删干净」的只有
     * 数据源那层：频道页就是把 adapter 里的 List 裁掉（见 trimChannel），
     * 第三页之后连 Fragment 都不会再创建。
     */
    private static void killView(View v, String why) {
        if (v == null || isGoned(v)) {
            return;
        }
        Log.i("[净化] 收起 " + why);
        markGone(v);
    }

    /** 子树里有没有某个类名的控件（只看几层，用于 addView 时快速判定）。 */
    private static boolean hasChildClass(View v, String className, int depth) {
        if (v == null || depth < 0) {
            return false;
        }
        if (v.getClass().getName().endsWith(className)) {
            return true;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            int n = g.getChildCount();
            for (int i = 0; i < n; i++) {
                if (hasChildClass(g.getChildAt(i), className, depth - 1)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 往上找指定类名（简单名或全名包含）的祖先。 */
    private static View ancestorOf(View v, String className, int maxUp) {
        View cur = v;
        for (int i = 0; i < maxUp && cur != null; i++) {
            String n = cur.getClass().getName();
            if (n.equals("com.google.android.material.appbar." + className)
                    || n.endsWith("." + className) || n.endsWith(className)) {
                return cur;
            }
            ViewParent p = cur.getParent();
            cur = p instanceof View ? (View) p : null;
        }
        return null;
    }

    /**
     * 已判定「整块删掉」的节点：宿主再把它显示出来，setVisibility 那条钩子会按回去。
     *
     * 用 WeakHashMap 而不是 List：setVisibility 在全 App 里调用极频繁，
     * 线性扫一遍 List 会随页面重建次数越用越慢（每个页面重建都往里加一条）；
     * 这里查表是 O(1)，key 弱引用，页面回收后自动出表。
     * View 没有重写 equals/hashCode，语义仍然是「同一个对象」。
     */
    private static final WeakHashMap<View, Boolean> GONED = new WeakHashMap<View, Boolean>();

    private static void markGone(View v) {
        if (v == null) {
            return;
        }
        try {
            // 先在表里登记，再改可见性：哪怕当前已经是 GONE，也要记住它，
            // 否则宿主之后把它设回 VISIBLE 时守卫拦不住。
            boolean already = v.getVisibility() == View.GONE;
            synchronized (GONED) {
                GONED.put(v, Boolean.TRUE);
            }
            v.setVisibility(View.GONE);
            if (!already) {
                Log.i("[净化] 先手收起 " + shortName(v.getClass().getName()));
            }
        } catch (Throwable ignored) {
        }
    }

    static boolean isGoned(View v) {
        if (v == null) {
            return false;
        }
        synchronized (GONED) {
            return GONED.containsKey(v);
        }
    }

    /** 一眼就能认出来的横条：不需要宽高，只看这块容器里有哪几个短文案。 */
    private static void hideEarly(View v) {
        if (!(v instanceof ViewGroup)) {
            return;
        }
        ViewGroup g = (ViewGroup) v;
        try {
            if (g.getVisibility() != View.VISIBLE) {
                return;
            }
        } catch (Throwable t) {
            return;
        }
        int n = g.getChildCount();
        // 横条（书架横带 / 阅读页底栏）都只有几个子项。子项多的容器一看就不是，
        // 直接挡掉，省下后面那次文本遍历 —— addView 一秒能来几百次。
        if (n < 1 || n > 8) {
            return;
        }
        Count c = new Count();
        StringBuilder sb = new StringBuilder();
        labels(g, sb, 0, c);
        if (sb.length() == 0) {
            return;
        }
        String all = sb.toString();
        // 阅读页底部那条：发讨论 + 圈子。
        // 带「加入书架」的那一组（顶栏右侧）不能整组收，加入书架要留着。
        if (all.contains("发讨论") && all.contains("圈子")
                && !all.contains("书架") && !all.contains("目录")
                && !all.contains("上一章")
                && !g.getClass().getName().equals(ENTRY_BOX)
                && !hasChildClass(g, KEEP_IN_BOX, 4)) {
            collapseNow(g, "阅读页底部横条");
            return;
        }
        // 书架顶部横带：今日听读 / 打卡 / 筛选 / 编辑
        if (all.contains("今日听读")
                && !all.contains("书架") && !all.contains("历史") && !all.contains("收藏")) {
            collapseNow(g, "书架顶部横带");
        }
    }

    /** 收集短文案（每个 ≤6 字），最多看 60 个节点，够认横条又不拖慢页面构建。 */
    private static void labels(View v, StringBuilder sb, int depth, Count c) {
        if (v == null || depth > 5 || c.n > 60) {
            return;
        }
        c.n++;
        if (v instanceof TextView) {
            CharSequence cs = ((TextView) v).getText();
            if (cs != null) {
                String s = cs.toString().trim();
                if (s.length() > 0 && s.length() <= 6) {
                    sb.append(s).append('\u0001');
                }
            }
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            int n = g.getChildCount();
            for (int i = 0; i < n; i++) {
                labels(g.getChildAt(i), sb, depth + 1, c);
            }
        }
    }

    private static String shortName(String fqcn) {
        int i = fqcn.lastIndexOf('.');
        return i < 0 ? fqcn : fqcn.substring(i + 1);
    }

    private static final class Count {
        int n;
    }

    /**
     * 立刻收起：高度归零 + INVISIBLE。
     * 调用时机在 addView 里（还没测量），所以宿主第一次布局就不会给它留位置，
     * 底栏高度、圆钮落位都是最终的，不会有「先画出来再跳一下」。
     */
    private static void collapseNow(View v, String name) {
        try {
            if (v.getVisibility() != View.VISIBLE) {
                return;
            }
            synchronized (SLOTS) {
                SLOTS.add(new Slot(v, name, null));
            }
            ViewGroup.LayoutParams p = v.getLayoutParams();
            if (p != null && p.height != ViewGroup.LayoutParams.MATCH_PARENT) {
                p.height = 0;
                v.setLayoutParams(p);
            }
            v.setVisibility(View.INVISIBLE);
            Log.i("[净化] 布局前收起「" + name + "」");
        } catch (Throwable ignored) {
        }
    }

    private static void installPreDraw() {
        View root = null;
        Activity a = Sweeper.currentActivity();
        if (a != null && a.getWindow() != null) {
            root = a.getWindow().getDecorView();
        }
        if (root == null) {
            return;
        }
        View old = preRoot == null ? null : preRoot.get();
        if (old == root) {
            return;
        }
        preRoot = new WeakReference<View>(root);
        try {
            root.getViewTreeObserver().addOnPreDrawListener(
                    new ViewTreeObserver.OnPreDrawListener() {
                        @Override
                        public boolean onPreDraw() {
                            if (!dirty) {
                                return true;
                            }
                            dirty = false;
                            View r = preRoot == null ? null : preRoot.get();
                            if (r != null) {
                                process(r);
                            }
                            return true;
                        }
                    });
        } catch (Throwable ignored) {
        }
    }

    /** 兜底：万一 preDraw 的监听被宿主丢掉（换 DecorView、被 removeObserver），还能靠这个扫。 */
    static void schedule(final View any) {
        if (any == null || pending) {
            return;
        }
        pending = true;
        final WeakReference<View> ref = new WeakReference<View>(any);
        Sweeper.MAIN.postDelayed(new Runnable() {
            @Override
            public void run() {
                pending = false;
                View v = ref.get();
                if (v != null) {
                    process(v.getRootView());
                }
            }
        }, 500L);
    }

    private static void scan(View v, int depth) {
        if (v == null || depth > 40) {
            return;
        }
        try {
            if (v.getVisibility() != View.VISIBLE) {
                return;
            }
        } catch (Throwable ignored) {
            return;
        }
        try {
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                // 频道 pager 一出现就把后面的页从数据源里删掉，跟标签栏是否还在无关。
                if (v.getClass().getName().endsWith("InterceptSelectViewPager")) {
                    channelPager = new WeakReference<View>(v);
                    trimChannel(v);
                }
                if (isChannelRow(g)) {

                    keepChannel(g);
                    return;
                }
                int n = g.getChildCount();
                for (int i = 0; i < n; i++) {
                    scan(g.getChildAt(i), depth + 1);
                }
                return;
            }
            if (v instanceof TextView) {
                String t = label((TextView) v);
                if (t.length() > 0) {
                    ruleText((TextView) v, t);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------------- 书城顶部频道行 ----------------

    private static boolean isChannelRow(ViewGroup g) {
        int n = g.getChildCount();
        if (n < 3 || n > 14) {
            return false;
        }
        int hits = 0;
        boolean hasTui = false;
        boolean hasNovel = false;
        for (int i = 0; i < n; i++) {
            String t = labelOf(g.getChildAt(i));
            if (t.length() == 0) {
                continue;
            }
            for (String c : CHANNEL) {
                if (c.equals(t)) {
                    hits++;
                    if ("推荐".equals(t)) {
                        hasTui = true;
                    }
                    if ("小说".equals(t)) {
                        hasNovel = true;
                    }
                    break;
                }
            }
        }
        return hits >= 3 && hasTui && hasNovel;
    }

    /**
     * 频道标签栏只留「推荐 / 小说」。
     *
     * 这里**不能** removeView：SlidingTabLayout 内部按子 View 下标算偏移，
     * 少一个就在 onPageScrolled 里对 null 取宽（实测直接 NPE 崩宿主）。
     * 所以页面从 adapter 里真删（见 trimChannel），标签只做不占位、不可点。
     */
    private static void keepChannel(ViewGroup row) {
        StringBuilder killed = new StringBuilder();
        int changed = 0;
        for (int i = 0; i < row.getChildCount(); i++) {
            View child = row.getChildAt(i);
            String t = labelOf(child);
            if (t.length() == 0) {
                continue;
            }
            boolean keep = false;
            for (String k : CHANNEL_KEEP) {
                if (k.equals(t)) {
                    keep = true;
                    break;
                }
            }
            if (keep || child.getVisibility() == View.GONE) {
                continue;
            }
            child.setVisibility(View.GONE);
            changed++;
            killed.append(t).append(' ');
        }
        if (changed > 0) {
            Log.i("[频道] 标签栏收起 " + killed.toString().trim() + "（页面已从列表删除）");
        }
    }

    /**
     * adapter 里有三个等长的 List：页面 / 标题 / 类型。三个一起裁到前两个，
     * 少裁一个都会让宿主按下标取数据时越界。
     */
    private static void trimChannel(View pager) {
        try {
            Object ad = XposedHelpers.callMethod(pager, "getAdapter");
            if (ad == null) {
                return;
            }
            if (!ad.getClass().getName().contains("SlidingTabLayout")) {
                // 不是频道栏的 adapter（比如书架、阅读页的 pager），不碰。
                return;
            }
            // 同一个 adapter 只裁一次：宿主重建书城会 new 新的，这里自然重来一遍。
            if (trimmedAdapter != null && trimmedAdapter.get() == ad) {
                return;
            }
            final int keep = CHANNEL_KEEP.length;
            boolean changed = false;
            StringBuilder gone = new StringBuilder();
            for (java.lang.reflect.Field f : ad.getClass().getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                if (!List.class.isAssignableFrom(f.getType())) {
                    continue;
                }
                f.setAccessible(true);
                Object o = f.get(ad);
                if (!(o instanceof List)) {
                    continue;
                }
                List<?> l = (List<?>) o;
                if (l.size() <= keep) {
                    continue;
                }
                for (int i = keep; i < l.size(); i++) {
                    Object e = l.get(i);
                    if (e instanceof CharSequence) {
                        gone.append(e).append(' ');
                    }
                }
                // 能就地删就删（ArrayList）；不可变的就换一个新的塞回去。
                try {
                    @SuppressWarnings("unchecked")
                    List<Object> raw = (List<Object>) o;
                    while (raw.size() > keep) {
                        raw.remove(raw.size() - 1);
                    }
                } catch (Throwable t) {
                    List<Object> copy = new ArrayList<Object>(keep);
                    for (int i = 0; i < keep; i++) {
                        copy.add(l.get(i));
                    }
                    f.set(ad, copy);
                }
                changed = true;
            }
            if (changed) {
                XposedHelpers.callMethod(ad, "notifyDataSetChanged");
                XposedHelpers.callMethod(pager, "requestLayout");
                Log.i("[频道] 已从页列表删除 " + gone.toString().trim()
                        + "，只剩 推荐 / 小说 两页");
            }
            trimmedAdapter = new WeakReference<Object>(ad);
        } catch (Throwable t) {
            Log.e("[频道] 删除频道失败", t);
        }
    }


    // ---------------- 文字规则 ----------------

    private static void ruleText(TextView tv, String t) {
        // 阅读页底部那条：发讨论 / 圈子（书架 tab 上也有个「圈子」，靠 inReader 区分开）
        if (inReader(tv)) {
            for (String r : READER_ROW) {
                if (r.equals(t)) {
                    killBand(tv, r);
                    return;
                }
            }
            return;
        }

        // 书架顶部横带：今日听读 / 打卡 / 筛选 / 编辑，整条收掉
        for (String w : BAND_CONTAINS) {
            if (t.contains(w)) {
                killBand(tv, w);
                return;
            }
        }
        // 书架顶部横带里那几个（今日听读 / 打卡 / 筛选 / 编辑）随整条 AppBar 一起收掉，
        // 这里不再单独按「筛选 / 编辑」匹配 —— 历史页、书评页有自己的同名按钮，
        // 按字面匹配会把那些也误伤。

        // 书架顶部「你追更的书籍，已更新 N 章」整条横幅
        if (t.contains("追更") && t.contains("已更新")) {
            View slot = slotInLinear(tv, 150, 520);
            collapse(slot == null ? tv : slot, "追更横幅", "追更", false);
            return;
        }

        // 书架末尾那一格「导入本地书 / 畅享免费听书」推广卡：连格子一起收，并断掉点击
        for (String c : CELL_TEXTS) {
            if (t.contains(c)) {
                View cell = adapterSlot(tv);
                View target = cell == null ? tv : cell;
                // 这一格是「整格删掉」，不参与复用还原：
                // 之前按文案回查判断复用，深度不够会误判成「已复用」，
                // 于是每 1.8 秒「还原→再收起」来回抖一次，看着像闪。
                collapse(target, c, null, true);
                if (cell != null) {
                    ShelfTouch.attach(parentView(cell));
                }
                return;
            }
        }

        for (String b : BLOCK_WORDS) {
            if (t.contains(b)) {
                View cell = adapterSlot(tv);
                if (cell != null) {
                    collapse(cell, b, null, true);
                    ShelfTouch.attach(parentView(cell));
                } else {
                    killBand(tv, b);
                }
                return;
            }
        }
    }

    /**
     * 把文字所在的那条「横带」整条收掉。
     * 做法：往上走，记住最后一个「满宽、又比较矮」的祖先 —— 满宽保证收到整条，
     * 矮保证不会一路吃到整页内容；碰到满宽但很高的容器就停手。
     */
    private static void killBand(View from, String probe) {
        View band = null;
        View cur = from;
        int sw = screenW(from);
        for (int i = 0; i < 9 && cur != null; i++) {
            ViewParent p = cur.getParent();
            if (!(p instanceof ViewGroup)) {
                break;
            }
            ViewGroup g = (ViewGroup) p;
            int w = side(g.getWidth(), g.getMeasuredWidth());
            int h = side(g.getHeight(), g.getMeasuredHeight());
            if (w >= sw * 0.85) {
                if (h >= 60 && h <= 360) {
                    band = g;
                } else if (h > 360) {
                    break;
                }
            } else if (band != null) {
                break;
            }
            cur = g;
        }
        if (band == null) {
            hide(from, "规则命中");
            return;
        }
        collapse(band, "顶部横带:" + shortName(band.getClass().getName())
                + "(" + (band instanceof ViewGroup ? ((ViewGroup) band).getChildCount() : 0) + ")", probe, true);
    }


    /**
     * 往上找一个「整条横幅」的容器：高度在区间内、且父容器是 LinearLayout。
     * 追更横幅实测是 1264x312 的一层，父容器是竖向 LinearLayout，
     * 收掉这一层整条就没了，不会留 312px 白带。
     */
    private static View slotInLinear(View v, int minH, int maxH) {
        View cur = v;
        for (int i = 0; i < 9 && cur != null; i++) {
            ViewParent pv = cur.getParent();
            if (!(pv instanceof ViewGroup)) {
                return null;
            }
            ViewGroup g = (ViewGroup) pv;
            int h = cur.getHeight();
            if (h >= minH && h <= maxH && g instanceof android.widget.LinearLayout) {
                return cur;
            }
            cur = g;
        }
        return null;
    }

    /** 直接挂在 GridView / RecyclerView 下面的那一层，就是列表里的一格。 */
    private static View adapterSlot(View v) {
        View cur = v;
        for (int i = 0; i < 12 && cur != null; i++) {
            ViewParent pv = cur.getParent();
            if (!(pv instanceof ViewGroup)) {
                return null;
            }
            String cn = pv.getClass().getName().toLowerCase();
            if (cn.contains("gridview") || cn.contains("listview")
                    || cn.contains("adapterview") || cn.contains("recyclerview")
                    || cn.contains("recycler")) {
                return cur;
            }
            cur = (View) pv;
        }
        return null;
    }

    private static View parentView(View v) {
        ViewParent p = v == null ? null : v.getParent();
        return p instanceof View ? (View) p : null;
    }

    /**
     * 这个节点在不在阅读页里。
     *
     * 每扫一个 TextView 就要判一次（一页几百个），而判据只是 Activity 的类名，
     * 跟具体控件无关，所以按 Activity 缓存：一次页面内只做一次 Context 溯源 + 类名判断。
     */
    private static final WeakHashMap<Activity, Boolean> READER_ACT = new WeakHashMap<Activity, Boolean>();

    private static boolean inReader(View v) {
        Activity a = activityOf(v.getContext());
        if (a == null) {
            a = Sweeper.currentActivity();
        }
        if (a == null) {
            return false;
        }
        synchronized (READER_ACT) {
            Boolean c = READER_ACT.get(a);
            if (c != null) {
                return c.booleanValue();
            }
            boolean r = a.getClass().getName().toLowerCase().contains("reader");
            READER_ACT.put(a, Boolean.valueOf(r));
            return r;
        }
    }

    // ---------------- 收起 / 还原 ----------------

    private static final class Slot {
        final WeakReference<View> ref;
        final String name;
        /** 用来判断这一块还是不是原来那块内容（列表复用后会变）。null = 永不还原。 */
        final String probe;
        /**
         * 这一格被收起来时是不是「必须连点击一起断掉」的内容（导入本地书 / 推荐块）。
         * 收的时候算一次存下来：触摸拦截每次按下都要问一遍，不能再扫子树。
         */
        final boolean dead;
        final int height;
        final int visibility;
        final long at;

        Slot(View v, String name, String probe) {
            this.ref = new WeakReference<View>(v);
            this.name = name;
            this.probe = probe;
            this.dead = hasAnyWord(v, TOUCH_DEAD, 0);
            ViewGroup.LayoutParams p = v.getLayoutParams();
            this.height = p == null ? Integer.MIN_VALUE : p.height;
            this.visibility = v.getVisibility();
            this.at = System.currentTimeMillis();
        }
    }

    /**
     * 整块收起：INVISIBLE + 高度归零 + 当前边界压平。
     *
     * 为什么不用 GONE：GONE 的控件不参与布局，宿主留着的那圈旧边界会一直是「活的」。
     * 但只靠 INVISIBLE + 高度 0 也不够——列表是宿主自己管的，它下一次布局会把高度
     * 重新算回去（实测「导入本地书」那一格始终回到 711 高），所以点击还得靠
     * {@link ShelfTouch} 在事件层拦。
     * 这里做的是「视觉上先消失、布局上不留空」。
     */
    private static void collapse(View v, String name, String probe, boolean permanent) {
        if (v == null) {
            return;
        }
        try {
            if (v.getVisibility() != View.VISIBLE) {
                return;
            }
            synchronized (SLOTS) {
                SLOTS.add(new Slot(v, name, permanent ? null : probe));
            }
            v.setVisibility(View.INVISIBLE);
            ViewGroup.LayoutParams p = v.getLayoutParams();
            if (p != null && p.height != 0) {
                p.height = 0;
                v.setLayoutParams(p);
            }
            squash(v);
            Log.i("[净化] 已收起整块「" + name + "」");
        } catch (Throwable ignored) {
        }
    }

    /**
     * 把当前边界直接压成一条线。
     *
     * 只改 LayoutParams 是不够的：宿主可能在外部 suppressLayout / 冻结布局，
     * 那次 relayout 根本不会发生，View 的 getTop/getBottom 还是老样子，
     * 宿主按坐标找项（findChildViewUnder）就仍然能找到它 —— 这就是
     * 「看不见但点得动」的根因。这里直接把 frame 压掉，立刻生效。
     */
    private static void squash(View v) {
        try {
            if (v.getHeight() > 0) {
                v.layout(v.getLeft(), v.getTop(), v.getRight(), v.getTop());
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 列表复用保护：宿主把这个 View 拿去显示别的内容时，把它还原回原样，
     * 否则会出现「某一本书变成隐形格子」这种副作用。
     */
    private static void restoreReused() {
        synchronized (SLOTS) {
            for (int i = SLOTS.size() - 1; i >= 0; i--) {
                Slot s = SLOTS.get(i);
                View v = s.ref.get();
                if (v == null) {
                    SLOTS.remove(i);
                    continue;
                }
                if (s.probe == null) {
                    // 固定区块：宿主又把它显示出来了 / 高度被改回去了，就再收一次
                    try {
                        if (v.getVisibility() != View.INVISIBLE) {
                            v.setVisibility(View.INVISIBLE);
                        }
                        ViewGroup.LayoutParams p = v.getLayoutParams();
                        if (p != null && p.height != 0
                                && p.height != ViewGroup.LayoutParams.MATCH_PARENT) {
                            p.height = 0;
                            v.setLayoutParams(p);
                        }
                    } catch (Throwable ignored) {
                    }
                    continue;
                }
                if (System.currentTimeMillis() - s.at < 3000L) {
                    continue;
                }
                if (containsText(v, s.probe, 0)) {
                    continue;
                }
                try {
                    v.setVisibility(s.visibility);
                    ViewGroup.LayoutParams p = v.getLayoutParams();
                    if (p != null && s.height != Integer.MIN_VALUE) {
                        p.height = s.height;
                        v.setLayoutParams(p);
                    }
                } catch (Throwable ignored) {
                }
                SLOTS.remove(i);
                Log.i("[净化] 复用回收，已还原一块「" + s.name + "」");
            }
        }
    }

    /**
     * 这次按下是不是落在我们收起的那些格子上。
     * 判据和宿主一致：用它自己那圈边界算，所以不管宿主怎么找项都躲不开。
     */
    static boolean blocksTouch(MotionEvent e) {
        float x = e.getRawX();
        float y = e.getRawY();
        int[] loc = new int[2];
        synchronized (SLOTS) {
            for (int i = SLOTS.size() - 1; i >= 0; i--) {
                Slot s = SLOTS.get(i);
                if (!s.dead) {
                    continue;
                }
                View v = s.ref.get();
                if (v == null) {
                    continue;
                }
                try {
                    if (v.getVisibility() == View.VISIBLE) {
                        continue;
                    }
                } catch (Throwable ignored) {
                    continue;
                }
                // 高度取「收起来之前的那个高度」兜底：squash 把当前边界压平以后
                // getHeight() 会是 0，只按它算就漏判了（宿主下一次布局才把高度算回来）。
                int h = v.getHeight();
                if (h <= 0 && s.height > 0) {
                    h = s.height;
                }
                v.getLocationOnScreen(loc);
                if (x >= loc[0] && x <= loc[0] + v.getWidth()
                        && y >= loc[1] && y <= loc[1] + h) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasAnyWord(View v, String[] words, int depth) {
        if (depth > 10) {
            return false;
        }
        for (String w : words) {
            if (containsText(v, w, depth)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsText(View v, String key, int depth) {
        if (v == null || depth > 14) {
            return false;
        }
        if (v instanceof TextView) {
            CharSequence cs = ((TextView) v).getText();
            return cs != null && cs.toString().contains(key);
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            int n = g.getChildCount();
            for (int i = 0; i < n; i++) {
                if (containsText(g.getChildAt(i), key, depth + 1)) {
                    return true;
                }
            }
        }
        return false;
    }

    // ---------------- 小工具 ----------------

    private static String label(TextView tv) {
        CharSequence cs = tv.getText();
        return cs == null ? "" : cs.toString().trim();
    }

    /** 取一个节点里的短文案（只认 ≤4 个字，避免抓到正文标题）。 */
    private static String labelOf(View v) {
        String t = textIn(v, 0);
        if (t.length() == 0) {
            return "";
        }
        t = t.replace("\n", "").replace(" ", "").trim();
        return t.length() > 4 ? "" : t;
    }

    private static String textIn(View v, int depth) {
        if (v == null || depth > 3) {
            return "";
        }
        if (v instanceof TextView) {
            CharSequence cs = ((TextView) v).getText();
            return cs == null ? "" : cs.toString();
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            int n = g.getChildCount();
            for (int i = 0; i < n; i++) {
                String s = textIn(g.getChildAt(i), depth + 1);
                if (s.length() > 0) {
                    return s;
                }
            }
        }
        return "";
    }

    private static int screenW(View v) {
        View root = v.getRootView();
        int w = root == null ? 0 : root.getWidth();
        if (w <= 0 && v.getResources() != null) {
            w = v.getResources().getDisplayMetrics().widthPixels;
        }
        return w > 0 ? w : 1080;
    }

    private static int side(int real, int measured) {
        return real > 0 ? real : measured;
    }

    private static void hide(View v, String why) {
        if (v == null) {
            return;
        }
        try {
            if (v.getVisibility() != View.GONE) {
                v.setVisibility(View.GONE);
                Log.i("[净化] 已收起" + why);
            }
        } catch (Throwable ignored) {
        }
    }

    private static Activity activityOf(Context c) {
        Context cur = c;
        for (int i = 0; i < 8 && cur instanceof ContextWrapper; i++) {
            if (cur instanceof Activity) {
                return (Activity) cur;
            }
            cur = ((ContextWrapper) cur).getBaseContext();
        }
        return cur instanceof Activity ? (Activity) cur : null;
    }
}
