package com.tomato.lite.ui.shelf;

import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;
import com.tomato.lite.api.Xp;
import com.tomato.lite.core.Log;
import com.tomato.lite.ui.bottom.BottomBar;

import com.tomato.lite.purify.Sweeper;
import static com.tomato.lite.purify.Clean.ENTRY_BOX;
import static com.tomato.lite.purify.Clean.KEEP_IN_BOX;
import static com.tomato.lite.tools.Kit.*;
import static com.tomato.lite.purify.Hide.*;
import static com.tomato.lite.purify.TextRules.*;

/**
 * 书架：列表对齐、顶部标签只留「书架 / 历史」、横带与推广格收起。
 * 
 * 这里既有视图层的收，也有 adapter 层的真删（收藏 / 圈子整页、末尾推广格）。
 */
public final class ShelfClean {

    private ShelfClean() {
    }

    // ================= 词表与状态 =================

    /** 书架顶部那条横带：左边「今日听读 / 打卡」，右边「筛选 / 编辑」。 */
    public static final String[] BAND_CONTAINS = {"今日听读"};

    /** 书架底部推荐 / 最近看过这一整块：按列表项整块收，不只收标题。 */
    public static final String[] BLOCK_WORDS = {
            "为你推荐", "猜你喜欢", "根据你的喜好", "书荒急救", "大家正在看", "最近看过"
    };

    /** 书架末尾那一格推广卡（本地书导入 / 听书推广），要连格子一起收。 */
    public static final String[] CELL_TEXTS = {"导入本地书", "畅享免费听书", "免费听书"};

    /** 这些格子收起来以后必须连点击一起断掉（宿主是按坐标找项的）。 */
    public static final String[] TOUCH_DEAD = {
            "导入本地书", "畅享免费听书", "免费听书",
            "为你推荐", "猜你喜欢", "根据你的喜好", "书荒急救", "大家正在看", "最近看过"
    };

    private static WeakReference<Object> trimmedShelfAdapter;

    /** 已经从数据源里删掉的列表格。同一格会按每个文字各进来一次，删一次就够。 */
    private static final WeakHashMap<View, Boolean> DROPPED = new WeakHashMap<View, Boolean>();

    /** 「删不掉」的原因只报一次，免得刷日志。 */
    private static final WeakHashMap<Object, Boolean> UNDROPPABLE = new WeakHashMap<Object, Boolean>();

    // ================= 列表对齐 + 标签裁剪 =================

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

    public static void trimShelfTabs(ViewGroup tabs) {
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

    // ================= 横带 / 推广格 =================

    /** 一眼就能认出来的横条：不需要宽高，只看这块容器里有哪几个短文案。 */
    public static void hideEarly(View v) {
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

    /**
     * 往上找一个「整条横幅」的容器：高度在区间内、且父容器是 LinearLayout。
     * 追更横幅实测是 1264x312 的一层，父容器是竖向 LinearLayout，
     * 收掉这一层整条就没了，不会留 312px 白带。
     */
    public static View slotInLinear(View v, int minH, int maxH) {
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
    public static View adapterSlot(View v) {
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
    public static void dropFromAdapter(View cell, String why) {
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

}
