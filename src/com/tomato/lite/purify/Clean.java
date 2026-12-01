package com.tomato.lite.purify;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import com.tomato.lite.core.Log;

import static com.tomato.lite.tools.Kit.*;
import static com.tomato.lite.purify.Hide.*;
import static com.tomato.lite.ui.mall.MallHead.*;
import static com.tomato.lite.ui.mall.MallChannel.*;
import static com.tomato.lite.ui.shelf.ShelfClean.*;
import static com.tomato.lite.purify.TextRules.*;

/**
 * 页面净化入口：什么时候扫、扫到之后交给谁。
 * 
 * 具体规则按页面分在 mall / shelf / rule 三个包里，这里只留「机制」：
 *   1. 进树即判（onAdd）——趁还没测量就把该收的收掉，第一帧就不存在；
 *   2. 预绘制（OnPreDraw）——认不出的等量完再来一遍；
 *   3. 整页扫描（scan）——切页 / 轮询时的兜底。
 */
public final class Clean {

    private Clean() {
    }

    /**
     * 书籍详情页（阅读页里带封面那一屏）右上角的小字「听书」。
     * 实测 7.4.7.32：它装在 BookCoverPageToolBar 里，是普通的 TextView，
     * 同一组的另外几项（ux / divider / js1）本来就是 GONE，所以收掉它那一小块也就没了。
     */
    public static final String COVER_LISTEN = "听书";

    private static final String COVER_TOOLBAR = "BookCoverPageToolBar";

    private static WeakReference<View> preRoot;

    private static boolean dirty;

    private static boolean pending;

    private static final String ENTRY_PKG = "com.dragon.read.social.pagehelper.reader.helper.";

    public static final String ENTRY_BOX = ENTRY_PKG + "ReaderFansClubEntryHelper$b";

    /** 容器里要留的那一项：类名没混淆，直接认。 */
    public static final String KEEP_IN_BOX = "AddBookShelfView";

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

    // ================= 先手隐藏（赶在真删之前） =================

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

    // ================= 进树即判 =================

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

    public static boolean inCoverToolbar(View v) {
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

    public static void scan(View v, int depth) {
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

}
