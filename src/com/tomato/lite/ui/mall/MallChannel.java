package com.tomato.lite.ui.mall;

import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import com.tomato.lite.api.Xp;
import com.tomato.lite.core.Log;

import static com.tomato.lite.tools.Kit.*;

/**
 * 频道行：书城顶部「推荐 / 小说 / 经典 / 知识 …」那一排，只留前两个。
 *
 * 真正的删除在数据源：把频道 pager 的 adapter 里那几份等长 List 裁到前两个，
 * 再让宿主按新页数把标签重建一遍。标签栏本身不能自己 removeView ——
 * SlidingTabLayout 内部按下标算偏移，少一个就在 onPageScrolled 里对 null 取宽，直接崩宿主。
 */
public final class MallChannel {

    private MallChannel() {
    }

    // ================= 状态 =================

    /** 书城顶部频道行里可能出现的文案。 */
    private static final String[] CHANNEL = {
            "推荐", "小说", "经典", "知识", "听书", "看剧", "视频", "短篇", "出版", "漫画", "有声", "短剧"
    };

    /** 频道行只保留这两个。 */
    public static final String[] CHANNEL_KEEP = {"推荐", "小说"};

    /** 书城频道 pager：「推荐 / 小说」之后那几页就是从它身上删掉的。 */
    public static WeakReference<View> channelPager;

    /** 已经裁过的频道 adapter，省得每轮轮询都反射一遍。 */
    private static WeakReference<Object> trimmedAdapter;

    /** 频道标签栏那一行（SlidingTabLayout 里装标签的 LinearLayout），页删完后用它重建标签。 */
    private static WeakReference<ViewGroup> channelRow;

    /** 裁剪前的频道页总数：标签栏自己存的那几份列表按这个长度认。 */
    private static int channelTotal;

    private static WeakReference<ViewGroup> tabsQueued;

    private static WeakReference<ViewGroup> tabsFailed;

    private static boolean rebuildingTabs;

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

    // ================= 裁剪与重建 =================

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

}
