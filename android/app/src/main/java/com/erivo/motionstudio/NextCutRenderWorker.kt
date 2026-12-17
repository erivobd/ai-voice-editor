package com.erivo.motionstudio

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.runBlocking

class NextCutRenderWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        const val UNIQUE_WORK_NAME = "nextcut-cloud-render"
        const val TAG = "nextcut-render"
        const val KEY_ZIP_URI = "zip_uri"
        private const val CHANNEL_ID = "nextcut_render_v2"
        private const val NOTIFICATION_ID = 7401
    }

    override suspend fun doWork(): Result {
        val uriText = inputData.getString(KEY_ZIP_URI)
            ?: return Result.failure(workDataOf("status" to "Project ZIP URI is missing."))
        val token = GitHubDeviceAuth.getToken(applicationContext)
            ?: return Result.failure(workDataOf("status" to "GitHub connection is missing. Please reconnect GitHub."))

        return try {
            createNotificationChannel()
            publishState(0, "Uploading project ZIP to GitHub…", "Uploading")
            setForeground(foregroundInfo("Uploading project ZIP…", 0, false))

            if (GitHubDeviceAuth.validateToken(token) == false) {
                return Result.failure(workDataOf("status" to "GitHub authorization expired. Reconnect GitHub in Settings."))
            }

            val submittedJob = GitHubRepositoryClient.uploadZip(
                applicationContext, Uri.parse(uriText), token
            ) { uploaded, _ ->
                runBlocking {
                    publishState(0, "Uploading ZIP chunks… ($uploaded)", "Uploading")
                    setForeground(foregroundInfo("Uploading ZIP chunks… ($uploaded)", 0, false))
                }
            }

            val run = GitHubRepositoryClient.waitForRender(token, submittedJob) { message ->
                runBlocking {
                    if (message.startsWith("PROGRESS|")) {
                        val parts = message.split("|", limit = 4)
                        val percent = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 99) ?: 0
                        val phase = parts.getOrNull(2).orEmpty()
                        val detail = parts.getOrNull(3).orEmpty()
                        publishState(percent, detail.ifBlank { phase }, phase)
                        setForeground(foregroundInfo("$phase · $detail", percent, false))
                    } else {
                        publishState(0, message, "Queued")
                        setForeground(foregroundInfo(message, 0, false))
                    }
                }
            }

            publishState(96, "Render finished. Connecting video preview…", "Preparing preview")
            setForeground(foregroundInfo("Connecting video preview…", 96, false))
            val previewUrl = GitHubRepositoryClient.renderedMp4Url(run)
            publishState(100, "Preview ready. Video will stream online. Tap Download MP4 only to save it.", "Preview ready")
            setForeground(foregroundInfo("Preview ready. Streaming online.", 100, true))
            Result.success(workDataOf(
                "progress" to 100,
                "status" to "Preview ready. Video will stream online. Tap Download MP4 only to save it.",
                "preview_url" to previewUrl
            ))
        } catch (error: Exception) {
            val message = error.message ?: "Cloud render failed."
            publishState(0, message, "Failed")
            setForeground(foregroundInfo("Render failed: $message", 0, true))
            Result.failure(workDataOf("status" to message))
        }
    }

    private suspend fun publishState(percent: Int, status: String, phase: String) {
        setProgress(workDataOf(
            "progress" to percent.coerceIn(0, 100),
            "status" to status.take(500),
            "phase" to phase.take(80)
        ))
    }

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
