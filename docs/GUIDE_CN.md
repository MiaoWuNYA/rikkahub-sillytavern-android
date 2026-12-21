# 华灯 · 上手指南

> [← 返回主页](../README_CN.md) · 书签：[快速开始](#start) · [下载](#download) · [与上游关系](#upstream) · [协作](#contribute) · [致谢与版权](#credits)

---

<a name="start"></a>

## 🚀 快速开始

1. 到 [Releases](https://github.com/MiaoWuNYA/rikkahub-sillytavern-android/releases/latest) 下载最新 APK（`arm64-v8a`，Android 8.0+）
2. **配模型**：设置 → 模型与服务 → **提供商**，添加你的 API；再到**默认模型和提示词**给对话/标题/压缩分别选模型
3. 开始聊天。想要更多：
   - **导入角色卡**（助手页 → 导入，支持 PNG 卡 / V2 / V3 JSON，世界书和预设自动带进来）
   - **导入世界书 / 预设 / 正则 / QR**（设置 → 扩展管理）
   - **换个酒馆主题**（设置 → 偏好设置 → 聊天外观自定义 → 导入酒馆主题）
   - **加插件**（设置 → 插件管理 → 导入 ZIP，[内置插件](FEATURES_CN.md#plugins)开箱可用）

> 应用内更新：设置 → 关于 → 检查更新（走 GitHub Releases API，国内镜像自动回退）

---

<a name="download"></a>

## 📦 下载

| 渠道 | 说明 |
|---|---|
| **稳定版** | [Releases](https://github.com/MiaoWuNYA/rikkahub-sillytavern-android/releases) 按版本发布（`2.5.6.N`，历史版本曾是 `2.5.4fixN`，可直接覆盖安装升级） |
| **Nightly** | Actions 每天两次自动构建（过去 24 小时无新提交则跳过），覆盖 [nightly](https://github.com/MiaoWuNYA/rikkahub-sillytavern-android/releases/tag/nightly) 预发布；版本按日期推进（`2.5.6.YYYYMMDD`） |
| **手动构建产物** | 每次推送在 [Actions](https://github.com/MiaoWuNYA/rikkahub-sillytavern-android/actions) 产出 APK Artifact（构建页底部「Artifacts → rikkahub-plus-fresh」，需登录） |
| **应用内更新** | 设置 → 关于 → 检查更新（GitHub Releases API，国内可达镜像自动回退） |

> 仅提供 `arm64-v8a` 单一架构 APK，支持 Android 8.0（API 26）及以上。

---

<a name="upstream"></a>

## ✅ 与上游的关系

- **上游功能全部保留**：Material You 主题、多供应商、流式生成、会话分叉与重新生成、消息编辑 / 删除 / 翻译、全文搜索（jieba）、收藏、图片生成、TTS / ASR、MCP、工作区沙箱（终端多 Tab + Shell 兼容模式）、备份（S3 / WebDAV）、网络对话端、聊天导出等一切照旧
- **已合入上游版本**：`rikkahub/rikkahub` master **v2.5.6**（2026-10，含提供商高级设置 tab 与自定义请求头、复制助手时一并复制记忆、MCP OAuth 回调改 localhost 规避 WAF 403、MCP 工具 inputSchema 的 `$ref` 内联、Gemini Interactions API、Claude Opus/Sonnet 5.5 与 Gemini 4 注册、模型列表按供应商折叠、`chart_display` 本地工具、导出可选不含思考过程）
- **相对中间分支 mingli2**：除酒馆增强外，新增提示词前缀缓存、语义记忆 RAG 与滚动压缩、Jev 智能决策、中转站兼容与防空回复、豆包语音、隐私加固
- **v2.5.6 以来新增**：教务系统移出应用改为插件、卡路里与蛋白质记录插件、插件沙箱的会话式 HTTP 与图片解码、详情页数据卡片、更新检查改用 GitHub Releases API、Jev 智能决策接入，以及主动消息前台服务启动崩溃修复
- **合并上游**：见 [DIVERGENCE.md](../DIVERGENCE.md) 的冲突处理手册

---

<a name="contribute"></a>

## 🤝 欢迎协作

欢迎大家与我协作！无论是提 Bug、提建议还是贡献代码，都非常欢迎：

- 提 Bug / 建议：[Issues](https://github.com/MiaoWuNYA/rikkahub-sillytavern-android/issues)
- 提代码：直接 Fork + PR，无需事先申请

---

<a name="credits"></a>

## 🙏 致谢与版权说明（Credits）

本项目站在前人的肩膀上，特别感谢以下项目：

| 项目 | 关系 | 许可证 |
|---|---|---|
| [rikkahub/rikkahub](https://github.com/rikkahub/rikkahub) | **原始上游项目**，本仓库的全部基础功能来自它 | AGPL-3.0 |
| [heikeyangle-code/rikkahub-plus](https://github.com/heikeyangle-code/rikkahub-plus) | **直接上游（中间分支）**，酒馆系统、宏引擎、斜杠命令、群聊等核心增强的开发者 | AGPL-3.0 |
| [SillyTavern/SillyTavern](https://github.com/SillyTavern/SillyTavern) | **酒馆系统的兼容目标**；角色卡 / 世界书 / 宏 / 斜杠命令的**语义与格式规范**参考其官方实现（AGPL-3.0），本项目未复制其代码 | AGPL-3.0 |
| [sue1231513/orangechat](https://github.com/sue1231513/orangechat) | 同源分支，本项目从它与其下游 Tumin 引入了**情侣空间 / 生活空间 / 三层记忆 / 聊天外观自定义 / QuickJS 插件系统**等特色功能 | AGPL-3.0 |
| [lingwangshu018/Tumin](https://github.com/lingwangshu018/Tumin) | orangechat 的下游分支，同上 | AGPL-3.0 |
| [ExTV/rikkahub-agent](https://github.com/ExTV/rikkahub-agent) | 同源分支，设备工具箱的部分工具实现参考 | AGPL-3.0 |
| [YaeNovin/Rikkahub-Revised](https://github.com/YaeNovin/Rikkahub-Revised) | 同源分支，本项目从中移植了**语义记忆 RAG** 与**上下文滚动压缩** | AGPL-3.0 |

本项目与其上游均为 **AGPL-3.0** 许可，本仓库沿用同一许可证继续开源。各上游项目的版权归其原作者所有，感谢他们慷慨开源。
