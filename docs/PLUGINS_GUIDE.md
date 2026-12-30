# 华灯插件开发指南

> 英文版：[PLUGINS_GUIDE_EN.md](PLUGINS_GUIDE_EN.md) · 插件体系源自 orangechat/Tumin（AGPL-3.0）。下文以当前 Android 客户端的原生插件格式为准。

## 一、打包第一个工具插件

在空目录中创建下面两个 UTF-8 文件。`manifest.json` 声明工具，`main.js` 提供实现。

**manifest.json**

```json
{
  "id": "com.example.hello",
  "name": "问候助手",
  "description": "按名字打招呼，并记录问候次数。",
  "version": "1.0.0",
  "author": "示例作者",
  "icon": "👋",
  "entry": "main.js",
  "tools": [
    {
      "name": "say_hello",
      "description": "向指定名字的人打招呼，返回问候语和累计次数。",
      "parameters": [
        { "name": "name", "type": "string", "description": "称呼", "required": true }
      ]
    }
  ]
}
```

**main.js**

```javascript
exports.say_hello = function (params) {
  const count = Number(dataStore.get("hello.count") || "0") + 1;
  dataStore.set("hello.count", String(count));
  return { greeting: "你好，" + (params.name || "朋友") + "！", count: count };
};
```

在这两个文件所在的目录运行：

```bash
zip hello.zip manifest.json main.js
```

在插件管理页导入 ZIP，确认插件已启用且没有加载错误。选择支持工具调用的模型，发送「请调用问候助手向小明打招呼」。首次成功调用应返回 `{"greeting":"你好，小明！","count":1}`。模型是否调用工具取决于当前请求和模型。

**下文的 JSON 均为清单片段**，请将字段合并到上面的根对象中；同名数组按需追加元素。新增的脚本、页面和提示词文件也要一起打包，保留相对路径。

## 二、清单与权限

### 2.1 字段速查

原生清单要求 `id`、`name`、`description`、`version`、`author`、`icon` 六个字符串。`id` 建议使用稳定的反向域名，不能含路径分隔符或 `..`；`icon` 建议用 emoji。其余字段均可省略。

| 字段 | 类型 | 用途 |
|---|---|---|
| `entry` | 字符串 | 插件目录内的 QuickJS 入口文件。提供工具或详情卡片时填写；纯小程序、前端或声明型插件可省略。 |
| `tools` | 数组 | 向模型提供的工具及参数。 |
| `detailCard` | 字符串 | 插件详情页调用的导出函数名。 |
| `config` | 数组 | 插件详情页中的用户配置项。 |
| `allowedHosts` | 字符串数组 | QuickJS 的 `fetch` 和 `http.*` 请求允许访问的主机。 |
| `systemPrompt`、`sections`、`injections` | 字符串、数组、数组 | 主提示词、可选分段和附加文本，见第五节。 |
| `providers` | 数组或字符串 | 供应商声明数组，或指向该数组的 `file:` / `enc:` 引用。每项至少提供 `id`、`name`、`baseUrl`；`models` 中每项需有 `modelId`。 |
| `settings` | 数组 | 应用设置补丁，每项含 `path`、`value`，可加 `label`。只使用宿主支持的设置路径。 |
| `regexes` | 数组 | 消息正则，每项需有 `findRegex`，可设 `name`、`replaceString`、`promptOnly`、`visualOnly`。 |
| `frontend` | 对象 | 向聊天前端卡片提供本地脚本和样式。 |
| `miniApps` | 数组 | 聊天侧边栏中的独立 HTML 小程序。 |
| `messageActions` | 数组 | 对话末尾的操作按钮。 |

扫描器会忽略未知字段。旧示例中的 `hooks`、`hookConfigs`、`promptTemplate`、`customPage`、`customPageWebView`、`ui` 在这里都不生效。导入成功也不能证明这些字段已被识别。

### 2.2 权限边界

- 原生清单没有 `permissions` 授权机制。写入 `ai_chat` 或 `disable_native_selection` 不会获得相应能力。QuickJS 没有内置的 `memoryBank`、`musicPlayer`，小程序也没有 `Bridge.callAI`。
- 新导入的插件默认启用。插件工具自身的 `needsApproval` 返回 `false`，开发时不要依赖逐次确认。安装前应核对来源、入口脚本、网络范围、提示词和设置补丁。
- `allowedHosts` 默认 `[]`，此时沙箱网络请求会被拒绝。填写主机名，不带协议、端口或路径；`example.org` 同时匹配其子域名。`["*"]` 放行所有主机，发布时请列出实际需要的域名。
- 沙箱检查传入的请求 URL，不保证每次重定向都重新检查。该列表也不控制 WebView 或供应商连接。不要把密钥、Cookie 或完整配置写入日志、提示词或工具返回值。

### 2.3 适用助手与角色卡

在插件详情页的「适用助手与角色卡」中，可以选择全部启用、仅对选中项启用或仅对选中项停用。旧配置默认适用于全部助手；总开关关闭时，任何助手都不能使用该插件。选择项按助手 ID 保存，同名角色卡可以分开配置。

范围适用于聊天工具、提示词、正则、前端脚本和样式、消息按钮及小程序。供应商、设置补丁和插件数据仍由全应用共享。需要隔离不同角色的数据时，请自行为存储键划分命名空间。用户的范围选择不会写入插件包。

华灯原生备份会按插件 ID 保存范围。恢复旧备份时，本机已有的范围会保留。上游兼容导出不包含范围。

## 三、QuickJS 入口与导出

### 3.1 工具如何被调用

宿主先注入 `config` 和内置 API，再执行 `entry` 指向的单个脚本，收集 `exports` 上可枚举的函数。多文件项目请先打包成单个普通脚本。入口不支持 ES 模块 `import` / `export` 或 Node.js 的 `module.exports`。

1. `tools[]` 中的 `name`、`description` 必填，`parameters` 可省略。每个参数需要 `name` 和 `type`，可加 `description`、`required`（默认 `false`）。常用类型为 `string`、`number`、`integer`、`boolean`、`object`、`array`。当前生成的数组元素类型固定为 `string`，对象不展开子属性。
2. `tools[].name` 必须与 `exports` 的键完全相同。只导出函数不会注册模型工具；只写清单可能仍能看到工具，但加载日志会警告缺少导出，调用时会失败。
3. 模型收到的工具名由宿主生成：`plugin_` 前缀、规范化后的插件 ID 和工具名，ID 被改写时附加 6 位短哈希，总长至多 64 个字符。保持名称简短，避免规范化或截断后重名。JS 仍使用原始名称。
4. 函数接收一个参数对象，同步返回可用 `JSON.stringify` 序列化的值。宿主将结果作为 JSON 文本交给模型，无需自己转成字符串。抛出的 JS 异常会转为含 `success: false` 和 `error` 的对象。

可以使用 `const`、`let` 等语法。入口加载时会对 `async function` 和 `await` 做文本替换，调用方不会可靠等待 Promise。请直接编写同步函数。所有插件的 QuickJS 操作共用单线程；工具调用的协程超时为 30 秒，无法强制中断同步死循环。

### 3.2 详情页卡片

在清单中加入：

```json
{ "detailCard": "hello_summary" }
```

将以下代码追加到 `main.js`。详情页按名称调用导出函数，无需加入 `tools`。

```javascript
exports.hello_summary = function () {
  return {
    title: "问候助手",
    items: [{ label: "累计问候", value: dataStore.get("hello.count") || "0" }],
    note: "每次成功问候后计数加一"
  };
};
```

打开详情页时会请求卡片。除非空的 `title` 外，还需提供至少一条 `label` 或 `value` 非空的 `items` 条目，或非空的 `note`。只有标题时不会显示卡片。卡片调用的协程超时为 8 秒，建议只读取本地数据，避免发起网络请求。

## 四、沙箱内置 API

### 4.1 配置 `config`

```json
{
  "config": [
    { "name": "greeting", "type": "string", "label": "问候语", "default": "你好" },
    { "name": "enable_tips", "type": "boolean", "label": "附加提示", "default": false }
  ]
}
```

每项必填 `name`、`type`、`label`。可选 `description`、`placeholder`、`required`、`default`、`options`。`select` 的 `options` 是由字符串 `value` 和 `label` 组成的对象数组。详情页还区分 `boolean`、`password` 和 `model`；`number` 与普通文本一样使用文本输入框，使用前请转换并校验。

QuickJS 的 `config` 来自已保存的配置。详情页可以显示清单默认值，脚本仍应处理尚未保存的情况。例如将问候语改为 `const greeting = config.greeting || "你好";`。

`model` 配置保存所选模型的 UUID。若字段名为 `chat_model`，且宿主能解析模型及其供应商，脚本可读取三个平级字段：`config.chat_model`（模型 ID）、`config.chat_model_base_url`、`config.chat_model_api_key`。订阅账号或无法解析的选择不会补齐这些字段。**选择模型可能向插件提供供应商密钥**，只对可信插件使用；该配置本身不会发起 AI 请求。

### 4.2 持久化数据 `dataStore`

每个插件有独立的字符串键值存储，同一插件的小程序也能访问。缺失的键返回 `null`。对象和数组请显式编解码：

```javascript
dataStore.set("prefs:display", JSON.stringify({ compact: true }));
const prefs = JSON.parse(dataStore.get("prefs:display") || "{}");
const keys = dataStore.list("prefs:"); // 按前缀筛选；省略参数列出全部键
dataStore.del("prefs:display");
```

### 4.3 同步请求 `fetch`

下面的示例需要在清单中加入 `{"allowedHosts":["example.org"]}`。如需让模型调用，还需向 `tools` 添加 `{"name":"check_site","description":"检查示例站点的响应状态"}`。

```javascript
exports.check_site = function () {
  try {
    const response = fetch("https://example.org/", { method: "GET" });
    return { ok: response.ok, status: response.status };
  } catch (error) {
    return { ok: false, error: String(error) };
  }
};
```

`fetch(url, options)` 支持 `GET`（默认）、`POST`、`PUT`、`DELETE`，可传 `headers` 对象和字符串 `body`。返回值提供 `ok`、`status`、`headers`、`body`、`text()` 和 `json()`。非 2xx 响应应检查 `ok`，网络失败或域名被拒绝会抛异常。连接、读、写超时各为 15 秒。

### 4.4 会话请求 `http` 与图片解码 `image.decode`

需要自动管理 Cookie 或读取二进制响应时，可用同步的 `http` 接口。以下函数接收已获准访问的图片 URL：

```javascript
function imageSize(url) {
  const response = http.get(url, { timeoutMs: 10000 });
  if (!response.ok) return { error: "HTTP " + response.status };
  const img = image.decode(response.bytes());
  return { width: img.width, height: img.height };
}
```

- 请求：`http.request(method, url, options)`，或 `get`、`head`、`delete`（参数为 `url, options`），以及 `post`、`put`、`postForm`、`postJson`（参数为 `url, body, options`）。`options` 可省略，支持 `headers`、`contentType`、`timeoutMs`。
- 响应：`status`、`ok`、`url`、`redirected`、`text()`、`json()`、`bytes()`、`base64()`。`http.cookies(url)` 查询 Cookie，`http.clearCookies()` 清空插件的 Cookie。
- `image.decode` 也接受 Base64 字符串。结果的 `pixels` 是按 RGBA 排列的 `Uint8ClampedArray`，像素 `(x, y)` 的红色分量位于 `(y * img.width + x) * 4`。

### 4.5 编码与调试

可使用 `btoa`、`atob`、`new TextEncoder().encode(text)` 和 `new TextDecoder().decode(bytes)`。`console.log`、`info`、`warn`、`error` 输出到 Android Logcat，按 `PluginSandbox` 筛选；检查入口加载和导出名称时也可查看 `PluginLoader`。

## 五、提示词与聊天前端

### 5.1 提示词

```json
{
  "systemPrompt": "用户明确要求打招呼时，可使用问候助手。",
  "sections": [
    { "name": "tips", "label": "称呼建议", "file": "file:tips.txt" }
  ],
  "injections": [
    { "name": "问候约定", "content": "保留用户提供的称呼。" }
  ]
}
```

配合 4.1 的开关，在插件根目录添加 `tips.txt`，内容可写「没有提供称呼时，先询问用户」。主提示词支持内联文本、`file:` 明文引用或 `enc:` 加密引用。主文件解析失败会跳过该插件的整组提示词。

普通分段由 `enable_<name>` 控制，未开启时跳过；特殊分段 `skills` 按各技能的 `enable_<技能名>` 过滤。`injections` 优先读取非空 `file`，否则取 `content`。当前实现将这些文本合并为插件提示词，未按 `position` 分配不同插入位置。

### 5.2 前端卡片脚本和样式

```json
{
  "frontend": {
    "styles": [{ "entry": "card.css" }],
    "scripts": [{ "id": "hello-card", "name": "问候卡片", "entry": "card.js", "enabled": true }]
  }
}
```

将 `card.css` 和 `card.js` 随包提供。聊天启用前端卡片时，宿主从已启用且无加载错误的插件读取样式和脚本。每个文件最多 1 MiB，路径必须是插件目录内的本地相对路径，不能含 `..` 路径段。无效或超限文件会跳过。脚本开关按 `id` 保存，未指定时使用 `entry`。前端代码运行在 WebView 中，不能直接引用 QuickJS 的 `exports`、`config` 或 `dataStore`。

## 六、小程序与消息按钮

### 6.1 `miniApps`：在侧边栏查看问候次数

```json
{
  "miniApps": [
    { "id": "counter", "name": "问候统计", "icon": "👋", "entry": "counter.html" }
  ]
}
```

每项需要插件内唯一的 `id`、`name` 和 `entry`，可加 `icon`、`description`。在插件根目录放入 **counter.html**：

```html
<!doctype html>
<html lang="zh-CN">
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>问候统计</title>
<p>累计问候：<output id="count"></output> 次</p>
<button id="refresh">刷新</button>
<script>
  function refresh() {
    document.getElementById("count").textContent = rikkaData.get("hello.count") || "0";
  }
  document.getElementById("refresh").onclick = refresh;
  refresh();
</script>
</html>
```

仅使用第一节和本节的文件时，打包命令为 `zip hello.zip manifest.json main.js counter.html`。启用插件后，从聊天侧边栏打开「问候统计」。纯页面插件可去掉顶层 `entry`、`tools` 和 `main.js`，保留每个小程序的 HTML 入口。

小程序 WebView 只允许在插件目录内导航。页面通过 `rikkaData` 访问同一插件的字符串存储：`get(key)`、`set(key, value)`、`remove(key)`。`keys()` 和 `all()` 返回 JSON 字符串，分别用 `JSON.parse` 得到键数组和键值对象。页面没有直接调用 QuickJS 导出函数的接口。

### 6.2 `messageActions`：对话末尾的快捷操作

```json
{
  "messageActions": [
    { "label": "重新生成", "action": "regenerate" },
    { "label": "问候小明", "icon": "👋", "action": "slash", "payload": "请调用问候助手向小明打招呼。" }
  ]
}
```

聊天列表在非加载状态下汇总已启用插件的按钮。`label` 必填，`icon` 可选。`action` 默认是 `regenerate`，针对最后一个消息节点的当前消息重新生成。`slash` 将 `payload` 原样作为文本交给聊天发送流程，不会按名称查找 `exports` 或注册新的斜杠命令。其他动作只显示提示。

## 七、更新与热重载

同 ID 的 ZIP 再次导入会被拒绝，提高 `version` 也不会覆盖安装。开发时可通过宿主的插件文件写入功能更新文件，或在修改已安装目录后手动刷新。不要依赖后台文件监听。

| 操作 | 生效方式 |
|---|---|
| 通过 `PluginManager.writePluginFile` 写入 | 写入后重新扫描并更新目标插件的文件版本；即使清单未变，已启用的目标插件也会重载。 |
| 插件管理页刷新或 `reloadAllPlugins()` | 强制重新扫描并重载所有已启用且扫描正常的插件。 |
| 停用、再启用 | 停用时卸载沙箱，启用时重新加载。 |
| 保存插件配置 | 已启用的插件重建沙箱并重新注入配置，同时更新供应商和设置补丁。 |
| 切换单个前端脚本 | 保存开关，下次下发前端脚本时生效，不重建 QuickJS 沙箱。 |

文件版本变化会让已打开的小程序重建 WebView。重载后不要依赖 JS 全局变量或页面内存保存状态；需要保留的数据写入 `dataStore`。如果改动没有生效，先检查插件管理页的加载错误，再核对包内文件路径、`entry` 和导出名。

## 八、仓库示例

- [卡路里与蛋白质记录](plugins/calorie/)：工具、持久化数据和详情页卡片。
- [云南财经教务系统](plugins/ynufe/)：会话请求、图片处理和多文件打包。
