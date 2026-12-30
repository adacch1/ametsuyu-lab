package app.chargehub

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.pm.PackageInstaller.SessionParams
import android.content.pm.PackageManager
import android.content.pm.Signature
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

// Finds a new version of the app on GitHub, and installs it. This file needs only the Android SDK, because Ametsuyu Files uses it, too.
// The functions block their thread.

private const val NO_ROOM = "The phone has no room for the update."

/** A version of the app on GitHub. The [news] are in Markdown, and [sha256] belongs to the APK at [url]. */
class Release(val version: String, val news: String, val url: String, val size: Long, val sha256: String)

/** What Android compares before an update. [signer] is the key of an app now, and [signers] also holds its earlier keys. */
data class Identity(val name: String, val code: Long, val signer: String, val signers: Set<String>)

/** Asks GitHub for the latest release at [url]. */
fun askGitHub(url: String): String = open(url) { from -> reach { from.reader().readText() } }

/** Reads the [answer] of GitHub about a release. The APK in each release has the name [file]. */
fun release(answer: String, file: String): Release = try {
    val root = JSONObject(answer)
    val files = root.getJSONArray("assets")
    val apk = (0 until files.length()).map(files::getJSONObject).first { it.getString("name") == file }
    val digest = apk.getString("digest").split(':')
    Release(root.getString("tag_name").removePrefix("v"), root.optString("body"), apk.getString("browser_download_url"), apk.getLong("size"), digest.last())
        .also { require(digest.first() == "sha256") }
} catch (e: JSONException) {
    throw IOException("GitHub sent an answer that this version doesn't understand.", e)
} catch (e: RuntimeException) {
    throw IOException("The latest release on GitHub has no file for this app.", e)
}

/** Whether [version] is higher than the version [than]. Both are numbers with dots. Everything else is no version. */
fun isNewer(version: String, than: String): Boolean {
    val (a, b) = listOf(version, than).map { text -> text.split('.').map { it.toIntOrNull() ?: return false } }
    for (i in 0 until maxOf(a.size, b.size)) a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 }).let { if (it != 0) return it > 0 }
    return false
}

/** Saves the APK of this release as [file]. [progress] gets the part that is there, and can throw to stop the download. */
fun Release.download(file: File, progress: (Float) -> Unit) {
    val folder = file.parentFile!!.apply { mkdirs() }
    // The installer of Android makes a copy.
    if (folder.usableSpace < size * 2) throw IOException(NO_ROOM)
    open(url) { from ->
        file.outputStream().use { to ->
            val buffer = ByteArray(64 * 1024)
            var done = 0L
            while (true) {
                val count = reach { from.read(buffer) }.takeIf { it >= 0 } ?: break
                done += count
                if (done > size) throw IOException("The download is larger than GitHub says.")
                to.write(buffer, 0, count)
                progress(done.toFloat() / size)
            }
        }
    }
}

private fun <T> open(url: String, read: (InputStream) -> T): T {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        // Without this line, Android names the model of the phone.
        connection.setRequestProperty("User-Agent", "Ametsuyu-Lab")
        val code = reach { connection.responseCode }
        if (code != 200) throw IOException("GitHub answered with the error $code. Try again later.")
        return reach { connection.inputStream }.use(read)
    } finally {
        connection.disconnect()
    }
}

/** Runs one step of a connection. Its errors come from the system, and their texts are not for people. */
private fun <T> reach(step: () -> T): T = try {
    step()
} catch (e: IOException) {
    throw IOException("GitHub doesn't answer. Check the internet connection.", e)
}

/**
 * Why the downloaded [file] must not update the [app], or null if everything is right. [itself] is what the file says about itself.
 *
 * Android checks the key, too. This check comes first, so the owner gets a reason that they can read.
 */
fun Release.refusal(file: File, itself: Identity?, app: Identity): String? = when {
    file.length() != size || file.sha256() != sha256 -> "The download is damaged. Try again."
    // The file is complete, so the only reason is a version for a later Android.
    itself == null -> "The update needs a later version of Android."
    itself.name != app.name -> "The download is another app."
    itself.code <= app.code -> "The download is not newer than this version."
    app.signer !in itself.signers -> "The download has another signing key than this app, so Android would refuse it."
    else -> null
}

private fun File.sha256() = inputStream().use { from ->
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    generateSequence { from.read(buffer).takeIf { it >= 0 } }.forEach { digest.update(buffer, 0, it) }
    digest.digest().text()
}

private fun ByteArray.text() = joinToString("") { "%02x".format(it) }

/** The identity of the APK at [file], or of this app. Returns null if the file is no APK. */
fun Context.identity(file: File? = null): Identity? {
    val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
    val info = (if (file == null) packageManager.getPackageInfo(packageName, flags) else packageManager.getPackageArchiveInfo(file.path, flags)) ?: return null
    fun Array<Signature>.keys() = map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).text() }
    val signing = info.signingInfo ?: return null
    // The history ends with the key that the app has now.
    val keys = signing.signingCertificateHistory?.keys() ?: return null
    return Identity(info.packageName, info.longVersionCode, signing.apkContentsSigners.keys().single(), keys.toSet())
}

/** Hands an update of this app to the installer of Android. */
class Installer(private val context: Context) {
    private val installer = context.packageManager.packageInstaller
    private var receiver: BroadcastReceiver? = null

    /** The question of Android that waits for the owner. */
    @Volatile
    private var question: Intent? = null

    /**
     * Installs [file]. Android asks the owner the first time, and after that, it can do without. It ends the app before it installs the
     * update, so only a failure comes back: [onEnd] gets its reason, or null if the owner canceled the update.
     *
     * [check] runs before Android takes over, and can throw to stop the installation. After [cancel], Android refuses the update anyway.
     */
    fun install(file: File, check: () -> Unit, onEnd: (String?) -> Unit) {
        cancel()
        val params = SessionParams(SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            setRequireUserAction(SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val action = "${context.packageName}.UPDATE"
        receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE) == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    question = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    return ask()
                }
                cancel()
                onEnd(reason(intent))
            }
        }.also { context.registerReceiver(it, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED) }
        try {
            val id = installer.createSession(params)
            installer.openSession(id).use { session ->
                session.openWrite("app.apk", 0, file.length()).use { to ->
                    file.inputStream().use { it.copyTo(to) }
                    session.fsync(to)
                }
                // Android writes its answer into this intent, so it has to be mutable.
                val answer = PendingIntent.getBroadcast(context, id, Intent(action).setPackage(context.packageName), PendingIntent.FLAG_MUTABLE)
                check()
                session.commit(answer.intentSender)
            }
        } catch (e: Exception) {
            // Android keeps a copy of the file in the session.
            cancel()
            throw if (e is IOException) IOException(NO_ROOM, e) else e
        }
    }

    /**
     * Opens the question of Android if one waits. Android opens no window for an app in the background, and it keeps an open question in a
     * window of its own. So call this each time the owner comes back to the app.
     */
    fun ask() {
        question?.let(context::startActivity)
    }

    /** Drops an update that still waits for the owner. Returns false if Android is installing one already. */
    @Synchronized
    fun cancel(): Boolean {
        receiver?.let(context::unregisterReceiver)
        receiver = null
        question = null
        // A session can end by itself in the meantime.
        for (session in installer.mySessions) runCatching { installer.abandonSession(session.sessionId) }
        return installer.mySessions.isEmpty()
    }

    private fun reason(intent: Intent): String? {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        // Android can ask Google about the developer of an app before it installs the app.
        when (intent.getIntExtra(PackageInstaller.EXTRA_DEVELOPER_VERIFICATION_FAILURE_REASON, -1)) {
            PackageInstaller.DEVELOPER_VERIFICATION_FAILED_REASON_DEVELOPER_BLOCKED ->
                return "Android blocked the update, because Google doesn't know the developer of this app. The page of the app on GitHub explains what you can do."
            PackageInstaller.DEVELOPER_VERIFICATION_FAILED_REASON_NETWORK_UNAVAILABLE -> return "Android needs an internet connection to check the developer of this app. Try again."
        }
        return when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED -> null
            PackageInstaller.STATUS_FAILURE_STORAGE -> NO_ROOM
            else -> "Android refused the update. $detail"
        }
    }
}
