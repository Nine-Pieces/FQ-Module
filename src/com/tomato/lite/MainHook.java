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
 * <p>onPackageLoaded 里就是整个模块的「功能地图」，按用户能感知的功能分四块：
 * <pre>
 *   一、广告与弹窗   AdBlock（广告位不渲染） + PopupGate（弹窗 / 开屏）
 *   二、界面净化     Sweeper（触发与巡检） → Clean（机制） → mall / shelf / rule（各页规则）
 *   三、底部导航栏   BottomBar（只留书架 / 书城，右上角补设置）
 *   四、入口与手势   Entrances（去掉多余入口） + ShelfTouch（隐形格断点击）
 * </pre>
 *
 * <p>界面净化那一层的分工（都在 ui 包下）：
 * <pre>
 *   Sweeper      什么时候扫：生命周期 / 进树 / 文案落地 / 兜底轮询
 *   Clean        扫到之后怎么办：先手隐藏、进树即判、预绘制、整页扫描
 *   Kit          视图小工具：找 id、取文字、量位置、改高度
 *   Hide         收起与记账：GONE、高度归零、列表复用还原、触摸拦截
 *   mall/MallHead   书城顶部：删搜索行、顶栏摆位、内容上提、频道裁剪
 *   shelf/ShelfClean 书架：列表对齐、标签裁剪、横带与推广格
 *   rule/TextRules   文案规则：哪段文字属于哪一页、该不该收
 * </pre>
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

        // ===== 二、界面净化（书城顶部、书架、浮层） =====
        install("界面净化", () -> Sweeper.install(cl));

        // ===== 三、底部导航栏 =====
        install("底栏整理", () -> BottomBar.install(cl));

        // ===== 四、入口与手势 =====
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
