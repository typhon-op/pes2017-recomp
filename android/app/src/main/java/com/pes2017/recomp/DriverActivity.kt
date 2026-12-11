package com.pes2017.recomp

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import java.io.File
import kotlin.math.roundToInt

/**
 * Choosing which Vulkan the game talks to (UD4).
 *
 * One list for every GPU family: the phone's own driver first, then every
 * imported package. Import is never disabled by family — the package is
 * inspected and answered with a verdict instead (UD3). Download stays a feed for
 * the one family that has one (Adreno); elsewhere it is disabled and says why,
 * rather than hidden.
 *
 * The page keeps two facts apart: what the settings select, and what the last
 * start actually loaded (UD5). Only `state=custom` with a matching `requested`
 * stamp reads as "loaded"; an import never does. A package can be turned off
 * and kept (UD9), and a turned-off package cannot be selected.
 */
class DriverActivity : LocalizedActivity() {

    private lateinit var prefs: Prefs
    private lateinit var store: DriverStore
    private lateinit var current: TextView
    private lateinit var status: TextView
    private lateinit var gpuLine: TextView
    private lateinit var list: ListView
    private lateinit var empty: TextView
    private lateinit var download: Button
    private lateinit var importButton: Button
    private lateinit var catalogueButton: Button
    private lateinit var downloadHint: TextView

    private var gpu: GpuInfo? = null
    private var drivers: List<DriverStore.Driver> = emptyList()
    private var record: DriverRun? = null
    private var recoveryAsked = false

    private val picker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val uri = result.data?.data ?: return@registerForActivityResult
        importAny(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The player's Light or Dark Mode, before any view resolves a colour.
        WrapperTheme.apply(this)
        setContentView(R.layout.activity_driver)
        findViewById<View>(R.id.back_button).setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        prefs = Prefs(this)
        store = DriverStore(this)
        title = getString(R.string.graphics_driver)

        current = findViewById(R.id.driver_current)
        status = findViewById(R.id.driver_status)
        gpuLine = findViewById(R.id.driver_gpu)
        list = findViewById(R.id.driver_list)
        empty = findViewById(R.id.driver_empty)
        download = findViewById(R.id.driver_download)
        importButton = findViewById(R.id.driver_import)
        catalogueButton = findViewById(R.id.driver_catalogue)
        downloadHint = findViewById(R.id.driver_download_hint)

        importButton.setOnClickListener { pick() }
        download.setOnClickListener { downloadAdreno() }
        catalogueButton.setOnClickListener { showCatalogue() }

        list.setOnItemClickListener { _, _, position, _ ->
            if (position == 0) chooseSystem() else select(drivers[position - 1])
        }
        list.setOnItemLongClickListener { _, _, position, _ ->
            if (position > 0) showActions(drivers[position - 1])
            true
        }

        gpu = prefs.gpuInfo()
        refresh()
        showRecoveryIfNeeded()
        detectGpu()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    /**
     * The vendor comes from Android's own Vulkan, never from the device's name.
     * The cached answer is drawn immediately; a fresh probe runs in the
     * background and updates the page when it answers. A failed probe is
     * recorded as a failed probe, never guessed from Build.MANUFACTURER.
     */
    private fun detectGpu() {
        val build = Build.FINGERPRINT ?: ""
        if (gpu != null && prefs.gpuProbedBuild == build) return
        Thread {
            val loaded = NativeBridge.isLoaded() || NativeBridge.load(this)
            val text = if (loaded) {
                try {
                    NativeBridge.nativeProbeGpu()
                } catch (_: Throwable) {
                    null
                }
            } else null
            val info = GpuProbe.parse(text)
            runOnUiThread {
                if (info != null) {
                    prefs.saveGpuInfo(info, build)
                    gpu = info
                } else {
                    prefs.gpuProbedBuild = build
                }
                refresh()
            }
        }.start()
    }

    private fun pick() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        // Some file providers label a zip as octet-stream, so everything is
        // offered. A bare .so is accepted too; the store tells the two apart and
        // infers the family from the file when the package states none.
        intent.type = "*/*"
        intent.putExtra(
            Intent.EXTRA_MIME_TYPES,
            arrayOf("application/zip", "application/octet-stream", "*/*"),
        )
        picker.launch(intent)
    }

    private fun importAny(uri: android.net.Uri) {
        when (val outcome = store.importAny(uri, uri.lastPathSegment ?: "driver")) {
            is DriverStore.Outcome.Imported -> {
                val driver = outcome.driver
                Toast.makeText(
                    this, getString(R.string.driver_imported, driver.name), Toast.LENGTH_LONG,
                ).show()
                // An import never writes a run record and never reads as active.
                // A verified package can be selected in one more tap; an
                // unsupported one stays listed with its reason.
                if (!driver.selectable) {
                    AlertDialog.Builder(this)
                        .setTitle(driver.name)
                        .setMessage(store.reasonText(driver.assessment))
                        .setPositiveButton(R.string.close, null)
                        .show()
                }
            }

            is DriverStore.Outcome.Failed -> {
                AlertDialog.Builder(this)
                    .setTitle(R.string.import_driver)
                    .setMessage(outcome.reason)
                    .setPositiveButton(R.string.close, null)
                    .show()
            }
        }
        refresh()
    }

    private fun downloadAdreno() {
        val detected = gpu?.vendor
        val renderer = try { DeviceProfile.detect(this, prefs).specs.gpu } catch (_: Throwable) { "" }
        if (detected != DriverVendor.ADRENO || !DriverDownloader.suitable(renderer)) {
            Toast.makeText(this, downloadHint.text, Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.download_driver)
            .setItems(arrayOf(getString(R.string.driver_source_recommended), getString(R.string.driver_source_purple))) { _, which ->
                downloadDriver(renderer, DriverDownloader.Choice.values()[which])
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun downloadDriver(renderer: String, choice: DriverDownloader.Choice) {
        download.isEnabled = false
        Toast.makeText(this, R.string.driver_downloading, Toast.LENGTH_SHORT).show()
        Thread {
            val result = DriverDownloader.download(this, renderer, store, choice)
            runOnUiThread {
                download.isEnabled = true
                when (result) {
                    is DriverDownloader.Result.Done -> {
                        Toast.makeText(this, getString(R.string.driver_downloaded, result.driver.name), Toast.LENGTH_LONG).show()
                        refresh()
                    }
                    is DriverDownloader.Result.Failed ->
                        Toast.makeText(this, result.reason, Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun refresh() {
        drivers = store.list()
        record = DriverStatus.parse(readStatusFile())
        gpuLine.text = gpuLineText()
        current.text = getString(R.string.driver_active, activeName())
        renderRows()
        showLastStatus()
    }

    private fun gpuLineText(): String {
        val info = gpu ?: prefs.gpuInfo()
        if (info == null) return getString(R.string.driver_vendor_unknown)
        val api = DriverCompatibility.vulkanVersion(info.apiVersion)
        val family = info.vendor?.key ?: getString(R.string.driver_vendor_unknown_short)
        val line = getString(
            R.string.driver_gpu_this,
            "$family · ${info.name}",
            info.vendorId,
            api.ifEmpty { "?" },
        )
        // PowerVR and Xclipse are recognised, and said to be recognised only.
        // It is the status of the family, not a verdict on an imported file.
        return if (info.vendor != null && !DriverActivation.permits(info.vendor)) {
            "$line\n${DriverActivation.reasonText(info.vendor)}"
        } else line
    }

    private fun activeName(): String {
        val directory = prefs.driverDirectory
        if (directory.isEmpty()) return getString(R.string.driver_system)
        return drivers.firstOrNull { it.directory.absolutePath == directory }?.name
            ?: getString(R.string.driver_system)
    }

    private fun renderRows() {
        val detected = gpu?.vendor
        val hasFeed = detected == DriverVendor.ADRENO &&
            try { DriverDownloader.suitable(DeviceProfile.detect(this, prefs).specs.gpu) } catch (_: Throwable) { false }
        download.isEnabled = hasFeed
        downloadHint.text = if (hasFeed) {
            ""
        } else if (detected != null && !DriverActivation.permits(detected) &&
            detected != DriverVendor.MALI
        ) {
            // Recognition only: no download, no import into an active path.
            DriverActivation.reasonText(detected)
        } else {
            getString(
                R.string.driver_download_only_adreno,
                detected?.key ?: getString(R.string.driver_vendor_unknown_short),
            )
        }
        empty.visibility = if (drivers.isEmpty()) View.VISIBLE else View.GONE
        empty.text = getString(R.string.driver_empty)
        list.adapter = Adapter(drivers)
    }

    /** The system's driver first, then every imported package. */
    private inner class Adapter(private val items: List<DriverStore.Driver>) : BaseAdapter() {
        override fun getCount(): Int = items.size + 1
        override fun getItem(position: Int): Any = if (position == 0) "system" else items[position - 1]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = (convertView as? LinearLayout) ?: LinearLayout(this@DriverActivity).apply {
                orientation = LinearLayout.VERTICAL
                val margin = (12 * resources.displayMetrics.density).roundToInt()
                setPadding(margin, margin, margin, margin)
                // The rows sit on the page's fixed deep-blue crystal panel, so
                // their inks are the page's own rather than the theme's.
                addView(TextView(this@DriverActivity).apply {
                    id = android.R.id.text1
                    textSize = 15f
                    setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.pes_crystal_ink))
                })
                addView(TextView(this@DriverActivity).apply {
                    id = android.R.id.text2
                    textSize = 11f
                    setTextColor(ContextCompat.getColor(this@DriverActivity, R.color.pes_crystal_mist))
                })
            }
            val title = row.findViewById<TextView>(android.R.id.text1)
            val detail = row.findViewById<TextView>(android.R.id.text2)
            val chosen = prefs.driverDirectory

            if (position == 0) {
                title.text = getString(R.string.driver_system_row)
                detail.text = buildString {
                    append(getString(R.string.driver_system_hint))
                    append(" · ")
                    append(runText(DriverStatus.row("", record)))
                }
                row.alpha = if (chosen.isEmpty()) 1f else 0.6f
                return row
            }

            val driver = items[position - 1]
            title.text = if (driver.enabled) driver.name
                        else "${driver.name} · ${getString(R.string.driver_turned_off)}"
            detail.text = buildString {
                driver.family?.let { append(it.key) }
                if (isNotEmpty())                 append(" · ")
                append(verdictText(driver))
                append(if (driver.activationPermitted) " · activation permitted" else " · activation blocked")
                if (driver.version.isNotEmpty()) {
                    append(" · ")
                    append(driver.version)
                }
                append(" · ")
                append(runText(DriverStatus.row(driver.directory.absolutePath, record)))
                if (driver.description.isNotEmpty()) {
                    append('\n')
                    append(driver.description)
                }
            }
            row.alpha = when {
                !driver.enabled -> 0.45f
                chosen == driver.directory.absolutePath -> 1f
                else -> 0.75f
            }
            return row
        }
    }

    private fun verdictText(driver: DriverStore.Driver): String = when (driver.assessment.verdict) {
        DriverVerdict.VERIFIED -> getString(R.string.driver_verdict_verified)
        DriverVerdict.UNKNOWN -> getString(R.string.driver_verdict_unknown)
        else -> store.reasonText(driver.assessment)
    }

    private fun runText(state: DriverRunState): String = when (state) {
        DriverRunState.SYSTEM -> getString(R.string.driver_run_system)
        DriverRunState.LOADED -> getString(R.string.driver_run_loaded)
        DriverRunState.FALLBACK -> getString(R.string.driver_run_fallback, record?.reason ?: "")
        DriverRunState.FAILED -> getString(R.string.driver_run_failed, record?.reason ?: "")
        DriverRunState.NOT_RUN -> getString(R.string.driver_run_not_run)
        DriverRunState.NONE -> getString(R.string.driver_run_none)
    }

    private fun chooseSystem() {
        prefs.driverDirectory = ""
        prefs.driverLibrary = ""
        clearLaunchMarker()
        if (NativeBridge.isLoaded()) NativeBridge.nativeSelectDriver("", "")
        refresh()
    }

    private fun select(driver: DriverStore.Driver) {
        if (!driver.enabled) {
            Toast.makeText(this, R.string.driver_disabled_reason, Toast.LENGTH_LONG).show()
            return
        }
        // Activation is a separate gate from validation, and it is checked
        // before anything is selected: a valid Mali package is still blocked.
        if (!driver.activationPermitted) {
            Toast.makeText(this, DriverActivation.reasonText(driver.family), Toast.LENGTH_LONG).show()
            return
        }
        if (!driver.selectable) {
            Toast.makeText(
                this,
                getString(R.string.driver_not_selectable, store.reasonText(driver.assessment)),
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        if (driver.family == DriverVendor.MALI && MaliDevice.node() != MaliDevice.Node.READABLE) {
            // Information, not a refusal: SELinux commonly hides the node from
            // apps on phones whose driver still works through the platform.
            Toast.makeText(this, R.string.driver_mali_node_note, Toast.LENGTH_LONG).show()
        }
        prefs.driverDirectory = driver.directory.absolutePath
        prefs.driverLibrary = driver.library
        // An explicit selection is also an explicit retry: the old launch
        // marker must not hold the next run back.
        clearLaunchMarker()
        if (NativeBridge.isLoaded()) {
            NativeBridge.nativeSelectDriver(driver.directory.absolutePath, driver.library)
        }
        refresh()
    }

    private fun showActions(driver: DriverStore.Driver) {
        val toggle = if (driver.enabled) getString(R.string.driver_turn_off)
                     else getString(R.string.driver_turn_on)
        AlertDialog.Builder(this)
            .setTitle(driver.name)
            .setItems(arrayOf("Details", toggle, getString(R.string.driver_remove))) { _, which ->
                when (which) {
                    0 -> showDetails(driver)
                    1 -> {
                        val wanted = !driver.enabled
                        store.setEnabled(driver, wanted)
                        if (!wanted && prefs.driverDirectory == driver.directory.absolutePath) {
                            chooseSystem()
                        }
                        refresh()
                    }
                    else -> {
                        if (prefs.driverDirectory == driver.directory.absolutePath) chooseSystem()
                        store.remove(driver)
                        Toast.makeText(this, R.string.driver_removed, Toast.LENGTH_SHORT).show()
                        refresh()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /**
     * Everything this build knows about one entry, in the order the states
     * happen. No single "supported" answer: validation, profile, activation and
     * a rendered frame are separate facts, and the last two are false here
     * unless a run proved them.
     */
    private fun showDetails(driver: DriverStore.Driver) {
        val entry = DriverCatalogue.matching(driver.name)
        val info = gpu ?: prefs.gpuInfo()
        val run = DriverStatus.parse(readStatusFile())
        val same = run?.requested == driver.directory.absolutePath
        val stages = DriverStages.of(
            familyRecognized = info != null,
            sourceListed = entry != null,
            imported = true,
            validationPassed = driver.assessment.verdict == DriverVerdict.VERIFIED,
            profileMatched = false,
            activationPermitted = driver.activationPermitted,
            run = run,
            sameSelection = same,
            renderingVerified = false,
        )
        val text = buildString {
            appendLine("Project and source: ${entry?.project ?: driver.name}")
            if (entry != null) appendLine(entry.source)
            appendLine("Version: ${driver.version.ifEmpty { entry?.version?.ifEmpty { "not stated" } ?: "not stated" }}")
            appendLine("Declared GPU models: ${driver.compatibilityText().ifEmpty { entry?.gpuModels ?: "not stated" }}")
            appendLine("Required Android: ${if (driver.minimumApi > 0) "API ${driver.minimumApi} or later" else entry?.androidRequirement ?: "not stated"}")
            appendLine("Required Vulkan: ${entry?.vulkanRequirement ?: "not stated"}")
            appendLine("ABI: ${if (driver.facts.isAArch64) "arm64-v8a" else "not arm64"}")
            appendLine("Package validation: ${verdictText(driver)}")
            appendLine("Tested devices: ${entry?.testedDevices ?: "not stated"}")
            appendLine("Our verification: ${entry?.let { DriverCatalogue.verificationText(it) } ?: "not verified by us"}")
            appendLine("Activation permitted: ${if (driver.activationPermitted) "yes" else "no"}")
            if (!driver.activationPermitted) appendLine(DriverActivation.reasonText(driver.family))
            appendLine()
            appendLine("States:")
            for (stage in stages) appendLine("${if (stage.reached) "✓" else "·"} ${stage.text}")
        }
        AlertDialog.Builder(this)
            .setTitle(driver.name)
            .setMessage(text)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    /**
     * The curated catalogue (T-DRV7). It lists sources and their conditions; it
     * never downloads, imports or activates anything.
     */
    private fun showCatalogue() {
        val entries = DriverCatalogue.entries
        val labels = entries.map { "${it.family.key} · ${it.project}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Driver catalogue")
            .setItems(labels) { _, which -> showCatalogueEntry(entries[which]) }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showCatalogueEntry(entry: CatalogueEntry) {
        val text = buildString {
            appendLine(entry.family.key)
            appendLine(entry.source)
            appendLine("Version: ${entry.version.ifEmpty { "not stated" }}")
            appendLine("Declared GPU models: ${entry.gpuModels}")
            appendLine("Required Android: ${entry.androidRequirement}")
            appendLine("Required Vulkan: ${entry.vulkanRequirement}")
            appendLine("ABI: ${entry.abi}")
            appendLine("Tested devices: ${entry.testedDevices}")
            appendLine("Our verification: ${DriverCatalogue.verificationText(entry)}")
            appendLine("Import permitted: ${if (entry.importPermitted) "yes" else "no"}")
            appendLine("Activation permitted: ${if (entry.activationPermitted) "yes" else "no"}")
            appendLine()
            append(entry.note)
        }
        AlertDialog.Builder(this)
            .setTitle(entry.project)
            .setMessage(text)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    // ---- crash recovery (T-DRV6) ------------------------------------------

    private fun readLaunchMarker(): DriverLaunchMarker? = try {
        val file = File(filesDir, DriverRecovery.FILE)
        if (file.isFile) DriverRecovery.parse(file.readText()) else null
    } catch (_: Throwable) {
        null
    }

    private fun pendingLaunch(): DriverLaunchMarker? = DriverRecovery.pending(
        readLaunchMarker(), prefs.driverDirectory, prefs.driverLibrary,
    )

    private fun clearLaunchMarker() {
        try {
            File(filesDir, DriverRecovery.FILE).delete()
        } catch (_: Throwable) {
        }
    }

    /**
     * The previous custom-driver launch did not reach a rendered frame. The
     * engine already holds the package back on this run; this is where the
     * choice is made explicit. "Back to system driver" is the default action.
     * "Keep it selected" is the explicit retry and clears the marker.
     */
    private fun showRecoveryIfNeeded() {
        val marker = pendingLaunch() ?: return
        if (recoveryAsked) return
        recoveryAsked = true
        AlertDialog.Builder(this)
            .setTitle("Custom driver recovery")
            .setMessage(
                "The last launch with this driver did not reach a rendered frame " +
                    "(attempt ${marker.failures} of ${DriverRecovery.MAX_FAILURES}). " +
                    "The system driver runs until you choose. The imported package is kept.",
            )
            .setPositiveButton("Back to system driver") { _, _ ->
                chooseSystem()
                refresh()
            }
            .setNegativeButton("Keep it selected (try again)") { _, _ ->
                clearLaunchMarker()
                refresh()
            }
            .show()
    }

    private fun readStatusFile(): String? {
        val file = File(filesDir, STATUS_FILE)
        if (!file.exists()) return null
        return try {
            file.readText()
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * The runtime records what happened at the last start (runtime/android/
     * driver.cpp). A fallback is shown instead of being silent: the selection is
     * kept, so the player can remove the package or use the system driver.
     */
    private fun showLastStatus() {
        // A pending marker is stronger evidence than the record: the launch did
        // not reach a frame. It is said before any fallback line.
        val marker = pendingLaunch()
        if (marker != null) {
            status.visibility = View.VISIBLE
            status.text = "The last custom-driver launch did not reach a rendered frame. " +
                "The system driver runs until you choose."
            return
        }
        val seen = record
        if (seen == null || (seen.state != DriverRun.FALLBACK && seen.state != DriverRun.FAILED)) {
            status.visibility = View.GONE
            return
        }
        status.visibility = View.VISIBLE
        status.text = getString(
            R.string.driver_status_fallback,
            seen.driver.ifEmpty { getString(R.string.driver_system) },
            seen.reason,
        )
    }

    companion object {
        /** Where runtime/android/driver.cpp records the last start's outcome. */
        const val STATUS_FILE = "driver_status.txt"
    }
}
