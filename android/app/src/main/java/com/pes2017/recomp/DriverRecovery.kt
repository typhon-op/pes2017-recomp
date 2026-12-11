package com.pes2017.recomp

/**
 * Crash recovery for a custom-driver launch (T-DRV6).
 *
 * A launch marker is written before a custom driver is handed to the engine. It
 * is removed only by the native runtime after the first frame it actually
 * presented (runtime/android/driver.cpp ConfirmGoodFrame, called from
 * presenter.cpp after a successful VK_SUCCESS/VK_SUBOPTIMAL present of a real
 * frame). A dlopen or vkCreateInstance is not enough: the marker survives them.
 *
 * If the next launch still sees the marker for the selected package, the
 * previous attempt did not reach a rendered frame. The engine is then started on
 * the system driver and the Drivers page offers recovery; the imported package
 * is never deleted. A failure count in the marker stops a crash loop: after
 * [MAX_FAILURES] detections the selection is reset to the system driver and the
 * marker is removed, and only an explicit new selection can try the package
 * again.
 *
 * Pure: the caller reads and writes the file, so the rules are host-tested.
 */
data class DriverLaunchMarker(
    val directory: String,
    val library: String,
    val packageName: String,
    val failures: Int,
)

object DriverRecovery {

    /** The marker in the app's own files folder. */
    const val FILE = "driver_launch.txt"

    /** Detections after which the selection goes back to the system driver. */
    const val MAX_FAILURES = 3

    fun format(marker: DriverLaunchMarker): String = buildString {
        append("directory=").append(marker.directory).append('\n')
        append("library=").append(marker.library).append('\n')
        append("package=").append(marker.packageName).append('\n')
        append("failures=").append(marker.failures).append('\n')
    }

    fun parse(text: String?): DriverLaunchMarker? {
        if (text.isNullOrEmpty()) return null
        val values = HashMap<String, String>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val at = line.indexOf('=')
            if (at <= 0) continue
            values[line.substring(0, at).trim()] = line.substring(at + 1).trim()
        }
        val directory = values["directory"] ?: return null
        val library = values["library"] ?: return null
        if (directory.isEmpty() || library.isEmpty()) return null
        val failures = values["failures"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        return DriverLaunchMarker(directory, library, values["package"] ?: "", failures)
    }

    /** The marker when it names the same package that is selected now. */
    fun pending(marker: DriverLaunchMarker?, directory: String, library: String): DriverLaunchMarker? {
        if (marker == null || directory.isEmpty() || library.isEmpty()) return null
        if (marker.directory != directory || marker.library != library) return null
        return marker
    }

    /** True when this launch must not load the package again. */
    fun holdsBack(marker: DriverLaunchMarker?, directory: String, library: String): Boolean =
        pending(marker, directory, library) != null

    /** True when the failure count has reached the limit. */
    fun resetsToSystem(marker: DriverLaunchMarker?, directory: String, library: String): Boolean {
        val seen = pending(marker, directory, library) ?: return false
        return seen.failures + 1 >= MAX_FAILURES
    }

    /** The marker to write for this attempt: previous failures plus one, or zero. */
    fun attempt(
        previous: DriverLaunchMarker?,
        directory: String,
        library: String,
        packageName: String,
    ): DriverLaunchMarker {
        val seen = pending(previous, directory, library)
        return DriverLaunchMarker(
            directory = directory,
            library = library,
            packageName = packageName,
            failures = (seen?.failures ?: 0) + 1,
        )
    }
}
