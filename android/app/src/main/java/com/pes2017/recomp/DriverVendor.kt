package com.pes2017.recomp

/**
 * Which of the two driver families a package or a GPU belongs to.
 *
 * The vendor id is the one Vulkan itself reports
 * (VkPhysicalDeviceProperties::vendorID), not the device's marketing name:
 * the same chipset name is sold with different parts, and Build.MODEL is a
 * string the OEM writes. [GpuProbe] reads it from Android's own loader.
 */
enum class DriverVendor(val key: String, val vendorId: Int, val folder: String) {
    ADRENO("adreno", 0x5143, "adreno"),
    MALI("mali", 0x13B5, "mali"),
    /** Imagination PowerVR: recognised so a package can be refused, no driver shipped. */
    POWERVR("powervr", 0x1010, "powervr"),

    /**
     * Samsung's Xclipse, which is an AMD RDNA part: the vendor id is AMD's (0x1002),
     * so the id alone cannot tell it from a desktop Radeon. A phone reporting AMD is
     * an Xclipse, and the name is required before anything is claimed (see [of]).
     */
    XCLIPSE("xclipse", 0x1002, "xclipse");

    companion object {
        /** The vendor whose id is unambiguous. AMD's is shared, so it is not here. */
        private val BY_ID = listOf(ADRENO, MALI, POWERVR)

        /**
         * By vendor id alone. 0x1002 is **not** answered here: it is AMD's id, and an
         * AMD GPU on a phone is an Xclipse only because it is on a phone, which is
         * what [of] decides from the name.
         */
        fun fromVendorId(vendorId: Int): DriverVendor? = BY_ID.firstOrNull { it.vendorId == vendorId }

        /** Whether [name] is a Samsung Xclipse ("Xclipse 920", "Xclipse-940"). */
        fun isXclipse(name: String): Boolean {
            val lower = name.lowercase()
            return lower.contains("xclipse")
        }

        /**
         * The family of a device: the name first, because one vendor id is shared, then
         * the id. This is the only place the app turns a probe answer into a family.
         */
        fun of(info: GpuInfo): DriverVendor? {
            if (isXclipse(info.name)) return XCLIPSE
            return fromVendorId(info.vendorId)
        }

        /** "5143", "0x5143", "13b5"; anything else is unknown, never guessed. */
        fun fromText(text: String?): DriverVendor? {
            val cleaned = text?.trim()?.removePrefix("0x")?.removePrefix("0X") ?: return null
            val value = cleaned.toIntOrNull(16) ?: return null
            return fromVendorId(value)
        }

        /**
         * Which store a driver folder belongs to. Used to refuse a selection
         * that points at the other family's package even if the settings were
         * written by an older build or by hand.
         */
        fun ofStorePath(path: String): DriverVendor? {
            if (path.isEmpty()) return null
            val normalized = path.replace('\\', '/')
            return values().firstOrNull { normalized.contains("/drivers/${it.folder}/") }
        }
    }
}

/** The GPU as Android's own Vulkan described it (android/gpu_probe.cpp). */
data class GpuInfo(
    val vendorId: Int,
    val deviceId: Int,
    val driverId: Int,
    val driverVersion: Int,
    val apiVersion: Int,
    val name: String,
    /** The device extensions the probe reported (E9); empty when it did not. */
    val extensions: Set<String> = emptySet(),
) {
    val vendor: DriverVendor? get() = DriverVendor.of(this)

    /**
     * Midgard, the Mali generations PanVK does not support. Blocked for a
     * package that does not explicitly declare support, and never decided from
     * the family name alone: a package can list the device id it was built for.
     */
    val isMidgard: Boolean
        get() = MIDGARD.containsMatchIn(name)

    companion object {
        /** Mali-T7xx/T8xx and the older Utgard/Midgard parts. */
        private val MIDGARD = Regex("(?i)mali[ -]?(t[78]\\d{2}|4\\d{2}|[tb]\\d{3}\\b)")
    }
}

/**
 * Reading the probe's record. The format is written by
 * runtime/android/jni.cpp (nativeProbeGpu) and is the only place the app gets
 * a vendor from; a missing or unreadable answer is null, which the Drivers page
 * shows as "not detected" instead of choosing a section for the player.
 */
object GpuProbe {
    fun parse(text: String?): GpuInfo? {
        if (text.isNullOrEmpty()) return null
        val values = HashMap<String, String>()
        for (line in text.lineSequence()) {
            val index = line.indexOf('=')
            if (index <= 0) continue
            values[line.substring(0, index).trim()] = line.substring(index + 1).trim()
        }
        if (values["ok"] != "1") return null
        val vendor = values["vendor"]?.toIntOrNull(16) ?: return null
        return GpuInfo(
            vendorId = vendor,
            deviceId = values["device"]?.toIntOrNull(16) ?: 0,
            driverId = values["driver"]?.toIntOrNull() ?: 0,
            driverVersion = values["version"]?.toIntOrNull() ?: 0,
            apiVersion = values["api"]?.toIntOrNull() ?: 0,
            name = values["name"] ?: "",
            extensions = values["extensions"]
                ?.split(',', ' ')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.toSet()
                ?: emptySet(),
        )
    }
}

/**
 * Which section of the Graphic Drivers page the player may use. Both sections
 * are always drawn; only the one matching the detected GPU accepts a tap.
 *
 * An undetected vendor leaves both usable on purpose: the probe can fail on a
 * phone whose Vulkan is present but too old to enumerate, and disabling both
 * would take away the one screen that could fix the driver. Package validation
 * still refuses a package for the wrong family, so nothing incorrect can be
 * installed in that state.
 */
object DriverSections {
    /** The families the Drivers page has a section for. */
    val SECTIONS = listOf(DriverVendor.ADRENO, DriverVendor.MALI)

    fun enabled(detected: DriverVendor?, section: DriverVendor): Boolean {
        // A family this page has no section for (PowerVR, Xclipse) leaves both sections
        // usable, exactly as an undetected GPU does: recognising a family must never
        // lock a player out of the only screen that can change a driver. The package
        // check still refuses a file for the wrong family, so nothing wrong installs.
        val known = detected != null && SECTIONS.contains(detected)
        return !known || detected == section
    }
}

/**
 * Whether a row may become the active driver. Kept apart from the Activity so
 * the rule -- the family's section has to match the GPU, and the folder has to
 * be that family's -- is checked without an Activity, a Context or a driver.
 */
object DriverSelection {
    fun canSelect(detected: DriverVendor?, section: DriverVendor, directory: String, library: String): Boolean {
        if (directory.isEmpty() || library.isEmpty()) return false
        if (!DriverSections.enabled(detected, section)) return false
        return DriverVendor.ofStorePath(directory) == section
    }

    fun isSystem(directory: String): Boolean = directory.isEmpty()

    /**
     * Whether a package may actually become the active driver (P4). The
     * structural check above is not enough: a Mali package can be imported and
     * valid while activation is still blocked, because no device profile has
     * been verified. Keeping the two answers apart is what stops a valid package
     * from reading as a supported one.
     */
    fun canActivate(detected: DriverVendor?, section: DriverVendor, directory: String, library: String): Boolean =
        canSelect(detected, section, directory, library) && DriverActivation.permits(section)
}

/**
 * The preliminary `/dev/mali0` check, before a Mali package is selected.
 *
 * Android's SELinux policy commonly denies an app this node even on a phone
 * whose Mali driver works through the platform, so this is information, never a
 * verdict: an unreadable node is not proof that Vulkan will fail, and a readable
 * one is not proof that it will succeed. The real check is the runtime's
 * instance/GPU verification after the driver loads (presenter.cpp).
 */
object MaliDevice {
    enum class Node { READABLE, DENIED, ABSENT }

    fun node(): Node = try {
        val file = java.io.File("/dev/mali0")
        when {
            !file.exists() -> Node.ABSENT
            file.canRead() -> Node.READABLE
            else -> Node.DENIED
        }
    } catch (_: Throwable) {
        Node.ABSENT
    }
}
