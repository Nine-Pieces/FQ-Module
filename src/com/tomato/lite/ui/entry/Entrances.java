package com.tomato.lite.ui.entry;

import java.lang.reflect.Method;
import java.util.List;

import com.tomato.lite.api.Xp;
import com.tomato.lite.api.XpHook;
import com.tomato.lite.api.XpHookReplacement;
import com.tomato.lite.core.Config;
import com.tomato.lite.core.Host;
import com.tomato.lite.core.Log;
import com.tomato.lite.purify.Clean;


/**
 * 几个「宿主自己决定要不要创建」的入口，从源头掐。
 *
 * 思路和 Clean 不同：Clean 是东西已经在树里了再处理；
 * 这里是让宿主在创建之前就判定「不需要」，控件根本不会被 new 出来。
 * 所以每个都要先在宿主代码里找到那个「要不要」的判断点，再改它的答案。
 */
public final class Entrances {

    private Entrances() {
    }

    public static void install(ClassLoader cl) {
        listenBall(cl);
        postButton(cl);
        localBookEntry(cl);
    }

    /**
     * 阅读页右下角「听」悬浮钮。
     * rx6.r.s() 负责创建并挂上去，但只在 rx6.r.z() 为真时才做；z() 是「要不要显示听书入口」。
     */
    private static void listenBall(ClassLoader cl) {
        Host.hookBool(Host.cls(cl, "rx6.r"), "z", false, Config.K_PURIFY);
    }

    /**
     * 书城右下角发帖悬浮钮（mk5.m）。
     * 宿主创建前先问编辑服务 disableBookMallEditor()，为真就整段跳过。
     */
    private static void postButton(ClassLoader cl) {
        Host.hookBool(Host.cls(cl,
                "com.dragon.read.component.biz.impl.BsBookMallEditorFanqieServiceIMPL"),
                "disableBookMallEditor", true, Config.K_PURIFY);
    }

    /**
     * 书架末尾「导入本地书」那一格。
     *
     * 实测 7.4.7.32：书架列表在交给 adapter 之前要过一条加工链 d74.c，其中
     * d74.b.a(列表, 场景, …) 负责在所有书的后面追加这一格 —— 只在「书 ≤ 9 本」且服务端
     * 开关 bookshelf_local_book_entry_v717 打开时才加。让它把列表原样吐回去，这一格就根本
     * 不会进列表。这比「进了列表再删」干净：宿主每次刷新书架都会重跑加工链，在 adapter
     * 那层删会被重新加回来（实测：删完一刷新又是 9 项）。
     *
     * 类名是混淆的，所以不认名字、认形状：6 个参数、第一个是 List、返回 List。
     * 对不上就不挂（记一条缺失），由 Clean 的「收起 + 从数据删」兜底。
     */
    private static void localBookEntry(ClassLoader cl) {
        Class<?> c = Host.cls(cl, "d74.b");
        Method hit = null;
        if (c != null) {
            for (Method m : c.getDeclaredMethods()) {
                Class<?>[] ps = m.getParameterTypes();
                if (m.getName().equals("a") && ps.length == 6
                        && List.class.isAssignableFrom(ps[0])
                        && List.class.isAssignableFrom(m.getReturnType())) {
                    hit = m;
                    break;
                }
            }
        }
        if (hit == null) {
            Host.miss("书架导入本地书入口 d74.b#a");
            return;
        }
        final Method target = hit;
        try {
            Xp.hookMethod(target, new XpHookReplacement() {
                @Override
                protected Object replaceHookedMethod(XpHook.MethodHookParam param) throws Throwable {
                    // 参数对不上就原样交回去：这个方法的返回值是「书架格子的数据列表」，
                    // 交错了宿主拿到的就不是 List，书架直接空掉。
                    if (!Config.on(Config.K_PURIFY) || param.args == null
                            || param.args.length < 1 || !(param.args[0] instanceof List)) {
                        return Xp.invokeOriginalMethod(target, param.thisObject, param.args);
                    }
                    return param.args[0];
                }
            });
            Host.ok("书架「导入本地书」格 d74.b#a -> 原列表（不追加）");
        } catch (Throwable t) {
            Log.e("挂 书架导入本地书入口 失败", t);
        }
    }
}
