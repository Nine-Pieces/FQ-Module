package com.tomato.lite;

import de.robv.android.xposed.XposedBridge;

/**
 * 日志分两级：
 *   i = 关键节点（hook 命中/缺失、拦截结果），**始终输出**——出问题时把日志发我就能定位；
 *   d = 高频明细（每收掉一个控件打一行），只在设置里打开「详细日志」时才输出。
 *
 * 两个去处同时写：LSPosed 的模块日志（攒够约 4KB 才落盘，有延迟）和 logcat（tag 同为 FqLite，
 * 即时可见）。任一处失败不影响另一处。
 */
public final class Log {

    private static final String TAG = "FqLite";

    private Log() {
    }

    public static void i(String msg) {
        out(msg);
    }

    /** 明细日志：默认不输出，排查时把 DEBUG 改成 true 重新编译即可。 */
    private static final boolean DEBUG = false;

    public static void d(String msg) {
        if (DEBUG) {
            i(msg);
        }
    }

    public static void w(String msg) {
        out("[w] " + msg);
    }

    public static void e(String msg, Throwable t) {
        out("[e] " + msg + " -> " + t);
    }

    private static void out(String body) {
        try {
            XposedBridge.log(TAG + ": " + body);
        } catch (Throwable ignored) {
        }
        try {
            android.util.Log.println(android.util.Log.INFO, TAG, body);
        } catch (Throwable ignored) {
        }
    }
}
