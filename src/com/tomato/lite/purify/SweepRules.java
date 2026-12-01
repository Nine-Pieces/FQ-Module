package com.tomato.lite.purify;

import java.util.concurrent.ConcurrentHashMap;

/**
 * 判定规则：这一段字、这一个类，该不该收。
 *
 * 规则一律认「文案」和「类名特征」，不认宿主的具体页面 —— 宿主换版本、换混淆名时，
 * 只要文案还在就还认得出来；反过来，靠类名认的那部分（广告位、营销组件）全部集中在
 * 词表里，失效时只改这一张表。
 *
 * 这里只做判断、不动视图；真正收起由 {@link Hide} 执行。
 */
public final class SweepRules {

    private SweepRules() {
    }

    /** 营销 / 激励类文案（浮层、卡片、气泡上的字）。 */
    private static final String[] PROMO_WORDS = {
            "恭喜获得", "立即领取", "开心收下", "立即提现", "去提现", "做任务领",
            "看视频领", "看广告得", "打开宝箱", "新人礼包", "限时优惠", "领取红包",
            "立即开通", "开通会员", "免广告特权", "翻倍领取", "幸运大转盘",
            "邀请好友", "限时福利", "签到领", "看视频得", "领金币", "领现金",
            "赚金币", "去赚更多", "赚更多", "金币翻倍", "看视频赚"
    };

    /** 广告 / 挂件的类名特征（命中即整棵收掉）。 */
    private static final String[] AD_CLASS_WORDS = {
            "pendant", "bannerad", "nativead", "feedad", "adview", "adcard",
            "adslot", "rewardvideo", "splashad", "adfloat", "onestopad", "adcontainer"
    };

    /** 番茄广告位类的包名前缀。 */
    private static final String AD_PKG = "com.dragon.read.ad.";

    /** 底栏 tab 的文案，不属于营销词，不能当浮层收掉。 */
    private static final String[] TAB_TEXTS = {
            "书架", "书城", "我的", "赚钱", "福利", "短剧", "剧场", "商城", "听书", "社区", "首页"
    };

    private static final ConcurrentHashMap<String, Boolean> CLASS_CACHE =
            new ConcurrentHashMap<String, Boolean>();

    /** 这些类整个不许进视图树：宿主想插进来时当场拦下，控件等于不存在。 */
    private static final String[] DROP_CLASSES = {"mk5.m", "jx6.q"};

    public static boolean isDropClass(String name) {
        for (String d : DROP_CLASSES) {
            if (d.equals(name)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isAdClass(String name) {
        if (name == null || name.length() == 0) {
            return false;
        }
        Boolean cached = CLASS_CACHE.get(name);
        if (cached != null) {
            return cached.booleanValue();
        }
        boolean r = computeAd(name);
        if (CLASS_CACHE.size() < 2048) {
            CLASS_CACHE.put(name, Boolean.valueOf(r));
        }
        return r;
    }

    private static boolean computeAd(String name) {
        if (name.startsWith(AD_PKG)) {
            return true;
        }
        String low = name.toLowerCase();
        // 番茄自己的广告 SDK 容器类常见命名
        if (low.contains(".ad.") || low.endsWith(".ad")) {
            return true;
        }
        for (String k : AD_CLASS_WORDS) {
            if (hasWord(name, k)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 关键词必须落在「单词开头」才算命中：类名是驼峰的，LoadView / ContinueReadView 里的
     * "adview" 只是 lo-ad-view、re-ad-view 的巧合。实测 7.4.7.32：漫画章末的「继续阅读」
     * （ComicBookEndContinueReadView）就是这样被当成广告收掉的。
     * 单词开头 = 类名开头、紧跟 "."、或前一个字母是大写。
     */
    private static boolean hasWord(String name, String word) {
        String low = name.toLowerCase();
        int i = low.indexOf(word);
        while (i >= 0) {
            if (i == 0 || name.charAt(i - 1) == '.' || Character.isUpperCase(name.charAt(i - 1))) {
                return true;
            }
            i = low.indexOf(word, i + 1);
        }
        return false;
    }

    /**
     * 精确匹配的金币 / 福利小胶囊文案。
     * 这些是固定短标签，永远不会是正文，所以不受「列表内不收敛」那条限制。
     */
    private static final String[] EXACT_PROMO = {
            "阅读赚金币", "去赚更多", "赚金币", "看视频赚钱", "领金币", "开宝箱"
    };

    public static boolean isExactPromo(String s) {
        for (String w : EXACT_PROMO) {
            if (w.equals(s)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 番茄把阅读页那个金币入口做成了会变的倒计时胶囊：
     * 「阅读赚金币」→「05:00得29金币」→「去赚更多」，文案一直在变，精确匹配抓不住。
     * 但它们一定带「金币」两个字、而且都很短，就按这个特征认。
     *
     * 注意：这条判据很宽（书名、章节名里都可能有「金币」），
     * 所以调用方必须再排除「列表里的内容项」——见 {@link #insideList}。
     */
    public static boolean isCoinChip(String s) {
        return s.length() <= 12 && s.contains("金币");
    }

    public static boolean looksLikeMarketing(String text) {
        if (text == null || text.length() == 0) {
            return false;
        }
        // 有推广文案，同时不能只是个 tab 名
        if (isTabText(text.trim())) {
            return false;
        }
        return containsAny(text, PROMO_WORDS);
    }

    private static boolean containsAny(String text, String[] words) {
        if (text == null || text.length() == 0) {
            return false;
        }
        for (String w : words) {
            if (text.contains(w)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isTabText(String s) {
        for (String t : TAB_TEXTS) {
            if (t.equals(s)) {
                return true;
            }
        }
        return false;
    }

}
