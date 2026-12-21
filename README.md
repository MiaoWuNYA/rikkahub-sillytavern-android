<div align="center">

<img src="docs/huadeng-icon.png" width="96" alt="Lantern icon"/>

# RikkaHub Plus · Lantern

### An **AI chat client** for Android that is also a **SillyTavern**-compatible endpoint

**Chat out of the box · prefix caching saves tokens · memory that doesn't fade · character cards / lorebooks / presets imported with official SillyTavern semantics**

[**English**](README.md) | [**简体中文**](README_CN.md) | [Divergence map](DIVERGENCE_EN.md)

[![Website](https://img.shields.io/badge/Website-rikkahub.luoca.cn-8f4c00)](https://rikkahub.luoca.cn/) [![Docs](https://img.shields.io/badge/Docs-docs-8f4c00)](https://rikkahub.luoca.cn/docs/) [![Release](https://img.shields.io/github/v/release/MiaoWuNYA/rikkahub-sillytavern-android?label=release&color=brightgreen)](https://github.com/MiaoWuNYA/rikkahub-sillytavern-android/releases)
[![License](https://img.shields.io/badge/license-AGPL--3.0-blue)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://github.com/MiaoWuNYA/rikkahub-sillytavern-android/releases)
[![Stars](https://img.shields.io/github/stars/MiaoWuNYA/rikkahub-sillytavern-android?color=yellow)](https://github.com/MiaoWuNYA/rikkahub-sillytavern-android/stargazers)

</div>

> **A deeply customized fork of [RikkaHub](https://github.com/rikkahub/rikkahub)**, natively implemented in Kotlin + Jetpack Compose.
>
> - **Just want a good AI chat app**: plug in any API and start talking — multi-provider, streaming, voice calls, plugin tools, memory, cache savings.
> - **Migrating from desktop SillyTavern**: character cards, lorebooks, presets, regex and themes import losslessly with official semantics — no Termux, no Node.js.
>
> Both routes share the same client and don't interfere with each other.

**Website & docs**: [rikkahub.luoca.cn](https://rikkahub.luoca.cn/) · [Documentation](https://rikkahub.luoca.cn/docs/)

---

## 📸 Screenshots

| Tavern compatibility | Memory & caching |
|---|---|
| <img src="docs/screenshots-en/tavern-cards.jpg" width="280" alt="Cards"> | <img src="docs/screenshots-en/memory.jpg" width="280" alt="Memory"> |

| HuaDeng Settings | Plugin system |
|---|---|
| <img src="docs/screenshots-en/huadeng-toggles.jpg" width="280" alt="HuaDeng toggles"> | <img src="docs/screenshots-en/plugins.jpg" width="280" alt="Plugins"> |

---

## 💖 Sponsors

| Icon | Sponsor | Description | Link |
|:---:|---|---|---|
| <img src="docs/sponsors/shatang.png" width="56" height="56" alt="砂糖酒馆"/> | [**砂糖酒馆**](https://ai.ota1245.top/) | Provides stable RP models and supports the ongoing improvement of this app | [Visit →](https://ai.ota1245.top/) |
| <img src="docs/sponsors/apophiscode.png" width="56" height="56" alt="ApophisCode"/> | [**ApophisCode**](https://www.apophiscode.com/r/rikkahub) | This project's AI capability is sponsored by the ApophisCode Seed Program, offering low-cost, stable access to mainstream LLM APIs | [Visit →](https://www.apophiscode.com/r/rikkahub) |
| 💬 | [**Rikkahub·华灯 QQ Group**](http://qm.qq.com/cgi-bin/qm/qr?_wv=1027&k=XXbZtPG3SrT0QoGtn-19_rChhGgfCzh7&authKey=ww4WCnqfe%2BoKe68oaNW897iGbxMivTPwcfCoYhUYeHN40Bv2QGmyx8hco7Cxw6mO&noverify=0&group_code=1129035651) | Group ID 1129035651: faster replies, fast downloads and free community models | [Join →](http://qm.qq.com/cgi-bin/qm/qr?_wv=1027&k=XXbZtPG3SrT0QoGtn-19_rChhGgfCzh7&authKey=ww4WCnqfe%2BoKe68oaNW897iGbxMivTPwcfCoYhUYeHN40Bv2QGmyx8hco7Cxw6mO&noverify=0&group_code=1129035651) |

---

## ✨ Features

| Icon | Feature | Link |
|:---:|---|---|
| ⚡ | [Prompt prefix cache optimization](docs/FEATURES_EN.md#cache) | [View →](docs/FEATURES_EN.md#cache) |
| 🧠 | [Memory & long conversations](docs/FEATURES_EN.md#memory) | [View →](docs/FEATURES_EN.md#memory) |
| 🧿 | [Jev decisioning](docs/FEATURES_EN.md#jev) | [View →](docs/FEATURES_EN.md#jev) |
| 🧩 | [Plugin system](docs/FEATURES_EN.md#plugins) | [View →](docs/FEATURES_EN.md#plugins) |
| 🍺 | [SillyTavern compatibility](docs/TAVERN_EN.md#tavern) | [View →](docs/TAVERN_EN.md#tavern) |
| 🗼 | [Proxy-station compatibility & anti-empty-reply](docs/FEATURES_EN.md#proxy) | [View →](docs/FEATURES_EN.md#proxy) |
| 🔊 | [Doubao voice](docs/FEATURES_EN.md#voice) | [View →](docs/FEATURES_EN.md#voice) |
| 📱 | [On-device augmentation](docs/FEATURES_EN.md#phone) | [View →](docs/FEATURES_EN.md#phone) |
| 🎨 | [Appearance & themes](docs/FEATURES_EN.md#appearance) | [View →](docs/FEATURES_EN.md#appearance) |
| 🛠 | [Skills & tools](docs/FEATURES_EN.md#tools) | [View →](docs/FEATURES_EN.md#tools) |
| 💞 | [Companionship](docs/FEATURES_EN.md#companionship) | [View →](docs/FEATURES_EN.md#companionship) |
| 🏮 | [HuaDeng Settings](docs/SETTINGS_EN.md#settings) | [View →](docs/SETTINGS_EN.md#settings) |
| 🛡 | [Privacy & stability](docs/SETTINGS_EN.md#privacy) | [View →](docs/SETTINGS_EN.md#privacy) |
| 🔍 | [Common needs and where they map](docs/FEATURES_EN.md#needs) | [View →](docs/FEATURES_EN.md#needs) |
| 🚀 | [Quick start](docs/GUIDE_EN.md#start) | [View →](docs/GUIDE_EN.md#start) |
| 📦 | [Download](docs/GUIDE_EN.md#download) | [View →](docs/GUIDE_EN.md#download) |
| ✅ | [Relationship to upstream](docs/GUIDE_EN.md#upstream) | [View →](docs/GUIDE_EN.md#upstream) |
| 🙏 | [Credits](docs/GUIDE_EN.md#credits) | [View →](docs/GUIDE_EN.md#credits) |

---

## 🙏 Thanks

This project stands on the shoulders of others: thanks to the upstream project and to all authors and contributors of the same-origin forks — the tavern system, memory, plugins, appearance customization and other fork features all come from their open-source work. And thanks to everyone who submitted PRs, reported issues or shared suggestions. This branch would not exist without you.

Project provenance and licenses are listed in [Credits](docs/GUIDE_EN.md#credits). This project and its upstreams are all **AGPL-3.0** licensed.

---

Thanks to [砂糖酒馆](https://ai.ota1245.top/) for supporting the ongoing improvement of this app and for providing stable RP models!

## 💖 Sponsors

| Icon | Sponsor | Description | Link |
|:---:|---|---|---|
| <img src="docs/sponsors/shatang.png" width="56" height="56" alt="砂糖酒馆"/> | [**砂糖酒馆**](https://ai.ota1245.top/) | Provides stable RP models and supports the ongoing improvement of this app | [Visit →](https://ai.ota1245.top/) |
| <img src="docs/sponsors/apophiscode.png" width="56" height="56" alt="ApophisCode"/> | [**ApophisCode**](https://www.apophiscode.com/r/rikkahub) | This project's AI capability is sponsored by the ApophisCode Seed Program, offering low-cost, stable access to mainstream LLM APIs | [Visit →](https://www.apophiscode.com/r/rikkahub) |
| 💬 | [**Rikkahub·华灯 QQ Group**](http://qm.qq.com/cgi-bin/qm/qr?_wv=1027&k=XXbZtPG3SrT0QoGtn-19_rChhGgfCzh7&authKey=ww4WCnqfe%2BoKe68oaNW897iGbxMivTPwcfCoYhUYeHN40Bv2QGmyx8hco7Cxw6mO&noverify=0&group_code=1129035651) | Group ID 1129035651: faster replies, fast downloads and free community models | [Join →](http://qm.qq.com/cgi-bin/qm/qr?_wv=1027&k=XXbZtPG3SrT0QoGtn-19_rChhGgfCzh7&authKey=ww4WCnqfe%2BoKe68oaNW897iGbxMivTPwcfCoYhUYeHN40Bv2QGmyx8hco7Cxw6mO&noverify=0&group_code=1129035651) |

Thanks to the ApophisCode Seed Program for providing AI support to open-source projects. ApophisCode offers low-cost, stable access to mainstream LLM APIs.

---

<div align="center">

If this fork is useful to you, please leave a ⭐ Star ✨

</div>
