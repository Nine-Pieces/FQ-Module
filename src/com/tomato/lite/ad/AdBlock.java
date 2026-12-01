package com.tomato.lite.ad;

import android.content.Context;
import android.view.View;

import java.lang.reflect.Method;

import com.tomato.lite.api.Xp;
import com.tomato.lite.api.XpHook;
import com.tomato.lite.core.Config;
import com.tomato.lite.core.Host;
import com.tomato.lite.core.Log;


/**
 * 阅读页广告拦截。
 *
 * 番茄阅读页的广告不是普通 View，而是「广告行」（AdLine）对象，插在章节之间和章末。
 * 这四个类是宿主自己写的行样式，命名没混淆：
 *   NaturalFlowDynamicLine / BrandChapterFrontAdLine / ReadFlowOneStopAdLine / ReadFlowOneStopMiniAdLine
 *
 * 不按方法名 hook，而是按**方法形状**匹配：
 *   返回 View、只有一个参数、非静态、参数不是基本类型 / String / Context
 * —— 这正好是「把这一行渲染成 View」的工厂方法，返回 null 宿主就不渲染。
 * 这样即使番茄改方法名（它们经常改），也照样能拦住。
 */
public final class AdBlock {

    private static final String[] READER_AD_LINES = {
            "com.dragon.read.reader.ad.naturalflow.ui.NaturalFlowDynamicLine",
            "com.dragon.read.ad.brand.ui.BrandChapterFrontAdLine",
            "com.dragon.read.ad.onestop.readflow.ReadFlowOneStopMiniAdLine",
            "com.dragon.read.ad.onestop.readflow.ReadFlowOneStopAdLine"
    };

    /** 广告位总闸：某些版本才有，有就顺手挂上（没有会记一条 [--]，不影响其它功能）。 */
    private static final String NS_AD = "com.dragon.read.component.biz.impl.NsAdImpl";
    private static final String UTILS_DEPEND = "com.dragon.read.component.NsUtilsDependImpl";

    private AdBlock() {
    }

    public static void install(ClassLoader cl) {
        int found = 0;
        int hooked = 0;
        for (String name : READER_AD_LINES) {
            Class<?> c = Host.cls(cl, name);
            if (c == null) {
                continue;
            }
            found++;
            hooked += hookRender(c);
        }
        if (hooked > 0) {
            Host.ok("阅读页广告行 " + hooked + " 处（类命中 " + found + "/" + READER_AD_LINES.length + "）");
        } else {
            Host.miss("阅读页广告行渲染方法");
        }

        // 广告位总闸（版本差异，有则更好）
        Host.hookBool(Host.cls(cl, NS_AD), "checkAdAvailable", false, Config.K_PURIFY);
        Host.hookBool(Host.cls(cl, UTILS_DEPEND), "canShowScreenAd", false, Config.K_PURIFY);
    }

    /** 把「渲染成 View」的工厂方法全部拦掉。 */
    private static int hookRender(Class<?> c) {
        int n = 0;
        try {
            for (Method m : c.getDeclaredMethods()) {
                if (Host.isStatic(m)) {
                    continue;
                }
                if (m.getReturnType() != View.class) {
                    continue;
                }
                Class<?>[] ps = m.getParameterTypes();
                if (ps.length != 1) {
                    continue;
                }
                Class<?> p = ps[0];
                if (p.isPrimitive() || p == String.class || p == Context.class) {
                    continue;
                }
                if (hookOne(m)) {
                    n++;
                    Log.d("  广告行命中 " + c.getSimpleName() + "#" + m.getName());
                }
            }
        } catch (Throwable t) {
            Log.e("扫描广告行失败 " + c.getName(), t);
        }
        return n;
    }

    private static boolean hookOne(Method m) {
        try {
            Xp.hookMethod(m, new XpHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!Config.on(Config.K_PURIFY)) {
                        return;
                    }
                    param.setResult(null);
                    Log.d("[去广告] 阅读页广告行已拦");
                }
            });
            return true;
        } catch (Throwable t) {
            Log.e("挂广告行失败", t);
            return false;
        }
    }
}
