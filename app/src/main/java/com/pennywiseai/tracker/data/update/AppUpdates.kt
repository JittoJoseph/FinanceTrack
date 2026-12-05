package com.pennywiseai.tracker.data.update

import android.app.DownloadManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Environment
import com.pennywiseai.tracker.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/** A published version of the app: what the updater found on the release page. */
data class AppRelease(val version: String, val apkUrl: String, val apkSize: Long, val pageUrl: String)

sealed interface UpdateState {
    data object None : UpdateState
    data class Available(val release: AppRelease) : UpdateState
    data class Downloading(val release: AppRelease, val progress: Float) : UpdateState
    data class Installing(val release: AppRelease) : UpdateState
    data class Failed(val release: AppRelease) : UpdateState
}

/**
 * Finds, downloads and installs new versions, published as GitHub releases of this
 * app's repository ([BuildConfig.UPDATE_REPO]) with the signed APK attached.
 *
 * Kept cheap: a check runs at most every [CHECK_INTERVAL_MS] (unless asked), and sends
 * the last reply's ETag, so "nothing new" is a tiny 304 that doesn't count against
 * GitHub's rate limit. The download goes through the system DownloadManager (resumes
 * over a dropped connection, shows its own progress, no storage permission: it lands in
 * the app's own folder), and the install through PackageInstaller — Android checks the
 * update is signed with the installed app's key and asks the user to confirm.
 */
@Singleton
class AppUpdates @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val prefs = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private var watcher: Job? = null

    private val _state = MutableStateFlow<UpdateState>(UpdateState.None)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    init {
        // A newer version found by an earlier check (or the background worker) shows at once.
        storedRelease()?.takeIf { isNewer(it.version, BuildConfig.VERSION_NAME) }?.let { release ->
            _state.value = UpdateState.Available(release)
            val id = prefs.getLong(KEY_DOWNLOAD_ID, -1L)
            if (id != -1L && prefs.getString(KEY_DOWNLOAD_VERSION, null) == release.version) watchDownload(id, release)
        }
    }

    /**
     * Looks for a newer release; returns it when there is one. Skipped (returning the
     * last known one) when the last check was recent, unless [force].
     */
    suspend fun check(force: Boolean = false): AppRelease? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong(KEY_LAST_CHECK, 0L) < CHECK_INTERVAL_MS) {
            return@withContext storedRelease()?.takeIf { isNewer(it.version, BuildConfig.VERSION_NAME) }
        }
        val release = runCatching { fetchLatest() }.getOrNull()
        prefs.edit().putLong(KEY_LAST_CHECK, now).apply()
        val newer = (release ?: storedRelease())?.takeIf { isNewer(it.version, BuildConfig.VERSION_NAME) }
        if (newer != null && _state.value !is UpdateState.Downloading && _state.value !is UpdateState.Installing) {
            _state.value = UpdateState.Available(newer)
        } else if (newer == null) {
            _state.value = UpdateState.None
        }
        newer
    }

    private fun fetchLatest(): AppRelease? {
        val connection = URL("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
            .openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "FinanceTrack-updater")
            prefs.getString(KEY_ETAG, null)?.let { connection.setRequestProperty("If-None-Match", it) }
            return when (connection.responseCode) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> storedRelease()
                HttpURLConnection.HTTP_OK -> {
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    val release = parseRelease(json.parseToJsonElement(body).jsonObject) ?: return null
                    prefs.edit()
                        .putString(KEY_ETAG, connection.getHeaderField("ETag"))
                        .putString(KEY_VERSION, release.version)
                        .putString(KEY_APK_URL, release.apkUrl)
                        .putLong(KEY_APK_SIZE, release.apkSize)
                        .putString(KEY_PAGE_URL, release.pageUrl)
                        .apply()
                    release
                }
                else -> null
            }
        } finally {
            connection.disconnect()
        }
    }

    /** Starts downloading [release]'s APK; installs it when the download completes. */
    fun download(release: AppRelease) {
        val manager = context.getSystemService(DownloadManager::class.java) ?: return
        val fileName = "FinanceTrack-${release.version}.apk"
        File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), fileName).delete()
        val request = DownloadManager.Request(Uri.parse(release.apkUrl))
            .setTitle("FinanceTrack ${release.version}")
            .setMimeType(APK_MIME)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, fileName)
            .setAllowedOverMetered(true)
        val id = manager.enqueue(request)
        prefs.edit().putLong(KEY_DOWNLOAD_ID, id).putString(KEY_DOWNLOAD_VERSION, release.version).apply()
        watchDownload(id, release)
    }

    private fun watchDownload(id: Long, release: AppRelease) {
        watcher?.cancel()
        watcher = scope.launch {
            val manager = context.getSystemService(DownloadManager::class.java) ?: return@launch
            _state.value = UpdateState.Downloading(release, 0f)
            while (isActive) {
                val (status, done, total) = manager.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                    if (!c.moveToFirst()) return@use null
                    Triple(
                        c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                        c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                        c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                    )
                } ?: Triple(DownloadManager.STATUS_FAILED, 0L, 0L)
                when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        install(manager, id, release)
                        return@launch
                    }
                    DownloadManager.STATUS_FAILED -> {
                        prefs.edit().remove(KEY_DOWNLOAD_ID).apply()
                        _state.value = UpdateState.Failed(release)
                        return@launch
                    }
                    else -> {
                        val size = if (total > 0) total else release.apkSize
                        _state.value = UpdateState.Downloading(release, if (size > 0) (done.toFloat() / size).coerceIn(0f, 1f) else 0f)
                    }
                }
                delay(PROGRESS_POLL_MS)
            }
        }
    }

    private fun install(manager: DownloadManager, downloadId: Long, release: AppRelease) {
        _state.value = UpdateState.Installing(release)
        runCatching {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // Once this app installed itself, later updates can go without a prompt.
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                manager.openDownloadedFile(downloadId).use { pfd ->
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
                        session.openWrite("base.apk", 0, pfd.statSize.takeIf { it > 0 } ?: -1).use { out ->
                            input.copyTo(out)
                            session.fsync(out)
                        }
                    }
                }
                val callback = PendingIntent.getBroadcast(
                    context,
                    sessionId,
                    Intent(context, UpdateInstallReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                session.commit(callback.intentSender)
            }
            prefs.edit().remove(KEY_DOWNLOAD_ID).apply()
        }.onFailure {
            _state.value = UpdateState.Failed(release)
        }
    }

    /** The installer gave up (user cancelled, or the APK didn't verify): offer it again. */
    internal fun installFailed() {
        storedRelease()?.let { _state.value = UpdateState.Failed(it) }
    }

    private fun storedRelease(): AppRelease? {
        val version = prefs.getString(KEY_VERSION, null) ?: return null
        val url = prefs.getString(KEY_APK_URL, null) ?: return null
        return AppRelease(version, url, prefs.getLong(KEY_APK_SIZE, 0L), prefs.getString(KEY_PAGE_URL, null).orEmpty())
    }

    companion object {
        const val APK_MIME = "application/vnd.android.package-archive"
        private const val CHECK_INTERVAL_MS = 12L * 60 * 60 * 1000
        private const val PROGRESS_POLL_MS = 400L
        private const val KEY_LAST_CHECK = "last_check"
        private const val KEY_ETAG = "etag"
        private const val KEY_VERSION = "version"
        private const val KEY_APK_URL = "apk_url"
        private const val KEY_APK_SIZE = "apk_size"
        private const val KEY_PAGE_URL = "page_url"
        private const val KEY_DOWNLOAD_ID = "download_id"
        private const val KEY_DOWNLOAD_VERSION = "download_version"

        /** The newest release's APK asset; null when the release has none. */
        internal fun parseRelease(root: JsonObject): AppRelease? {
            if (root["draft"]?.jsonPrimitive?.content == "true" || root["prerelease"]?.jsonPrimitive?.content == "true") return null
            val tag = root["tag_name"]?.jsonPrimitive?.content ?: return null
            val asset = root["assets"]?.jsonArray?.map { it.jsonObject }
                ?.firstOrNull { it["name"]?.jsonPrimitive?.content?.endsWith(".apk", ignoreCase = true) == true }
                ?: return null
            return AppRelease(
                version = tag.removePrefix("v").removePrefix("V"),
                apkUrl = asset["browser_download_url"]?.jsonPrimitive?.content ?: return null,
                apkSize = asset["size"]?.jsonPrimitive?.longOrNull ?: 0L,
                pageUrl = root["html_url"]?.jsonPrimitive?.content.orEmpty(),
            )
        }

        /** Whether [candidate] is a later version than [current], comparing numeric parts ("2.10.0" > "2.9.3"). */
        internal fun isNewer(candidate: String, current: String): Boolean {
            fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val a = parts(candidate)
            val b = parts(current)
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }
}
