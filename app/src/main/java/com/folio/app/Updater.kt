package com.folio.app

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(
    val version: String,
    val title: String,
    val notes: String,
    val apkUrl: String,
    val size: Long
)

sealed interface UpdateState {
    object Idle : UpdateState
    object Checking : UpdateState
    object UpToDate : UpdateState
    class CheckFailed(val message: String) : UpdateState
    class Available(val info: ReleaseInfo) : UpdateState
    class Downloading(val info: ReleaseInfo, val progress: Int) : UpdateState
    class NeedsPermission(val info: ReleaseInfo) : UpdateState
    class ReadyToInstall(val info: ReleaseInfo) : UpdateState
    class DownloadFailed(val info: ReleaseInfo, val message: String) : UpdateState
}

/**
 * Checks GitHub Releases for a newer Folio APK, downloads it with Android's
 * DownloadManager and hands it to the system package installer.
 */
class UpdateController(context: Context) {

    private val ctx: Context = context.applicationContext
    private val prefs = ctx.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var checkJob: Job? = null
    private var pollJob: Job? = null

    var state by mutableStateOf<UpdateState>(UpdateState.Idle)
        private set
    var dialogVisible by mutableStateOf(false)
        private set

    val currentVersion: String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "1.0"
    } catch (e: Exception) {
        "1.0"
    }

    companion object {
        private const val LATEST_URL = "https://api.github.com/repos/Tombytee/Folio/releases/latest"
        private const val AUTO_CHECK_INTERVAL_MS = 60L * 60L * 1000L
        private const val APK_MIME = "application/vnd.android.package-archive"

        fun isNewer(remote: String, local: String): Boolean {
            fun parts(v: String): List<Int> =
                v.split('.', '-', '+').map { it.takeWhile { c -> c.isDigit() }.toIntOrNull() ?: 0 }
            val r = parts(remote)
            val l = parts(local)
            for (i in 0 until maxOf(r.size, l.size)) {
                val x = r.getOrElse(i) { 0 }
                val y = l.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }

    // ------------------------------------------------------------------ checking

    /** Called once on app start. Skips if we already checked within the last hour. */
    fun autoCheck() {
        val last = prefs.getLong("last_check", 0L)
        if (System.currentTimeMillis() - last < AUTO_CHECK_INTERVAL_MS) return
        check(manual = false)
    }

    fun check(manual: Boolean) {
        when (state) {
            is UpdateState.Checking -> return
            is UpdateState.Downloading -> { if (manual) dialogVisible = true; return }
            is UpdateState.Available,
            is UpdateState.NeedsPermission,
            is UpdateState.ReadyToInstall,
            is UpdateState.DownloadFailed -> { if (manual) dialogVisible = true; return }
            else -> {}
        }
        checkJob?.cancel()
        state = UpdateState.Checking
        checkJob = scope.launch {
            try {
                val info = fetchLatest()
                prefs.edit().putLong("last_check", System.currentTimeMillis()).apply()
                if (info != null && isNewer(info.version, currentVersion)) {
                    state = UpdateState.Available(info)
                    dialogVisible = true
                } else {
                    state = UpdateState.UpToDate
                    cleanupDownloads()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state = if (manual) {
                    UpdateState.CheckFailed("Couldn't check for updates. Please check your internet connection.")
                } else {
                    UpdateState.Idle
                }
            }
        }
    }

    private suspend fun fetchLatest(): ReleaseInfo? = withContext(Dispatchers.IO) {
        val conn = URL(LATEST_URL).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "Folio-Android")
            val code = conn.responseCode
            if (code == 404) return@withContext null
            if (code != 200) throw IOException("HTTP $code")
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val tag = json.optString("tag_name")
            if (tag.isBlank()) return@withContext null
            val assets = json.optJSONArray("assets") ?: return@withContext null
            var url: String? = null
            var size = 0L
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk", ignoreCase = true)) {
                    url = a.optString("browser_download_url")
                    size = a.optLong("size")
                    break
                }
            }
            val apkUrl = url
            if (apkUrl.isNullOrEmpty()) return@withContext null
            ReleaseInfo(
                version = tag.trim().removePrefix("v").removePrefix("V"),
                title = json.optString("name", tag),
                notes = json.optString("body", "").trim(),
                apkUrl = apkUrl,
                size = size
            )
        } finally {
            conn.disconnect()
        }
    }

    // ------------------------------------------------------------------ downloading

    private fun apkFile(info: ReleaseInfo): File {
        val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: throw IOException("Storage unavailable")
        dir.mkdirs()
        return File(dir, "Folio-${info.version}.apk")
    }

    private fun isValidApk(file: File): Boolean {
        return try {
            val pi = ctx.packageManager.getPackageArchiveInfo(file.path, 0)
            pi != null && pi.packageName == ctx.packageName
        } catch (e: Exception) {
            false
        }
    }

    private fun downloadStatus(id: Long): Int {
        dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
            if (c.moveToFirst()) {
                return c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            }
        }
        return -1
    }

    private fun clearPending() {
        prefs.edit().remove("dl_id").remove("dl_version").apply()
    }

    fun startDownload(info: ReleaseInfo) {
        try {
            val file = apkFile(info)

            // Already downloaded earlier?
            if (file.exists() && file.length() > 0 && isValidApk(file)) {
                state = UpdateState.ReadyToInstall(info)
                install(info)
                return
            }

            // A download for this version may still be running (e.g. app was restarted).
            val existing = prefs.getLong("dl_id", -1L)
            if (existing != -1L) {
                val st = downloadStatus(existing)
                val running = st == DownloadManager.STATUS_RUNNING ||
                    st == DownloadManager.STATUS_PENDING ||
                    st == DownloadManager.STATUS_PAUSED
                if (running && prefs.getString("dl_version", null) == info.version) {
                    state = UpdateState.Downloading(info, -1)
                    dialogVisible = true
                    poll(info, existing)
                    return
                }
                dm.remove(existing)
                clearPending()
            }

            file.delete()
            val request = DownloadManager.Request(Uri.parse(info.apkUrl))
                .setTitle("Folio ${info.version}")
                .setDescription("Downloading update")
                .setMimeType(APK_MIME)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(true)
                .setDestinationInExternalFilesDir(ctx, Environment.DIRECTORY_DOWNLOADS, file.name)
            val id = dm.enqueue(request)
            prefs.edit().putLong("dl_id", id).putString("dl_version", info.version).apply()
            state = UpdateState.Downloading(info, -1)
            dialogVisible = true
            poll(info, id)
        } catch (e: Exception) {
            state = UpdateState.DownloadFailed(info, "Couldn't start the download.")
            dialogVisible = true
        }
    }

    private fun poll(info: ReleaseInfo, id: Long) {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (true) {
                var finished = false
                dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                    if (!c.moveToFirst()) {
                        clearPending()
                        state = UpdateState.DownloadFailed(info, "The download was cancelled.")
                        dialogVisible = true
                        finished = true
                    } else {
                        val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                        val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                        var total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                        if (total <= 0) total = info.size
                        when (status) {
                            DownloadManager.STATUS_SUCCESSFUL -> {
                                clearPending()
                                state = UpdateState.ReadyToInstall(info)
                                finished = true
                                install(info)
                            }
                            DownloadManager.STATUS_FAILED -> {
                                val reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                                dm.remove(id)
                                clearPending()
                                state = UpdateState.DownloadFailed(info, "Download failed (error $reason). Please try again.")
                                dialogVisible = true
                                finished = true
                            }
                            else -> {
                                val pct = if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 100) else -1
                                state = UpdateState.Downloading(info, pct)
                            }
                        }
                    }
                }
                if (finished) break
                delay(500)
            }
        }
    }

    fun cancelDownload() {
        val s = state
        if (s is UpdateState.Downloading) {
            pollJob?.cancel()
            val id = prefs.getLong("dl_id", -1L)
            if (id != -1L) dm.remove(id)
            clearPending()
            try { apkFile(s.info).delete() } catch (e: Exception) { }
            state = UpdateState.Available(s.info)
        }
    }

    // ------------------------------------------------------------------ installing

    fun install(info: ReleaseInfo) {
        val file = try {
            apkFile(info)
        } catch (e: Exception) {
            state = UpdateState.DownloadFailed(info, "Storage is unavailable.")
            dialogVisible = true
            return
        }
        if (!file.exists() || !isValidApk(file)) {
            file.delete()
            state = UpdateState.DownloadFailed(info, "The downloaded file is damaged. Please try again.")
            dialogVisible = true
            return
        }
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            state = UpdateState.NeedsPermission(info)
            dialogVisible = true
            return
        }
        try {
            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, APK_MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
            state = UpdateState.ReadyToInstall(info)
            dialogVisible = false
        } catch (e: Exception) {
            state = UpdateState.DownloadFailed(info, "Couldn't open the installer.")
            dialogVisible = true
        }
    }

    fun openInstallSettings() {
        try {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
        } catch (e: Exception) {
            try {
                ctx.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e2: Exception) {
                // nothing else we can do
            }
        }
    }

    /** Called when the app returns to the foreground (e.g. from the install-permission screen). */
    fun onResume() {
        val s = state
        if (s is UpdateState.NeedsPermission && ctx.packageManager.canRequestPackageInstalls()) {
            install(s.info)
        }
    }

    // ------------------------------------------------------------------ misc

    fun showDialog() { dialogVisible = true }
    fun dismiss() { dialogVisible = false }

    private fun cleanupDownloads() {
        try {
            ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.listFiles()?.forEach {
                if (it.name.endsWith(".apk")) it.delete()
            }
        } catch (e: Exception) {
            // ignore
        }
    }

    fun close() {
        scope.cancel()
    }
}
