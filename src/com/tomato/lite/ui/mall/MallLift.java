package com.tomato.lite.ui.mall;

import android.view.View;
import android.view.ViewParent;
import java.util.WeakHashMap;
import com.tomato.lite.core.Log;
import com.tomato.lite.core.Metrics;

import static com.tomato.lite.tools.Kit.*;

/**
 * 内容上提：浮层压矮之后，把让出来的高度从内容层补回来。
 *
 * 宿主只会压矮浮层、不会动内容，所以这里做两件事：
 *   1) 用 translationY 把最外层内容容器（ku_）上移，列表和它的父层一个像素不动；
 *   2) 平移之后底边会跟着上移，再从内容层一路往上到 ku_，逐层按「原始高度 + delta」加高。
 * 两处的量都写成绝对值（原始高度 + delta），重复执行不会累加。
 */
public final class MallLift {

    private MallLift() {
    }

    // ================= 状态 =================

    /** 已经上提过的外层容器 -> 上提量。宿主后来把层高改回去时，靠它补回来。 */
    public static final WeakHashMap<View, Integer> LIFT = new WeakHashMap<View, Integer>();

    /** 内容层被平移之前的原始高度（同一个 View 只记第一次）。 */
    private static final WeakHashMap<View, Integer> BASE_H = new WeakHashMap<View, Integer>();

    // ================= 上提 =================

    /** 浮层压成多高：书架那条 tab 行多高就多高（没有基准时按 36dp，实测 126px）。 */
    public static int targetHeadHeight(View channel) {
        if (Metrics.SHELF_ROW_H > 0) {
            return Metrics.SHELF_ROW_H;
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
    public static void liftContent(View head, View inner, View page, int oldContentTop, int rowH) {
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
    public static void growChain(View inner, View outer, int delta) {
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

}
