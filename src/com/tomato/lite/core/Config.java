package com.tomato.lite.core;

/**
 * 开关全部写死常开。
 *
 * 1.4.0 起模块不再有自己的界面：没有桌面图标、没有设置页、没有开关、没有配置存储。
 * 装上就生效，卸了就干净。所以这里只剩常量，不读任何外部配置。
 *
 * 留成「方法」而不是把调用点全删掉，是为了以后真要加开关时只改这一处。
 */
public final class Config {

    /** 净化：广告 / 弹窗 / 开屏 / 悬浮 / 各种推广条，一个总开关管全部。 */
    public static final String K_PURIFY = "purify";
    /** 底栏：只留书架 + 书城。 */
    public static final String K_BOTTOM = "bottom_bar";
    /** 入口：书架右上角的「设置」。 */
    public static final String K_ENTRY = "settings_entry";

    private Config() {
    }

    /** 永远开。 */
    public static boolean on(String key) {
        return true;
    }

    public static boolean get(String key, boolean def) {
        return true;
    }

    public static void set(String key, boolean value) {
        // 没有配置了
    }

    public static void reload() {
        // 没有配置了
    }

    public static void boot(android.content.Context c) {
        // 没有配置了
    }
}
