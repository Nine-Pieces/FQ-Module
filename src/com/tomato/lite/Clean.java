package com.tomato.lite.ui;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

import com.tomato.lite.api.Xp;
import com.tomato.lite.core.Log;
import com.tomato.lite.ui.bottom.BottomBar;
import com.tomato.lite.ui.entry.Entrances;
import com.tomato.lite.ui.shelf.ShelfTouch;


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
 * 3. 列表里的推广格（导入本地书 / 听书推广 / 底部推荐块）：先收起（不闪），紧接着
 *    从 adapter 的数据里真删（dropFromAdapter）。「导入本地书」那一格现在主要靠
 *    Entrances 从源头不追加 —— 实测宿主每次刷新书架都会把它重新加回来，在 adapter 这层
 *    删是下游堵，会拉锯；这里是宿主换版本、那个钩子对不上时的兜底。只有「下标对不上、分不清是不是书」
 *    的时候才停留在收起状态，这时靠 ShelfTouch 断掉点击，并记进 SLOTS：
 *    列表复用时要能还原，免得出现「隐形书格」。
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

    /**
     * 书籍详情页（阅读页里带封面那一屏）右上角的小字「听书」。
     * 实测 7.4.7.32：它装在 BookCoverPageToolBar 里，是普通的 TextView，
     * 同一组的另外几项（ux / divider / js1）本来就是 GONE，所以收掉它那一小块也就没了。
     */
    private static final String COVER_LISTEN = "听书";
    private static final String COVER_TOOLBAR = "BookCoverPageToolBar";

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
    private static WeakReference<Object> trimmedShelfAdapter;
    /** 频道标签栏那一行（SlidingTabLayout 里装标签的 LinearLayout），页删完后用它重建标签。 */
    private static WeakReference<ViewGroup> channelRow;
    /** 裁剪前的频道页总数：标签栏自己存的那几份列表按这个长度认。 */
    private static int channelTotal;
    private static WeakReference<ViewGroup> tabsQueued;
    private static WeakReference<ViewGroup> tabsFailed;
    private static boolean rebuildingTabs;
    /** 已经从数据源里删掉的列表格。同一格会按每个文字各进来一次，删一次就够。 */
    private static final WeakHashMap<View, Boolean> DROPPED = new WeakHashMap<View, Boolean>();
    /** 「删不掉」的原因只报一次，免得刷日志。 */
    private static final WeakHashMap<Object, Boolean> UNDROPPABLE = new WeakHashMap<Object, Boolean>();

    private Clean() {
    }

    // ================= 入口 =================
    public static void process(View root) {
        if (root == null) {
            return;
        }
        try {
            restoreReused();
            scan(root, 0);
            tuneMallHead(root);
        } catch (Throwable t) {
            Log.e("Clean.process", t);
        }
    }

    // ================= 书架：列表对齐 + 标签裁剪 =================

    /**
     * 书架顶部的 tab 行：只留「书架」「历史」。
     *
     * 「收藏」「圈子」两个页面从 pager 的 adapter 数据里真删 —— 只藏标签的话手指一划还是能到，
     * 页面和 Fragment 也照样创建。三个等长 List（页面 / 标题 / 类型）必须一起裁，
     * tab 行自己存的几份等长 List 也要裁，最后让宿主按新页数重建标签。
     */
    /** 书架 tab 里的书架页列表和历史页列表，类名都是 NestedBookshelfRecyclerview。 */
    private static void collectShelfLists(View v, List<View> out, int d) {
        if (v == null || d > 30) {
            return;
        }
        if (v instanceof ViewGroup
                && v.getClass().getName().toLowerCase().contains("bookshelfrecycler")) {
            out.add(v);
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                collectShelfLists(g.getChildAt(i), out, d + 1);
            }
        }
    }

    /**
     * 让历史页的列表和书架页的列表顶端对齐。
     *
     * 两个列表装在同一层，但历史页那个被宿主多压了 25px（约 7dp），两页第一行书卡就差了这么多。
     * 这里按实测坐标算差值把低的那个提上去；用 translationY 是因为两个列表的 padding 都是 0，
     * 改 padding 无从改起。算位置时先扣掉已加的平移，反复跑不会越移越远。
     */
    private static void alignShelfLists(View root) {
        List<View> lists = new ArrayList<View>();
        collectShelfLists(root, lists, 0);
        if (lists.size() < 2) {
            return;
        }
        int[] loc = new int[2];
        int base = Integer.MAX_VALUE;
        int[] raw = new int[lists.size()];
        for (int i = 0; i < lists.size(); i++) {
            View v = lists.get(i);
            v.getLocationOnScreen(loc);
            raw[i] = loc[1] - Math.round(v.getTranslationY());
            if (raw[i] > 0 && raw[i] < base) {
                base = raw[i];
            }
        }
        if (base == Integer.MAX_VALUE) {
            return;
        }
        for (int i = 0; i < lists.size(); i++) {
            View v = lists.get(i);
            float want = base - raw[i];
            if (Math.abs(v.getTranslationY() - want) > 0.5f) {
                v.setTranslationY(want);
                Log.i("[书架] 列表对齐：y " + raw[i] + " -> " + base
                        + "（平移 " + Math.round(want) + "px）");
            }
        }
    }

    private static void trimShelfTabs(ViewGroup tabs) {
        // 首帧先藏掉「收藏 / 圈子」标签：真删要改 adapter 数据、notify、再重建标签，
        // 中间会绘制一两帧旧标签，看着就是闪。INVISIBLE 只藏不删，不影响下面的真删。
        try {
            for (String name : new String[]{"收藏", "圈子"}) {
                TextView t = textDeep(tabs, name, 8);
                if (t != null && t.getVisibility() != View.INVISIBLE) {
                    t.setVisibility(View.INVISIBLE);
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Object pager = Xp.getObjectField(tabs, "V2");
            if (pager == null) {
                return;
            }
            Object ad = Xp.callMethod(pager, "getAdapter");
            if (ad == null) {
                return;
            }
            int count = (Integer) Xp.callMethod(ad, "getCount");
            List<?> titles = null;
            try {
                Object o = Xp.getObjectField(tabs, "f331102x1");
                if (o instanceof List) {
                    titles = (List<?>) o;
                }
            } catch (Throwable ignored) {
            }
            if (!hasTexts(titles, "书架", "收藏", "圈子") && !hasTexts(titles, "书架", "历史")) {
                titles = titleListOf(ad, count);
            }
            boolean full = hasTexts(titles, "书架", "收藏", "圈子");
            boolean already = hasTexts(titles, "书架", "历史");
            if (!full && !already) {
                // 不是书架页（比如书城的频道栏），不碰
                return;
            }
            // 确认是书架页后才抹平列表顶端：别的页面即使也有同名列表，也不能平移。
            try {
                alignShelfLists(tabs.getRootView());
            } catch (Throwable ignored) {
            }
            // 确认是书架页：顺手把右上角两个按钮换成「设置」（切 tab 不触发 resume，只能在这儿补）
            BottomBar.injectSettingsLabel(Sweeper.currentActivity());
            if (!full || (trimmedShelfAdapter != null && trimmedShelfAdapter.get() == ad)) {
                return;
            }
            if (count <= 2 || count > 6) {
                return;
            }
            final int keep = 2;
            boolean changed = false;
            for (java.lang.reflect.Field f : ad.getClass().getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())
                        || !List.class.isAssignableFrom(f.getType())) {
                    continue;
                }
                f.setAccessible(true);
                Object o = f.get(ad);
                if (!(o instanceof List) || ((List<?>) o).size() != count) {
                    continue;
                }
                trimList((List<?>) o, keep);
                changed = true;
            }
            // tab 行自己存的标题 / 角标 / 红点等，长度等于原页数的都裁到前两个
            for (java.lang.reflect.Field f : tabs.getClass().getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())
                        || !List.class.isAssignableFrom(f.getType())) {
                    continue;
                }
                f.setAccessible(true);
                Object o = f.get(tabs);
                if (!(o instanceof List) || ((List<?>) o).size() != count) {
                    continue;
                }
                trimList((List<?>) o, keep);
            }
            if (!changed) {
                return;
            }
            Xp.callMethod(ad, "notifyDataSetChanged");
            Xp.callMethod(pager, "requestLayout");
            Log.i("[书架] 已从页列表删除 收藏 / 圈子，只剩 书架 / 历史 两页");
            trimmedShelfAdapter = new WeakReference<Object>(ad);
            // 标签栏按新页数重建（宿主自己的 populate），不能在遍历过程中当场做
            final ViewGroup row = tabs;
            Sweeper.MAIN.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        Xp.callMethod(row, "n");
                    } catch (Throwable t) {
                        Log.w("[书架] 标签重建失败：" + t);
                    }
                }
            });
        } catch (Throwable t) {
            Log.w("[书架] 裁页失败：" + t);
        }
    }

    private static void trimList(List<?> l, int keep) {
        try {
            @SuppressWarnings("unchecked")
            List<Object> raw = (List<Object>) l;
            while (raw.size() > keep) {
                raw.remove(raw.size() - 1);
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean hasTexts(List<?> l, String... keys) {
        if (l == null) {
            return false;
        }
        for (String k : keys) {
            boolean hit = false;
            for (Object o : l) {
                if (o instanceof CharSequence && k.contentEquals((CharSequence) o)) {
                    hit = true;
                    break;
                }
            }
            if (!hit) {
                return false;
            }
        }
        return true;
    }

    private static List<?> titleListOf(Object ad, int count) {
        for (java.lang.reflect.Field f : ad.getClass().getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(f.getModifiers())
                    || !List.class.isAssignableFrom(f.getType())) {
                continue;
            }
            f.setAccessible(true);
            try {
                Object o = f.get(ad);
                if (!(o instanceof List) || ((List<?>) o).size() != count) {
                    continue;
                }
                for (Object e : (List<?>) o) {
                    if (e instanceof CharSequence) {
                        return (List<?>) o;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    // ================= 早收：进树即判（赶在第一帧之前） =================

    /**
     * addView 里不要直接扫整棵子树：页面构建时 addView 一秒能来几百次，
     * 每次都扫一遍会很卡。
     *
     * 但「先置脏标记、等下次绘制前再处理」会让横带先被量一次布局 —— 横带闪一帧，
     * 阅读页的「听」圆钮还会跟着底栏高度重新落位。所以这里先做一次轻量判定：
     * 新增的这块要是就是个「小容器 + 文案对得上」的横条，当场收掉（此刻还没测量，
     * 第一帧就不存在）；认不出才退回 preDraw / 定时扫描。
     */
    public static void onAdd(View any) {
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
        // 详情页右上角小字「听书」：自己是文字节点、或者工具条本身进树时，把里面那一项收掉。
        // 工具条是整体 inflate 出来的：文字节点先进树时它上面几层还没挂上，
        // 所以光认文字节点会漏，工具条进树时还要再过一遍它的子树。
        if (v instanceof TextView) {
            // 先比文字（便宜）再往上找工具条：addView 每秒几百次，文字节点占多数。
            if (COVER_LISTEN.contentEquals(((TextView) v).getText())
                    && inCoverToolbar(v)) {
                killView(v, "详情页右上角听书");
            }
            return;
        }
        if (!(v instanceof ViewGroup)) {
            return;
        }
        if (cn.endsWith(COVER_TOOLBAR)) {
            trimCoverToolbar((ViewGroup) v);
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

    private static boolean inCoverToolbar(View v) {
        return ancestorOf(v, COVER_TOOLBAR, 4) != null;
    }

    /** 详情页工具条进树：把里面那一项「听书」收掉。只看文字节点，不深。 */
    private static void trimCoverToolbar(View v) {
        if (v == null || v instanceof TextView) {
            if (v != null && COVER_LISTEN.equals(label((TextView) v))) {
                killView(v, "详情页右上角听书");
            }
            return;
        }
        if (!(v instanceof ViewGroup)) {
            return;
        }
        ViewGroup g = (ViewGroup) v;
        for (int i = 0; i < g.getChildCount(); i++) {
            trimCoverToolbar(g.getChildAt(i));
        }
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
        Log.i("[净化] 收起 " + why + "（" + shortName(v.getClass().getName()) + "）");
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
            synchronized (GONED) {
                GONED.put(v, Boolean.TRUE);
            }
            v.setVisibility(View.GONE);
        } catch (Throwable ignored) {
        }
    }

    /** 这一格是不是已经登记在「已收起」表里（宿主反复把它设回可见时会重复进来）。 */
    private static boolean slotted(View v) {
        synchronized (SLOTS) {
            for (int i = 0; i < SLOTS.size(); i++) {
                if (SLOTS.get(i).ref.get() == v) {
                    return true;
                }
            }
            return false;
        }
    }

    public static boolean isGoned(View v) {
        if (v == null) {
            return false;
        }
        synchronized (GONED) {
            return GONED.containsKey(v);
        }
    }

    /** 一眼就能认出来的横条：不需要宽高，只看这块容器里有哪几个短文案。 */
    // ================= 书架：横带 / 推广块 =================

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
        // 历史页顶部那排过滤 chip：全部 / 阅读 / 听书。
        // 实测（7.4.7.32）它装在独立的 ScrollHistoryTabLayout 里，里面只有这一条横向列表，
        // 整块收掉不会牵连下面的历史列表。这条认类名，不等文案齐了才动手。
        View histBar = ancestorByName(g, "ScrollHistoryTabLayout", 6);
        if (histBar != null) {
            collapseNow(histBar, "历史页过滤条");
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
            return;
        }
        // 历史页顶部那条：只有「筛选 + 编辑」。书架页那条含「今日听读」，已在上一条整条收掉。
        // 这里不能整块收：历史页的横栏和列表常常装在同一个 ViewGroup 里，
        // 整块收掉就是一整页白。只收「恰好包住这几个按钮、且不含列表」的那一层。
        if (all.contains("筛选") && all.contains("编辑")
                && !all.contains("今日听读") && !all.contains("书架")
                && !all.contains("历史") && !all.contains("收藏")) {
            collapseButtonRow(g, "历史页筛选编辑", "筛选", "编辑");
            return;
        }
        // 历史页顶部那排过滤 chip：全部 / 阅读 / 听书。
        // 认类名的规则已经在方法开头处理，这里不再重复。
    }

    /** 自己和祖先里第一个类名带 key 的 View（最多往上 up 层）。 */
    private static View ancestorByName(View v, String key, int up) {
        View cur = v;
        int guard = 0;
        while (cur != null && guard++ < up) {
            if (cur.getClass().getName().contains(key)) {
                return cur;
            }
            ViewParent p = cur.getParent();
            cur = (p instanceof View) ? (View) p : null;
        }
        return null;
    }

    /** 收掉一条按钮横栏；横栏和列表混在同一个容器里时，只收按钮各自那一组。 */
    private static void collapseButtonRow(ViewGroup g, String name, String... words) {
        if (words == null || words.length == 0) {
            return;
        }
        View[] nodes = new View[words.length];
        for (int i = 0; i < words.length; i++) {
            nodes[i] = textNode(g, words[i], 0);
            if (nodes[i] == null) {
                return;
            }
        }
        View row = nodes[0];
        for (int i = 1; i < nodes.length; i++) {
            row = commonAncestor(row, nodes[i], g);
            if (row == null) {
                return;
            }
        }
        if (isRow(row, g)) {
            collapseNow(row, name);
            return;
        }
        for (View n : nodes) {
            View grp = groupUnder(n, row);
            if (isRow(grp, g)) {
                collapseNow(grp, name);
            }
        }
    }

    /** 能不能当一条横栏收：子项不多、不是占满高度、里面没有列表。 */
    private static boolean isRow(View v, View root) {
        if (!(v instanceof ViewGroup) || v == root) {
            return false;
        }
        ViewGroup g = (ViewGroup) v;
        int n = g.getChildCount();
        if (n < 1 || n > 8) {
            return false;
        }
        try {
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp != null && lp.height == ViewGroup.LayoutParams.MATCH_PARENT) {
                return false;
            }
        } catch (Throwable ignored) {
        }
        return !hasList(v, 6);
    }

    /** 子树里有没有列表 / 滚动容器（含就说明不是一条横栏）。 */
    private static boolean hasList(View v, int depth) {
        if (v == null || depth < 0) {
            return false;
        }
        String c = v.getClass().getName();
        if (c.contains("RecyclerView") || c.contains("ListView") || c.contains("GridView")
                || c.contains("ViewPager") || c.contains("ScrollView") || c.contains("WebView")) {
            return true;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                if (hasList(g.getChildAt(i), depth - 1)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static TextView textNode(View v, String text, int depth) {
        if (v == null || depth > 6) {
            return null;
        }
        if (v instanceof TextView) {
            CharSequence cs = ((TextView) v).getText();
            if (cs != null && text.contentEquals(cs.toString().trim())) {
                return (TextView) v;
            }
            return null;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                TextView r = textNode(g.getChildAt(i), text, depth + 1);
                if (r != null) {
                    return r;
                }
            }
        }
        return null;
    }

    /** 最近公共祖先（不越过 root）。 */
    private static View commonAncestor(View a, View b, View root) {
        View cur = a;
        int guard = 0;
        while (cur != null && guard++ < 24) {
            if (cur != b && inside(cur, b)) {
                return cur;
            }
            if (cur == root) {
                break;
            }
            ViewParent p = cur.getParent();
            cur = (p instanceof View) ? (View) p : null;
        }
        return null;
    }

    private static boolean inside(View root, View target) {
        View cur = target;
        int guard = 0;
        while (cur != null && guard++ < 24) {
            if (cur == root) {
                return true;
            }
            ViewParent p = cur.getParent();
            cur = (p instanceof View) ? (View) p : null;
        }
        return false;
    }

    /** v 在 stop 下面的那一层子节点。 */
    private static View groupUnder(View v, View stop) {
        View cur = v;
        int guard = 0;
        while (cur != null && guard++ < 12) {
            ViewParent p = cur.getParent();
            if (p == stop) {
                return cur;
            }
            if (!(p instanceof View)) {
                return null;
            }
            cur = (View) p;
        }
        return null;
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
                // 同一块登记一次就够：宿主反复把它设回可见时会一再走到这里。
                if (slotted(v)) {
                    v.setVisibility(View.INVISIBLE);
                    squash(v);
                    return;
                }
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

    // ================= 预绘制与兜底扫描 =================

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
    public static void schedule(final View any) {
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
                if (v.getClass().getName().contains("SlidingTabLayout")) {
                    trimShelfTabs((ViewGroup) v);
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

    // ================= 书城顶部：顶栏摆位 =================

    /**
     * 书城顶栏的「摆位」：回一次书城就校准一次。
     *
     * 搜索行删掉之后这条路径不会再被 scan 命中（文案没了），但书架页的基准是
     * 后来才量到的，所以切回来时得再对一次；已经对过的量出来是 0，等于空跑。
     */
    private static void tuneMallHead(View root) {
        View box = byId(root, "c_w");
        View head = byId(root, "ij");
        View channel = byId(root, "h5");
        View inner = byId(root, "iox");
        if (box == null || channel == null || head == null || inner == null) {
            return;
        }
        final View page = head.getParent() instanceof View ? (View) head.getParent() : head;
        alignChannelToShelf(head, channel);
        int headH = targetHeadHeight(channel);
        boolean sized = false;
        if (headH > 0 && head.getHeight() != headH) {
            setHeight(box, headH);
            setHeight(head, headH);
            box.requestLayout();
            head.requestLayout();
            sized = true;
        }
        // 这个页面之前上提过：宿主可能把层的高度改回去了（切 tab / 回书城都会），
        // 按记住的上提量补一遍，位移和加高都是绝对值，重复执行没有副作用。
        View outer = null;
        int kuId = idOf(page, "ku_");
        if (kuId != 0) {
            outer = page.findViewById(kuId);
        }
        if (outer == null && inner.getParent() instanceof View) {
            outer = (View) inner.getParent();
        }
        Integer lift = outer == null ? null : LIFT.get(outer);
        if (lift != null) {
            if (Math.abs(outer.getTranslationY() + lift) > 1) {
                outer.setTranslationY(-lift);
            }
            growChain(inner, outer, lift);
            return;
        }
        // 没动浮层高度、内容也已经贴着浮层底：什么都没发生，直接收工（这条路径调用很频繁）。
        int[] cp = new int[2];
        inner.getLocationOnScreen(cp);
        int[] hp = new int[2];
        head.getLocationOnScreen(hp);
        if (!sized && cp[1] <= hp[1] + head.getHeight()) {
            return;
        }
        final View fHead = head;
        final View fInner = inner;
        final View fPage = page;
        final View fBox = box;
        final View fChannel = channel;
        head.postDelayed(new Runnable() {
            @Override
            public void run() {
                int[] c = new int[2];
                fInner.getLocationOnScreen(c);
                liftContent(fHead, fInner, fPage, c[1], 0);
            }
        }, 160);
    }

    // ================= 书城顶部：删掉搜索行 =================
    /** 压过顶部的页根，同一棵树只动一次。 */
    // （书城顶部不再用「处理过」标记，见 squeezeMallHead 里的说明）

    /**
     * 书城顶部：「搜索框 + 分类」整行真删，频道行（推荐 / 小说）顶到状态栏下，
     * 搜索行整行删除；删完手动把浮层压成一行，再把内容容器上提同样高度。
     *
     * 实测结构（7.4.7.32 / 1264x2780）：
     * <pre>
     *   ViewPager 页根 FrameLayout
     *     +- 内容容器 [0,427]-[1264,2570]   &lt;- 自带 427px 顶部空档（不是 padding）
     *     +- 顶部浮层 [0,140]-[1264,413]
     *          +- FrameLayout
     *               +- 搜索行 [140,301]（Compose 搜索框 + 「分类」）
     *               +- 频道行 [269,413]（推荐 / 小说）
     * </pre>
     * 浮层和内容是**叠着的兄弟**：上滑一屏后两者坐标都不动，所以只把搜索行收起时，
     * 内容未必会跟着上抬 —— 收起后等一帧实测，没抬再补，抬了就不动。
     */
    /**
     * 首帧之前先手隐藏，专治冷启动「闪一下再消失」。
     *
     * 真删要走数据层（删 adapter 的三份 List + notifyDataSetChanged + 重建标签），
     * 从文案落地到真正删掉之间会绘制一两帧，肉眼就是闪。这里在 setText 回调里
     * 先把对应的 View 设 INVISIBLE —— 只藏不删、不改变布局，后续的真删照常进行。
     */
    public static void hideShortTextEarly(TextView tv, String s) {
        if (tv == null || s == null) {
            return;
        }
        try {
            if ("分类".equals(s)) {
                // 往上找搜索行：里面有 ComposeView / EditText，且够宽够矮。
                // 不检查屏幕坐标（setText 时还没布局完），只看结构。
                View up = tv;
                for (int i = 0; i < 5 && up != null; i++) {
                    Object p = up.getParent();
                    if (!(p instanceof ViewGroup)) {
                        break;
                    }
                    ViewGroup g = (ViewGroup) p;
                    if (hasInput(g)) {
                        if (g.getVisibility() != View.INVISIBLE) {
                            g.setVisibility(View.INVISIBLE);
                            Log.i("[书城] 先手隐藏搜索行（等真删）");
                        }
                        return;
                    }
                    up = g;
                }
            } else if ("收藏".equals(s) || "圈子".equals(s)) {
                // 往上找 SlidingTabLayout，确认是书架那条（行里有「书架」）再藏，
                // 免得把阅读页底部的「发讨论 / 圈子」也误藏。
                View up = tv;
                for (int i = 0; i < 8 && up != null; i++) {
                    if (up.getClass().getName().contains("SlidingTabLayout")) {
                        if (hasText(up, "书架", 8)) {
                            if (tv.getVisibility() != View.INVISIBLE) {
                                tv.setVisibility(View.INVISIBLE);
                                Log.i("[书架] 先手隐藏「" + s + "」标签（等真删）");
                            }
                        }
                        return;
                    }
                    Object p = up.getParent();
                    up = p instanceof View ? (View) p : null;
                }
            }
        } catch (Throwable t) {
            Log.e("[净化] 先手隐藏失败", t);
        }
    }

    private static boolean squeezeMallHead(TextView cat) {
        String why = "找搜索行";
        boolean done = false;
        try {
            int screenW = cat.getRootView().getWidth();
            if (screenW <= 0) {
                return false;
            }
            // 1. 「分类」往上，第一个够宽又够矮的容器就是搜索行
            ViewGroup row = null;
            View up = cat;
            for (int i = 0; i < 5; i++) {
                Object p = up.getParent();
                if (!(p instanceof ViewGroup)) {
                    return false;
                }
                ViewGroup g = (ViewGroup) p;
                if (g.getWidth() >= screenW * 3 / 4 && g.getHeight() > 0
                        && g.getHeight() < dip(cat, 90)) {
                    row = g;
                    break;
                }
                up = g;
            }
            if (row == null || !hasInput(row)) {
                return false;
            }
            // 2. 搜索行的兄弟里得装着「推荐 / 小说」，否则不是书城顶部
            why = "找频道行";
            if (!(row.getParent() instanceof ViewGroup)) {
                return false;
            }
            ViewGroup box = (ViewGroup) row.getParent();
            ViewGroup channel = null;
            for (int i = 0; i < box.getChildCount(); i++) {
                View c = box.getChildAt(i);
                if (c != row && c instanceof ViewGroup
                        && hasText(c, "推荐", 0) && hasText(c, "小说", 0)) {
                    channel = (ViewGroup) c;
                    break;
                }
            }
            if (channel == null) {
                return false;
            }
            // 3. 浮层的父就是 ViewPager 页根，页根里另一个（最高的）子就是内容容器
            why = "找内容容器";
            if (!(box.getParent() instanceof ViewGroup)) {
                return false;
            }
            ViewGroup head = (ViewGroup) box.getParent();
            if (!(head.getParent() instanceof ViewGroup)) {
                return false;
            }
            ViewGroup page = (ViewGroup) head.getParent();
            View content = null;
            int best = 0;
            for (int i = 0; i < page.getChildCount(); i++) {
                View c = page.getChildAt(i);
                if (c == head || c.getWidth() < screenW * 3 / 4) {
                    continue;
                }
                if (c.getHeight() > best) {
                    best = c.getHeight();
                    content = c;
                }
            }
            if (content == null) {
                why = "页根里没有内容容器";
                return false;
            }
            // 页根是 BookMallCoordinatorLayout：一个全屏 FrameLayout 装内容，一个 AppBarLayout 是浮层。
            // 带 427px 顶部空档的是页面内容容器（宿主里 id 名就叫 iox），直接平移外面那层
            // 会把整页背景一起带走，所以要拿到里面这一层。
            View inner = null;
            int ioxId = idOf(page, "iox");
            if (ioxId != 0) {
                inner = page.findViewById(ioxId);
            }
            if (inner == null) {
                why = "找不到内容容器 iox";
                return false;
            }
            // 4. 先量位置。preDraw 那会儿布局可能还没完成，坐标全是 0，
            //    这时候动手会算出负的位移，白删一行且不再重试 —— 等下一轮。
            int[] loc = new int[2];
            inner.getLocationOnScreen(loc);
            int oldContentTop = loc[1];
            head.getLocationOnScreen(loc);
            int headTop = loc[1];
            if (headTop <= 0 || oldContentTop <= headTop
                    || oldContentTop - headTop < row.getHeight()) {
                // preDraw 时布局还没落定，坐标是 0（或还挤在一起）。过 500ms 再来一次。
                why = "坐标还没出来";
                // 首帧还没量完：先把搜索行藏掉，别让它闪一帧再消失，等下一轮再真删。
                if (row.getVisibility() != View.INVISIBLE) {
                    row.setVisibility(View.INVISIBLE);
                }
                schedule(head);
                return false;
            }
            // 不记「这个页面处理过了」：宿主下拉刷新/切频道会重新 inflate 顶部浮层，
            // 记了 page 就会把重建后的那一行漏掉（搜索框偷偷回来）。删掉 row 之后
            // 文本规则自然不会再命中，天然幂等；万一 rebuild 了也能重新收一遍。

            int rowH = row.getHeight();

            // 5. 整行真删（不是 GONE）：宿主不会为删掉的子项重算浮层高度，
            //    所以删完得手动把浮层压成一行，再让内容跟上。
            int chH = channel.getHeight();
            box.removeView(row);
            if (chH > 0) {
                setHeight(box, chH + box.getPaddingTop() + box.getPaddingBottom());
                setHeight(head, chH + head.getPaddingTop() + head.getPaddingBottom());
            }
            // 频道行本来被搜索行压着往下挪了一截，删完要顶回浮层最上面
            ViewGroup.LayoutParams clp = channel.getLayoutParams();
            if (clp instanceof ViewGroup.MarginLayoutParams
                    && ((ViewGroup.MarginLayoutParams) clp).topMargin > 0) {
                ((ViewGroup.MarginLayoutParams) clp).topMargin = 0;
                channel.setLayoutParams(clp);
            }
            injectSearchIcon(box, channel);
            box.requestLayout();
            head.requestLayout();

            final View fHead = head;
            final View fInner = inner;
            final View fChannel = channel;
            final View fBox = box;
            final int fOldTop = oldContentTop;
            final int fRowH = rowH;
            // 先让频道行落到「书架 / 历史」那条线上、浮层高度也照书架的来，
            // 等这两步重排完，再量浮层底去补内容（量早了拿到的是旧高度）。
            head.postDelayed(new Runnable() {
                @Override
                public void run() {
                    alignChannelToShelf(fHead, fChannel);
                    int headH = targetHeadHeight(fChannel);
                    if (headH > 0) {
                        setHeight(fBox, headH);
                        setHeight(fHead, headH);
                        fBox.requestLayout();
                        fHead.requestLayout();
                    }
                    fHead.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            liftContent(fHead, fInner, page, fOldTop, fRowH);
                        }
                    }, 140);
                }
            }, 60);
            done = true;
            return true;
        } catch (Throwable t) {
            Log.e("[书城] 顶部处理失败（" + why + "）", t);
            return false;
        } finally {
            if (!done) {
                mallWarn(why);
            }
        }
    }

    /** 在子树里找一段文字对应的 TextView（最多往下 8 层）。 */
    private static View findLabel(View v, String text) {
        if (v == null) {
            return null;
        }
        if (v instanceof TextView) {
            CharSequence cs = ((TextView) v).getText();
            if (cs != null && text.equals(cs.toString().trim())) {
                return v;
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            if (g.getChildCount() > 200) {
                return null;
            }
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = findLabel(g.getChildAt(i), text);
                if (r != null) {
                    return r;
                }
            }
        }
        return null;
    }

    /** 内容区里第一个 RecyclerView（类名判断忽略大小写，宿主叫 NestedBookshelfRecyclerview）。 */
    private static View firstRecycler(View v) {
        if (v == null) {
            return null;
        }
        if (v.getClass().getName().toLowerCase().contains("recyclerview")) {
            return v;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = firstRecycler(g.getChildAt(i));
                if (r != null) {
                    return r;
                }
            }
        }
        return null;
    }

    /** 书城右上角的搜索图标（替代被删掉的那一整行搜索框）。 */
    private static final String TAG_MALL_SEARCH = "fqmini_mall_search";

    /**
     * 在书城顶部浮层右上角放一个放大镜，点了进番茄自己的搜索页。
     *
     * 图标直接取宿主资源（fqreader_ic_search_entrance_dark / _light），跟原生一个画风；
     * 搜索页不用反射、不用猜参数，用宿主自己的路由 URI：dragon1967://search
     * （实测从书城点原搜索框，ActivityTaskManager 打出来的就是 dat=dragon1967://search/...）。
     */
    private static void injectSearchIcon(ViewGroup box, ViewGroup channel) {
        if (box == null) {
            return;
        }
        try {
            Context ctx = box.getContext();
            if (ctx == null || box.findViewWithTag(TAG_MALL_SEARCH) != null) {
                return;
            }
            ImageView icon = new ImageView(ctx);
            icon.setTag(TAG_MALL_SEARCH);
            icon.setImageResource(searchIcon(ctx));
            icon.setColorFilter(searchTint(ctx));
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setContentDescription("搜索");
            icon.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openSearch(v.getContext());
                }
            });
            int size = searchIconSize(box, channel);
            if (box instanceof FrameLayout) {
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
                // 底对齐：墨迹在控件里上下各留 13%，所以控件底边压到「汉字底 + 13%」就等于笔画底齐。
                lp.gravity = Gravity.END | Gravity.BOTTOM;
                // 右边距：19dp 是基准，+1px 让墨迹右边落在 1185，和书架「设置」的 1185 同一条线。
                lp.rightMargin = dip(box, 19) + 1;
                // 底对齐：标签是贴行底摆的，图标也贴浮层底。和书架页「设置」一样取底边：
                // 设置墨迹底 223，图标这里也压到 223（9dp 是实测基准，-4px 是量出来的差）。
                lp.bottomMargin = dip(box, 9) - 4;
                box.addView(icon, lp);
            } else {
                box.addView(icon, new ViewGroup.LayoutParams(size, size));
            }
            Log.i("[书城] 右上角已补搜索图标（" + Math.round(size / box.getResources()
                    .getDisplayMetrics().density * 10) / 10f + "dp）");
        } catch (Throwable t) {
            Log.e("[书城] 搜索图标注入失败", t);
        }
    }

    /**
     * 图标画多大：跟「推荐 / 小说」里**选中放大**的那一个一样高。
     *
     * 两个标签字号不同（选中的那个变大变黑），取较大的那个当基准。
     * axr 那颗放大镜是 87x87 的 webp，四周留了空白，墨迹只占控件约 74%，
     * 所以控件的边长要比字号再放大一点，墨迹才和汉字一样高（乘 1.15 是实测换算）。
     */
    private static int searchIconSize(View v, ViewGroup channel) {
        float ts = 0f;
        if (channel != null) {
            for (String t : CHANNEL_KEEP) {
                TextView tv = textDeep(channel, t, 0);
                if (tv != null && tv.getTextSize() > ts) {
                    ts = tv.getTextSize();
                }
            }
        }
        if (ts <= 0f) {
            ts = dip(v, 17);
        }
        int size = Math.round(ts * 1.3f);
        int lo = dip(v, 18);
        int hi = dip(v, 25);
        return Math.max(lo, Math.min(hi, size));
    }

    /**
     * 放大镜图标：直接用书架右上角那颗（drawable/axr），跟原生完全一致；
     * 取不到再退回「全局菜单」32 号、搜索入口，最后才用系统图标。
     */
    private static int searchIcon(Context ctx) {
        int night = ctx.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        // axr 就是书架右上角那颗放大镜（87x87、线条粗、颜色深），混淆名，取不到再退回其它候选。
        String[] want = night == Configuration.UI_MODE_NIGHT_YES
                ? new String[]{"axr", "fqreader_global_menu_search32_light",
                        "fqreader_ic_search_entrance_light"}
                : new String[]{"axr", "fqreader_global_menu_search32_dark",
                        "fqreader_ic_search_entrance_dark"};
        for (String name : want) {
            int id = ctx.getResources().getIdentifier(name, "drawable", "com.dragon.read");
            if (id != 0) {
                return id;
            }
        }
        return android.R.drawable.ic_menu_search;
    }

    /** 图标颜色：跟正文字色一个量级，别用默认那层浅灰。 */
    private static int searchTint(Context ctx) {
        int night = ctx.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return night == Configuration.UI_MODE_NIGHT_YES ? 0xFFE6E6E6 : 0xFF2B2B2B;
    }

    /** 打开番茄自己的搜索页（等价于点原来那行搜索框）。 */
    public static void openSearch(Context ctx) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("dragon1967://search"));
            i.setPackage("com.dragon.read");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Throwable t) {
            Log.e("[书城] 打开搜索页失败", t);
        }
    }

    /** 书城顶部没处理成的原因只报一次，免得每轮轮询刷屏。 */
    private static boolean mallWarned;

    private static void mallWarn(String why) {
        if (mallWarned) {
            return;
        }
        mallWarned = true;
        Log.i("[书城] 顶部暂不处理（" + why + "）");
    }

    /** 行里得有个输入类的控件，才认它是搜索行。 */
    private static boolean hasInput(View v) {
        if (v == null) {
            return false;
        }
        if (v instanceof android.widget.EditText) {
            return true;
        }
        String cn = v.getClass().getName();
        if (cn.contains("ComposeView") || cn.contains("EditText")) {
            return true;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                if (hasInput(g.getChildAt(i))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 子树里有没有这段文字（频道标签埋在滚动条里，得往下找深一点）。 */
    private static boolean hasText(View v, String want, int d) {
        if (v == null || d > 14) {
            return false;
        }
        if (v instanceof TextView && want.equals(label((TextView) v))) {
            return true;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                if (hasText(g.getChildAt(i), want, d + 1)) {
                    return true;
                }
            }
        }
        return false;
    }

    // ================= 书城顶部：对齐书架页 + 内容上提 =================
    /**
     * 书架页实测的基准（由 BottomBar 在书架页写入）：书架标签左上角、历史标签右边缘、tab 行高度。
     * 书城的「推荐 / 小说」直接照这几条摆，保证两个页面顶栏是同一个位置。
     * -1 表示还没去过书架页，用 dp / 旧实测值兜底。
     */
    public static int SHELF_TAB_LEFT = -1;
    public static int SHELF_TAB_TOP = -1;
    public static int SHELF_TAB_RIGHT = -1;
    public static int SHELF_ROW_H = -1;

    private static TextView tabTitle(View channel) {
        if (channel == null) {
            return null;
        }
        for (String t : CHANNEL_KEEP) {
            TextView tv = textDeep(channel, t, 0);
            if (tv != null) {
                return tv;
            }
        }
        return null;
    }

    /**
     * 深一点的文案查找：频道行的标签藏在「行 → 横滑 → 内层 Linear → 又一个容器 → TextView」
     * 里，textNode 只肯往下走 6 层，够不着，所以这里放到 14 层。
     */
    private static TextView textDeep(View v, String text, int depth) {
        if (v == null || depth > 14) {
            return null;
        }
        if (v instanceof TextView) {
            CharSequence cs = ((TextView) v).getText();
            return cs != null && text.contentEquals(cs.toString().trim()) ? (TextView) v : null;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                TextView r = textDeep(g.getChildAt(i), text, depth + 1);
                if (r != null) {
                    return r;
                }
            }
        }
        return null;
    }

    /**
     * 把「推荐 / 小说」摆到书架标签的位置（横向也一起对齐）。
     *
     * 【为什么不靠平移/内边距】
     * 这一行在宿主的 Toolbar 里，平移会被下一次排版冲掉（平移没落地还会反复累加，
     * 实测一度被顶到 -252px），给 SlidingTabLayout 加 padding 只会让内边距无限变大、
     * 文字纹丝不动。所以只改「绝对值」的布局参数，宿主不管排几次版结果都一样：
     *
     *  - 竖向：书城的标签行比书架多两处 —— 顶部多 14px 内边距、行内高 105 而书架 91。
     *    把这两处改回书架的规格，标签自然落在同一水平线上（标签是贴行底摆的）。
     *  - 横向：标签左边那 28px 是 tab 自己的 paddingLeft，两边一样，不用管；
     *    把 SlidingTabLayout 的 leftMargin 从 14 加到 28 就对齐了。
     */
    /** 已经钉过右边缘的小说 tab。 */
    private static final WeakHashMap<View, Boolean> RIGHT_PINNED = new WeakHashMap<View, Boolean>();

    /**
     * 把「小说」的右边缘钉在书架「历史」右边缘的位置。
     * 书架那个 tab 容器靠右锚定；书城的容器靠左锚定，选中变宽时右边会往右飘。
     * 目标值优先取书架页现场量到的「历史」右边缘（兼容不同分辨率 / 密度）；
     * 还没去过书架页时才退回 1264×2780 上的实测值 350。
     */
    private static void pinNovelRight(TextView second) {
        try {
            int[] loc = new int[2];
            second.getLocationOnScreen(loc);
            int right = loc[0] + second.getWidth();
            // 基准是「历史」控件的右缘（实测 350）。但「说」比「史」字形窄 5px，
            // 同样钉控件右缘时墨迹右会差 5px；再关掉 clip 后「小」左撇完整、整块
            // 比历史宽 2px。把目标右移 5px，让「小说」墨迹左右同时贴合「历史」。
            int target = (SHELF_TAB_RIGHT > 0 ? SHELF_TAB_RIGHT : 350) + 5;
            float cur = second.getTranslationX();
            float want = cur + (target - right);
            if (Math.abs(want - cur) > 1f) {
                second.setTranslationX(want);
            }
            // 右锚是靠 translationX 把整块往左推实现的；选中后字变宽，推出去的左半边
            // 会被父容器 clip 掉——「小」字最左那一撇被削成一条竖线。逐级关掉祖先的
            // clipChildren，让左撇完整画出来（右缘仍钉在 target，不影响四态对齐）。
            View p = second;
            for (int i = 0; i < 6 && p != null; i++) {
                Object o = p.getParent();
                if (!(o instanceof ViewGroup)) {
                    break;
                }
                ViewGroup g = (ViewGroup) o;
                if (g.getClipChildren()) {
                    g.setClipChildren(false);
                }
                p = g;
            }
        } catch (Throwable ignored) {
        }
    }

    private static void alignChannelToShelf(View head, View channel) {
        TextView tv = tabTitle(channel);

        if (tv == null) {
            return;
        }
        try {
            // 1) 浮层顶部的内边距去掉（书架那条 tab 行是贴着状态栏底下开始的）
            if (head != null && head.getPaddingTop() > 0) {
                head.setPadding(head.getPaddingLeft(), 0, head.getPaddingRight(),
                        head.getPaddingBottom());
                head.requestLayout();
                Log.i("[书城] 浮层顶部内边距 " + head.getPaddingTop() + " -> 0");
            }
            // 2) 找到标签所在的那条 SlidingTabLayout，把它里面的行高改回 26dp
            View strip = null;
            View cur = tv;
            for (int i = 0; i < 8 && cur != null; i++) {
                if (cur.getClass().getName().contains("SlidingTabLayout")) {
                    strip = cur;
                    break;
                }
                Object p = cur.getParent();
                cur = p instanceof View ? (View) p : null;
            }
            if (strip instanceof ViewGroup && ((ViewGroup) strip).getChildCount() > 0) {
                View inner = ((ViewGroup) strip).getChildAt(0);
                ViewGroup.LayoutParams lp = inner.getLayoutParams();
                // 26dp=91px 是书架那条 tab 行的高；再 +3px 是实测差：
                // 书城「推荐」墨迹 161..218、书架「书架」164..221，正好差 3px。
                // 标签在这行里是 gravity=BOTTOM 贴底摆的，行加高 3px 标签就整体下移 3px。
                int want = dip(channel, 26) + 3;
                if (lp != null && lp.height != want) {
                    lp.height = want;
                    inner.setLayoutParams(lp);
                    Log.i("[书城] 标签行高 " + inner.getHeight() + " -> " + want);
                }
                // 横向：8dp=28px，再 +1px 让「推荐」墨迹左边 59 挪到 60，和书架对齐。
                ViewGroup.LayoutParams slp = strip.getLayoutParams();
                if (slp instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams) slp;
                    int target = dip(channel, 8) + 1;
                    if (m.leftMargin != target) {
                        m.leftMargin = target;
                        strip.setLayoutParams(m);
                    }
                }
                // 4) 行高改小之后，宿主顺手把两个 tab 的间距也压了 7px（实测「小说」墨迹左边
                //    243 -> 237），而书架的间距是 68。这里按「起点对齐」补：补 9px 之后
                //    「小说」墨迹左边 = 246，与书架「历史」的 246 完全一致（两边间距都是 68）。
                //    用绝对位移：每次都 set 成同一个值，宿主重建标签会换新 View（位移归零）再被设回去，不累加。
                final TextView second = textDeep(channel, "小说", 0);
                if (second != null && second != tv) {
                    if (second.getTranslationY() != 1f) {
                        second.setTranslationY(1f);
                    }
                    pinNovelRight(second);
                    // 宿主切频道会改这个 tab 的宽度（选中变宽向左扩），改完 layout 时再钉一次，
                    // 否则右边会先飘出去再被下一轮巡检拉回来 —— 看着就是「小说往右闪一下」。
                    if (!RIGHT_PINNED.containsKey(second)) {
                        RIGHT_PINNED.put(second, Boolean.TRUE);
                        second.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                            @Override
                            public void onLayoutChange(View v, int l, int t, int r, int b,
                                                       int ol, int ot, int or, int ob) {
                                if (l != ol || r != or) {
                                    v.post(new Runnable() {
                                        @Override
                                        public void run() {
                                            pinNovelRight(second);
                                        }
                                    });
                                }
                            }
                        });
                    }
                }
            }
        } catch (Throwable t) {
            Log.e("[书城] 频道行对齐失败", t);
        }
    }

    /** 浮层压成多高：书架那条 tab 行多高就多高（没有基准时按 36dp，实测 126px）。 */
    private static int targetHeadHeight(View channel) {
        if (SHELF_ROW_H > 0) {
            return SHELF_ROW_H;
        }
        return channel == null ? 0 : dip(channel, 36);
    }

    /**
     * 浮层压矮之后把内容补上来。
     *
     * 宿主只会压矮浮层，不会动内容。把让出来的 delta 补回去：
     *  1) 用 translationY 把最外层内容容器（ku_）上移，列表和它的父层一个像素不动——
     *     只要动列表自己那层，宿主的「推荐榜 / 完本榜」切换条就会自己消失；
     *  2) 平移之后容器底边也跟着上移，屏幕底部会空出同高的一条，所以再从内容层
     *     一路往上到 ku_，逐层按「原始高度 + delta」加高（见 growChain）。
     */
    private static void liftContent(View head, View inner, View page, int oldContentTop, int rowH) {
        try {
            int[] hp = new int[2];
            head.getLocationOnScreen(hp);
            int[] cp = new int[2];
            inner.getLocationOnScreen(cp);
            int headBottom = hp[1] + head.getHeight();
            final int delta = cp[1] - headBottom;
            if (delta <= 0) {
                // 已经贴住了（每次页面里加控件都会调到这里，不算异常，明细级日志）
                Log.d("[书城] 内容已在浮层下面，不用上提（浮层底 " + headBottom + "）");
                return;
            }
            View outer = null;
            int kuId = idOf(page, "ku_");
            if (kuId != 0) {
                outer = page.findViewById(kuId);
            }
            if (outer == null) {
                outer = inner;
            }
            outer.setTranslationY(-delta);
            LIFT.put(outer, delta);
            growChain(inner, outer, delta);

            // 内容被顶上去之后，列表的滚动位置会跟着偏 delta，第一个 item
            // （「推荐榜 / 完本榜」那条就在它顶部）被滚到浮层底下。等布局落定再滚回顶部。
            final View fInner = inner;
            head.postDelayed(new Runnable() {
                @Override
                public void run() {
                    View rv = firstRecycler(fInner);
                    if (rv == null) {
                        return;
                    }
                    try {
                        rv.getClass().getMethod("scrollToPosition", int.class).invoke(rv, 0);
                    } catch (Throwable ignored) {
                    }
                    try {
                        rv.getClass().getMethod("scrollBy", int.class, int.class)
                                .invoke(rv, 0, -delta);
                    } catch (Throwable ignored) {
                    }
                }
            }, 260);
            // 上移之后宿主的「推荐榜 / 完本榜」偶尔会自己藏起来，找得到就恢复可见。
            head.postDelayed(new Runnable() {
                @Override
                public void run() {
                    View tab = findLabel(fInner, "推荐榜");
                    View cur = tab;
                    for (int i = 0; i < 6 && cur != null; i++) {
                        if (cur.getVisibility() != View.VISIBLE) {
                            cur.setVisibility(View.VISIBLE);
                        }
                        Object p = cur.getParent();
                        cur = p instanceof View ? (View) p : null;
                    }
                }
            }, 900);
            Log.i("[书城] 删除「搜索框 + 分类」：行高 " + rowH + "，浮层底 "
                    + headBottom + " -> 内容顶 " + (oldContentTop - delta) + "（上提 " + delta + "）");
        } catch (Throwable t) {
            Log.e("[书城] 内容上提失败", t);
        }
    }


    /** 已经上提过的外层容器 -> 上提量。宿主后来把层高改回去时，靠它补回来。 */
    private static final WeakHashMap<View, Integer> LIFT = new WeakHashMap<View, Integer>();

    /** 内容层被平移之前的原始高度（同一个 View 只记第一次）。 */
    private static final WeakHashMap<View, Integer> BASE_H = new WeakHashMap<View, Integer>();

    /**
     * 把内容层加高 delta，好让平移之后它的底边还停在原处（不然底部露出 delta 一条空白）。
     *
     * 高度写成「原始高度 + delta」而不是「当前高度 + delta」：这个页面会被反复重建/重扫，
     * 用当前高度加会越加越高。原始高度第一次进来时记下，之后都按它算。
     */
    private static boolean growToBase(View v, int delta) {
        if (v == null || delta <= 0) {
            return false;
        }
        Integer base;
        synchronized (BASE_H) {
            base = BASE_H.get(v);
            if (base == null) {
                base = v.getHeight();
                if (base <= 0) {
                    return false;
                }
                BASE_H.put(v, base);
            }
        }
        return setHeight(v, base + delta);
    }

    /**
     * 从内容层一路加高到 outer（含 outer），每层都按「原始高度 + delta」。
     *
     * 【为什么连铺满整屏的那两层也要加】
     * `ku_` 和它里面的全屏 ViewPager 都是整屏高（实测 2563）。整体上移 161px 之后，
     * 它们的「绘制底边」也跟着上移到 2402 —— 底下超出的内容会被这两层裁掉，
     * 屏幕上就出现 161px 空白（实测内容正好断在 2404/2402）。以前只加高「和内容层
     * 差不多高」的那几层，把这两层跳过了，所以底部空白一直在。加高它们只是让底边
     * 回到原处，顶边不动，多出来的部分落在窗口外/底栏下面，看不出来。
     */
    private static void growChain(View inner, View outer, int delta) {
        View cur = inner;
        int guard = 0;
        int n = 0;
        StringBuilder sb = new StringBuilder();
        while (cur != null && guard++ < 12) {
            if (growToBase(cur, delta)) {
                n++;
                sb.append(shortName(cur.getClass().getName())).append('(')
                        .append(cur.getHeight()).append(") ");
            }
            if (cur == outer) {
                break;
            }
            ViewParent p = cur.getParent();
            cur = (p instanceof View) ? (View) p : null;
        }
        if (n > 0) {
            Log.i("[书城] 底部补高 " + delta + "px，加高 " + n + " 层：" + sb.toString().trim());
        }
    }

    private static boolean setHeight(View v, int h) {
        try {
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp != null && h > 0 && lp.height != h) {
                lp.height = h;
                v.setLayoutParams(lp);
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** 按宿主的资源名取 View。 */
    private static View byId(View root, String name) {
        if (root == null) {
            return null;
        }
        int id = idOf(root, name);
        try {
            return id == 0 ? null : root.findViewById(id);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 按宿主的资源名取 id：版本固定，混淆名反而是最稳的锚点。 */
    private static int idOf(View v, String name) {
        try {
            return v.getResources().getIdentifier(name, "id", "com.dragon.read");
        } catch (Throwable t) {
            return 0;
        }
    }

    private static int dip(View v, int dp) {
        try {
            return Math.round(dp * v.getResources().getDisplayMetrics().density);
        } catch (Throwable t) {
            return dp * 3;
        }
    }

    // ================= 书城顶部频道行 =================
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
     * 这里**不能**自己 removeView：SlidingTabLayout 内部按子 View 下标算偏移，
     * 少一个就在 onPageScrolled 里对 null 取宽（实测直接 NPE 崩宿主）。
     * 正路是：页面从 adapter 里真删（见 trimChannel），再让宿主自己按页数重建标签
     * （见 rebuildChannelTabs），重建不出来才退到「不占位、不可点」。
     */
    private static void keepChannel(ViewGroup row) {
        // 页已经从数据源删过的话，让宿主按新的页数把标签重建一遍（只留前两个），
        // 重建不成功再退到下面的 GONE。
        channelRow = new WeakReference<ViewGroup>(row);
        rebuildChannelTabs();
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
            Object ad = Xp.callMethod(pager, "getAdapter");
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
            channelTotal = (Integer) Xp.callMethod(ad, "getCount");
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
                // 只裁「页数」那几份等长列表。adapter 里可能还有缓存 / 监听器之类
                // 长度不等于 getCount() 的 List，一并裁会误伤宿主数据。
                if (l.size() <= keep || l.size() != channelTotal) {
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
                Xp.callMethod(ad, "notifyDataSetChanged");
                Xp.callMethod(pager, "requestLayout");
                Log.i("[频道] 已从页列表删除 " + gone.toString().trim()
                        + "，只剩 推荐 / 小说 两页");
                rebuildChannelTabs();
            }
            trimmedAdapter = new WeakReference<Object>(ad);
        } catch (Throwable t) {
            Log.e("[频道] 删除频道失败", t);
        }
    }

    /**
     * 标签栏按页数重建：宿主的 n() 会先清空标签再加回「当前页数」个。
     * 页已经删到 2 个，重建出来就只有「推荐 / 小说」两个标签，被删的页连标签都不存在。
     *
     * 不能在 addView 的回调里当场做 —— 那时宿主可能正在往标签栏里加第 3 个标签，
     * 中途清空会崩。所以 post 到这一轮加完以后再做。
     */
    private static void rebuildChannelTabs() {
        final ViewGroup row = channelRow == null ? null : channelRow.get();
        if (row == null || trimmedAdapter == null || rebuildingTabs) {
            return;
        }
        if (row.getChildCount() <= CHANNEL_KEEP.length) {
            return;
        }
        if ((tabsQueued != null && tabsQueued.get() == row)
                || (tabsFailed != null && tabsFailed.get() == row)) {
            return;
        }
        tabsQueued = new WeakReference<ViewGroup>(row);
        row.post(new Runnable() {
            @Override
            public void run() {
                rebuildTabsNow(row);
            }
        });
    }

    private static void rebuildTabsNow(ViewGroup row) {
        rebuildingTabs = true;
        try {
            ViewParent p = row.getParent();
            if (!(p instanceof ViewGroup) || !p.getClass().getName().contains("SlidingTabLayout")) {
                Log.w("[频道] 标签行的父容器不是 SlidingTabLayout（行=" + shortName(row.getClass().getName())
                        + "，父=" + (p == null ? "null" : shortName(p.getClass().getName())) + "），不重建");
                return;
            }
            Object tabs = p;
            int keep = CHANNEL_KEEP.length;
            // 标签栏自己存的那几份（标题 / 角标 / 红点…），长度等于原页数的都裁到前 keep 个。
            // 必须全裁成功：只裁一份，宿主按下标取数据时会越界。
            ArrayList<Object[]> done = new ArrayList<Object[]>();
            boolean ok = true;
            for (java.lang.reflect.Field f : tabs.getClass().getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())
                        || !List.class.isAssignableFrom(f.getType())) {
                    continue;
                }
                f.setAccessible(true);
                Object o = f.get(tabs);
                if (!(o instanceof List) || ((List<?>) o).size() != channelTotal || channelTotal <= keep) {
                    continue;
                }
                try {
                    @SuppressWarnings("unchecked")
                    List<Object> raw = (List<Object>) o;
                    ArrayList<Object> tail = new ArrayList<Object>();
                    while (raw.size() > keep) {
                        tail.add(raw.remove(raw.size() - 1));
                    }
                    done.add(new Object[]{raw, tail});
                } catch (Throwable t) {
                    ok = false;
                    break;
                }
            }
            if (!ok) {
                for (Object[] d : done) {
                    @SuppressWarnings("unchecked")
                    List<Object> raw = (List<Object>) d[0];
                    List<?> tail = (List<?>) d[1];
                    for (int i = tail.size() - 1; i >= 0; i--) {
                        raw.add(tail.get(i));
                    }
                }
                tabsFailed = new WeakReference<ViewGroup>(row);
                Log.w("[频道] 标签栏的列表改不动，标签保持收起状态");
                return;
            }
            Xp.callMethod(tabs, "n");
            int n = row.getChildCount();
            if (n > keep) {
                tabsFailed = new WeakReference<ViewGroup>(row);
                Log.w("[频道] 标签重建后仍有 " + n + " 个，标签保持收起状态");
            } else {
                // 成功了就把「已排队」清掉：宿主哪天自己又把标签加满，还能再重建一次。
                tabsQueued = null;
                Log.i("[频道] 标签栏已重建，只剩 " + n + " 个标签");
            }
        } catch (Throwable t) {
            tabsFailed = new WeakReference<ViewGroup>(row);
            Log.w("[频道] 标签重建失败，标签保持收起状态：" + t);
        } finally {
            rebuildingTabs = false;
        }
    }


    // ================= 文字规则 =================
    private static void ruleText(TextView tv, String t) {
        // 阅读页底部那条：发讨论 / 圈子（书架 tab 上也有个「圈子」，靠 inReader 区分开）
        if (inReader(tv)) {
            for (String r : READER_ROW) {
                if (r.equals(t)) {
                    killBand(tv, r);
                    return;
                }
            }
            // 详情页右上角小字「听书」：只在工具条里认，别处的同名文字不动
            if (COVER_LISTEN.equals(t) && inCoverToolbar(tv)) {
                killView(tv, "详情页右上角听书");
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

        // 书城顶部：「搜索框 + 分类」整行删除，频道行上顶、内容跟着上抬（见 squeezeMallHead）。
        if ("分类".equals(t) && squeezeMallHead(tv)) {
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
                    dropFromAdapter(cell, c);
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
                    dropFromAdapter(cell, b);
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
     * 列表里的推广格：像频道页一样，直接从 adapter 的数据里删掉（这才是真删，
     * collapse 只是把它收成不可见）。
     *
     * 只在能确认「下标对得上、删的不是书」时才动手，否则保持「收起 + 断点击」：
     *  - adapter（连同它的宿主基类）里所有长度等于 getItemCount() 的 List 必须都能就地删，
     *    有一份删不了就全部不动 —— 少删一份，宿主按下标取数据会越界；
     *  - 宿主的项带类型号（getDataType）时只认类型号：必须是入口卡（10 加本地书 / 5 引导卡）；
     *    没有类型号的列表才退回「要删的不能是多数派」。
     */
    private static void dropFromAdapter(View cell, String why) {
        try {
            if (DROPPED.containsKey(cell)) {
                return;
            }
            // 实测 7.4.7.32：书架列表类名是 NestedBookshelfRecyclerview（小写 v），
            // 区分大小写会漏判，这里必须忽略大小写（漏了就是静默退回「只收起、不真删」）。
            ViewParent pv = cell.getParent();
            if (pv == null) {
                return;
            }
            if (!pv.getClass().getName().toLowerCase().contains("recyclerview")) {
                undroppable(pv, "这一格不在列表里");
                return;
            }
            Object ad = Xp.callMethod(pv, "getAdapter");
            if (ad == null || ad.getClass().getName().contains("Concat")) {
                return;
            }
            int pos = (Integer) Xp.callMethod(pv, "getChildAdapterPosition", cell);
            int count = (Integer) Xp.callMethod(ad, "getItemCount");
            if (pos < 0 || pos >= count || count <= 1) {
                return;
            }
            ArrayList<Object[]> cands = new ArrayList<Object[]>();
            for (Class<?> c = ad.getClass(); c != null && !c.getName().startsWith("android")
                    && !c.getName().startsWith("java."); c = c.getSuperclass()) {
                for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                    if (java.lang.reflect.Modifier.isStatic(f.getModifiers())
                            || !List.class.isAssignableFrom(f.getType())) {
                        continue;
                    }
                    f.setAccessible(true);
                    Object o = f.get(ad);
                    if (o instanceof List && ((List<?>) o).size() == count) {
                        cands.add(new Object[]{f, o});
                    }
                }
            }
            if (cands.isEmpty()) {
                undroppable(ad, "数据不在等长列表里");
                return;
            }
            List<?> first = (List<?>) cands.get(0)[1];
            Object victim = first.get(pos);
            if (victim == null) {
                undroppable(ad, "这个下标上是空的");
                return;
            }
            Integer vt = typeOf(victim);
            if (vt != null) {
                // 宿主给了类型号：只认类型号（书架的项全是同一个类，靠类型号区分书和入口卡）。
                if (!isEntranceType(vt)) {
                    undroppable(ad, "要删的不是入口卡 " + describe(cands, pos, count));
                    return;
                }
            } else {
                // 没有类型号：退回「多数派」判据 —— 要删的要是列表里的多数派，说明分不清，不动。
                int same = 0;
                for (Object e : first) {
                    if (e != null && e.getClass() == victim.getClass()) {
                        same++;
                    }
                }
                if (same * 2 > count) {
                    undroppable(ad, "要删的是多数派，分不清 " + describe(cands, pos, count));
                    return;
                }
            }
            ArrayList<Object[]> done = new ArrayList<Object[]>();
            boolean ok = true;
            for (Object[] c : cands) {
                try {
                    @SuppressWarnings("unchecked")
                    List<Object> raw = (List<Object>) c[1];
                    done.add(new Object[]{raw, raw.remove(pos)});
                } catch (Throwable t) {
                    ok = false;
                    break;
                }
            }
            if (!ok) {
                for (Object[] d : done) {
                    @SuppressWarnings("unchecked")
                    List<Object> raw = (List<Object>) d[0];
                    raw.add(pos, d[1]);
                }
                undroppable(ad, "列表不可修改");
                return;
            }
            DROPPED.put(cell, Boolean.TRUE);
            synchronized (SLOTS) {
                for (int i = SLOTS.size() - 1; i >= 0; i--) {
                    if (SLOTS.get(i).ref.get() == cell) {
                        SLOTS.remove(i);
                    }
                }
            }
            Xp.callMethod(ad, "notifyItemRemoved", pos);
            Log.i("[书架] 已从数据源删除「" + why + "」：" + shortName(victim.getClass().getName())
                    + "，列表剩 " + (count - 1) + " 项");
        } catch (Throwable t) {
            Log.d("[书架] 从数据源删除「" + why + "」失败：" + t);
        }
    }

    /** 宿主给这一项的类型号；宿主没有这个方法就返回 null（表示只能退回「多数派」判据）。 */
    private static Integer typeOf(Object item) {
        try {
            for (Class<?> c = item.getClass(); c != null; c = c.getSuperclass()) {
                for (java.lang.reflect.Method m : c.getDeclaredMethods()) {
                    if (m.getName().equals("getDataType") && m.getParameterTypes().length == 0) {
                        m.setAccessible(true);
                        Object r = m.invoke(item);
                        return r instanceof Integer ? (Integer) r : null;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * 这个类型号是不是「入口卡」。
     * 实测 7.4.7.32，书架的每一项是 BookshelfModelState，getDataType()：
     * 10 = 加本地书入口（createAddLocalBook），5 = 用户引导卡（BSUserGuideModel）；书是别的值。
     * 只有这两种才删 —— 下标万一错位也只会删失败，不会把一本书从列表里抹掉。
     */
    private static boolean isEntranceType(int t) {
        return t == 10 || t == 5;
    }

    /** 删不掉时的一行现场：每个候选列表叫什么、多长、各项的类型号。只跟着「删不掉」打一次。 */
    private static String describe(ArrayList<Object[]> cands, int pos, int count) {
        StringBuilder sb = new StringBuilder("{pos=").append(pos).append(" count=").append(count);
        for (Object[] c : cands) {
            java.lang.reflect.Field f = (java.lang.reflect.Field) c[0];
            List<?> l = (List<?>) c[1];
            sb.append(" | ").append(f.getName()).append('[').append(l.size()).append("] types=");
            Integer t;
            for (Object x : l) {
                t = x == null ? null : typeOf(x);
                sb.append(t == null ? "?" : String.valueOf(t)).append(',');
            }
        }
        return sb.append('}').toString();
    }

    private static void undroppable(Object ad, String why) {
        if (!UNDROPPABLE.containsKey(ad)) {
            UNDROPPABLE.put(ad, Boolean.TRUE);
            Log.i("[书架] 这类列表删不掉（" + why + "），保持收起：" + shortName(ad.getClass().getName()));
        }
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

    // ================= 收起 / 还原 =================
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
                // 同一块登记一次就够：宿主反复把它设回可见时会一再走到这里。
                if (slotted(v)) {
                    v.setVisibility(View.INVISIBLE);
                    squash(v);
                    return;
                }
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
    public static boolean blocksTouch(MotionEvent e) {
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

    // ================= 小工具 =================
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
