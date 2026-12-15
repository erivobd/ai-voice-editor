package com.erivo.motionstudio

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

data class AppReleaseUpdate(
    val versionName: String,
    val title: String,
    val notes: String,
    val downloadUrl: String
)

object AppUpdater {
    private const val RELEASE_API = "https://api.github.com/repos/erivobd/ai-voice-editor/releases/latest"
    private val client = OkHttpClient()

    suspend fun checkLatest(context: Context): AppReleaseUpdate? {
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val request = Request.Builder()
                .url(RELEASE_API)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IllegalStateException("GitHub update check failed: HTTP ${response.code}")
                val json = JSONObject(response.body?.string() ?: throw IllegalStateException("Empty release response"))
                if (json.optBoolean("draft", false) || json.optBoolean("prerelease", false)) return@withContext null

                val tag = json.optString("tag_name").removePrefix("v").removePrefix("V")
                val current = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
                if (compareVersions(tag, current) <= 0) return@withContext null

                val assets = json.optJSONArray("assets") ?: return@withContext null
                var apkUrl: String? = null
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name")
                    val url = asset.optString("browser_download_url")
                    if (name.endsWith(".apk", ignoreCase = true) && url.startsWith("https://")) {
                        apkUrl = url
                        if (name.contains("next-cut", ignoreCase = true)) break
                    }
                }
                val download = apkUrl ?: return@withContext null
                AppReleaseUpdate(
                    versionName = tag,
                    title = json.optString("name").ifBlank { "Next Cut $tag" },
                    notes = json.optString("body").ifBlank { "Performance improvements and bug fixes." },
                    downloadUrl = download
                )
            }
        }
    }

    fun enqueueDownload(context: Context, update: AppReleaseUpdate): Long {
        val request = DownloadManager.Request(Uri.parse(update.downloadUrl))
            .setTitle("Next Cut ${update.versionName}")
            .setDescription("Downloading update APK…")
            .setMimeType("application/vnd.android.package-archive")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(false)
            .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, "NextCut-${update.versionName}.apk")
        return (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
    }

    private fun compareVersions(first: String, second: String): Int {
        val a = first.split(".", "-", "+").map { it.toIntOrNull() ?: 0 }
        val b = second.split(".", "-", "+").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val left = a.getOrElse(i) { 0 }
            val right = b.getOrElse(i) { 0 }
            if (left != right) return left.compareTo(right)
        }
        return 0
    }
}
