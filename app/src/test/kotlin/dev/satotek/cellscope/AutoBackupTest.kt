package dev.satotek.cellscope

import android.content.Context
import dev.satotek.cellscope.data.backup.AutoBackup
import dev.satotek.cellscope.data.backup.BackupFolder
import dev.satotek.cellscope.data.backup.MeasurementBackupMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class AutoBackupTest {
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("auto_backup_test", Context.MODE_PRIVATE)
    private var now = 1_800_000_000_000L
    private val files = LinkedHashMap<String, ByteArray>()
    private var write: (OutputStream) -> Unit = ::archive

    private val folder = object : BackupFolder {
        override fun create(name: String) = name.also { files[it] = ByteArray(0) }
        override fun openOutput(id: String): OutputStream = object : ByteArrayOutputStream() {
            override fun close() {
                files[id] = toByteArray()
            }
        }
        override fun openInput(id: String): InputStream = ByteArrayInputStream(files.getValue(id))
        override fun delete(id: String) {
            files.remove(id) ?: throw IOException("gone")
        }
    }

    private fun backup() = AutoBackup(prefs, { now }, { folder }, { out, _ -> write(out) })

    private fun archive(out: OutputStream) = ZipOutputStream(out).use {
        it.putNextEntry(ZipEntry("manifest.json"))
        it.write("{}".toByteArray())
    }

    @Test fun keepsTheLastThreeAndNothingElseIsTouched() = runBlocking {
        files["cellscope-auto-20200101-000000.zip"] = ByteArray(1) // another phone's
        val b = backup()
        b.setFolder("tree")
        repeat(5) {
            b.runIfDue()
            now += AutoBackup.INTERVAL_MS
        }
        assertEquals(4, files.size)
        assertNotNull(files["cellscope-auto-20200101-000000.zip"])
        assertNull(b.state.value.error)
    }

    @Test fun waitsAWeekAfterASuccessButNotAfterAFailure() = runBlocking {
        val b = backup()
        b.setFolder("tree")
        write = { throw IOException("disk full") }
        b.runIfDue()
        assertEquals("disk full", b.state.value.error)
        assertEquals(0, files.size)

        write = ::archive
        now += 24 * 3_600_000L
        b.runIfDue()
        assertNull(b.state.value.error)
        now += 24 * 3_600_000L
        b.runIfDue()
        assertEquals(1, files.size)
        // What it knows survives a restart.
        assertEquals(b.state.value, backup().state.value)
    }

    @Test fun anIncompleteArchiveReplacesNothing() = runBlocking {
        val b = backup()
        b.setFolder("tree")
        repeat(3) {
            b.run()
            now += 1_000L
        }
        val before = files.keys.toList()
        write = { out ->
            val whole = ByteArrayOutputStream().also(::archive).toByteArray()
            out.write(whole, 0, 20)
        }
        b.run()
        assertNotNull(b.state.value.error)
        assertEquals(before, files.keys.toList())
    }

    @Test fun aFileLeftByAKilledProcessIsRemovedNextTime() = runBlocking {
        prefs.edit().putString("folder", "tree").putString("unfinished", "half.zip").commit()
        files["half.zip"] = ByteArray(5)
        backup().run()
        assertEquals(1, files.size)
        assertNull(files["half.zip"])
    }

    @Test fun aStoppedJobLeavesNoFileAndNoError() = runBlocking {
        val b = backup()
        b.setFolder("tree")
        write = { throw CancellationException() }
        runCatching { b.run() }
        assertEquals(0, files.size)
        assertNull(b.state.value.error)
        assertEquals(false, b.state.value.running)
    }

    @Test fun doesNothingWhileOff() = runBlocking {
        val b = backup()
        b.setMode(MeasurementBackupMode.ALL)
        b.runIfDue()
        assertEquals(0, files.size)
        assertEquals(MeasurementBackupMode.ALL, backup().state.value.mode)
    }
}
