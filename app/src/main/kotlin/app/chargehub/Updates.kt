package app.chargehub

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

/** The page of the app on GitHub. */
const val PAGE = "https://github.com/adacch1/ametsuyu-lab"
private const val LATEST = "https://api.github.com/repos/adacch1/ametsuyu-lab/releases/latest"
private const val APK = "Ametsuyu-Lab.apk"
private const val DAY_MS = 24 * 3_600_000L

/** What the app knows about its next version. */
data class Update(
    /** The latest version on GitHub, if it is newer than this app. */
    val release: Release? = null,
    /** The time of the last answer from GitHub, or zero. */
    val checked: Long = 0,
    val step: Step? = null,
    /** The part of the download that is there. */
    val progress: Float = 0f,
    /** Why the last step failed. */
    val problem: String? = null,
) {
    enum class Step { CHECK, DOWNLOAD, INSTALL }
}

/** Whether the last look for an update is a day old. A clock that somebody set back must not stop the app from looking. */
fun isDue(checked: Long, now: Long) = now - checked !in 0 until DAY_MS

/** What must not stop halfway, or null. An update ends the app for a moment. */
fun unfinished(flash: Flash?, recording: Recording?, pictures: Map<String, Float>): String? = when {
    flash?.ended == false -> "the firmware update of your charger"
    recording != null -> "your recording"
    pictures.isNotEmpty() -> "the picture on its way to your device"
    else -> null
}

/** Finds new versions of the app on GitHub, and installs them when the owner wants it. */
class Updates(private val context: Context, private val scope: CoroutineScope, private val log: (String) -> Unit, private val unfinished: () -> String?) {
    private val prefs = context.hubPrefs
    private val installer = Installer(context)
    private var job: Job? = null

    // The answer of GitHub stays, so the app offers the update after a restart, too.
    val state = MutableStateFlow(Update(prefs.getString("release", null)?.let(::newer), prefs.getLong("checked", 0)))

    private fun newer(answer: String) = runCatching { release(answer, APK) }.getOrNull()?.takeIf { isNewer(it.version, BuildConfig.VERSION_NAME) }

    /** Looks for a new version once a day. If GitHub is out of reach, nobody needs to know. */
    fun daily() {
        if (isDue(state.value.checked, System.currentTimeMillis())) check(quiet = true)
    }

    fun check(quiet: Boolean = false) = step(Update.Step.CHECK, quiet) { look() }

    private fun look() {
        val answer = askGitHub(LATEST)
        val now = System.currentTimeMillis()
        // This answer counts, even if its release has no file for the app any more.
        prefs.edit().putString("release", answer).putLong("checked", now).apply()
        state.update { it.copy(release = newer(answer), checked = now) }
        log("GitHub has version ${release(answer, APK).version}")
    }

    /** Downloads the new version, checks it, and hands it to Android. */
    fun start() = step(Update.Step.DOWNLOAD) { job ->
        // Somebody can have replaced the release since the last look. Without an answer, the stored one has to do.
        runCatching(::look)
        val release = state.value.release ?: throw IOException("GitHub doesn't offer this update any more.")
        val file = file(context)
        val app = context.identity() ?: throw IOException("Android doesn't tell the signing key of this app.")
        // The download is there already if the owner canceled the installation.
        if (release.refusal(file, context.identity(file), app) != null) release.download(file) { part ->
            state.update {
                job.ensureActive()
                it.copy(progress = part)
            }
        }
        release.refusal(file, context.identity(file), app)?.let { reason ->
            file.delete()
            throw IOException(reason)
        }
        // Something can start during the download.
        unfinished()?.let { throw IOException("The update has to wait for $it.") }
        state.update {
            job.ensureActive()
            it.copy(step = Update.Step.INSTALL)
        }
        log("Version ${release.version} is ready to install")
        prefs.edit().putString("updating", release.version).commit()
        installer.install(file, job::ensureActive) { reason ->
            if (reason != null) log(reason)
            state.update { it.copy(step = null, problem = reason) }
        }
    }

    fun cancel() {
        job?.cancel()
        installer.cancel()
        state.update { it.copy(step = null) }
    }

    /** Whether no update can end the app. What must not stop halfway asks this after its own start, because [start] looks for it, too. */
    fun rest() = state.value.step.let { it == null || it == Update.Step.CHECK } && installer.cancel()

    /** Asks the owner again if Android still waits for the answer. */
    fun ask() = installer.ask()

    /** Runs one step after the other. A [quiet] one reports a failure only to the log. */
    private fun step(step: Update.Step, quiet: Boolean = false, block: (Job) -> Unit) {
        if (state.value.step != null) return
        state.update { it.copy(step = step, progress = 0f, problem = null) }
        val before = job
        job = scope.launch(Dispatchers.IO) {
            val me = coroutineContext[Job]!!
            // A canceled download can still write into the file.
            before?.join()
            try {
                block(me)
                state.update { if (it.step == Update.Step.INSTALL) it else it.copy(step = null) }
            } catch (e: Exception) {
                // After the owner canceled the step, its error means nothing.
                me.ensureActive()
                log("Update: ${e.message}")
                state.update { it.copy(step = null, problem = e.message.takeIf { !quiet }) }
            }
        }
    }

    companion object {
        private fun file(context: Context) = File(context.cacheDir, "update/$APK")

        /** Cleans up after an update. Returns the version if the update came from the app itself. */
        fun finish(context: Context): String? {
            file(context).delete()
            val prefs = context.hubPrefs
            val version = prefs.getString("updating", null)
            prefs.edit().remove("updating").apply()
            return version?.takeIf { it == BuildConfig.VERSION_NAME }
        }

        /** The news of this version, once after each update. Nobody needs them after the first installation. */
        fun news(context: Context): String? {
            val prefs = context.hubPrefs
            if (prefs.getString("seen", null) == BuildConfig.VERSION_NAME) return null
            prefs.edit().putString("seen", BuildConfig.VERSION_NAME).apply()
            return context.packageManager.getPackageInfo(context.packageName, 0).run { BuildConfig.NEWS.takeIf { firstInstallTime != lastUpdateTime } }
        }
    }
}
