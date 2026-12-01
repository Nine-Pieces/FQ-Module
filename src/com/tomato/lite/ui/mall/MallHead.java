package com.tomato.lite.ui.mall;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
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

import static com.tomato.lite.ui.Kit.*;
import static com.tomato.lite.ui.Hide.*;
import static com.tomato.lite.ui.Clean.schedule;

/**
 * 书城顶部：删掉「搜索框 + 分类」整行、频道行顶到状态栏、内容跟着上提、右上角补放大镜。
 * 
 * 这一块和书架页的坐标是对齐的（SHELF_TAB_* 那几个基准由 BottomBar 现场量），
 * 所以从书城切回书架、或宿主重建顶栏，都要重新摆一次。
 */
public final class MallHead {

    private MallHead() {
    }

    /** 书城顶部频道行里可能出现的文案。 */
    // ================= 状态与基准 =================

    public static final String[] CHANNEL = {
            "推荐", "小说", "经典", "知识", "听书", "看剧", "视频", "短篇", "出版", "漫画", "有声", "短剧"
    };

    /** 频道行只保留这两个。 */
    public static final String[] CHANNEL_KEEP = {"推荐", "小说"};

    /** 书城频道 pager：「推荐 / 小说」之后那几页就是从它身上删掉的。 */
    public static WeakReference<View> channelPager;

    /** 已经裁过的频道 adapter，省得每轮轮询都反射一遍。 */
    public static WeakReference<Object> trimmedAdapter;

    /** 频道标签栏那一行（SlidingTabLayout 里装标签的 LinearLayout），页删完后用它重建标签。 */
    public static WeakReference<ViewGroup> channelRow;

    /** 裁剪前的频道页总数：标签栏自己存的那几份列表按这个长度认。 */
    public static int channelTotal;

    public static WeakReference<ViewGroup> tabsQueued;

    public static WeakReference<ViewGroup> tabsFailed;

    public static boolean rebuildingTabs;

    /** 书城右上角的搜索图标（替代被删掉的那一整行搜索框）。 */
    public static final String TAG_MALL_SEARCH = "fqmini_mall_search";

    /** 书城顶部没处理成的原因只报一次，免得每轮轮询刷屏。 */
    public static boolean mallWarned;

    /**
     * 书架页实测的基准（由 BottomBar 在书架页写入）：书架标签左上角、历史标签右边缘、tab 行高度。
     * 书城的「推荐 / 小说」直接照这几条摆，保证两个页面顶栏是同一个位置。
     * -1 表示还没去过书架页，用 dp / 旧实测值兜底。
     */
    public static int SHELF_TAB_LEFT = -1;

    public static int SHELF_TAB_TOP = -1;

    public static int SHELF_TAB_RIGHT = -1;

    public static int SHELF_ROW_H = -1;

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
    public static final WeakHashMap<View, Boolean> RIGHT_PINNED = new WeakHashMap<View, Boolean>();

    /** 已经上提过的外层容器 -> 上提量。宿主后来把层高改回去时，靠它补回来。 */
    public static final WeakHashMap<View, Integer> LIFT = new WeakHashMap<View, Integer>();

    /** 内容层被平移之前的原始高度（同一个 View 只记第一次）。 */
    public static final WeakHashMap<View, Integer> BASE_H = new WeakHashMap<View, Integer>();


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

    /**
     * 在书城顶部浮层右上角放一个放大镜，点了进番茄自己的搜索页。
     *
     * 图标直接取宿主资源（fqreader_ic_search_entrance_dark / _light），跟原生一个画风；
     * 搜索页不用反射、不用猜参数，用宿主自己的路由 URI：dragon1967://search
     * （实测从书城点原搜索框，ActivityTaskManager 打出来的就是 dat=dragon1967://search/...）。
     */
    public static void injectSearchIcon(ViewGroup box, ViewGroup channel) {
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
    public static int searchIconSize(View v, ViewGroup channel) {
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
    public static int searchIcon(Context ctx) {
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
    public static int searchTint(Context ctx) {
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

    public static void mallWarn(String why) {
        if (mallWarned) {
            return;
        }
        mallWarned = true;
        Log.i("[书城] 顶部暂不处理（" + why + "）");
    }

    // ================= 对齐书架页 + 内容上提 =================

    public static TextView tabTitle(View channel) {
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
    public static void pinNovelRight(TextView second) {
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

    public static void alignChannelToShelf(View head, View channel) {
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
    public static int targetHeadHeight(View channel) {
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
    public static boolean growToBase(View v, int delta) {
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

    // ================= 频道行 =================

    public static boolean isChannelRow(ViewGroup g) {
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
    public static void keepChannel(ViewGroup row) {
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
    public static void trimChannel(View pager) {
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
    public static void rebuildChannelTabs() {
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

    public static void rebuildTabsNow(ViewGroup row) {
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

}
