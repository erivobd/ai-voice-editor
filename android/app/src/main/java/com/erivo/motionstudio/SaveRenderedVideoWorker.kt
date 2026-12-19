package com.erivo.motionstudio

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class SaveRenderedVideoWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        const val UNIQUE_WORK_NAME = "nextcut-save-rendered-video"
        const val KEY_DOWNLOAD_URL = "download_url"
        private const val CHANNEL_ID = "nextcut_download_v1"
        private const val NOTIFICATION_ID = 7402
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(900, TimeUnit.SECONDS)
        .callTimeout(1200, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val downloadUrl = inputData.getString(KEY_DOWNLOAD_URL)
            ?.takeIf { it.startsWith("https://github.com/") }
            ?: return@withContext Result.failure(workDataOf("status" to "Secure MP4 download URL is missing."))

        var destination: Uri? = null
        try {
            createNotificationChannel()
            setForeground(foregroundInfo("Downloading MP4 to Movies/Next Cut…", 0, false))

            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, Uri.parse(downloadUrl).lastPathSegment?.let { Uri.decode(it) }?.takeIf { it.endsWith(".mp4", true) } ?: "Rendered-video.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Next Cut")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }
            destination = applicationContext.contentResolver.insert(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values
            ) ?: error("Android could not create the MP4 file.")

            val request = Request.Builder()
                .url(downloadUrl)
                .header("Accept", "application/octet-stream")
                .header("User-Agent", "NextCut-Android")
                .get()
                .build()

            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("MP4 download failed (${response.code}).")
                val body = response.body ?: error("The MP4 download returned an empty response.")
                val total = body.contentLength()
                var copied = 0L
                body.byteStream().use { input ->
                    val outputStream = applicationContext.contentResolver.openOutputStream(destination!!, "w")
                        ?: error("Android could not open the MP4 destination.")
                    outputStream.buffered(256 * 1024).use { output ->
                        val buffer = ByteArray(256 * 1024)
                        var lastUpdate = 0L
                        while (true) {
                            if (isStopped) throw CancellationException("MP4 download was cancelled.")
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            copied += count
                            if (copied - lastUpdate >= 1024L * 1024L || (total > 0L && copied >= total)) {
                                val percent = if (total > 0L) (copied * 100L / total).toInt().coerceIn(0, 100) else 0
                                setProgress(workDataOf("progress" to percent, "copied_bytes" to copied, "total_bytes" to total))
                                setForeground(foregroundInfo(
                                    if (total > 0L) "Downloading MP4… $percent%" else "Downloading MP4… ${copied / (1024 * 1024)} MB",
                                    percent, false
                                ))
                                lastUpdate = copied
                            }
                        }
                        output.flush()
                    }
                }
                if (copied <= 0L || (total > 0L && copied != total)) {
                    error("MP4 download was incomplete. Please retry.")
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val ready = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                applicationContext.contentResolver.update(destination!!, ready, null, null)
            }
            setForeground(foregroundInfo("MP4 saved to Movies/Next Cut.", 100, true))
            Result.success(workDataOf(
                "progress" to 100,
                "status" to "MP4 saved to Movies/Next Cut.",
                "saved_uri" to destination.toString()
            ))
        } catch (cancelled: CancellationException) {
            destination?.let { runCatching { applicationContext.contentResolver.delete(it, null, null) } }
            throw cancelled
        } catch (error: Exception) {
            destination?.let { runCatching { applicationContext.contentResolver.delete(it, null, null) } }
            val message = error.message ?: "Could not download MP4."
            if (isTransientNetworkError(error)) {
                setForeground(foregroundInfo("Network interrupted. MP4 download will retry when online.", 0, false))
                Result.retry()
            } else {
                setForeground(foregroundInfo("MP4 download failed: $message", 0, true))
                Result.failure(workDataOf("status" to message))
            }
        }
    }

    private fun isTransientNetworkError(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (current is java.io.IOException) return true
            val message = current.message.orEmpty().lowercase()
            if (listOf("timeout", "connection reset", "network", "socket", "failed to connect", "unable to resolve").any { it in message }) return true
            current = current.cause
        }
        return false
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Next Cut video downloads", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shows MP4 download progress"
                }
            )
        }
    }

    private fun foregroundInfo(message: String, progress: Int, finished: Boolean): ForegroundInfo {
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Next Cut · MP4 Download")
            .setContentText(message.take(120))
            .setOngoing(!finished)
            .setOnlyAlertOnce(true)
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
