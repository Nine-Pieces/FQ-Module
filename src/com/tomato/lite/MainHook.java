package com.tomato.lite;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam;
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam;

import com.tomato.lite.ad.AdBlock;
import com.tomato.lite.ad.PopupGate;
import com.tomato.lite.api.Xp;
import com.tomato.lite.core.Host;
import com.tomato.lite.core.Log;
import com.tomato.lite.purify.Sweeper;
import com.tomato.lite.ui.bottom.BottomBar;
import com.tomato.lite.ui.entry.Entrances;

/**
 * 模块入口（libxposed API 102 的 {@link XposedModule}）。
 *
 * 只作用于番茄小说（com.dragon.read），作用域在 META-INF/xposed/scope.list 里声明，
 * 其它宿主一律不管。
 *
 * <p>onPackageLoaded 就是整个模块的「功能地图」，按用户能感知的功能分六块，
 * 从「屏幕外的东西」到「屏幕底部的导航」，一步步往里收：
 * <pre>
 *   一、广告与弹窗   ad/        AdBlock（广告位不渲染） + PopupGate（弹窗 / 开屏）
 *   二、界面净化     purify/    Sweeper（什么时候扫） → SweepRules（该不该收）
 *                              → Hide（怎么收）        → Clean（页面机制）
 *   三、书城顶部     ui/mall/   MallHead（摆位） + MallSearch（放大镜）
 *                              + MallLift（内容上提） + MallChannel（频道只留两个）
 *   四、书架         ui/shelf/  ShelfClean（列表 / 标签 / 横带） + ShelfTouch（隐形格断点击）
 *   五、底部导航     ui/bottom/ BottomBar（只留书架 / 书城，右上角补设置）
 *   六、入口         ui/entry/  Entrances（去掉多余入口）
 * </pre>
 *
 * <p>净化那一层是「四段流水线」，看名字就知道该改哪：
 * <pre>
 *   Sweeper      什么时候扫：生命周期 / 进树 / 文案落地 / 弹窗 / 兜底轮询
 *   SweepRules   该不该收：认文案、认类名特征，规则词表全在这个类里
 *   Hide         怎么收：GONE、高度归零、列表复用还原、触摸拦截
 *   Clean        页面上怎么走：先手隐藏、进树即判、预绘制、整页扫描
 * </pre>
 *
 * <p>通用视图工具在 tools/Kit（找控件、读文字、量位置、改高度），
 * 跨页面共享的实测基准在 core/Metrics（书架页量一次，书城照着摆）。
 *
 * <p>每个功能单独 try：某一项在某版本适配不上，只影响它自己，不会把整个模块带崩。
 */
public class MainHook extends XposedModule {

    public static final String HOST = "com.dragon.read";
    public static final String VERSION = "1.7.1";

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

        // ===== 一、广告与弹窗 =====
        install("广告位拦截", () -> AdBlock.install(cl));
        install("弹窗 / 开屏拦截", () -> PopupGate.install(cl));

        // ===== 二、界面净化（含书城顶部、书架、浮层；具体页面规则在 ui 下） =====
        install("界面净化", () -> Sweeper.install(cl));

        // ===== 三、底部导航栏 =====
        install("底栏整理", () -> BottomBar.install(cl));

        // ===== 四、入口 =====
        install("入口删除", () -> Entrances.install(cl));

        Host.summary("总");
    }

    /** 单个功能装失败只记一条日志，不牵连其它功能。 */
    private static void install(String name, Runnable task) {
        try {
            task.run();
        } catch (Throwable t) {
            Log.e(name + "安装失败", t);
        }
    }
}
