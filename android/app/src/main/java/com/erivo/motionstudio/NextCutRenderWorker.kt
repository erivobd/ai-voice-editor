package com.erivo.motionstudio

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

class NextCutRenderWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        const val UNIQUE_WORK_NAME = "nextcut-cloud-render"
        const val TAG = "nextcut-render"
        const val KEY_ZIP_URI = "zip_uri"
        const val KEY_ZIP_NAME = "zip_name"
        const val KEY_PARALLEL_JOBS = "parallel_jobs"
        private const val CHANNEL_ID = "nextcut_render_v2"
        private const val NOTIFICATION_ID = 7401

        fun clearSavedJob(context: Context, uri: Uri) {
            val uriKey = java.security.MessageDigest.getInstance("SHA-256")
                .digest(uri.toString().toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            context.getSharedPreferences("nextcut_cloud_jobs", Context.MODE_PRIVATE)
                .edit().remove("submitted_job_$uriKey").apply()
        }
    }

    override suspend fun doWork(): Result {
        val uriText = inputData.getString(KEY_ZIP_URI)
            ?: return Result.failure(workDataOf("status" to "Project ZIP URI is missing."))
        val zipName = inputData.getString(KEY_ZIP_NAME)?.takeIf { it.isNotBlank() } ?: "Project.zip"
        val baseName = zipName.substringAfterLast('/').substringBeforeLast('.', zipName).replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().ifBlank { "Project" }
        val outputFileName = "$baseName.mp4"
        val token = GitHubDeviceAuth.getToken(applicationContext)
            ?: return Result.failure(workDataOf("status" to "GitHub connection is missing. Please reconnect GitHub."))

        var activeJobId: String? = null
        val jobPrefs = applicationContext.getSharedPreferences("nextcut_cloud_jobs", Context.MODE_PRIVATE)
        val uriKey = java.security.MessageDigest.getInstance("SHA-256")
            .digest(uriText.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val savedJobKey = "submitted_job_$uriKey"
        return try {
            createNotificationChannel()
            publishState(0, "Checking cloud job status…", "Reconnecting")
            setForeground(foregroundInfo("Uploading project ZIP…", 0, false))

            if (GitHubDeviceAuth.validateToken(token) == false) {
                return Result.failure(workDataOf("status" to "GitHub authorization expired. Reconnect GitHub in Settings."))
            }

            var uploadedBytes = 0L
            var totalZipBytes = -1L
            var lastProgressAt = 0L
            var lastReportedBytes = 0L
            val parallelJobs = inputData.getInt(KEY_PARALLEL_JOBS, 5).coerceIn(1, 5)
            // Once GitHub has accepted the complete ZIP, persist its cloud job reference.
            // A temporary loss of connectivity must resume monitoring, never upload again.
            var submittedJob = jobPrefs.getString(savedJobKey, null)
            if (submittedJob.isNullOrBlank()) {
                publishState(0, "Uploading project ZIP to GitHub…", "Uploading")
                setForeground(foregroundInfo("Uploading project ZIP…", 0, false))
                submittedJob = GitHubRepositoryClient.uploadZip(
                applicationContext, Uri.parse(uriText), token, originalZipName = zipName, maxParallel = parallelJobs,
                onJobId = { id ->
                    activeJobId = id
                    runBlocking { publishState(0, "Preparing upload · $id", "Uploading", jobId = id) }
                }
                ) { uploaded, total ->
                    uploadedBytes = uploaded
                totalZipBytes = total
                val now = SystemClock.elapsedRealtime()
                val shouldPublish = now - lastProgressAt >= 500L ||
                    uploaded - lastReportedBytes >= 2L * 1024L * 1024L ||
                    (total > 0L && uploaded >= total)
                if (shouldPublish) {
                    val percent = if (total > 0L) (uploaded * 100L / total).toInt().coerceIn(0, 99) else -1
                    val amount = if (total > 0L) "${formatMb(uploaded)} / ${formatMb(total)} MB" else "${formatMb(uploaded)} MB uploaded"
                    val detail = if (percent >= 0) "ZIP upload · $percent% · $amount" else "ZIP upload · $amount"
                    runBlocking {
                        publishState(0, detail, "Uploading", percent, uploaded, total, activeJobId)
                        setForeground(foregroundInfo(detail, percent.coerceAtLeast(0), false))
                    }
                    lastProgressAt = now
                    lastReportedBytes = uploaded
                }
                }
                jobPrefs.edit().putString(savedJobKey, submittedJob).apply()
                activeJobId = submittedJob.substringBefore("@")
                publishState(0, "ZIP uploaded. Cloud job saved. Waiting for render…", "Queued", 100, uploadedBytes, totalZipBytes, activeJobId)
            } else {
                activeJobId = submittedJob.substringBefore("@")
                publishState(0, "Internet restored. Reconnecting to cloud render…", "Reconnecting", jobId = activeJobId)
                setForeground(foregroundInfo("Reconnecting to cloud render…", 0, false))
            }

            val cloudJob = submittedJob ?: error("Cloud job reference is missing after upload.")
            val run = GitHubRepositoryClient.waitForRender(token, cloudJob) { message ->
                runBlocking {
                    if (message.startsWith("PROGRESS|")) {
                        val parts = message.split("|", limit = 5)
                        val percent = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 99) ?: 0
                        val phase = parts.getOrNull(2).orEmpty()
                        val detail = parts.getOrNull(3).orEmpty()
                        val runnerProgress = parts.getOrNull(4).orEmpty()
                        publishState(percent, detail.ifBlank { phase }, phase, jobId = activeJobId, runnerProgress = runnerProgress)
                        setForeground(foregroundInfo("$phase · $detail", percent, false))
                    } else {
                        publishState(0, message, "Queued", jobId = activeJobId)
                        setForeground(foregroundInfo(message, 0, false))
                    }
                }
            }

            val previewUrl = "https://github.com/erivobd/ai-voice-editor/releases/download/render-" + run.number + "/" + Uri.encode(outputFileName).replace("+", "%20")
            publishState(100, "Render complete. Stream the preview online, then download only if you want to save it.", "Preview ready")
            setForeground(foregroundInfo("Render complete. Online preview is ready.", 100, true))
            jobPrefs.edit().remove(savedJobKey).apply()
            Result.success(workDataOf(
                "progress" to 100,
                "status" to "Preview ready. Watch online, then tap Download MP4 to save it.",
                "preview_url" to previewUrl,
                "file_name" to outputFileName
            ))
        } catch (cancelled: CancellationException) {
            // WorkManager may stop this worker when Android loses connectivity or reclaims
            // background execution. Never cancel the remote GitHub render in that case.
            // The saved job reference lets the next worker instance resume monitoring.
            throw cancelled
        } catch (error: Exception) {
            val message = error.message ?: "Cloud render temporarily unavailable."
            if (isTransientNetworkError(error)) {
                publishState(0, "Connection interrupted. Cloud render is kept running. Waiting for internet…", "Reconnecting", jobId = activeJobId)
                setForeground(foregroundInfo("Connection interrupted. Cloud render continues online.", 0, false))
                Result.retry()
            } else {
                // A completed failed GitHub run must not remain the saved job for this ZIP.
                // Otherwise pressing Render again reattaches to the same failed run forever.
                val terminalCloudFailure =
                    message.startsWith("GitHub render failed:", ignoreCase = true) ||
                    message.contains("GitHub did not create a render workflow run", ignoreCase = true)
                if (terminalCloudFailure) {
                    jobPrefs.edit().remove(savedJobKey).apply()
                }
                publishState(0, message, "Failed", jobId = if (terminalCloudFailure) null else activeJobId)
                setForeground(foregroundInfo("Render failed: $message", 0, true))
                Result.failure(workDataOf("status" to message))
            }
        }
    }

    private suspend fun publishState(
        percent: Int,
        status: String,
        phase: String,
        uploadPercent: Int = -1,
        uploadedBytes: Long = 0L,
        totalBytes: Long = -1L,
        jobId: String? = null,
        runnerProgress: String = ""
    ) {
        setProgress(workDataOf(
            "progress" to percent.coerceIn(0, 100),
            "status" to status.take(500),
            "phase" to phase.take(80),
            "upload_percent" to uploadPercent.coerceIn(-1, 100),
            "uploaded_bytes" to uploadedBytes.coerceAtLeast(0L),
            "total_bytes" to totalBytes,
            "job_id" to (jobId ?: ""),
            "runner_progress" to runnerProgress.take(4000)
        ))
    }

    private fun isTransientNetworkError(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (current is java.io.IOException) return true
            val message = current.message.orEmpty().lowercase()
            if (listOf("network", "socket", "timeout", "connection reset", "unable to resolve", "failed to connect", "no route to host").any { it in message }) return true
            current = current.cause
        }
        return false
    }

    private fun formatMb(bytes: Long): String =
        String.format(java.util.Locale.US, "%.1f", bytes / (1024.0 * 1024.0))

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Next Cut notifications", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Shows upload and cloud video rendering progress"
                }
            )
        }
    }

    private fun foregroundInfo(message: String, progress: Int, finished: Boolean): ForegroundInfo {
        val openApp = PendingIntent.getActivity(
            applicationContext, 0,
            Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(if (finished) "Next Cut" else "Next Cut · Cloud Render")
            .setContentText(message.take(120))
            .setContentIntent(openApp)
            .setOngoing(!finished)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setProgress(100, progress.coerceIn(0, 100), !finished && progress == 0)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }
}
