package com.tomato.lite;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 模块入口。只作用于番茄小说（com.dragon.read），其它宿主一律不管。
 *
 * 每个功能单独 try：某个功能在某版本适配不上，就只是它自己不工作，
 * 不会把整个模块带崩（这是上一版最大的隐患）。
 */
public class MainHook implements IXposedHookLoadPackage {

    public static final String HOST = "com.dragon.read";
    public static final String VERSION = "1.6.59";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) throws Throwable {
        if (lp == null || !HOST.equals(lp.packageName)) {
            return;
        }
        ClassLoader cl = lp.classLoader;
        Log.i("===== 番茄净化 v" + VERSION + " 注入 " + lp.processName + " =====");

        try {
            AdBlock.install(cl);
        } catch (Throwable t) {
            Log.e("广告拦截安装失败", t);
        }
        try {
            PopupGate.install(cl);
        } catch (Throwable t) {
            Log.e("弹窗拦截安装失败", t);
        }
        try {
            Sweeper.install(cl);
        } catch (Throwable t) {
            Log.e("界面净化安装失败", t);
        }
        try {
            BottomBar.install(cl);
        } catch (Throwable t) {
            Log.e("底栏安装失败", t);
        }
        try {
            Entrances.install(cl);
        } catch (Throwable t) {
            Log.e("入口删除安装失败", t);
        }
        Host.summary("总");
    }
}
