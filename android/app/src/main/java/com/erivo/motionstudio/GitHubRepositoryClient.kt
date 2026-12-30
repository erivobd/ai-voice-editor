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

data class NextCutRenderRun(val id: Long, val number: Int, val tag: String = "render-$number")
data class NextCutCloudJob(val id: Long, val number: Int, val title: String, val status: String, val conclusion: String, val createdAt: String, val url: String, val progressPercent: Int = 0, val phase: String = "", val message: String = "", val runnersJson: String = "")
data class NextCutProjectRelease(
    val id: Long,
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

    suspend fun authenticatedLogin(token: String): String = withContext(Dispatchers.IO) {
        val profile = executeJson(token, "GET", "$API/user")
        val login = profile.optString("login").trim().lowercase()
        require(login.matches(Regex("[a-z0-9-]{1,39}"))) { "Could not identify the signed-in GitHub account." }
        val repository = executeJson(token, "GET", "$API/repos/$OWNER/$REPO")
        val permissions = repository.optJSONObject("permissions")
        if (permissions == null || (!permissions.optBoolean("push") &&
            !permissions.optBoolean("admin") && !permissions.optBoolean("maintain"))) {
            error("GitHub account @$login needs Write access to $OWNER/$REPO. Ask the repository owner to invite this account as a collaborator.")
        }
        login
    }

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
                    "DELETE" -> if (body != null) builder.delete(body).build() else builder.delete().build()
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
        // The cloud workflow injects @remotion/bundler and @remotion/renderer
        // at the exact remotion version. Uploaded projects only need to declare
        // the Remotion runtime and CLI; this accepts standard generated ZIPs.
        if (!deps.has("remotion") || !deps.has("@remotion/cli")) {
            error("package.json must include both remotion and @remotion/cli.")
        }
        return JSONObject()
            .put("schemaVersion", 1)
            .put("packageJson", Base64.encodeToString(packageBytes, Base64.NO_WRAP))
            .put("packageLock", found["package-lock.json"]?.let { Base64.encodeToString(it, Base64.NO_WRAP) } ?: JSONObject.NULL)
            .put("hasLockfile", found.containsKey("package-lock.json"))
            .put("createdAt", System.currentTimeMillis())
    }


    private fun createSourceRelease(token: String, tag: String, metadata: JSONObject): JSONObject {
        val payload = JSONObject()
            .put("tag_name", tag)
            .put("name", "Next Cut source $tag")
            .put("body", metadata.toString())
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
        val renderId = "job-" + UUID.randomUUID().toString().replace("-", "").take(16)
        onJobId(renderId)
        val totalSize = try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0).takeIf { it > 0L } ?: -1L else -1L
            } ?: -1L
        } catch (_: Exception) { -1L }
        if (totalSize > MAX_UPLOAD_BYTES) error("ZIP exceeds the 500 MiB upload limit.")

        val safeName = originalZipName.substringAfterLast('/').substringAfterLast('\\')
            .ifBlank { "Project.zip" }.take(180)
        val ownerLogin = authenticatedLogin(token)
        val metadata = JSONObject()
            .put("schemaVersion", 2)
            .put("ownerLogin", ownerLogin)
            .put("renderId", renderId)
            .put("projectName", safeName.substringBeforeLast('.', safeName))
            .put("sourceZipName", safeName)
            .put("outputFileName", safeName.substringBeforeLast('.', safeName)
                .replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().ifBlank { "Project" } + ".mp4")
            .put("createdAt", System.currentTimeMillis())
            .put("progress", JSONObject()
                .put("percent", 2).put("stage", "ZIP আপলোড হচ্ছে")
                .put("detail", "ফাইল প্রস্তুত করা হচ্ছে").put("status", "uploading")
                .put("updatedAt", System.currentTimeMillis()))
        val sourceRelease = createSourceRelease(token, "src-$ownerLogin-$renderId", metadata)
        val tempFile = File(context.cacheDir, "nextcut-$renderId.zip")
        try {
            onProgress(0L, totalSize)
            context.contentResolver.openInputStream(uri)?.use { source ->
                tempFile.outputStream().buffered(256 * 1024).use { target ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val n = source.read(buffer)
                        if (n < 0) break
                        target.write(buffer, 0, n)
                    }
                }
            } ?: error("Cannot open selected ZIP.")
            if (tempFile.length() <= 0L) error("The selected ZIP is empty.")
            val asset = uploadReleaseAsset(token, sourceRelease.getString("upload_url"), "project.zip", tempFile) { sent, total ->
                onProgress(sent, total)
            }
            val digest = MessageDigest.getInstance("SHA-256")
            tempFile.inputStream().buffered(256 * 1024).use { input ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            val outputName = metadata.getString("outputFileName")
            val assetUrl = asset.getString("browser_download_url")
            val updatedMeta = JSONObject(metadata.toString()).put("sizeBytes", tempFile.length())
                .put("sha256", sha256)
                .put("sourceAssetUrl", assetUrl)
                .put("progress", JSONObject()
                    .put("percent", 100).put("stage", "আপলোড সম্পন্ন")
                    .put("detail", "পাঁচটি parallel runner-এ রেন্ডার পাঠানো হচ্ছে")
                    .put("status", "queued").put("updatedAt", System.currentTimeMillis()))
            executeJson(token, "PATCH", "$API/repos/$OWNER/$REPO/releases/${sourceRelease.getLong("id")}",
                JSONObject().put("body", updatedMeta.toString()))

            // Commit only a tiny manifest to main. This preserves the original
            // public_repo-only push trigger while the ZIP itself stays in a temporary Release.
            val manifest = JSONObject()
                .put("schemaVersion", 2)
                .put("ownerLogin", ownerLogin)
                .put("renderId", renderId)
                .put("sourceZipName", safeName)
                .put("outputFileName", outputName)
                .put("uploadMode", "release_asset")
                .put("sourceAssetUrl", assetUrl)
                .put("sha256", sha256)
                .put("createdAt", System.currentTimeMillis())
            val manifestBlob = createBlob(token, manifest.toString().toByteArray(Charsets.UTF_8))
            val entries = org.json.JSONArray().put(
                JSONObject()
                    .put("path", ".nextcut/jobs/$renderId/job.json")
                    .put("mode", "100644")
                    .put("type", "blob")
                    .put("sha", manifestBlob)
            )
            val commitSha = commitJob(token, renderId, entries)
            onProgress(tempFile.length(), totalSize)
            "$renderId@$commitSha"
        } catch (error: Exception) {
            try {
                val failed = JSONObject(metadata.toString()).put("progress", JSONObject()
                    .put("percent", 0).put("stage", "আপলোড ব্যর্থ")
                    .put("detail", error.message ?: "ZIP upload failed")
                    .put("status", "failed").put("updatedAt", System.currentTimeMillis()))
                executeJson(token, "PATCH", "$API/repos/$OWNER/$REPO/releases/${sourceRelease.getLong("id")}",
                    JSONObject().put("body", failed.toString()))
            } catch (_: Exception) {}
            throw error
        } finally {
            tempFile.delete()
        }
    }

    suspend fun cancelRenderForJob(token: String, jobId: String): Boolean = withContext(Dispatchers.IO) {
        repeat(8) { attempt ->
            val response = executeJson(token, "GET", "$API/repos/$OWNER/$REPO/actions/workflows/next-cut-tathya-render.yml/runs?event=push&branch=main&per_page=100")
            val runs = response.optJSONArray("workflow_runs")
            if (runs != null) for (i in 0 until runs.length()) {
                val item = runs.getJSONObject(i)
                val commitMessage = item.optJSONObject("head_commit")
                    ?.optString("message").orEmpty()
                if (item.optString("display_title").contains(jobId) || commitMessage.contains(jobId)) {
                    if (item.optString("status") == "completed") return@withContext true
                    executeJson(token, "POST", "$API/repos/$OWNER/$REPO/actions/runs/${item.getLong("id")}/cancel")
                    return@withContext true
                }
            }
            if (attempt < 7) delay(2_000)
        }
        false
    }

    suspend fun fetchRenderReleases(token: String): List<NextCutProjectRelease> = withContext(Dispatchers.IO) {
        val ownerLogin = authenticatedLogin(token)
        val ownedPrefix = "render-$ownerLogin-"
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
                val isLegacyOwnerRelease = ownerLogin == "erivobd" && tag.matches(Regex("render-[0-9]+"))
                if (!tag.startsWith(ownedPrefix) && !isLegacyOwnerRelease) continue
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
                        id = release.optLong("id"),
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
        results.sortedByDescending { it.publishedAt }
    }

    suspend fun deleteRenderRelease(token: String, release: NextCutProjectRelease) = withContext(Dispatchers.IO) {
        val ownerLogin = authenticatedLogin(token)
        require(release.tag.startsWith("render-$ownerLogin-") ||
            (ownerLogin == "erivobd" && release.tag.matches(Regex("render-[0-9]+")))) {
            "You can only delete projects owned by your signed-in GitHub account."
        }
        require(release.id > 0L) { "Invalid release ID. Refresh the project library and try again." }
        executeJson(token, "DELETE", "$API/repos/$OWNER/$REPO/releases/${release.id}")
        // Deleting a release does not remove its Git tag, so remove the tag too.
        val encodedTag = java.net.URLEncoder.encode(release.tag, "UTF-8").replace("+", "%20")
        executeJson(token, "DELETE", "$API/repos/$OWNER/$REPO/git/refs/tags/$encodedTag")
    }

    suspend fun fetchRecentCloudJobs(token: String): List<NextCutCloudJob> = withContext(Dispatchers.IO) {
        val response = executeJson(token, "GET", "$API/repos/$OWNER/$REPO/actions/workflows/next-cut-tathya-render.yml/runs?branch=main&event=push&per_page=30")
        val runs = response.optJSONArray("workflow_runs") ?: org.json.JSONArray()
        var progressReads = 0
        (0 until runs.length()).mapNotNull { index ->
            val item = runs.optJSONObject(index) ?: return@mapNotNull null
            val title = item.optString("display_title").ifBlank { "Next Cut Render #${item.optInt("run_number")}" }
            val jobId = Regex("job-[a-fA-F0-9]{16}").find(title)?.value
            // Limit progress-file lookups to protect the GitHub API rate limit.
            val progress = if (!jobId.isNullOrBlank() && progressReads < 8) {
                progressReads++
                readRenderProgress(token, jobId)
            } else null
            NextCutCloudJob(
                id = item.optLong("id"), number = item.optInt("run_number"), title = title,
                status = item.optString("status", "queued"), conclusion = item.optString("conclusion"),
                createdAt = item.optString("created_at"), url = item.optString("html_url"),
                progressPercent = progress?.optInt("percent", 0)?.coerceIn(0,100) ?: 0,
                phase = progress?.optString("phase").orEmpty(),
                message = progress?.optString("message").orEmpty(),
                runnersJson = progress?.optJSONArray("runners")?.toString().orEmpty()
            )
        }
    }

    suspend fun waitForRender(token: String, submittedJob: String, onStatus: (String) -> Unit): NextCutRenderRun =
        withContext(Dispatchers.IO) {
            val renderId = submittedJob.substringBefore("@")
            val commitSha = submittedJob.substringAfter("@", "").trim()
            require(commitSha.matches(Regex("[0-9a-fA-F]{40}"))) {
                "Invalid render job reference. Please upload the project ZIP again."
            }
            val deadline = System.currentTimeMillis() + 3L * 60 * 60 * 1000
            var run: JSONObject? = null
            while (System.currentTimeMillis() < deadline && run == null) {
                val response = executeJson(token, "GET", "$API/repos/$OWNER/$REPO/actions/workflows/next-cut-tathya-render.yml/runs?event=push&branch=main&per_page=100")
                val runs = response.optJSONArray("workflow_runs")
                if (runs != null) for (i in 0 until runs.length()) {
                    val item = runs.getJSONObject(i)
                    if (item.optString("head_sha") == commitSha) { run = item; break }
                }
                if (run == null) {
                    onStatus("GitHub job queued…")
                    delay(8_000)
                }
            }
            val found = run ?: error("GitHub did not create a render workflow run for $renderId.")
            val id = found.getLong("id")
            val runNumber = found.optInt("run_number")
            while (System.currentTimeMillis() < deadline) {
                val result = executeJson(token, "GET", "$API/repos/$OWNER/$REPO/actions/runs/$id")
                val status = result.optString("status")
                val conclusion = result.optString("conclusion")
                val progress = readRenderProgress(token, renderId)
                if (progress != null) {
                    val runners = progress.optJSONArray("runners")?.toString().orEmpty()
                    onStatus("PROGRESS|${progress.optInt("percent",0)}|${progress.optString("phase")}|${progress.optString("message")}|$runners")
                } else {
                    onStatus(if (status == "queued") "Render queued…" else "GitHub render starting…")
                }
                if (status == "completed") {
                    val ownerLogin = authenticatedLogin(token)
                    val releaseTag = "render-$ownerLogin-$renderId"
                    val release = try {
                        executeJson(token, "GET", "$API/repos/$OWNER/$REPO/releases/tags/$releaseTag")
                    } catch (_: Exception) {
                        null
                    }
                    val assets = release?.optJSONArray("assets") ?: org.json.JSONArray()
                    var hasMp4 = false
                    for (i in 0 until assets.length()) {
                        if (assets.getJSONObject(i).optString("name").endsWith(".mp4", true)) hasMp4 = true
                    }
                    // A telemetry/cleanup step may fail after the MP4 was successfully published.
                    // Trust the actual release asset, not only the overall Actions conclusion.
                    if (hasMp4) return@withContext NextCutRenderRun(id, runNumber, releaseTag)
                    error("GitHub render failed: $conclusion. The MP4 release asset was not published. Check the Actions log.")
                }
                delay(10_000)
            }
            error("Render is taking longer than expected. Check GitHub Actions.")
        }

    private fun readRenderProgress(token: String, renderId: String): JSONObject? {
        return try {
            // The initial progress file is telemetry only. If its write conflicted,
            // runner-specific records still provide a complete live progress view.
            val base = try {
                val file = executeJson(token, "GET", "$API/repos/$OWNER/$REPO/contents/.nextcut/jobs/$renderId/progress.json?ref=main")
                val encoded = file.optString("content").replace("\\n", "")
                if (encoded.isBlank()) JSONObject() else JSONObject(String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8))
            } catch (_: Exception) { JSONObject() }
            val runners = org.json.JSONArray()
            var total = 0.0
            var completed = 0
            for (index in 0 until 5) {
                val chunk = try {
                    val item = executeJson(token, "GET", "$API/repos/$OWNER/$REPO/contents/.nextcut/jobs/$renderId/chunk-progress-$index.json?ref=main")
                    val content = item.optString("content").replace("\\n", "")
                    if (content.isBlank()) JSONObject() else JSONObject(String(Base64.decode(content, Base64.DEFAULT), Charsets.UTF_8))
                } catch (_: Exception) { JSONObject() }
                val value = chunk.optDouble("progress", 0.0).coerceIn(0.0, 1.0)
                total += value
                if (value >= 1.0) completed++
                runners.put(JSONObject()
                    .put("runner", index + 1)
                    .put("progress", (value * 100.0).toInt())
                    .put("status", if (value >= 1.0) "completed" else if (chunk.has("progress")) "running" else "queued")
                    .put("message", chunk.optString("message", "Waiting for runner")))
            }
            val average = total / 5.0
            val aggregatePercent = (10 + (average * 85.0).toInt()).coerceIn(10, 95)
            base.put("percent", maxOf(base.optInt("percent", 8), aggregatePercent))
                .put("phase", if (completed == 5) "Combining" else "Rendering")
                .put("message", "Five runners · $completed/5 complete")
                .put("completedChunks", completed)
                .put("totalChunks", 5)
                .put("runners", runners)
            base
        } catch (_: Exception) { null }
    }

    private fun errorMessage(body: String): String =
        try { JSONObject(body).optString("message").takeIf { it.isNotBlank() } ?: body.trim().take(500).ifBlank { "Empty error response" } }
        catch (_: Exception) { body.trim().take(500).ifBlank { "Empty error response" } }
}
