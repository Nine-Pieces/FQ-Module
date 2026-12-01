package com.tomato.lite.api;

/**
 * 整体替换原方法（老 API 的 XC_MethodReplacement）：原方法根本不会执行，
 * 返回值完全由 {@link #replaceHookedMethod} 决定。
 *
 * 需要在里面调用原方法时，用 {@link Xp#invokeOriginalMethod} 拿未挂 hook 的原始实现。
 */
public abstract class XpHookReplacement extends XpHook {

    public XpHookReplacement() {
        replacement = true;
    }

    @Override
    protected abstract Object replaceHookedMethod(MethodHookParam param) throws Throwable;
}
