package com.tomato.lite.ad;

import java.util.HashSet;
import java.util.Set;

/**
 * 番茄商业弹窗的 ID 表（从宿主 PopProxy 实际下发的 ID 里整理）。
 *
 * 为什么按 ID 拦而不是「看到广告词就关窗口」：
 *   PopProxy 是番茄所有运营弹窗的统一入口，ID 是每个弹窗的固定身份。
 *   按 ID 拦是精确打击，不会把「退出确认」「青少年模式」「权限申请」误杀。
 */
public final class PopIds {

    /** 命中即拦截的 ID。 */
    private static final String[] BLOCK = {
            "ad_coin_reward_tips", "ad_free_guide", "ad_free_signin_top_banner",
            "bookmall_ad_popup", "excitation_ad_surprise_v2", "not_standard_ad_dialog",
            "read_book_without_ad_privilege_dialog", "watch_video_for_no_ad_dialog", "benefits_page_coins_guide_tips",
            "benefits_page_coins_guide_tips_goinbox", "continue_piggy_bank_task_top_banner", "polaris_red_packet_split_guide_bar",
            "polaris_red_packet_split_notice_bar", "finish_video_watch_reward", "power_up_reward_bar",
            "new_user_red_packet_top_banner", "new_user_take_cash_top_banner", "red_envelope_dialog",
            "red_envelope_dialog_result", "reading_book_red_envelope_bottom_banner", "lost_return_redpacket_dialog",
            "little_widget_redpacket_top_banner", "take_cash_dialog", "take_cash_remind_dialog",
            "take_cash_small_bottom_banner", "take_cash_small_dialog", "withdraw_bottom_banner",
            "quick_money_challenge_top_banner", "polaris_take_cash_retetion_dialog", "banner_withdraw_box_guide",
            "new_user_first_day_preview", "new_user_one_week_gift_dialog", "senior_user_gift_dialog",
            "senior_user_gift_dialog_v2", "polaris_retetion_dialog", "polaris_half_login_dialog",
            "polaris_login_retain_dialog", "game_center_top_banner", "mini_game_top_banner",
            "play_games_guide_tips", "ug_lottery_dialog", "ug_lottery2_dialog",
            "marketing_task_dialog", "marketing_task_dialog_p0", "exposure_task_tip_bottom_banner",
            "exposure_task_tip_top_banner", "continue_task_top_banner_in_consumer", "reading_task_dialog",
            "produce_income_push_top_banner", "operation_activity_popup", "ecom_bottom_tab_tips_on_benefit",
            "ecom_bottom_tab_tips_on_mall", "ecommerce_coupon_dialog", "ecommerce_coupon_dialog_unblock",
            "bookmall_ecom_popup", "bookmall_ecom_coupon_urge", "bookmall_ecom_auth_guidance",
            "bookmall_ecom_qcpx_coupon", "ec_qcpx_coupon_push_popup", "expend_ec_coupon_bottom_banner",
            "series_mall_tab_external_free_guide", "series_mall_tab_internal_free_guide", "series_mall_top_tab_migration_guide_tips",
            "community_guide_paid_story_tab_tips", "novel_ugc_published_milestone_popup", "profile_tab_double_col_switch_guide",
            "seriesvideo_screen_shot_share_popup", "short_video_retention_popup_dialog", "enable_notification_remind_dialog",
            "enable_notification_remind_dialog_v2", "import_guidance_recommend_book_dialog", "mine_bc_account_auth_guide_bottom_pop",
            "mine_bc_creator_claim_bottom_pop", "topics_empty_state_bottom_banner", "video_mall_search_side_btn_guide",
            "staggered_pager_swiper_down_guide", "new_video_double_recommend_dialog", "series_post_publish_entrance_guide",
    };

    /** 关键词兜底：ID 不在表里、但明显是发钱 / 领券 / 任务 / 会员引导类，也一并拦。 */
    private static final String[] KEYWORDS = {
            "red_packet", "redpacket", "red_envelope", "take_cash", "withdraw",
            "coupon", "lottery", "piggy", "marketing", "ecom", "incentive",
            "retetion", "retention", "half_login", "signin", "sign_in", "checkin",
            "exposure_task", "reading_task", "new_user", "series_mall_tab",
            "ad_", "_ad_", "ad_free", "without_ad", "no_ad_"
    };

    private static final Set<String> SET = new HashSet<String>();

    static {
        for (String s : BLOCK) {
            SET.add(s);
        }
    }

    private PopIds() {
    }

    public static boolean blocked(String id) {
        if (id == null || id.length() == 0) {
            return false;
        }
        if (SET.contains(id)) {
            return true;
        }
        String low = id.toLowerCase();
        for (String k : KEYWORDS) {
            if (low.contains(k)) {
                return true;
            }
        }
        return false;
    }

    public static int size() {
        return SET.size();
    }
}
