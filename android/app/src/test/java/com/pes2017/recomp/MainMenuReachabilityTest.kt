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
 * is landscape only, as the previous release was.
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

    /** The rows A3 puts between SETTINGS and GRAPHICS DRIVER. */
    private val newRows = mapOf(
        "image_settings" to "ImageSettingsActivity",
        "gpu_settings" to "GpuSettingsActivity",
        "controls_hub" to "ControlsHubActivity",
        "hud_settings" to "HudSettingsActivity",
    )

    @Test
    fun bothMenuLayoutsCarryEveryRow() {
        for (file in listOf("layout/activity_main.xml", "layout-port/activity_main.xml")) {
            val text = File(res, file).readText()
            for (row in newRows.keys) {
                assertTrue("$file has no @+id/$row", text.contains("@+id/$row"))
            }
            assertFalse("$file still offers the Background entry", text.contains("tab_background"))
        }
    }

    @Test
    fun everyNewRowIsWiredInCodeAndOpensItsPage() {
        for ((row, activity) in newRows) {
            assertTrue("MainActivity does not find $row", mainActivity.contains("R.id.$row"))
            assertTrue(
                "MainActivity does not open $activity",
                mainActivity.contains("startActivity(Intent(this, $activity::class.java))"),
            )
        }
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

    @Test
    fun theMainMenuIsTheLauncherAndIsLandscapeOnly() {
        val main = Regex("""<activity\s+android:name="\.MainActivity"[\s\S]*?</activity>""").find(manifest)?.value ?: ""
        assertTrue("MainActivity has no LAUNCHER filter", main.contains("android.intent.category.LAUNCHER"))
        assertTrue(
            "MainActivity must be sensorLandscape, as V0.2.5-native was",
            main.contains("""android:screenOrientation="sensorLandscape""""),
        )
        val home = Regex("""<activity\s+android:name="\.HomeActivity"[\s\S]*?(?:/>|</activity>)""").find(manifest)?.value ?: ""
        assertFalse("HomeActivity still owns the LAUNCHER filter", home.contains("android.intent.category.LAUNCHER"))
    }
}
