package com.pes2017.recomp

import java.io.File

/**
 * What the launcher does with the saved graphics-driver choice before a run.
 *
 * Three states used to be three branches of `MainActivity.applyDriverChoice()`,
 * with the family check first so the other family's package can never be the
 * active driver, even when a preference came from an older build or a restored
 * backup. Extracted unchanged (P1-T01) so the rules can be tested without a
 * device or a native library.
 */
enum class DriverDecision {
    /** Point the engine at this package. */
    APPLY,

    /** The stored package belongs to the other GPU family: forget it. */
    CLEAR_FOREIGN,

    /** The package was deleted from underneath the setting: forget it. */
    CLEAR_MISSING,

    /** No package stored (or no vendor to judge by and nothing to apply). */
    NOTHING,
}

object DriverApplier {

    /**
     * [libraryExists] is whether the stored library is still on disk; the caller
     * asks the filesystem, so this stays a pure decision.
     */
    fun decide(
        directory: String,
        library: String,
        expectedVendor: DriverVendor?,
        storedVendor: DriverVendor?,
        libraryExists: Boolean,
    ): DriverDecision {
        if (directory.isEmpty()) return DriverDecision.NOTHING
        if (expectedVendor != null && storedVendor != null && storedVendor != expectedVendor) {
            return DriverDecision.CLEAR_FOREIGN
        }
        return if (library.isNotEmpty() && libraryExists) DriverDecision.APPLY
        else DriverDecision.CLEAR_MISSING
    }

    /** What the status line calls the active driver: the system one, or the package. */
    fun label(directory: String, system: String): String =
        if (directory.isEmpty()) system else File(directory).name
}
