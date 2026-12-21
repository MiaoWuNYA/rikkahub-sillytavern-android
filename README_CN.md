<div align="center">

<img src="docs/huadeng-icon.png" width="96" alt="华灯图标"/>

# RikkaHub Plus · 华灯

### 安卓上的 **AI 聊天客户端**
### 兼为 **SillyTavern（酒馆）兼容端**

**开箱即聊 · 提示词缓存省 token · 记忆不失忆 · 角色卡 / 世界书 / 预设按酒馆官方语义一键导入**

[**简体中文**](README_CN.md) | [**English**](README.md) | [差异手册](DIVERGENCE.md)

[![官网](https://img.shields.io/badge/官网-rikkahub.luoca.cn-8f4c00)](https://rikkahub.luoca.cn/) [![文档](https://img.shields.io/badge/使用文档-docs-8f4c00)](https://rikkahub.luoca.cn/docs/) [![Release](https://img.shields.io/github/v/release/MiaoWuNYA/rikkahub-sillytavern-android?label=release&color=brightgreen)](https://github.com/MiaoWuNYA/rikkahub-sillytavern-android/releases)
[![License](https://img.shields.io/badge/license-AGPL--3.0-blue)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://github.com/MiaoWuNYA/rikkahub-sillytavern-android/releases)
[![Stars](https://img.shields.io/github/stars/MiaoWuNYA/rikkahub-sillytavern-android?color=yellow)](https://github.com/MiaoWuNYA/rikkahub-sillytavern-android/stargazers)

</div>

> **RikkaHub 的深度定制分支**，Kotlin + Jetpack Compose 原生实现。
>
> - **只想找个好用的 AI 聊天 App**：接上任意 API 就能聊——多供应商、流式输出、语音通话、插件工具、记忆系统、缓存省钱。
> - **想找一个安卓酒馆 App**：角色卡、世界书、预设、正则、美化主题按 SillyTavern 官方语义无损导入，无需 Termux 或 Node.js。
>
> 两条路线共用同一个客户端，互不干扰。

**官网与文档**：[rikkahub.luoca.cn](https://rikkahub.luoca.cn/) · [使用文档](https://rikkahub.luoca.cn/docs/)

---

## 📸 截图

| 酒馆兼容 | 记忆与缓存 |
|---|---|
| <img src="docs/screenshots/tavern-cards.jpg" width="280" alt="角色卡"> | <img src="docs/screenshots/memory.jpg" width="280" alt="记忆"> |

| 华灯设置 | 插件系统 |
|---|---|
| <img src="docs/screenshots/huadeng-toggles.jpg" width="280" alt="华灯开关"> | <img src="docs/screenshots/plugins.jpg" width="280" alt="插件"> |

---

## 💖 赞助商

| 图标 | 赞助商 | 说明 | 链接 |
|:---:|---|---|---|
| <img src="docs/sponsors/shatang.png" width="56" height="56" alt="砂糖酒馆"/> | [**砂糖酒馆**](https://ai.ota1245.top/) | 致力于提供稳定的 RP 模型，对本软件的完善和更新提供支持 | [点击前往 →](https://ai.ota1245.top/) |
| <img src="docs/sponsors/apophiscode.png" width="56" height="56" alt="ApophisCode"/> | [**ApophisCode**](https://www.apophiscode.com/r/rikkahub) | 本项目的 AI 能力由 ApophisCode 种子计划赞助，提供低价稳定的主流大模型 API 接入 | [点击前往 →](https://www.apophiscode.com/r/rikkahub) |
| 💬 | [**Rikkahub·华灯 QQ 交流群**](http://qm.qq.com/cgi-bin/qm/qr?_wv=1027&k=XXbZtPG3SrT0QoGtn-19_rChhGgfCzh7&authKey=ww4WCnqfe%2BoKe68oaNW897iGbxMivTPwcfCoYhUYeHN40Bv2QGmyx8hco7Cxw6mO&noverify=0&group_code=1129035651) | 群号 1129035651：反馈问题更快回复，高速下载、免费公益模型 | [点击加群 →](http://qm.qq.com/cgi-bin/qm/qr?_wv=1027&k=XXbZtPG3SrT0QoGtn-19_rChhGgfCzh7&authKey=ww4WCnqfe%2BoKe68oaNW897iGbxMivTPwcfCoYhUYeHN40Bv2QGmyx8hco7Cxw6mO&noverify=0&group_code=1129035651) |

---

## ✨ 功能一览

| 图标 | 功能 | 直达 |
|:---:|---|---|
| ⚡ | [提示词前缀缓存优化](docs/FEATURES_CN.md#cache) | [点击查看 →](docs/FEATURES_CN.md#cache) |
| 🧠 | [记忆与长对话](docs/FEATURES_CN.md#memory) | [点击查看 →](docs/FEATURES_CN.md#memory) |
| 🧿 | [Jev 智能决策](docs/FEATURES_CN.md#jev) | [点击查看 →](docs/FEATURES_CN.md#jev) |
| 🧩 | [插件系统](docs/FEATURES_CN.md#plugins) | [点击查看 →](docs/FEATURES_CN.md#plugins) |
| 🍺 | [酒馆深度兼容](docs/TAVERN_CN.md#tavern) | [点击查看 →](docs/TAVERN_CN.md#tavern) |
| 🗼 | [中转站兼容与防空回复](docs/FEATURES_CN.md#proxy) | [点击查看 →](docs/FEATURES_CN.md#proxy) |
| 🔊 | [豆包语音](docs/FEATURES_CN.md#voice) | [点击查看 →](docs/FEATURES_CN.md#voice) |
| 📱 | [手机增强](docs/FEATURES_CN.md#phone) | [点击查看 →](docs/FEATURES_CN.md#phone) |
| 🎨 | [外观自定义与主题](docs/FEATURES_CN.md#appearance) | [点击查看 →](docs/FEATURES_CN.md#appearance) |
| 🛠 | [技能与工具](docs/FEATURES_CN.md#tools) | [点击查看 →](docs/FEATURES_CN.md#tools) |
| 💞 | [情感陪伴](docs/FEATURES_CN.md#companionship) | [点击查看 →](docs/FEATURES_CN.md#companionship) |
| 🏮 | [华灯设置](docs/SETTINGS_CN.md#settings) | [点击查看 →](docs/SETTINGS_CN.md#settings) |
| 🛡 | [隐私与稳定性](docs/SETTINGS_CN.md#privacy) | [点击查看 →](docs/SETTINGS_CN.md#privacy) |
| 🔍 | [常见需求对照](docs/FEATURES_CN.md#needs) | [点击查看 →](docs/FEATURES_CN.md#needs) |
| 🚀 | [快速开始](docs/GUIDE_CN.md#start) | [点击查看 →](docs/GUIDE_CN.md#start) |
| 📦 | [下载](docs/GUIDE_CN.md#download) | [点击查看 →](docs/GUIDE_CN.md#download) |
| ✅ | [与上游的关系](docs/GUIDE_CN.md#upstream) | [点击查看 →](docs/GUIDE_CN.md#upstream) |
| 🙏 | [致谢与版权](docs/GUIDE_CN.md#credits) | [点击查看 →](docs/GUIDE_CN.md#credits) |

---

## 🙏 致谢

本项目站在前人的肩膀上：感谢上游项目与所有同源分支的作者和贡献者——酒馆系统、记忆、插件、外观自定义等特色功能都源自他们的开源工作；也感谢所有提交 PR、反馈问题与提供建议的朋友，这个分支离不开大家。

各项目来源与许可证详见 [致谢与版权说明](docs/GUIDE_CN.md#credits)。本项目与上游均为 **AGPL-3.0** 许可。

---

感谢供应商[砂糖酒馆](https://ai.ota1245.top/) 对本软件的完善和更新支持，砂糖酒馆致力于提供稳定的 RP 模型！

## 💖 赞助商

| 图标 | 赞助商 | 说明 | 链接 |
|:---:|---|---|---|
| <img src="docs/sponsors/shatang.png" width="56" height="56" alt="砂糖酒馆"/> | [**砂糖酒馆**](https://ai.ota1245.top/) | 致力于提供稳定的 RP 模型，对本软件的完善和更新提供支持 | [点击前往 →](https://ai.ota1245.top/) |
| <img src="docs/sponsors/apophiscode.png" width="56" height="56" alt="ApophisCode"/> | [**ApophisCode**](https://www.apophiscode.com/r/rikkahub) | 本项目的 AI 能力由 ApophisCode 种子计划赞助，提供低价稳定的主流大模型 API 接入 | [点击前往 →](https://www.apophiscode.com/r/rikkahub) |
| 💬 | [**Rikkahub·华灯 QQ 交流群**](http://qm.qq.com/cgi-bin/qm/qr?_wv=1027&k=XXbZtPG3SrT0QoGtn-19_rChhGgfCzh7&authKey=ww4WCnqfe%2BoKe68oaNW897iGbxMivTPwcfCoYhUYeHN40Bv2QGmyx8hco7Cxw6mO&noverify=0&group_code=1129035651) | 群号 1129035651：反馈问题更快回复，高速下载、免费公益模型 | [点击加群 →](http://qm.qq.com/cgi-bin/qm/qr?_wv=1027&k=XXbZtPG3SrT0QoGtn-19_rChhGgfCzh7&authKey=ww4WCnqfe%2BoKe68oaNW897iGbxMivTPwcfCoYhUYeHN40Bv2QGmyx8hco7Cxw6mO&noverify=0&group_code=1129035651) |

感谢 ApophisCode 种子计划对开源项目提供 AI 支持。ApophisCode 提供低价稳定的主流大模型 API 接入。

---

<div align="center">

如果这个分支对你有用，欢迎点一个 ⭐ Star ✨

</div>
