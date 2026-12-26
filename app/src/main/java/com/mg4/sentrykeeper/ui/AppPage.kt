package com.mg4.sentrykeeper.ui

/**
 * 五个顶层页面。导航标签与页面标题共用 [label]，保证两处永远一致；
 * 页面切换只改一个 StateFlow，不引导航库。
 */
enum class AppPage(val label: String) {
    WATCHING("看守状态"),
    ACTIVITY("最近活动"),
    SETTINGS("设置"),
    HELP("使用说明"),
    ABOUT("关于"),
}
