package com.tomato.lite.core;

/**
 * 跨页面共享的「实测基准」。
 *
 * <p>书架页先被打开时量一次，书城页照着它摆 —— 两个页面的顶栏才会落在同一条线上。
 * 换分辨率 / 改密度不用重新改常数，量到的值就是当次设备的值。
 *
 * <p>写入方：{@code BottomBar} 在书架页勾完标签后调 {@code recordShelfMetrics}。
 * 读取方：{@code MallHead} 摆「推荐 / 小说」和决定浮层高度时读。
 * -1 表示还没量到（还没进过书架页），读取方各自退回 dp 估算。
 */
public final class Metrics {

    /** 书架「历史」标签的右边缘（px）。书城「小说」用它当右锚目标。 */
    public static int SHELF_TAB_RIGHT = -1;

    /** 书架那条 tab 行的高度（px）。书城顶栏浮层压成同样高。 */
    public static int SHELF_ROW_H = -1;

    private Metrics() {
    }
}
