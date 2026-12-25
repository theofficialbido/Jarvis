package app.jarvis.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import app.jarvis.BuildConfig
import app.jarvis.JarvisApp
import app.jarvis.notify.Notifs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/** What the Settings screen and the update prompt show. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val at: Long) : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val done: Long, val total: Long) : UpdateState
    data class Installing(val release: Release) : UpdateState
    data class NeedsPermission(val release: Release) : UpdateState
    /** [updating] is false when only the check failed, which does not need a dialog. */
    data class Failed(val message: String, val updating: Boolean = false) : UpdateState
}

/** Checks GitHub Releases for a newer Jarvis, downloads it, verifies it is signed like this install, and installs it. */
object Updater {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state

    private const val API = "https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest"

    /** Set while an update is downloaded and handed to Android, so a second tap or a background check can't get in between. */
    private val updating = AtomicBoolean(false)

    /** Loads a previously found update, if it is still newer and not skipped, so the prompt shows after a restart. */
    fun restore(app: JarvisApp) {
        if (_state.value != UpdateState.Idle) return
        val r = app.settings.availableUpdate?.let { Release.fromJson(it) } ?: return
        if (Versions.isNewer(r.version, BuildConfig.VERSION_NAME)) _state.value = UpdateState.Available(r)
        else app.settings.availableUpdate = null
    }

    /** Fetches the latest release. [notify] posts a notification the first time a version is seen (background checks). */
    suspend fun check(app: JarvisApp, notify: Boolean = false): UpdateState = withContext(Dispatchers.IO) {
        if (updating.get()) return@withContext _state.value
        _state.value = UpdateState.Checking
        val result: UpdateState = try {
            val c = open(API).apply { setRequestProperty("Accept", "application/vnd.github+json") }
            try {
                when (c.responseCode) {
                    200 -> {
                        val release = Release.parse(readLimited(c.inputStream))
                        app.settings.lastUpdateCheck = System.currentTimeMillis()
                        if (release != null && Versions.isNewer(release.version, BuildConfig.VERSION_NAME)) {
                            val isNew = app.settings.availableUpdate?.let { Release.fromJson(it)?.version } != release.version
                            app.settings.availableUpdate = release.toJson()
                            if (notify && isNew && app.settings.skippedVersion != release.version) Notifs.postUpdate(app, release.version)
                            UpdateState.Available(release)
                        } else {
                            app.settings.availableUpdate = null
                            UpdateState.UpToDate(app.settings.lastUpdateCheck)
                        }
                    }
                    404 -> { app.settings.lastUpdateCheck = System.currentTimeMillis(); UpdateState.UpToDate(app.settings.lastUpdateCheck) }
                    403, 429 -> UpdateState.Failed("GitHub is limiting requests right now. Try again later.")
                    else -> UpdateState.Failed("GitHub answered ${c.responseCode}.")
                }
            } finally { c.disconnect() }
        } catch (e: Exception) {
            UpdateState.Failed("Could not reach GitHub. Check your connection.")
        }
        if (!updating.get()) _state.value = result
        result
    }

    /** Downloads, verifies and installs [r]. Progress and errors are published through [state]. */
    suspend fun downloadAndInstall(app: JarvisApp, r: Release) = withContext(Dispatchers.IO) {
        if (!app.packageManager.canRequestPackageInstalls()) {
            _state.value = UpdateState.NeedsPermission(r)
            return@withContext
        }
        if (!updating.compareAndSet(false, true)) return@withContext
        val file = File(app.cacheDir, "update/jarvis.apk")
        try {
            file.parentFile!!.apply { listFiles()?.forEach { it.delete() }; mkdirs() }
            _state.value = UpdateState.Downloading(r, 0, r.apkSize)
            download(r, file)
            verify(app, file)?.let { _state.value = UpdateState.Failed(it, updating = true); file.delete(); return@withContext }
            _state.value = UpdateState.Installing(r)
            install(app, file)
        } catch (e: Exception) {
            file.delete()
            _state.value = UpdateState.Failed("Update failed: ${e.message ?: "download error"}", updating = true)
        } finally {
            updating.set(false)
        }
    }

    /** Opens the system screen where the user allows Jarvis to install apps. */
    fun openInstallPermission(ctx: Context) {
        ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun skip(app: JarvisApp, r: Release) {
        app.settings.skippedVersion = r.version
        _state.value = UpdateState.Idle
    }

    fun dismiss() {
        val s = _state.value
        if (s is UpdateState.Failed || s is UpdateState.NeedsPermission) _state.value = UpdateState.Idle
        // Android does not always report back when its install screen is left, so the update is offered again.
        else if (s is UpdateState.Installing) _state.value = UpdateState.Available(s.release)
    }

    internal fun reportInstall(ok: Boolean, message: String?) {
        _state.value = if (ok) UpdateState.Idle else UpdateState.Failed(message ?: "The installer stopped.", updating = true)
    }

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000; readTimeout = 30_000; instanceFollowRedirects = true
        setRequestProperty("User-Agent", "Jarvis-Android/${BuildConfig.VERSION_NAME}")
    }

    /** The text of an answer from GitHub, which is a few kilobytes; anything over a megabyte is refused. */
    private fun readLimited(input: InputStream): String = input.use {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = it.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > 1024 * 1024) error("answer too large")
        }
        out.toString("UTF-8")
    }

    private fun download(r: Release, out: File) {
        // GitHub redirects release assets to another host (https to https); follow by hand so headers stay simple.
        var url = r.apkUrl
        if (!url.startsWith("https://")) error("insecure address")
        var conn: HttpURLConnection? = null
        for (hop in 0..6) {
            val c = open(url).apply { instanceFollowRedirects = false }
            val code = c.responseCode
            if (code in 300..399) {
                val next = URL(URL(url), c.getHeaderField("Location") ?: error("bad redirect")).toString()
                c.disconnect()
                if (!next.startsWith("https://")) error("insecure redirect")
                url = next
            } else { conn = c; break }
        }
        if (conn == null) error("too many redirects")
        try {
            if (conn.responseCode != 200) error("download answered ${conn.responseCode}")
            val total = r.apkSize.takeIf { it > 0 } ?: conn.contentLengthLong
            var done = 0L
            var lastPublished = 0L
            conn.inputStream.use { input ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n); done += n
                        if (done > (if (r.apkSize > 0) r.apkSize else Release.MAX_APK)) error("the file is larger than expected")
                        if (done - lastPublished > 256 * 1024) { lastPublished = done; _state.value = UpdateState.Downloading(r, done, total) }
                    }
                }
            }
            if (r.apkSize > 0 && out.length() != r.apkSize) error("downloaded ${out.length()} bytes, expected ${r.apkSize}")
        } finally { conn.disconnect() }
    }

    /** Returns an error message, or null when the APK is this package and signed with the same certificate as the installed app. */
    private fun verify(ctx: Context, apk: File): String? {
        val pm = ctx.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(apk.path, flags) ?: return "The downloaded file is not a valid app."
        if (archive.packageName != ctx.packageName) return "The downloaded file is a different app. Update cancelled."
        val installed = pm.getPackageInfo(ctx.packageName, flags)
        val a = signers(archive); val b = signers(installed)
        if (a.isEmpty() || a.intersect(b).isEmpty()) return "The update is not signed with the same key as this app. Update cancelled."
        return null
    }

    private fun signers(p: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= 28) {
            val info = p.signingInfo ?: return emptySet()
            if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
        } else @Suppress("DEPRECATION") p.signatures
        return sigs?.map { java.security.MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { b -> "%02x".format(b) } }?.toSet() ?: emptySet()
    }

    private fun install(ctx: Context, apk: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(ctx.packageName) }
        val id = installer.createSession(params)
        installer.openSession(id).use { s ->
            apk.inputStream().use { i -> s.openWrite("jarvis.apk", 0, apk.length()).use { o -> i.copyTo(o); s.fsync(o) } }
            val pi = PendingIntent.getBroadcast(
                ctx, id, Intent(ctx, InstallReceiver::class.java).setPackage(ctx.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            s.commit(pi.intentSender)
        }
    }
}
