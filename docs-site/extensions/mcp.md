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

## 示例：bf16.ai（远程 Streamable HTTP）

[bf16.ai](https://bf16.ai) 提供零留存（Zero Data Retention）、更少拒答的 OpenAI 兼容推理服务（目录含 4 个 `bf16/auto*` 智能路由与 7 个 1M 上下文 / 131K 输出模型，默认 `deepseek/deepseek-v4.1-flash-uncensored`，$0.0765 / $0.03 / $0.342 每百万输入 / 缓存命中 / 输出 token）。它的远程 MCP 服务器基于 Streamable HTTP，无需在安卓上运行本地进程，提供 `bf16_list_models`（查询实时模型与定价）、`bf16_estimate_cost`（按缓存命中率估算费用）、`bf16_get_balance`（查询余额）与 `bf16_complete`（发起推理补全）四个工具。按上面的流程添加即可：

1. 进入 **设置 → 酒馆功能 → 扩展管理 → MCP**，新建服务器；
2. 类型选 **Streamable HTTP**，名称填 `bf16.ai`，URL 填 `https://api.bf16.ai/mcp`；
3. 添加请求头 `Authorization: Bearer <你的 bf16.ai API 密钥>`（密钥以 `sk-bf16-v1-` 开头；未携带或格式无效时服务端返回 HTTP 401）；
4. 保存并启用，拉取工具列表确认连接成功；
5. 到 **助手详情 → MCP** 勾选 `bf16.ai`，按需要启用只读查询或推理工具。

`bf16_complete` 会按模型费率从预付余额扣费，建议配合「强制确认所有工具调用」策略（或为该工具单独开启「需要审批」），仅需查询目录与估算成本时也可只勾选另外三个只读工具；单次 MCP 工具调用超时上限为 120 秒。如需直接把 bf16.ai 作为对话模型提供商使用，可在 **设置 → 模型与服务 → 提供商** 添加 OpenAI 兼容提供商，Base URL 填 `https://api.bf16.ai/v1` 并拉取 `/v1/models`（详见 [RikkaHub 配置指南](https://bf16.ai/docs/clients/rikkahub)）。

## 使用特性

- **OAuth 授权**：支持 OAuth 流程的服务器可直接授权，回调使用 localhost 规避中转 WAF 403；
- **复杂参数**：工具的 `inputSchema` 支持内联 `$ref`，参数复杂的第三方服务器也能正常列出；
- **统一审批**：MCP 工具与内置工具、插件工具共用[审批策略](/settings/huadeng)。

## 使用建议

- 对话里直接说「用某个工具做某事」，工具调用过程在消息下方实时显示；
- 强工具（写数据库、发请求）建议配合「强制确认所有工具调用」策略使用；
- 工具过多时按助手只勾选需要的——工具描述会占上下文，少即是省。
