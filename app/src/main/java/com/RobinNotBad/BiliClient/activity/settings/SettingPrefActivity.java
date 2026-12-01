package com.RobinNotBad.BiliClient.activity.settings;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.os.Build;
import android.util.Log;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.List;

public class SettingPrefActivity extends RefreshListActivity {

    @SuppressLint({"MissingInflatedId", "SetTextI18n", "InflateParams"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPageName("偏好设置");
        Log.e("debug", "进入偏好设置");

        final List<SettingSection> sectionList = new ArrayList<>() {
            {
                add(new SettingSection("title", "功能", "", "", ""));
                add(new SettingSection("switch", "长按复制", "copy_enable", getString(R.string.desc_copy_enable), "true"));
                add(new SettingSection("switch", "创作中心", "creative_enable", getString(R.string.desc_creative_enable),
                        "true"));
                add(new SettingSection("switch", "搜索建议", "search_suggestions_enable",
                        getString(R.string.desc_search_suggestions_enable), "true"));
                add(new SettingSection("switch", getString(R.string.search_show_category_tabs), SharedPreferencesUtil.SEARCH_SHOW_CATEGORY_TABS,
                        getString(R.string.search_show_category_tabs_desc), "false"));
                add(new SettingSection("switch", "默认搜索内容", SharedPreferencesUtil.SEARCH_DEFAULT_CONTENT_ENABLE,
                        getString(R.string.desc_search_default_content_enable), "false"));
                add(new SettingSection("switch", "识别链接", "link_enable", getString(R.string.desc_link_enable), "true"));
                add(new SettingSection("switch", "始终使用中继", "relay_always_on",
                        "关闭后 B 站流量全部直连，开启后全部经过中继；不会自动切换。启动失败时也可手动选择仅本次启用。", "false"));
                add(new SettingSection("title", "设备性能", "", "", ""));
                add(new SettingSection("choose3", "设备性能模式", SharedPreferencesUtil.DEVICE_PROFILE_OVERRIDE,
                        getString(R.string.desc_device_profile_override), "0",
                        new String[]{"自动判断", "强制兼容", "强制高性能"}));
                add(new SettingSection("switch", "新动态数量检查", SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE,
                        getString(R.string.desc_dynamic_update_check_enable), "true"));
                add(new SettingSection("switch", getString(R.string.dynamic_up_list_enable),
                        SharedPreferencesUtil.DYNAMIC_UP_LIST_ENABLE,
                        getString(R.string.dynamic_up_list_enable_desc), "true"));
                add(new SettingSection("switch", "消息数量检查", SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE,
                        getString(R.string.desc_message_update_check_enable), "true"));
                add(new SettingSection("switch", getString(R.string.message_menu_arrow_dot), SharedPreferencesUtil.MESSAGE_MENU_ARROW_DOT_ENABLE,
                        getString(R.string.message_menu_arrow_dot_desc), "true"));
                add(new SettingSection("switch", "私信自动已读", SharedPreferencesUtil.PRIVATE_MSG_AUTO_READ_ENABLE,
                        getString(R.string.desc_private_msg_auto_read_enable), "true"));
                add(new SettingSection("switch", "我的关注列表分组", SharedPreferencesUtil.FOLLOW_GROUP_MODE,
                        getString(R.string.desc_follow_group_mode), "false"));
                add(new SettingSection("switch", "夜深了", SharedPreferencesUtil.NIGHT_REMINDER_ENABLE,
                        getString(R.string.desc_night_reminder), "true"));
                add(new SettingSection("title", "优化", "", "", ""));
                add(new SettingSection("switch", "禁用返回键", "back_disable", getString(R.string.desc_back_disable),
                        "false"));
                add(new SettingSection("switch", getString(R.string.topbar_back_disabled),
                        SharedPreferencesUtil.TOPBAR_BACK_DISABLED, getString(R.string.topbar_back_disabled_desc), "false"));
                add(new SettingSection("choose", getString(R.string.topbar_back_range),
                        SharedPreferencesUtil.TOPBAR_BACK_FULL_WIDTH, getString(R.string.topbar_back_range_desc),
                        "true", new String[]{getString(R.string.topbar_back_range_full), getString(R.string.topbar_back_range_local)}));
                add(new SettingSection("switch", "主页防误滑退出", SharedPreferencesUtil.HOME_SWIPE_DISMISS_DISABLE,
                        "开启后，推荐、热门、动态等主页不会被系统滑动手势直接关闭；详情页仍可滑动返回。重进主页后生效。", "true"));
                add(new SettingSection("switch", "禁止视频在相册中显示", "save_ban_gallery", getString(R.string.desc_ban_gallery),
                        "true"));
                add(new SettingSection("switch", "请求JPG格式图片", "image_request_jpg",
                        getString(R.string.desc_img_request_jpg), "false"));
                add(new SettingSection("switch", "保留已安装的更新包", SharedPreferencesUtil.KEEP_UPDATE_PACKAGE,
                        "开启后，安装新版本时不会自动删除已使用的更新 APK；可以在更新页面手动删除。", "false"));

                add(new SettingSection("title", "视觉", "", "", ""));
                add(new SettingSection("switch", "加载渐入渐出动画", SharedPreferencesUtil.LOAD_TRANSITION,
                        getString(R.string.desc_load_transition),
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP ? "true" : "false"));
                add(new SettingSection("switch", getString(R.string.disable_page_motion),
                        com.RobinNotBad.BiliClient.util.PageMotion.DISABLED, getString(R.string.disable_page_motion_desc), "false"));
                add(new SettingSection("switch", "翻动时不加载图片", "image_no_load_onscroll",
                        getString(R.string.desc_img_no_load_onscroll), "false"));
                add(new SettingSection("switch", "异步加载布局", SharedPreferencesUtil.ASYNC_INFLATE_ENABLE,
                        getString(R.string.desc_async_inflate_enable), "true"));
                add(new SettingSection("switch", "新提示信息显示方式", SharedPreferencesUtil.SNACKBAR_ENABLE,
                        "打开此选项，会启用新提示信息显示方式", "true"));

                add(new SettingSection("title", "表冠", "", "", ""));
                add(new SettingSection("switch", "启用表冠适配", "ui_rotatory_enable",
                        getString(R.string.setting_lab_ui_rotatory), "false"));
                add(new SettingSection("input_float", "表冠适配灵敏度（Recycler）", "ui_rotatory_recycler", "", "0"));
                add(new SettingSection("input_float", "表冠适配灵敏度（Scroll）", "ui_rotatory_scroll", "", "0"));

            }
        };

        recyclerView.setHasFixedSize(true);

        SettingsAdapter adapter = new SettingsAdapter(this, sectionList);
        setAdapter(adapter);

        setRefreshing(false);

    }

}
