package com.tomato.lite;

import android.app.Activity;
import android.content.Context;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewGroup.MarginLayoutParams;
import android.view.ViewParent;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * 底栏：只留「书架」「书城」，并在书架顶部「圈子」右侧补一个「设置」。
 *
 * 【为什么不再依赖宿主的方法】
 * 1.2.0 掐了 UIServiceImpl#hasVideoTab / hasVideoFeedTab / providerPolarisMainTabButton，
 * 这三个方法在 7.4.7.32 上确实存在、也确实返回了 false，但底栏照样显示「短剧」「赚钱」——
 * 说明这三个开关在这版已经不控制底栏可见性了。所以改成**只看视图树**：
 *
 *   底栏容器：一个直接子项数 3~9 的容器，且其中 ≥3 个子项的文字落在
 *            {书城, 书架, 短剧, 赚钱, 我的} 里 → 认定为底栏。
 *   书架 tab 行：一个直接子项数 ≥3 的容器，且其中 ≥3 个子项的文案落在
 *            {书架, 历史, 收藏, 圈子, …} 里 → 认定为书架顶部 tab 行。
 *
 * 触发点用 TextView#setText（文案落地那一瞬间），再加 ViewGroup#addView 兜一层，
 * 最后保留 resume 时的整页扫描兜底。三个触发点互相独立，坏一个不至于全哑。
 *
 * 【收掉「我的」的坑】
 * 如果收掉的那一项正被选中，页面会卡住，所以收之前先把选中项切到「书城」。
 */
public final class BottomBar {

    static final String TAG_SETTINGS = "fqmini_settings";

    private static final String CIRCLE = "圈子";

    /** 底栏要保留的 tab。 */
    private static final String[] KEEP = {"书架", "书城"};

    /** 底栏要收掉的 tab。 */
    private static final String[] HIDE = {"短剧", "赚钱", "我的", "个人中心", "福利", "商城", "直播", "游戏"};

    /** 认定「这是底栏」用的文案池。 */
    private static final String[] BAR_WORDS = {"书城", "书架", "短剧", "赚钱", "我的", "视频", "福利"};

    /** 认定「这是书架顶部 tab 行」用的文案池。 */
    private static final String[] SHELF_TABS = {
            "书架", "历史", "收藏", "圈子", "关注", "推荐", "精选", "出版", "听书", "分类", "完结", "榜单"
    };

    private BottomBar() {
    }

    static void install(ClassLoader cl) {
        hookUiService(cl);
    }

    /**
     * 底栏 / 设置入口的「文案落地」处理。
     *
     * 【为什么不在自己这里挂 setText】
     * Xposed 的 hookAllMethods 对同一个方法重复挂钩是**覆盖**而不是叠加：
     * 1.3.x 里这里挂了一次 TextView#setText，把 Sweeper 那个去广告的文案钩子顶掉了，
     * 结果就是底栏生效了、去浮层却全哑了。所以统一由 Sweeper 那一个钩子分发过来。
     *
     * @return true 表示这条文案已经归底栏处理，Sweeper 不用再按广告规则判断
     */
    static boolean onShortText(final TextView tv, String s) {
        if (tv == null || s == null || s.length() == 0 || s.length() > 4) {
            return false;
        }
        if (CIRCLE.equals(s)) {
            // 「圈子」这个 tab 会被书架裁页逻辑整页删掉，不再在它右边补「设置」；
            // 「设置」已经挪到书架右上角（见 injectSettingsLabel）。
            return false;
        }
        if (!isHide(s)) {
            return false;
        }
        if (Config.on(Config.K_BOTTOM)) {
            tv.post(new Runnable() {
                @Override
                public void run() {
                    hideItem(tv);
                }
            });
        }
        return true;
    }

    /** 宿主自带的三件套：有些版本确实管用，留着不亏（不生效也不会崩）。 */
    private static void hookUiService(ClassLoader cl) {
        Class<?> ui = Host.cls(cl, "com.dragon.read.component.biz.impl.service.UIServiceImpl");
        if (ui == null) {
            Host.miss("UIServiceImpl（底栏 tab 开关）");
            return;
        }
        Host.hookBool(ui, "hasVideoTab", false, Config.K_BOTTOM);
        Host.hookBool(ui, "hasVideoFeedTab", false, Config.K_BOTTOM);
        Host.hookBool(ui, "providerPolarisMainTabButton", false, Config.K_BOTTOM);
    }

    /**
     * 视图插进树里的那一刻顺手检查：这个容器是不是刚变成底栏。
     * 同样由 Sweeper 那一个 addView 钩子分发过来（重复挂钩会互相覆盖）。
     */
    static void onAddView(View v) {
        if (!Config.on(Config.K_BOTTOM)) {
            return;
        }
        if (!(v instanceof ViewGroup)) {
            return;
        }
        final ViewGroup g = (ViewGroup) v;
        int n = g.getChildCount();
        if (n < 3 || n > 9) {
            return;
        }
        // 列表里的一格（含列表行、行里的三栏布局）不可能是底栏，
        // 这里先挡掉，否则每加一行条目都会往主线程排一次任务。
        if (insideList(g)) {
            return;
        }
        g.post(new Runnable() {
            @Override
            public void run() {
                if (isBar(g)) {
                    hideInBar(g, "插入");
                }
            }
        });
    }

    /** 这个容器是不是在 RecyclerView / ListView 里（判断统一放在 Sweeper，类名忽略大小写）。 */
    private static boolean insideList(View v) {
        return Sweeper.insideList(v, 6);
    }

    // ---------------- 收掉 tab ----------------

    /** 收到某一行是底栏之后，逐个子项判断要不要收。 */
    private static void hideInBar(ViewGroup bar, String why) {
        List<View> victims = new ArrayList<View>();
        List<String> names = new ArrayList<String>();
        int alive = 0;
        int n = bar.getChildCount();
        for (int i = 0; i < n; i++) {
            View child = bar.getChildAt(i);
            if (child == null) {
                continue;
            }
            String label = labelOf(child);
            if (label.length() == 0) {
                continue;
            }
            boolean gone = child.getVisibility() == View.GONE;
            if (!gone) {
                alive++;
            }
            if (isKeep(label) || !isHide(label)) {
                continue;
            }
            if (!gone) {
                victims.add(child);
                names.add(label);
            }
        }
        if (victims.isEmpty()) {
            return;
        }
        // 别把底栏收成 0 项，否则人就被锁在当前页了
        if (alive - victims.size() < 1) {
            Log.w("[底栏] 可保留项不足（当前 " + alive + " 项，要收 " + victims.size() + " 项），本次不隐藏");
            return;
        }
        for (View v : victims) {
            if (isSelected(v)) {
                switchTo(bar, "书城");
                break;
            }
        }
        for (View v : victims) {
            try {
                v.setVisibility(View.GONE);
            } catch (Throwable ignored) {
            }
        }
        Log.i("[底栏] 已隐藏 " + join(names) + "（" + why + "，剩余 " + (alive - victims.size()) + " 项）");
    }

    /** 从任意 tab 文字往上找底栏容器，找到就收。 */
    private static void hideItem(TextView tv) {
        ViewGroup bar = barOf(tv);
        if (bar == null) {
            return;
        }
        hideInBar(bar, "文案落地");
    }

    /** 往上找「装着 ≥3 个底栏文案子项」的容器。 */
    private static ViewGroup barOf(View v) {
        ViewParent p = v.getParent();
        for (int depth = 0; depth < 5 && p instanceof ViewGroup; depth++) {
            ViewGroup g = (ViewGroup) p;
            if (isBar(g)) {
                return g;
            }
            p = g.getParent();
        }
        return null;
    }

    /** 一个容器是不是底栏：直接子项 3~9 个，其中 ≥3 个的文字落在 BAR_WORDS。 */
    static boolean isBar(ViewGroup g) {
        int n = g.getChildCount();
        if (n < 3 || n > 9) {
            return false;
        }
        int hits = 0;
        for (int i = 0; i < n; i++) {
            String label = labelOf(g.getChildAt(i));
            if (label.length() == 0) {
                continue;
            }
            if (matches(label, BAR_WORDS)) {
                hits++;
            }
        }
        return hits >= 3;
    }

    /** 兼容 1.2.0 的类名判断（Sweeper 那边还会用到）。 */
    static boolean isBar(String cls) {
        if (cls == null) {
            return false;
        }
        String c = cls.toLowerCase();
        return c.contains("bottomtabbarlayout") || c.contains("bottomtabframelayout")
                || c.contains("mainbottomtab");
    }

    /**
     * resume 时的整页兜底：按文案找底栏收 tab，顺便补「设置」。
     * Sweeper 每轮清扫都会调这两个，留作最后一道保险。
     */
    static void applyBar(View barView, View root) {
        if (!Config.on(Config.K_BOTTOM)) {
            return;
        }
        if (barView instanceof ViewGroup && isBar((ViewGroup) barView)) {
            hideInBar((ViewGroup) barView, "清扫");
            return;
        }
        if (root == null) {
            return;
        }
        ViewGroup g = barOfText(root, "书城");
        if (g == null) {
            g = barOfText(root, "书架");
        }
        if (g != null) {
            hideInBar(g, "清扫");
        }
    }

    /** 在整棵树里找某个文案，再往上找它所在的底栏。 */
    private static ViewGroup barOfText(View root, String text) {
        TextView tv = findText(root, text, 0);
        return tv == null ? null : barOf(tv);
    }

    // ---------------- 「圈子」右侧注入「设置」 ----------------

    /** 已经注入过的那一行 / 那个「设置」，用来跳过整树找「圈子」。 */
    private static WeakReference<ViewGroup> injectedRow;
    private static WeakReference<View> injectedLabel;

    /** Sweeper 的整页兜底入口：找到书架 tab 行，把右上角的按钮换成「设置」。 */
    static void injectSettingsLabel(Activity a) {
        if (a == null || a.isFinishing() || !Config.on(Config.K_ENTRY)) {
            return;
        }
        // 已经注入过、而且还挂在原来的容器里，就不用再整树找。
        View label = injectedLabel == null ? null : injectedLabel.get();
        if (label != null && label.getParent() != null) {
            return;
        }
        ViewGroup decor;
        try {
            decor = (ViewGroup) a.getWindow().getDecorView();
        } catch (Throwable t) {
            return;
        }
        if (decor == null) {
            return;
        }
        // 只在书架页做：找到带「书架 / 历史」两个标签的 tab 行，它的父容器里就有右上角那组图标。
        ViewGroup tabs = findShelfTabs(decor, 0);
        if (tabs == null) {
            return;
        }
        ViewParent p = tabs.getParent();
        if (!(p instanceof ViewGroup)) {
            return;
        }
        ViewGroup box = iconBoxIn((ViewGroup) p);
        if (box == null) {
            return;
        }
        injectTopRight(box, tabs);
        recordShelfMetrics(tabs);
    }

    /**
     * 「设置」的竖向位置：和「书架 / 历史」**底对齐**。
     *
     * 汉字都坐在基线上，所以「底对齐」= 基线对齐。这里挑字号和「设置」最接近的那个标签
     * （「设置」抄的是未选中态的字号，也就是「历史」那个）当基准，按基线差平移一次。
     */
    private static void alignLabelBaseline(TextView label, ViewGroup tabs) {
        if (label == null || tabs == null) {
            return;
        }
        try {
            TextView ref = null;
            float best = Float.MAX_VALUE;
            for (String s : new String[]{"书架", "历史"}) {
                TextView t = findText(tabs, s, 0);
                if (t == null || t.getHeight() <= 0) {
                    continue;
                }
                float d = Math.abs(t.getTextSize() - label.getTextSize());
                if (d < best) {
                    best = d;
                    ref = t;
                }
            }
            if (ref == null) {
                return;
            }
            int[] rl = new int[2];
            ref.getLocationOnScreen(rl);
            int[] ll = new int[2];
            label.getLocationOnScreen(ll);
            int dy = (rl[1] + ref.getBaseline()) - (ll[1] + label.getBaseline());
            if (dy != 0) {
                label.setTranslationY(label.getTranslationY() + dy);
                Log.i("[设置] 与「" + ref.getText() + "」底对齐：" + dy + "px");
            }
        } catch (Throwable t) {
            Log.e("[设置] 底对齐失败", t);
        }
    }

    /**
     * 把书架页顶栏的基准量出来交给书城用：标签「书架」的左上角、tab 行高度。
     * 书城的「推荐 / 小说」就照这组数摆，两个页面顶栏才会在同一水平线上。
     */
    private static void recordShelfMetrics(ViewGroup tabs) {
        try {
            TextView t = findText(tabs, "书架", 0);
            if (t == null) {
                return;
            }
            int[] p = new int[2];
            t.getLocationOnScreen(p);
            if (p[1] <= 0) {
                return;
            }
            View root = t.getRootView();
            int sw = root.getWidth();
            // tab 行：往上找到第一个铺满屏宽、高度不到屏幕三分之一的容器
            View cur = tabs;
            for (int i = 0; i < 4 && cur != null; i++) {
                ViewParent vp = cur.getParent();
                if (!(vp instanceof View)) {
                    break;
                }
                cur = (View) vp;
                if (cur.getWidth() >= sw && cur.getHeight() > 0
                        && cur.getHeight() < root.getHeight() / 3) {
                    Clean.SHELF_ROW_H = cur.getHeight();
                    break;
                }
            }
            Clean.SHELF_TAB_LEFT = p[0];
            Clean.SHELF_TAB_TOP = p[1];
            // 「历史」是右锚定的那个标签：量它右边给书城「小说」当右锚目标。
            // 这样换分辨率 / 密度时不用再改 350 这个写死的实测值。
            TextView hist = findText(tabs, "历史", 0);
            if (hist != null && hist.getWidth() > 0) {
                int[] hr = new int[2];
                hist.getLocationOnScreen(hr);
                if (hr[0] > 0) {
                    Clean.SHELF_TAB_RIGHT = hr[0] + hist.getWidth();
                }
            }
            Log.i("[书架] 顶栏基准：标签 " + p[0] + "," + p[1]
                    + "，历史右边 " + Clean.SHELF_TAB_RIGHT + "，行高 " + Clean.SHELF_ROW_H);
        } catch (Throwable ignored) {
        }
    }

    /** 找书架页那条 tab 行（含「书架」「历史」两个标签的 SlidingTabLayout）。 */
    private static ViewGroup findShelfTabs(View v, int depth) {
        if (v == null || depth > 40) {
            return null;
        }
        if (v.getClass().getName().contains("SlidingTabLayout")) {
            if (hasText(v, "书架", 8) && hasText(v, "历史", 8)) {
                return (ViewGroup) v;
            }
            // 裁过页之后标签只剩两个，也可以从 tab 自己的标题表认出来
            try {
                Object o = XposedHelpers.getObjectField(v, "f331102x1");
                if (o instanceof List) {
                    for (Object e : (List<?>) o) {
                        if (e instanceof CharSequence && "书架".contentEquals((CharSequence) e)) {
                            return (ViewGroup) v;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                ViewGroup r = findShelfTabs(g.getChildAt(i), depth + 1);
                if (r != null) {
                    return r;
                }
            }
        }
        return null;
    }

    private static boolean hasText(View v, String s, int depth) {
        if (v == null || depth < 0) {
            return false;
        }
        if (v instanceof TextView) {
            CharSequence cs = ((TextView) v).getText();
            return cs != null && s.contentEquals(cs.toString().trim());
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                if (hasText(g.getChildAt(i), s, depth - 1)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 右上角那一组：只装图标的 LinearLayout（搜索 + 更多），或者已经被我们换成「设置」的那个。 */
    private static ViewGroup iconBoxIn(ViewGroup parent) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            View c = parent.getChildAt(i);
            if (!(c instanceof LinearLayout)) {
                continue;
            }
            ViewGroup g = (ViewGroup) c;
            if (g.findViewWithTag(TAG_SETTINGS) != null) {
                return g;
            }
            int icons = 0;
            boolean onlyIcons = g.getChildCount() > 0;
            for (int j = 0; j < g.getChildCount(); j++) {
                if (g.getChildAt(j) instanceof ImageView) {
                    icons++;
                } else {
                    onlyIcons = false;
                }
            }
            if (onlyIcons && icons >= 2) {
                return g;
            }
        }
        return null;
    }

    /**
     * 书卡网格左右两侧到屏幕的距离，用来把「设置」摆到跟书卡右边缘齐。
     *
     * 这两个数是宿主的固定 dp：左 16dp、右 22dp。1264px 宽 / 3.5 密度下实测是 56px / 77px，
     * 反复量了 200 多行像素都是这个值。之前现场去量 RecyclerView 的子 View，结果在 42~98 之间
     * 乱跳（卡片里「连载」角标、背景层都比封面更靠外），反而更不准，所以直接写死。
     */
    private static int[] cardGaps(View root, int screenW) {
        Context ctx = root.getContext();
        return new int[]{dp(ctx, 16), dp(ctx, 22)};
    }

    /** 把那两个图标真删掉，原位放「设置」。 */
    private static boolean injectTopRight(ViewGroup box, ViewGroup tabs) {
        try {
            // 原图标的右边距先记下来：新加的「设置」要贴着原来的位置，不能顶到屏幕边上。
            int gap = box.getPaddingRight();
            for (int i = 0; i < box.getChildCount(); i++) {
                View c = box.getChildAt(i);
                if (c instanceof ImageView) {
                    ViewGroup.LayoutParams lp = c.getLayoutParams();
                    if (lp instanceof MarginLayoutParams) {
                        gap += ((MarginLayoutParams) lp).rightMargin;
                    }
                }
            }
            if (gap < dp(box.getContext(), 16)) {
                gap = dp(box.getContext(), 16);
            }
            for (int i = box.getChildCount() - 1; i >= 0; i--) {
                View c = box.getChildAt(i);
                if (c instanceof ImageView) {
                    box.removeView(c);
                }
            }
            if (box.findViewWithTag(TAG_SETTINGS) != null) {
                return true;
            }
            Context ctx = box.getContext();
            if (ctx == null) {
                return false;
            }
            TextView label = new TextView(ctx);
            label.setTag(TAG_SETTINGS);
            label.setText("设置");
            label.setSingleLine(true);
            copyTabStyle(label, tabs);
            // 左留一点视觉呼吸，右边留出和原图标一样的边距。
            label.setPadding(dp(ctx, 8), 0, gap, 0);
            label.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    HostSettings.open(v.getContext());
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
            lp.gravity = Gravity.CENTER_VERTICAL | Gravity.END;
            box.addView(label, lp);
            injectedLabel = new WeakReference<View>(label);
            // 容器自己离屏幕右边还有一段距离，光靠 padding 猜不准。等它自己量完，
            // 按「文字右边缘和底下书卡的右边缘对齐」反算一次。
            final TextView target = label;
            final ViewGroup fTabs = tabs;
            label.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        alignLabelBaseline(target, fTabs);
                        View root = target.getRootView();
                        int sw = root.getWidth();
                        Context c = target.getContext();
                        int[] gaps = cardGaps(root, sw);
                        int[] loc = new int[2];
                        target.getLocationOnScreen(loc);
                        int viewRightGap = sw - (loc[0] + target.getWidth());
                        // 中文字形在字框里左右各带一点留白：View 右边缘明明和书卡齐了，
                        // 笔画看着还是往里缩了 4px 左右（左边「书架」缩得更明显）。
                        // 想让笔画真的贴到书卡边缘，得把右侧那层留白也扣掉。
                        int bearing = 0;
                        try {
                            Paint pt = target.getPaint();
                            String s = target.getText() == null ? "" : target.getText().toString();
                            float adv = pt.measureText(s);
                            Rect b = new Rect();
                            pt.getTextBounds(s, 0, s.length(), b);
                            bearing = Math.round(adv - b.right);
                            if (bearing < 0 || bearing > dp(c, 4)) {
                                bearing = 0;
                            }
                        } catch (Throwable ignored) {
                        }
                        int p = gaps[1] - viewRightGap - bearing;
                        if (p < 0) {
                            p = 0;
                        }
                        if (Math.abs(p - target.getPaddingRight()) > 1) {
                            target.setPadding(target.getPaddingLeft(), target.getPaddingTop(),
                                    p, target.getPaddingBottom());
                            Log.i("[设置] 右边距校正：" + p + "px（笔画距屏右 "
                                    + (viewRightGap + p + bearing) + "px，书卡 "
                                    + gaps[1] + "px，字形留白 " + bearing + "px）");
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
            Log.i("[设置] 已删除右上角搜索/更多，并在原位放入「设置」");
            return true;
        } catch (Throwable t) {
            Log.e("[设置] 右上角注入失败", t);
            return false;
        }
    }

    private static int dp(Context ctx, int v) {
        if (ctx == null) {
            return v * 2;
        }
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

            /**
     * 抄书架 tab 的文字样式：字号取「书架 / 历史」里小的那个（未选中态），
     * 颜色取深的那个（主文字色），字重保持正常不加粗。
     */
    private static void copyTabStyle(TextView dst, ViewGroup tabs) {
        try {
            TextView a = tabs == null ? null : findText(tabs, "书架", 0);
            TextView b = tabs == null ? null : findText(tabs, "历史", 0);
            float px = 0f;
            int color = 0;
            int dark = Integer.MAX_VALUE;
            for (TextView t : new TextView[]{a, b}) {
                if (t == null) {
                    continue;
                }
                float s = t.getTextSize();
                if (px <= 0f || s < px) {
                    px = s;
                }
                int c = t.getCurrentTextColor();
                int l = luma(c);
                if (l < dark) {
                    dark = l;
                    color = c;
                }
            }
            if (px > 0f) {
                dst.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
            }
            if (dark != Integer.MAX_VALUE) {
                dst.setTextColor(color);
            }
            dst.setTypeface(Typeface.create(a == null ? null : a.getTypeface(), Typeface.NORMAL));
            dst.setIncludeFontPadding(true);
            dst.setGravity(Gravity.CENTER);
        } catch (Throwable ignored) {
        }
    }

    private static int luma(int c) {
        int r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff;
        return (r * 299 + g * 587 + b * 114) / 1000;
    }

    private static void injectAfterCircle(TextView circle) {
        try {
            if (circle == null || !Config.on(Config.K_ENTRY)) {
                return;
            }
            ViewGroup row = shelfRowOf(circle);
            if (row == null) {
                Log.d("[设置] 「" + CIRCLE + "」的父容器不是 tab 行，跳过");
                return;
            }
            if (row.findViewWithTag(TAG_SETTINGS) != null) {
                return; // 已经注入过
            }
            View item = directChildOf(row, circle);
            if (item == null) {
                return;
            }
            Context ctx = circle.getContext();
            if (ctx == null) {
                return;
            }

            final TextView label = new TextView(ctx);
            label.setTag(TAG_SETTINGS);
            label.setText("设置");
            label.setSingleLine(true);
            copyLabelStyle(label, circle);
            label.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    HostSettings.open(v.getContext());
                }
            });

            final int index = Math.min(row.indexOfChild(item) + 1, row.getChildCount());
            final LinearLayout.LayoutParams lp = copyLp(item);
            final View anchor = item;
            final TextView src = circle;
            try {
                row.addView(label, index, lp);
            } catch (Throwable t) {
                Log.w("[设置] 自定义 LayoutParams 插入失败，走兜底：" + t);
                try {
                    row.addView(label, Math.min(index, row.getChildCount()));
                } catch (Throwable t2) {
                    Log.e("[设置] 插入失败", t2);
                    return;
                }
            }
            // 注入发生在 setText 那一刻，此时整排还没测量，量到的宽高全是 0。
            // 所以等两帧之后再按「圈子」的真实尺寸对齐一次（幂等，重复调没事）。
            injectedRow = new WeakReference<ViewGroup>(row);
            injectedLabel = new WeakReference<View>(label);
            long[] delays = {60L, 320L};
            for (long d : delays) {
                row.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        align(anchor, src, label, lp);
                    }
                }, d);
            }
            Log.i("[设置] 已在「" + CIRCLE + "」右侧注入设置（第 " + index + " 位）");
        } catch (Throwable t) {
            Log.e("[设置] 注入失败", t);
        }
    }

    /**
     * 按「圈子」的真实尺寸和它前面的间距，把注入的标签对齐成同一个 tab 的样子。
     *
     * 三个细节：
     *  - 宽高抄「圈子」这个 TextView（112×66），不是抄外面那层容器（那层是 91 高，对不齐基线）；
     *  - 间距不能用「圈子」自己的左边距——那 56px 是前一项的右边距撑出来的，「圈子」自己左边距是 0，
     *    所以直接量「圈子左边缘 − 前一项右边缘」这个真实间隙；
     *  - 这一排右侧只剩 161px，定宽 112 + 间距 56 会轻微溢出，按剩余空间收一下宽度，
     *    文字居中不受影响，也不会被横向裁掉。
     */
    private static void align(View anchor, TextView src, View label, LinearLayout.LayoutParams lp) {
        try {
            if (label.getParent() == null || src == null) {
                return;
            }
            int w = src.getWidth();
            int h = src.getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            lp.gravity = Gravity.BOTTOM;
            int gap = 0;
            ViewParent p = anchor.getParent();
            if (p instanceof ViewGroup) {
                ViewGroup row = (ViewGroup) p;
                int i = row.indexOfChild(anchor);
                if (i > 0) {
                    View prev = row.getChildAt(i - 1);
                    if (prev != null) {
                        gap = anchor.getLeft() - prev.getRight();
                    }
                }
                int maxW = row.getWidth() - anchor.getRight() - Math.max(gap, 0);
                if (maxW > 40 && w > maxW) {
                    w = maxW;
                }
            }
            if (gap > 0) {
                lp.leftMargin = gap;
            }
            lp.width = w;
            lp.height = h;
            label.setLayoutParams(lp);
            label.requestLayout();
        } catch (Throwable ignored) {
        }
    }

    /** 抄「圈子」那个 tab 项本身的布局参数（宽高/内外边距/权重）。 */
    private static LinearLayout.LayoutParams copyLp(View item) {
        ViewGroup.LayoutParams src = item.getLayoutParams();
        int w = src == null ? ViewGroup.LayoutParams.WRAP_CONTENT : src.width;
        int h = src == null ? ViewGroup.LayoutParams.WRAP_CONTENT : src.height;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        lp.gravity = Gravity.CENTER_VERTICAL;
        if (src instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams) src;
            lp.leftMargin = m.leftMargin;
            lp.rightMargin = m.rightMargin;
            lp.topMargin = m.topMargin;
            lp.bottomMargin = m.bottomMargin;
        }
        if (src instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams l = (LinearLayout.LayoutParams) src;
            lp.weight = l.weight;
            lp.gravity = l.gravity;
        }
        // 权重项会被拉成等比宽，这里不要权重，按内容宽度排
        lp.weight = 0f;
        return lp;
    }

    /**
     * 从「圈子」往上找书架顶部 tab 行：
     * 容器直接子项 ≥3，且其中 ≥3 个的文字落在 SHELF_TABS 里。
     */
    private static ViewGroup shelfRowOf(TextView circle) {
        ViewParent p = circle.getParent();
        for (int depth = 0; depth < 6 && p instanceof ViewGroup; depth++) {
            ViewGroup g = (ViewGroup) p;
            int n = g.getChildCount();
            if (n >= 3 && n <= 12) {
                int hits = 0;
                for (int i = 0; i < n; i++) {
                    String label = labelOf(g.getChildAt(i));
                    if (label.length() > 0 && matches(label, SHELF_TABS)) {
                        hits++;
                    }
                }
                if (hits >= 3) {
                    return g;
                }
            }
            p = g.getParent();
        }
        return null;
    }

    // ---------------- 小工具 ----------------

    /** 取一个节点的 tab 文案：只看 3 层以内、长度 ≤6 的文字，避免抓到正文。 */
    private static String labelOf(View v) {
        if (v == null) {
            return "";
        }
        String t = textIn(v, 0);
        if (t.length() == 0) {
            return "";
        }
        t = t.replace("\n", "").replace(" ", "").trim();
        return t.length() > 6 ? "" : t;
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

    private static TextView findText(View v, String text, int depth) {
        if (v == null || depth > 18) {
            return null;
        }
        if (v instanceof TextView) {
            CharSequence cs = ((TextView) v).getText();
            if (cs != null && text.equals(cs.toString().trim())) {
                return (TextView) v;
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            int n = g.getChildCount();
            for (int i = 0; i < n; i++) {
                TextView r = findText(g.getChildAt(i), text, depth + 1);
                if (r != null) {
                    return r;
                }
            }
        }
        return null;
    }

    private static boolean isSelected(View v) {
        try {
            return v.isSelected() || v.isActivated();
        } catch (Throwable t) {
            return false;
        }
    }

    private static void switchTo(ViewGroup bar, String label) {
        int n = bar.getChildCount();
        for (int i = 0; i < n; i++) {
            View child = bar.getChildAt(i);
            if (label.equals(labelOf(child))) {
                try {
                    child.performClick();
                    Log.i("[底栏] 已切到「" + label + "」再隐藏");
                } catch (Throwable ignored) {
                }
                return;
            }
        }
    }

    private static boolean isKeep(String label) {
        for (String k : KEEP) {
            if (label.contains(k)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isHide(String label) {
        return matches(label, HIDE);
    }

    private static boolean matches(String label, String[] words) {
        for (String w : words) {
            if (label.contains(w)) {
                return true;
            }
        }
        return false;
    }

    private static String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(s);
        }
        return sb.toString();
    }

    /** 「圈子」在 tab 行里的直接子节点（也就是那个 tab 项本身）。 */
    private static View directChildOf(ViewGroup row, View v) {
        View cur = v;
        ViewParent p = v.getParent();
        int guard = 0;
        while (p instanceof ViewGroup && p != row && guard < 8) {
            cur = (View) p;
            p = cur.getParent();
            guard++;
        }
        return (p == row) ? cur : null;
    }

    /** 抄「圈子」的文字样式（字号/颜色/字体/字距/内边距）。 */
    private static void copyLabelStyle(TextView dst, TextView src) {
        try {
            dst.setTextSize(TypedValue.COMPLEX_UNIT_PX, src.getTextSize());
            dst.setTextColor(src.getCurrentTextColor());
            dst.setTypeface(src.getTypeface());
            dst.setIncludeFontPadding(src.getIncludeFontPadding());
            dst.setLetterSpacing(src.getLetterSpacing());
            dst.setGravity(Gravity.CENTER);
            dst.setPadding(src.getPaddingLeft(), src.getPaddingTop(),
                    src.getPaddingRight(), src.getPaddingBottom());
        } catch (Throwable ignored) {
        }
    }
}
