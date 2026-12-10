package com.pes2017.recomp

/**
 * What actually happened at the last start, kept apart from the selection (UD5).
 *
 * The selection is what the settings hold. The record is what the engine wrote
 * to `driver_status.txt` before the match began. They are shown as two facts:
 * an import never writes a record, and a record whose `requested` stamp is not
 * the stored selection is not evidence for that selection.
 */
data class DriverRun(
    val state: String,
    val driver: String = "",
    val packageName: String = "",
    val requested: String = "",
    val reason: String = "",
    val vendor: String = "",
    val device: String = "",
    val version: String = "",
    val api: String = "",
) {
    companion object {
        const val CUSTOM = "custom"
        const val FALLBACK = "fallback"
        const val FAILED = "failed"
        const val SYSTEM = "system"
        const val NONE = "none"
    }
}

/** The line the page shows for one row, from the selection and the record. */
enum class DriverRunState {
    /** The system driver is selected, and it is what runs. */
    SYSTEM,
    /** The package is selected and the last start loaded it. */
    LOADED,
    /** The package is selected, but the system driver ran instead. */
    FALLBACK,
    /** The package is selected, and the attempt failed. */
    FAILED,
    /** Selected, but there is no record for this selection yet. */
    NOT_RUN,
    /** Selected, and the record says none of the known states. */
    NONE,
}

object DriverStatus {

    /** The record in [text], or null when it cannot be trusted. */
    fun parse(text: String?): DriverRun? {
        if (text.isNullOrEmpty()) return null
        val values = HashMap<String, String>()
        for (raw in text.lineSequence()) {
            val line = raw.trim().trimEnd('\u0000').trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val at = line.indexOf('=')
            if (at <= 0) continue
            values[line.substring(0, at).trim()] = line.substring(at + 1).trim()
        }
        val state = values["state"] ?: return null
        if (state !in setOf(DriverRun.CUSTOM, DriverRun.FALLBACK, DriverRun.FAILED, DriverRun.SYSTEM, DriverRun.NONE)) {
            return null
        }
        return DriverRun(
            state = state,
            driver = values["driver"] ?: "",
            packageName = values["package"] ?: "",
            requested = values["requested"] ?: "",
            reason = values["reason"] ?: "",
            vendor = values["vendor"] ?: "",
            device = values["device"] ?: "",
            version = values["version"] ?: "",
            api = values["api"] ?: "",
        )
    }

    /**
     * The row state for [directory]. Only `state=custom` with the same
     * `requested` stamp counts as loaded; anything else is said plainly.
     */
    fun row(directory: String, record: DriverRun?): DriverRunState {
        if (directory.isEmpty()) return DriverRunState.SYSTEM
        if (record == null) return DriverRunState.NOT_RUN
        if (record.requested.isNotEmpty() && record.requested != directory) return DriverRunState.NOT_RUN
        return when (record.state) {
            DriverRun.CUSTOM -> DriverRunState.LOADED
            DriverRun.FALLBACK -> DriverRunState.FALLBACK
            DriverRun.FAILED -> DriverRunState.FAILED
            else -> DriverRunState.NONE
        }
    }
}
