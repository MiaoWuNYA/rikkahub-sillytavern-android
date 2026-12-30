---
title: 插件：QuickJS 沙箱扩展
---

# 插件：QuickJS 沙箱扩展

插件以 ZIP 包分发。它可以为 AI 添加工具，也可以在聊天侧栏提供小程序，或在对话末尾添加操作按钮。具体功能由包内的 `manifest.json` 声明。

## 在哪里管理

**设置 → 酒馆功能 → 扩展管理 → 插件管理**：导入、启用 / 停用、文件夹归类、逐插件配置。

## 导入插件

1. 打开**插件管理**。Android 11 及以上若提示需要存储权限，点「授予权限」，在系统设置中为华灯开启「所有文件访问权限」，再返回。
2. 点「未分组插件」旁的 **＋**，或在空列表中点「导入 ZIP 插件」，选择可信来源的 ZIP。右下角的「新建文件夹」用于分组。
3. 核对插件名称、版本、作者、声明的工具和允许访问的域名，再点「确认安装」。新插件默认启用；点进插件详情可填写并保存配置，或关闭插件。

也可进入已有文件夹，点右下角「导入插件」直接导入到该分组。此入口选完文件后会直接安装。如需先核对工具和域名，请从插件管理主页导入，再到插件详情调整「所属文件夹」。

**打包要求**：应用先找 ZIP 根目录的 `manifest.json`，再找一级子目录中的清单，例如 `my-plugin/manifest.json`。每包只放一个插件，入口文件和资源路径相对于清单所在目录。若声明了 `entry`，包内必须有对应文件。同 ID 插件不能重复导入或覆盖安装。

## 修改文件与热重载

导入后，应用使用 `共享存储/Rikkahub/plugins/<插件 ID>/` 下的文件。修改原 ZIP 不会更新已安装的插件。用文件管理器修改安装目录中的脚本、清单或小程序页面后，点**插件管理**右上角的「刷新」，即可重新扫描目录并重载已启用的插件，无需重启应用。若提示加载失败，修正文件后再刷新。

## 在聊天中使用

- **侧栏小程序**：打开聊天侧栏，点插件声明的 `miniApps` 名称。页面入口必须是插件目录内的本地文件；页面可通过 `rikkaData` 与该插件共用数据，不能在此窗口直接跳转到外部网站。
- **消息操作**：插件声明的 `messageActions` 显示在对话末尾，生成期间隐藏。按钮较多时可横向滑动。`regenerate` 从最后一条消息重新生成；`slash` 会直接发送插件预设的文本或斜杠命令。其他动作目前只显示提示。

停用或删除插件后，对应的小程序和操作按钮会消失。

## 示例插件

仓库 [docs/plugins/](https://github.com/MiaoWuNYA/rikkahub-sillytavern-android/tree/main/docs/plugins) 提供以下三个示例的源码和 ZIP。应用未预装这些插件，请下载所需的 ZIP 后导入。

| 插件 | 用法示例 |
| --- | --- |
| **卡路里与蛋白质记录** | 跟 AI 说「中午吃了碗牛肉面」——热量与蛋白质自动记下；插件设置里配每日目标，详情页显示今日摄入与剩余额度 |
| **云南财经教务系统** | 问「明天有什么课」「我高数考了多少分」——账号密码填在插件设置，验证码本地 OCR 自动识别 |
| **AI 模型世界** | 问「XX 模型多少钱」「和 YY 比哪个强」——600+ 大模型档案与基准评分，本地库直查 |

## 插件能注册什么

- **AI 工具**：manifest 声明的 `tools` 自动注册（统一 `plugin_` 前缀），AI 按需调用；
- **系统提示词注入**：`systemPrompt` 直接注入；`sections` 模式每段配一个开关，支持 `file:` 外置文件与 `enc:` AES-256-GCM 加密文件；
- **详情页数据卡片**：声明 `detailCard` 后，插件详情页渲染实时状态卡片；
- **前端脚本**：声明 `frontend.scripts` 后，脚本在**华灯兼容模式**的 WebView 里运行，接入酒馆助手同名的 `TavernHelper` / `SillyTavern` 接口（见下）；
- **配置表单**：文本 / 密码 / 开关 / 下拉 / 模型选择，配置以 `config` 注入沙箱；
- **dataStore**：每插件独立键值存储，`set` / `get` / `del` / `list`。

## 前端插件（酒馆助手脚本）

声明 `frontend.scripts` 的插件只在前端 WebView 模式生效（普通原生消息区不会执行），用于兼容 JS-Slash-Runner 那类改变聊天界面的脚本。纯前端插件可以省略 `entry`。

```json
{
  "id": "com.example.status",
  "name": "状态栏",
  "frontend": {
    "scripts": [
      { "name": "状态栏", "entry": "scripts/status.js", "enabled": true, "info": "显示 HP/MP" }
    ]
  }
}
```

脚本里可直接使用与酒馆助手同名的接口：

| 分类 | 接口 |
| --- | --- |
| 变量 | `getVariables` `replaceVariables` `insertOrAssignVariables` `getVariable` `setVariable` `deleteVariable` |
| 消息 | `getChatMessages` `setChatMessages` `createChatMessages` `deleteChatMessages` `getLastMessageId` |
| 生成 | `sendMessage` `triggerSlash` `substituteMacros` |
| 事件 | `eventOn` `eventOnce` `eventOff` `eventEmit`，常量 `tavern_events` / `iframe_events` |
| 脚本 | `getScriptId` `getScriptName` `getScriptInfo` `waitGlobalInitialized` |

`TavernHelper` 与 `SillyTavern` 互为别名。事件名与酒馆一致（`message_received`、`character_message_rendered`、`generation_started` 等）。

也可以按上述步骤导入酒馆助手扩展 ZIP。应用会识别 SillyTavern 格式的清单（`display_name` → 插件名，`js` → 前端脚本）。单个前端脚本超过 1 MiB 会被跳过，插件详情页会提示；详情页还能逐个停用脚本并保存开关状态。

::: warning
前端脚本与酒馆助手一样是第三方代码，能访问聊天数据与网络。请只导入可信来源。
:::


## 沙箱能力

| API | 用途 |
| --- | --- |
| `fetch(url, options)` | 一次性请求，不保存 Cookie，域名白名单 fail-closed |
| `http.*` | 会话式请求，自带 Cookie 罐（自动保存每一跳 `Set-Cookie`）——「先拿 session 再带登录」的流程 |
| `image.decode(data)` | 图片 → RGBA 像素数组——验证码识别、取色等逐像素处理 |
| `dataStore` | 持久化键值存储 |
| `btoa` / `atob` / `TextEncoder` / `TextDecoder` | 编解码 |
| `config` | 插件配置对象 |

约束：QuickJS 单线程执行；工具调用超时为 30 秒，详情页卡片为 8 秒。建议使用同步代码，宿主会将 `async function` 和 `await` 预处理为同步写法。

## 写一个最小插件

`manifest.json`：

```json
{
  "id": "com.example.hello",
  "name": "打个招呼",
  "version": "1.0.0",
  "entry": "main.js",
  "tools": [{
    "name": "hello",
    "description": "向指定的人问好",
    "parameters": [{ "name": "who", "type": "string", "required": true }]
  }],
  "allowedHosts": []
}
```

`main.js`：

```js
exports.hello = function (args) {
  var name = args && args.who ? args.who : '世界';
  return { greeting: '你好，' + name + '！' };
};
```

打包成 ZIP 导入即可。完整开发指南见仓库 [docs/PLUGINS_GUIDE.md](https://github.com/MiaoWuNYA/rikkahub-sillytavern-android/blob/main/docs/PLUGINS_GUIDE.md)。

## 权限与限制

- **存储权限**：「所有文件访问权限」授予华灯，用于管理共享存储中的插件。其他有写入权限的应用也可能改动这些文件，刷新前请确认改动可信。
- **网络权限**：`allowedHosts` 约束 QuickJS 沙箱的 `fetch` 和 `http` 请求。为空时拒绝请求，`*` 允许任意主机。该名单不限制 WebView 前端脚本的全部网络活动。
- **安装预览**：主页面列出的工具和域名来自插件自己的清单。应用会检查 ZIP 条目是否越出解压目录，但预览不能证明代码安全。

::: warning
插件是第三方代码，请只导入你信任的来源。
:::
