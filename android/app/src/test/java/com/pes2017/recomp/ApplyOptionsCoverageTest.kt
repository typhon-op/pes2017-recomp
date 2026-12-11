package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P2-T03 — the shell never invents state.
 *
 * A setting that the app stores but never hands to the runtime is a switch that
 * does nothing: it reads as on, the match ignores it, and nothing fails. The
 * mirror image is just as bad — a `PES17_*` name sent from Kotlin that the
 * engine does not read is a typo that costs a setting silently.
 *
 * Both directions are checked here against the source, so a new control on a
 * shell page is a failing test until its transport exists:
 *
 *   1. every preference the IMAGE page writes is either in [transports] or
 *      carried by the app itself (the SurfaceView's sizing, not the engine);
 *   2. every preference in [transports] is declared by `Prefs`;
 *   3. every `PES17_*` name the app sends is read by the runtime;
 *   4. the shared-file rule from the plan: `applyOptions()` is where they are
 *      all set, not scattered through the activity.
 */
class ApplyOptionsCoverageTest {

    /**
     * Preference property -> the runtime switch that carries it. `null` means the
     * app itself consumes the value (the SurfaceView's buffer scale and the
     * stretch it is drawn with), so no `PES17_*` exists for it on purpose.
     */
    private val transports: Map<String, String?> = mapOf(
        "renderScale" to "PES17_SCALE",
        "sceneScalePercent" to "PES17_SCENE_SCALE",
        "ballScalePercent" to "PES17_BALL_SCALE",
        "widescreen" to "PES17_ASPECT",
        "stretchToScreen" to null,
        "resolutionScale" to null,
        "fsr" to "PES17_UPSCALER",
        "fsrSharpness" to "PES17_FSR_SHARPNESS",
        "heatScale" to "PES17_HEAT_SCALE",
        "loadScale" to "PES17_LOAD_SCALE",
        "coolerBias" to "PES17_COOLER_BIAS",
        "temperatureLimit" to "PES17_TEMP_LIMIT",
        "fpsLimit" to "PES17_FPS_LIMIT",
        "frameGeneration" to "PES17_FRAMEGEN",
        "shadows" to "PES17_NO_SHADOW",
        "lowMemory" to "PES17_NO_SHADOW",
        "crowdLevel" to "PES17_CROWD_LEVEL",
        "multisampling" to "PES17_NO_MSAA",
        "maxAniso" to "PES17_MAX_ANISO",
        "maliCompat" to "PES17_MALI_COMPAT",
        "audioEnabled" to "PES17_NO_AUDIO",
        "textureBudgetMB" to "PES17_TEXTURE_BUDGET_MB",
        "blackGuard" to "PES17_BLACK_GUARD",
        "perfHint" to "PES17_HINT",
        "framePacing" to "PES17_PACING",
        "cpuPinning" to "PES17_PINNING",
        "prewarmAllShaders" to "PES17_SHADER_PREWARM_ALL",
        "arenaMB" to "PES17_ARENA_MB",
    )

    private val appDir: File = listOf(
        File("src/main"),
        File("android/app/src/main"),
    ).firstOrNull { it.isDirectory }
        ?: error("cannot find the app's src/main from ${File(".").absolutePath}")

    private val repo: File = generateSequence(appDir.absoluteFile) { it.parentFile }
        .firstOrNull { File(it, "runtime/android/jni.cpp").isFile }
        ?: error("cannot find the repository root above ${appDir.absolutePath}")

    private val prefsKt = File(appDir, "java/com/pes2017/recomp/Prefs.kt")
    private val gameKt = File(appDir, "java/com/pes2017/recomp/GameActivity.kt")
    private val imageKt = File(appDir, "java/com/pes2017/recomp/ImageSettingsActivity.kt")

    /**
     * Set by the driver path rather than by `applyOptions()`, on purpose: this pair
     * tells the runtime which vendor and device the imported driver has to report
     * before it may be used (`GameActivity.applyDriverChoice`, presenter.cpp's
     * VerifyCustomDriver). It is a choice about the driver, not a picture option.
     */
    // The driver selection and its facts are set by applyDriver(), not applyOptions():
    // the package is chosen at run start, and the record carries its name (E8).
    private val driverSwitches = setOf(
        "PES17_DRIVER_EXPECT_VENDOR",
        "PES17_DRIVER_EXPECT_DEVICE",
        "PES17_DRIVER_PACKAGE",
        "PES17_DRIVER_STATUS",
        "PES17_DRIVER_LAUNCH",
        "PES17_DRIVER_ACTIVATION",
    )

    private val prefsWrite = Regex("""prefs\.([a-zA-Z]+)\s*=""")
    private val prefDeclared = Regex("""\b(?:var|val)\s+([a-zA-Z]+)\s*:""")
    private val switchSent = Regex("""nativeSetOption\(\s*"(PES17_[A-Z0-9_]+)"""")
    private val switchLiteral = Regex(""""PES17_[A-Z0-9_]+"""")

    private fun text(file: File): String {
        assertTrue("${file.path} is missing", file.isFile)
        return file.readText()
    }

    /** Every `PES17_*` name the app hands to the runtime, wherever it does it. */
    private fun sentSwitches(): Set<String> =
        File(appDir, "java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { switchSent.findAll(it.readText()).map { m -> m.groupValues[1] } }
            .toSet()

    @Test
    fun theImagePageWritesNothingWithoutATransport() {
        val written = prefsWrite.findAll(text(imageKt)).map { it.groupValues[1] }.toSortedSet()
        assertTrue("the IMAGE page writes no preference at all: the scan is broken", written.isNotEmpty())
        val orphans = written.filterNot(transports::containsKey)
        assertTrue("IMAGE controls with no entry in the transport table: $orphans", orphans.isEmpty())
    }

    @Test
    fun everyTransportPrefIsOnePrefsDeclares() {
        val declared = prefDeclared.findAll(text(prefsKt)).map { it.groupValues[1] }.toSet()
        val unknown = transports.keys.filterNot(declared::contains).sorted()
        assertTrue("transport table names preferences Prefs.kt does not declare: $unknown", unknown.isEmpty())
    }

    @Test
    fun everyPreferenceWithAswitchSendsIt() {
        val sent = sentSwitches()
        val absent = transports.filterValues { it != null }
            .filterValues { it !in sent }
            .map { "${it.key} -> ${it.value}" }
            .toList()
        assertTrue("preferences with no PES17_* transport in applyOptions: $absent", absent.isEmpty())
    }

    @Test
    fun everySwitchTheAppSendsIsReadByTheRuntime() {
        val sent = sentSwitches()
        assertTrue("the app sends no PES17_* switch: the scan is broken", sent.isNotEmpty())
        val runtime = File(repo, "runtime").walkTopDown()
            .filter { it.isFile && (it.extension == "cpp" || it.extension == "h") }
            .joinToString("\n") { it.readText() }
        val unread = sent.filterNot { name -> switchLiteral.findAll(runtime).any { it.value == "\"$name\"" } }.sorted()
        assertTrue("the app sends switches the runtime never reads: $unread", unread.isEmpty())
    }

    @Test
    fun applyOptionsCarriesEverySwitchTheShellShows() {
        // The plan's shared-file rule: the settings' transports live in one
        // function, so P3-T03 and P8-T02 edit one place rather than several.
        val game = text(gameKt)
        val start = game.indexOf("private fun applyOptions()")
        assertTrue("GameActivity.applyOptions() is gone", start >= 0)
        val body = game.substring(start)
        val end = body.indexOf("\n    private fun ", 10)
        val function = if (end > 0) body.substring(0, end) else body
        val inFunction = switchSent.findAll(function).map { it.groupValues[1] }.toSet()
        val sent = sentSwitches()
        val outside = (sent - inFunction - driverSwitches).sorted()
        assertTrue("PES17_* set somewhere other than applyOptions(): $outside", outside.isEmpty())
        // And the image page's own switches are all in it.
        val needed = transports.values.filterNotNull().toSet()
        assertEquals(
            "applyOptions() misses: ${(needed - inFunction).sorted()}",
            emptySet<String>(),
            needed - inFunction,
        )
    }
}
