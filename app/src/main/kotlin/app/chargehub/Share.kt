package app.chargehub

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream

/** Writes a file and opens the share sheet for it. The next shared file replaces this one. */
fun Context.share(name: String, type: String, write: (OutputStream) -> Unit) {
    val folder = File(cacheDir, "share").apply {
        deleteRecursively()
        mkdirs()
    }
    val file = File(folder, name.replace(Regex("[^\\w.-]+"), "-"))
    file.outputStream().buffered().use(write)
    val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
    val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // The preview in the share sheet reads the file through the clip data.
    send.clipData = ClipData.newRawUri(name, uri)
    startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

fun Context.shareLines(name: String, lines: Sequence<String>) = share(name, "text/csv") { out ->
    out.writer().use { w -> for (line in lines) w.append(line).append('\n') }
}
