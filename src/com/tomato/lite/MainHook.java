package com.tomato.lite;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam;
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam;

/**
 * 模块入口（libxposed API 102）。
 *
 * 只作用于番茄小说（com.dragon.read），作用域在 META-INF/xposed/scope.list 里声明，
 * 其它宿主一律不管。
 *
 * 每个功能单独 try：某个功能在某版本适配不上，就只是它自己不工作，
 * 不会把整个模块带崩。
 */
public class MainHook extends XposedModule {

    public static final String HOST = "com.dragon.read";
    public static final String VERSION = "1.7.0";

    /** 模块被框架加载进某个进程时先调用一次，比包加载更早。 */
    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        Xp.MOD = this;
        try {
            Log.i("框架 " + getFrameworkName() + " " + getFrameworkVersion()
                    + "，API " + getApiVersion() + "，进程 " + param.getProcessName());
        } catch (Throwable ignored) {
        }
    }

    /** 目标包在这个进程里加载完成（还没跑 App 自己的代码），等价于老的 handleLoadPackage。 */
    @Override
    public void onPackageLoaded(PackageLoadedParam param) {
        if (param == null || !HOST.equals(param.getPackageName())) {
            return;
        }
        ClassLoader cl = param.getDefaultClassLoader();
        Log.i("===== 番茄净化 v" + VERSION + " 注入 " + param.getPackageName() + " =====");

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
