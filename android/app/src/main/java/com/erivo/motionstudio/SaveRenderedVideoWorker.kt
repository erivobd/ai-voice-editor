package com.erivo.motionstudio

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SaveRenderedVideoWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        const val UNIQUE_WORK_NAME = "nextcut-save-rendered-video"
        const val KEY_FILE_PATH = "file_path"
        private const val CHANNEL_ID = "nextcut_download_v1"
        private const val NOTIFICATION_ID = 7402
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val path = inputData.getString(KEY_FILE_PATH)
            ?: return@withContext Result.failure(workDataOf("status" to "Rendered MP4 path is missing."))
        val source = File(path)
        if (!source.isFile || source.length() <= 0L) {
            return@withContext Result.failure(workDataOf("status" to "Rendered MP4 was not found. Please render again."))
        }

        var destination: android.net.Uri? = null
        try {
            createNotificationChannel()
            setForeground(foregroundInfo("Saving MP4 to Movies/Next Cut…", 0, false))

            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "NextCut-${System.currentTimeMillis()}.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Next Cut")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }
            destination = applicationContext.contentResolver.insert(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values
            ) ?: error("Android could not create the MP4 file.")

            val total = source.length()
            var copied = 0L
            BufferedInputStream(source.inputStream(), 1024 * 1024).use { input ->
                val outputStream = applicationContext.contentResolver.openOutputStream(destination!!, "w")
                    ?: error("Android could not open the MP4 destination.")
                BufferedOutputStream(outputStream, 1024 * 1024).use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    var lastUpdate = 0L
                    while (true) {
                        if (isStopped) error("Download was stopped.")
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        copied += count
                        if (copied - lastUpdate >= 2L * 1024 * 1024 || copied >= total) {
                            val percent = (copied * 100L / total).toInt().coerceIn(0, 100)
                            setProgress(workDataOf("progress" to percent, "copied_bytes" to copied, "total_bytes" to total))
                            setForeground(foregroundInfo("Saving MP4… $percent%", percent, false))
                            lastUpdate = copied
                        }
                    }
                    output.flush()
                }
            }
            if (copied != total) error("MP4 save was incomplete. Please retry.")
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
        } catch (error: Exception) {
            destination?.let { runCatching { applicationContext.contentResolver.delete(it, null, null) } }
            val message = error.message ?: "Could not save MP4."
            setForeground(foregroundInfo("MP4 save failed: $message", 0, true))
            Result.failure(workDataOf("status" to message))
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Next Cut video downloads", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shows MP4 saving progress"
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
            .setProgress(100, progress.coerceIn(0, 100), false)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }
}
