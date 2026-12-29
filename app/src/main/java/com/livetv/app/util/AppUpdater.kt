package com.livetv.app.util

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.LayoutInflater
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.lifecycleScope
import com.livetv.app.R
import com.livetv.app.data.ChannelPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class AppUpdateInfo(
    val versionCode: Long,
    val versionName: String,
    val apkUrl: String,
    val changelog: String
)

object AppUpdater {

    // Pre-configured GitHub update manifest for automatic in-app updates
    const val DEFAULT_UPDATE_SOURCE = "https://raw.githubusercontent.com/Gladiator3054/Live-TV/main/version.json"

    private const val CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L // 6 hours

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun getCurrentVersionName(activity: AppCompatActivity): String {
        return try {
            activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: "1.0.0"
        } catch (_: Exception) {
            "1.0.0"
        }
    }

    fun getCurrentVersionCode(activity: AppCompatActivity): Long {
        return try {
            val info = activity.packageManager.getPackageInfo(activity.packageName, 0)
            PackageInfoCompat.getLongVersionCode(info)
        } catch (_: Exception) {
            1L
        }
    }

    fun normalizeUpdateUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        // Allow short "owner/repo" GitHub format
        if (!trimmed.startsWith("http") && trimmed.matches(Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$"))) {
            return "https://api.github.com/repos/$trimmed/releases/latest"
        }
        // Convert regular github.com repo page URL into API releases/latest URL
        val ghMatch = Regex("^https?://github\\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\\.git|/releases.*|/)?$")
            .matchEntire(trimmed)
        if (ghMatch != null) {
            val owner = ghMatch.groupValues[1]
            val repo = ghMatch.groupValues[2]
            return "https://api.github.com/repos/$owner/$repo/releases/latest"
        }
        return trimmed
    }

    fun getActiveUpdateSource(prefs: ChannelPrefs): String {
        return prefs.getUpdateSource().ifBlank { DEFAULT_UPDATE_SOURCE }.trim()
    }

    fun checkForUpdates(
        activity: AppCompatActivity,
        prefs: ChannelPrefs,
        silent: Boolean
    ) {
        val rawSource = getActiveUpdateSource(prefs)
        val url = normalizeUpdateUrl(rawSource)
        if (url.isBlank()) {
            if (!silent) {
                Toast.makeText(
                    activity,
                    "Pehle Update Source set karein (GitHub owner/repo ya version.json URL)",
                    Toast.LENGTH_LONG
                ).show()
            }
            return
        }

        if (silent) {
            val last = prefs.getLastUpdateCheckTs()
            if (System.currentTimeMillis() - last < CHECK_INTERVAL_MS) return
        }

        prefs.setLastUpdateCheckTs(System.currentTimeMillis())

        activity.lifecycleScope.launch {
            if (!silent) {
                Toast.makeText(activity, "Checking for updates…", Toast.LENGTH_SHORT).show()
            }
            val result = withContext(Dispatchers.IO) { fetchUpdateInfo(url) }
            if (result == null) {
                if (!silent) {
                    Toast.makeText(
                        activity,
                        "Update check failed. URL ya internet connection check karein.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                return@launch
            }

            val currentCode = getCurrentVersionCode(activity)
            val currentName = getCurrentVersionName(activity)
            val isNewer = when {
                result.versionCode > 0 && result.versionCode > currentCode -> true
                compareSemver(result.versionName, currentName) > 0 -> true
                else -> false
            }

            if (isNewer && result.apkUrl.startsWith("http")) {
                showUpdateDialog(activity, currentName, result)
            } else if (!silent) {
                Toast.makeText(
                    activity,
                    "Live TV is up to date (v$currentName)",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun fetchUpdateInfo(url: String): AppUpdateInfo? {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json, application/json")
                .header("User-Agent", "LiveTV-Android-Updater/1.2")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                val json = JSONObject(body)

                // Format 1: GitHub Releases API JSON
                if (json.has("tag_name") && json.has("assets")) {
                    val tag = json.optString("tag_name").removePrefix("v").removePrefix("V").trim()
                    val changelog = json.optString("body", "Naye channels aur improvements.").trim()
                    val assets = json.getJSONArray("assets")
                    var apkUrl = ""
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        val name = a.optString("name").lowercase()
                        if (name.endsWith(".apk")) {
                            apkUrl = a.optString("browser_download_url")
                            break
                        }
                    }
                    if (apkUrl.isBlank()) return null
                    return AppUpdateInfo(
                        versionCode = 0L,
                        versionName = tag.ifBlank { "New" },
                        apkUrl = apkUrl,
                        changelog = changelog.ifBlank { "Naye channels aur improvements." }
                    )
                }

                // Format 2: Simple custom version.json
                val vCode = json.optLong("versionCode", 0L)
                val vName = json.optString("versionName", "New").removePrefix("v").removePrefix("V").trim()
                val apkUrl = json.optString("apkUrl", json.optString("url", ""))
                val changelog = json.optString("changelog", json.optString("notes", "Naye channels aur bug fixes."))
                if (apkUrl.isBlank()) return null
                AppUpdateInfo(vCode, vName, apkUrl, changelog)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun showUpdateDialog(
        activity: AppCompatActivity,
        currentVersion: String,
        info: AppUpdateInfo
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        AlertDialog.Builder(activity)
            .setTitle("New Update Available (v${info.versionName})")
            .setMessage(
                "Installed: v$currentVersion → New: v${info.versionName}\n\n" +
                    info.changelog.take(500) +
                    "\n\nFavorites aur custom channels mehfooz rahenge."
            )
            .setPositiveButton("Update Now") { _, _ ->
                downloadAndInstall(activity, info)
            }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun downloadAndInstall(activity: AppCompatActivity, info: AppUpdateInfo) {
        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_update_progress, null)
        val pb = view.findViewById<ProgressBar>(R.id.pbUpdateDownload)
        val tvMeta = view.findViewById<TextView>(R.id.tvUpdateProgressMeta)
        view.findViewById<TextView>(R.id.tvUpdateProgressTitle).text =
            "Downloading Live TV v${info.versionName}…"

        var job: Job? = null
        val dialog = AlertDialog.Builder(activity)
            .setView(view)
            .setCancelable(false)
            .setNegativeButton("Cancel") { _, _ -> job?.cancel() }
            .create()
        dialog.show()

        job = activity.lifecycleScope.launch {
            val apkFile = withContext(Dispatchers.IO) {
                try {
                    val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
                    dir.listFiles()?.forEach { it.delete() }
                    val outFile = File(dir, "LiveTV-update.apk")

                    val req = Request.Builder()
                        .url(info.apkUrl)
                        .header("User-Agent", "LiveTV-Android-Updater/1.2")
                        .build()

                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@withContext null
                        val body = resp.body ?: return@withContext null
                        val totalBytes = body.contentLength()
                        var downloaded = 0L

                        body.byteStream().use { input ->
                            FileOutputStream(outFile).use { output ->
                                val buf = ByteArray(16 * 1024)
                                var read: Int
                                var lastUiUpdate = 0L
                                while (input.read(buf).also { read = it } != -1) {
                                    output.write(buf, 0, read)
                                    downloaded += read
                                    val now = System.currentTimeMillis()
                                    if (now - lastUiUpdate > 120) {
                                        lastUiUpdate = now
                                        val dlMb = downloaded / (1024.0 * 1024.0)
                                        withContext(Dispatchers.Main) {
                                            if (totalBytes > 0) {
                                                val pct = ((downloaded * 100) / totalBytes).toInt().coerceIn(0, 100)
                                                val totalMb = totalBytes / (1024.0 * 1024.0)
                                                pb.isIndeterminate = false
                                                pb.progress = pct
                                                tvMeta.text = String.format("%.1f / %.1f MB  (%d%%)", dlMb, totalMb, pct)
                                            } else {
                                                pb.isIndeterminate = true
                                                tvMeta.text = String.format("%.1f MB downloaded…", dlMb)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (outFile.exists() && outFile.length() > 100_000L) outFile else null
                } catch (_: Exception) {
                    null
                }
            }

            if (dialog.isShowing) dialog.dismiss()

            if (apkFile == null) {
                Toast.makeText(activity, "Download failed. Dobara try karein.", Toast.LENGTH_LONG).show()
                return@launch
            }
            installApk(activity, apkFile)
        }
    }

    fun installApk(activity: AppCompatActivity, apkFile: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            AlertDialog.Builder(activity)
                .setTitle("Allow App Updates")
                .setMessage(
                    "Automatic update install karne ke liye agli screen par \"Allow from this source\" ON karein, phir wapis aa kar Install dabayein."
                )
                .setPositiveButton("Open Settings") { _, _ ->
                    val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                        data = Uri.parse("package:${activity.packageName}")
                    }
                    activity.startActivity(intent)
                }
                .setNeutralButton("Install Now") { _, _ -> launchInstaller(activity, apkFile) }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        launchInstaller(activity, apkFile)
    }

    private fun launchInstaller(activity: AppCompatActivity, apkFile: File) {
        try {
            val uri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(activity, "Installer open nahi ho saka: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    fun compareSemver(remote: String, local: String): Int {
        val rParts = remote.split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val lParts = local.split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val maxLen = maxOf(rParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (r != l) return r.compareTo(l)
        }
        return 0
    }
}
