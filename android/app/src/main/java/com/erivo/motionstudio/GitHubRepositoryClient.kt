package com.erivo.motionstudio

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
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
import java.io.BufferedOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream

data class NextCutRenderRun(val id: Long, val number: Int)

object GitHubRepositoryClient {
    private const val OWNER = "erivobd"
    private const val REPO = "ai-voice-editor"
    private const val API = "https://api.github.com"
    private const val CHUNK_SIZE = 4 * 1024 * 1024
    private const val MAX_CHUNKS = 120
    private val http = OkHttpClient.Builder()
        .connectTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
        // ZIP upload and large MP4 artifact downloads must survive slow mobile networks.
        .readTimeout(900, java.util.concurrent.TimeUnit.SECONDS)
        .writeTimeout(900, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(1200, java.util.concurrent.TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private fun request(url: String, token: String): Request.Builder =
        Request.Builder().url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "NextCut-Android")

    private fun executeJson(token: String, method: String, url: String, payload: JSONObject? = null): JSONObject {
        var last: Exception? = null
        for (attempt in 0..4) {
            try {
                val builder = request(url, token)
                val body = payload?.toString()?.toRequestBody(jsonType)
                val req = when (method) {
                    "POST" -> builder.post(body ?: "{}".toRequestBody(jsonType)).build()
                    "PATCH" -> builder.patch(body ?: "{}".toRequestBody(jsonType)).build()
                    else -> builder.get().build()
                }
                http.newCall(req).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (response.isSuccessful) return if (text.isBlank()) JSONObject() else JSONObject(text)
                    val retryable = response.code == 408 || response.code == 429 || response.code in 500..599 ||
                        (response.code == 403 && (text.contains("timeout", true) || text.contains("secondary rate", true)))
                    val error = IllegalStateException("GitHub API ${response.code} [$method ${url.substringAfter("/repos/").take(120)}]: ${errorMessage(text)}")
                    if (!retryable || attempt == 4) throw error
                    last = error
                    val retryAfter = response.header("Retry-After")?.toLongOrNull()
                    Thread.sleep(((retryAfter ?: (2L shl attempt)).coerceAtMost(30L)) * 1000L)
                }
            } catch (e: Exception) {
                if (e is IllegalStateException && e.message?.startsWith("GitHub API") == true) throw e
                last = e
                if (attempt == 4) break
                Thread.sleep((2L shl attempt) * 1000L)
            }
        }
        throw IllegalStateException("GitHub request failed after retries: ${last?.message ?: "network timeout"}", last)
    }

    private fun createBlob(token: String, bytes: ByteArray): String {
        val payload = JSONObject()
            .put("content", Base64.encodeToString(bytes, Base64.NO_WRAP))
            .put("encoding", "base64")
        return executeJson(token, "POST", "$API/repos/$OWNER/$REPO/git/blobs", payload).getString("sha")
    }

    private fun commitJob(token: String, jobId: String, entries: org.json.JSONArray): String {
        var lastError: Exception? = null
        for (attempt in 0..3) {
            try {
                val ref = executeJson(token, "GET", "$API/repos/$OWNER/$REPO/git/ref/heads/main")
                val parentSha = ref.getJSONObject("object").getString("sha")
                val parent = executeJson(token, "GET", "$API/repos/$OWNER/$REPO/git/commits/$parentSha")
                val treePayload = JSONObject()
                    .put("base_tree", parent.getJSONObject("tree").getString("sha"))
                    .put("tree", entries)
                val treeSha = executeJson(token, "POST", "$API/repos/$OWNER/$REPO/git/trees", treePayload).getString("sha")
                val commitPayload = JSONObject()
                    .put("message", "Next Cut: submit render job $jobId")
                    .put("tree", treeSha)
                    .put("parents", org.json.JSONArray().put(parentSha))
                val commitSha = executeJson(token, "POST", "$API/repos/$OWNER/$REPO/git/commits", commitPayload).getString("sha")
                val update = JSONObject().put("sha", commitSha).put("force", false)
                executeJson(token, "PATCH", "$API/repos/$OWNER/$REPO/git/refs/heads/main", update)
                return commitSha
            } catch (e: Exception) {
                lastError = e
                if (attempt == 3) break
                Thread.sleep((2L shl attempt) * 1000L)
            }
        }
        throw IllegalStateException(
            "GitHub could not finalize the upload after retries. No render was started. ${lastError?.message ?: ""}",
            lastError
        )
    }

    private fun readPrepareMetadata(context: Context, uri: Uri): JSONObject {
        val found = mutableMapOf<String, ByteArray>()
        val stream = context.contentResolver.openInputStream(uri) ?: error("Cannot open selected ZIP.")
        ZipInputStream(BufferedInputStream(stream)).use { zip ->
            var scannedEntries = 0
            while (true) {
                val entry = zip.nextEntry ?: break
                scannedEntries++
                if (!entry.isDirectory) {
                    val name = entry.name.replace('\\', '/')
                    val base = name.substringAfterLast('/')
                    // Read the dependency files near the archive root, not the large media payload.
                    if (found.containsKey("package.json") && base != "package-lock.json") break
                    if (base in setOf("package.json", "package-lock.json")) {
                        if (base in found) error("ZIP contains more than one $base; keep one project root.")
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = zip.read(buffer)
                            if (n < 0) break
                            if (out.size() + n > 8 * 1024 * 1024) error("$base is unexpectedly large.")
                            out.write(buffer, 0, n)
                        }
                        found[base] = out.toByteArray()
                    }
                }
                zip.closeEntry()
                if (found.containsKey("package.json") && found.containsKey("package-lock.json")) break
                if (scannedEntries >= 8 && found.containsKey("package.json")) break
            }
        }
        val packageBytes = found["package.json"] ?: error("ZIP must contain package.json.")
        val packageJson = JSONObject(String(packageBytes, Charsets.UTF_8))
        val deps = JSONObject().apply {
            val d = packageJson.optJSONObject("dependencies")
            val dev = packageJson.optJSONObject("devDependencies")
            if (d != null) for (key in d.keys()) put(key, d.get(key))
            if (dev != null) for (key in dev.keys()) put(key, dev.get(key))
        }
        if (!deps.has("remotion") || !deps.has("@remotion/cli") || !deps.has("@remotion/bundler") || !deps.has("@remotion/renderer")) {
            error("package.json must include Remotion CLI, bundler, and renderer dependencies.")
        }
        return JSONObject()
            .put("schemaVersion", 1)
            .put("packageJson", Base64.encodeToString(packageBytes, Base64.NO_WRAP))
            .put("packageLock", found["package-lock.json"]?.let { Base64.encodeToString(it, Base64.NO_WRAP) } ?: JSONObject.NULL)
            .put("hasLockfile", found.containsKey("package-lock.json"))
            .put("createdAt", System.currentTimeMillis())
    }

    suspend fun uploadZip(
        context: Context,
        uri: Uri,
        token: String,
        onProgress: (Long, Long) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val jobId = "job-" + UUID.randomUUID().toString().replace("-", "").take(16)
        val digest = MessageDigest.getInstance("SHA-256")
        val entries = org.json.JSONArray()
        // Publish dependency metadata first so GitHub Actions can install dependencies
        // while the full ZIP is still uploading from the phone.
        val prepare = readPrepareMetadata(context, uri)
        val prepareSha = createBlob(token, prepare.toString().toByteArray(Charsets.UTF_8))
        val prepareEntries = org.json.JSONArray().put(JSONObject()
            .put("path", ".nextcut/jobs/$jobId/prepare.json")
            .put("mode", "100644").put("type", "blob").put("sha", prepareSha))
        val prepareCommitSha = commitJob(token, jobId, prepareEntries)
        val totalSize = try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0).takeIf { it > 0L } ?: -1L else -1L
            } ?: -1L
        } catch (_: Exception) { -1L }
        val input = context.contentResolver.openInputStream(uri) ?: error("Cannot open selected ZIP.")
        var chunkCount = 0
        var totalBytes = 0L
        onProgress(0L, totalSize)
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
                if (chunkCount >= MAX_CHUNKS) error("ZIP exceeds the 500 MB upload limit.")
                val bytes = if (used == buffer.size) buffer.copyOf() else buffer.copyOf(used)
                digest.update(bytes)
                val filename = "chunk-%03d.part".format(chunkCount)
                val blobSha = createBlob(token, bytes)
                totalBytes += used
                entries.put(JSONObject()
                    .put("path", ".nextcut/jobs/$jobId/$filename")
                    .put("mode", "100644")
                    .put("type", "blob")
                    .put("sha", blobSha))
                chunkCount++
                onProgress(totalBytes, totalSize)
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
        val manifestSha = createBlob(token, manifest.toString().toByteArray(Charsets.UTF_8))
        entries.put(JSONObject()
            .put("path", ".nextcut/jobs/$jobId/job.json")
            .put("mode", "100644")
            .put("type", "blob")
            .put("sha", manifestSha))
        // Track the early preparation workflow run, not the later ZIP-complete commit.
        commitJob(token, jobId, entries)
        onProgress(totalBytes, totalSize)
        "$jobId@$prepareCommitSha"
    }

    suspend fun waitForRender(token: String, submittedJob: String, onStatus: (String) -> Unit): NextCutRenderRun =
        withContext(Dispatchers.IO) {
            val jobId = submittedJob.substringBefore("@")
            val commitSha = submittedJob.substringAfter("@")
            val deadline = System.currentTimeMillis() + 3L * 60 * 60 * 1000
            var run: JSONObject? = null
            while (System.currentTimeMillis() < deadline && run == null) {
                val response = executeJson(token, "GET", "$API/repos/$OWNER/$REPO/actions/runs?event=push&branch=main&per_page=30")
                val runs = response.optJSONArray("workflow_runs")
                if (runs != null) for (i in 0 until runs.length()) {
                    val item = runs.getJSONObject(i)
                    if (item.optString("head_sha") == commitSha) { run = item; break }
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
                val result = executeJson(token, "GET", "$API/repos/$OWNER/$REPO/actions/runs/$id")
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
                delay(15_000)
            }
            error("Render is taking longer than expected. Check GitHub Actions.")
        }

    private fun readRenderProgress(token: String, jobId: String): JSONObject? {
        val url = "$API/repos/$OWNER/$REPO/contents/.nextcut/jobs/$jobId/progress.json?ref=main"
        return try {
            val req = request(url, token).get().build()
            http.newCall(req).execute().use { response ->
                if (!response.isSuccessful) return null
                val file = JSONObject(response.body?.string().orEmpty())
                val encoded = file.optString("content").replace("\n", "")
                if (encoded.isBlank()) null
                else JSONObject(String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8))
            }
        } catch (_: Exception) { null }
    }

    suspend fun downloadRenderedMp4(
        context: Context,
        token: String,
        run: NextCutRenderRun,
        onProgress: (Long, Long) -> Unit
    ): File = withContext(Dispatchers.IO) {
        // The workflow always publishes documentary.mp4 under render-{run number}.
        // Use the predictable public asset URL directly; this avoids an unnecessary
        // authenticated Releases API lookup after the render has already succeeded.
        val downloadUrl = "https://github.com/$OWNER/$REPO/releases/download/render-${run.number}/documentary.mp4"
        val outputDir = File(context.filesDir, "nextcut-preview").apply { mkdirs() }
        val output = File(outputDir, "NextCut-${run.number}.mp4")
        val request = Request.Builder()
            .url(downloadUrl)
            .header("Accept", "application/octet-stream")
            .header("User-Agent", "NextCut-Android")
            .get()
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("MP4 Release download failed (${response.code}).")
            val body = response.body ?: error("Empty MP4 Release download.")
            val total = body.contentLength()
            body.byteStream().use { source ->
                BufferedOutputStream(output.outputStream(), 1024 * 1024).use { target ->
                    // A larger buffer reduces write overhead on fast mobile connections.
                    val buffer = ByteArray(1024 * 1024)
                    var downloaded = 0L
                    var lastReported = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        target.write(buffer, 0, count)
                        downloaded += count
                        if (downloaded - lastReported >= 4L * 1024 * 1024 ||
                            (total > 0L && downloaded >= total)) {
                            onProgress(downloaded, total)
                            lastReported = downloaded
                        }
                    }
                    if (downloaded > lastReported) onProgress(downloaded, total)
                    target.flush()
                }
            }
        }
        if (!output.isFile || output.length() == 0L) {
            output.delete()
            error("The GitHub Release MP4 download is empty.")
        }
        output
    }

    private fun errorMessage(body: String): String =
        try { JSONObject(body).optString("message").takeIf { it.isNotBlank() } ?: body.trim().take(500).ifBlank { "Empty error response" } }
        catch (_: Exception) { body.trim().take(500).ifBlank { "Empty error response" } }
}
