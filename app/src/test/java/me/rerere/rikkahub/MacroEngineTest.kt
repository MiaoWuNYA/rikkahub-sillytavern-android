package me.rerere.rikkahub

import android.content.Context
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.transformers.DefaultPlaceholderProvider
import me.rerere.rikkahub.data.ai.transformers.MacroEngine
import me.rerere.rikkahub.data.ai.transformers.MacroVars
import me.rerere.rikkahub.data.ai.transformers.PlaceholderCtx
import me.rerere.rikkahub.data.ai.transformers.TurnMacroSnapshot
import me.rerere.rikkahub.data.ai.transformers.buildTurnMacroSnapshot
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.GenerationType
import me.rerere.rikkahub.data.model.GroupChat
import me.rerere.rikkahub.data.model.TavernCharacterData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/**
 * 宏引擎 2.0 完整语义测试（对齐 SillyTavern Macro 2.0）。
 */
class MacroEngineTest {

    /** 内存版变量存储，用于测试 */
    private class MemVars : MacroVars {
        private val locals = mutableMapOf<String, MutableMap<String, String>>()
        private val globals = mutableMapOf<String, String>()

        override fun get(chatKey: String?, name: String): String? {
            return if (chatKey == null) globals[name] else locals[chatKey]?.get(name)
        }

        override fun set(chatKey: String?, name: String, value: String) {
            if (chatKey == null) globals[name] = value
            else locals.getOrPut(chatKey) { mutableMapOf() }[name] = value
        }

        override fun inc(chatKey: String?, name: String): String {
            val next = (get(chatKey, name)?.toLongOrNull() ?: 0L) + 1
            set(chatKey, name, next.toString())
            return next.toString()
        }

        override fun dec(chatKey: String?, name: String): String {
            val next = (get(chatKey, name)?.toLongOrNull() ?: 0L) - 1
            set(chatKey, name, next.toString())
            return next.toString()
        }

        override fun add(chatKey: String?, name: String, value: String) {
            val current = get(chatKey, name)
            val left = current?.toLongOrNull()
            val right = value.toLongOrNull()
            set(
                chatKey,
                name,
                when {
                    left != null && right != null -> (left + right).toString()
                    current == null -> value
                    else -> current + value
                }
            )
        }

        override fun has(chatKey: String?, name: String): Boolean = get(chatKey, name) != null

        override fun delete(chatKey: String?, name: String) {
            if (chatKey == null) globals.remove(name)
            else locals[chatKey]?.remove(name)
        }
    }

    private fun engine(
        vars: MacroVars = MemVars(),
        legacy: Map<String, me.rerere.rikkahub.data.ai.transformers.PlaceholderInfo> = emptyMap(),
    ) = MacroEngine(legacy, vars)

    private fun ctx(
        assistant: Assistant = Assistant(),
        messages: List<UIMessage> = emptyList(),
        conversationId: Uuid? = null,
        generationType: GenerationType? = null,
        settings: Settings = Settings(),
        turnFrozen: TurnMacroSnapshot? = null,
    ): PlaceholderCtx = PlaceholderCtx(
        context = null,
        settingsStore = null,
        settings = settings,
        model = Model(),
        assistant = assistant,
        messages = messages,
        conversationId = conversationId,
        generationType = generationType,
        turnFrozen = turnFrozen,
    )

    // ---------- {{user}} 的取值来源（读盘未完成时不能落成 "user"） ----------

    /**
     * SettingsStore 在读盘完成前给出的是占位实例（Settings.dummy()，init=true）。
     * 开场白插入这条路径会先把宏结果**写进消息文本**，一旦那时取到空昵称，
     * 消息里就永久留着兜底值。这里用 settingsStore=null 复现最极端的未就绪状态：
     * 取值必须回落到调用方带进来的快照。
     */
    @Test
    fun userMacroFallsBackToSettingsSnapshotWhenStoreIsNotLoaded() {
        val e = MacroEngine(DefaultPlaceholderProvider.placeholders, MemVars())
        val settings = Settings(displaySetting = DisplaySetting(userNickname = "夏瑾"))
        assertEquals("夏瑾", e.substitute("{{user}}", ctx(settings = settings)))
        assertEquals("夏瑾", e.substitute("{{nickname}}", ctx(settings = settings)))
    }

    @Test
    fun userMacroKeepsLastResortDefaultWhenNobodyHasANickname() {
        val e = MacroEngine(DefaultPlaceholderProvider.placeholders, MemVars())
        assertEquals("user", e.substitute("{{user}}", ctx(settings = Settings())))
    }

    // ---------- 未知宏保留（Pebble 保护） ----------

    @Test
    fun unknownMacrosArePreserved() {
        val e = engine()
        assertEquals("{{ message }}", e.substitute("{{ message }}", ctx()))
        assertEquals("{{role}}", e.substitute("{{role}}", ctx()))
        assertEquals("前后 {{ unknown::x }} 后", e.substitute("前后 {{ unknown::x }} 后", ctx()))
    }

    @Test
    fun unclosedBraceIsPreserved() {
        val e = engine()
        assertEquals("abc {{unclosed", e.substitute("abc {{unclosed", ctx()))
    }

    // ---------- 旧宏兼容 ----------

    @Test
    fun legacyMacrosStillWork() {
        val legacy = mapOf(
            "char" to me.rerere.rikkahub.data.ai.transformers.PlaceholderInfo(
                displayName = {},
                resolver = { it.assistant.name },
            ),
            "cur_date" to me.rerere.rikkahub.data.ai.transformers.PlaceholderInfo(
                displayName = {},
                resolver = { "2026-08-03" },
            ),
        )
        val e = engine(legacy = legacy)
        val c = ctx(assistant = Assistant(name = "阿丽娜"))
        assertEquals("阿丽娜 2026-08-03", e.substitute("{{char}} {{cur_date}}", c))
    }

    @Test
    fun legacySingleBraceMacrosStillWork() {
        val legacy = mapOf(
            "char" to me.rerere.rikkahub.data.ai.transformers.PlaceholderInfo(
                displayName = {},
                resolver = { it.assistant.name },
            ),
            "cur_date" to me.rerere.rikkahub.data.ai.transformers.PlaceholderInfo(
                displayName = {},
                resolver = { "2026-08-03" },
            ),
        )
        val e = engine(legacy = legacy)
        val c = ctx(assistant = Assistant(name = "阿丽娜"))
        assertEquals("阿丽娜 2026-08-03", e.substitute("{char} {cur_date}", c))
        // 单花括号与双花括号宏相邻时互不干扰
        assertEquals("阿丽娜 2026-08-03", e.substitute("{char} {{cur_date}}", c))
    }

    // ---------- 自引用放大保护（粘贴宏文档场景） ----------

    @Test
    fun selfReferentialMacroValuesAreNotRescanned() {
        // 把宏文档粘贴进消息：{{lastUserMessage}} / {{original}} 的值就是整段原文（含字面宏）。
        // 展开必须单遍：值里的 {{...}} 不再展开、替换输出不再重扫，
        // 否则旧实现对结果逐 key replace 会把原文指数级复制后发给模型
        val doc = "DOC {{lastUserMessage}} {{original}} END"
        val legacy = mapOf(
            "lastUserMessage" to me.rerere.rikkahub.data.ai.transformers.PlaceholderInfo(
                displayName = {},
                resolver = { doc },
            ),
            "original" to me.rerere.rikkahub.data.ai.transformers.PlaceholderInfo(
                displayName = {},
                resolver = { doc },
            ),
        )
        val e = engine(legacy = legacy)
        assertEquals("A $doc $doc B", e.substitute("A {{lastUserMessage}} {{original}} B", ctx()))
    }

    @Test
    fun legacyValueContainingMacroIsKeptLiteral() {
        // 单花括号兼容同样单遍：值里的 {cur_date} 不再展开
        val legacy = mapOf(
            "char" to me.rerere.rikkahub.data.ai.transformers.PlaceholderInfo(
                displayName = {},
                resolver = { "{cur_date}" },
            ),
            "cur_date" to me.rerere.rikkahub.data.ai.transformers.PlaceholderInfo(
                displayName = {},
                resolver = { "X" },
            ),
        )
        val e = engine(legacy = legacy)
        assertEquals("{cur_date}", e.substitute("{char}", ctx()))
    }

    // ---------- {{if}} 条件 ----------

    @Test
    fun ifInlineTruthyFalsy() {
        val e = engine()
        assertEquals("A", e.substitute("{{if::true::A{{else}}B}}", ctx()))
        assertEquals("B", e.substitute("{{if::false::A{{else}}B}}", ctx()))
        assertEquals("B", e.substitute("{{if::0::A{{else}}B}}", ctx()))
        assertEquals("B", e.substitute("{{if::off::A{{else}}B}}", ctx()))
        assertEquals("B", e.substitute("{{if::  ::A{{else}}B}}", ctx()))
    }

    @Test
    fun ifBlockWithElse() {
        val e = engine()
        assertEquals("甲", e.substitute("{{if true}}甲{{else}}乙{{/if}}", ctx()))
        assertEquals("乙", e.substitute("{{if false}}甲{{else}}乙{{/if}}", ctx()))
        assertEquals("甲", e.substitute("{{if true}}甲{{/if}}", ctx()))
        assertEquals("", e.substitute("{{if false}}甲{{/if}}", ctx()))
    }

    @Test
    fun ifInlineWithElseMacro() {
        val e = engine()
        assertEquals("B", e.substitute("{{if::false::A{{else}}B}}", ctx()))
    }

    @Test
    fun ifInversion() {
        val e = engine()
        assertEquals("B", e.substitute("{{if::!true::A{{else}}B}}", ctx()))
        assertEquals("A", e.substitute("{{if::!false::A{{else}}B}}", ctx()))
        assertEquals("A", e.substitute("{{if !false}}A{{/if}}", ctx()))
    }

    @Test
    fun ifNestedMacroCondition() {
        val e = engine()
        val c = ctx(conversationId = Uuid.random())
        assertEquals("有", e.substitute("{{setvar::x::5}}{{if {{getvar::x}}::有{{else}}无}}", c))
        assertEquals("无", e.substitute("{{setvar::x::}}{{if {{getvar::x}}::有{{else}}无}}", c))
    }

    @Test
    fun ifComparisonOperators() {
        val e = engine()
        val c = ctx(conversationId = Uuid.random())
        assertEquals("大", e.substitute("{{setvar::n::7}}{{if::{{getvar::n}}>=5::大{{else}}小}}", c))
        assertEquals("小", e.substitute("{{setvar::n::3}}{{if::{{getvar::n}}>=5::大{{else}}小}}", c))
        assertEquals("等", e.substitute("{{setvar::n::5}}{{if::{{getvar::n}}==5::等{{else}}不等}}", c))
        assertEquals("且", e.substitute("{{setvar::a::1}}{{setvar::b::2}}{{if::{{getvar::a}}==1&&{{getvar::b}}==2::且{{else}}或}}", c))
        assertEquals("或", e.substitute("{{setvar::a::1}}{{setvar::b::9}}{{if::{{getvar::a}}==1||{{getvar::b}}==2::或{{else}}无}}", c))
    }

    @Test
    fun ifVariableShorthand() {
        val e = engine()
        val c = ctx(conversationId = Uuid.random())
        assertEquals("在", e.substitute("{{setvar::受伤::true}}{{if .受伤::在{{else}}不在}}", c))
        assertEquals("全局", e.substitute("{{setglobalvar::flag::1}}{{if \$flag::全局{{else}}无}}", c))
    }

    @Test
    fun ifBareMacroNameCondition() {
        val legacy = mapOf(
            "personality" to me.rerere.rikkahub.data.ai.transformers.PlaceholderInfo(
                displayName = {},
                resolver = { "外冷内热" },
            ),
            "emptyPersonality" to me.rerere.rikkahub.data.ai.transformers.PlaceholderInfo(
                displayName = {},
                resolver = { "" },
            ),
        )
        val e = engine(legacy = legacy)
        assertEquals("有性格", e.substitute("{{if personality}}有性格{{/if}}", ctx()))
        assertEquals("", e.substitute("{{if emptyPersonality}}有性格{{/if}}", ctx()))
        // 未注册的名字按官方语义视为非空字符串 → 真
        assertEquals("有性格", e.substitute("{{if nope}}有性格{{/if}}", ctx()))
    }

    @Test
    fun ifLazyEvaluationOnlyChosenBranch() {
        val e = engine()
        val c = ctx(conversationId = Uuid.random())
        // 未选中分支里的 setvar 不应执行
        assertEquals("", e.substitute("{{if false}}A{{setvar::x::1}}{{/if}}{{getvar::x}}", c))
        assertEquals("", e.substitute("{{getvar::x}}", c))
        // 选中分支应执行
        assertEquals("A1", e.substitute("{{if true}}A{{setvar::y::1}}{{/if}}{{getvar::y}}", c))
        assertEquals("1", e.substitute("{{getvar::y}}", c))
    }

    @Test
    fun nestedIfBlocks() {
        val e = engine()
        assertEquals("B", e.substitute("{{if true}}{{if false}}A{{else}}B{{/if}}{{/if}}", ctx()))
        assertEquals("A", e.substitute("{{if true}}{{if true}}A{{else}}B{{/if}}{{/if}}", ctx()))
    }

    // ---------- 变量 ----------

    @Test
    fun variableSetGet() {
        val e = engine()
        val c = ctx(conversationId = Uuid.random())
        assertEquals("", e.substitute("{{getvar::missing}}", c))
        assertEquals("123", e.substitute("{{setvar::a::123}}{{getvar::a}}", c))
    }

    @Test
    fun variableIncDecAdd() {
        val e = engine()
        val c = ctx(conversationId = Uuid.random())
        assertEquals("1", e.substitute("{{incvar::n}}", c))
        assertEquals("2", e.substitute("{{incvar::n}}", c))
        assertEquals("1", e.substitute("{{decvar::n}}", c))
        // addvar 在现有值上累加：1 + 5 = 6
        assertEquals("6", e.substitute("{{addvar::n::5}}{{getvar::n}}", c))
        // 字符串拼接
        assertEquals("ab", e.substitute("{{setvar::s::a}}{{addvar::s::b}}{{getvar::s}}", c))
    }

    @Test
    fun variableHasDelete() {
        val e = engine()
        val c = ctx(conversationId = Uuid.random())
        assertEquals("false", e.substitute("{{hasvar::a}}", c))
        assertEquals("true", e.substitute("{{setvar::a::1}}{{hasvar::a}}", c))
        assertEquals("", e.substitute("{{deletevar::a}}{{getvar::a}}", c))
        assertEquals("false", e.substitute("{{hasvar::a}}", c))
    }

    @Test
    fun globalVsLocalIsolation() {
        val e = engine()
        val c1 = ctx(conversationId = Uuid.random())
        val c2 = ctx(conversationId = Uuid.random())
        e.substitute("{{setvar::local::1}}{{setglobalvar::global::9}}", c1)
        // 另一个会话：local 不可见，global 可见
        assertEquals("", e.substitute("{{getvar::local}}", c2))
        assertEquals("9", e.substitute("{{getglobalvar::global}}", c2))
    }

    @Test
    fun variableAliases() {
        val e = engine()
        val c = ctx(conversationId = Uuid.random())
        assertEquals("true", e.substitute("{{setvar::a::1}}{{varexists::a}}", c))
        assertEquals("", e.substitute("{{flushvar::a}}{{getvar::a}}", c))
        assertEquals("true", e.substitute("{{setglobalvar::g::1}}{{globalvarexists::g}}", c))
        assertEquals("", e.substitute("{{flushglobalvar::g}}{{getglobalvar::g}}", c))
    }

    // ---------- 官方变量简写（Variable Shorthands） ----------

    @Test
    fun shorthandGetSet() {
        val e = engine()
        val c = ctx(conversationId = Uuid.random())
        assertEquals("", e.substitute("{{.missing}}", c))
        assertEquals("", e.substitute("{{.name = 小明}}", c))
        assertEquals("小明", e.substitute("{{.name}}", c))
        assertEquals("9", e.substitute("{{\$g = 9}}{{\$g}}", c))
    }

    @Test
    fun shorthandIncDecAdd() {
        val e = engine()
        val c = ctx(conversationId = Uuid.random())
        assertEquals("1", e.substitute("{{.counter++}}", c))
        assertEquals("2", e.substitute("{{.counter++}}", c))
        assertEquals("1", e.substitute("{{.counter--}}", c))
        assertEquals("10", e.substitute("{{.score += 10}}{{.score}}", c))
        assertEquals("6", e.substitute("{{.health = 10}}{{.health -= 4}}{{.health}}", c))
    }

    @Test
    fun shorthandFallbackAndCoalesce() {
        val e = engine()
        val c = ctx(conversationId = Uuid.random())
        assertEquals("匿名", e.substitute("{{.name || 匿名}}", c))
        assertEquals("默认", e.substitute("{{.name ?? 默认}}", c))
        // 存在但为空：|| 走默认，?? 保留空
        e.substitute("{{.name = }}", c)
        assertEquals("匿名", e.substitute("{{.name || 匿名}}", c))
        assertEquals("", e.substitute("{{.name ?? 默认}}", c))
    }

    @Test
    fun shorthandCompare() {
        val e = engine()
        val c = ctx(conversationId = Uuid.random())
        e.substitute("{{.status = active}}", c)
        assertEquals("true", e.substitute("{{.status == active}}", c))
        assertEquals("false", e.substitute("{{.status != active}}", c))
        e.substitute("{{.score = 7}}", c)
        assertEquals("true", e.substitute("{{.score >= 5}}", c))
        assertEquals("false", e.substitute("{{.score > 10}}", c))
        // 简写比较用于 if
        assertEquals("高", e.substitute("{{if {{.score > 5}}}}高{{/if}}", c))
    }

    @Test
    fun shorthandAssignOperators() {
        val e = engine()
        val c = ctx(conversationId = Uuid.random())
        assertEquals("新人", e.substitute("{{.name ||= 新人}}", c))
        assertEquals("新人", e.substitute("{{.name ??= 保留}}", c))
        assertEquals("", e.substitute("{{.name = 新身份}}", c))
        assertEquals("新身份", e.substitute("{{.name ??= 不变}}", c))
    }

    @Test
    fun unicodeVariableNames() {
        val e = engine()
        val c = ctx(conversationId = Uuid.random())
        assertEquals("", e.substitute("{{.受伤 = 刀伤}}", c))
        assertEquals("刀伤", e.substitute("{{.受伤}}", c))
        assertEquals("刀伤", e.substitute("{{.受伤 || 无}}", c))
        assertEquals("无", e.substitute("{{.心情 || 无}}", c))
        assertEquals("1", e.substitute("{{.回合++}}", c))
        assertEquals("有伤", e.substitute("{{if {{.受伤}}}}有伤{{else}}无伤{{/if}}", c))
    }

    // ---------- 官方通用 scoped 语法 ----------

    @Test
    fun genericScopedSyntax() {
        val e = engine()
        assertEquals("dlroW olleH", e.substitute("{{reverse}}Hello World{{/reverse}}", ctx()))
        assertEquals("", e.substitute("{{setvar backstory}}小村出生的学者{{/setvar}}", ctx()))
        val c = ctx(conversationId = Uuid.random())
        assertEquals(
            "小村出生的学者",
            e.substitute("{{setvar backstory}}小村出生的学者{{/setvar}}{{getvar::backstory}}", c)
        )
    }

    @Test
    fun scopedContentDedent() {
        val e = engine()
        assertEquals(
            "# 标题\n内容",
            e.substitute("{{if true}}\n    # 标题\n    内容\n{{/if}}", ctx())
        )
    }

    // ---------- 转义与 falsy ----------

    @Test
    fun escapedMacrosAreLiteral() {
        val e = engine()
        // \{{ 转义后宏不展开，反斜杠消耗掉，输出字面 {{...}}
        assertEquals("{{notAMacro}}", e.substitute("\\{{notAMacro}}", ctx()))
        assertEquals("前 {{char}} 后", e.substitute("前 \\{{char}} 后", ctx()))
    }

    @Test
    fun noIsFalsy() {
        val e = engine()
        assertEquals("B", e.substitute("{{if::no::A{{else}}B}}", ctx()))
        assertEquals("B", e.substitute("{{if::No::A{{else}}B}}", ctx()))
    }

    // ---------- 作用域与工具宏 ----------

    @Test
    fun scopedTrim() {
        val e = engine()
        assertEquals("abc", e.substitute("{{trim}}  abc  {{/trim}}", ctx()))
    }

    @Test
    fun commentMacros() {
        val e = engine()
        assertEquals("", e.substitute("{{// 这是注释}}", ctx()))
        assertEquals("前后", e.substitute("前{{// 注释}}后", ctx()))
        assertEquals("", e.substitute("{{//}}abc{{///}}", ctx()))
    }

    @Test
    fun utilityMacros() {
        val e = engine()
        assertEquals(" ", e.substitute("{{space}}", ctx()))
        assertEquals("    ", e.substitute("{{space::4}}", ctx()))
        assertEquals("\n", e.substitute("{{newline}}", ctx()))
        assertEquals("", e.substitute("{{noop}}", ctx()))
        assertEquals("cba", e.substitute("{{reverse::abc}}", ctx()))
    }

    @Test
    fun rollMacro() {
        val e = engine()
        repeat(20) {
            val v = e.substitute("{{roll 1d6}}", ctx()).toInt()
            assertTrue(v in 1..6)
        }
        repeat(20) {
            val v = e.substitute("{{roll::2d6+3}}", ctx()).toInt()
            assertTrue(v in 5..15)
        }
    }

    @Test
    fun randomMacro() {
        val e = engine()
        val out = e.substitute("{{random::A::B::C}}", ctx())
        assertTrue(out in listOf("A", "B", "C"))
    }

    @Test
    fun `random and time with args are not shadowed by legacy macros`() {
        // 生产环境 legacy 表里也有 random/time，必须保证带参数的官方宏优先
        val legacy = mapOf(
            "random" to me.rerere.rikkahub.data.ai.transformers.PlaceholderInfo(
                displayName = {},
                resolver = { "LEGACY_RANDOM" },
            ),
            "time" to me.rerere.rikkahub.data.ai.transformers.PlaceholderInfo(
                displayName = {},
                resolver = { "LEGACY_TIME" },
            ),
        )
        val e = engine(legacy = legacy)
        val out = e.substitute("{{random::A::B::C}}", ctx())
        assertTrue("带参数 random 被旧宏遮蔽: $out", out in listOf("A", "B", "C"))
        assertTrue(
            "带参数 time 被旧宏遮蔽",
            e.substitute("{{time::UTC+8}}", ctx()).matches(Regex("\\d{2}:\\d{2}"))
        )
        assertEquals("LEGACY_TIME", e.substitute("{{time}}", ctx()))
        // 无参数 {{random}}：缓存友好模式（默认开）下按稳定种子取 1~100，同一内容两次求值一致
        val cacheFriendlyOut = e.substitute("{{random}}", ctx())
        assertTrue("缓存友好 random 应为 1~100: $cacheFriendlyOut", cacheFriendlyOut.toInt() in 1..100)
        assertEquals(cacheFriendlyOut, e.substitute("{{random}}", ctx()))
        // 关闭缓存友好开关后旧宏语义保留
        val legacyAssistant = Assistant(cacheFriendlyRandomMacros = false)
        assertEquals("LEGACY_RANDOM", e.substitute("{{random}}", ctx(assistant = legacyAssistant)))
    }

    @Test
    fun `inline if supports pipe pipe else separator`() {
        val e = engine()
        assertEquals("A", e.substitute("{{if::1::A||B}}", ctx()))
        assertEquals("B", e.substitute("{{if::0::A||B}}", ctx()))
        assertEquals("无", e.substitute("{{if::{{hasvar::x}}::有||无}}", ctx()))
        val c = ctx(conversationId = Uuid.random())
        e.substitute("{{.x = 1}}", c)
        assertEquals("有", e.substitute("{{if::{{hasvar::x}}::有||无}}", c))
        // 嵌套宏内部的 || 不应被当作分隔符
        assertEquals("默认值", e.substitute("{{if::1::{{.missing || 默认值}}}}", c))
    }

    @Test
    fun pickIsStable() {
        val e = engine()
        val c = ctx(conversationId = Uuid.random())
        val text = "{{pick::红::绿::蓝}}"
        assertEquals(e.substitute(text, c), e.substitute(text, c))
    }

    // ---------- 环境宏 ----------

    @Test
    fun greetingMacros() {
        val tav = TavernCharacterData(
            firstMessage = "你好，旅人。",
            alternateGreetings = listOf("备选开场一", "备选开场二"),
        )
        val e = engine()
        val c = ctx(assistant = Assistant(tavernData = tav))
        assertEquals("你好，旅人。", e.substitute("{{greeting}}", c))
        assertEquals("你好，旅人。", e.substitute("{{charFirstMessage::0}}", c))
        assertEquals("备选开场一", e.substitute("{{greeting::1}}", c))
        assertEquals("备选开场二", e.substitute("{{greeting::2}}", c))
        assertEquals("", e.substitute("{{greeting::9}}", c))
    }

    @Test
    fun stateMacros() {
        val e = engine()
        assertEquals("100", e.substitute("{{maxResponseTokens}}", ctx(assistant = Assistant(maxTokens = 100))))
        // maxContext/maxPrompt 已删除（本地无上下文 token 上限概念）
        assertEquals("{{maxContextTokens}}", e.substitute("{{maxContextTokens}}", ctx(assistant = Assistant(contextMessageLimit = 50))))
        assertEquals("0-1", e.substitute("{{allChatRange}}", ctx(messages = listOf(UIMessage.user("a"), UIMessage.assistant("b")))))
        assertEquals("swipe", e.substitute("{{lastGenerationType}}", ctx(generationType = GenerationType.SWIPE)))
        assertEquals("true", e.substitute("{{isMobile}}", ctx()))
    }

    @Test
    fun idleDurationUsesPreviousUserMessageWhenCurrentTurnEndsWithUser() {
        val resolver = DefaultPlaceholderProvider.placeholders.getValue("idleDuration").resolver
        val now = java.time.LocalDateTime.now()
        val previousUser = UIMessage.user("previous").copy(
            createdAt = kotlinx.datetime.LocalDateTime.parse(now.minusHours(5).toString()),
        )
        val currentUser = UIMessage.user("current").copy(
            createdAt = kotlinx.datetime.LocalDateTime.parse(now.toString()),
        )
        val c = ctx(messages = listOf(previousUser, UIMessage.assistant("reply"), currentUser))
        assertTrue(resolver(c).matches(Regex("[4-6] 小时前")))
    }

    @Test
    fun idleDurationKeepsLastUserWhenAssistantIsLast() {
        val resolver = DefaultPlaceholderProvider.placeholders.getValue("idleDuration").resolver
        val now = java.time.LocalDateTime.now()
        val previousUser = UIMessage.user("previous").copy(
            createdAt = kotlinx.datetime.LocalDateTime.parse(now.minusHours(2).toString()),
        )
        val latestUser = UIMessage.user("latest").copy(
            createdAt = kotlinx.datetime.LocalDateTime.parse(now.minusMinutes(45).toString()),
        )
        val c = ctx(messages = listOf(previousUser, latestUser, UIMessage.assistant("assistant")))

        assertTrue(resolver(c).matches(Regex("4[0-9] 分钟前")))
    }

    @Test
    fun idleDurationKeepsCurrentUserWhenRegenerating() {
        val resolver = DefaultPlaceholderProvider.placeholders.getValue("idleDuration").resolver
        val now = java.time.LocalDateTime.now()
        val previousUser = UIMessage.user("previous").copy(
            createdAt = kotlinx.datetime.LocalDateTime.parse(now.minusHours(2).toString()),
        )
        val currentUser = UIMessage.user("current").copy(
            createdAt = kotlinx.datetime.LocalDateTime.parse(now.minusMinutes(45).toString()),
        )
        val c = ctx(
            messages = listOf(previousUser, UIMessage.assistant("old reply"), currentUser),
            generationType = GenerationType.REGENERATE,
        )

        assertTrue(resolver(c).matches(Regex("4[0-9] 分钟前")))
    }

    @Test
    fun idleDurationFrozenReferenceDependsOnGenerationTypeForSameLastUser() {
        val resolver = DefaultPlaceholderProvider.placeholders.getValue("idleDuration").resolver
        val now = java.time.LocalDateTime.now()
        val previousUser = UIMessage.user("previous").copy(
            createdAt = kotlinx.datetime.LocalDateTime.parse(now.minusHours(5).toString()),
        )
        val currentUser = UIMessage.user("current").copy(
            createdAt = kotlinx.datetime.LocalDateTime.parse(now.toString()),
        )
        // 同一条消息列表、同一个末尾 user 消息，仅 generationType 不同
        val messages = listOf(previousUser, UIMessage.assistant("reply"), currentUser)

        val normalSnapshot = buildTurnMacroSnapshot(
            messages = messages,
            generationType = GenerationType.NORMAL,
            cacheFriendlyTimeMacros = false,
        )
        val normalResult = resolver(
            ctx(
                messages = messages,
                generationType = GenerationType.NORMAL,
                turnFrozen = normalSnapshot,
            )
        )
        assertTrue("NORMAL 应跳过末尾当前 user，取上一条: $normalResult", normalResult.matches(Regex("[4-6] 小时前")))

        val regenerateSnapshot = buildTurnMacroSnapshot(
            messages = messages,
            generationType = GenerationType.REGENERATE,
            cacheFriendlyTimeMacros = false,
        )
        val regenerateResult = resolver(
            ctx(
                messages = messages,
                generationType = GenerationType.REGENERATE,
                turnFrozen = regenerateSnapshot,
            )
        )
        assertEquals("刚刚", regenerateResult)
        assertNotEquals(normalSnapshot.frozenIdleReference, regenerateSnapshot.frozenIdleReference)
    }

    @Test
    fun idleDurationReturnsEmptyWhenThereIsNoPreviousUserTurn() {
        val resolver = DefaultPlaceholderProvider.placeholders.getValue("idleDuration").resolver
        val onlyUser = UIMessage.user("current")
        val c = ctx(messages = listOf(onlyUser))

        assertEquals("", resolver(c))
    }

    // ---------- idleDuration 在工具循环中按轮冻结 ----------

    @Test
    fun idleDurationReferenceStaysFrozenAcrossToolLoopSteps() {
        val resolver = DefaultPlaceholderProvider.placeholders.getValue("idleDuration").resolver
        val now = java.time.LocalDateTime.now()
        val previousUser = UIMessage.user("previous").copy(
            createdAt = kotlinx.datetime.LocalDateTime.parse(now.minusHours(5).toString()),
        )
        val currentUser = UIMessage.user("current").copy(
            createdAt = kotlinx.datetime.LocalDateTime.parse(now.toString()),
        )
        // 首步：普通发送，messages 末尾是本轮触发的 USER 消息 → 跳过它，参考上一条用户消息
        val firstStepMessages = listOf(previousUser, UIMessage.assistant("reply"), currentUser)
        val snapshot = buildTurnMacroSnapshot(
            messages = firstStepMessages,
            generationType = null,
            cacheFriendlyTimeMacros = false,
        )
        val firstStepResult = resolver(ctx(messages = firstStepMessages, turnFrozen = snapshot))
        assertTrue("首步应参考上一条用户消息: $firstStepResult", firstStepResult.matches(Regex("[4-6] 小时前")))

        // 工具循环后续步骤：末尾变成本轮生成的 assistant/tool 消息。
        // 若每步实时重新推断会取到 currentUser（刚创建）→ "刚刚"；冻结后必须与首步一致。
        val laterStepMessages = firstStepMessages + listOf(
            UIMessage.assistant("tool call"),
            UIMessage.assistant("tool result consumed"),
        )
        val laterStepResult = resolver(ctx(messages = laterStepMessages, turnFrozen = snapshot))
        assertTrue("后续步骤应复用首步参考消息: $laterStepResult", laterStepResult.matches(Regex("[4-6] 小时前")))
        assertNotEquals("刚刚", laterStepResult)
    }

    @Test
    fun idleDurationSingleUserStaysEmptyAcrossToolLoopSteps() {
        val resolver = DefaultPlaceholderProvider.placeholders.getValue("idleDuration").resolver
        val now = java.time.LocalDateTime.now()
        val currentUser = UIMessage.user("current").copy(
            createdAt = kotlinx.datetime.LocalDateTime.parse(now.minusMinutes(45).toString()),
        )
        // 首步只有当前用户消息：没有上一轮用户消息，参考为空
        val firstStepMessages = listOf(currentUser)
        val snapshot = buildTurnMacroSnapshot(
            messages = firstStepMessages,
            generationType = null,
            cacheFriendlyTimeMacros = false,
        )
        assertEquals("", resolver(ctx(messages = firstStepMessages, turnFrozen = snapshot)))

        // 后续步骤末尾变为 assistant：冻结的空参考仍保持为空，不能改取当前用户变成 "45 分钟前"
        val laterStepMessages = firstStepMessages + UIMessage.assistant("tool loop reply")
        assertEquals("", resolver(ctx(messages = laterStepMessages, turnFrozen = snapshot)))
    }

    @Test
    fun timeMacros() {
        val e = engine()
        assertEquals("3小时", e.substitute(
            "{{timeDiff::2023-01-01 12:00:00::2023-01-01 15:00:00}}",
            ctx()
        ))
        assertEquals("1天", e.substitute(
            "{{timeDiff::2023-01-01 12:00:00::2023-01-02 12:00:00}}",
            ctx()
        ))
        assertTrue(e.substitute("{{time}}", ctx()).matches(Regex("\\d{2}:\\d{2}")))
        assertTrue(e.substitute("{{time::UTC+2}}", ctx()).matches(Regex("\\d{2}:\\d{2}")))
    }

    @Test
    fun groupMacros() {
        val groupId = Uuid.random()
        val a1 = Assistant(name = "阿丽娜")
        val a2 = Assistant(name = "凯")
        val a3 = Assistant(name = "默者")
        val settings = Settings(
            assistants = listOf(a1, a2, a3),
            groupChats = listOf(
                GroupChat(
                    name = "小队",
                    memberIds = listOf(a1.id, a2.id, a3.id),
                    disabledMemberIds = listOf(a3.id),
                )
            )
        )
        val e = engine()
        val c = ctx(assistant = a1, settings = settings)
        // 未禁言成员（官方 groupNotMuted）
        assertEquals("阿丽娜, 凯", e.substitute("{{groupNotMuted}}", c))
        // 除自己外全部成员（官方 notChar）
        assertEquals("凯, 默者", e.substitute("{{notChar}}", c))
    }

    @Test
    fun nestedMacrosInArguments() {
        val e = engine()
        val c = ctx(conversationId = Uuid.random())
        assertEquals(
            "B是5",
            e.substitute(
                "{{setvar::n::5}}{{if::{{getvar::n}}>=3::{{if::{{getvar::n}}==5::B是5{{else}}A}}{{else}}小}}",
                c
            )
        )
    }

    @Test
    fun preserveWhitespaceFlag() {
        val e = engine()
        // # 标志：块形式不 trim/dedent 分支内容
        assertEquals("  a  ", e.substitute("{{if # true}}  a  {{/if}}", ctx()))
        assertEquals("a", e.substitute("{{if true}}  a  {{/if}}", ctx()))
        // 行内形式参数经 :: 分割时已 trim，# 无法恢复被分割去掉的空白
        assertEquals("a", e.substitute("{{if::true::  a  {{else}}x}}", ctx()))
    }
}
