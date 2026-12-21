# Lantern · Settings & privacy

> [← Back to home](../README.md) · Bookmarks: [HuaDeng settings](#settings) · [Privacy & stability](#privacy)

---

<a name="settings"></a>

## 🏮 HuaDeng Settings (fork-exclusive)

Settings → **HuaDeng Settings** collects this fork's compatibility and helper features on one page. Global switches apply to all assistants (per-assistant switches can override).

### Compatibility & helpers

| Switch | Description |
|---|---|
| **Proxy fix** | Auto-fixes the three classic pathologies of Gemini via OpenAI-compatible proxies (off by default) |
| **Anti-empty-reply** | Gemini empty-reply auto-perturb retry + system prompt into the conversation flow (off by default) |
| **Transient-content pruning** | Web-search results, images, audio and video older than two turns stop being sent each request (placeholders carry the message ID) — a large token saving on image- and search-heavy chats |
| **Clean simple mode** | Hides the couples space, life hub and similar entries, and stops registering their tools — cleaner UI, fewer tokens |
| **Rolling context compression** | Compresses early messages into a summary when a chat grows long. Turning it off disables auto-compression (per-assistant switches still work) |
| **Tool result truncation** | Tool output over 32KB is truncated and saved to a file. Try turning it off if a proxy station breaks tool calls |
| **System prompt escaping** | Converts `<` `>` in system messages to HTML entities to bypass proxy WAFs (enable on `upstream_content_rejected`) |

### Access & automation

Five entries: WeChat Bot, QQ Bot, AI proactive messaging, Security settings, and Author's note.

> **Security settings** (Settings → Security): the global tool-call approval policy — **force-confirm all tool calls** (confirm before every execution) or **auto-approve all tool calls** (skip approval; use with caution). They are mutually exclusive. The former is off by default; the latter is on by default.

### Jev decisioning

The configuration page for the TypeSafe System One judge model: API base URL / key / model name, a confidence-threshold slider, and the two takeover switches (automatic memory screening, judge tool). See [Jev decisioning](FEATURES_EN.md#jev).

---

<a name="privacy"></a>

## 🛡 Privacy & Stability

### Privacy hardening

- **Sanitized request logging**: request-header allowlist, prompt / schema / binary / credential redaction, secret masking and size caps on error messages
- **Tool approval boundaries**: clipboard / screen-time / shell require approval on every execution; file tools require it for writes; screen-time queries are scope-limited and never expose package names
- **Backup-restore resource budget**: entry counts and per-entry / total decompression sizes are capped against malicious archives
- **Daily file cleanup**: chat attachments and generated images can auto-expire by retention days (off by default)
- **Firebase telemetry off by default**: Google services and Crashlytics only activate with a build property
- **Plugin sandbox**: see [Plugins → Security](FEATURES_EN.md#plugins)

### Stability

- **Foreground-service keep-alive**: generation survives app switching
- **SSE long-connection hardening**: OkHttp 30s PING keep-alive; event-stream requests disable caching and compression so proxies no longer buffer streaming output
- **Smooth database upgrades**: every schema change ships as an explicit migration — existing data upgrades losslessly; migrations are idempotent
- Consistent-snapshot backup import with safe startup recovery, PickVisualMedia image picking, and many fixes
