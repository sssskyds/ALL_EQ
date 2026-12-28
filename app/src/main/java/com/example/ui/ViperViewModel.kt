package com.example.ui

import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import com.example.audio.AudioGraph
import com.example.audio.DspController
import com.example.audio.HybridAudioPlayer
import com.example.audio.ViperEngineHolder
import com.example.audio.player.Track
import com.example.data.BackupFile
import com.example.data.FileImportHelper
import com.example.data.ImportException
import com.example.data.ImpulseStore
import com.example.data.ProfileBundle
import com.example.model.EqMode
import com.example.model.ParametricFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Calendar
import java.util.Locale

/**
 * Connects the screen with files. The sound itself is handled by [DspController], which goes on working after the
 * screen is closed.
 */
class ViperViewModel(application: Application) : AndroidViewModel(application) {
    private val app: Application = application
    private val graph: AudioGraph = ViperEngineHolder.get(application)
    val controller: DspController = graph.controller
    val player: HybridAudioPlayer = graph.player
    val diagnostics = graph.engine.diagnostics

    private val _busy = MutableStateFlow<String?>(null)

    /** What is being worked on, for example "Importing". */
    val busy: StateFlow<String?> = _busy.asStateFlow()

    private val _openedBackup = MutableStateFlow<ProfileBundle?>(null)

    /** A backup that was opened. It waits for the decision what to do with it. */
    val openedBackup: StateFlow<ProfileBundle?> = _openedBackup.asStateFlow()

    private val _screens = Channel<Intent>(Channel.BUFFERED)

    /** Other apps to open. */
    val screens: Flow<Intent> = _screens.receiveAsFlow()

    private val oneAtATime = Mutex()

    /** Finishes even if the screen is closed meanwhile. */
    private fun work(what: String, block: suspend () -> Unit) {
        graph.scope.launch {
            oneAtATime.withLock {
                _busy.value = what
                try {
                    controller.awaitLoaded()
                    problemOf(block)?.let(controller::message)
                } finally {
                    _busy.value = null
                }
            }
        }
    }

    /** What went wrong, in words for the user, or null. */
    private suspend fun problemOf(block: suspend () -> Unit): String? = try {
        block()
        null
    } catch (e: ImportException) {
        e.message ?: "The file cannot be used."
    } catch (e: IOException) {
        "The file cannot be read or written: ${e.message ?: "unknown reason"}"
    } catch (_: SecurityException) {
        "Android does not allow access to this file. Choose it again."
    }

    /** [import] returns what to tell the user. The last file is put to use. */
    private fun importEach(uris: List<Uri>, import: suspend (Uri, use: Boolean) -> String) {
        if (uris.isEmpty()) return
        work("Importing") {
            var done = 0
            var text = ""
            for (uri in uris) {
                val problem = problemOf {
                    text = import(uri, uri == uris.last())
                    done++
                }
                if (problem != null) text = if (uris.size == 1) problem else "${FileImportHelper.queryDisplayName(app, uri)}: $problem"
            }
            controller.message(if (uris.size == 1) text else "Imported $done of ${uris.size} files" + if (done < uris.size) ". $text" else "")
        }
    }

    private suspend fun <T> onDisk(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    // region Listening

    fun playFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        work("Opening") {
            val tracks = onDisk {
                FileImportHelper.keepAccess(app, uris)
                uris.map { Track(it.toString(), FileImportHelper.title(app, it)) }
            }
            player.playFiles(tracks)
        }
    }

    fun playDemo() = player.playDemo(controller.state.value.settings.synthQuality.sampleRateHz)

    // endregion

    // region Import

    /** Headphone corrections: AutoEq, Equalizer APO, `.vdc` and tables. */
    fun importCorrections(uris: List<Uri>) = importEach(uris) { uri, use ->
        val (title, eq) = onDisk { FileImportHelper.title(app, uri) to FileImportHelper.readEq(app, uri) }
        controller.addDdc(eq.toDdcProfile("custom_ddc_" + ImpulseStore.newId(), title), use)
        (listOf("Imported \"$title\": ${eq.describe()}") + eq.notes).joinToString(". ")
    }

    /** Filters for the parametric equalizer, where they can be changed one by one. */
    fun importFilters(uri: Uri) = work("Importing") {
        val eq = onDisk { FileImportHelper.readEq(app, uri) }
        if (eq.filters.isEmpty()) throw ImportException("This file contains a curve, not filters. Import it under Profiles as a headphone correction.")
        useFilters(eq.filters, eq.preampDb)
        controller.message((listOf("Imported ${eq.describe()}") + eq.notes).joinToString(". "))
    }

    /** Copies a correction into the parametric equalizer, to go on from there. */
    fun editCorrection(id: String) {
        val ddc = controller.state.value.stored.customDdcProfiles.firstOrNull { it.id == id } ?: return
        useFilters(ddc.filters, ddc.preampDb)
        controller.edit { if (it.selectedDdcId == id) it.copy(ddcEnabled = false) else it }
        controller.message("The filters of \"${ddc.modelName}\" are in the parametric equalizer now")
    }

    private fun useFilters(filters: List<ParametricFilter>, preampDb: Float) = controller.edit {
        it.copy(eqMode = EqMode.PARAMETRIC, parametricFilters = filters.take(ParametricFilter.MAX_FILTERS), parametricPreampDb = preampDb)
    }

    fun importImpulses(uris: List<Uri>) = importEach(uris) { uri, use ->
        val (preset, data) = onDisk { graph.impulses.add(FileImportHelper.readImpulse(app, uri), FileImportHelper.title(app, uri)) }
        withContext(Dispatchers.Default) { player.processor.loadImpulse(data) }
        controller.addConvolver(preset, use)
        "Imported \"${preset.name}\": ${preset.subtitle}"
    }

    fun openProfileFile(uri: Uri) = work("Opening") {
        val bundle = onDisk {
            val input = app.contentResolver.openInputStream(uri) ?: throw ImportException("The file cannot be opened.")
            input.use {
                BackupFile.read(it, File(app.cacheDir, "import")) { preset, bytes -> graph.impulses.add(bytes, preset.name, preset.id).first }
            }
        }
        if (bundle.isBackup) _openedBackup.value = bundle else controller.addBundle(bundle)
    }

    fun restoreBackup(everything: Boolean) {
        val bundle = _openedBackup.value ?: return
        _openedBackup.value = null
        if (everything) controller.restore(bundle) else controller.addBundle(bundle)
    }

    fun dismissBackup() {
        _openedBackup.value = null
    }

    // endregion

    // region Export

    fun backupName(): String {
        val today = Calendar.getInstance()
        return String.format(Locale.US, "ViperFX backup %1\$tY-%1\$tm-%1\$td%2\$s", today, BackupFile.EXTENSION)
    }

    fun saveBackup(uri: Uri) = work("Saving") {
        onDisk {
            val out = app.contentResolver.openOutputStream(uri, "wt") ?: throw ImportException("The file cannot be written.")
            out.use { BackupFile.write(it, controller.backup(), graph.impulses::file) }
        }
        controller.message("Backup saved")
    }

    /** Writes one of the user's presets to a file and asks where to send it. */
    fun sharePreset(id: String) = work("Preparing") {
        val bundle = controller.bundleOf(id) ?: return@work
        val name = bundle.presets.single().name
        val file = onDisk {
            val folder = File(app.cacheDir, SHARED_FOLDER)
            folder.deleteRecursively()
            folder.mkdirs()
            File(folder, fileName(name) + BackupFile.EXTENSION).also { f -> f.outputStream().use { BackupFile.write(it, bundle, graph.impulses::file) } }
        }
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/octet-stream")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(name, uri)
        _screens.send(Intent.createChooser(send, "Share \"$name\""))
    }

    // endregion

    companion object {
        private const val SHARED_FOLDER = "shared"

        internal fun fileName(name: String): String =
            name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.').take(60).ifEmpty { "Preset" }
    }
}
