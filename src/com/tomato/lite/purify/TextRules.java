package com.tomato.lite.purify;

import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.widget.TextView;
import java.util.WeakHashMap;
import com.tomato.lite.ui.shelf.ShelfTouch;

import com.tomato.lite.purify.Sweeper;
import static com.tomato.lite.purify.Clean.COVER_LISTEN;
import static com.tomato.lite.purify.Clean.inCoverToolbar;
import static com.tomato.lite.tools.Kit.*;
import static com.tomato.lite.purify.Hide.*;
import static com.tomato.lite.ui.shelf.ShelfClean.*;
import static com.tomato.lite.ui.mall.MallHead.*;

/**
 * 文案规则：一段文字出现时，判断它属于哪一页、该不该收。
 * 
 * 判据一律是「这块容器里有哪几个字」，不认宿主类名和 id，宿主换版本也不容易失效。
 */
public final class TextRules {

    private TextRules() {
    }

    /** 阅读页底部那条：发讨论 + 圈子。 */
    private static final String[] READER_ROW = {"发讨论", "圈子"};

    /**
     * 这个节点在不在阅读页里。
     *
     * 每扫一个 TextView 就要判一次（一页几百个），而判据只是 Activity 的类名，
     * 跟具体控件无关，所以按 Activity 缓存：一次页面内只做一次 Context 溯源 + 类名判断。
     */
    private static final WeakHashMap<Activity, Boolean> READER_ACT = new WeakHashMap<Activity, Boolean>();

    public static void ruleText(TextView tv, String t) {
        // 阅读页底部那条：发讨论 / 圈子（书架 tab 上也有个「圈子」，靠 inReader 区分开）
        if (inReader(tv)) {
            for (String r : READER_ROW) {
                if (r.equals(t)) {
                    killBand(tv, r);
                    return;
                }
            }
            // 详情页右上角小字「听书」：只在工具条里认，别处的同名文字不动
            if (COVER_LISTEN.equals(t) && inCoverToolbar(tv)) {
                killView(tv, "详情页右上角听书");
            }
            return;
        }

        // 书架顶部横带：今日听读 / 打卡 / 筛选 / 编辑，整条收掉
        for (String w : BAND_CONTAINS) {
            if (t.contains(w)) {
                killBand(tv, w);
                return;
            }
        }
        // 书架顶部横带里那几个（今日听读 / 打卡 / 筛选 / 编辑）随整条 AppBar 一起收掉，
        // 这里不再单独按「筛选 / 编辑」匹配 —— 历史页、书评页有自己的同名按钮，
        // 按字面匹配会把那些也误伤。

        // 书架顶部「你追更的书籍，已更新 N 章」整条横幅
        if (t.contains("追更") && t.contains("已更新")) {
            View slot = slotInLinear(tv, 150, 520);
            collapse(slot == null ? tv : slot, "追更横幅", "追更", false);
            return;
        }

        // 书城顶部：「搜索框 + 分类」整行删除，频道行上顶、内容跟着上抬（见 squeezeMallHead）。
        if ("分类".equals(t) && squeezeMallHead(tv)) {
            return;
        }

        // 书架末尾那一格「导入本地书 / 畅享免费听书」推广卡：连格子一起收，并断掉点击
        for (String c : CELL_TEXTS) {
            if (t.contains(c)) {
                View cell = adapterSlot(tv);
                View target = cell == null ? tv : cell;
                // 这一格是「整格删掉」，不参与复用还原：
                // 之前按文案回查判断复用，深度不够会误判成「已复用」，
                // 于是每 1.8 秒「还原→再收起」来回抖一次，看着像闪。
                collapse(target, c, null, true);
                if (cell != null) {
                    ShelfTouch.attach(parentView(cell));
                    dropFromAdapter(cell, c);
                }
                return;
            }
        }

        for (String b : BLOCK_WORDS) {
            if (t.contains(b)) {
                View cell = adapterSlot(tv);
                if (cell != null) {
                    collapse(cell, b, null, true);
                    ShelfTouch.attach(parentView(cell));
                    dropFromAdapter(cell, b);
                } else {
                    killBand(tv, b);
                }
                return;
            }
        }
    }

    private static boolean inReader(View v) {
        Activity a = activityOf(v.getContext());
        if (a == null) {
            a = Sweeper.currentActivity();
        }
        if (a == null) {
            return false;
        }
        synchronized (READER_ACT) {
            Boolean c = READER_ACT.get(a);
            if (c != null) {
                return c.booleanValue();
            }
            boolean r = a.getClass().getName().toLowerCase().contains("reader");
            READER_ACT.put(a, Boolean.valueOf(r));
            return r;
        }
    }

}
