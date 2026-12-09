package dev.satotek.cellscope.ui.components

import android.content.Intent
import androidx.core.content.FileProvider
import dev.satotek.cellscope.BuildConfig
import dev.satotek.cellscope.R
import java.io.File

internal const val FILE_AUTHORITY = "${BuildConfig.APPLICATION_ID}.files"

/** Sends several files in one share sheet; one file still goes out as a plain single send. */
internal fun shareFiles(context: android.content.Context, files: List<File>, mime: String) {
    if (files.isEmpty()) return
    val uris = ArrayList(files.map { FileProvider.getUriForFile(context, FILE_AUTHORITY, it) })
    val send = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    }
    send.type = mime
    send.clipData = android.content.ClipData.newUri(context.contentResolver, files[0].name, uris[0]).apply {
        uris.drop(1).forEach { addItem(android.content.ClipData.Item(it)) }
    }
    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, context.getString(R.string.share)))
}
