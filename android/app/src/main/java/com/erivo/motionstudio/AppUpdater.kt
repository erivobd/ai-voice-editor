package com.erivo.motionstudio

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class AppReleaseUpdate(
    val versionName: String,
    val title: String,
    val notes: String,
    val downloadUrl: String
)

object AppUpdater {
    private const val RELEASE_API = "https://api.github.com/repos/erivobd/ai-voice-editor/releases/latest"
    private const val RELEASE_PAGE = "https://github.com/erivobd/ai-voice-editor/releases/latest"
    private const val APK_NAME = "app-release.apk"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun checkLatest(context: Context): AppReleaseUpdate? {
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val apiFailure: Exception
            try {
                val request = Request.Builder()
                    .url(RELEASE_API)
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .header("User-Agent", "NextCut-Android-Updater")
                    .header("Cache-Control", "no-cache")
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("GitHub API HTTP ${response.code}")
                    }
                    val json = JSONObject(response.body?.string()
                        ?: throw IllegalStateException("GitHub API returned an empty response"))
                    if (json.optBoolean("draft", false) || json.optBoolean("prerelease", false)) {
                        return@withContext null
                    }
                    val release = parseRelease(json)
                        ?: throw IllegalStateException("Latest GitHub release has no APK asset")
                    return@withContext newerThanInstalled(context, release)
                }
            } catch (e: Exception) {
                apiFailure = e
            }

            // Fallback: GitHub's latest-release page redirects to the current stable tag.
            // This avoids depending exclusively on the unauthenticated GitHub API quota.
            try {
                val request = Request.Builder()
                    .url(RELEASE_PAGE)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android) NextCut-Updater")
                    .header("Cache-Control", "no-cache")
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("GitHub releases page HTTP ${response.code}")
                    }
                    val finalPath = response.request.url.encodedPath
                    val tag = finalPath.substringAfterLast("/tag/", "")
                        .ifBlank { throw IllegalStateException("Could not detect latest release tag") }
                    val version = tag.removePrefix("v").removePrefix("V")
                    if (!version.matches(Regex("""[0-9]+(?:\\.[0-9]+){1,4}"""))) {
                        throw IllegalStateException("Invalid release version tag: $tag")
                    }
                    val release = AppReleaseUpdate(
                        versionName = version,
                        title = "Next Cut $version",
                        notes = "A new stable version of Next Cut is available.",
                        downloadUrl = "https://github.com/erivobd/ai-voice-editor/releases/download/$tag/$APK_NAME"
                    )
                    return@withContext newerThanInstalled(context, release)
                }
            } catch (fallback: Exception) {
                throw IllegalStateException(
                    "GitHub API: ${apiFailure.message ?: apiFailure.javaClass.simpleName}; " +
                        "GitHub fallback: ${fallback.message ?: fallback.javaClass.simpleName}",
                    fallback
                )
            }
        }
    }

    private fun parseRelease(json: JSONObject): AppReleaseUpdate? {
        val tag = json.optString("tag_name").removePrefix("v").removePrefix("V")
        if (tag.isBlank()) return null
        val assets = json.optJSONArray("assets") ?: return null
        var apkUrl: String? = null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name")
            val url = asset.optString("browser_download_url")
            if (name.equals(APK_NAME, ignoreCase = true) && url.startsWith("https://")) {
                apkUrl = url
                break
            }
        }
        val download = apkUrl ?: return null
        return AppReleaseUpdate(
            versionName = tag,
            title = json.optString("name").ifBlank { "Next Cut $tag" },
            notes = json.optString("body").ifBlank { "Performance improvements and bug fixes." },
            downloadUrl = download
        )
    }

    private fun newerThanInstalled(context: Context, release: AppReleaseUpdate): AppReleaseUpdate? {
        val current = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
        return if (compareVersions(release.versionName, current) > 0) release else null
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
