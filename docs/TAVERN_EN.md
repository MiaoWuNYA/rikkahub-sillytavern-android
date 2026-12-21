# Lantern · SillyTavern compatibility

> [← Back to home](../README.md) · Bookmarks: [Overview](#tavern) · [Differences from other projects](#differences-from-other-android-tavern-projects) · [Chatbox comparison](#chatbox)

---

<a name="tavern"></a>

## 🍺 SillyTavern compatibility (aligned with official semantics)

**Existing tavern assets migrate directly** — parsed with official SillyTavern semantics rather than an approximate conversion:

| Asset type | Compatibility |
|---|---|
| **Character cards** (PNG / V2 / V3 JSON) | **20+ fields** (upstream keeps only 6): example messages, alternate greetings, multilingual notes, post-history instructions, character version, tags, nickname, assets, embedded lorebook, raw `extensions` JSON… nothing upstream drops is lost — **import → export round-trips without data loss** |
| **Lorebooks** | **30+ entry fields**, aligned rule by rule with official `world-info.js`: four secondary-keyword logic modes, whole-word/regex/case, per-entry scan depth, constant activation, cross-book groups + weight + override, trigger probability, sticky / cooldown, delayed activation, recursion controls, budget exemption, character-field matching ×6 |
| **Presets** | Imported with the official prompt-manager structure and **kept in full**: entries present in `prompts` but missing from `prompt_order` (SillyTavern's "not in order" area) are imported as disabled entries too; enable state merges both switches, only `marker` slots are skipped || **Regex scripts** | Find / Replace / `_ALT`, OnlyFormat, macros, injection depth (minDepth/maxDepth), ordering and caching — applied at both the display and prompt layers |
| **Quick Replies** (QR) | QR sets import; run from the slash popup in one tap |
| **Beautification themes** | **Verified against 537 real themes** (537/537 parse): layered color compositing, `custom_css` backgrounds, bubble corner radius, theme fonts |
| **HTML display cards** | Rendered in-chat, expanded by default with tap-to-fullscreen |
| **Frontend-card mode** | Conversations with HTML frontend cards can render the whole message area in a single WebView (auto-detected and announced on character-card import) — cards get `TavernHelper.triggerSlash` / `sendMessage` / variable access, macros and slash commands work as usual |
| **Multiple greetings** | Full `alternate_greetings` import with in-chat switching |

**The prompt pipeline follows the official structure too**: main prompt, standalone character-field messages, example messages split on `<START>` into real user/assistant turns, PHI appended after history, depth prompts injected at their configured depth and role.

### Differences from other Android tavern projects

Searching "Android SillyTavern" surfaces mostly **containers or launchers** — projects that bundle Node.js with SillyTavern and run it (their descriptions typically use terms such as *runner*, *launcher*, *container*, *installer*, *local Node.js server*).

This project is a **native implementation**: a complete Kotlin + Jetpack Compose client in which the tavern compatibility layer is core code rather than an external wrapper. The differences:

- **No Node service to run** — no background process holding memory, faster cold start
- **Tavern features interoperate with client features**: a card's lorebook can drive plugin tools, the memory system, TTS read-aloud, and the device toolbox
- **A complete mobile experience**: Material You theming, gestures, notifications, the share sheet

### It also addresses two common tavern pain points

- ⚡ **Long chats get expensive** → [Prompt prefix cache optimization](FEATURES_EN.md#cache) removes per-turn divergence points
- 🧠 **The AI forgets / the context blows up** → [Memory & long conversations](FEATURES_EN.md#memory): semantic RAG + three-layer memory + rolling compression

> The tavern core (character-card structure, lorebook engine, Macro Engine 2.0, slash commands, group chats) comes from the `mingli2` branch of the intermediate fork [heikeyangle-code/rikkahub-plus](https://github.com/heikeyangle-code/rikkahub-plus).
> This branch (huadeng) **adds on top**: HTML card rendering, multiple-greetings import, preset & regex import, QR import, lorebook editor field completion + token-budget fallback, Vector Storage semantic entries, a prompt viewer, regex depth limits & caching, and greeting macro substitution.

<details>
<summary><b>📖 Tavern system in detail (click to expand)</b></summary>

#### 1. Character Cards: import → structure → inject → export → edit

- **Field coverage grows from 6 (upstream) to 20+**: example messages, alternate greetings, multilingual creator notes, post-history instructions, character version, tags, nickname, assets, group_only_greetings, creation/modification dates, embedded lorebook, raw `extensions` JSON (including depth-prompt depth/role) — what upstream drops, this fork keeps. **Import → export round-trips without data loss.**
- **Official Chat Completion injection structure**: main prompt, standalone character-field messages, example messages split on `<START>` into real user/assistant turns, PHI appended after history, depth prompts injected at their configured depth/role
- **V2 / V3 dual version**: V3 advanced fields and ccv3 PNG cards; non-PNG cards auto-convert to PNG with macro substitution
- **Visual character-card editor**: all fields + embedded-lorebook management + one-tap export (JSON / PNG embed)
- **Multiple greetings**: full `alternate_greetings` import with in-chat switching
- **HTML cards**: SillyTavern HTML display cards render in-chat, expanded by default with tap-to-fullscreen

#### 2. Lorebooks

Aligned rule by rule with the official `world-info.js`; entry fields grow from 6 to 30+:

| Capability | Official counterpart |
|---|---|
| Four secondary-keyword logic modes | `selective_logic` |
| Whole-word / regex / case sensitivity | `match_whole_words` / `key_regex` / `key_case_sensitive` |
| Per-entry scan depth | `scan_depth` |
| Constant activation | `constant` |
| Cross-book groups + weight + override | `group` / `group_weight` / `group_override` |
| Trigger probability | `probability` / `use_probability` |
| Sticky / cooldown | `sticky` / `cooldown` |
| Delayed activation | `extensions.delay` |
| Recursion controls | `exclude_recursion` / `prevent_recursion` / `delay_until_recursion` |
| Budget exemption | `extensions.ignore_budget` |
| Character-field matching ×6 | `extensions.match_*` |
| Display order / generation filter / triggers | `display_index` / `display_position` / `triggers` |

**Scan engine**: the full official `checkWorldInfo` state machine (INITIAL → recursion / min-activations / delay-level loop) with budget, overflow, sticky and cooldown lifecycles; cross-book groups elect a single entry per official rules (sticky → keyword score → group override → weighted random).

**Lorebook editor**: global settings (scan depth, token budget + absolute cap, min activations + max depth, recursion + step cap, insertion strategy, overflow alert, group scoring), full per-entry editing, drag-to-reorder, two-way external/embedded sync, Vector Storage semantic entries.

#### 3. Presets / Regex / Themes

- **Preset import**: SillyTavern JSON presets imported under the official prompt-manager structure
- **Regex script import**: Find/Replace/`_ALT`, OnlyFormat, macros, injection depth (minDepth/maxDepth), ordering and caching — applied at both display and prompt layers
- **Theme import**: see [Appearance & Themes](FEATURES_EN.md#appearance)

#### 4. Quick Replies

SillyTavern QR sets import; run from the slash popup in one tap.

#### 5. Macro Engine 2.0

- **Variables**: `{{setvar}}` `{{getvar}}`, the `{{.var}}` shorthand family, global + per-conversation persistence — cards can remember story state
- **Conditionals**: `{{if}} / {{else}}`, comparison operators, `&&` / `||`, scoped blocks, nesting
- **Random & time**: `{{pick}}` (stable within a turn), `{{roll::1d20}}`, `{{random}}`, `{{time}}`, `{{datetimeformat}}`
- **Conversation-aware**: `{{lastUserMessage}}` `{{lastCharMessage}}` `{{idleDuration}}` `{{charFirstMessage::N}}` `{{original}}` — **60+ official macros** supported
- Unknown macros pass through untouched

#### 6. Slash Commands

Type them in the input box; `/help` lists everything with descriptions. **20+ built-in commands**:

- **Roleplay**: `/impersonate`, `/continue`, `/sendas`, `/sys`, `/sysgen`, `/trigger`, `/message-name`, `/delname`
- **Variables & random**: `/listvar` `/setvar` `/getvar` `/addvar` `/incvar` `/decvar` `/flushvar` `/reroll-pick`
- **Character management**: `/char-update` `/char-duplicate` `/rename-char`
- **Injection**: `/inject` (position/depth/role), `/prompt`
- Skill-provided commands appear automatically in the popup

#### 7. Personas & Author's Note

- **Personas**: official five-position injection (IN_PROMPT / TOP / BOTTOM / AT_DEPTH / NONE), per-character binding, standalone SYSTEM-message injection, one-tap disable
- **Author's note**: official interval semantics (every / every N user messages), injection depth & role, master switch

#### 8. Group Chats

Multi-character conversations with independent prompts / personas / models per member; 4 speaker-selection strategies (NATURAL AI-picked / list / weighted random / manual) + 5 extended modes; auto-reply (1–10 configurable rounds & delay, interrupted by user messages); live speaker status; full persistence.

</details>

<a name="chatbox"></a>

### Switching from Chatbox or another general-purpose AI client?

If you currently use **Chatbox** (or any other general AI chat client) to talk to APIs, this app is a worthwhile upgrade — the fundamentals are fully covered (multi-provider access, streaming, Markdown / LaTeX / syntax highlighting, chat export, data backup), plus an entire layer Chatbox doesn't have:

| Chatbox has | This app adds |
|---|---|
| Multi-provider access, streaming | ✅ Yes, plus **native Anthropic / Gemini protocols** and auto-fix for proxy-station pathologies |
| Chat history | ✅ + **semantic memory RAG / three-layer memory** — the AI remembers you across sessions, no pasting context manually |
| Full context resent every turn, long chats get expensive | ✅ **Prompt prefix cache optimization** — long-conversation token cost drops sharply |
| Single interface | ✅ + **SillyTavern compatibility** (character cards / lorebooks / presets / regex / themes imported with official semantics) |
| No extension mechanism | ✅ **QuickJS plugin system** + 30 device tools + WeChat / QQ Bots |
| Text chat only | ✅ + **voice / video calls** (Doubao TTS 2.0 + Volcengine ASR) |
| Cloud sync | ✅ Data stays **local**, with optional S3 / WebDAV backup |

No "tavern" concepts required as a pure chat client — both routes coexist. Start with it as a plain AI client and import a character card whenever you want.

---

### Switching from Chatbox or another general-purpose AI client?

If you currently use **Chatbox** (or any other general AI chat client) to talk to APIs, this app is a worthwhile upgrade — the fundamentals are fully covered (multi-provider access, streaming, Markdown / LaTeX / syntax highlighting, chat export, data backup), plus an entire layer Chatbox doesn't have:

| Chatbox has | This app adds |
|---|---|
| Multi-provider access, streaming | ✅ Yes, plus **native Anthropic / Gemini protocols** and auto-fix for proxy-station pathologies |
| Chat history | ✅ + **semantic memory RAG / three-layer memory** — the AI remembers you across sessions, no pasting context manually |
| Full context resent every turn, long chats get expensive | ✅ **Prompt prefix cache optimization** — long-conversation token cost drops sharply |
| Single interface | ✅ + **SillyTavern compatibility** (character cards / lorebooks / presets / regex / themes imported with official semantics) |
| No extension mechanism | ✅ **QuickJS plugin system** + 30 device tools + WeChat / QQ Bots |
| Text chat only | ✅ + **voice / video calls** (Doubao TTS 2.0 + Volcengine ASR) |
| Cloud sync | ✅ Data stays **local**, with optional S3 / WebDAV backup |

No "tavern" concepts required as a pure chat client — both routes coexist. Start with it as a plain AI client and import a character card whenever you want.
