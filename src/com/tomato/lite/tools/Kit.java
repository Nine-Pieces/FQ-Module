package com.tomato.lite.tools;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;
import java.util.List;

/**
 * 视图层的通用工具：找控件、读文字、量位置、改高度。
 *
 * 这里只放「不关心业务、只关心 View」的方法 —— 页面规则不许写进来，
 * 业务判定在 purify/SweepRules 与各页面自己的类里。
 */
public final class Kit {

    private Kit() {
    }

    // ================= 查找 =================

    public static final class Count {
        int n;
    }

    public static View byId(View root, String name) {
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
    public static int idOf(View v, String name) {
        try {
            return v.getResources().getIdentifier(name, "id", "com.dragon.read");
        } catch (Throwable t) {
            return 0;
        }
    }

    public static View parentView(View v) {
        ViewParent p = v == null ? null : v.getParent();
        return p instanceof View ? (View) p : null;
    }

    /** 往上找指定类名（简单名或全名包含）的祖先。 */
    public static View ancestorOf(View v, String className, int maxUp) {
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

    /** 自己和祖先里第一个类名带 key 的 View（最多往上 up 层）。 */
    public static View ancestorByName(View v, String key, int up) {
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

    /** 最近公共祖先（不越过 root）。 */
    public static View commonAncestor(View a, View b, View root) {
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

    /** v 在 stop 下面的那一层子节点。 */
    public static View groupUnder(View v, View stop) {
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

    /** 按宿主的资源名取 View。 */
    /** 在子树里找一段文字对应的 TextView（最多往下 8 层）。 */
    public static View findLabel(View v, String text) {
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
    public static View firstRecycler(View v) {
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

    // ================= 文字 =================

    /** 子树里有没有这段文字（频道标签埋在滚动条里，得往下找深一点）。 */
    public static boolean hasText(View v, String want, int d) {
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

    public static boolean hasTexts(List<?> l, String... keys) {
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

    public static TextView textNode(View v, String text, int depth) {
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

    /**
     * 深一点的文案查找：频道行的标签藏在「行 → 横滑 → 内层 Linear → 又一个容器 → TextView」
     * 里，textNode 只肯往下走 6 层，够不着，所以这里放到 14 层。
     */
    public static TextView textDeep(View v, String text, int depth) {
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

    public static String label(TextView tv) {
        CharSequence cs = tv.getText();
        return cs == null ? "" : cs.toString().trim();
    }

    /** 取一个节点里的短文案（只认 ≤4 个字，避免抓到正文标题）。 */
    public static String labelOf(View v) {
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

    public static boolean containsText(View v, String key, int depth) {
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

    /** 行里得有个输入类的控件，才认它是搜索行。 */
    public static boolean hasInput(View v) {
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

    // ================= 遍历 =================

    public static String allText(View v, int depth) {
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

    public static void collectTextViews(View v, List<TextView> out, int depth) {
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

    // ================= 判断 =================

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

    /** 能不能当一条横栏收：子项不多、不是占满高度、里面没有列表。 */
    public static boolean isRow(View v, View root) {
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

    /** 子树里有没有某个类名的控件（只看几层，用于 addView 时快速判定）。 */
    public static boolean hasChildClass(View v, String className, int depth) {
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

    /** 收集短文案（每个 ≤6 字），最多看 60 个节点，够认横条又不拖慢页面构建。 */
    public static void labels(View v, StringBuilder sb, int depth, Count c) {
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

    public static String shortName(String fqcn) {
        int i = fqcn.lastIndexOf('.');
        return i < 0 ? fqcn : fqcn.substring(i + 1);
    }

    /**
     * 是不是列表里的内容项。
     * 列表里的是正文/卡片（比如会员页那些按钮），不是浮层，不能按文案收掉，
     * 否则会把正常页面点掉一块。
     */
    public static boolean insideList(View v) {
        return insideList(v, 8);
    }

    /**
     * 同上，maxUp = 往上找几层。
     * 类名忽略大小写：书架列表是 NestedBookshelfRecyclerview（小写 v），区分大小写会认不出来 ——
     * 后果是带「金币」的书名被当胶囊收、每加一格书都白排一个底栏检查任务。
     */
    public static boolean insideList(View v, int maxUp) {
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

    // ================= 布局 =================

    public static boolean setHeight(View v, int h) {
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

    /** 用 Context 换算 dp（没有 View 可用时）。 */
    public static int dip(Context ctx, int dp) {
        if (ctx == null) {
            return dp * 2;
        }
        return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
    }

    public static int dip(View v, int dp) {
        try {
            return Math.round(dp * v.getResources().getDisplayMetrics().density);
        } catch (Throwable t) {
            return dp * 3;
        }
    }

    public static int screenW(View v) {
        View root = v.getRootView();
        int w = root == null ? 0 : root.getWidth();
        if (w <= 0 && v.getResources() != null) {
            w = v.getResources().getDisplayMetrics().widthPixels;
        }
        return w > 0 ? w : 1080;
    }

    public static int side(int real, int measured) {
        return real > 0 ? real : measured;
    }

    public static Activity activityOf(Context c) {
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
