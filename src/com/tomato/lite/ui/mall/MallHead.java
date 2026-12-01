package com.tomato.lite.ui.mall;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import com.tomato.lite.core.Log;
import com.tomato.lite.core.Metrics;
import java.util.WeakHashMap;

import static com.tomato.lite.tools.Kit.*;
import static com.tomato.lite.ui.mall.MallChannel.CHANNEL_KEEP;
import static com.tomato.lite.ui.mall.MallLift.*;
import static com.tomato.lite.ui.mall.MallSearch.injectSearchIcon;
import static com.tomato.lite.purify.Clean.schedule;

/**
 * 书城顶部：删掉「搜索框 + 分类」整行、频道行顶到状态栏、内容跟着上提、右上角补放大镜。
 *
 * 这里只管「摆位」：顶栏压多高、标签落在哪条线上、内容提多少。
 * 搜索图标的注入在 MallSearch，内容上提的执行在 MallLift，频道页裁剪在 MallChannel。
 *
 * 这一块和书架页的坐标是对齐的（core/Metrics 里的基准由 BottomBar 现场量），
 * 所以从书城切回书架、或宿主重建顶栏，都要重新摆一次。
 */
public final class MallHead {

    private MallHead() {
    }

    // ================= 状态 =================

    /** 书城顶部没处理成的原因只报一次，免得每轮轮询刷屏。 */
    private static boolean mallWarned;

    /** 已经钉过右边缘的小说 tab。 */
    private static final WeakHashMap<View, Boolean> RIGHT_PINNED = new WeakHashMap<View, Boolean>();

    // ================= 顶栏摆位 =================

    /**
     * 书城顶栏的「摆位」：回一次书城就校准一次。
     *
     * 搜索行删掉之后这条路径不会再被 scan 命中（文案没了），但书架页的基准是
     * 后来才量到的，所以切回来时得再对一次；已经对过的量出来是 0，等于空跑。
     */
    public static void tuneMallHead(View root) {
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

    // ================= 删掉搜索行 =================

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
    public static boolean squeezeMallHead(TextView cat) {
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

    private static void mallWarn(String why) {
        if (mallWarned) {
            return;
        }
        mallWarned = true;
        Log.i("[书城] 顶部暂不处理（" + why + "）");
    }

    // ================= 对齐书架页 =================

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
            int target = (Metrics.SHELF_TAB_RIGHT > 0 ? Metrics.SHELF_TAB_RIGHT : 350) + 5;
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
    private static void alignChannelToShelf(View head, View channel) {
        TextView tv = tabTitle(channel);

        if (tv == null) {
            return;
        }
        try {
            // 1) 浮层顶部的内边距去掉（书架那条 tab 行是贴着状态栏底下开始的）
            if (head != null && head.getPaddingTop() > 0) {
                int padTop = head.getPaddingTop();
                head.setPadding(head.getPaddingLeft(), 0, head.getPaddingRight(),
                        head.getPaddingBottom());
                head.requestLayout();
                Log.i("[书城] 浮层顶部内边距 " + padTop + " -> 0");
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

}
