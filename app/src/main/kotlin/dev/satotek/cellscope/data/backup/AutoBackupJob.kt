package dev.satotek.cellscope.data.backup

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import dev.satotek.cellscope.CellScopeApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream

/** Looks once a day, while charging, whether the weekly backup is due; a failed one so gets another try the next day. */
class AutoBackupJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val backup = (application as CellScopeApp).dependencies.autoBackup
        work = CoroutineScope(Dispatchers.IO).launch {
            backup.runIfDue()
            backup.state.value.error?.let { Log.w(TAG, "automatic backup failed: $it") }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }

    companion object {
        private const val TAG = "CellScope:backup"
        private const val JOB_ID = 1
        private const val CHECK_MS = 24 * 3_600_000L

        /** Also called at every start: a force stop drops the app's jobs. */
        fun schedule(context: Context, enabled: Boolean) {
            val jobs = context.getSystemService(JobScheduler::class.java) ?: return
            if (!enabled) {
                jobs.cancel(JOB_ID)
                return
            }
            // Scheduling again would start the day over, and an app opened daily would never get there.
            if (jobs.getPendingJob(JOB_ID) != null) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, AutoBackupJob::class.java))
                .setPeriodic(CHECK_MS)
                .setRequiresCharging(true)
                .setPersisted(true)
                .build()
            if (jobs.schedule(job) != JobScheduler.RESULT_SUCCESS) Log.w(TAG, "automatic backup not scheduled")
        }
    }
}

/** A folder picked with the system's folder picker. */
class DocumentTreeFolder(context: Context, tree: String) : BackupFolder {
    private val resolver = context.contentResolver
    private val tree = Uri.parse(tree)

    override fun create(name: String): String {
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        return DocumentsContract.createDocument(resolver, parent, BackupArchive.MIME, name)?.toString() ?: throw FileNotFoundException(name)
    }

    override fun openOutput(id: String): OutputStream = resolver.openOutputStream(Uri.parse(id), "w") ?: throw FileNotFoundException(id)

    override fun openInput(id: String): InputStream = resolver.openInputStream(Uri.parse(id)) ?: throw FileNotFoundException(id)

    override fun delete(id: String) {
        DocumentsContract.deleteDocument(resolver, Uri.parse(id))
    }
}
