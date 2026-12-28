package dev.satotek.cellscope.data.backup

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipInputStream

/** Where automatic backups go. Files are named by the id [create] returned. */
interface BackupFolder {
    fun create(name: String): String
    fun openOutput(id: String): OutputStream
    fun openInput(id: String): InputStream
    fun delete(id: String)
}

/**
 * Writes a backup into a folder of the user's choice once a week and keeps the last [KEEP].
 *
 * It only ever deletes files it wrote itself, and older ones only after the new one reads back
 * whole: the folder may be shared with another phone, or hold archives saved by hand.
 *
 * Its [prefs] are not the settings, which travel in backups: a folder permission belongs to this
 * installation, and one restored elsewhere would look switched on and never work.
 */
class AutoBackup(
    private val prefs: SharedPreferences,
    private val clock: () -> Long,
    private val openFolder: (String) -> BackupFolder,
    private val export: suspend (OutputStream, MeasurementBackupMode) -> Unit,
) {
    data class State(
        /** The folder as a tree URI; null while automatic backup is off. */
        val folder: String? = null,
        val mode: MeasurementBackupMode = MeasurementBackupMode.SESSIONS_ONLY,
        val lastSuccessAt: Long? = null,
        /** Why the latest attempt failed; null once one works. */
        val error: String? = null,
        val running: Boolean = false,
    )

    private val _state = MutableStateFlow(
        State(
            folder = prefs.getString(KEY_FOLDER, null),
            mode = MeasurementBackupMode.entries.firstOrNull { it.name == prefs.getString(KEY_MODE, null) }
                ?: MeasurementBackupMode.SESSIONS_ONLY,
            lastSuccessAt = prefs.getLong(KEY_LAST, 0L).takeIf { it > 0 },
            error = prefs.getString(KEY_ERROR, null),
        ),
    )
    val state: StateFlow<State> = _state.asStateFlow()

    private val running = Mutex()

    fun setFolder(folder: String?) {
        if (folder == _state.value.folder) return
        // Files in the folder left behind stay there; without its permission they are out of reach.
        prefs.edit {
            putString(KEY_FOLDER, folder)
            remove(KEY_FILES)
            remove(KEY_UNFINISHED)
            remove(KEY_LAST)
            remove(KEY_ERROR)
        }
        _state.update { it.copy(folder = folder, lastSuccessAt = null, error = null) }
    }

    fun setMode(mode: MeasurementBackupMode) {
        prefs.edit { putString(KEY_MODE, mode.name) }
        _state.update { it.copy(mode = mode) }
    }

    suspend fun runIfDue() {
        val last = _state.value.lastSuccessAt
        // A clock set back would otherwise put the next backup off until it catches up.
        if (last == null || clock() - last !in 0 until INTERVAL_MS) run()
    }

    suspend fun run() {
        val target = _state.value.folder ?: return
        if (!running.tryLock()) return
        _state.update { it.copy(running = true) }
        try {
            write(openFolder(target))
            val now = clock()
            if (_state.value.folder == target) {
                prefs.edit {
                    putLong(KEY_LAST, now)
                    remove(KEY_ERROR)
                }
                _state.update { it.copy(lastSuccessAt = now, error = null) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val why = e.message ?: e.javaClass.simpleName
            if (_state.value.folder == target) {
                prefs.edit { putString(KEY_ERROR, why) }
                _state.update { it.copy(error = why) }
            }
        } finally {
            _state.update { it.copy(running = false) }
            running.unlock()
        }
    }

    private suspend fun write(folder: BackupFolder) {
        // Noted before writing, so that one cut short by the process dying is removed next time.
        prefs.getString(KEY_UNFINISHED, null)?.let { discard(folder, it) }
        val id = folder.create("$NAME_PREFIX${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(clock()))}.zip")
        prefs.edit(commit = true) { putString(KEY_UNFINISHED, id) }
        try {
            folder.openOutput(id).use { export(it, _state.value.mode) }
            verify(folder.openInput(id))
        } catch (e: Throwable) {
            discard(folder, id)
            throw e
        }
        val files = files() + id
        prefs.edit {
            putString(KEY_FILES, files.takeLast(KEEP).joinToString("\n"))
            remove(KEY_UNFINISHED)
        }
        files.dropLast(KEEP).forEach { discard(folder, it) }
    }

    private fun files(): List<String> = prefs.getString(KEY_FILES, null)?.split('\n').orEmpty()

    /** The user may have moved or deleted it already. */
    private fun discard(folder: BackupFolder, id: String) {
        val _ = runCatching { folder.delete(id) }
        if (prefs.getString(KEY_UNFINISHED, null) == id) prefs.edit { remove(KEY_UNFINISHED) }
    }

    /** Reads every entry, which checks its CRC; the manifest is written last. */
    private fun verify(input: InputStream) = ZipInputStream(input.buffered()).use { zip ->
        val buffer = ByteArray(64 * 1024)
        var complete = false
        while (true) {
            val entry = zip.nextEntry ?: break
            while (zip.read(buffer) >= 0) Unit
            if (entry.name == "manifest.json") complete = true
        }
        if (!complete) throw IOException("The backup did not read back whole")
    }

    companion object {
        const val PREFS_NAME = "auto_backup"
        const val KEEP = 3
        const val INTERVAL_MS = 7 * 24 * 3_600_000L
        private const val NAME_PREFIX = "cellscope-auto-"

        private const val KEY_FOLDER = "folder"
        private const val KEY_MODE = "mode"
        private const val KEY_LAST = "last_success"
        private const val KEY_ERROR = "error"
        private const val KEY_FILES = "files"
        private const val KEY_UNFINISHED = "unfinished"
    }
}
