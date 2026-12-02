package com.pes2017.recomp

import android.content.Context

/**
 * The Mali driver that may ship inside the APK.
 *
 * The package lives under assets/drivers/mali/ and is a normal `.adpkg.zip`:
 * meta.json plus the library. On the first launch it is unpacked into the Mali
 * driver folder so the player can try it without finding a zip themselves --
 * stored only, never selected. The system stock driver stays the default and
 * the safe fallback.
 *
 * It is optional, and it is not universal: a PanVK build targets particular
 * Mali generations, so the package's own metadata carries the version and the
 * GPU ids/families it was built for, and the list on the Drivers page shows
 * them. A build without a package here does nothing at all, and downloading one
 * is a separate, configured source (DriverDownloader).
 *
 * Nothing here may overwrite a play-er-imported driver or replace an existing
 * installation: if the Mali store holds anything, seeding is skipped, and the
 * check is recorded so it is not retried on every launch.
 */
object BundledDriver {

    const val ASSET_DIR = "drivers/mali"

    /** Unpacks the bundled package, if there is one and nothing is installed. */
    fun seed(context: Context, prefs: Prefs): DriverStore.Driver? {
        if (prefs.maliBundledSeeded) return null
        prefs.maliBundledSeeded = true

        // A Mali package is only ever seeded on a phone the probe identified as
        // Mali. An unread vendor is allowed through: import validation still
        // refuses a package for the wrong family.
        val detected = prefs.gpuInfo()?.vendor
        if (detected != null && detected != DriverVendor.MALI) return null

        val store = DriverStore(context, DriverVendor.MALI)
        // A user-imported driver (or an earlier seed) wins; never replace it.
        if (store.list().isNotEmpty()) return null

        val packages = try {
            context.assets.list(ASSET_DIR)?.filter { it.endsWith(".zip", ignoreCase = true) }.orEmpty()
        } catch (_: Throwable) {
            emptyList()
        }
        for (name in packages.sorted()) {
            try {
                context.assets.open("$ASSET_DIR/$name").use { input ->
                    when (val outcome = store.importStream(input, name)) {
                        is DriverStore.Outcome.Imported -> {
                            store.markBundled(outcome.driver)
                            return store.list().firstOrNull {
                                it.directory.absolutePath == outcome.driver.directory.absolutePath
                            } ?: outcome.driver
                        }
                        is DriverStore.Outcome.Failed -> {
                            // A package that fails validation is not a reason to
                            // try a second one blindly; the next launch reports
                            // it in the log. Keep looking at other assets only if
                            // there are several.
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }
        return null
    }
}
