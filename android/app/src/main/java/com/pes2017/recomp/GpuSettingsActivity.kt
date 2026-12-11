package com.pes2017.recomp

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * GPU / DRIVER (P4-T02): one page for what the probe found, which profile the
 * next run will use, and one cycle per field a profile may state.
 *
 * Everything here is a view over state that already exists:
 *
 *   facts      -> Prefs.gpuInfo() (written by the probe on the first run)
 *   driver     -> Prefs.driverDirectory, labelled by DriverApplier
 *   profile    -> assets/gpu_profiles.json (GpuProfiles), chosen or matched
 *   overrides  -> Prefs.shellProfileOverrides (GpuProfiles.Overrides.encode)
 *   reset      -> both of the above, back to ""
 *
 * The effective values are computed by [GpuRouter.resolve] with the same stored
 * values and the same economy rule as `GameActivity.applyOptions()`, and the
 * page's summary line is [GpuRouter.log] — the exact string the run writes to
 * `game.log` — so what this page shows and what a run reports cannot drift.
 *
 * A field control cycles AUTO → each offered value → AUTO, starting after the
 * value actually in force ([GpuSettings.next]) rather than at the top of the
 * list. AUTO always means "the profile decides", never a copy of the profile's
 * value, so a later profile fix reaches a player who never overrode that field.
 */
class GpuSettingsActivity : LocalizedActivity() {

    private lateinit var prefs: Prefs
    private var profiles: List<GpuProfiles.Profile>? = null
    private lateinit var facts: TextView
    private lateinit var driver: TextView
    private lateinit var missing: TextView
    private lateinit var profileLine: TextView
    private lateinit var profileBox: LinearLayout
    private lateinit var overridesBox: LinearLayout
    private lateinit var reset: Button
    private lateinit var inflater: LayoutInflater

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WrapperTheme.apply(this)
        prefs = Prefs(this)
        setContentView(R.layout.activity_gpu_settings)
        inflater = LayoutInflater.from(this)

        facts = findViewById(R.id.gpu_facts)
        driver = findViewById(R.id.gpu_driver_name)
        missing = findViewById(R.id.gpu_no_vulkan)
        profileLine = findViewById(R.id.gpu_profile)
        profileBox = findViewById(R.id.gpu_profile_list)
        overridesBox = findViewById(R.id.gpu_overrides)
        reset = findViewById(R.id.gpu_reset)

        findViewById<Button>(R.id.gpu_back).setOnClickListener { finish() }
        findViewById<Button>(R.id.gpu_driver).setOnClickListener {
            startActivity(Intent(this, DriverActivity::class.java))
        }
        // Reset writes the two keys P3-T05 reads as "automatic"; the stored
        // values themselves are the player's and are never touched here.
        reset.setOnClickListener {
            prefs.shellProfileId = ""
            prefs.shellProfileOverrides = ""
            rebuild()
        }

        profiles = runCatching { GpuProfiles.load(assets) }.getOrNull()
        rebuild()
    }

    // ---- reading the state ----------------------------------------------------

    private fun info(): GpuInfo? = runCatching { prefs.gpuInfo() }.getOrNull()

    private fun overrides(): GpuProfiles.Overrides =
        GpuProfiles.Overrides.parse(prefs.shellProfileOverrides)

    /** The profile the next run uses: the player's pick, else the match. */
    private fun activeProfile(): GpuProfiles.Profile? {
        val chosen = prefs.shellProfileId
        if (chosen.isNotEmpty()) profiles?.firstOrNull { it.id == chosen }?.let { return it }
        val info = info() ?: return null
        return GpuProfiles.match(profiles, GpuProfiles.Identity(info.vendorId, info.deviceId, info.name))
    }

    /** The options a run starts from, exactly as `GameActivity.applyOptions()` reads them. */
    private fun stored(): GpuRouter.Values = GpuRouter.Values(
        sceneScalePercent = prefs.sceneScalePercent,
        multisampling = prefs.multisampling,
        fsr = prefs.fsr,
        fpsLimit = prefs.fpsLimit,
        lowMemory = prefs.lowMemory,
        heatScale = prefs.heatScale,
        loadScale = prefs.loadScale,
        maxAniso = prefs.maxAniso,
        crowdLevel = prefs.crowdLevel,
        shadows = prefs.shadows,
    )

    private fun economy(): Boolean = GpuRouter.economy(totalMemoryMB())

    private fun totalMemoryMB(): Long = try {
        val manager = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
        val info = android.app.ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        info.totalMem / (1024L * 1024L)
    } catch (_: Throwable) {
        0L
    }

    // ---- drawing --------------------------------------------------------------

    private fun rebuild() {
        val info = info()
        showFacts(info)
        showProfile(activeProfile())
        showOverrides(activeProfile())
    }

    private fun showFacts(info: GpuInfo?) {
        val known = info != null
        facts.visibility = if (known) View.VISIBLE else View.GONE
        missing.visibility = if (known) View.GONE else View.VISIBLE
        driver.setText(
            if (known) DriverApplier.label(prefs.driverDirectory, getString(R.string.driver_system))
            else getString(R.string.driver_system),
        )
        if (!known) return
        val name = info!!.name.ifEmpty { getString(R.string.unknown_reason) }
        facts.text = getString(R.string.gpu_facts, name, info.vendorId, info.deviceId) + "\n" +
            getString(R.string.gpu_driver_line, info.apiVersion, info.driverVersion)
    }

    private fun showProfile(profile: GpuProfiles.Profile?) {
        val economy = economy()
        // What is in force, how sure it is, whether it was picked or matched,
        // and the profile's own note. "generic" is said to be the fallback
        // rather than shown as if it were a GPU-specific entry.
        val auto = prefs.shellProfileId.isEmpty()
        profileLine.text = when {
            profile == null -> getString(R.string.gpu_profile_none)
            profile.id == GpuProfiles.GENERIC -> getString(R.string.gpu_profile_none)
            else -> buildString {
                val status = getString(if (profile.unverified) R.string.gpu_unverified else R.string.gpu_measured)
                append(getString(R.string.gpu_profile_line, profile.id, status))
                if (auto) append(" · ").append(getString(R.string.gpu_profile_auto))
                if (profile.note.isNotEmpty()) append("\n").append(profile.note)
            }
        } + if (economy) "\n" + getString(R.string.gpu_economy) else ""

        profileBox.removeAllViews()
        val chosen = prefs.shellProfileId
        profileBox.addView(
            choice(getString(R.string.gpu_profile_auto), chosen.isEmpty()) {
                prefs.shellProfileId = ""
                rebuild()
            },
        )
        for (candidate in profiles.orEmpty()) {
            profileBox.addView(
                choice(candidate.id, chosen == candidate.id) {
                    prefs.shellProfileId = candidate.id
                    rebuild()
                },
            )
        }
    }

    /** A pickable profile; the one in force carries a mark, nothing else changes. */
    private fun choice(text: String, active: Boolean, onClick: () -> Unit): Button {
        val button = inflater.inflate(R.layout.view_gpu_choice, profileBox, false) as Button
        button.text = if (active) "▸ $text" else text
        button.setOnClickListener { onClick() }
        return button
    }

    private fun showOverrides(profile: GpuProfiles.Profile?) {
        // AUTO is resolved through the profile and economy rule, so the number
        // the page reports beside AUTO is the number the run will use.
        val routed = GpuRouter.resolve(profile, stored(), overrides(), economy())
        overridesBox.removeAllViews()
        for (field in GpuSettings.Field.entries) {
            val row = inflater.inflate(R.layout.view_gpu_row, overridesBox, false)
            val label = row.findViewById<TextView>(R.id.gpu_row_label)
            val value = row.findViewById<Button>(R.id.gpu_row_value)
            label.setText(labelFor(field))

            val effective = GpuSettings.value(routed, field)
            val chosen = GpuSettings.override(overrides(), field)
            value.text = if (chosen == null) {
                getString(R.string.gpu_auto_value, valueText(field, effective))
            } else {
                valueText(field, chosen)
            }
            value.setOnClickListener {
                // The cycle turns from the value in force, so the first tap is
                // always a visible change: AUTO → next, last → AUTO.
                val next = GpuSettings.next(field, effective)
                prefs.shellProfileOverrides =
                    GpuSettings.with(overrides(), field, next).encode()
                rebuild()
            }
            overridesBox.addView(row)
        }
    }

    private fun labelFor(field: GpuSettings.Field): Int = when (field) {
        GpuSettings.Field.SCENE -> R.string.gpu_field_scene
        GpuSettings.Field.FPS -> R.string.image_fps_heading
        GpuSettings.Field.ANISO -> R.string.aniso_label_short
        GpuSettings.Field.CROWD -> R.string.image_crowd_heading
        GpuSettings.Field.MSAA -> R.string.msaa
        GpuSettings.Field.FSR -> R.string.fsr
        GpuSettings.Field.LOW_MEMORY -> R.string.low_memory
        GpuSettings.Field.HEAT -> R.string.heat_scale
        GpuSettings.Field.LOAD -> R.string.load_scale
        GpuSettings.Field.SHADOWS -> R.string.image_shadows
    }

    private fun valueText(field: GpuSettings.Field, value: Int): String = when (field) {
        GpuSettings.Field.SCENE -> "$value%"
        GpuSettings.Field.FPS -> "$value"
        GpuSettings.Field.ANISO -> getString(R.string.aniso_value, value)
        GpuSettings.Field.CROWD -> when (value) {
            Prefs.NO_CROWD -> getString(R.string.image_crowd_none)
            Prefs.HALF_CROWD -> getString(R.string.image_crowd_half)
            else -> getString(R.string.image_crowd_full)
        }
        else -> getString(if (value != 0) R.string.image_on else R.string.image_off)
    }
}
