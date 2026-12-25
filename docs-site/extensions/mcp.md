---
title: MCP：模型上下文协议
---

# MCP：模型上下文协议

MCP（Model Context Protocol）是连接外部工具与数据源的开放协议。添加 MCP 服务器后，它的工具会出现在助手的工具列表里，AI 按需调用——查数据库、控浏览器、接自家 API，都是标准玩法。

## 两个管理层级

- **全局**：**设置 → 酒馆功能 → 扩展管理 → MCP**——添加与管理 MCP 服务器；
- **助手级**：**助手详情 → MCP**——为当前助手勾选可用的 MCP 服务器与工具。

## 添加服务器

1. 进入 **设置 → 酒馆功能 → 扩展管理 → MCP**；
2. 新建服务器，按服务器类型填写连接信息（SSE / Streamable HTTP 填 URL）；
3. 保存并启用，拉取工具列表确认连接成功；
4. 到 **助手详情 → MCP** 勾选该服务器，工具即对该助手可用。

::: info 关于本地进程型服务器
桌面端常见的 stdio 本地服务器（npx 启动那类）在安卓上无法直接运行——它们需要以远程形式部署（自己的服务器或云函数），再以 SSE / HTTP 方式接入。
:::

## 示例：Floo（远程 Streamable HTTP）

[Floo](https://getfloo.com/docs/guides/mcp) 让助手构建并运行生产级 Web 应用：托管、Postgres、登录鉴权、定时任务与文件存储都通过它的远程 MCP 服务器管理，无需在安卓上运行本地进程。按上面的流程添加即可：

1. 进入 **设置 → 酒馆功能 → 扩展管理 → MCP**，新建服务器；
2. 类型选 **Streamable HTTP**，名称填 `Floo`，URL 填 `https://api.getfloo.com/mcp`；
3. 鉴权二选一：启用 **OAuth** 并完成授权流程，或添加请求头 `Authorization: Bearer <你的 Floo API 密钥>`（即 `FLOO_KEY`）；
4. 保存并启用，拉取工具列表确认连接成功；
5. 到 **助手详情 → MCP** 勾选 Floo，助手即可调用它的工具部署应用、管理数据库等。

Floo 的工具包含部署、写数据库等强操作，建议配合「强制确认所有工具调用」策略使用，并按助手只勾选需要的工具。

## 示例：MartLLM（远程 Streamable HTTP）

[MartLLM](https://martllm.com/docs/mcp?ref=agent:rikkahub) 用一个密钥提供图片、视频、音乐、语音与文本模型。它有两个远程 MCP 服务器，都是 Streamable HTTP，无需在安卓上运行本地进程：

- **公开服务器（无需密钥）**：URL 填 `https://api.martllm.com/mcp/public`，只有三个只读工具 `list_models`、`get_model`、`quote`，用来查模型、看参数和请求报价，不生成任何内容，也不扣费；
- **登录服务器**：URL 填 `https://api.martllm.com/mcp`，添加请求头 `Authorization: Bearer <你的 MartLLM API 密钥>`，助手即可生成图片、视频、音乐和语音。

按上面的流程添加即可：

1. 进入 **设置 → 酒馆功能 → 扩展管理 → MCP**，新建服务器；
2. 类型选 **Streamable HTTP**，名称填 `MartLLM`，URL 填上面两者之一；
3. 使用登录服务器时，在 [密钥页](https://martllm.com/dashboard/keys) 创建密钥并按上面添加请求头；密钥错误时连接会返回 401，工具列表拉取不到；
4. 保存并启用，拉取工具列表确认连接成功；
5. 到 **助手详情 → MCP** 勾选 MartLLM，并按助手只勾选需要的工具。

登录服务器的生成类工具会从账户余额扣费，建议配合「强制确认所有工具调用」策略使用，并先用 `quote` 查看价格。应用的单次工具调用上限是 120 秒：视频和音乐用 `start_video` / `start_music` 开始后会返回任务 ID，再用 `wait_job`（每次最多等待 50 秒）反复查询同一个任务，直到完成，不要重新生成。

## 使用特性

- **OAuth 授权**：支持 OAuth 流程的服务器可直接授权，回调使用 localhost 规避中转 WAF 403；
- **复杂参数**：工具的 `inputSchema` 支持内联 `$ref`，参数复杂的第三方服务器也能正常列出；
- **统一审批**：MCP 工具与内置工具、插件工具共用[审批策略](/settings/huadeng)。

## 使用建议

- 对话里直接说「用某个工具做某事」，工具调用过程在消息下方实时显示；
- 强工具（写数据库、发请求）建议配合「强制确认所有工具调用」策略使用；
- 工具过多时按助手只勾选需要的——工具描述会占上下文，少即是省。
