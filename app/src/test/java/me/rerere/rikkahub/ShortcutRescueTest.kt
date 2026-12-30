package me.rerere.rikkahub

import androidx.navigation3.runtime.NavKey
import me.rerere.rikkahub.ui.context.Navigator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class ShortcutRescueTest {
    private val app = listOf(File("."), File("app")).first { it.resolve("src/main/res/xml/shortcuts.xml").isFile }
    private val sources = app.resolve("src/main/java/me/rerere/rikkahub")

    @Test
    fun onlyDataRescueBypassesCrashRedirect() {
        assertFalse(shouldEnterSafeMode(true, ACTION_DATA_RESCUE))
        val actions = listOf(null, "android.intent.action.MAIN", "android.intent.action.VIEW", ACTION_MINI_APP, "${ACTION_DATA_RESCUE}_OTHER")
        for (action in actions) {
            assertTrue(shouldEnterSafeMode(true, action))
            assertFalse(shouldEnterSafeMode(false, action))
        }
    }

    @Test
    fun shortcutsUseExplicitComponentsInTheInstalledVariant() {
        val route = "me.rerere.rikkahub.RouteActivity"
        val expected = mapOf(
            "camera" to ("android.intent.action.VIEW" to "me.rerere.rikkahub.ui.activity.ShortcutHandlerActivity"),
            "translator" to ("me.rerere.rikkahub.action.TRANSLATE" to route),
            "media_creation" to ("me.rerere.rikkahub.action.MEDIA_CREATION" to route),
            "data_rescue" to (ACTION_DATA_RESCUE to route),
        )
        val packageName = "me.rerere.rikkahub.huadeng"
        for ((sourceSet, target) in mapOf("main" to packageName, "debug" to "$packageName.debug")) {
            val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(app.resolve("src/$sourceSet/res/xml/shortcuts.xml"))
            val shortcuts = xml.getElementsByTagName("shortcut")
            assertEquals(expected.size, shortcuts.length)
            val actual = (0 until shortcuts.length).associate { index ->
                val shortcut = shortcuts.item(index) as Element
                val intent = shortcut.getElementsByTagName("intent").item(0) as Element
                assertEquals(target, intent.getAttribute("android:targetPackage"))
                shortcut.getAttribute("android:shortcutId") to
                    (intent.getAttribute("android:action") to intent.getAttribute("android:targetClass"))
            }
            assertEquals(expected, actual)
        }
        val build = app.resolve("build.gradle.kts").readText()
        assertTrue(build.contains("applicationId = \"$packageName\""))
        assertFalse(build.contains("shortcut_target_package"))
    }

    @Test
    fun safeModeOpensTheRescueRoute() {
        val safeMode = sources.resolve("ui/activity/SafeModeActivity.kt").readText()
        assertTrue(safeMode.contains(".setAction(ACTION_DATA_RESCUE)"))
        val route = sources.resolve("RouteActivity.kt").readText()
        assertTrue(route.contains("shouldEnterSafeMode(CrashHandler.hasCrashed(this), intent.action)"))
        assertTrue(route.contains("rescueLaunch = intent.action == ACTION_DATA_RESCUE"))
        val beforeWait = route.substringAfter("fun AppRoutes()").substringBefore("settingsFlowRaw.first()")
        val rescue = beforeWait.substringAfter("if (rescueLaunch) {").substringBefore("val tts =")
        assertTrue(rescue.contains("val startScreen = Screen.DataRescue"))
        assertTrue(rescue.contains("rememberNavBackStack(startScreen)"))
        assertTrue(rescue.substringBefore("NavDisplay(").contains(".background(MaterialTheme.colorScheme.background)"))
        assertTrue(rescue.contains("onRootBack = { finish() }"))
        assertTrue(rescue.contains("onBack = { finish() }"))
        assertTrue(rescue.contains("return"))
        assertFalse(rescue.contains("Screen.Chat"))
    }

    @Test
    fun oversizedFieldClearRequiresConfirmationEvenWhenAssistantEditingIsBlocked() {
        val source = sources.resolve("ui/activity/SafeModeActivity.kt").readText()
        val button = source.substringAfter("pendingClearKey = key").substringBefore("Text(l10n(")
        assertTrue(button.contains("enabled = !settings.init && !writing"))
        assertFalse(button.contains("canEditAssistants"))
        val confirm = source.substringAfter("pendingClearKey?.let").substringAfter("confirmButton =").substringBefore("dismissButton =")
        assertTrue(confirm.contains("settingsStore.resetStoredField(key)"))
    }

    @Test
    fun rescueRootBackExitsWithoutPoppingTheLastEntry() {
        val stack = mutableListOf<NavKey>(Screen.DataRescue)
        var exits = 0
        val navigator = Navigator(stack) { exits++ }
        navigator.navigate(Screen.Backup)
        navigator.popBackStack()
        assertEquals(0, exits)
        navigator.popBackStack()
        assertEquals(1, exits)
        assertEquals(listOf(Screen.DataRescue), stack)
    }

    @Test
    fun rescueDoesNotOfferPlaceholderSettingsForDeletionOrExport() {
        val rescue = sources.resolve("ui/pages/rescue")
        val page = rescue.resolve("DataRescuePage.kt").readText()
        assertTrue(page.substringBefore("settings.assistants.forEach").contains("if (!settings.init)"))
        val delete = rescue.resolve("RescueVM.kt").readText().substringAfter("fun deleteAssistant(")
        assertTrue(delete.substringBefore("filesManager.deleteChatFiles").contains("current.init"))
        val backup = rescue.resolve("RescueBackupSection.kt").readText()
        assertTrue(backup.substringBefore("createDocumentLauncher.launch").contains("if (!settings.init)"))
        assertTrue(backup.contains("vm.restoreFromLocalFile(tempFile)"))
    }
}
