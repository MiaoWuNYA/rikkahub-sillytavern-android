package me.rerere.rikkahub.ui.pages.setting

import me.rerere.rikkahub.R

internal enum class HomeGroup { GENERAL, SERVICES, DATA, ABOUT, SHORTCUT }

internal enum class HomeSetting(val group: HomeGroup, val title: Int, val keywords: String) {
    Theme(HomeGroup.GENERAL, R.string.setting_page_preferences_theme, "主题 外观 颜色 深色 夜间 壁纸 背景 玻璃 字体 theme dark glass"),
    General(HomeGroup.GENERAL, R.string.setting_page_preferences_general, "通用 通知 网络 代理 输入 滚动 重试 network proxy notification"),
    HuaDeng(HomeGroup.GENERAL, R.string.setting_page_huadeng, "华灯 决策模型 浏览器 QQ 微信 机器人 bot browser"),
    Tavern(HomeGroup.GENERAL, R.string.setting_page_tavern, "酒馆 角色卡 世界书 正则 扩展 兼容 预设 tavern regex lorebook"),
    Models(HomeGroup.SERVICES, R.string.setting_page_default_model, "默认模型 联网搜索 语音 图片 生图 model search tts asr"),
    Providers(HomeGroup.SERVICES, R.string.setting_page_providers, "模型服务商 供应商 提供商 密钥 地址 provider api key openai"),
    Web(HomeGroup.SERVICES, R.string.setting_page_web_server, "网页 服务器 局域网 web server"),
    Backup(HomeGroup.DATA, R.string.setting_page_data_backup, "数据备份 恢复 还原 同步 webdav backup restore"),
    Files(HomeGroup.DATA, R.string.setting_page_chat_storage, "聊天存储 文件 空间 清理 缓存 storage files"),
    Announcement(HomeGroup.ABOUT, R.string.setting_page_announcement, "公告 重看 announcement"),
    Onboarding(HomeGroup.ABOUT, R.string.setting_page_onboarding, "新手引导 教程 onboarding"),
    About(HomeGroup.ABOUT, R.string.setting_page_about, "关于 版本 更新 反馈 QQ群 about version"),
    Logs(HomeGroup.ABOUT, R.string.setting_page_request_logs, "请求日志 调试 http logs"),
    Stream(HomeGroup.SHORTCUT, R.string.assistant_page_stream_output, "非流式输出 流式响应 关闭流式 开启流式 串流 非串流 non-streaming nonstreaming stream output"),
}

internal fun searchHomeSettings(query: String, title: (Int) -> String): Set<HomeSetting> {
    val term = query.trim()
    return HomeSetting.entries.filterTo(linkedSetOf()) { entry ->
        if (term.isEmpty()) entry.group != HomeGroup.SHORTCUT
        else title(entry.title).contains(term, ignoreCase = true) || entry.keywords.contains(term, ignoreCase = true)
    }
}
