# Lantern · Feature details

> [← Back to home](../README.md) · Bookmarks: [Overview](#-fork-features) · [Prompt cache](#cache) · [Memory](#memory) · [Jev](#jev) · [Plugins](#plugins) · [Proxy stations](#proxy) · [Voice](#voice) · [On-device](#phone) · [Appearance](#appearance) · [Tools](#tools) · [Companionship](#companionship) · [Common needs](#-common-needs-and-where-they-map)

---

## ✨ Fork features

| | Area | In one line |
|---|---|---|
| ⚡ | **Prompt cache optimization** | Removes per-turn context divergence — long-conversation token cost drops sharply |
| 🧠 | **Memory & long conversations** | Semantic RAG + three-layer memory + rolling compression |
| 🧿 | **Jev decisioning** | Mounts the TypeSafe System One judge model: memory screening + quick Q&A for the main model |
| 🧩 | **Plugin system** | QuickJS-sandboxed plugins, ZIP import, directly callable by the AI |
| 🍺 | **Deep SillyTavern compatibility** | Cards / lorebooks / presets / regex / QR / themes, lossless with official semantics |
| 🗼 | **Proxy-station compatibility** | Auto-fixes the three classic Gemini-via-OpenAI-proxy pathologies |
| 🔊 | **Doubao voice** | TTS 2.0 + Volcengine ASR; one Agent Plan key powers voice/video calls |
| 📱 | **On-device augmentation** | 30 device tools (lazy-discovery), WeChat/QQ Bots, AI proactive messaging |
| 🏮 | **HuaDeng Settings** | One page collecting this fork's new switches |
| 🎨 | **Appearance & themes** | 7 custom colors + SillyTavern theme import |
| 🛠 | **Skills & tools** | GitHub one-click skill install, 20 new tools, DSML text tool-call compat |
| 💞 | **Companionship** | Couples space, life hub (cycle / memo / calendar / music / reading) |
| 🛡 | **Privacy & stability** | Log sanitization, approval boundaries, telemetry off, SSE & DB hardening |

<details>
<summary><b>🗺️ Where this fork sits between its two upstreams (click to expand)</b></summary>

Two upstream lineages meet here — knowing them makes the diff readable:

```
rikkahub/rikkahub (original upstream, v2.5.6)
        │
        ├──► heikeyangle-code/rikkahub-plus (intermediate fork, mingli2)
        │            │  tavern system / macro engine / slash commands / group chats
        │            ▼
        └──► MiaoWuNYA/rikkahub-sillytavern-android  ← this repo
                     │  cache optimization / plugins / memory / proxy fix / on-device
                     │
                     ├─ also from orangechat & Tumin: three-layer memory, couples space,
                     │  life hub, appearance customization, early plugin system
                     └─ also ported from Rikkahub-Revised: semantic memory RAG, rolling compression
```

- **vs. original upstream `rikkahub`**: everything preserved; the tavern/plugin/memory work is purely additive
- **vs. intermediate `heikeyangle-code/rikkahub-plus` (mingli2)**: the tavern core comes from it; this fork adds cache optimization, plugins, memory, proxy fix, voice, and privacy hardening on top
- **vs. other same-origin forks**: see [Credits](GUIDE_EN.md#credits) — feature provenance is stated per project

</details>

---

## 💬 Chat features (this fork's core enhancements)

<a name="cache"></a>

### ⚡ Prompt Prefix Cache Optimization

Major providers (DeepSeek / Kimi / Claude, etc.) offer automatic prefix caching: a byte-identical prefix to the previous request is a cache hit, billed far below the normal rate. But in chat, plenty of content changes **every turn** (timestamps, recent chats, memories, random numbers, rolling summaries) — one divergence kills the whole cache.

Drawing on the DeepSeek Harness prefix-stability design, this fork eliminates those divergence points one by one:

| Divergence point | How it's handled |
|---|---|
| Dynamic injections (recent chats, memory refs) | **Frozen anchors**: old block stays in place, new block appends at the tail |
| `{{random}}` / `{{pick}}` and other random macros | Resolved deterministically per message — history no longer re-rolls |
| Lorebooks / skills / cross-window memory / OCR / regex depth | Frozen per *user turn*, so repeated requests in a turn share a prefix |
| Macro rendering of assistant messages already in history | Frozen per message — no longer varies with time or variables |
| Time-family macros (`{{time}}`, …) | Aligned to 5-minute granularity, avoiding second-level jitter |
| Rolling compression summaries | Append-style chaining keeps the token prefix stable across compressions |
| Full memory injection / Recent Chats | Moved out of the prefix zone (the former to the context tail) |
| Multiple API keys | Sticky per session, so upstream caching isn't invalidated by key switching |
| Claude `redacted_thinking` | Preserved and replayed, keeping the thinking-block structure intact |

**Diagnostics**: a built-in **prefix divergence view** compares consecutive requests item by item, shows the common prefix and estimated hit rate, and supports **character-level diff location** — you can always see exactly why a cache missed. A **prompt viewer** also shows the exact prompt sent this turn.

> Actual results vary by conversation shape: in steady, append-only chats the hit rate improves noticeably; the exact gain depends on how often content changes and on each provider's pricing.

<a name="memory"></a>

### 🧠 Memory & Long Conversations

- **Semantic memory RAG** (ported from [Rikkahub-Revised](https://github.com/YaeNovin/Rikkahub-Revised)): memories split into FACT / EPISODIC, embedded with the vector model and retrieved via cosine similarity (with a lexical fallback of word terms + CJK bigrams); episodic memories get recency weighting; results are injected within a budget
- **Three-layer memory** (from orangechat/Tumin): a fixed-memory section (independently editable without touching the character card) + a recent-life stream (cross-conversation memory of the current chat; unread events from other conversations auto-injected) + long-term recall via lexical-overlap scoring; the stream is auto-summarized in the background past a threshold
- **Enhanced `memory_tool`**: a `list` read operation plus fact / episodic distinction — the model can review existing memories before writing or updating
- **Memory management page**: view / edit / delete entries per assistant
- **Rolling context compression**: past a threshold (auto-computed from the model's context window or set manually), a compression model rolls earlier turns into a summary (originals preserved, replaced only at request time), injected as a system message — staying in-window without losing persona or foreshadowing
- **Recent chats reference**: optionally inject the assistant's recent conversation list for cross-session continuity
- **Transient-content pruning**: web-search results / images / audio / video older than two turns are dropped from requests (with the message ID so the AI can retrieve the original via `read_history_message`)
- **First-turn auto memory**: the first turn injects the most recent memories (no relevance query exists yet), later turns recall by relevance — the AI knows you from the first message

> Memory features (memory tool / RAG / three-layer memory / cross-window life stream) are **on by default** — memory helps the AI know you better and isn't sacrificed to save context. Existing assistants keep their settings and can opt out per assistant.

<a name="jev"></a>

### 🧿 Jev decisioning (TypeSafe System One)

Settings → HuaDeng Settings → **Jev decisioning**. Jev is a dedicated small model that **only judges — it never generates text** (~100ms end to end, output tokens free). It mounts as an invisible decision layer inside the client: paste an API key and it works. Two takeover switches:

| Switch | What it does |
|---|---|
| **Automatic memory screening** | Instead of embedding-similarity retrieval, Jev judges each memory "is this relevant to the current conversation?" — no embedding API calls. Candidates are batched in parallel newest-first; anything over 50% relevance probability is injected; identity memories (what to call you, preferences) count as relevant even when not mentioned |
| **judge tool for the main model** | Gives the main model a `judge` tool (shown as "Jev 明断" in the UI): when unsure about a yes/no, multiple-choice, or rating question it asks Jev instead of guessing. A tool-routing note is injected into the system prompt so weaker models discover it too |

**Silence is a hard requirement**: whenever Jev is unavailable (no key, network failure, low confidence), memory and tools fall back to the original logic — no error dialogs, no blocking.

<a name="plugins"></a>

### 🧩 Plugin System

QuickJS-sandboxed plugins. A plugin is a ZIP package (`manifest.json` + `main.js`); import it in Settings → **Plugins**.

> The plugin system originated in orangechat / Tumin; this fork added the sandbox capabilities tool-style plugins need (session-aware HTTP, image decoding, detail-page cards).

#### What it can do

- `tools` declared in the manifest become AI-callable tools (unified `plugin_` prefix)
- **System-prompt injection**: `systemPrompt` injected directly, or `sections` each gated by a config switch (supports `file:` external files and `enc:` AES-256-GCM encrypted files)
- **Detail-page data cards**: declare `detailCard` and the plugin page calls that exported function and renders a live status card (e.g. calorie "today's intake")
- Folders, enable/disable, per-plugin config forms (text / password / boolean / select / **model picker**)
- Per-plugin `dataStore` key-value storage under `plugin_data_<id>`

#### Sandbox capabilities

| API | Purpose |
|---|---|
| `fetch(url, options)` | One-shot request, **no cookie persistence**, fail-closed host allowlist |
| **`http.*`** | Session-aware requests with a **built-in cookie jar** (saves each hop's `Set-Cookie`), binary-capable via `bytes()` / `base64()`. Built for "get a session, then log in with it" flows — academic systems, forums |
| **`image.decode(data)`** | Image → RGBA pixel array (same layout as `canvas.getImageData`). There is no canvas in the sandbox, so per-pixel work (captcha OCR, color picking) relies on it |
| `dataStore` | `set` / `get` / `del` / `list` |
| `btoa` / `atob` / `TextEncoder` / `TextDecoder` | Encoding helpers |
| `config` | Global object holding the plugin's config |

Single-threaded; 30s tool timeout, 8s detail-card timeout. **ES5 only** (`async`/`await` are preprocessed into synchronous calls).

#### Security

- Two-stage import: parse and preview the manifest, then commit
- **SHA-256 integrity check** (`.integrity`) in the plugin directory — a modified plugin is disabled automatically
- **Zip-Slip protection**: every entry's canonical path is verified on extraction
- Empty `allowedHosts` = all network requests denied
- Plugins reach only the explicitly injected bridge objects, never host capabilities

> ⚠️ Plugins are third-party code. Only import sources you trust.

#### Bundled plugins

| Plugin | Description |
|---|---|
| 🍱 **Calories & Protein** | Say "I had a bowl of beef noodles for lunch" and both the calories and the protein are recorded. Daily targets are set in plugin settings; the detail page shows today's intake and each remaining budget |
| 🌍 **AI Model World** | Profiles and benchmark scores of 600+ LLMs (data from liyupi/ai-model-world, hourly sync of Epoch AI / models.dev / LiveBench). Ask "how much does model X cost / how long is its context / is it stronger than Y / what are the cheap models" and the AI answers from the local database; one-tap data refresh |
| 🎓 **YNUFE Academic System** | Timetable / grades / exam schedule / notices / empty classrooms for Yunnan University of Finance and Economics. Credentials live in plugin settings; captchas are OCR'd locally, with an image fallback for manual entry |

All packages (source included) are in [`docs/plugins/`](plugins/); see [docs/PLUGINS_GUIDE.md](PLUGINS_GUIDE.md) for the development guide.

<details>
<summary><b>✍️ Minimal plugin example (click to expand)</b></summary>

`manifest.json`:
```json
{
  "id": "com.example.hello",
  "name": "Say hello",
  "version": "1.0.0",
  "entry": "main.js",
  "tools": [{
    "name": "hello",
    "description": "Greet someone by name",
    "parameters": [{ "name": "who", "type": "string", "required": true }]
  }],
  "allowedHosts": []
}
```

`main.js`:
```js
exports.hello = function (args) {
  var name = args && args.who ? args.who : 'world';
  return { greeting: 'Hello, ' + name + '!' };
};
```

Zip it (files must sit at the root — **no top-level folder**) and import.

</details>

<a name="proxy"></a>

### 🗼 Proxy-Station Compatibility & Anti-Empty-Reply

Classic pathologies when Gemini is accessed through OpenAI-compatible proxy stations (newapi etc.), fixed automatically:

- **Body swallowed by `reasoning_content`**: some proxies put the actual reply into the reasoning field, leaving artifacts in `content` — after the stream ends, if the body is empty while reasoning has substance, the reasoning is promoted to the body (no false positives during the thinking phase)
- **`response` prefix artifacts**: stray `response` / `Response:` leftovers at the start of the body — stripped on both streaming and non-streaming paths, even when split across deltas; boundary checks avoid mangling words like `responses`
- **Truncation**: promotion + stripping present the reply in full instead of "answer in the thinking block, half a reply in the body"

**Anti-empty-reply (global)**:

- **System prompt into the conversation flow**: SYSTEM messages convert in place to user turns (with an acknowledgment turn after the first); lorebook / persona / rolling-summary positions and content stay untouched — bypassing Gemini's safety blocking of `systemInstruction`
- **Auto-perturb retry**: on a reply with no text and no tool calls, the last user message is perturbed (add/remove periods, add space — 4 rotating variants) and retried up to 3 times

Both are off by default; enable in HuaDeng Settings or per assistant.

<a name="voice"></a>

### 🔊 Doubao Voice (Volcengine Agent Plan)

- **Doubao TTS**: Doubao speech-synthesis large model 2.0
  - `seed-tts-2.0` resource with **14 built-in 2.0 voice presets** (default Cancan 2.0, plus Kuaile Xiaodong, Tianmei Taozi, Gaoleng Yujie, …); any voice ID can be typed manually
  - Speech-rate control; audio format (mp3/wav/pcm/ogg/opus) and sample rate selectable
  - Fully parses Volcengine's concatenated-JSON chunked streaming responses; long-audio synthesis verified
  - The Agent Plan dedicated endpoint is built in as the default; standard-console users can switch back
- **Volcengine ASR**: Agent Plan `ark-xxx` keys are only valid on the dedicated `/api/v3/plan/` path — the default URL now points there; standard-console users can change it back in settings
- **One Agent Plan API key** drives both voice input and voice output

> Pairs with voice / video calls: one tap on the chat top bar enters the call screen (shown only when both TTS and ASR are configured) — local voice-activity detection → ASR incremental transcription → auto-send → streaming TTS of the reply, interruptible at any time; on hang-up the call folds into an archive card in the conversation.

<a name="phone"></a>

### 📱 On-Device Augmentation

#### Device toolbox (30 tools)

Enable it on an assistant and the AI can call phone system capabilities:

torch · vibrate · volume read/write · brightness read/write · toast · battery · storage · Wi-Fi / audio / telephony / sensor info · share · wallpaper · notifications · alarm / timer · music control · SMS reading · contacts · call log · location · app launching · open URL · media scanning · file download · open file

To save tokens it uses a **lazy-discovery meta-tool**: only one `device_toolbox` slot is registered in context. The AI calls `action=list` to fetch the catalog (parameter schemas + permission status), then `action=run` to invoke a specific tool.

#### WeChat Bot / QQ Bot

Connect an existing assistant to a messaging channel (AI, memories, and tools all reused from that assistant):

- **WeChat Bot**: QR-login with your own WeChat account (iLink protocol); HTTP long-polling receives messages → auto reply; an expired token stops the service with a notification
- **QQ Bot**: official QQ Open Platform API — enter AppID + AppSecret; WebSocket gateway for real-time send/receive with automatic token refresh

Both are off by default with a privacy risk-confirmation dialog before enabling.

#### AI proactive messaging

AlarmManager exact alarms + WorkManager fallback; the assistant reaches out at random intervals (configurable range). Generation injects context (time since last chat, current time, battery) and politely skips a trigger while a generation is running. Off by default.

<a name="appearance"></a>

### 🎨 Appearance & Themes

- **Color overrides**: 7 custom colors (primary, global text, user / AI / thinking bubbles, chat background, input field; ARGB)
- **Bubble beautification**: user / AI bubble background images + corner radius + theme-color overlay; drawer background image and **chat background image** (tinted with the chat background color)
- **Fine-grained text colors**: separate body / quote / italics colors, with Tavern-orange, warm-gold, rose, coral, lavender, sky-blue and mint presets
- **SillyTavern theme import**: one-tap import of SillyTavern beautification theme JSONs, bulk-verified against **537 real themes** (537/537 parse successfully):
  - **Layered color compositing**: theme tints (`blur_tint` → `chat_tint` → message bubble tints → background image) are composited source-over into opaque approximations following SillyTavern's render stack, so transparent-bubble themes no longer collapse into flat color blocks; 8-digit hex parsed per CSS spec as `#RRGGBBAA`
  - **Background image**: `background-image` on `#bg1` / `body` / `#chat` detected from `custom_css` (URLs auto-downloaded, data URIs decoded)
  - **Bubble styling**: `border-radius` on `.mes` / `#chat` maps to bubble corner radius; `chat_display=1` (bubble mode) enables assistant bubbles automatically
  - **Theme fonts**: ttf/otf from `@font-face` are auto-downloaded and set as the chat font (woff/woff2 ignored)
  - Also: `main_text_color` → global text, `quote/italics_text_color` → quote/italics colors, `font_scale` → font scale
- Preset palettes + HCT custom themes + dynamic color remain unchanged

<a name="tools"></a>

### 🛠 Skills & Tools

#### Skills

- **Automatic triggering**: matching keywords inject `SKILL.md` without relying on the model
- **Public skills directory** `/Rikkahub/skills`: add or remove via any file manager
- **GitHub one-click install / batch download / update detection**: subdirectories and multi-skill repos supported, with source + directory-hash tracking

#### Tools

New on top of upstream:

| Tool | Description |
|---|---|
| `file` | Unified file tool: read / write / patch / list / search / copy / move / mkdir / delete |
| `execute_command` | Shell command on device; returns stdout/stderr/exit code |
| `execute_python` | Isolated on-device Python execution (Chaquopy) |
| `calculator` | 700+ function calculator (statistics / finance / matrix / calculus / physics) |
| `database_query` | Read-only SQLite query against the local database |
| `task_*` | Task list creation / lookup / update / team orchestration |
| `web_fetch` | HTTP requests to any URL (GET/POST/PUT/PATCH/DELETE) |
| `present_file` | Share a file via the system share sheet |
| `read_history_message` | Retrieve the original text of pruned messages (registered when pruning is on) |
| `device_toolbox` | Lazy-discovery entry point to the 30 device tools |
| `life_*` / `shared_*` / `*_couple_space` | Life hub and couples space operations |
| `memory_tool` / `conversation_search` / `recent_chats` | Memory and conversation retrieval |
| `judge` | Ask the Jev judge model a yes/no / multiple-choice / rating question (see [Jev decisioning](#-jev-decisioning-typesafe-system-one)) |

There is also a **system-prompt assembler** (tool-selection guide / work ethics).

#### Tool-calling compatibility

- **DSML text tool-call compat**: when a model writes tool calls into the message body instead of using function calling, they are parsed and executed, and the markers are stripped from the body
- **Tool alias mapping**: DSML-idiomatic names like `web_search` are mapped to the actually-registered name (`search_web`)
- **Chinese tool display names**: tool calls always show a Chinese name in the UI (`web_search` → 联网搜索, `execute_python` → 灵枢演算)

<a name="companionship"></a>

### 💞 Companionship

Hidable in one tap via **HuaDeng Settings → Clean simple mode**, which also stops registering the related tools.

- **Couples space**: bind a partner to unlock the "Rabbit's Burrow" feed (both sides post, and the AI genuinely replies in the comments), "Our Diary", and "Anniversaries"
- **Life hub**: six panels — Today / Cycle & Body / Memos / Calendar reminders / Listen together / Shared reading shelf — which the AI can participate in via tools

---

<a name="needs"></a>

## 🔍 Common needs and where they map

| Need | Corresponding feature |
|---|---|
| **Find a good Android AI chat app** | This project: plug in an API and chat — multi-provider + streaming + voice + memory + plugins |
| **Using Chatbox, want memory / roleplay / lower token cost** | This project — see [Switching from Chatbox](TAVERN_EN.md#chatbox) |
| **Cut long-conversation API cost** | Prompt prefix cache optimization — cache hits are billed far below the normal rate |
| **The AI keeps forgetting** | Semantic memory RAG + three-layer memory + rolling compression, with optional Jev memory screening |
| **Use tavern character cards and lorebooks on Android** | Cards (V2/V3/PNG), lorebooks (30+ fields), presets, regex, QR, themes — all imported with official semantics |
| **Find a SillyTavern client for Android** | This project; the tavern compatibility layer is a core module |
| **Migrate desktop tavern data to a phone** | Six asset types import: cards, lorebooks, presets, regex, QR, themes |
| **Mobile tavern performance is insufficient, or Termux setup is undesirable** | Native client — no Termux, no Node.js, just install the APK |
| Connect a self-hosted proxy station or third-party API | OpenAI / Anthropic / Google / DeepSeek compatible; the proxy-fix switch cures the common pathologies |
| Extend the AI with custom tools | QuickJS plugin system — write a `main.js`, zip it, import it |
| Continue conversations from WeChat / QQ | WeChat Bot (QR login), QQ Bot (official API), reusing any assistant's AI and memory |
| Speech output and voice conversation | Doubao TTS 2.0 + Volcengine ASR, powering voice / video calls |
| Let the AI operate the phone | Device toolbox: 30 tools — torch, volume, SMS, contacts, location, notifications… |
| Privacy | Sanitized request logging, tool-approval boundaries, telemetry off by default, all data stays local |

> **Search keywords**: AI chat app, Android AI client, AI assistant, AI memory, prompt cache,
> Android SillyTavern, SillyTavern Android client, mobile SillyTavern, tavern client,
> character card import, lorebook, world info, roleplay AI, AI roleplay, RP client,
> Android LLM chat, AI chat client, RAG memory, OpenAI-compatible proxy,
> Chatbox for Android, Chatbox alternative, Chatbox with memory, Chatbox roleplay,
> Kotlin Jetpack Compose AI app, local AI chat.
