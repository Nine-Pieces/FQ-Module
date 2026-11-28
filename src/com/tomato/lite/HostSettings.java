package com.tomato.lite;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

/**
 * 打开番茄**原生**的设置页。
 *
 * 因为「我的」tab 被隐藏了，进原生设置的正门就断了，所以书架「圈子」右侧的「设置」
 * 直接指向宿主的设置页；模块自己的设置再从宿主设置页顶部那条入口进。
 *
 * 版本适配：先按已知类名找，找不到就扫宿主自己的 Activity 清单里带 settings 的那个，
 * 番茄改类名也不会失效。
 */
public final class HostSettings {

    private static final String[] KNOWN = {
            "com.dragon.read.component.biz.impl.mine.settings.SettingsActivity",
            "com.dragon.read.component.biz.impl.mine.settings.KmpSettingsActivity",
            "com.dragon.read.component.biz.impl.mine.settings.MineSettingsActivity"
    };

    private static String cached;

    private HostSettings() {
    }

    public static void open(Context ctx) {
        if (ctx == null) {
            return;
        }
        String cls = resolve(ctx);
        if (cls == null) {
            Log.w("找不到宿主设置页，入口不可用");
            return;
        }
        try {
            Intent i = new Intent();
            i.setClassName(ctx.getPackageName(), cls);
            if (!(ctx instanceof Activity)) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            ctx.startActivity(i);
            Log.i("已跳转宿主设置页 " + cls);
        } catch (Throwable t) {
            Log.e("跳转宿主设置页失败 " + cls, t);
            cached = null;
        }
    }

    private static String resolve(Context ctx) {
        if (cached != null) {
            return cached;
        }
        ClassLoader cl = ctx.getClassLoader();
        for (String n : KNOWN) {
            try {
                Class.forName(n, false, cl);
                cached = n;
                return n;
            } catch (Throwable ignored) {
            }
        }
        try {
            PackageManager pm = ctx.getPackageManager();
            PackageInfo pi = pm.getPackageInfo(ctx.getPackageName(), PackageManager.GET_ACTIVITIES);
            if (pi != null && pi.activities != null) {
                for (ActivityInfo ai : pi.activities) {
                    if (ai == null || ai.name == null || ai.name.length() == 0) {
                        continue;
                    }
                    String lower = ai.name.toLowerCase();
                    if (lower.contains("settings") && !lower.contains("web") && !ai.name.startsWith(".")) {
                        cached = ai.name;
                        Log.i("扫描得到宿主设置页 " + ai.name);
                        return ai.name;
                    }
                }
            }
        } catch (Throwable t) {
            Log.e("扫描宿主设置页失败", t);
        }
        return null;
    }
}
