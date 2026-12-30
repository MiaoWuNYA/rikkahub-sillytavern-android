package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart

private val suToken = Regex("""\bsu\b""")

/**
 * Shell 执行工具 — execute_command
 * 在 Android 沙箱中执行 shell 命令，返回 stdout、stderr 和退出码。
 * 注意：权限仅限于 App 自身的 sandbox 目录。
 */
fun createShellTools(): List<Tool> {
    return listOf(
        Tool(
            name = "execute_command",
            description = """
                Execute a shell command on the Android device. Returns stdout, stderr, and exit code as a JSON object.
                Use file_read/write/list/copy/move for file operations. Use for: logcat, device info, grep, zip, builds.
                Avoid: interactive commands (they will hang). 600s timeout.
            """.trimIndent().replace("\n", " "),
            needsApproval = { true },
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("command", buildJsonObject {
                            put("type", "string")
                            put("description", "Shell command to execute (e.g., 'logcat -d | grep Error', 'ls -la', 'df -h')")
                        })
                    },
                    required = listOf("command"),
                )
            },
            execute = { args ->
                val command = args.jsonObject["command"]?.jsonPrimitive?.content
                    ?: error("command parameter is required")
                // 拒绝显式提权请求；仍只以应用身份启动系统 shell。
                require(!suToken.containsMatchIn(command.filterNot { it in "'\"\\" })) { "su is not supported" }
                val process = try {
                    Runtime.getRuntime().exec(arrayOf("/system/bin/sh", "-c", command))
                } catch (e: Exception) {
                    error("Failed to start command: ${e.message}")
                }
                try {
                    withTimeout(600_000L) {
                        // Read stdout and stderr in parallel to avoid deadlock
                        val (stdout, stderr) = coroutineScope {
                            val stdoutDeferred = async {
                                process.inputStream.bufferedReader().readText()
                            }
                            val stderrDeferred = async {
                                process.errorStream.bufferedReader().readText()
                            }
                            stdoutDeferred.await() to stderrDeferred.await()
                        }
                        // waitFor 返回 false 说明 5s 内没退出，exitValue() 会抛异常——先判断再取
                        val exited = process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)
                        val exitCode = if (exited) process.exitValue() else -1
                        process.destroy()
                        val payload = buildJsonObject {
                            put("stdout", kotlinx.serialization.json.JsonPrimitive(stdout.truncateForToolResult()))
                            put("stderr", kotlinx.serialization.json.JsonPrimitive(stderr.truncateForToolResult()))
                            put("exit_code", kotlinx.serialization.json.JsonPrimitive(exitCode))
                        }
                        listOf(UIMessagePart.Text(payload.toString()))
                    }
                } catch (e: TimeoutCancellationException) {
                    process.destroyForcibly()
                    error("Command timed out after 600 seconds")
                }
            },
        )
    )
}
