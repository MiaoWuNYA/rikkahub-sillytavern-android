package me.rerere.rikkahub.data.ai.tools

import android.content.Context
import com.whl.quickjs.wrapper.JSCallFunction
import com.whl.quickjs.wrapper.QuickJSContext
import com.whl.quickjs.wrapper.QuickJSObject
import java.security.SecureRandom
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.event.AppEvent
import me.rerere.rikkahub.browser.buildBrowserTools
import me.rerere.rikkahub.data.ai.tools.local.buildPhoneUseTool
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.phoneuse.PhoneUseManager
import me.rerere.rikkahub.data.ai.tools.local.buildCalendarCreateTool
import me.rerere.rikkahub.data.ai.tools.local.buildCalendarQueryTool
import me.rerere.rikkahub.data.ai.tools.local.buildScreenTimeTool
import me.rerere.rikkahub.data.ai.tools.local.buildAskUserTool
import me.rerere.rikkahub.data.ai.tools.local.buildClipboardTool
import me.rerere.rikkahub.data.ai.tools.local.buildTextToSpeechTool
import me.rerere.rikkahub.data.ai.tools.local.buildTimeInfoTool
import me.rerere.rikkahub.data.event.AppEventBus
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.tts.provider.TTSManager
import me.rerere.rikkahub.utils.readClipboardText
import me.rerere.rikkahub.utils.writeClipboardText
import java.io.File
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

/**
 * 清理 present_file 在 cache 目录留下的 shared_ 前缀缓存文件。
 * keep: 当前正在分享的文件——chooser 是异步的，目标 App 稍后才会真正读取 URI，
 * 提前删除会导致打开时 FileNotFoundException（分享静默失败）。
 */
private fun cleanupPresentFileCache(cacheDir: File, keep: File? = null) {
    try {
        cacheDir.listFiles()
            ?.filter { it.name.startsWith("shared_") && it != keep }
            ?.forEach { it.delete() }
    } catch (_: Exception) { }
}

@Serializable
sealed class LocalToolOption {
    @Serializable
    @SerialName("javascript_engine")
    data object JavascriptEngine : LocalToolOption()

    @Serializable
    @SerialName("time_info")
    data object TimeInfo : LocalToolOption()

    @Serializable
    @SerialName("clipboard")
    data object Clipboard : LocalToolOption()

    @Serializable
    @SerialName("tts")
    data object Tts : LocalToolOption()

    @Serializable
    @SerialName("ask_user")
    data object AskUser : LocalToolOption()

    @Serializable
    @SerialName("present_file")
    data object PresentFile : LocalToolOption()

    @Serializable
    @SerialName("python_engine")
    data object PythonEngine : LocalToolOption()

    @Serializable
    @SerialName("file_tools")
    data object FileTools : LocalToolOption()

    @Serializable
    @SerialName("shell_tools")
    data object ShellTools : LocalToolOption()


    @Serializable
    @SerialName("database_query")
    data object DatabaseQuery : LocalToolOption()

    @Serializable
    @SerialName("task_tools")
    data object TaskTools : LocalToolOption()

    @Serializable
    @SerialName("calculator")
    data object Calculator : LocalToolOption()

    @Serializable
    @SerialName("worker_tools")
    data object WorkerTools : LocalToolOption()

    @Serializable
    @SerialName("teammate_tools")
    data object TeammateTools : LocalToolOption()

    @Serializable
    @SerialName("send_message")
    data object SendMessage : LocalToolOption()

    @Serializable
    @SerialName("screen_time")
    data object ScreenTime : LocalToolOption()

    @Serializable
    @SerialName("calendar")
    data object Calendar : LocalToolOption()

    @Serializable
    @SerialName("device_toolbox")
    data object DeviceToolbox : LocalToolOption()

    @Serializable
    @SerialName("life_companion")
    data object LifeCompanion : LocalToolOption()

    @Serializable
    @SerialName("couple_space")
    data object CoupleSpace : LocalToolOption()

    // 上游 2.5.6：chart_display 本地工具
    @Serializable
    @SerialName("chart_display")
    data object ChartDisplay : LocalToolOption()

    // 通用文本差异对比（替换原先的二进制对比）
    @Serializable
    @SerialName("diff_text")
    data object DiffText : LocalToolOption()

    /** 把本地图片直接显示在聊天里（区别于 present_file 的系统分享面板）。 */
    @Serializable
    @SerialName("show_image")
    data object ShowImage : LocalToolOption()

    /** 调用已配置的生图提供商（如 NovelAI）生成图片并在聊天中展示。 */
    @Serializable
    @SerialName("generate_image")
    data object GenerateImage : LocalToolOption()

    /** 静态检查代码（Python 真分析，其余语言浅层提示）。 */
    @Serializable
    @SerialName("check_code")
    data object CodeCheck : LocalToolOption()

    /** 子 agent：主模型可把子任务派给独立 agent 完成后取回结果。 */
    @Serializable
    @SerialName("sub_agent")
    data object SubAgent : LocalToolOption()

    /** 手机操作：无障碍读屏 + 元素级点击/输入/滚动/按键/截图。 */
    @Serializable
    @SerialName("phone_use")
    data object PhoneUse : LocalToolOption()

    /** 旧版手机控制的序列名，只为读得下老配置，读入后换成 [PhoneUse]。 */
    @Serializable
    @SerialName("phone_control")
    data object PhoneControlLegacy : LocalToolOption()

    /** AI 浏览器代理：可见的 WebView + 快照/点击/输入/截图一组工具。 */
    @Serializable
    @SerialName("browser_agent")
    data object BrowserAgent : LocalToolOption()

    /** 设置控制：分级懒加载读写应用设置。 */
    @Serializable
    @SerialName("settings_control")
    data object SettingsControl : LocalToolOption()

    /** 创造模式：让模型直接写/装/导出/删除插件。 */
    @Serializable
    @SerialName("plugin_author")
    data object PluginAuthor : LocalToolOption()
}

class LocalTools(
    private val context: Context,
    private val eventBus: AppEventBus,
    private val ttsManager: TTSManager,
    private val settingsStore: SettingsStore,
    private val pluginManager: me.rerere.rikkahub.plugin.manager.PluginManager,
    private val pluginSettingsService: me.rerere.rikkahub.plugin.settings.PluginSettingsService,
    private val phoneUseManager: PhoneUseManager,
    private val filesManager: FilesManager,
) {
    // ── Persistent JS engine ──
    private var jsExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val jsContextLock = Any()
    @Volatile private var jsContext: QuickJSContext? = null
    private val loadedLibraries = mutableSetOf<String>()
    @Volatile private var contextDirty = false  // set on timeout → force reset next call

    private fun getOrCreateJSContext(): QuickJSContext {
        if (jsContext == null) {
            synchronized(jsContextLock) {
                if (jsContext == null) {
                    jsContext = QuickJSContext.create()

                    // ── Hardware true random via SecureRandom → JS bridge ──
                    val sr = SecureRandom()
                    jsContext!!.globalObject.setProperty("__hardwareRandU32", JSCallFunction {
                        val b = ByteArray(4); sr.nextBytes(b)
                        (b[0].toInt() and 0xFF) or
                        ((b[1].toInt() and 0xFF) shl 8) or
                        ((b[2].toInt() and 0xFF) shl 16) or
                        ((b[3].toInt() and 0xFF) shl 24)
                    })
                    jsContext!!.evaluate(
                        "crypto={getRandomValues:function(a){" +
                        "for(var i=0;i<a.length;i++)a[i]=__hardwareRandU32();return a}};"
                    )

                    // ── Console wired to tool logs via JS array ──
                    // After eval, __console_logs is extracted and cleared
                    jsContext!!.evaluate(
                        "var __console_logs=[];" +
                        "console={log:function(){for(var i=0;i<arguments.length;i++)__console_logs.push(String(arguments[i]))}," +
                        "error:function(){for(var i=0;i<arguments.length;i++)__console_logs.push('[ERROR] '+String(arguments[i]))}," +
                        "warn:function(){for(var i=0;i<arguments.length;i++)__console_logs.push('[WARN] '+String(arguments[i]))}," +
                        "info:function(){for(var i=0;i<arguments.length;i++)__console_logs.push('[INFO] '+String(arguments[i]))}};"
                    )

                    // ── Device timezone (IANA name) → JS global, for Intl polyfill ──
                    // E.g. "Asia/Shanghai", "America/New_York", "Europe/London"
                    // The Intl polyfill in engine entry files reads this variable to
                    // return the correct timezone from resolvedOptions().timeZone,
                    // instead of hardcoding "UTC".
                    val deviceTz = java.util.TimeZone.getDefault().getID()
                    jsContext!!.evaluate("var __device_timezone = '$deviceTz';")
                }
            }
        }
        return jsContext!!
    }

    private fun resetJSContext() {
        synchronized(jsContextLock) {
            jsContext?.destroy()
            jsContext = null
            loadedLibraries.clear()
        }
    }

    /** Abandon current JS context WITHOUT calling destroy() — safe when native code
     *  might still be running on a stuck thread (after timeout). GC cleans up later. */
    private fun abandonJSContext() {
        synchronized(jsContextLock) {
            jsContext = null
            loadedLibraries.clear()
        }
    }

    val javascriptTool by lazy {
        Tool(
            name = "eval_javascript",
            description = "Execute JavaScript via QuickJS (ES2020) for calculations or text processing.\n\n" +
                "The JS context persists between calls — libraries loaded via action='load' stay available.\n" +
                "⚠️ Eval runs in a block scope: `const`/`let` are local to each call; use `var` to persist across calls.\n\n" +
                "- action: 'eval' (default) | 'load' | 'reset'\n" +
                "- library: asset filename without .js (for action='load') — loads once, cached\n" +
                "- function: (optional) call a global function by name with JSON args\n" +
                "- code: JavaScript to execute (for action='eval')\n" +
                "- timeout: (optional) seconds, default 600, max 600",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("action", buildJsonObject {
                            put("type", "string")
                            put("enum", kotlinx.serialization.json.buildJsonArray {
                                add("eval"); add("load"); add("reset")
                            })
                            // 注意：不能写成 "eval (execute code)" —— `eval (` 会触发部分中转站
                            // WAF 的 JS eval() 调用检测规则，导致 upstream_content_rejected
                            put("description", "Action: eval = execute code, load = pre-load library, reset = clear context")
                        })
                        put("library", buildJsonObject {
                            put("type", "string")
                            put("description", "Asset filename without .js (for action='load')")
                        })
                        put("function", buildJsonObject {
                            put("type", "string")
                            put("description", "Call a global function by name. Use 'args' to pass JSON array.")
                        })
                        put("args", buildJsonObject {
                            put("type", "array")
                            put("description", "JSON array of arguments for function call")
                            // Gemini 要求 array 必须带 items，否则 400 INVALID_ARGUMENT
                            put("items", buildJsonObject {})
                        })
                        put("code", buildJsonObject {
                            put("type", "string")
                            put("description", "JavaScript code to execute (for action='eval')")
                        })
                        put("timeout", buildJsonObject {
                            put("type", "integer")
                            put("description", "Timeout in seconds (default 600, max 600)")
                        })
                    }
                )
            },
            execute = {
                val logs = arrayListOf<String>()
                val action = it.jsonObject["action"]?.jsonPrimitive?.contentOrNull ?: "eval"
                val library = it.jsonObject["library"]?.jsonPrimitive?.contentOrNull
                val code = it.jsonObject["code"]?.jsonPrimitive?.contentOrNull
                val funcName = it.jsonObject["function"]?.jsonPrimitive?.contentOrNull
                val rawArgs = it.jsonObject["args"]?.toString() // works for both arrays and objects
                val timeoutSec = (it.jsonObject["timeout"]?.jsonPrimitive?.contentOrNull ?: "600").toLongOrNull() ?: 600L
                val safeTimeout = minOf(timeoutSec, 600L)

                var future: java.util.concurrent.Future<String>? = null
                try {
                    future = jsExecutor.submit<String> {
                        when (action) {
                            "reset" -> {
                                resetJSContext()
                                logs.add("[INFO] JS context reset — all libraries cleared")
                                "ok"
                            }
                            "load" -> {
                                // Also check contextDirty here — if previous eval timed out, the old
                                // context was abandoned by the eval branch. Without this check, load
                                // uses the stale (or abandoned-null) context while loadedLibraries still
                                // has entries, so it skips loading. Then the next eval creates a fresh
                                // context with no libraries loaded → "'X' is not defined".
                                if (contextDirty) {
                                    abandonJSContext()
                                    contextDirty = false
                                }
                                val lib = library ?: throw IllegalArgumentException("library is required for action='load'")
                                val ctx = getOrCreateJSContext()
                                if (lib !in loadedLibraries) {
                                    val engineCode = context.assets.open("$lib.js").bufferedReader().readText()
                                    ctx.evaluate(engineCode)
                                    loadedLibraries.add(lib)
                                    logs.add("[INFO] Loaded: $lib.js (${engineCode.length} bytes) — cached for subsequent calls")
                                } else {
                                    logs.add("[INFO] $lib.js already loaded (cached)")
                                }
                                "loaded"
                            }
                            else -> {
                                // If previous execution timed out, nuke the stuck context
                                if (contextDirty) {
                                    abandonJSContext()  // no destroy() — native code may still run
                                    contextDirty = false
                                    logs.add("[WARN] JS context was reset — previous execution had timed out and corrupted the runtime. Libraries need reloading.")
                                }
                                val ctx = getOrCreateJSContext()
                                // Wrap code in block scope: const/let die inside, var persists globally.
                                // This prevents "redeclaration of X" errors on repeated eval_javascript calls
                                // while still allowing `var engine = ...` to survive across calls.
                                val codeResult = if (!code.isNullOrBlank()) {
                                    logs.add("[INFO] eval: ${code.take(100)}...")
                                    ctx.evaluate("{\n$code\n}")
                                } else null

                                // Call function if specified (with safe arg binding)
                                val funcResult = if (funcName != null) {
                                    val argsJson = rawArgs ?: "[]"
                                    // Bind args via temp global to avoid string escaping in eval
                                    ctx.evaluate("__js_args = $argsJson")
                                    ctx.evaluate("$funcName.apply(null, __js_args)")
                                } else null

                                val finalResult = funcResult ?: codeResult
                                val resultStr = when (finalResult) {
                                    null -> "ok"
                                    is QuickJSObject -> finalResult.stringify()
                                    else -> finalResult.toString()
                                }
                                // Extract console.log output from JS array
                                try {
                                    val jsLogs = ctx.evaluate("var _l=__console_logs;__console_logs=[];JSON.stringify(_l)")
                                    if (jsLogs is String && jsLogs != "[]") {
                                        val arr = kotlinx.serialization.json.Json.parseToJsonElement(jsLogs).jsonArray
                                        arr.forEach { logs.add("[js] ${it.jsonPrimitive.content}") }
                                    }
                                } catch (_: Exception) { /* console extraction best-effort */ }
                                resultStr
                            }
                        }
                    }
                    val resultStr = future!!.get(safeTimeout, java.util.concurrent.TimeUnit.SECONDS)
                    val payload = buildJsonObject {
                        if (logs.isNotEmpty()) put("logs", JsonPrimitive(logs.joinToString("\n")))
                        put("result", JsonPrimitive(resultStr))
                    }
                    listOf(UIMessagePart.Text(payload.toString()))
                } catch (e: java.util.concurrent.TimeoutException) {
                    future?.cancel(true)
                    // Native QuickJS evaluate() can't be interrupted — the thread is stuck.
                    // Abandon the old executor+context entirely, force a fresh start next call.
                    jsExecutor.shutdownNow()
                    jsExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
                    contextDirty = true
                    error("JavaScript execution timed out after ${safeTimeout}s — context will be reset on next call")
                } catch (e: Exception) {
                    future?.cancel(true)
                    val msg = e.message ?: e.toString()
                    error("JavaScript error: $msg")
                }
            }
        )
    }

    val timeTool by lazy { buildTimeInfoTool() }

    val clipboardTool by lazy { buildClipboardTool(context) }

    val ttsTool by lazy { buildTextToSpeechTool(eventBus, ttsManager, settingsStore) }

    val askUserTool by lazy { buildAskUserTool() }

    val presentFileTool by lazy {
        Tool(
            name = "present_file",
            description = "Show a file to the user via the system share sheet for saving, sending, or opening with another app.\n\n" +
                "Use this tool to present screenshots, documents, or exported data.\n" +
                "Opens the system share sheet so the user can choose how to handle the file.\n\n" +
                "When to use:\n" +
                "- Present a file for saving, sending, or opening with another app\n" +
                "- Share screenshots, documents, or exported data\n\n" +
                "Args:\n" +
                "- path: Absolute path to the file to present",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("path", buildJsonObject {
                            put("type", "string")
                            put("description", "Absolute path to the file to present to the user")
                        })
                    },
                    required = listOf("path"),
                )
            },
            execute = {
                val path = it.jsonObject["path"]?.jsonPrimitive?.content
                    ?: error("path is required")
                val file = File(path)
                if (!file.exists()) error("File not found: $path")
                if (!file.canRead()) error("Cannot read file: $path")

                // Copy to cache dir for FileProvider sharing
                val cacheFile = File(context.cacheDir, "shared_" + file.name)
                cacheFile.parentFile?.mkdirs()
                file.copyTo(cacheFile, overwrite = true)

                val uri = androidx.core.content.FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    cacheFile
                )

                val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = guessMimeType(file.name)
                    putExtra(android.content.Intent.EXTRA_STREAM, uri)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(
                    android.content.Intent.createChooser(intent, null).apply {
                        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )

                // 清理旧缓存文件（保留本次分享的文件，见 cleanupPresentFileCache 注释）
                cleanupPresentFileCache(context.cacheDir, keep = cacheFile)

                val payload = buildJsonObject {
                    put("success", true)
                    put("path", path)
                    put("size", kotlinx.serialization.json.JsonPrimitive(file.length()))
                }
                listOf(UIMessagePart.Text(payload.toString()))
            }
        )
    }

    val phoneUseTool by lazy {
        buildPhoneUseTool(
            ownPackageName = context.packageName,
            manager = phoneUseManager,
            saveScreenshot = { bytes ->
                filesManager.createChatFilesByByteArrays(listOf(bytes), "screenshot.jpg", "image/jpeg")
                    .first().toString()
            },
        )
    }

    val screenTimeTool by lazy { buildScreenTimeTool(context, eventBus) }

    val calendarQueryTool by lazy { buildCalendarQueryTool(context) }

    val calendarCreateTool by lazy { buildCalendarCreateTool(context) }

    // 设备工具箱元工具：懒发现模式，内部工具不直接注册
    val deviceToolboxTool by lazy { createDeviceToolboxTool(context) }

    // 上游 2.5.6：图表展示工具
    val chartDisplayTool by lazy { buildChartDisplayTool() }

    // 通用文本差异对比（替换原先的二进制对比）
    val diffTextTool by lazy { buildDiffTextTool(context) }
    val showImageTool by lazy { buildShowImageTool(context) }
    val generateImageTool by lazy { buildGenerateImageTool(settingsStore, filesManager) }
    val codeCheckTool by lazy { buildCodeCheckTool(context) }

    /** 按选项分组：懒加载按组登记，模型只在需要时加载 */
    fun getToolGroups(options: List<LocalToolOption>): Map<String, List<Tool>> =
        options.distinct().associate { it.groupId() to getTools(listOf(it)) }

    fun getTools(options: List<LocalToolOption>): List<Tool> {
        val tools = mutableListOf<Tool>()
        if (options.contains(LocalToolOption.JavascriptEngine)) {
            tools.add(javascriptTool)
        }
        if (options.contains(LocalToolOption.TimeInfo)) {
            tools.add(timeTool)
        }
        if (options.contains(LocalToolOption.Clipboard)) {
            tools.add(clipboardTool)
        }
        if (options.contains(LocalToolOption.Tts)) {
            tools.add(ttsTool)
        }
        if (options.contains(LocalToolOption.AskUser)) {
            tools.add(askUserTool)
        }
        if (options.contains(LocalToolOption.PresentFile)) {
            tools.add(presentFileTool)
        }
        if (options.contains(LocalToolOption.ScreenTime)) {
            tools.add(screenTimeTool)
        }
        if (options.contains(LocalToolOption.Calendar)) {
            tools.add(calendarQueryTool)
            tools.add(calendarCreateTool)
        }
        if (options.contains(LocalToolOption.DeviceToolbox)) {
            tools.add(deviceToolboxTool)
        }
        if (options.contains(LocalToolOption.ChartDisplay)) {
            tools.add(chartDisplayTool)
        }
        if (options.contains(LocalToolOption.ShowImage)) {
            tools.add(showImageTool)
        }
        if (options.contains(LocalToolOption.GenerateImage)) {
            tools.add(generateImageTool)
        }

        if (options.contains(LocalToolOption.CodeCheck)) {
            tools.add(codeCheckTool)
        }

        if (options.contains(LocalToolOption.DiffText)) {
            tools.add(diffTextTool)
        }

        // 手机操作直连注册，不走 device_toolbox 二级分发，省每步一次往返
        if (options.contains(LocalToolOption.PhoneUse) && PhoneUseManager.isSupported) {
            tools.add(phoneUseTool)
        }

        // AI 浏览器代理：只在助手开关打开时注册，全局开关在工具内部再判一次
        if (options.contains(LocalToolOption.BrowserAgent)) {
            tools.addAll(buildBrowserTools(context, settingsStore))
        }
        if (options.contains(LocalToolOption.SettingsControl)) {
            tools.add(
                buildSettingsControlTool(
                    settingsStore = settingsStore,
                    patchRecorder = pluginSettingsService,
                    onPatchCreated = { pluginManager.refreshPlugins() },
                )
            )
        }
        if (options.contains(LocalToolOption.PluginAuthor)) {
            tools.add(buildPluginAuthorTool(context, pluginManager))
        }
        return tools
    }
}

/**
 * 去重：同名工具保留第一个（对标 Claude Code uniqBy）。
 * Provider 不接受同名工具，用这个兜底防止 "Tool names must be unique" 错误。
 */
fun deduplicateTools(tools: List<Tool>): List<Tool> {
    val seen = LinkedHashSet<String>()
    return tools.filter { seen.add(it.name) }
}

private fun guessMimeType(fileName: String): String {
    val ext = fileName.substringAfterLast('.', "").lowercase()
    return android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
}

/** 懒加载分组名 */
fun LocalToolOption.groupId(): String = when (this) {
    LocalToolOption.JavascriptEngine -> "javascript"
    LocalToolOption.TimeInfo -> "time"
    LocalToolOption.Clipboard -> "clipboard"
    LocalToolOption.Tts -> "tts"
    LocalToolOption.AskUser -> "ask_user"
    LocalToolOption.PresentFile -> "present"
    LocalToolOption.PythonEngine -> "python"
    LocalToolOption.FileTools -> "file"
    LocalToolOption.ShellTools -> "shell"
    LocalToolOption.DatabaseQuery -> "database"
    LocalToolOption.TaskTools -> "task"
    LocalToolOption.Calculator -> "calculator"
    LocalToolOption.WorkerTools -> "worker"
    LocalToolOption.TeammateTools -> "teammate"
    LocalToolOption.SendMessage -> "send_message"
    LocalToolOption.ScreenTime -> "screen_time"
    LocalToolOption.Calendar -> "calendar"
    LocalToolOption.DeviceToolbox -> "device"
    LocalToolOption.LifeCompanion -> "life"
    LocalToolOption.CoupleSpace -> "couple"
    LocalToolOption.ChartDisplay -> "chart"
    LocalToolOption.DiffText -> "diff"
    LocalToolOption.ShowImage -> "image"
    LocalToolOption.GenerateImage -> "generate_image"
    LocalToolOption.CodeCheck -> "code"
    LocalToolOption.SubAgent -> "subagent"
    LocalToolOption.PhoneUse, LocalToolOption.PhoneControlLegacy -> "phone"
    LocalToolOption.BrowserAgent -> "browser"
    LocalToolOption.SettingsControl -> "settings"
    LocalToolOption.PluginAuthor -> "plugin"
}