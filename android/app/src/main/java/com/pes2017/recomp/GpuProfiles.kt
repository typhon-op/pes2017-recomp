package com.pes2017.recomp

import android.content.res.AssetManager
import org.json.JSONArray
import org.json.JSONObject

/**
 * The GPU profile database (P3-T02) and its matcher.
 *
 * [DeviceProfile] answers "which of four tiers is this phone"; a profile answers
 * "what does this particular GPU change about that". The data lives in
 * `assets/gpu_profiles.json` rather than in code so a wrong entry is a data
 * change, and every entry says whether it was measured or derived.
 *
 * Matching is deterministic and ordered, and stops at the first hit:
 *
 *   1. device id — exact, the one identity a driver cannot paraphrase;
 *   2. a substring of the Vulkan device name, in file order (so "Mali-G57" is
 *      found inside "Mali-G57 MC2", which is what the driver reports);
 *   3. vendor id — the whole family, or a profile that only claims the vendor
 *      (PowerVR today);
 *   4. the profile with id `generic`, which overrides nothing.
 *
 * A profile may state any subset of [Settings]; a field it leaves out is not
 * overridden, so adding a knob here never changes what an existing profile does.
 *
 * The loader is deliberately forgiving in one direction only: a document it
 * cannot use (no `version`, an unknown version, no `profiles` array) makes the
 * whole feature inert, and one malformed entry is skipped while the rest still
 * load. Refusing everything is not an option — settings must still open — and
 * guessing at a broken entry is worse than ignoring it.
 */
object GpuProfiles {

    /** The schema this build understands. A newer one is not guessed at. */
    const val VERSION = 1

    const val ASSET = "gpu_profiles.json"

    /** The profile that states nothing and matches everything. */
    const val GENERIC = "generic"

    /**
     * One profile's overrides. `null` means "this profile does not state it", and
     * the app's own value stands.
     */
    data class Settings(
        val sceneScalePercent: Int? = null,
        val multisampling: Boolean? = null,
        val fsr: Boolean? = null,
        val fpsLimit: Int? = null,
        val lowMemory: Boolean? = null,
        val heatScale: Boolean? = null,
        val loadScale: Boolean? = null,
        val maxAniso: Int? = null,
        /** `PES17_CROWD_LEVEL`: 0 none, 1 half, 2 all. */
        val crowdLevel: Int? = null,
        val shadows: Boolean? = null,
        /**
         * Whether the sun shadow pass is off (`PES17_SUN_SHADOW_OFF=1`). This is
         * **not** [shadows]: that field is the title's vertex shadow buffer.
         * Absent means "the profile does not state it", which leaves the
         * engine's default (shadows drawn) in place.
         */
        val sunShadow: Boolean? = null,
    ) {
        /** True when the profile changes nothing. */
        val empty: Boolean
            get() = sceneScalePercent == null && multisampling == null && fsr == null &&
                fpsLimit == null && lowMemory == null && heatScale == null && loadScale == null &&
                maxAniso == null && crowdLevel == null && shadows == null && sunShadow == null
    }

    data class Profile(
        val id: String,
        val deviceIds: Set<Int> = emptySet(),
        val names: List<String> = emptyList(),
        val vendorIds: Set<Int> = emptySet(),
        val unverified: Boolean = true,
        val note: String = "",
        val settings: Settings = Settings(),
    )

    /**
     * A player's own answer to one or more of the same fields (P3-T05): what the GPU
     * page's per-field controls write and `"reset to automatic"` clears. Stored as a
     * handful of `key=value` pairs rather than JSON so a value the app cannot read is
     * one pair dropped, and a field that is absent means "the profile decides".
     */
    data class Overrides(
        val sceneScalePercent: Int? = null,
        val multisampling: Boolean? = null,
        val fsr: Boolean? = null,
        val fpsLimit: Int? = null,
        val lowMemory: Boolean? = null,
        val heatScale: Boolean? = null,
        val loadScale: Boolean? = null,
        val maxAniso: Int? = null,
        val crowdLevel: Int? = null,
        val shadows: Boolean? = null,
    ) {
        val empty: Boolean
            get() = sceneScalePercent == null && multisampling == null && fsr == null &&
                fpsLimit == null && lowMemory == null && heatScale == null && loadScale == null &&
                maxAniso == null && crowdLevel == null && shadows == null

        /** The stored form: `key=value` pairs separated by `;`, in a fixed order. */
        fun encode(): String = buildList {
            sceneScalePercent?.let { add("scene=$it") }
            fpsLimit?.let { add("fps=$it") }
            maxAniso?.let { add("aniso=$it") }
            crowdLevel?.let { add("crowd=$it") }
            multisampling?.let { add("msaa=${bit(it)}") }
            fsr?.let { add("fsr=${bit(it)}") }
            lowMemory?.let { add("lowMemory=${bit(it)}") }
            heatScale?.let { add("heat=${bit(it)}") }
            loadScale?.let { add("load=${bit(it)}") }
            shadows?.let { add("shadows=${bit(it)}") }
        }.joinToString(";")

        companion object {
            fun parse(text: String?): Overrides {
                if (text.isNullOrEmpty()) return Overrides()
                val values = HashMap<String, String>()
                for (pair in text.split(';')) {
                    val at = pair.indexOf('=')
                    if (at <= 0) continue
                    values[pair.substring(0, at).trim()] = pair.substring(at + 1).trim()
                }
                fun number(key: String) = values[key]?.toIntOrNull()
                fun flag(key: String) = values[key]?.toIntOrNull()?.let { it != 0 }
                return Overrides(
                    sceneScalePercent = number("scene"),
                    fpsLimit = number("fps"),
                    maxAniso = number("aniso"),
                    crowdLevel = number("crowd"),
                    multisampling = flag("msaa"),
                    fsr = flag("fsr"),
                    lowMemory = flag("lowMemory"),
                    heatScale = flag("heat"),
                    loadScale = flag("load"),
                    shadows = flag("shadows"),
                )
            }

            private fun bit(value: Boolean) = if (value) 1 else 0
        }
    }

    /** What the phone reports about its GPU, in the form the matcher reads. */
    data class Identity(
        val vendorId: Int,
        val deviceId: Int,
        val name: String,
    )

    // ---- loading --------------------------------------------------------------

    /**
     * The profiles in [text], or `null` when the document cannot be used at all.
     * An entry that is not an object with an `id` is skipped, and so is one whose
     * `settings` cannot be read: one typo costs one profile, not the feature.
     */
    fun parse(text: String?): List<Profile>? {
        if (text == null) return null
        val root = try {
            JSONObject(text)
        } catch (_: Exception) {
            return null
        }
        if (root.optInt("version", -1) != VERSION) return null
        val array = root.optJSONArray("profiles") ?: return null
        val profiles = ArrayList<Profile>(array.length())
        for (index in 0 until array.length()) {
            val entry = array.optJSONObject(index) ?: continue
            val id = entry.optString("id", "")
            if (id.isEmpty()) continue
            profiles += Profile(
                id = id,
                deviceIds = ints(entry.optJSONArray("deviceIds")),
                names = strings(entry.optJSONArray("names")),
                vendorIds = ints(entry.optJSONArray("vendorIds"))
                    .let { if (it.isEmpty()) setOfNotNull(entry.opt("vendorId")) else it },
                unverified = entry.optBoolean("unverified", true),
                note = entry.optString("note", ""),
                settings = settings(entry.optJSONObject("settings")),
            )
        }
        return profiles
    }

    /** Reads the shipped asset. A missing or broken asset returns `null`. */
    fun load(assets: AssetManager): List<Profile>? = parse(
        try {
            assets.open(ASSET).use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (_: Exception) {
            null
        },
    )

    private fun setOfNotNull(value: Any?): Set<Int> =
        (value as? Number)?.toInt()?.let { setOf(it) } ?: emptySet()

    private fun ints(array: JSONArray?): Set<Int> {
        if (array == null) return emptySet()
        val out = LinkedHashSet<Int>(array.length())
        for (index in 0 until array.length()) {
            val value = array.opt(index)
            if (value is Number) out += value.toInt()
        }
        return out
    }

    private fun strings(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        val out = ArrayList<String>(array.length())
        for (index in 0 until array.length()) {
            val value = array.opt(index)
            if (value is String && value.isNotEmpty()) out += value
        }
        return out
    }

    private fun settings(json: JSONObject?): Settings {
        if (json == null) return Settings()
        return Settings(
            sceneScalePercent = number(json, "sceneScalePercent"),
            multisampling = bool(json, "multisampling"),
            fsr = bool(json, "fsr"),
            fpsLimit = number(json, "fpsLimit"),
            lowMemory = bool(json, "lowMemory"),
            heatScale = bool(json, "heatScale"),
            loadScale = bool(json, "loadScale"),
            maxAniso = number(json, "maxAniso"),
            crowdLevel = number(json, "crowdLevel"),
            shadows = bool(json, "shadows"),
            sunShadow = bool(json, "sunShadow"),
        )
    }

    /** A number, or `null` — but never an exception for a string where a number was meant. */
    private fun number(json: JSONObject, key: String): Int? {
        if (!json.has(key) || json.isNull(key)) return null
        return try {
            json.getInt(key)
        } catch (_: Exception) {
            null
        }
    }

    private fun bool(json: JSONObject, key: String): Boolean? {
        if (!json.has(key) || json.isNull(key)) return null
        return try {
            json.getBoolean(key)
        } catch (_: Exception) {
            null
        }
    }

    // ---- matching -------------------------------------------------------------

    /**
     * The profile for [identity]: exact device id, then device-name substring, then
     * vendor, then `generic`. `null` only when the document carries no generic
     * profile either, which is the cue for the caller to behave as it did before
     * there was a database.
     */
    fun match(profiles: List<Profile>?, identity: Identity): Profile? {
        if (profiles == null) return null
        if (identity.deviceId != 0) {
            profiles.firstOrNull { identity.deviceId in it.deviceIds }?.let { return it }
        }
        if (identity.name.isNotEmpty()) {
            profiles.firstOrNull { profile -> profile.names.any { identity.name.contains(it) } }
                ?.let { return it }
        }
        // A vendor-only match is for entries that name no model at all. An entry
        // with names is a family entry: guessing it from the vendor alone would
        // give every unknown Qualcomm part the measured 650 configuration.
        if (identity.vendorId != 0) {
            profiles.firstOrNull { identity.vendorId in it.vendorIds && it.names.isEmpty() }
                ?.let { return it }
        }
        // A numeric Adreno fallback, after every exact answer and before generic.
        // The rule is documented in docs/gpu-profiles.md; it only reuses profiles
        // the database already has, and an unknown part never invents one.
        adrenoFamily(identity.name)?.let { wanted ->
            profiles.firstOrNull { it.id == wanted }?.let { return it }
        }
        return profiles.firstOrNull { it.id == GENERIC }
    }

    /**
     * The profile id a numeric Adreno model falls into, or `null` when the name
     * is not an Adreno or the number is outside the families the database has.
     * Only the model number is read: "Adreno (TM) 660", "Adreno 660" and
     * "adreno-660" all give 660. A name with no three-digit model ("Adreno",
     * "Adreno 6xx") gives `null` and falls through to generic.
     */
    fun adrenoFamily(name: String): String? {
        val match = ADRENO.find(name) ?: return null
        val model = match.groupValues[1].toIntOrNull() ?: return null
        return when {
            model in 800..899 -> "adreno-8xx"
            model in 700..799 -> "adreno-7xx"
            model in 600..699 -> "adreno-6xx"
            else -> null
        }
    }

    private val ADRENO = Regex("adreno[^0-9]*([0-9]{3})", RegexOption.IGNORE_CASE)
}
