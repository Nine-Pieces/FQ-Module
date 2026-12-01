package com.tomato.lite.purify;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;
import com.tomato.lite.core.Log;
import com.tomato.lite.ui.shelf.ShelfTouch;

import static com.tomato.lite.tools.Kit.*;
import static com.tomato.lite.purify.SweepRules.*;
import static com.tomato.lite.ui.shelf.ShelfClean.TOUCH_DEAD;

/**
 * 收起与记账：真收（GONE）、软收（高度归零 + INVISIBLE）、复用还原、触摸拦截。
 * 
 * 全模块只有这里改「已收起」那两张表（GONED / SLOTS），
 * 这样「宿主又把它显示出来」时才能统一按回去。
 */
public final class Hide {

    private Hide() {
    }

    /** 已被收起、等待复用检查的块。 */
    public static final List<Slot> SLOTS = new ArrayList<Slot>();

    /**
     * 已判定「整块删掉」的节点：宿主再把它显示出来，setVisibility 那条钩子会按回去。
     *
     * 用 WeakHashMap 而不是 List：setVisibility 在全 App 里调用极频繁，
     * 线性扫一遍 List 会随页面重建次数越用越慢（每个页面重建都往里加一条）；
     * 这里查表是 O(1)，key 弱引用，页面回收后自动出表。
     * View 没有重写 equals/hashCode，语义仍然是「同一个对象」。
     */
    private static final WeakHashMap<View, Boolean> GONED = new WeakHashMap<View, Boolean>();

    public static final class Slot {
        public final WeakReference<View> ref;
        public final String name;
        /** 用来判断这一块还是不是原来那块内容（列表复用后会变）。null = 永不还原。 */
        public final String probe;
        /**
         * 这一格被收起来时是不是「必须连点击一起断掉」的内容（导入本地书 / 推荐块）。
         * 收的时候算一次存下来：触摸拦截每次按下都要问一遍，不能再扫子树。
         */
        public final boolean dead;
        public final int height;
        public final int visibility;
        public final long at;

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
    public static void killView(View v, String why) {
        if (v == null || isGoned(v)) {
            return;
        }
        Log.i("[净化] 收起 " + why + "（" + shortName(v.getClass().getName()) + "）");
        markGone(v);
    }

    // ================= 真收（GONE） =================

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

    // ================= 软收（高度归零 + INVISIBLE） =================

    /**
     * 立刻收起：高度归零 + INVISIBLE。
     * 调用时机在 addView 里（还没测量），所以宿主第一次布局就不会给它留位置，
     * 底栏高度、圆钮落位都是最终的，不会有「先画出来再跳一下」。
     */
    public static void collapseNow(View v, String name) {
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

    /**
     * 把文字所在的那条「横带」整条收掉。
     * 做法：往上走，记住最后一个「满宽、又比较矮」的祖先 —— 满宽保证收到整条，
     * 矮保证不会一路吃到整页内容；碰到满宽但很高的容器就停手。
     */
    public static void killBand(View from, String probe) {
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
     * 整块收起：INVISIBLE + 高度归零 + 当前边界压平。
     *
     * 为什么不用 GONE：GONE 的控件不参与布局，宿主留着的那圈旧边界会一直是「活的」。
     * 但只靠 INVISIBLE + 高度 0 也不够——列表是宿主自己管的，它下一次布局会把高度
     * 重新算回去（实测「导入本地书」那一格始终回到 711 高），所以点击还得靠
     * {@link ShelfTouch} 在事件层拦。
     * 这里做的是「视觉上先消失、布局上不留空」。
     */
    public static void collapse(View v, String name, String probe, boolean permanent) {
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
    public static void restoreReused() {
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

    // ================= 触摸拦截 =================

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

    // ================= 按特征收掉一整块 =================

    /**
     * 收掉一个小胶囊：只往上走「尺寸小、子项少」的包装层。
     * 不能被带到整条工具栏上——阅读页顶栏也才 3 个子项，误伤就把章节标题一起收没了。
     */
    public static void hideSmallPromo(View v) {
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

    /**
     * 命中文案的节点往上找 1~3 层，把整张卡片一起收掉。
     * 约束：只在小容器里往上走，避免把整个页面收掉。
     */
    public static void hidePromoNode(View v) {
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

    public static void hide(View v, String why) {
        if (v == null) {
            return;
        }
        try {
            if (v.getVisibility() != View.GONE) {
                v.setVisibility(View.GONE);
                Log.d("[净化] 收起：" + why + "（" + shortName(v.getClass().getName()) + "）");
            }
        } catch (Throwable ignored) {
        }
    }

}
