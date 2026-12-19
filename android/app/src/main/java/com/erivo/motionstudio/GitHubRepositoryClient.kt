package com.erivo.motionstudio

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.MediaType
import okio.BufferedSink
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream

data class NextCutRenderRun(val id: Long, val number: Int)
data class NextCutCloudJob(val id: Long, val number: Int, val title: String, val status: String, val conclusion: String, val createdAt: String, val url: String, val progressPercent: Int = 0, val phase: String = "", val message: String = "", val runnersJson: String = "")
data class NextCutProjectRelease(
    val tag: String,
    val title: String,
    val publishedAt: String,
    val videoUrl: String,
    val thumbnailUrl: String?,
    val sizeBytes: Long
)

object GitHubRepositoryClient {
    private const val OWNER = "erivobd"
    private const val REPO = "ai-voice-editor"
    private const val API = "https://api.github.com"
    // 8 MiB balances request count, mobile memory and GitHub API request size.
    // Two concurrent uploads provide throughput without flooding GitHub's API.
    private const val CHUNK_SIZE = 8 * 1024 * 1024
    private const val MAX_CHUNKS = 64
    private const val UPLOAD_PARALLELISM = 2
    private const val MAX_UPLOAD_BYTES = 500L * 1024L * 1024L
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
                    val message = errorMessage(text)
                    val rateLimited = response.code == 403 &&
                        (message.contains("rate limit", true) || message.contains("secondary rate", true))
                    val retryable = response.code == 408 || response.code == 429 || response.code in 500..599 ||
                        (response.code == 403 && (rateLimited || message.contains("timeout", true)))
                    val error = IllegalStateException("GitHub API ${response.code} [$method ${url.substringAfter("/repos/").take(120)}]: $message")
                    if (!retryable || attempt == 4) throw error
                    last = error
                    val retryAfter = response.header("Retry-After")?.toLongOrNull()
                    val resetAt = response.header("X-RateLimit-Reset")?.toLongOrNull()
                    val resetWait = resetAt?.let { (it - System.currentTimeMillis() / 1000L + 1L).coerceAtLeast(1L) }
                    val waitSeconds = (retryAfter ?: if (rateLimited) (resetWait ?: 30L) else (2L shl attempt)).coerceIn(1L, 120L)
                    Thread.sleep(waitSeconds * 1000L)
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


    private fun createSourceRelease(token: String, tag: String): JSONObject {
        val payload = JSONObject()
            .put("tag_name", tag)
            .put("name", "Next Cut source $tag")
            .put("body", "Temporary source ZIP for Next Cut render. Automatically cleaned up after 24 hours.")
            .put("draft", false)
            .put("prerelease", true)
        return executeJson(token, "POST", "$API/repos/$OWNER/$REPO/releases", payload)
    }

    private fun uploadReleaseAsset(
        token: String,
        uploadUrlTemplate: String,
        fileName: String,
        file: File,
        onProgress: (Long, Long) -> Unit
    ): JSONObject {
        val uploadUrl = uploadUrlTemplate.substringBefore("{") +
            "?name=" + java.net.URLEncoder.encode(fileName, "UTF-8")
        val mediaType = "application/zip".toMediaType()
        val body = object : RequestBody() {
            override fun contentType() = mediaType
            override fun contentLength() = file.length()
            override fun writeTo(sink: BufferedSink) {
                var sent = 0L
                file.inputStream().buffered(256 * 1024).use { input ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        sink.write(buffer, 0, count)
                        sent += count
                        onProgress(sent, file.length())
                    }
                }
            }
        }
        val request = Request.Builder()
            .url(uploadUrl)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "NextCut-Android")
            .post(body)
            .build()
        http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("GitHub direct ZIP upload ${response.code}: ${errorMessage(text)}")
            }
            return JSONObject(text)
        }
    }

    suspend fun uploadZip(
        context: Context,
        uri: Uri,
        token: String,
        originalZipName: String,
        maxParallel: Int = 5,
        onJobId: (String) -> Unit,
        onProgress: (Long, Long) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val jobId = "job-" + UUID.randomUUID().toString().replace("-", "").take(16)
        onJobId(jobId)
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
        if (totalSize > MAX_UPLOAD_BYTES) error("ZIP exceeds the 500 MiB upload limit.")

        // Preferred path: one continuous binary upload to a temporary GitHub Release asset.
        // Keep the existing Git blob/chunk path below as a compatibility fallback.
        val directFile = File(context.cacheDir, "nextcut-${jobId}.zip")
        try {
            context.contentResolver.openInputStream(uri)?.use { source ->
                directFile.outputStream().buffered(256 * 1024).use { target ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val n = source.read(buffer)
                        if (n < 0) break
                        target.write(buffer, 0, n)
                    }
                }
            } ?: error("Cannot open selected ZIP.")
            if (directFile.length() <= 0L) error("The selected ZIP is empty.")
            val sourceTag = "src-$jobId"
            val sourceRelease = createSourceRelease(token, sourceTag)
            val asset = uploadReleaseAsset(token, sourceRelease.getString("upload_url"), "project.zip", directFile) { sent, total ->
                onProgress(sent, total)
            }
            val sha256 = MessageDigest.getInstance("SHA-256").let { digest ->
                directFile.inputStream().buffered(256 * 1024).use { input ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            }
            val manifest = JSONObject()
                .put("schemaVersion", 1)
                .put("jobId", jobId)
                .put("sourceZipName", originalZipName)
                .put("uploadMode", "release_asset")
                .put("sourceReleaseTag", sourceTag)
                .put("sourceAssetUrl", asset.getString("browser_download_url"))
                .put("sizeBytes", directFile.length())
                .put("sha256", sha256)
                .put("chunkCount", 0)
                .put("maxParallel", maxParallel.coerceIn(1, 5))
                .put("submittedAt", System.currentTimeMillis())
            val manifestSha = createBlob(token, manifest.toString().toByteArray(Charsets.UTF_8))
            val jobEntries = org.json.JSONArray().put(JSONObject()
                .put("path", ".nextcut/jobs/$jobId/job.json")
                .put("mode", "100644").put("type", "blob").put("sha", manifestSha))
            commitJob(token, jobId, jobEntries)
            onProgress(directFile.length(), totalSize)
            return@withContext "$jobId@${prepareCommitSha}"
        } catch (directError: Exception) {
            // A failed direct request falls through to the established chunked Git fallback.
            // The failed source release is left for the scheduled 24-hour cleanup.
            onProgress(0L, totalSize)
        } finally {
            directFile.delete()
        }

        val input = context.contentResolver.openInputStream(uri) ?: error("Cannot open selected ZIP.")
        var chunkCount = 0
        var totalBytes = 0L
        onProgress(0L, totalSize)
        input.use { source ->
            var finished = false
            while (!finished) {
                // Read a small batch, then upload its large chunks concurrently.
                val batch = ArrayList<Pair<String, ByteArray>>(UPLOAD_PARALLELISM)
                repeat(UPLOAD_PARALLELISM) {
                    if (finished) return@repeat
                    val buffer = ByteArray(CHUNK_SIZE)
                    var used = 0
                    while (used < buffer.size) {
                        val n = source.read(buffer, used, buffer.size - used)
                        if (n < 0) break
                        used += n
                    }
                    if (used == 0) {
                        finished = true
                    } else {
                        val alreadyRead = totalBytes + batch.sumOf { it.second.size.toLong() }
                        if (alreadyRead + used > MAX_UPLOAD_BYTES) error("ZIP exceeds the 500 MiB upload limit.")
                        if (chunkCount + batch.size >= MAX_CHUNKS) error("ZIP exceeds the 500 MiB upload limit.")
                        val bytes = if (used == buffer.size) buffer else buffer.copyOf(used)
                        digest.update(bytes)
                        batch.add("chunk-%03d.part".format(chunkCount + batch.size) to bytes)
                        totalBytes += used
                        if (used < buffer.size) finished = true
                    }
                }
                if (batch.isNotEmpty()) {
                    val completedBytes = java.util.concurrent.atomic.AtomicLong(0L)
                    val uploaded = coroutineScope {
                        batch.map { (filename, bytes) ->
                            async(Dispatchers.IO) {
                                val sha = createBlob(token, bytes)
                                val done = completedBytes.addAndGet(bytes.size.toLong())
                                onProgress(totalBytes - batch.sumOf { it.second.size.toLong() } + done, totalSize)
                                filename to sha
                            }
                        }.awaitAll()
                    }
                    uploaded.forEach { (filename, sha) ->
                        entries.put(JSONObject()
                            .put("path", ".nextcut/jobs/$jobId/$filename")
                            .put("mode", "100644")
                            .put("type", "blob")
                            .put("sha", sha))
                        chunkCount++
                    }
                }
            }
        }
        if (chunkCount == 0) error("The selected ZIP is empty.")
        val manifest = JSONObject()
            .put("schemaVersion", 1)
            .put("jobId", jobId)
            .put("sourceZipName", originalZipName)
            .put("chunkCount", chunkCount)
            .put("maxParallel", maxParallel.coerceIn(1, 5))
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


    suspend fun cancelRenderForJob(token: String, jobId: String): Boolean = withContext(Dispatchers.IO) {
        // The prepare commit starts the workflow before the phone finishes uploading.
        // Retry briefly so cancellation during the first upload seconds can still find it.
        repeat(8) { attempt ->
            val response = executeJson(token, "GET", "$API/repos/$OWNER/$REPO/actions/runs?event=push&branch=main&per_page=100")
            val runs = response.optJSONArray("workflow_runs")
            if (runs != null) {
                for (i in 0 until runs.length()) {
                    val item = runs.getJSONObject(i)
                    val title = item.optString("display_title")
                    val commitMessage = item.optJSONObject("head_commit")?.optString("message").orEmpty()
                    if (title.contains(jobId) || commitMessage.contains(jobId)) {
                        if (item.optString("status") == "completed") return@withContext true
                        executeJson(token, "POST", "$API/repos/$OWNER/$REPO/actions/runs/${item.getLong("id")}/cancel")
                        return@withContext true
                    }
                }
            }
            if (attempt < 7) delay(2_000)
        }
        false
    }

    suspend fun fetchRenderReleases(token: String): List<NextCutProjectRelease> = withContext(Dispatchers.IO) {
        val results = mutableListOf<NextCutProjectRelease>()
        for (page in 1..20) {
            val url = "$API/repos/$OWNER/$REPO/releases?per_page=100&page=$page"
            val req = request(url, token).get().build()
            val pageItems = http.newCall(req).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException("GitHub releases " + response.code + ": " + errorMessage(body))
                }
                org.json.JSONArray(body)
            }
            if (pageItems.length() == 0) break
            for (i in 0 until pageItems.length()) {
                val release = pageItems.getJSONObject(i)
                if (release.optBoolean("draft", false)) continue
                val tag = release.optString("tag_name")
                if (!tag.startsWith("render-")) continue
                val assets = release.optJSONArray("assets") ?: continue
                var video: JSONObject? = null
                var poster: JSONObject? = null
                for (j in 0 until assets.length()) {
                    val asset = assets.getJSONObject(j)
                    val assetName = asset.optString("name").trim().lowercase()
                    // The current render workflow publishes next-cut.mp4. Older builds used
                    // documentary.mp4, so accept both and safely fall back to any MP4 asset.
                    if (assetName == "next-cut.mp4" || assetName == "documentary.mp4") {
                        video = asset
                    } else if (assetName.endsWith(".mp4") && video == null) {
                        video = asset
                    }
                    if (assetName in setOf("documentary-preview.jpg", "thumbnail.jpg", "poster.jpg")) {
                        poster = asset
                    }
                }
                val videoAsset = video ?: continue
                results.add(
                    NextCutProjectRelease(
                        tag = tag,
                        title = release.optString("name").ifBlank { "Next Cut " + tag.removePrefix("render-") },
                        publishedAt = release.optString("published_at").ifBlank { release.optString("created_at") },
                        videoUrl = videoAsset.optString("browser_download_url"),
                        thumbnailUrl = poster?.optString("browser_download_url")?.takeIf { it.isNotBlank() },
                        sizeBytes = videoAsset.optLong("size", 0L)
                    )
                )
            }
            if (pageItems.length() < 100) break
        }
        results.sortedByDescending { it.tag.removePrefix("render-").toLongOrNull() ?: 0L }
    }

    suspend fun fetchRecentCloudJobs(token: String): List<NextCutCloudJob> = withContext(Dispatchers.IO) {
        val response = executeJson(token, "GET", "$API/repos/$OWNER/$REPO/actions/workflows/next-cut-github-render.yml/runs?branch=main&event=push&per_page=30")
        val runs = response.optJSONArray("workflow_runs") ?: org.json.JSONArray()
        var progressReads = 0
        (0 until runs.length()).mapNotNull { index ->
            val item = runs.optJSONObject(index) ?: return@mapNotNull null
            val status = item.optString("status", "queued")
            val title = item.optString("display_title").ifBlank { "Next Cut Render #${item.optInt("run_number")}" }
            val commitMessage = item.optJSONObject("head_commit")?.optString("message").orEmpty()
            val jobId = Regex("job-[a-fA-F0-9]{16}").find("$title $commitMessage")?.value
            val active = status in setOf("queued", "pending", "requested", "waiting", "in_progress")
            val progress = if (active && !jobId.isNullOrBlank() && progressReads < 8) {
                progressReads++
                readRenderProgress(token, jobId)
            } else null
            val runners = progress?.optJSONArray("runners")?.toString().orEmpty()
            NextCutCloudJob(
                id = item.optLong("id"),
                number = item.optInt("run_number"),
                title = title,
                status = status,
                conclusion = item.optString("conclusion"),
                createdAt = item.optString("created_at"),
                url = item.optString("html_url"),
                progressPercent = progress?.optInt("percent", 0)?.coerceIn(0, 100) ?: 0,
                phase = progress?.optString("phase").orEmpty(),
                message = progress?.optString("message").orEmpty(),
                runnersJson = runners
            )
        }
    }

    suspend fun waitForRender(token: String, submittedJob: String, onStatus: (String) -> Unit): NextCutRenderRun =
        withContext(Dispatchers.IO) {
            val jobId = submittedJob.substringBefore("@")
            val commitSha = submittedJob.substringAfter("@")
            val deadline = System.currentTimeMillis() + 3L * 60 * 60 * 1000
            var run: JSONObject? = null
            while (System.currentTimeMillis() < deadline && run == null) {
                // GitHub may attach the path-filtered workflow run to the ZIP-finalization
                // commit rather than the early prepare commit. Correlate by our unique job ID
                // first, and retain SHA matching as a fallback for older runs.
                val response = executeJson(token, "GET", "$API/repos/$OWNER/$REPO/actions/runs?event=push&branch=main&per_page=100")
                val runs = response.optJSONArray("workflow_runs")
                if (runs != null) for (i in 0 until runs.length()) {
                    val item = runs.getJSONObject(i)
                    val title = item.optString("display_title")
                    val commitMessage = item.optJSONObject("head_commit")?.optString("message").orEmpty()
                    val matchesJob = title.contains(jobId) || commitMessage.contains(jobId)
                    if (matchesJob || item.optString("head_sha") == commitSha) { run = item; break }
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
                    val runners = progress.optJSONArray("runners") ?: org.json.JSONArray()
                    onStatus("PROGRESS|" + progress.optInt("percent", 0) + "|" + progress.optString("phase") + "|" + progress.optString("message") + "|" + runners.toString())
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

    private fun errorMessage(body: String): String =
        try { JSONObject(body).optString("message").takeIf { it.isNotBlank() } ?: body.trim().take(500).ifBlank { "Empty error response" } }
        catch (_: Exception) { body.trim().take(500).ifBlank { "Empty error response" } }
}
