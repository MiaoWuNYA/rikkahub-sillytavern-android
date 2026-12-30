# Lantern Plugin Development Guide

[中文版](PLUGINS_GUIDE.md) · Lantern's plugin system is derived from orangechat/Tumin (AGPL-3.0). This guide covers the native plugin format in the current Android client.

## 1. Build your first tool plugin

This plugin greets someone by name and keeps a running count. Create two UTF-8 files in an empty directory. `manifest.json` tells the model what the tool does, and `main.js` implements it.

**manifest.json**

```json
{
  "id": "com.example.hello",
  "name": "Greeting Assistant",
  "description": "Greet someone by name and count the greetings.",
  "version": "1.0.0",
  "author": "Example Author",
  "icon": "👋",
  "entry": "main.js",
  "tools": [
    {
      "name": "say_hello",
      "description": "Greet the named person and return the greeting and the total count.",
      "parameters": [
        { "name": "name", "type": "string", "description": "Name to use", "required": true }
      ]
    }
  ]
}
```

**main.js**

```javascript
exports.say_hello = function (params) {
  const greeting = config.greeting || "Hello";
  const count = Number(dataStore.get("hello.count") || "0") + 1;
  dataStore.set("hello.count", String(count));
  return { greeting: greeting + ", " + (params.name || "friend") + "!", count: count };
};
```

Run this command in the directory containing both files:

```bash
zip hello.zip manifest.json main.js
```

1. Open **Settings → Tavern Features → Extension Management → Plugins**. If Android asks for storage permission, Lantern uses **All files access** to manage plugins in shared storage.
2. Tap **Import plugin ZIP** or **+** beside **Ungrouped Plugins**. Choose `hello.zip`, review the declared tools and network hosts, then tap **Install**. Check that the plugin is enabled and has no load error.
3. Choose a model that supports tool calls. Ask it to “Use Greeting Assistant to greet Alex.” With an empty store, the first call for Alex should return `{"greeting":"Hello, Alex!","count":1}`. The model decides whether to call the tool and how to present the result.

Package one plugin per ZIP. Lantern looks for `manifest.json` at the root, then one directory below it. All plugin paths are relative to the directory containing the manifest. Include every referenced file and preserve its relative path.

**The remaining JSON examples are manifest fragments.** Merge their fields into the root object above. Append entries to existing arrays as needed. If you already imported the sample, see [Updates and hot reload](#7-updates-and-hot-reload) before testing changes.

## 2. Manifest and permissions

### 2.1 Field reference

The native manifest requires six strings: `id`, `name`, `description`, `version`, `author`, and `icon`. Use a stable reverse-domain ID such as `com.example.hello` and an emoji for the icon. The ID cannot be blank, equal to `.`, or contain a path separator, a null character, or `..`.

All other fields are optional:

| Field | Type | Purpose |
| --- | --- | --- |
| `entry` | string | QuickJS script inside the plugin directory. Supply it for tools or a detail card. A plugin with only mini apps, frontend files, or manifest declarations can omit it. |
| `tools` | array | Tools and parameters exposed to the model. |
| `detailCard` | string | Name of the exported function that supplies the card on the plugin details page. |
| `config` | array | User settings on the plugin details page. |
| `allowedHosts` | string array | Hosts that QuickJS `fetch` and `http.*` may contact. |
| `systemPrompt` | string | Main plugin instructions, inline or in a file. |
| `sections` | array | Optional prompt sections controlled by configuration switches. |
| `injections` | array | Additional prompt text. See section 5.1 for how Lantern combines these fields. |
| `providers` | array or string | Provider definitions, or a `file:` or `enc:` reference to a JSON array. Each provider needs `id`, `name`, and `baseUrl`. Each item in `models` needs `modelId`. |
| `settings` | array | App settings patches. Each needs a supported `path` and a `value`; `label` is optional. |
| `regexes` | array | Regular expressions for user and assistant messages. Each needs `findRegex`; optional fields are `name`, `replaceString`, `promptOnly`, and `visualOnly`. |
| `frontend` | object | Local scripts and styles for chat cards. |
| `miniApps` | array | Standalone HTML pages in the chat sidebar. |
| `messageActions` | array | Buttons at the end of a conversation. |

The scanner ignores unknown fields. Older examples may use `hooks`, `hookConfigs`, `promptTemplate`, `customPage`, `customPageWebView`, or `ui`. These fields have no effect, even if the ZIP imports successfully.

### 2.2 Permissions and trust

- **Review plugins before importing them.** New plugins are enabled by default. Plugin tools return `false` from `needsApproval`, so design them to run without a confirmation prompt on each call. Check the source, scripts, network access, prompts, providers, and settings patches. The import preview shows the plugin's own declarations.
- The native manifest has no `permissions` mechanism. Declaring `ai_chat` or `disable_native_selection` grants no capabilities. QuickJS has no built-in `memoryBank` or `musicPlayer`, and mini apps have no `Bridge.callAI`.
- `allowedHosts` defaults to `[]`, which blocks sandbox requests. Use hostnames without a scheme, port, or path. `example.org` also matches its subdomains. `["*"]` allows every host. List only the hosts your plugin needs.
- The sandbox checks the URL passed to the request. Redirects may proceed without another allowlist check. The list does not govern WebView traffic or provider connections. Keep keys, cookies, and complete configuration objects out of logs, prompts, and tool results.

### 2.3 Assistants and character cards

Open the plugin details and choose **Assistants and character cards**. You can enable the plugin for everyone, only for selected entries, or for everyone except selected entries. Existing installations default to everyone. The main switch overrides the selection. Each entry uses the assistant ID, so cards with identical names can have different settings.

This selection covers chat tools, prompts, regex rules, frontend scripts and styles, message buttons, and mini apps. Providers, settings patches, and plugin storage remain app-wide. Use separate storage keys if your plugin needs to keep character data apart. The selection stays with the user and is omitted from exported plugin packages.

Native Lantern backups preserve these selections by plugin ID. Restoring an older backup keeps existing local restrictions. Upstream-compatible exports omit the selections.

## 3. QuickJS entry script and exports

### 3.1 How tool calls work

Lantern injects `config` and the built-in APIs, evaluates the single script named by `entry`, then collects enumerable functions on `exports`. Bundle multiple source files into one plain script before packaging. The entry script cannot use ES module `import` or `export`, Node.js `require()`, or `module.exports`.

1. **Declare the tool.** Each `tools` item needs `name` and `description`. The optional `parameters` array contains objects with `name`, `type`, optional `description`, and optional `required` (default `false`). Common types are `string`, `number`, `integer`, `boolean`, `object`, and `array`. The generated schema uses strings for array items and leaves object properties unspecified.
2. **Match the export.** `tools[].name` must exactly match a key on `exports`. An export alone does not register a model tool. A declaration without a matching export can still appear in the tool list, but the loader logs a warning and the call fails.
3. **Use the original name in JavaScript.** Lantern generates the model-facing name with a `plugin_` prefix, the normalized plugin ID, and the normalized tool name. If normalization changes the ID, Lantern appends a six-character hash to the ID. The full name is limited to 64 characters. Keep names short and distinct after normalization and truncation.
4. **Return a value synchronously.** The function receives one argument object. Return a value that `JSON.stringify` can serialize. Lantern sends the result to the model as JSON text, so you can return an object directly. A thrown JavaScript exception becomes an object with `success: false` and an `error` message.

QuickJS supports `const` and `let`. The loader rewrites `async function` and strips `await` using text replacement. It cannot reliably wait for a Promise. Write synchronous functions and bound the work they do. All plugins share one QuickJS thread. The host applies a 30-second coroutine timeout to tool calls, but it cannot interrupt a synchronous infinite loop.

### 3.2 Detail card

Add this field to the manifest:

```json
{ "detailCard": "hello_summary" }
```

Append the following export to `main.js`. The details page calls it by name, so you can leave it out of `tools`.

```javascript
exports.hello_summary = function () {
  return {
    title: "Greeting Assistant",
    items: [{ label: "Total greetings", value: dataStore.get("hello.count") || "0" }],
    note: "Each greeting adds one to the count."
  };
};
```

Lantern requests the card when the details page opens. Supply a nonblank `title` and at least one of the following: an `items` entry with a nonblank `label` or `value`, or a nonblank `note`. A title alone leaves the card hidden. The host applies an 8-second coroutine timeout, so read local data and keep network requests out of the card function.

## 4. Sandbox APIs

### 4.1 User settings: `config`

```json
{
  "config": [
    { "name": "greeting", "type": "string", "label": "Greeting", "default": "Hello" },
    { "name": "enable_tips", "type": "boolean", "label": "Include naming tips", "default": false }
  ]
}
```

Each field needs `name`, `type`, and `label`. Optional fields are `description`, `placeholder`, `required`, `default`, and `options`. For `select`, give `options` an array of objects with string `value` and `label` fields. The details page also has dedicated controls for `boolean`, `password`, and `model`. Both `string` and `number` use text inputs. Convert and validate numbers before using them.

QuickJS receives saved values in the global `config` object. The details page can display a default before the user saves anything. The sample uses `config.greeting || "Hello"` to handle that case. Change **Greeting** to `Hi` and call the tool again to see the new greeting.

**Selecting a model can give a plugin the provider's API key.** Use this field only with trusted plugins. A `model` field stores the selected model's UUID. For a field named `chat_model`, a successful lookup of the model and provider gives QuickJS three separate properties:

| Property | Value |
| --- | --- |
| `config.chat_model` | Provider's model ID |
| `config.chat_model_base_url` | Provider's base URL |
| `config.chat_model_api_key` | Provider's API key |

For subscription accounts or unresolved selections, the saved value remains unchanged and Lantern skips the extra fields. Selecting a model does not initiate an AI request.

### 4.2 Persistent storage: `dataStore`

Each plugin has its own persistent string key-value store, shared with its mini apps. `get` returns `null` for a missing key. Encode and decode objects and arrays explicitly:

```javascript
dataStore.set("prefs:display", JSON.stringify({ compact: true }));
const prefs = JSON.parse(dataStore.get("prefs:display") || "{}");
const keys = dataStore.list("prefs:"); // Omit the prefix to list all keys.
dataStore.del("prefs:display");
```

### 4.3 Synchronous requests: `fetch`

For this example, add `"allowedHosts": ["example.org"]` to the manifest. To expose the function to the model, append `{"name":"check_site","description":"Check the example site's HTTP status."}` to `tools`.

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

`fetch(url, options)` supports `GET` (default), `POST`, `PUT`, and `DELETE`. Options include `method`, a `headers` object, and a string `body`. The response provides `ok`, `status`, `headers`, `body`, `text()`, and `json()`. Check `ok` for HTTP errors; a network failure or a blocked host throws an exception. Connect, read, and write timeouts are 15 seconds each.

### 4.4 Sessions and images: `http` and `image.decode`

Use the synchronous `http` API for automatic cookie handling or binary responses. This helper expects an image URL on an allowed host:

```javascript
function imageSize(url) {
  const response = http.get(url, { timeoutMs: 10000 });
  if (!response.ok) return { error: "HTTP " + response.status };
  const img = image.decode(response.bytes());
  return { width: img.width, height: img.height };
}
```

- **Requests:** `http.request(method, url, options)` accepts a request body in `options.body`. The `get`, `head`, and `delete` helpers take `(url, options)`. The `post`, `put`, `postForm`, and `postJson` helpers take `(url, body, options)`. You can omit `options` or use it to set `headers`, `contentType`, and `timeoutMs`.
- **Responses:** In addition to the `fetch` response fields, `http` provides the final `url`, `redirected`, `bytes()` (`Uint8Array`), and `base64()` (string). `http.cookies(url)` returns the plugin's cookie map; the current implementation does not filter it by URL. `http.clearCookies()` clears the plugin's cookies.
- **Images:** `image.decode` accepts bytes, a Base64 string, or an `http` response. It returns `width`, `height`, and `pixels`, a `Uint8ClampedArray` in RGBA order. The red channel of pixel `(x, y)` is at index `(y * img.width + x) * 4`.

### 4.5 Encoding and debugging

Use `btoa` and `atob` for Base64, and `new TextEncoder().encode(text)` and `new TextDecoder().decode(bytes)` for UTF-8. `console.log`, `console.info`, `console.warn`, and `console.error` write to Android Logcat under `PluginSandbox`. Check `PluginLoader` for entry script failures and the list of exported functions.

## 5. Prompts and chat cards

### 5.1 Prompt text

```json
{
  "systemPrompt": "Use Greeting Assistant when the user explicitly asks for a greeting.",
  "sections": [
    { "name": "tips", "label": "Naming tips", "file": "file:tips.txt" }
  ],
  "injections": [
    { "name": "Names", "content": "Keep the spelling of the name the user supplied." }
  ]
}
```

Use the `enable_tips` switch from section 4.1 and add `tips.txt` beside the manifest. For example, write “If the user omits the name, ask who to greet.” Turn on **Include naming tips** to include that section.

Lantern combines prompt text in this order:

1. `systemPrompt` accepts inline text, a `file:` reference to a UTF-8 file, or an `enc:` reference to an encrypted file. If the main reference fails to resolve, Lantern skips the plugin's entire prompt, including sections and injections.
2. Each `sections` entry needs `name`, `label`, and `file`. Ordinary sections require `enable_<name>` to be true. The special `skills` section filters individual skills by `enable_<skill name>`.
3. Each `injections` entry uses a nonblank `file` in preference to `content`. An optional `name` labels the text. Lantern combines the pieces into one plugin prompt; `position` does not choose a separate insertion point.

### 5.2 Frontend scripts and styles

```json
{
  "frontend": {
    "styles": [{ "entry": "card.css" }],
    "scripts": [{ "id": "hello-card", "name": "Greeting card", "entry": "card.js", "enabled": true }]
  }
}
```

Include `card.css` and `card.js` in the ZIP. When frontend cards are enabled for a chat, Lantern collects styles and scripts from enabled plugins without load errors. Each file must be **1 MiB or smaller** and use a local path relative to the plugin directory, with no `..` segments. Lantern skips invalid or oversized files.

Script switches are saved by `id`, falling back to `entry` if `id` is blank or missing. Frontend code runs in a WebView and has no direct access to QuickJS `exports`, `config`, or `dataStore`.

## 6. Mini apps and message buttons

### 6.1 `miniApps`: show the greeting count in the sidebar

```json
{
  "miniApps": [
    { "id": "counter", "name": "Greeting count", "icon": "👋", "entry": "counter.html" }
  ]
}
```

Each mini app needs an `id` unique within the plugin, a `name`, and an `entry`. Optional fields are `icon` and `description`. Save **counter.html** beside the manifest:

```html
<!doctype html>
<html lang="en">
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Greeting count</title>
<p>Total greetings: <output id="count"></output></p>
<button id="refresh">Refresh</button>
<script>
  function refresh() {
    document.getElementById("count").textContent = rikkaData.get("hello.count") || "0";
  }
  document.getElementById("refresh").onclick = refresh;
  refresh();
</script>
</html>
```

If you use only the files from sections 1 and 6.1, package them together:

```bash
zip hello.zip manifest.json main.js counter.html
```

With the plugin enabled, open **Greeting count** from the chat sidebar. A standalone page plugin can omit the top-level `entry`, `tools`, and `main.js`. Each mini app still needs its own HTML entry.

The mini app WebView restricts navigation to files inside the plugin directory. Its `rikkaData` bridge shares the plugin's string store with QuickJS:

| Mini app call | Result |
| --- | --- |
| `rikkaData.get(key)` | Stored string or `null` |
| `rikkaData.set(key, value)` | Writes a string |
| `rikkaData.remove(key)` | Deletes a key |
| `JSON.parse(rikkaData.keys())` | Array of keys |
| `JSON.parse(rikkaData.all())` | Object containing all key-value pairs |

The page has no bridge for calling QuickJS exports directly.

### 6.2 `messageActions`: add buttons at the end of a conversation

```json
{
  "messageActions": [
    { "label": "Regenerate", "action": "regenerate" },
    { "label": "Greet Alex", "icon": "👋", "action": "slash", "payload": "Use Greeting Assistant to greet Alex." }
  ]
}
```

The chat list shows buttons from enabled plugins while no reply is loading. Each button requires `label` and can include an `icon`.

- `regenerate` (default) regenerates from the currently selected message in the last message node.
- `slash` passes `payload` unchanged to the chat send flow as text. It neither looks up an export by name nor registers a slash command. In the example, the model still decides whether to call the tool.
- Other action names only display a notice.

## 7. Updates and hot reload

Lantern rejects a second ZIP with the same plugin ID, even if you increase `version`. Editing the original ZIP has no effect on an installed plugin. During development, edit the installed files in `Shared storage/Rikkahub/plugins/<plugin ID>/` and tap **Refresh** on the Plugins page. Check that you trust the changes before refreshing, since other apps with write access can modify shared files. There is no automatic file watcher.

| Action | What changes |
| --- | --- |
| Write a file through the host's `PluginManager.writePluginFile` | Lantern rescans and updates the target plugin's file revision. If enabled, it reloads even when the manifest is unchanged. |
| Tap **Refresh** or call `reloadAllPlugins()` on the host | Lantern rescans and reloads every enabled plugin that passed the scan. |
| Disable and re-enable a plugin | Disabling unloads the sandbox. Enabling loads it again. |
| Save plugin configuration | Lantern rebuilds the enabled plugin's sandbox with the new configuration and updates provider definitions and settings patches. |
| Toggle one frontend script | Lantern saves the switch for the next frontend script delivery. The QuickJS sandbox stays loaded. |

A file revision change recreates the WebView of an open mini app. Write persistent state to `dataStore`; JavaScript globals and in-page state can disappear on reload. If a change seems to have no effect, check the Plugins page for load errors, then verify the file paths, `entry`, and export names. Fix the files and refresh again.

## 8. Repository examples

- [Calorie and protein tracker](plugins/calorie/): tools, persistent data, and a detail card.
- [YNUFE academic system](plugins/ynufe/): session requests, image processing, and bundling multiple source files.
- [AI model catalog](plugins/aimodels/): a local data cache, export checks, and a Node.js test with mock sandbox APIs.
