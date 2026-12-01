package com.tomato.lite.ui.mall;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import com.tomato.lite.core.Log;

import static com.tomato.lite.tools.Kit.*;
import static com.tomato.lite.ui.mall.MallChannel.CHANNEL_KEEP;

/**
 * 书城右上角的放大镜：取宿主自己的图标、按标签字高定尺寸、点了进番茄的搜索页。
 *
 * 原来那一整行搜索框被删掉之后，搜索入口就只剩这颗图标，所以尺寸和位置都按
 * 书架页右上角「设置」的墨迹对齐（右边 1185、底边 223）。
 */
public final class MallSearch {

    private MallSearch() {
    }

    // ================= 状态 =================

    /** 书城右上角的搜索图标（替代被删掉的那一整行搜索框）。 */
    private static final String TAG_MALL_SEARCH = "fqmini_mall_search";

    // ================= 图标与尺寸 =================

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
    private static void openSearch(Context ctx) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("dragon1967://search"));
            i.setPackage("com.dragon.read");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Throwable t) {
            Log.e("[书城] 打开搜索页失败", t);
        }
    }

}
