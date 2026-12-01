package com.tomato.lite.api;

import java.lang.reflect.Member;

/**
 * 老 Xposed 风格的「方法回调」（before / after），内部由 libxposed API 102 的环绕式
 * hook（{@code Chain.proceed()}）驱动，见 {@link Xp}。
 *
 * 之所以保留这套写法，是因为整个模块的几十个 hook 都按 before/after 写的：
 * 换框架不该顺带把业务逻辑全改一遍，出错时也不好定位。
 */
public abstract class XpHook {

    /** 是不是「整体替换原方法」（对应老 API 的 XC_MethodReplacement）。 */
    boolean replacement;

    /** 原方法执行前调用；改 param.args 会真正改变入参。 */
    protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
    }

    /** 原方法执行后调用；param.getResult() 是原返回值。 */
    protected void afterHookedMethod(MethodHookParam param) throws Throwable {
    }

    /** 只有 {@link XpHookReplacement} 会用到。 */
    protected Object replaceHookedMethod(MethodHookParam param) throws Throwable {
        return null;
    }

    /**
     * 回调参数，字段与老 API 同名同义：
     * thisObject = 调用对象，args = 入参（可改），method = 被挂的方法。
     */
    public static class MethodHookParam {

        public Member method;
        public Object thisObject;
        public Object[] args;

        /** 已经拿到 / 将要返回的结果。 */
        private Object result;
        private Throwable throwable;
        /** setResult / setThrowable 之后置位：不再执行原方法（或不再用它的返回值）。 */
        private boolean returnEarly;

        public Object getResult() {
            return result;
        }

        public void setResult(Object value) {
            result = value;
            returnEarly = true;
        }

        public Throwable getThrowable() {
            return throwable;
        }

        public boolean hasThrowable() {
            return throwable != null;
        }

        public void setThrowable(Throwable t) {
            throwable = t;
            returnEarly = true;
        }

        boolean isReturnEarly() {
            return returnEarly;
        }

        void markResult(Object value) {
            result = value;
            returnEarly = false;
        }

        void markThrowable(Throwable t) {
            throwable = t;
            returnEarly = false;
        }
    }
}
