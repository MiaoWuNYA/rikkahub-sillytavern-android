package me.rerere.rikkahub.ui

import me.rerere.rikkahub.ui.components.richtext.PanelBridge
import me.rerere.rikkahub.ui.components.richtext.PanelMountState
import me.rerere.rikkahub.ui.components.richtext.PanelUpdateAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 面板更新决策与 48ms 合并：判据必须与参考实现逐条一致。 */
class PanelMountStateTest {

    @Test
    fun `first mount always reloads the panel document`() {
        val st = PanelMountState()
        assertEquals(PanelUpdateAction.RELOAD_DOCUMENT, st.decideUpdateAction("<div>a</div>"))
        assertEquals(1, st.reloadCount)
        assertEquals("<div>a</div>", st.mountedHtml)
    }

    @Test
    fun `identical content is a no-op`() {
        val st = PanelMountState()
        st.decideUpdateAction("<div>a</div>")
        assertEquals(PanelUpdateAction.NO_OP, st.decideUpdateAction("<div>a</div>"))
        assertEquals(1, st.reloadCount)
    }

    @Test
    fun `any script on either side forces a full reload`() {
        val st = PanelMountState()
        assertEquals(PanelUpdateAction.RELOAD_DOCUMENT, st.decideUpdateAction("<div>a<script>1</script></div>"))
        assertEquals(PanelUpdateAction.RELOAD_DOCUMENT, st.decideUpdateAction("<div>b</div>"))
        assertEquals(2, st.reloadCount)

        val fresh = PanelMountState()
        assertEquals(PanelUpdateAction.RELOAD_DOCUMENT, fresh.decideUpdateAction("<div>a</div>"))
        assertEquals(
            PanelUpdateAction.RELOAD_DOCUMENT,
            fresh.decideUpdateAction("<div>b<script src=\"x.js\"></script></div>"),
        )
        assertEquals(0, fresh.inPlaceRemountCount)
    }

    @Test
    fun `scriptless content remounts in place`() {
        val st = PanelMountState()
        st.decideUpdateAction("<div>a</div>")
        assertEquals(PanelUpdateAction.REMOUNT_IN_PLACE, st.decideUpdateAction("<div>b</div>"))
        assertEquals(1, st.inPlaceRemountCount)
        assertEquals(1, st.reloadCount)
        assertEquals("<div>b</div>", st.mountedHtml)
    }

    @Test
    fun `reload generation bump rebuilds the page`() {
        val st = PanelMountState()
        st.decideUpdateAction("<div>a</div>", reloadGen = 7)
        assertEquals(PanelUpdateAction.NO_OP, st.decideUpdateAction("<div>a</div>", reloadGen = 7))
        assertEquals(PanelUpdateAction.RELOAD_DOCUMENT, st.decideUpdateAction("<div>a</div>", reloadGen = 8))
        assertEquals(2, st.reloadCount)
    }

    @Test
    fun `streaming updates inside the 48ms window are coalesced`() {
        val st = PanelMountState()
        var now = 1_000L
        st.clockMsProvider = { now }
        st.simulateMountForTest("<div>a</div>")

        st.submit("<div>b</div>", "#000000", "panel#1")
        assertFalse(st.hasPendingCoalescedRemount)

        now = 1_020L
        st.submit("<div>c</div>", "#000000", "panel#1")
        assertTrue("48ms 内的连续更新必须合并成一次重挂", st.hasPendingCoalescedRemount)

        now = 1_200L
        st.submit("<div>d</div>", "#000000", "panel#1")
        assertFalse("窗口过期后必须立刻挂载", st.hasPendingCoalescedRemount)
    }

    @Test
    fun `identical submit while mounted short-circuits`() {
        val st = PanelMountState()
        var now = 1_000L
        st.clockMsProvider = { now }
        st.simulateMountForTest("<div>a</div>")

        st.submit("<div>a</div>", "#000000", "panel#1")
        now = 1_010L
        st.submit("<div>a</div>", "#000000", "panel#1")

        assertFalse("内容与前景色都没变时不得排重挂", st.hasPendingCoalescedRemount)
        assertEquals("<div>a</div>", st.currentPendingHtml())
        assertEquals("panel#1", st.currentPendingKey())
    }

    @Test
    fun `release disposes the state machine`() {
        val st = PanelMountState()
        var now = 1_000L
        st.clockMsProvider = { now }
        st.simulateMountForTest("<div>a</div>")
        st.release()
        assertTrue(st.isDisposed)
        now = 1_010L
        st.submit("<div>b</div>", "#000000", "panel#1")
        assertFalse("释放后不得再排任何挂载", st.hasPendingCoalescedRemount)
        assertEquals("", st.currentPendingHtml())
    }

    @Test
    fun `constants and script matcher match the reference implementation`() {
        assertEquals(3, PanelMountState.MAX_PAGE_LOAD_RETRIES)
        assertEquals(48L, PanelMountState.STREAMING_REMOUNT_COALESCE_MS)
        assertTrue(PanelMountState.SCRIPT_TAG_RE.containsMatchIn("<SCRIPT src=x>"))
        assertFalse(PanelMountState.SCRIPT_TAG_RE.containsMatchIn("<div>a</div>"))
    }

    @Test
    fun `panel bridge routes height updates to rebound callback only`() {
        val st = PanelMountState()
        val bridge = PanelBridge(st) { it.run() }
        val owner1 = Any()
        val owner2 = Any()
        val oldHeights = mutableListOf<Int>()
        val newHeights = mutableListOf<Int>()

        st.simulateMountForTest("<div>v1</div>")
        st.bindCallbacks(owner = owner1, onHeight = { oldHeights += it })
        bridge.panelResize(1120)
        assertEquals(listOf(1120), oldHeights)
        assertEquals(1120, st.lastReportedHeightDp)

        st.unbindCallbacks(owner1)
        st.bindCallbacks(owner = owner2, onHeight = { newHeights += it })
        bridge.panelResize(1280)

        assertEquals("旧组合回调解绑后不得再收到高度上报", listOf(1120), oldHeights)
        assertEquals("复用容器重绑后新组合必须收到高度上报", listOf(1280), newHeights)
        assertEquals(1280, st.lastReportedHeightDp)
    }

    @Test
    fun `reusing mounted container replays cached height when new composition starts at zero`() {
        val st = PanelMountState()
        val bridge = PanelBridge(st) { it.run() }
        val owner1 = Any()
        val owner2 = Any()
        var newCompositionHeightDp = 0

        st.simulateMountForTest("<div>v1</div>")
        st.bindCallbacks(owner = owner1, onHeight = {})
        bridge.panelResize(1120)
        st.unbindCallbacks(owner1)

        // 模拟 contentHash 变更导致新组合初始 heightDp == 0 且 JS 侧高度未变不重发 panelResize
        st.bindCallbacks(owner = owner2, onHeight = { newCompositionHeightDp = it })
        assertTrue(st.replayLastReportedHeight())
        assertEquals(1120, newCompositionHeightDp)
    }

    @Test
    fun `height reported while parked is preserved and replayed upon rebind`() {
        val st = PanelMountState()
        val bridge = PanelBridge(st) { it.run() }
        val owner1 = Any()
        val owner2 = Any()
        val oldHeights = mutableListOf<Int>()
        val newHeights = mutableListOf<Int>()

        st.simulateMountForTest("<div>v1</div>")
        st.bindCallbacks(owner = owner1, onHeight = { oldHeights += it })
        st.unbindCallbacks(owner1)

        // 容器暂存期间 JS 上报高度：不得打进已离开的旧回调，但要记下高度供新组合回填
        bridge.panelResize(960)
        assertTrue(oldHeights.isEmpty())
        assertEquals(960, st.lastReportedHeightDp)

        st.bindCallbacks(owner = owner2, onHeight = { newHeights += it })
        assertTrue(st.replayLastReportedHeight())
        assertEquals(listOf(960), newHeights)
    }

    @Test
    fun `stale owner unbind does not clear active owner and release stops all callbacks`() {
        val st = PanelMountState()
        val bridge = PanelBridge(st) { it.run() }
        val owner1 = Any()
        val owner2 = Any()
        var oldHeightCount = 0
        var newHeightCount = 0
        var oldCrashCount = 0
        var newCrashCount = 0

        st.simulateMountForTest("<div>v1</div>")
        st.bindCallbacks(
            owner = owner1,
            onHeight = { oldHeightCount += 1 },
            onCrash = { oldCrashCount += 1 },
        )
        st.bindCallbacks(
            owner = owner2,
            onHeight = { newHeightCount += 1 },
            onCrash = { newCrashCount += 1 },
        )

        // 旧 owner 晚到解绑不得误清当前活跃 owner 的回调
        st.unbindCallbacks(owner1)
        bridge.panelResize(800)
        st.dispatchCrash()
        assertEquals(0, oldHeightCount)
        assertEquals(0, oldCrashCount)
        assertEquals(1, newHeightCount)
        assertEquals(1, newCrashCount)

        // 活跃 owner 解绑后不再触发任何回调
        st.unbindCallbacks(owner2)
        bridge.panelResize(820)
        st.dispatchCrash()
        assertEquals(1, newHeightCount)
        assertEquals(1, newCrashCount)

        // 释放后清空高度记录且不再回填或触发回调
        st.bindCallbacks(owner = owner2, onHeight = { newHeightCount += 1 }, onCrash = { newCrashCount += 1 })
        st.release()
        assertEquals(0, st.lastReportedHeightDp)
        assertFalse(st.replayLastReportedHeight())
        bridge.panelResize(900)
        st.dispatchCrash()
        assertEquals(1, newHeightCount)
        assertEquals(1, newCrashCount)
    }

    @Test
    fun `renderer gone clears reported height so stale measurement is not replayed`() {
        val st = PanelMountState()
        val bridge = PanelBridge(st) { it.run() }
        val owner = Any()
        var crashCount = 0
        var replayedHeight = 0

        st.simulateMountForTest("<div>v1</div>")
        st.bindCallbacks(
            owner = owner,
            onHeight = { replayedHeight = it },
            onCrash = { crashCount += 1 },
        )
        bridge.panelResize(1120)
        assertEquals(1120, replayedHeight)

        st.onRendererGone()
        assertEquals(0, st.lastReportedHeightDp)
        replayedHeight = 0
        assertFalse(st.replayLastReportedHeight())
        assertEquals(0, replayedHeight)

        // 渲染进程异常退出时活跃组合的崩溃回调仍可触发
        st.dispatchCrash()
        assertEquals(1, crashCount)
    }
}
