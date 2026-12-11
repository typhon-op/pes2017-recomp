package com.pes2017.recomp

/**
 * Which GPU families may activate an imported driver (P4-T01, P4-T02).
 *
 * Recognition is not support. A package can be imported, stored and listed on
 * every family, but only Adreno has a loading path this project has verified:
 * libadrenotools plus the existing Turnip workflow. Mali packages are imported
 * and statically checked, then held back until a specific GPU/device profile has
 * been verified. PowerVR and Xclipse are recognised only and never load a
 * package.
 *
 * The same rule is enforced in native code before any loader call
 * (runtime/android/driver.cpp): the app passes the family key, and the runtime
 * refuses a custom driver for anything but Adreno. A UI restriction alone would
 * not be enough.
 */
enum class ActivationReason {
    /** Adreno keeps the validated adrenotools path. */
    ADRENO_VALIDATED,

    /** Mali has no verified device profile yet. The system driver stays active. */
    MALI_NO_PROFILE,

    /** PowerVR is recognised only. */
    POWERVR_RECOGNITION_ONLY,

    /** Xclipse is recognised only. */
    XCLIPSE_RECOGNITION_ONLY,

    /** The probe did not answer, so no family can claim activation. */
    UNKNOWN_FAMILY,
}

object DriverActivation {

    /** Whether a package for [family] may become the active Vulkan driver. */
    fun permits(family: DriverVendor?): Boolean = family == DriverVendor.ADRENO

    fun reason(family: DriverVendor?): ActivationReason = when (family) {
        DriverVendor.ADRENO -> ActivationReason.ADRENO_VALIDATED
        DriverVendor.MALI -> ActivationReason.MALI_NO_PROFILE
        DriverVendor.POWERVR -> ActivationReason.POWERVR_RECOGNITION_ONLY
        DriverVendor.XCLIPSE -> ActivationReason.XCLIPSE_RECOGNITION_ONLY
        null -> ActivationReason.UNKNOWN_FAMILY
    }

    /** A short sentence for the page and the refusal toast. */
    fun reasonText(family: DriverVendor?): String = when (reason(family)) {
        ActivationReason.ADRENO_VALIDATED ->
            "This GPU family keeps the validated Adreno driver path."
        ActivationReason.MALI_NO_PROFILE ->
            "Mali packages can be imported and checked, but activation stays off until a " +
                "Mali GPU/device profile has been verified. The system driver stays active."
        ActivationReason.POWERVR_RECOGNITION_ONLY ->
            "PowerVR is recognised only. Custom-driver activation is not supported."
        ActivationReason.XCLIPSE_RECOGNITION_ONLY ->
            "Xclipse is recognised only. Custom-driver activation is not supported."
        ActivationReason.UNKNOWN_FAMILY ->
            "The GPU family was not detected, so no custom driver can be activated."
    }
}

/** One of the eight states a driver entry can be in. */
enum class DriverStage {
    GPU_RECOGNIZED,
    SOURCE_LISTED,
    PACKAGE_IMPORTED,
    STATIC_VALIDATION,
    PROFILE_MATCHED,
    ACTIVATION_PERMITTED,
    VULKAN_INITIALIZED,
    RENDERING_VERIFIED,
}

/** One stage and what this build can honestly say about it. */
data class StageStatus(val stage: DriverStage, val reached: Boolean, val text: String)

/**
 * The eight states, kept apart on purpose (P4-T05).
 *
 * There is no single "supported" answer: a package can be listed but not
 * imported, imported but invalid, valid but not permitted to activate, or
 * permitted but never seen to render. [of] turns the facts this build has into
 * one line per stage, and never turns an untested package into a promise.
 */
object DriverStages {

    fun of(
        familyRecognized: Boolean,
        sourceListed: Boolean,
        imported: Boolean,
        validationPassed: Boolean,
        profileMatched: Boolean,
        activationPermitted: Boolean,
        run: DriverRun?,
        sameSelection: Boolean,
        renderingVerified: Boolean,
    ): List<StageStatus> {
        val runState = if (run != null && sameSelection) run.state else null
        val initialized = runState == DriverRun.CUSTOM
        return listOf(
            StageStatus(
                DriverStage.GPU_RECOGNIZED, familyRecognized,
                if (familyRecognized) "GPU recognised" else "GPU family not recognised",
            ),
            StageStatus(
                DriverStage.SOURCE_LISTED, sourceListed,
                if (sourceListed) "Driver source listed" else "No catalogue source listed",
            ),
            StageStatus(
                DriverStage.PACKAGE_IMPORTED, imported,
                if (imported) "Package imported" else "No package imported",
            ),
            StageStatus(
                DriverStage.STATIC_VALIDATION, validationPassed,
                if (validationPassed) "Static validation passed" else "Static validation not passed",
            ),
            StageStatus(
                DriverStage.PROFILE_MATCHED, profileMatched,
                if (profileMatched) "Compatibility profile matched"
                else "No verified compatibility profile for this device",
            ),
            StageStatus(
                DriverStage.ACTIVATION_PERMITTED, activationPermitted,
                if (activationPermitted) "Activation permitted" else "Activation blocked",
            ),
            StageStatus(
                DriverStage.VULKAN_INITIALIZED, initialized,
                when (runState) {
                    DriverRun.CUSTOM -> "Vulkan initialised with this driver"
                    DriverRun.FALLBACK -> "Vulkan initialisation failed; the system driver ran"
                    DriverRun.FAILED -> "Vulkan initialisation failed"
                    DriverRun.SYSTEM -> "The system driver initialised"
                    DriverRun.NONE -> "No Vulkan driver could be opened"
                    else -> "Not started with this driver yet"
                },
            ),
            StageStatus(
                DriverStage.RENDERING_VERIFIED, renderingVerified,
                if (renderingVerified) "A rendered frame was confirmed on this device"
                else "Game rendering not verified on this device",
            ),
        )
    }
}
