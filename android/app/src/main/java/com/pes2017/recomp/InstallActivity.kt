package com.pes2017.recomp

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import kotlin.concurrent.thread

/**
 * Copying the player's own copy of the game into the app's storage.
 *
 * The work is the runtime's (runtime/install/install.cpp): it reads a disc
 * image or a folder, copies what the game needs, checks every file against
 * a known hash as it goes, and can be interrupted and carried on later.
 * This screen is a source, a progress bar and a cancel button.
 *
 * Two ways to name the source, because Android has two and neither covers
 * everyone:
 *
 *   Files      the system picker. No permission at all, works with a phone
 *              whose storage is locked down, and works with cloud entries --
 *              but it hands over a document rather than a path, so the file
 *              has to be copied into the app's folder before the installer
 *              can read it. That costs the disc image's size again.
 *   Browse     a plain directory listing over real paths. Nothing is copied
 *              twice, and a folder of already-extracted files can be used
 *              as it stands -- but reading outside the app's own folder
 *              needs the all-files permission.
 */
class InstallActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var sourceText: TextView
    private lateinit var progress: ProgressBar
    private lateinit var progressText: TextView
    private lateinit var begin: Button
    private lateinit var choose: Button
    private lateinit var pick: Button
    private lateinit var pickFolder: Button
    private lateinit var allFiles: Button
    private lateinit var cancel: Button
    private lateinit var languageRow: View
    private lateinit var languageValue: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var source: String = ""
    private val required get() = intent.getBooleanExtra(EXTRA_REQUIRED, false)

    @Volatile
    private var running = false

    /**
     * Loaded and started off the main thread. The first-run setup used to wait
     * for the launcher to finish this before its page could even be used; the
     * page is now up at once and Install turns on when the runtime is ready.
     */
    @Volatile
    private var runtimeReady = false

    /** An install asked to begin as soon as the runtime behind this page is up. */
    private var startWhenReady = false

    @Volatile
    private var copying = false

    @Volatile
    private var activeCopyStream: java.io.InputStream? = null

    private val values = LongArray(2)

    private val browse = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val path = result.data?.getStringExtra(FileBrowserActivity.EXTRA_PATH)
            ?: return@registerForActivityResult
        useSource(path)
    }

    private val document = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
        val uri = result.data?.data ?: return@registerForActivityResult
        importDocument(uri)
    }

    private val tree = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri -> if (uri != null) importTree(uri) }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            val file = NativeBridge.nativeInstallProgress(values)
            val done = values[0]
            val total = values[1]
            val percent = if (total > 0) ((done * 100) / total).toInt() else 0
            progress.progress = if (total > 0) ((done * 1000) / total).toInt() else 0
            progressText.text = getString(R.string.installing, file, percent)
            handler.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The language first: this page is the first screen a fresh install
        // shows, and the selector on it is written in the language it saves.
        // Then the player's Light or Dark Mode, before any view resolves a
        // colour. Both read the same Prefs the rest of the app reads, so a
        // choice made here is already in force when the launcher comes back.
        prefs = Prefs(this)
        Localization.ensure(prefs)
        WrapperTheme.apply(this)
        setContentView(R.layout.activity_install)
        // BACK on the strip along the top; through the dispatcher, so a screen's own back handling (the install's
        // "stop copying?") applies to it too.
        findViewById<android.view.View>(R.id.back_button).setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        // Opened because there is no game yet: no menu to go back to until it is installed.
        if (required) (findViewById<View>(R.id.back_button).parent as View).visibility = View.GONE
        title = getString(R.string.install_game)

        sourceText = findViewById(R.id.source)
        progress = findViewById(R.id.progress)
        progressText = findViewById(R.id.progress_text)
        begin = findViewById(R.id.begin)
        choose = findViewById(R.id.choose)
        pick = findViewById(R.id.pick)
        pickFolder = findViewById(R.id.pick_folder)
        allFiles = findViewById(R.id.all_files)
        cancel = findViewById(R.id.cancel)
        languageRow = findViewById(R.id.language_row)
        languageValue = findViewById(R.id.language_value)

        sourceText.text = getString(R.string.no_source)

        // The language is the one thing this page offers before any game file
        // exists. The value shown is the language's own name, the whole card is
        // the button, and the picker applies the choice at once -- AppCompat
        // rebuilds this screen in it, and the saved source comes back with it.
        languageRow.setOnClickListener {
            if (running || copying) return@setOnClickListener
            LanguagePicker.show(this, prefs)
        }
        refreshLanguage()

        allFiles.setOnClickListener { requestAllFiles() }
        prepareRuntime()

        pick.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            intent.addCategory(Intent.CATEGORY_OPENABLE)
            intent.type = "*/*"
            document.launch(intent)
        }
        pickFolder.setOnClickListener { tree.launch(null) }
        choose.setOnClickListener {
            browse.launch(Intent(this, FileBrowserActivity::class.java))
        }
        begin.setOnClickListener { start() }
        cancel.setOnClickListener {
            if (running && NativeBridge.isLoaded()) NativeBridge.nativeCancelInstall()
            copying = false
            try { activeCopyStream?.close() } catch (_: Throwable) {}
            cancel.isEnabled = false
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!running && !copying) {
                    if (required) finishAffinity() else finish()
                    return
                }
                AlertDialog.Builder(this@InstallActivity)
                    .setMessage(R.string.install_running_warning)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.close) { _, _ ->
                        copying = false
                        try { activeCopyStream?.close() } catch (_: Throwable) {}
                        if (NativeBridge.isLoaded()) NativeBridge.nativeCancelInstall()
                    }
                    .show()
            }
        })

        // A source the player chose before the language rebuilt this page is
        // still their choice. Read before the intent's own source, which is only
        // for a fresh launch.
        savedInstanceState?.getString(STATE_SOURCE)
            ?.takeIf { it.isNotEmpty() && File(it).exists() }
            ?.let { useSource(it) }

        if (savedInstanceState == null) {
            // A folder the launcher could not run in place: copy its files in.
            intent.data?.let { tree ->
                if (intent.getStringExtra(EXTRA_INITIAL_PATH) == null) importTree(tree)
            }
            val initial = intent.getStringExtra(EXTRA_INITIAL_PATH)
            if (source.isEmpty() && !initial.isNullOrEmpty() && File(initial).exists()) {
                useSource(initial)
                if (intent.getBooleanExtra(EXTRA_AUTO_START, false)) {
                    startWhenReady = true
                    if (runtimeReady) onRuntimeReady()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateAllFiles()
        refreshLanguage()
    }

    /** The chosen language's own name, and whether the row may be tapped now. */
    private fun refreshLanguage() {
        if (!::languageValue.isInitialized) return
        languageValue.text = getString(Localization.label(Localization.tagOf(prefs)))
        languageRow.isEnabled = !running && !copying
        languageRow.alpha = if (languageRow.isEnabled) 1f else 0.45f
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Picking a language recreates this activity (AppCompat applies a locale
        // by rebuilding the screen). A source the player has already chosen has
        // to come back with it, or the list they just navigated is lost.
        outState.putString(STATE_SOURCE, source)
    }

    /**
     * The library and runtime are loaded here, in the background, so this page
     * is never held behind a shared white screen. If the launcher already
     * started them, this is the cheap answer it should be.
     */
    private fun prepareRuntime() {
        if (NativeBridge.isInitialized()) {
            runtimeReady = true
            onRuntimeReady()
            return
        }
        progressText.text = getString(R.string.runtime_preparing)
        thread(name = "runtime-init") {
            val ready = NativeBridge.ensureInitialized(this)
            handler.post {
                runtimeReady = ready
                if (ready) {
                    if (!running && !copying) progressText.text = ""
                } else {
                    progressText.text =
                        NativeBridge.loadError() ?: getString(R.string.runtime_did_not_start)
                }
                if (ready) onRuntimeReady() else updateBegin()
            }
        }
    }

    private fun onRuntimeReady() {
        updateBegin()
        if (!startWhenReady) return
        startWhenReady = false
        start()
    }

    private fun updateBegin() {
        begin.isEnabled = runtimeReady && !running && !copying && source.isNotEmpty()
    }

    /**
     * Right below Browse: the system screen that lets this app read the game
     * folder over a real path. Android 11 and later has the per-app screen;
     * older versions take the ordinary storage prompt instead.
     */
    private fun requestAllFiles() {
        val intent = GameFolder.accessIntent(this)
        if (intent != null) {
            try {
                startActivity(intent)
                return
            } catch (_: Throwable) {
                // Some builds know only the global screen.
            }
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                return
            } catch (_: Throwable) {
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            requestPermissions(GameFolder.legacyPermissions, REQUEST_STORAGE)
        }
    }

    private fun updateAllFiles() {
        if (!::allFiles.isInitialized) return
        allFiles.isEnabled = !running && !copying
        allFiles.visibility = if (GameFolder.hasAccess(this)) View.GONE else View.VISIBLE
    }

    companion object {
        private const val REQUEST_STORAGE = 17
        const val EXTRA_INITIAL_PATH = "initial_path"
        const val EXTRA_AUTO_START = "auto_start"
        const val EXTRA_REQUIRED = "required"
        private const val STATE_SOURCE = "chosen_source"
    }

    private fun useSource(path: String) {
        source = path
        sourceText.text = getString(R.string.chosen, path)
        updateBegin()
        updateAllFiles()
    }

    private fun gameDirectory(): File {
        // The app's own external folder: no permission needed to write it,
        // it survives an update, and it goes when the app is uninstalled --
        // which is what a player expects of seven gigabytes.
        val base = getExternalFilesDir(null) ?: filesDir
        return File(base, "game")
    }

    // ---- bringing a document in ------------------------------------------------

    /**
     * A document provider hands over a stream, not a path, and the runtime's
     * installer reads paths. So it is copied in first -- with the size said
     * out loud, because for a disc image this is gigabytes and the phone
     * needs room for both copies at once.
     */
    private fun importDocument(uri: Uri) {
        val name = documentName(uri)
        val size = documentSize(uri)
        val target = File(getExternalFilesDir(null) ?: filesDir, "import")
        target.mkdirs()
        val destination = File(target, name)

        val free = StatFs(target.absolutePath).availableBytes
        val needed = if (size > 0) size + 7L * 1024 * 1024 * 1024 else 0L
        val message = if (size > 0) {
            getString(
                R.string.import_explained,
                android.text.format.Formatter.formatFileSize(this, size),
                android.text.format.Formatter.formatFileSize(this, free),
            )
        } else {
            getString(R.string.import_explained_unknown)
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.import_file)
            .setMessage(message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.import_file) { _, _ ->
                if (needed > 0 && free < needed) {
                    AlertDialog.Builder(this)
                        .setMessage(
                            getString(
                                R.string.no_space,
                                android.text.format.Formatter.formatFileSize(this, free),
                            )
                        )
                        .setPositiveButton(R.string.close, null)
                        .show()
                    return@setPositiveButton
                }
                copyIn(uri, destination, size)
            }
            .show()
    }

    private fun copyIn(uri: Uri, destination: File, size: Long) {
        copying = true
        setBusy(true)
        progress.isIndeterminate = size <= 0
        thread(name = "import") {
            var failure: String? = null
            var copied = 0L
            try {
                contentResolver.openInputStream(uri).use { input ->
                    if (input == null) throw IllegalStateException("no stream")
                    activeCopyStream = input
                    destination.outputStream().use { output ->
                        val buffer = ByteArray(1 shl 20)
                        var shown = 0L
                        while (copying) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            copied += read
                            if (copied - shown > 8L * 1024 * 1024) {
                                shown = copied
                                val done = copied
                                handler.post {
                                    if (size > 0) progress.progress = ((done * 1000) / size).toInt()
                                    progressText.text = getString(
                                        R.string.copying,
                                        android.text.format.Formatter.formatFileSize(this, done),
                                    )
                                }
                            }
                        }
                    }
                }
                if (!copying) {
                    destination.delete()
                    failure = getString(R.string.install_cancelled)
                } else if (size > 0 && copied < size) {
                    destination.delete()
                    failure = "Incomplete copy: expected $size bytes, got $copied bytes"
                }
            } catch (error: Throwable) {
                destination.delete()
                failure = if (!copying) getString(R.string.install_cancelled) else (error.message ?: "copy failed")
            } finally {
                activeCopyStream = null
            }
            handler.post {
                copying = false
                progress.isIndeterminate = false
                setBusy(false)
                if (failure == null) {
                    progressText.text = ""
                    useSource(destination.absolutePath)
                } else {
                    progressText.text = failure
                }
            }
        }
    }

    // ---- an extracted folder, through the system picker ---------------------------

    /**
     * The folder picker hands over a tree of documents, no paths and no
     * permission to ask for. The files the game needs are copied straight into
     * the game folder -- no second copy -- after default.xex has been checked
     * against the executable this build was recompiled from, so a wrong game
     * costs seconds, not six gigabytes.
     */
    private fun importTree(uri: Uri) {
        val root = androidx.documentfile.provider.DocumentFile.fromTreeUri(this, uri) ?: return
        val wanted = root.listFiles().filter { f ->
            val n = (f.name ?: "").lowercase()
            f.isFile && (n == "default.xex" || n == "nxeart" || n.endsWith(".cpk"))
        }
        val xex = wanted.firstOrNull { it.name.equals("default.xex", ignoreCase = true) }
        if (xex == null) { message(getString(R.string.folder_no_xex)); return }
        val total = wanted.sumOf { it.length() }
        val target = gameDirectory().apply { mkdirs() }
        val free = StatFs(target.absolutePath).availableBytes
        AlertDialog.Builder(this)
            .setTitle(R.string.pick_folder)
            .setMessage(getString(
                R.string.folder_import_explained,
                android.text.format.Formatter.formatFileSize(this, total),
                android.text.format.Formatter.formatFileSize(this, free)))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.import_file) { _, _ ->
                if (free < total) {
                    message(getString(R.string.no_space, android.text.format.Formatter.formatFileSize(this, free)))
                } else copyTree(wanted, xex, target, total)
            }
            .show()
    }

    private fun message(text: String) {
        AlertDialog.Builder(this).setMessage(text).setPositiveButton(R.string.close, null).show()
    }

    private fun copyTree(
        files: List<androidx.documentfile.provider.DocumentFile>,
        xex: androidx.documentfile.provider.DocumentFile,
        target: File, total: Long,
    ) {
        copying = true
        setBusy(true)
        thread(name = "import-folder") {
            var failure: String? = null
            var done = 0L
            try {
                // default.xex first: it decides whether anything else is worth copying.
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                contentResolver.openInputStream(xex.uri)!!.use { input ->
                    val buffer = ByteArray(1 shl 20)
                    while (true) { val n = input.read(buffer); if (n <= 0) break; digest.update(buffer, 0, n) }
                }
                val hex = digest.digest().joinToString("") { "%02x".format(it) }
                if (!hex.equals(BuildConfig.PES_XEX_SHA256, ignoreCase = true)) {
                    failure = getString(R.string.folder_wrong_game)
                } else {
                    for (file in files) {
                        if (!copying) break
                        val name = file.name ?: continue   // keep the disc's own spelling
                        val out = File(target, name)
                        if (out.isFile && out.length() == file.length()) { done += file.length(); continue }
                        val part = File(target, "$name.part")
                        contentResolver.openInputStream(file.uri)!!.use { input ->
                            activeCopyStream = input
                            part.outputStream().use { output ->
                                val buffer = ByteArray(4 shl 20)
                                var shown = 0L
                                while (copying) {
                                    val n = input.read(buffer)
                                    if (n <= 0) break
                                    output.write(buffer, 0, n)
                                    done += n
                                    if (done - shown > 16L * 1024 * 1024) {
                                        shown = done
                                        val percent = if (total > 0) ((done * 100) / total).toInt() else 0
                                        val d = done
                                        handler.post {
                                            progress.progress = if (total > 0) ((d * 1000) / total).toInt() else 0
                                            progressText.text = getString(R.string.copying_file, name, percent)
                                        }
                                    }
                                }
                            }
                        }
                        if (!copying || part.length() != file.length()) { part.delete(); break }
                        if (!part.renameTo(out)) { part.delete(); failure = "could not write $name"; break }
                    }
                    if (failure == null && !copying) failure = getString(R.string.install_cancelled)
                }
            } catch (error: Throwable) {
                failure = if (!copying) getString(R.string.install_cancelled) else (error.message ?: "copy failed")
            } finally {
                activeCopyStream = null
            }
            handler.post {
                copying = false
                setBusy(false)
                if (failure == null && safelyInstalled(target)) installedDone(target)
                else {
                    progressText.text = failure ?: getString(
                        R.string.install_failed,
                        getString(R.string.install_not_recognised),
                    )
                    message(progressText.text.toString())
                }
            }
        }
    }

    private fun documentName(uri: Uri): String {
        var name: String? = null
        try {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column >= 0 && cursor.moveToFirst()) name = cursor.getString(column)
            }
        } catch (_: Throwable) {
        }
        val cleaned = (name ?: uri.lastPathSegment ?: "source.iso")
            .substringAfterLast('/')
            .map { if (it.isLetterOrDigit() || it == '.' || it == '-' || it == '_') it else '_' }
            .joinToString("")
        return cleaned.ifEmpty { "source.iso" }
    }

    private fun documentSize(uri: Uri): Long {
        try {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val column = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (column >= 0 && cursor.moveToFirst() && !cursor.isNull(column)) {
                    return cursor.getLong(column)
                }
            }
        } catch (_: Throwable) {
        }
        return 0
    }

    // ---- installing ---------------------------------------------------------------

    private fun start() {
        if (!runtimeReady || running) return
        val target = gameDirectory()
        target.mkdirs()

        val free = StatFs(target.absolutePath).availableBytes
        if (free < 7L * 1024 * 1024 * 1024) {
            AlertDialog.Builder(this)
                .setTitle(R.string.install_game)
                .setMessage(
                    getString(
                        R.string.no_space,
                        android.text.format.Formatter.formatFileSize(this, free),
                    )
                )
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.begin_install) { _, _ -> reallyStart(target) }
                .show()
            return
        }
        reallyStart(target)
    }

    private fun reallyStart(target: File) {
        running = true
        setBusy(true)
        handler.post(tick)

        // The runtime's installer blocks: it is copying gigabytes. It runs
        // on a thread of its own and the screen polls it.
        thread(name = "install") {
            val error = try {
                NativeBridge.nativeInstall(source, target.absolutePath)
            } catch (failure: Throwable) {
                failure.message ?: "unexpected failure"
            }
            handler.post { finished(error, target) }
        }
    }

    private fun setBusy(busy: Boolean) {
        updateBegin()
        choose.isEnabled = !busy
        pick.isEnabled = !busy
        pickFolder.isEnabled = !busy
        // Out of the way while it works, so the progress and cancel fit without scrolling.
        val choosing = if (busy) View.GONE else View.VISIBLE
        for (button in listOf(pick, pickFolder, choose, begin)) button.visibility = choosing
        allFiles.visibility = if (busy || GameFolder.hasAccess(this)) View.GONE else View.VISIBLE
        allFiles.isEnabled = !busy
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        cancel.visibility = if (busy) View.VISIBLE else View.GONE
        cancel.isEnabled = busy
        // No language change under a running install: the page is rebuilt when
        // the locale changes, and that would tear down the copy in progress.
        refreshLanguage()
    }

    private fun finished(error: String?, target: File) {
        running = false
        handler.removeCallbacks(tick)
        setBusy(false)

        if (error == null) {
            installedDone(target)
        } else {
            progressText.text = getString(R.string.install_failed, error)
            AlertDialog.Builder(this)
                .setTitle(R.string.install_game)
                .setMessage(getString(R.string.install_failed, error))
                .setPositiveButton(R.string.close, null)
                .show()
        }
    }

    private fun safelyInstalled(target: File): Boolean = try {
        NativeBridge.isLoaded() && NativeBridge.nativeGameInstalled(target.absolutePath)
    } catch (_: Throwable) {
        false
    }

    private fun installedDone(target: File) {
        prefs.gameDirectory = target.absolutePath
        progressText.text = getString(R.string.install_done)
        // The imported copy has done its job and is the size of a disc.
        File(getExternalFilesDir(null) ?: filesDir, "import").deleteRecursively()
        if (intent.getBooleanExtra(EXTRA_AUTO_START, false)) {
            GameActivity.start(this)
            finish()
        } else {
            // A card of its own rather than the alert's stock button bar: the
            // two labels there were drawn invisibly (see InstallCompleteDialog).
            // KICK OFF starts the match, CLOSE leaves the installer on the
            // launcher, and Back counts as CLOSE.
            InstallCompleteDialog.show(this) { choice ->
                when (choice) {
                    InstallCompleteDialog.Choice.KICK_OFF -> {
                        GameActivity.start(this)
                        finish()
                    }
                    InstallCompleteDialog.Choice.CLOSE -> finish()
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        copying = false
        try { activeCopyStream?.close() } catch (_: Throwable) {}
        // An install that outlives its screen would write into a folder
        // nobody is watching; it is stopped, and what was copied is kept
        // for next time.
        if (running && NativeBridge.isLoaded()) NativeBridge.nativeCancelInstall()
    }
}
