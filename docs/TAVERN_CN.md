# 华灯 · 酒馆兼容

> [← 返回主页](../README_CN.md) · 书签：[兼容总览](#tavern) · [与其它安卓酒馆的区别](#与常见安卓酒馆方案的区别) · [聊天客户端对比](#chatbox)

---

<a name="tavern"></a>

## 🍺 酒馆兼容（对齐 SillyTavern 官方语义）

**既有的酒馆资产可直接迁移**——全部按 SillyTavern 官方语义解析，而非近似转换：

| 资产类型 | 兼容情况 |
|---|---|
| **角色卡**（PNG / V2 / V3 JSON） | 字段覆盖 **20+**（上游仅 6 个）：示例对话、备选开场白、多语备注、对话后指令、角色版本、标签、昵称、资源、内嵌世界书、`extensions` 原始 JSON……上游丢弃的字段全部保留，**导入 → 导出往返无损** |
| **世界书 / Lorebook** | 条目字段 **30+**，逐条对齐官方 `world-info.js`：四种次级关键词逻辑、整词/正则/大小写、条目级扫描深度、常驻激活、跨书分组 + 权重 + 覆盖、触发概率、粘滞 / 冷却、延迟激活、递归排除 / 阻止递归 / 延迟递归、预算豁免、角色字段匹配 ×6 |
| **预设**（Preset） | 按官方提示词管理器结构导入，**全量保留**：`prompts` 数组里没被写进 `prompt_order` 的备选条目（酒馆「未加入顺序」区）同样导入为关闭状态，启用状态按两处开关合并判定，只跳过 `marker` 系统占位槽 |
| **正则脚本**（Regex） | Find / Replace / `_ALT`、OnlyFormat、宏支持、注入深度（minDepth/maxDepth）、排序与缓存，同时作用于展示层与提示词层 |
| **快速回复**（QR） | QR 集合导入，输入框斜杠面板一键执行 |
| **美化主题**（Theme） | **537 个真实主题全量验证通过**：叠层配色合成、`custom_css` 背景图、气泡圆角、主题字体 |
| **HTML 展示卡** | 直接渲染，默认展开 + 点击全屏；含前端卡的会话可另开[前端卡专属模式](../docs-site/chat/frontend-card.md)，整块消息区单 WebView 渲染（导入角色卡时自动识别并提示），卡片可调 `TavernHelper.triggerSlash` / `sendMessage` / 变量读写，宏与斜杠命令照常工作 |
| **多开场白** | `alternate_greetings` 全量导入，聊天中随时切换 |

**提示词链路同样遵循官方结构**：主提示词、角色字段独立消息、示例对话按 `<START>` 拆分为真实 user/assistant 轮次、PHI 追加在历史之后、深度提示词按配置的深度与角色注入。

### 与常见安卓酒馆方案的区别

搜索"安卓酒馆"返回的项目多为**容器或启动器**——将 Node.js 与 SillyTavern 一并打包运行（其描述中常见 *runner*、*launcher*、*容器*、*installer*、*local Node.js server* 等措辞）。

本项目为**原生实现**：基于 Kotlin + Jetpack Compose 的完整客户端，酒馆兼容层是核心代码而非外挂。区别在于：

- **无需运行 Node 服务**，不占用后台常驻内存，冷启动更快
- **酒馆能力与客户端能力互通**：角色卡的世界书可调用插件工具、记忆系统、语音朗读与设备工具箱
- **完整的移动端体验**：Material You 主题、手势操作、通知栏、分享面板

### 同时优化了酒馆的两处常见痛点

- ⚡ **长对话成本** → [提示词前缀缓存优化](FEATURES_CN.md#cache)，消除每轮变化的分叉点
- 🧠 **上下文溢出与记忆丢失** → [记忆与长对话](FEATURES_CN.md#memory)，语义 RAG + 三层记忆 + 滚动压缩

> 酒馆核心（角色卡结构、世界书引擎、宏引擎 2.0、斜杠命令、群聊）来自中间分支
> [heikeyangle-code/rikkahub-plus](https://github.com/heikeyangle-code/rikkahub-plus) 的 `mingli2` 分支。
> 本分支在其基础上**新增**：HTML 卡片渲染、多开场白导入、预设与正则脚本导入、QR 快速回复导入、
> 世界书编辑器字段补全 + Token 预算兜底、Vector Storage 语义条目、提示词查看器、
> 正则深度限制与缓存、开场白宏替换。

<details>
<summary><b>📖 酒馆系统详解（点击展开）</b></summary>

#### 1. 角色卡：导入 → 结构化 → 注入 → 导出 → 编辑

- **字段覆盖 20+（上游仅 6 个）**：示例对话、备选开场白、多语 creator_notes、对话后指令（post_history_instructions）、角色版本、标签、昵称、资源、group_only_greetings、创建/修改日期、内嵌世界书、extensions 原始 JSON（含深度提示词的 depth/role）——上游丢弃的字段全部保留，**导入 → 导出往返无损**
- **官方 Chat Completion 注入结构**：主提示词、角色字段独立消息、示例对话按 `<START>` 拆成真实 user/assistant 轮次、PHI 追加在历史之后、深度提示词按配置的深度/角色注入
- **V2 / V3 双版本**：V3 高级字段与 PNG 卡（ccv3）支持，非 PNG 自动转 PNG 并做注入宏替换
- **可视化角色卡编辑器**：全部字段编辑 + 内嵌世界书管理 + 一键导出（JSON / PNG 嵌入）
- **多开场白**：`alternate_greetings` 全量导入，可在聊天中随时切换
- **HTML 卡片**：酒馆 HTML 展示卡直接渲染，默认展开 + 点击全屏

#### 2. 世界书（Lorebook）

逐条对齐酒馆官方 `world-info.js` 语义，条目字段从上游 6 个扩展到 30+：

| 能力 | 官方对应 |
|---|---|
| 四种次级关键词逻辑（任意/全部/排除任一/排除全部） | `selective_logic` |
| 整词匹配 / 正则 / 区分大小写 | `match_whole_words` / `key_regex` / `key_case_sensitive` |
| 条目级扫描深度 | `scan_depth` |
| 常驻激活 | `constant` |
| 跨书分组 + 组权重 + 组覆盖 | `group` / `group_weight` / `group_override` |
| 触发概率 | `probability` / `use_probability` |
| 粘滞 / 冷却 | `sticky` / `cooldown` |
| 延迟激活 | `extensions.delay` |
| 递归排除 / 阻止递归 / 延迟递归 | `exclude_recursion` / `prevent_recursion` / `delay_until_recursion` |
| 预算豁免 | `extensions.ignore_budget` |
| 角色字段匹配（人设/描述/性格/深度提示词/场景/备注 ×6） | `extensions.match_*` |
| 显示顺序 / 生成过滤器 / 触发器 | `display_index` / `display_position` / `triggers` |

**扫描引擎**：完整实现官方 `checkWorldInfo` 状态机（INITIAL → 递归 / 最少激活 / 延迟层级循环），带预算、溢出、粘滞、冷却全生命周期；跨书分组按官方规则选出唯一条目（粘滞优先 → 关键词评分 → 组覆盖 → 加权随机）。

**世界书编辑器**：全局设置（扫描深度、Token 预算 + 绝对上限、最少激活 + 最大深度、递归扫描 + 步数上限、插入策略、溢出提醒、组评分）、条目全字段编辑、拖拽排序、外置/内嵌双向同步、Vector Storage 语义条目。

#### 3. 预设 / 正则 / 美化主题

- **预设导入**：酒馆 JSON 预设按官方提示词管理器结构导入
- **正则脚本导入**：Find/Replace/`_ALT`、OnlyFormat、宏支持、注入深度（minDepth/maxDepth）、排序与缓存，作用于展示与提示词两层
- **美化主题导入**：见[外观自定义与主题](FEATURES_CN.md#appearance)

#### 4. 快速回复（Quick Replies）

酒馆 QR 集合导入，输入框斜杠面板一键执行。

#### 5. 宏引擎 2.0

- **变量**：`{{setvar}}` `{{getvar}}` `{{.var}}` 简写全家桶，全局 + 会话级持久化 —— 角色卡可以记住剧情状态
- **条件**：`{{if}} / {{else}}`、比较运算符、`&&` / `||`、作用域块、嵌套
- **随机与时间**：`{{pick}}`（回合内稳定）、`{{roll::1d20}}`、`{{random}}`、`{{time}}`、`{{datetimeformat}}`
- **对话感知**：`{{lastUserMessage}}` `{{lastCharMessage}}` `{{idleDuration}}` `{{charFirstMessage::N}}` `{{original}}` 等 **60+ 官方宏**全量支持
- 未知宏原样保留，不破坏提示词

#### 6. 斜杠命令

输入框直接敲，`/help` 列出全部命令与说明。**20+ 内置命令**：

- **角色扮演**：`/impersonate`（AI 以你的口吻起草）、`/continue`、`/sendas`、`/sys`、`/sysgen`、`/trigger`、`/message-name`、`/delname`
- **变量与随机**：`/listvar` `/setvar` `/getvar` `/addvar` `/incvar` `/decvar` `/flushvar` `/reroll-pick`
- **角色卡管理**：`/char-update` `/char-duplicate` `/rename-char`
- **注入**：`/inject`（按位置/深度/角色注入）、`/prompt`
- 技能提供的命令自动出现在面板中

#### 7. 人设 Persona 与作者注释

- **人设**：官方五档注入位置（IN_PROMPT / TOP / BOTTOM / AT_DEPTH / NONE）、按角色绑定、独立 SYSTEM 消息注入、一键禁用
- **作者注释**（导演备注）：官方间隔语义（每次 / 每 N 条用户消息）、注入深度与角色、总开关

#### 8. 群聊

多角色同场对话，每个成员有独立提示词 / 人设 / 模型；4 种发言策略（NATURAL AI 选人 / 列表 / 加权随机 / 手动）+ 5 种扩展模式；自动接话（轮数 1-10 可设、延迟可设、被用户消息打断）；发言者实时状态；群聊持久化。

</details>

<a name="chatbox"></a>

### 从 Chatbox 或其他通用 AI 客户端换过来？

如果你正在用 **Chatbox**（或其他通用 AI 聊天客户端）接 API 聊天，本 app 是一个值得考虑的升级——基础体验完全对齐（多供应商接入、流式输出、Markdown / LaTeX / 代码高亮、对话导出、数据备份），在这之上还多了一整层 Chatbox 没有的能力：

| Chatbox 有 | 本 app 额外提供 |
|---|---|
| 多供应商接入、流式对话 | ✅ 同样有，另支持 **Anthropic / Gemini 原生协议**与中转站病态自动修复 |
| 对话历史 | ✅ + **语义记忆 RAG / 三层记忆**，AI 跨会话记住你，无需手动粘贴背景 |
| 每轮全文发送，长对话越来越贵 | ✅ **提示词前缀缓存优化**，长对话 token 成本大幅下降 |
| 单一界面 | ✅ + **酒馆兼容**（角色卡 / 世界书 / 预设 / 正则 / 主题按官方语义导入） |
| 无扩展机制 | ✅ **QuickJS 插件系统** + 30 个设备工具 + 微信 / QQ Bot |
| 文字聊天 | ✅ + **语音 / 视频通话**（豆包 TTS 2.0 + 火山 ASR） |
| 数据同步到云 | ✅ 数据全部**本地存储**，S3 / WebDAV 备份自选 |

不需要任何"酒馆"概念也能当纯聊天客户端用——两条路线互不干扰，先按普通 AI 客户端上手，想要时再导入角色卡。

---

### 从 Chatbox 或其他通用 AI 客户端换过来？

如果你正在用 **Chatbox**（或其他通用 AI 聊天客户端）接 API 聊天，本 app 是一个值得考虑的升级——基础体验完全对齐（多供应商接入、流式输出、Markdown / LaTeX / 代码高亮、对话导出、数据备份），在这之上还多了一整层 Chatbox 没有的能力：

| Chatbox 有 | 本 app 额外提供 |
|---|---|
| 多供应商接入、流式对话 | ✅ 同样有，另支持 **Anthropic / Gemini 原生协议**与中转站病态自动修复 |
| 对话历史 | ✅ + **语义记忆 RAG / 三层记忆**，AI 跨会话记住你，无需手动粘贴背景 |
| 每轮全文发送，长对话越来越贵 | ✅ **提示词前缀缓存优化**，长对话 token 成本大幅下降 |
| 单一界面 | ✅ + **酒馆兼容**（角色卡 / 世界书 / 预设 / 正则 / 主题按官方语义导入） |
| 无扩展机制 | ✅ **QuickJS 插件系统** + 30 个设备工具 + 微信 / QQ Bot |
| 文字聊天 | ✅ + **语音 / 视频通话**（豆包 TTS 2.0 + 火山 ASR） |
| 数据同步到云 | ✅ 数据全部**本地存储**，S3 / WebDAV 备份自选 |

不需要任何"酒馆"概念也能当纯聊天客户端用——两条路线互不干扰，先按普通 AI 客户端上手，想要时再导入角色卡。
