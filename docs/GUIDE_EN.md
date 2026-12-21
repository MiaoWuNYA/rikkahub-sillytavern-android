# Lantern · Guide

> [← Back to home](../README.md) · Bookmarks: [Quick start](#start) · [Download](#download) · [Relationship to upstream](#upstream) · [Contributing](#contribute) · [Credits](#credits)

---

<a name="start"></a>

## 🚀 Quick start

1. Grab the latest APK from [Releases](https://github.com/MiaoWuNYA/rikkahub-sillytavern-android/releases/latest) (`arm64-v8a`, Android 8.0+)
2. Settings → Models & Services → **Providers**, add your API; then **Default models & prompts** to pick models for chat / title / compression
3. Start chatting. Want more:
   - **Import a character card** (Assistants page → import, PNG / V2 / V3 JSON; lorebooks and presets come along automatically)
   - **Import lorebooks / presets / regex / QR** (Settings → Extensions)
   - **Try a SillyTavern theme** (Settings → Preferences → Chat appearance → import theme)
   - **Add plugins** (Settings → Plugins → import ZIP; [bundled plugins](FEATURES_EN.md#plugins) work out of the box)

> In-app update: Settings → About → Check for updates (GitHub Releases API, with an auto-fallback mirror for mainland China)

---

<a name="download"></a>

## 📦 Download

| Channel | Description |
|---|---|
| **Stable** | Versioned releases (`2.5.6.N`; historical versions used `2.5.4fixN` — installs upgrade over them directly) on [Releases](https://github.com/MiaoWuNYA/rikkahub-sillytavern-android/releases) |
| **Nightly** | Actions build twice daily (skipped if no commit in the past 24h) and overwrite the [nightly](https://github.com/MiaoWuNYA/rikkahub-sillytavern-android/releases/tag/nightly) prerelease; versions advance by date (`2.5.6.YYYYMMDD`) |
| **Manual builds** | Every push produces an APK artifact on [Actions](https://github.com/MiaoWuNYA/rikkahub-sillytavern-android/actions) (build page → Artifacts → `rikkahub-plus-fresh`; sign-in required) |
| **In-app update** | Settings → About → Check for updates (GitHub Releases API, with a mainland-China-reachable mirror fallback) |

> Only a single `arm64-v8a` APK is published, supporting Android 8.0 (API 26) and above.

---

<a name="upstream"></a>

## ✅ Relationship to upstream

- **Everything preserved**: Material You theming, multi-provider support, streaming, conversation forking & regeneration, message edit / delete / translate, full-text search (jieba), favorites, image generation, TTS / ASR, MCP, workspace sandbox (multi-tab terminal + shell compatibility mode), backup (S3 / WebDAV), web chat endpoint, and chat export all work as before
- **Already merged with upstream**: `rikkahub/rikkahub` master **v2.5.6** (2026-10, includes the provider advanced-settings tab with custom request headers, memory copying when duplicating an assistant, the MCP OAuth callback moving to localhost to dodge WAF 403s, `$ref` inlining for MCP tool input schemas, Gemini Interactions API support, Claude Opus/Sonnet 5.5 and Gemini 4 model registry entries, per-provider model-list collapsing, the `chart_display` local tool, and an export option that omits reasoning)
- **Versus the intermediate mingli2 branch**: beyond tavern enhancements, this branch adds prompt prefix caching, semantic memory RAG & rolling compression, Jev decisioning, proxy-station compatibility & anti-empty-reply, Doubao voice, and privacy hardening
- **New since v2.5.6**: the academic system moved out of the app into a plugin, the calories & protein plugin, session-aware HTTP and image decoding in the plugin sandbox, detail-page data cards, the update check moving to the GitHub Releases API, Jev decisioning, and a fix for the proactive-message foreground service crashing on startup
- **Merging upstream**: see the conflict handbook in [DIVERGENCE.md](../DIVERGENCE.md)

---

<a name="contribute"></a>

## 🤝 Contributions welcome

Contributions are always welcome! Bug reports, suggestions, and code are all appreciated:

- Bug reports / suggestions: [Issues](https://github.com/MiaoWuNYA/rikkahub-sillytavern-android/issues)
- Code: just Fork + PR — no permission needed

---

<a name="credits"></a>

## 🙏 Credits

This project stands on the shoulders of others:

| Project | Relationship | License |
|---|---|---|
| [rikkahub/rikkahub](https://github.com/rikkahub/rikkahub) | **Original upstream** — all base functionality comes from it | AGPL-3.0 |
| [heikeyangle-code/rikkahub-plus](https://github.com/heikeyangle-code/rikkahub-plus) | **Direct upstream (intermediate fork)** — author of the tavern system, macro engine, slash commands, group chats | AGPL-3.0 |
| [sue1231513/orangechat](https://github.com/sue1231513/orangechat) | Same-origin fork — this project introduced **couples space / life hub / three-layer memory / chat appearance customization / QuickJS plugin system** from it and its downstream | AGPL-3.0 |
| [lingwangshu018/Tumin](https://github.com/lingwangshu018/Tumin) | Downstream of orangechat — see above | AGPL-3.0 |
| [ExTV/rikkahub-agent](https://github.com/ExTV/rikkahub-agent) | Same-origin fork — reference for some device-toolbox implementations | AGPL-3.0 |
| [YaeNovin/Rikkahub-Revised](https://github.com/YaeNovin/Rikkahub-Revised) | Same-origin fork — this project ported **semantic memory RAG** and **rolling context compression** from it | AGPL-3.0 |
| [SillyTavern/SillyTavern](https://github.com/SillyTavern/SillyTavern) | The compatibility target; the **semantics and format specs** of cards / lorebooks / macros / slash commands follow its official implementation (AGPL-3.0). No code was copied from it | AGPL-3.0 |

This repository and its upstreams are all **AGPL-3.0** licensed; this fork continues under the same license. Copyright of each upstream project belongs to its authors — thank you for open-sourcing.
