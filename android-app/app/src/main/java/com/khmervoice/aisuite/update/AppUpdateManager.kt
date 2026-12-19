package com.khmervoice.aisuite.update

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import com.khmervoice.aisuite.BuildConfig
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val releaseNotes: String
)

class AppUpdateManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun checkForUpdates(activity: Activity, manual: Boolean = false) {
        scope.launch {
            val remote = fetchLatestRelease()
            withContext(Dispatchers.Main) {
                if (activity.isFinishing || activity.isDestroyed) return@withContext
                if (remote == null) {
                    if (manual) {
                        Toast.makeText(activity, "មិនអាចពិនិត្យកំណែថ្មីបានទេ", Toast.LENGTH_SHORT).show()
                    }
                    return@withContext
                }
                if (remote.versionCode > BuildConfig.VERSION_CODE) {
                    showUpdateDialog(activity, remote)
                } else if (manual) {
                    Toast.makeText(activity, "អ្នកកំពុងប្រើកំណែចុងក្រោយ (${BuildConfig.VERSION_NAME})", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun fetchLatestRelease(): ReleaseInfo? {
        val endpoints = mutableListOf<String>()
        val vercelUrl = BuildConfig.VERCEL_APP_URL.trim().trimEnd('/')
        if (vercelUrl.startsWith("http") && !vercelUrl.contains("<PASTE_")) {
            endpoints.add("$vercelUrl/api/app-version")
        }
        endpoints.add(BuildConfig.GITHUB_RELEASES_API)

        for (endpoint in endpoints) {
            try {
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "KhmerVoiceAI-Android")
                }
                if (conn.responseCode in 200..299) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(body)
                    if (json.has("apkUrl")) {
                        return ReleaseInfo(
                            versionCode = json.optInt("versionCode", 1),
                            versionName = json.optString("versionName", "1.0.0"),
                            apkUrl = json.optString("apkUrl", ""),
                            releaseNotes = json.optString("releaseNotes", "")
                        )
                    }
                    if (json.has("tag_name")) {
                        val tag = json.optString("tag_name", "v1.0.1")
                        val clean = tag.removePrefix("v").removePrefix("V")
                        val patch = clean.split(".").getOrNull(2)?.toIntOrNull() ?: 1
                        val assets = json.optJSONArray("assets")
                        var apkUrl = ""
                        if (assets != null) {
                            for (i in 0 until assets.length()) {
                                val a = assets.getJSONObject(i)
                                if (a.optString("name").endsWith(".apk")) {
                                    apkUrl = a.optString("browser_download_url")
                                    break
                                }
                            }
                        }
                        if (apkUrl.isNotBlank()) {
                            return ReleaseInfo(
                                versionCode = patch,
                                versionName = clean,
                                apkUrl = apkUrl,
                                releaseNotes = json.optString("body", "Latest release")
                            )
                        }
                    }
                }
                conn.disconnect()
            } catch (_: Exception) {
                // Try next endpoint
            }
        }
        return null
    }

    private fun showUpdateDialog(activity: Activity, release: ReleaseInfo) {
        AlertDialog.Builder(activity)
            .setTitle("មានកំណែថ្មី (v${release.versionName})")
            .setMessage("មានកំណែថ្មី — ចុចដើម្បី Update ឥឡូវនេះ\n\n${release.releaseNotes}".trim())
            .setPositiveButton("Update ឥឡូវនេះ") { _, _ ->
                downloadAndInstall(activity, release)
            }
            .setNegativeButton("ពេលក្រោយ", null)
            .show()
    }

    private fun downloadAndInstall(activity: Activity, release: ReleaseInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}")
            )
            activity.startActivity(intent)
            Toast.makeText(activity, "សូមអនុញ្ញាតការដំឡើង APK រួចចុច Update ម្តងទៀត", Toast.LENGTH_LONG).show()
            return
        }

        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            progress = 0
        }
        val status = TextView(activity).apply {
            text = "កំពុងទាញយក KhmerVoiceAISuite.apk (0%)..."
            setPadding(0, 0, 0, 16)
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 32, 48, 16)
            addView(status)
            addView(bar)
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("កំពុង Update កម្មវិធី")
            .setView(container)
            .setCancelable(false)
            .show()

        scope.launch {
            try {
                val updatesDir = File(activity.cacheDir, "updates").apply { mkdirs() }
                val apkFile = File(updatesDir, "KhmerVoiceAISuite.apk")
                val conn = (URL(release.apkUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 15000
                    readTimeout = 60000
                }
                val total = conn.contentLengthLong.coerceAtLeast(1L)
                var downloaded = 0L
                conn.inputStream.use { input ->
                    FileOutputStream(apkFile).use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            downloaded += read
                            val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                            withContext(Dispatchers.Main) {
                                bar.progress = pct
                                status.text = "កំពុងទាញយក KhmerVoiceAISuite.apk ($pct%)..."
                            }
                        }
                    }
                }
                conn.disconnect()

                withContext(Dispatchers.Main) {
                    dialog.dismiss()
                    launchInstaller(activity, apkFile)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    dialog.dismiss()
                    Toast.makeText(activity, "Download failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun launchInstaller(activity: Activity, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            activity,
            "${activity.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(intent)
    }

    fun cancel() {
        scope.cancel()
    }
}

