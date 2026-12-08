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
 * Choosing which Vulkan the game talks to.
 *
 * Two sections, always drawn in this order: Adreno (the existing Turnip
 * download/import and installed list) and Mali (download/import, installed
 * PanVK packages, and the phone's stock driver as the safe default). Only the
 * section matching the GPU Android's own Vulkan reported accepts a tap; the
 * other is visibly unavailable rather than hidden, so a player who reads about
 * a Mali driver on an Adreno phone can see why it is not for them.
 *
 * A package is validated before it is stored and the selection is checked
 * against the family its folder belongs to, so the other family's driver can
 * never become the active one -- not from this screen, and not from a settings
 * file written by an earlier build.
 */
class DriverActivity : LocalizedActivity() {

    private lateinit var prefs: Prefs
    private lateinit var adrenoStore: DriverStore
    private lateinit var maliStore: DriverStore
    private lateinit var current: TextView
    private lateinit var status: TextView

    private lateinit var adrenoList: ListView
    private lateinit var maliList: ListView
    private lateinit var adrenoState: TextView
    private lateinit var maliState: TextView
    private lateinit var adrenoDownload: Button
    private lateinit var adrenoImport: Button
    private lateinit var maliDownload: Button
    private lateinit var maliImport: Button

    private var gpu: GpuInfo? = null
    private var detected: DriverVendor? = null
    private var adrenoDrivers: List<DriverStore.Driver> = emptyList()
    private var maliDrivers: List<DriverStore.Driver> = emptyList()

    /** Which section opened the file picker, so the zip lands in its store. */
    private var pickingFor = DriverVendor.ADRENO

    private val pickZip = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val uri = result.data?.data ?: return@registerForActivityResult
        importInto(pickingFor, uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The player's Light or Dark Mode, before any view resolves a colour.
        WrapperTheme.apply(this)
        setContentView(R.layout.activity_driver)
        // BACK on the strip along the top; through the dispatcher, so a screen's own back handling (the install's
        // "stop copying?") applies to it too.
        findViewById<View>(R.id.back_button).setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        prefs = Prefs(this)
        adrenoStore = DriverStore(this, DriverVendor.ADRENO)
        maliStore = DriverStore(this, DriverVendor.MALI)
        title = getString(R.string.graphics_driver)

        current = findViewById(R.id.driver_current)
        status = findViewById(R.id.driver_status)
        adrenoList = findViewById(R.id.adreno_list)
        maliList = findViewById(R.id.mali_list)
        adrenoState = findViewById(R.id.adreno_state)
        maliState = findViewById(R.id.mali_state)
        adrenoDownload = findViewById(R.id.adreno_download)
        adrenoImport = findViewById(R.id.adreno_import)
        maliDownload = findViewById(R.id.mali_download)
        maliImport = findViewById(R.id.mali_import)

        adrenoImport.setOnClickListener { pick(DriverVendor.ADRENO) }
        maliImport.setOnClickListener { pick(DriverVendor.MALI) }
        adrenoDownload.setOnClickListener { downloadAdreno(it as Button) }
        maliDownload.setOnClickListener { downloadMali(it as Button) }

        // Adreno keeps the list it always had: the phone's driver first, then
        // every imported Turnip build.
        adrenoList.setOnItemClickListener { _, _, position, _ ->
            if (!DriverSections.enabled(detected, DriverVendor.ADRENO)) return@setOnItemClickListener
            if (position == 0) chooseSystem() else choose(DriverVendor.ADRENO, adrenoDrivers[position - 1])
        }
        adrenoList.setOnItemLongClickListener { _, _, position, _ ->
            if (position > 0) confirmRemove(DriverVendor.ADRENO, adrenoDrivers[position - 1])
            true
        }

        // Mali has its own System Stock Driver row at the top, so the safe
        // fallback is one tap away on every Mali phone.
        maliList.setOnItemClickListener { _, _, position, _ ->
            if (!DriverSections.enabled(detected, DriverVendor.MALI)) return@setOnItemClickListener
            if (position == 0) chooseSystem() else choose(DriverVendor.MALI, maliDrivers[position - 1])
        }
        maliList.setOnItemLongClickListener { _, _, position, _ ->
            if (position > 0) confirmRemove(DriverVendor.MALI, maliDrivers[position - 1])
            true
        }

        gpu = prefs.gpuInfo()
        detected = gpu?.vendor
        refresh()
        detectGpu()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    /**
     * The vendor comes from Android's own Vulkan, never from the device's name.
     * The cached answer is drawn immediately; a fresh probe runs in the
     * background and updates the sections when it answers. A failed probe is
     * recorded as a failed probe (both sections usable, packages still checked)
     * rather than guessed from Build.MANUFACTURER.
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
                    // No Vulkan answer: keep any previous reading, but note that
                    // this build has been asked so the page does not probe on
                    // every resume.
                    prefs.gpuProbedBuild = build
                }
                detected = gpu?.vendor ?: prefs.gpuInfo()?.vendor
                refresh()
            }
        }.start()
    }

    private fun pick(section: DriverVendor) {
        if (!DriverSections.enabled(detected, section)) return
        pickingFor = section
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        // Some file providers label a zip as octet-stream, so everything is
        // offered rather than the player being told there is nothing to pick.
        // A bare .so is accepted too (P4-T03); the store tells the two apart.
        intent.type = "*/*"
        intent.putExtra(
            Intent.EXTRA_MIME_TYPES,
            arrayOf("application/zip", "application/octet-stream", "*/*"),
        )
        pickZip.launch(intent)
    }

    private fun importInto(section: DriverVendor, uri: android.net.Uri) {
        if (!DriverSections.enabled(detected, section)) return
        val store = storeOf(section)
        // One picker, two forms (P4-T03): a zip package or a bare .so. The
        // store sniffs the first bytes and validates either through the same
        // vet, so a wrong-family or wrong-architecture library is refused with
        // the same reasons a package is.
        when (val outcome = store.importAny(uri, uri.lastPathSegment ?: "driver")) {
            is DriverStore.Outcome.Imported -> {
                Toast.makeText(
                    this, getString(R.string.driver_imported, outcome.driver.name), Toast.LENGTH_LONG
                ).show()
                // Choosing is the player's call, and only on the matching
                // section: an import never selects the other family's driver.
                if (DriverSections.enabled(detected, section)) choose(section, outcome.driver)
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

    private fun storeOf(section: DriverVendor): DriverStore =
        if (section == DriverVendor.MALI) maliStore else adrenoStore

    private fun driversOf(section: DriverVendor): List<DriverStore.Driver> =
        if (section == DriverVendor.MALI) maliDrivers else adrenoDrivers

    private fun downloadAdreno(button: Button) {
        if (!DriverSections.enabled(detected, DriverVendor.ADRENO)) return
        val renderer = try { DeviceProfile.detect(this, prefs).specs.gpu } catch (_: Throwable) { "" }
        if (!DriverDownloader.suitable(renderer)) {
            Toast.makeText(this, R.string.driver_none_for_gpu, Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.download_driver)
            .setItems(arrayOf(getString(R.string.driver_source_recommended), getString(R.string.driver_source_purple))) { _, which ->
                downloadDriver(button, renderer, DriverDownloader.Choice.values()[which])
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun downloadDriver(button: Button, renderer: String, choice: DriverDownloader.Choice) {
        button.isEnabled = false
        Toast.makeText(this, R.string.driver_downloading, Toast.LENGTH_SHORT).show()
        Thread {
            val result = DriverDownloader.download(this, renderer, adrenoStore, choice)
            runOnUiThread {
                button.isEnabled = DriverSections.enabled(detected, DriverVendor.ADRENO)
                when (result) {
                    is DriverDownloader.Result.Done -> {
                        choose(DriverVendor.ADRENO, result.driver)
                        Toast.makeText(this, getString(R.string.driver_downloaded, result.driver.name), Toast.LENGTH_LONG).show()
                    }
                    is DriverDownloader.Result.Failed ->
                        Toast.makeText(this, result.reason, Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    /**
     * Mali has no verified feed in this build. The button says so instead of
     * pretending to download: a manifest URL is where a real source would go
     * (DriverDownloader.MALI_MANIFEST), and until one is configured the honest
     * answer is to import a package.
     */
    private fun downloadMali(button: Button) {
        if (!DriverSections.enabled(detected, DriverVendor.MALI)) return
        if (!DriverDownloader.maliConfigured()) {
            AlertDialog.Builder(this)
                .setTitle(R.string.download_driver)
                .setMessage(R.string.driver_mali_no_manifest)
                .setPositiveButton(R.string.close, null)
                .show()
            return
        }
        button.isEnabled = false
        Toast.makeText(this, R.string.driver_downloading, Toast.LENGTH_SHORT).show()
        Thread {
            val result = DriverDownloader.downloadMali(this, gpu ?: prefs.gpuInfo(), maliStore)
            runOnUiThread {
                button.isEnabled = DriverSections.enabled(detected, DriverVendor.MALI)
                when (result) {
                    is DriverDownloader.Result.Done -> {
                        choose(DriverVendor.MALI, result.driver)
                        Toast.makeText(this, getString(R.string.driver_downloaded, result.driver.name), Toast.LENGTH_LONG).show()
                    }
                    is DriverDownloader.Result.Failed ->
                        Toast.makeText(this, result.reason, Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun refresh() {
        adrenoDrivers = adrenoStore.list()
        maliDrivers = maliStore.list()
        current.text = getString(R.string.driver_in_use, chosenName())
        renderSection(DriverVendor.ADRENO, adrenoDrivers, adrenoList, adrenoState, adrenoDownload, adrenoImport)
        renderSection(DriverVendor.MALI, maliDrivers, maliList, maliState, maliDownload, maliImport)
        showLastStatus()
    }

    private fun renderSection(
        section: DriverVendor,
        drivers: List<DriverStore.Driver>,
        list: ListView,
        state: TextView,
        download: Button,
        importButton: Button,
    ) {
        val enabled = DriverSections.enabled(detected, section)
        download.isEnabled = enabled
        importButton.isEnabled = enabled
        list.isEnabled = enabled
        list.alpha = if (enabled) 1f else 0.45f
        state.text = when {
            !enabled -> getString(R.string.driver_section_unavailable, vendorLabel(detected))
            detected == null -> getString(R.string.driver_vendor_unknown)
            else -> {
                val active = activeDriverIn(section, drivers)
                val base = if (active != null) getString(R.string.driver_in_use, active.name)
                           else if (section == DriverVendor.MALI) getString(R.string.driver_mali_stock_active)
                           else getString(R.string.driver_system_active)
                val bundled = drivers.firstOrNull { it.bundled }
                if (section == DriverVendor.MALI && bundled != null)
                    "$base · ${getString(R.string.driver_bundled_note, bundled.version, bundled.compatibilityText())}"
                else base
            }
        }
        list.adapter = Adapter(section, drivers)
    }

    private fun vendorLabel(vendor: DriverVendor?): String = when (vendor) {
        DriverVendor.ADRENO -> getString(R.string.driver_section_adreno)
        DriverVendor.MALI -> getString(R.string.driver_section_mali)
        // Recognised so a package can be refused and the header can name the GPU; this
        // page has no section of its own for either (P4-T01).
        DriverVendor.POWERVR -> getString(R.string.driver_section_powervr)
        DriverVendor.XCLIPSE -> getString(R.string.driver_section_xclipse)
        null -> getString(R.string.driver_vendor_unknown_short)
    }

    private fun activeDriverIn(section: DriverVendor, drivers: List<DriverStore.Driver>): DriverStore.Driver? =
        drivers.firstOrNull { it.directory.absolutePath == prefs.driverDirectory }

    private fun chosenName(): String {
        val directory = prefs.driverDirectory
        if (directory.isEmpty()) return getString(R.string.driver_system)
        val all = adrenoDrivers + maliDrivers
        return all.firstOrNull { it.directory.absolutePath == directory }?.name
            ?: getString(R.string.driver_system)
    }

    private fun chooseSystem() {
        prefs.driverDirectory = ""
        prefs.driverLibrary = ""
        if (NativeBridge.isLoaded()) NativeBridge.nativeSelectDriver("", "")
        refresh()
    }

    private fun choose(section: DriverVendor, driver: DriverStore.Driver) {
        // The one rule the page exists to keep: a package can only be selected
        // by the family whose folder it is in, and only when that family is the
        // device's own. A stale or hand-edited preference cannot get past this.
        if (!DriverSelection.canSelect(detected, section, driver.directory.absolutePath, driver.library)) return
        // The package was checked when it was imported, but the GPU or the
        // package's declared support can differ by the time it is chosen
        // (a stored driver from an older build, a phone whose probe now
        // answers). The same rules are applied again before it becomes active.
        val gpuNow = gpu ?: prefs.gpuInfo()
        if (gpuNow != null) {
            if (driver.gpuIds.isNotEmpty() && gpuNow.deviceId !in driver.gpuIds) {
                Toast.makeText(this, R.string.driver_unsupported_gpu, Toast.LENGTH_LONG).show()
                return
            }
            if (driver.gpuFamilies.isNotEmpty() &&
                driver.gpuFamilies.none { gpuNow.name.lowercase().contains(it) }
            ) {
                Toast.makeText(this, R.string.driver_unsupported_gpu, Toast.LENGTH_LONG).show()
                return
            }
            if (gpuNow.isMidgard && !driver.supportsLegacy && driver.gpuIds.isEmpty()) {
                Toast.makeText(this, R.string.driver_legacy_gpu, Toast.LENGTH_LONG).show()
                return
            }
        }
        if (section == DriverVendor.MALI && MaliDevice.node() != MaliDevice.Node.READABLE) {
            // Information, not a refusal: SELinux commonly hides the node from
            // apps on phones whose driver still works through the platform. The
            // runtime verifies the loaded driver itself and falls back if it
            // cannot come up.
            Toast.makeText(this, R.string.driver_mali_node_note, Toast.LENGTH_LONG).show()
        }
        prefs.driverDirectory = driver.directory.absolutePath
        prefs.driverLibrary = driver.library
        if (NativeBridge.isLoaded()) {
            NativeBridge.nativeSelectDriver(driver.directory.absolutePath, driver.library)
        }
        refresh()
    }

    private fun confirmRemove(section: DriverVendor, driver: DriverStore.Driver) {
        if (!DriverSections.enabled(detected, section)) return
        AlertDialog.Builder(this)
            .setTitle(driver.name)
            .setMessage(driver.description)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.driver_remove) { _, _ ->
                if (prefs.driverDirectory == driver.directory.absolutePath) chooseSystem()
                storeOf(section).remove(driver)
                Toast.makeText(this, R.string.driver_removed, Toast.LENGTH_SHORT).show()
                refresh()
            }
            .show()
    }

    /**
     * The runtime records what happened at the last start (runtime/android/
     * driver.cpp). A fallback is shown instead of being silent: the selection is
     * kept, so the player can remove the package or try System Stock Driver.
     */
    private fun showLastStatus() {
        val file = File(filesDir, STATUS_FILE)
        if (!file.exists()) {
            status.visibility = View.GONE
            return
        }
        val text = try {
            file.readText()
        } catch (_: Throwable) {
            ""
        }
        val values = text.lineSequence()
            .mapNotNull { line ->
                val index = line.indexOf('=')
                if (index <= 0) null else line.substring(0, index).trim() to line.substring(index + 1).trim()
            }
            .toMap()
        if (values["state"] != "fallback" && values["state"] != "failed") {
            status.visibility = View.GONE
            return
        }
        status.visibility = View.VISIBLE
        status.text = getString(
            R.string.driver_status_fallback,
            values["driver"] ?: getString(R.string.driver_system),
            values["reason"] ?: "",
        )
    }

    /** The system's driver first, then every imported one for this section. */
    private inner class Adapter(
        private val section: DriverVendor,
        private val drivers: List<DriverStore.Driver>,
    ) : BaseAdapter() {
        override fun getCount(): Int = drivers.size + 1
        override fun getItem(position: Int): Any =
            if (position == 0) "system" else drivers[position - 1]

        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = (convertView as? LinearLayout) ?: LinearLayout(this@DriverActivity).apply {
                orientation = LinearLayout.VERTICAL
                val margin = (12 * resources.displayMetrics.density).roundToInt()
                setPadding(margin, margin, margin, margin)
                // The rows sit on the page's fixed deep-blue crystal panel, so
                // their inks are the page's own rather than the theme's: a
                // light mode's navy text on this surface would be invisible.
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

            val chosenDirectory = prefs.driverDirectory
            if (position == 0) {
                title.text = if (section == DriverVendor.MALI) getString(R.string.driver_mali_stock)
                             else getString(R.string.driver_system)
                detail.text = if (section == DriverVendor.MALI) getString(R.string.driver_mali_stock_hint)
                              else if (NativeBridge.isLoaded()) {
                                  try {
                                      NativeBridge.nativeDriverDescription()
                                  } catch (_: Throwable) {
                                      ""
                                  }
                              } else ""
                row.alpha = if (chosenDirectory.isEmpty()) 1f else 0.6f
            } else {
                val driver = drivers[position - 1]
                title.text = driver.name
                detail.text = buildString {
                    if (driver.bundled) append(getString(R.string.driver_bundled_tag))
                    if (driver.version.isNotEmpty()) append(driver.version)
                    if (driver.vendor.isNotEmpty()) {
                        if (isNotEmpty()) append(" · ")
                        append(driver.vendor)
                    }
                    if (driver.author.isNotEmpty()) {
                        if (isNotEmpty()) append(" · ")
                        append(driver.author)
                    }
                    val compatibility = driver.compatibilityText()
                    if (compatibility.isNotEmpty()) {
                        if (isNotEmpty()) append(" · ")
                        append(compatibility)
                    }
                    if (driver.description.isNotEmpty()) {
                        if (isNotEmpty()) append('\n')
                        append(driver.description)
                    }
                }
                row.alpha = if (chosenDirectory == driver.directory.absolutePath) 1f else 0.6f
            }
            return row
        }
    }

    companion object {
        /** Where runtime/android/driver.cpp records the last start's outcome. */
        const val STATUS_FILE = "driver_status.txt"
    }
}
