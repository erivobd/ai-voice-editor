package com.erivo.motionstudio

import android.content.Context
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream

data class NextCutRenderRun(val id: Long, val number: Int)

object GitHubRepositoryClient {
    private const val OWNER = "erivobd"
    private const val REPO = "ai-voice-editor"
    private const val API = "https://api.github.com"
    private const val CHUNK_SIZE = 16 * 1024 * 1024
    private val http = OkHttpClient.Builder().build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private fun request(url: String, token: String): Request.Builder =
        Request.Builder().url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "NextCut-Android")

    private fun putFile(token: String, path: String, bytes: ByteArray, message: String): JSONObject {
        val payload = JSONObject()
            .put("message", message)
            .put("content", Base64.encodeToString(bytes, Base64.NO_WRAP))
            .put("branch", "main")
        val req = request("$API/repos/$OWNER/$REPO/contents/$path", token)
            .put(payload.toString().toRequestBody(jsonType)).build()
        http.newCall(req).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("GitHub upload failed (${response.code}): ${errorMessage(body)}")
            return JSONObject(body)
        }
    }

    suspend fun uploadZip(
        context: Context,
        uri: Uri,
        token: String,
        onProgress: (Int, Int) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val jobId = "job-" + UUID.randomUUID().toString().replace("-", "").take(16)
        val digest = MessageDigest.getInstance("SHA-256")
        val input = context.contentResolver.openInputStream(uri) ?: error("Cannot open selected ZIP.")
        var chunkCount = 0
        var totalBytes = 0L
        input.use { source ->
            val buffer = ByteArray(CHUNK_SIZE)
            while (true) {
                var used = 0
                while (used < buffer.size) {
                    val n = source.read(buffer, used, buffer.size - used)
                    if (n < 0) break
                    used += n
                }
                if (used == 0) break
                if (chunkCount >= 30) error("ZIP exceeds the 500 MB upload limit.")
                val bytes = if (used == buffer.size) buffer.copyOf() else buffer.copyOf(used)
                digest.update(bytes)
                totalBytes += used
                val filename = "chunk-%03d.part".format(chunkCount)
                putFile(token, ".nextcut/jobs/$jobId/$filename", bytes, "Next Cut: upload project chunk ${chunkCount + 1}")
                chunkCount++
                onProgress(chunkCount, -1)
                if (used < buffer.size) break
            }
        }
        if (chunkCount == 0) error("The selected ZIP is empty.")
        val manifest = JSONObject()
            .put("schemaVersion", 1)
            .put("jobId", jobId)
            .put("chunkCount", chunkCount)
            .put("sizeBytes", totalBytes)
            .put("sha256", digest.digest().joinToString("") { "%02x".format(it) })
            .put("submittedAt", System.currentTimeMillis())
        val committed = putFile(token, ".nextcut/jobs/$jobId/job.json", manifest.toString().toByteArray(Charsets.UTF_8), "Next Cut: submit render job $jobId")
        onProgress(chunkCount, chunkCount)
        "$jobId@" + committed.getJSONObject("commit").getString("sha")
    }

    suspend fun waitForRender(token: String, submittedJob: String, onStatus: (String) -> Unit): NextCutRenderRun =
        withContext(Dispatchers.IO) {
            val jobId = submittedJob.substringBefore("@")
            val commitSha = submittedJob.substringAfter("@")
            val deadline = System.currentTimeMillis() + 3L * 60 * 60 * 1000
            var run: JSONObject? = null
            while (System.currentTimeMillis() < deadline && run == null) {
                val req = request("$API/repos/$OWNER/$REPO/actions/runs?event=push&branch=main&per_page=30", token).get().build()
                http.newCall(req).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) error("Could not check GitHub render status (${response.code}).")
                    val runs = JSONObject(body).optJSONArray("workflow_runs")
                    if (runs != null) for (i in 0 until runs.length()) {
                        val item = runs.getJSONObject(i)
                        if (item.optString("head_sha") == commitSha) { run = item; break }
                    }
                }
                if (run == null) {
                    onStatus("GitHub job queued…")
                    delay(12_000)
                }
            }
            val found = run ?: error("GitHub did not create a render workflow run.")
            val id = found.getLong("id")
            val number = found.getInt("run_number")
            while (System.currentTimeMillis() < deadline) {
                val req = request("$API/repos/$OWNER/$REPO/actions/runs/$id", token).get().build()
                http.newCall(req).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) error("Could not read render status (${response.code}).")
                    val result = JSONObject(body)
                    val status = result.optString("status")
                    val conclusion = result.optString("conclusion")
                    val progress = readRenderProgress(token, jobId)
                    if (progress != null) {
                        onStatus("PROGRESS|" + progress.optInt("percent", 0) + "|" + progress.optString("phase") + "|" + progress.optString("message"))
                    } else {
                        onStatus(when (status) {
                            "queued" -> "Render queued…"
                            "in_progress" -> "GitHub render starting…"
                            "completed" -> "Render $conclusion"
                            else -> "Render status: $status"
                        })
                    }
                    if (status == "completed") {
                        if (conclusion != "success") error("GitHub render failed: $conclusion. Check the Actions log.")
                        return@withContext NextCutRenderRun(id, number)
                    }
                }
                delay(15_000)
            }
            error("Render is taking longer than expected. Check GitHub Actions.")
        }

    private fun readRenderProgress(token: String, jobId: String): JSONObject? {
        val url = "$API/repos/$OWNER/$REPO/contents/.nextcut/jobs/$jobId/progress.json?ref=main"
        val req = request(url, token).get().build()
        return try {
            http.newCall(req).execute().use { response ->
                if (!response.isSuccessful) return null
                val file = JSONObject(response.body?.string().orEmpty())
                val encoded = file.optString("content").replace("\\n", "")
                if (encoded.isBlank()) null
                else JSONObject(String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8))
            }
        } catch (_: Exception) { null }
    }

    suspend fun downloadRenderedMp4(context: Context, token: String, run: NextCutRenderRun): File =
        withContext(Dispatchers.IO) {
            val req = request("$API/repos/$OWNER/$REPO/actions/runs/${run.id}/artifacts", token).get().build()
            val artifact = http.newCall(req).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) error("Could not find render artifact (${response.code}).")
                val items = JSONObject(body).optJSONArray("artifacts") ?: error("No render artifact found.")
                (0 until items.length()).map { items.getJSONObject(it) }
                    .firstOrNull { it.optString("name") == "next-cut-mp4-${run.number}" && !it.optBoolean("expired") }
                    ?: error("Rendered MP4 artifact is missing or expired.")
            }
            val archiveUrl = artifact.getString("archive_download_url")
            val zipFile = File(context.cacheDir, "nextcut-render-${run.number}.zip")
            val download = request(archiveUrl, token).get().build()
            http.newCall(download).execute().use { response ->
                if (!response.isSuccessful) error("MP4 download failed (${response.code}).")
                response.body?.byteStream()?.use { source ->
                    zipFile.outputStream().use { target -> source.copyTo(target) }
                } ?: error("Empty artifact download.")
            }
            val outputDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "NextCut")
            outputDir.mkdirs()
            var output: File? = null
            ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && entry.name.substringAfterLast('/').endsWith(".mp4", true)) {
                        val candidate = File(outputDir, "NextCut-${System.currentTimeMillis()}.mp4")
                        candidate.outputStream().use { target -> zip.copyTo(target) }
                        if (candidate.length() > 0) output = candidate else candidate.delete()
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
            zipFile.delete()
            output ?: error("The render artifact did not contain an MP4 file.")
        }

    private fun errorMessage(body: String): String =
        try { JSONObject(body).optString("message", "Unknown GitHub error") } catch (_: Exception) { "Unknown GitHub error" }
}
