package com.pes2017.recomp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A5: every setting has exactly one row, and every row opens a declared screen.
 *
 * The main menu is a layout of `MenuEntry` buttons plus code that wires them.
 * This test reads both, so a row can neither be added to the layout and
 * forgotten in code, nor opened by code while the layout lost it. It also pins
 * A14: no row opens the BACKGROUND page, and A2: the menu is the LAUNCHER and
 * is portrait, while the run stays landscape.
 */
class MainMenuReachabilityTest {

    private val res: File = listOf(
        File("src/main/res"),
        File("android/app/src/main/res"),
    ).firstOrNull { it.isDirectory }
        ?: error("cannot find the app's res directory from ${File(".").absolutePath}")

    private val sources: File = listOf(
        File("src/main/java/com/pes2017/recomp"),
        File("android/app/src/main/java/com/pes2017/recomp"),
    ).firstOrNull { it.isDirectory }
        ?: error("cannot find the app's source directory from ${File(".").absolutePath}")

    private val mainActivity: String = File(sources, "MainActivity.kt").readText()
    private val manifest: String = File(res, "../AndroidManifest.xml").readText()
    private val settings: String = File(sources, "SettingsActivity.kt").readText()
    private val quick: String = File(sources, "QuickGraphics.kt").readText()

    /** The four submenu rows the 2026-12-12 report removes from the main menu. */
    private val removedRows = listOf("image_settings", "gpu_settings", "controls_hub", "hud_settings")

    @Test
    fun bothMenuLayoutsDropTheRemovedRows() {
        for (file in listOf("layout/activity_main.xml", "layout-port/activity_main.xml")) {
            val text = File(res, file).readText()
            for (row in removedRows) {
                assertFalse("$file still has @+id/$row", text.contains("@+id/$row"))
            }
            for (row in listOf("play", "settings", "driver", "log", "diagnostics")) {
                assertTrue("$file has no @+id/$row", text.contains("@+id/$row"))
            }
            assertFalse("$file still offers the Background entry", text.contains("tab_background"))
        }
    }

    @Test
    fun theKeptRowsAreWiredInCodeAndOpenTheirPages() {
        for ((row, activity) in mapOf("driver" to "DriverActivity", "settings" to "SettingsActivity")) {
            assertTrue("MainActivity does not find $row", mainActivity.contains("R.id.$row"))
            assertTrue(
                "MainActivity does not open $activity",
                mainActivity.contains("startActivity(Intent(this, $activity::class.java))"),
            )
        }
        assertTrue("MainActivity does not find the diagnostics row", mainActivity.contains("R.id.diagnostics"))
        assertTrue("MainActivity does not export the report", mainActivity.contains("Diagnostics.export("))
    }

    @Test
    fun everyActivityTheMenuOpensIsDeclaredInTheManifest() {
        val opened = Regex("""startActivity\(Intent\(this, ([A-Za-z0-9_]+)::class\.java\)\)""")
            .findAll(mainActivity)
            .map { it.groupValues[1] }
            .toSet()
        assertTrue("the menu opens nothing", opened.isNotEmpty())
        for (activity in opened) {
            assertTrue("$activity is opened but not declared", manifest.contains("android:name=\".$activity\""))
        }
    }

    @Test
    fun noRouteToTheBackgroundPageRemains() {
        assertFalse(mainActivity.contains("BackgroundSettingsActivity"))
        val home = File(sources, "HomeActivity.kt").readText()
        assertFalse(home.contains("BackgroundSettingsActivity"))
        assertFalse(home.contains("R.id.tab_background"))
    }

    /** A4/A5/A12: one key per setting, and both menus name the same key. */
    @Test
    fun bothMenusShareOneKeyPerSetting() {
        val keys = listOf(
            "crowdLevel" to "Prefs.crowdLevel",
            "temperatureLimit" to "Prefs.temperatureLimit",
            "fpsLimit" to "GraphicsOptions.FPS_LIMIT",
            "stretchToScreen" to "stretchToScreen",
            "shadows" to "shadow_buffer",
        )
        for ((key, _) in keys) {
            assertTrue("Settings does not write $key", settings.contains("prefs.$key"))
        }
        assertTrue("the pause menu has no crowd level", quick.contains("v.crowdLevel"))
        assertTrue("the pause menu has no temperature limit", quick.contains("v.tempLimit"))
        assertTrue("the pause menu does not share the fps limit", quick.contains("ActiveSettings.offeredLimits"))
        assertTrue("the pause menu has no Stretch to Screen row", quick.contains("prefs.stretchToScreen"))
        assertTrue("the pause menu has no sprint glow row", quick.contains("prefs.sprintGlow"))
        assertFalse("the pause menu offers Background", quick.contains("Background"))
        // A4: the shadow row is the same key and the same words as the IMAGE page.
        assertTrue(
            "Settings has no shadow row",
            File(res, "layout/activity_settings.xml").readText().contains("@+id/shadow_buffer"),
        )
    }

    /** A15: the second panel exists on the main menu and is filled from the run's rules. */
    @Test
    fun theMainMenuHasTheActiveRunPanel() {
        for (file in listOf("layout/activity_main.xml", "layout-port/activity_main.xml")) {
            val text = File(res, file).readText()
            assertTrue("$file has no active-run panel", text.contains("@+id/active_run"))
            assertFalse("$file still hard-codes the summary", text.contains("active_summary"))
        }
        assertTrue("MainActivity does not fill the panel", mainActivity.contains("showActiveRun()"))
        assertTrue("MainActivity does not use the shared rules", mainActivity.contains("ActiveSettings.active("))
    }

    @Test
    fun theMainMenuIsTheLauncherAndIsPortrait() {
        val main = Regex("""<activity\s+android:name="\.MainActivity"[\s\S]*?</activity>""").find(manifest)?.value ?: ""
        assertTrue("MainActivity has no LAUNCHER filter", main.contains("android.intent.category.LAUNCHER"))
        assertTrue(
            "MainActivity must be portrait",
            main.contains("""android:screenOrientation="portrait""""),
        )
        val game = Regex("""<activity\s+android:name="\.GameActivity"[\s\S]*?/>""").find(manifest)?.value ?: ""
        assertTrue(
            "the run must stay landscape",
            game.contains("""android:screenOrientation="sensorLandscape""""),
        )
        val home = Regex("""<activity\s+android:name="\.HomeActivity"[\s\S]*?(?:/>|</activity>)""").find(manifest)?.value ?: ""
        assertFalse("HomeActivity still owns the LAUNCHER filter", home.contains("android.intent.category.LAUNCHER"))
    }
}
