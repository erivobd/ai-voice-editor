package com.erivo.motionstudio

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import androidx.core.view.WindowCompat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.NetworkType
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.compose.runtime.livedata.observeAsState
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

private val Context.settingsStore by preferencesDataStore(name = "next_cut_settings")
private val KEY_DARK = booleanPreferencesKey("dark_theme")
private val KEY_ENGLISH = booleanPreferencesKey("english_language")
private val KEY_PARALLEL_JOBS = intPreferencesKey("parallel_jobs")
private val ElectricBlue = NextCutPalette.Gold
private val Violet = NextCutPalette.Cyan
private val Mint = NextCutPalette.Green
private val Night = NextCutPalette.Background
private val MacGraphite = NextCutPalette.Surface
private val MacSilver = NextCutPalette.TextSecondary

class MainActivity : ComponentActivity() {
    private var activeDownloadId = -1L
    private val downloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val completedId = intent?.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L) ?: -1L
            if (completedId != activeDownloadId) return
            val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val query = DownloadManager.Query().setFilterById(completedId)
            manager.query(query)?.use { cursor ->
                if (cursor.moveToFirst() && cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_FAILED) {
                    Toast.makeText(this@MainActivity, "Update download failed. Please try again.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(downloadReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(downloadReceiver, filter)
        enableEdgeToEdge()
        setContent {
            NextCutApp(applicationContext, onDownloadUpdate = { update ->
                activeDownloadId = AppUpdater.enqueueDownload(this, update)
                activeDownloadId
            }, onInstallUpdate = { downloadId ->
                if (!packageManager.canRequestPackageInstalls()) {
                    Toast.makeText(this, "Allow Next Cut to install unknown apps, then tap Install again.", Toast.LENGTH_LONG).show()
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                } else {
                    val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                    val uri = manager.getUriForDownloadedFile(downloadId)
                    if (uri == null) {
                        Toast.makeText(this, "Downloaded APK not found. Please download again.", Toast.LENGTH_LONG).show()
                    } else {
                        val installIntent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "application/vnd.android.package-archive")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        try { startActivity(installIntent) }
                        catch (_: Exception) { Toast.makeText(this, "Could not open APK installer.", Toast.LENGTH_LONG).show() }
                    }
                }
            })
        }
    }

    override fun onDestroy() {
        try { unregisterReceiver(downloadReceiver) } catch (_: Exception) {}
        super.onDestroy()
    }
}

@Composable
private fun NextCutApp(context: Context, onDownloadUpdate: (AppReleaseUpdate) -> Long, onInstallUpdate: (Long) -> Unit) {
    val scope = rememberCoroutineScope()
    val prefs by context.settingsStore.data.collectAsState(initial = null)
    var page by remember { mutableIntStateOf(0) }
    var zipUri by remember { mutableStateOf<Uri?>(null) }
    var zipName by remember { mutableStateOf<String?>(null) }
    var validation by remember { mutableStateOf<String?>(null) }
    var validating by remember { mutableStateOf(false) }
    var updateInfo by remember { mutableStateOf<AppReleaseUpdate?>(null) }
    var updateDialog by remember { mutableStateOf(false) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var updateError by remember { mutableStateOf<String?>(null) }
    var updateDownloadId by remember { mutableStateOf<Long?>(null) }
    var updateDownloadProgress by remember { mutableIntStateOf(0) }
    var updateDownloadStatus by remember { mutableStateOf("Preparing update…") }
    var updateProgressDialog by remember { mutableStateOf(false) }
    var githubConnected by remember { mutableStateOf(GitHubDeviceAuth.getToken(context) != null) }
    var githubBusy by remember { mutableStateOf(false) }
    var githubCode by remember { mutableStateOf<String?>(null) }
    var githubMessage by remember { mutableStateOf<String?>(null) }
    var githubExpiredDialog by remember { mutableStateOf(false) }
    val renderPrefs = remember { context.getSharedPreferences("nextcut_render_state", Context.MODE_PRIVATE) }
    var renderWorkId by remember { mutableStateOf(renderPrefs.getString("last_work_id", null)) }

    // Recover the actual active unique-work ID after app restarts or KEEP deduplication.
    // Otherwise the UI can observe a newly-created request ID that WorkManager never enqueued.
    LaunchedEffect(Unit) {
        val activeWorkId = withContext(Dispatchers.IO) {
            runCatching {
                WorkManager.getInstance(context)
                    .getWorkInfosForUniqueWork(NextCutRenderWorker.UNIQUE_WORK_NAME)
                    .get()
                    .firstOrNull { !it.state.isFinished }
                    ?.id
                    ?.toString()
            }.getOrNull()
        }
        if (!activeWorkId.isNullOrBlank() && activeWorkId != renderWorkId) {
            renderPrefs.edit().putString("last_work_id", activeWorkId).apply()
            renderWorkId = activeWorkId
        }
    }

    val renderWorkLiveData = remember(renderWorkId) {
        renderWorkId?.let { runCatching { java.util.UUID.fromString(it) }.getOrNull() }
            ?.let { WorkManager.getInstance(context).getWorkInfoByIdLiveData(it) }
    }
    val renderWork by (renderWorkLiveData?.observeAsState() ?: remember { mutableStateOf<WorkInfo?>(null) })
    val rendering = renderWork?.state == WorkInfo.State.RUNNING || renderWork?.state == WorkInfo.State.ENQUEUED || renderWork?.state == WorkInfo.State.BLOCKED
    val renderProgress = if (renderWork?.state == WorkInfo.State.SUCCEEDED) 100 else renderWork?.progress?.getInt("progress", 0) ?: 0
    val renderStatus = when (renderWork?.state) {
        WorkInfo.State.SUCCEEDED -> renderWork?.outputData?.getString("status") ?: "Render complete!"
        WorkInfo.State.FAILED -> renderWork?.outputData?.getString("status") ?: "Render failed."
        WorkInfo.State.CANCELLED -> "Render cancelled."
        WorkInfo.State.RUNNING -> renderWork?.progress?.getString("status") ?: "Cloud render is running…"
        WorkInfo.State.ENQUEUED -> "Render is queued and will start automatically…"
        WorkInfo.State.BLOCKED -> "Render is waiting to start…"
        else -> null
    }
    val renderPhase = renderWork?.progress?.getString("phase").orEmpty()
    val runnerProgress = renderWork?.progress?.getString("runner_progress").orEmpty()
    val uploadProgress = renderWork?.progress?.getInt("upload_percent", -1) ?: -1
    val uploadedBytes = renderWork?.progress?.getLong("uploaded_bytes", 0L) ?: 0L
    val uploadTotalBytes = renderWork?.progress?.getLong("total_bytes", -1L) ?: -1L
    val previewUrl = renderWork?.outputData?.getString("preview_url")
    val dark = prefs?.get(KEY_DARK) ?: true
    val english = prefs?.get(KEY_ENGLISH) ?: false
    val parallelJobs = 5

    suspend fun checkForUpdates(showUpToDate: Boolean) {
        checkingUpdate = true
        updateError = null
        try {
            updateInfo = AppUpdater.checkLatest(context)
            if (updateInfo != null) updateDialog = true
            else if (showUpToDate) updateError = if (english) "You're using the latest version." else "তুমি সর্বশেষ ভার্সন ব্যবহার করছো।"
        } catch (e: Exception) {
            val detail = e.message?.take(180).orEmpty()
            if (showUpToDate) updateError = if (english) {
                "Could not check for updates. $detail"
            } else {
                "আপডেট চেক করা যায়নি। কারণ: ${detail.ifBlank { "অজানা নেটওয়ার্ক সমস্যা" }}"
            }
        } finally { checkingUpdate = false }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        val savedToken = GitHubDeviceAuth.getToken(context)
        if (savedToken != null) {
            when (GitHubDeviceAuth.validateToken(savedToken)) {
                false -> {
                    GitHubDeviceAuth.clearToken(context)
                    githubConnected = false
                    githubExpiredDialog = true
                    githubMessage = if (english) "Your GitHub authorization has expired or was revoked." else "GitHub অনুমতি বাতিল হয়েছে বা Token আর কাজ করছে না।"
                }
                else -> githubConnected = true
            }
        }
        checkForUpdates(showUpToDate = false)
    }

    LaunchedEffect(updateDownloadId) {
        val id = updateDownloadId ?: return@LaunchedEffect
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        while (true) {
            val query = DownloadManager.Query().setFilterById(id)
            val cursor = manager.query(query)
            var finished = false
            cursor?.use { c ->
                if (c.moveToFirst()) {
                    val downloaded = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                    val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    updateDownloadProgress = if (total > 0) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
                    when (status) {
                        DownloadManager.STATUS_PENDING -> updateDownloadStatus = if (english) "Waiting to download…" else "ডাউনলোড শুরু হওয়ার অপেক্ষায়…"
                        DownloadManager.STATUS_RUNNING -> updateDownloadStatus = if (english) "Downloading update package…" else "আপডেট ডাউনলোড হচ্ছে…"
                        DownloadManager.STATUS_PAUSED -> updateDownloadStatus = if (english) "Download paused. Waiting for network…" else "ডাউনলোড সাময়িক থেমেছে, নেটওয়ার্কের অপেক্ষায়…"
                        DownloadManager.STATUS_SUCCESSFUL -> { updateDownloadProgress = 100; updateDownloadStatus = if (english) "Download complete. Tap Install." else "ডাউনলোড সম্পন্ন। Install চাপো।"; finished = true }
                        DownloadManager.STATUS_FAILED -> { updateDownloadStatus = if (english) "Download failed. Please try again." else "ডাউনলোড ব্যর্থ হয়েছে। আবার চেষ্টা করো।"; finished = true }
                    }
                } else {
                    updateDownloadStatus = if (english) "Download not found." else "ডাউনলোডটি খুঁজে পাওয়া যায়নি।"
                    finished = true
                }
            }
            if (finished) break
            delay(500)
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            zipUri = uri
            zipName = context.contentResolver.query(
                uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Project.zip"
            validation = null
        }
    }

    val scheme = if (dark) darkColorScheme(
        primary = NextCutPalette.Blue, onPrimary = Color(0xFF07111F),
        primaryContainer = Color(0xFF203B5B), onPrimaryContainer = Color(0xFFDCEBFF),
        secondary = NextCutPalette.Cyan, onSecondary = Color(0xFF06201F),
        tertiary = Color(0xFF77D6B1), background = NextCutPalette.Background, onBackground = NextCutPalette.TextPrimary,
        surface = NextCutPalette.Surface, onSurface = NextCutPalette.TextPrimary,
        surfaceVariant = NextCutPalette.SurfaceElevated, onSurfaceVariant = NextCutPalette.TextSecondary,
        outline = NextCutPalette.Border, outlineVariant = NextCutPalette.Border, error = Color(0xFFFF7B82)
    ) else lightColorScheme(
        primary = Color(0xFF245D9C), onPrimary = Color.White,
        primaryContainer = Color(0xFFD8E8FF), onPrimaryContainer = Color(0xFF12365D),
        secondary = Color(0xFF006B68), onSecondary = Color.White,
        tertiary = Color(0xFF23765B), background = Color(0xFFF5F7FB), onBackground = Color(0xFF152033),
        surface = Color.White, onSurface = Color(0xFF152033),
        surfaceVariant = Color(0xFFEAF0F7), onSurfaceVariant = Color(0xFF526176),
        outline = Color(0xFFB8C5D5), outlineVariant = Color(0xFFD7E0EA), error = Color(0xFFB3261E)
    )

    SideEffect {
        val activity = context as? ComponentActivity
        activity?.window?.let { window ->
            window.statusBarColor = scheme.background.toArgb()
            window.navigationBarColor = scheme.surface.toArgb()
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }

    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalContentColor provides scheme.onBackground) {
        Box(Modifier.fillMaxSize().background(scheme.background)) {
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                bottomBar = {
                    GlassBottomBar(page = page, dark = dark, english = english, onSelect = { page = it })
                }
            ) { padding ->
                AnimatedContent(
                    targetState = page,
                    modifier = Modifier.fillMaxSize().padding(padding),
                    transitionSpec = {
                        (fadeIn(tween(260)) + slideInVertically(tween(300)) { it / 18 }) togetherWith fadeOut(tween(160))
                    },
                    label = "mainPageTransition"
                ) { target ->
                    when (target) {
                        0 -> HomePage(
                            english, dark, zipName, validation, validating,
                            githubConnected = githubConnected, rendering = rendering,
                            renderStatus = renderStatus, renderProgress = renderProgress,
                            renderedFile = previewUrl,
                            onStartRender = {
                                val uri = zipUri
                                val token = GitHubDeviceAuth.getToken(context)
                                if (uri == null) {
                                    Toast.makeText(context, if (english) "Choose a project ZIP first." else "আগে একটি ZIP নির্বাচন করো।", Toast.LENGTH_SHORT).show()
                                } else if (token == null) {
                                    Toast.makeText(context, if (english) "GitHub render token is missing. Add STUDIO_TOKEN to repository Actions secrets and rebuild." else "GitHub Render Token পাওয়া যায়নি। Repository Actions Secrets-এ STUDIO_TOKEN যোগ করে APK আবার Build করো।", Toast.LENGTH_LONG).show()
                                } else if (rendering) {
                                    page = 2
                                } else {
                                    // A finished failed/cancelled attempt must not reuse its stale cloud job.
                                    if (renderWork?.state == WorkInfo.State.FAILED ||
                                        renderWork?.state == WorkInfo.State.CANCELLED
                                    ) {
                                        NextCutRenderWorker.clearSavedJob(context, uri)
                                    }
                                    val request = OneTimeWorkRequestBuilder<NextCutRenderWorker>()
                                        .setConstraints(
                                            Constraints.Builder()
                                                .setRequiredNetworkType(NetworkType.CONNECTED)
                                                .build()
                                        )
                                        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, java.util.concurrent.TimeUnit.SECONDS)
                                        .setInputData(workDataOf(
                                            NextCutRenderWorker.KEY_ZIP_URI to uri.toString(),
                                            NextCutRenderWorker.KEY_ZIP_NAME to (zipName ?: "Project.zip"),
                                            NextCutRenderWorker.KEY_PARALLEL_JOBS to parallelJobs
                                        ))
                                        .addTag(NextCutRenderWorker.TAG)
                                        .build()
                                    scope.launch {
                                        val manager = WorkManager.getInstance(context)
                                        val activeId = withContext(Dispatchers.IO) {
                                            manager.enqueueUniqueWork(
                                                NextCutRenderWorker.UNIQUE_WORK_NAME,
                                                ExistingWorkPolicy.KEEP,
                                                request
                                            ).result.get()
                                            manager.getWorkInfosForUniqueWork(NextCutRenderWorker.UNIQUE_WORK_NAME)
                                                .get()
                                                .firstOrNull { !it.state.isFinished }
                                                ?.id ?: request.id
                                        }
                                        val actualId = activeId.toString()
                                        renderPrefs.edit().putString("last_work_id", actualId).apply()
                                        renderWorkId = actualId
                                        page = 2
                                    }
                                }
                            },
                            onPick = { picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                            onValidate = {
                                val uri = zipUri ?: return@HomePage
                                validating = true
                                validation = null
                                scope.launch {
                                    validation = withContext(Dispatchers.IO) { validateZip(context, uri) }
                                    validating = false
                                }
                            }
                        )
                        1 -> ProjectsPage(english, dark, zipName, validation, GitHubDeviceAuth.getToken(context))
                        2 -> RenderStatusPage(
                            english, rendering, renderProgress, renderStatus, previewUrl, renderWork?.state?.name ?: "IDLE", GitHubDeviceAuth.getToken(context),
                            renderPhase, uploadProgress, uploadedBytes, uploadTotalBytes, runnerProgress,
                            onSaveRenderedFile = { path ->
                                val request = OneTimeWorkRequestBuilder<SaveRenderedVideoWorker>()
                                    .setConstraints(
                                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                            )
                            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, java.util.concurrent.TimeUnit.SECONDS)
                            .setInputData(workDataOf(SaveRenderedVideoWorker.KEY_DOWNLOAD_URL to path))
                                    .addTag("nextcut-mp4-download")
                                    .build()
                                WorkManager.getInstance(context).enqueueUniqueWork(
                                    SaveRenderedVideoWorker.UNIQUE_WORK_NAME,
                                    ExistingWorkPolicy.KEEP,
                                    request
                                )
                                Toast.makeText(
                                    context,
                                    if (english) "MP4 download started. It will continue in the background." else "MP4 ডাউনলোড শুরু হয়েছে। অ্যাপ বন্ধ করলেও চলবে।",
                                    Toast.LENGTH_LONG
                                ).show()
                            },
                            onCancelRender = {
                                val workId = renderWorkId?.let { runCatching { java.util.UUID.fromString(it) }.getOrNull() }
                                val token = GitHubDeviceAuth.getToken(context)
                                val cloudJobId = renderWork?.progress?.getString("job_id")?.takeIf { it.isNotBlank() }
                                val selectedUri = zipUri
                                scope.launch {
                                    var cloudCancelled = false
                                    if (!token.isNullOrBlank() && !cloudJobId.isNullOrBlank()) {
                                        cloudCancelled = runCatching {
                                            GitHubRepositoryClient.cancelRenderForJob(token, cloudJobId)
                                        }.getOrElse {
                                            Toast.makeText(context, "Could not confirm cloud cancellation. Check Render status.", Toast.LENGTH_LONG).show()
                                            false
                                        }
                                    }
                                    if (cloudCancelled && selectedUri != null) {
                                        NextCutRenderWorker.clearSavedJob(context, selectedUri)
                                    }
                                    workId?.let { WorkManager.getInstance(context).cancelWorkById(it) }
                                }
                            }
                        )
                        3 -> GeminiPromptPage(english) { selectedPrompt ->
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Next Cut Gemini Master Prompt", selectedPrompt.text))
                            Toast.makeText(context, if (english) "${selectedPrompt.title} copied" else "${selectedPrompt.title} কপি হয়েছে", Toast.LENGTH_SHORT).show()
                        }
                        else -> SettingsPage(
                            english, dark, checkingUpdate, updateError,
                            parallelJobs = parallelJobs,
                            onParallelJobs = { },
                            onCheckUpdates = { scope.launch { checkForUpdates(showUpToDate = true) } },
                            onLanguage = { value -> scope.launch { context.settingsStore.edit { it[KEY_ENGLISH] = value } } },
                            onTheme = { value -> scope.launch { context.settingsStore.edit { it[KEY_DARK] = value } } },
                            githubConnected = githubConnected, githubBusy = githubBusy,
                            githubCode = githubCode, githubMessage = githubMessage,
                            onConnectGitHub = {
                                if (!githubBusy) scope.launch {
                                    githubBusy = true
                                    githubMessage = if (english) "Requesting a secure sign-in code…" else "নিরাপদ লগইন কোড আনা হচ্ছে…"
                                    githubCode = null
                                    try {
                                        val device = GitHubDeviceAuth.requestDeviceCode()
                                        githubCode = device.userCode
                                        githubMessage = if (english) "Enter this code on GitHub. Waiting for approval…" else "GitHub-এ কোডটি দাও। অনুমতির অপেক্ষা করছি…"
                                        try {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(device.verificationUri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                        } catch (_: Exception) {}
                                        val token = GitHubDeviceAuth.waitForAuthorization(device)
                                        GitHubDeviceAuth.saveToken(context, token)
                                        githubConnected = true
                                        githubMessage = if (english) "GitHub connected securely." else "GitHub নিরাপদে সংযুক্ত হয়েছে।"
                                        githubCode = null
                                    } catch (e: Exception) {
                                        githubMessage = e.message ?: if (english) "GitHub sign-in failed." else "GitHub লগইন করা যায়নি।"
                                        githubCode = null
                                    } finally { githubBusy = false }
                                }
                            },
                            onDisconnectGitHub = {
                                GitHubDeviceAuth.clearToken(context)
                                githubConnected = false
                                githubCode = null
                                githubMessage = if (english) "GitHub disconnected." else "GitHub সংযোগ বিচ্ছিন্ন করা হয়েছে।"
                            },
                            onCopyCode = { code ->
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("GitHub device code", code))
                                Toast.makeText(context, if (english) "Code copied" else "কোড কপি হয়েছে", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                }
            }
            if (githubExpiredDialog) {
                AlertDialog(
                    onDismissRequest = { githubExpiredDialog = false },
                    title = { Text(if (english) "GitHub connection needed" else "GitHub আবার সংযুক্ত করতে হবে") },
                    text = { Text(if (english) "Your saved GitHub authorization is no longer valid. Reconnect once to continue rendering." else "তোমার GitHub অনুমতি আর কার্যকর নেই। রেন্ডার চালিয়ে যেতে GitHub আবার সংযুক্ত করো।") },
                    confirmButton = { TextButton(onClick = { githubExpiredDialog = false; page = 2 }) { Text(if (english) "Reconnect" else "আবার সংযুক্ত করো") } },
                    dismissButton = { TextButton(onClick = { githubExpiredDialog = false }) { Text(if (english) "Later" else "পরে") } }
                )
            }
            if (updateDialog && updateInfo != null) {
                AlertDialog(
                    onDismissRequest = { updateDialog = false },
                    title = { Text(if (english) "Update available" else "নতুন আপডেট এসেছে!") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("${updateInfo?.title}  ·  v${updateInfo?.versionName}", fontWeight = FontWeight.Bold)
                            Text(updateInfo?.notes.orEmpty(), maxLines = 8, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                        updateDialog = false
                        updateInfo?.let { release ->
                            updateDownloadProgress = 0
                            updateDownloadStatus = if (english) "Starting secure download…" else "নিরাপদ ডাউনলোড শুরু হচ্ছে…"
                            updateProgressDialog = true
                            val downloadId = onDownloadUpdate(release)
                            if (downloadId > 0L) updateDownloadId = downloadId
                            else updateDownloadStatus = if (english) "Allow app installation, then tap Update now again." else "অ্যাপ ইনস্টল করার অনুমতি দিয়ে আবার Update now চাপো।"
                        }
                    }) {
                            Text(if (english) "Update now" else "এখনই আপডেট")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { updateDialog = false }) { Text(if (english) "Later" else "পরে") }
                    }
                )
            }
            if (updateProgressDialog) {
                AlertDialog(
                    onDismissRequest = { if (updateDownloadProgress >= 100 || updateDownloadStatus.contains("failed", true) || updateDownloadStatus.contains("ব্যর্থ")) updateProgressDialog = false },
                    icon = { Icon(Icons.Rounded.SystemUpdate, null, tint = ElectricBlue, modifier = Modifier.size(30.dp)) },
                    title = { Text(if (english) "Updating Next Cut" else "Next Cut আপডেট হচ্ছে", fontWeight = FontWeight.Bold) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(if (english) "Version ${updateInfo?.versionName ?: ""}" else "নতুন ভার্সন ${updateInfo?.versionName ?: ""}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(updateDownloadStatus, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("$updateDownloadProgress%", fontWeight = FontWeight.Bold, color = ElectricBlue)
                            }
                            LinearProgressIndicator(progress = { updateDownloadProgress / 100f }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape), trackColor = MaterialTheme.colorScheme.surfaceVariant)
                            Text(if (english) "Download the APK, then tap Install to open Android's installer." else "APK ডাউনলোড শেষ হলে Install চাপলে Android installer খুলবে।", fontSize = 10.sp, lineHeight = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    confirmButton = {
                        if (updateDownloadProgress >= 100 && updateDownloadStatus.contains("complete", true).or(updateDownloadStatus.contains("সম্পন্ন"))) {
                            Button(onClick = {
                                val id = updateDownloadId
                                if (id != null) onInstallUpdate(id)
                            }) {
                                Icon(Icons.Rounded.SystemUpdate, null)
                                Spacer(Modifier.width(7.dp))
                                Text(if (english) "Install" else "ইনস্টল")
                            }
                        } else {
                            TextButton(onClick = { updateProgressDialog = false }) {
                                Text(if (english) "Hide" else "লুকাও")
                            }
                        }
                    },
                    dismissButton = {
                        if (updateDownloadStatus.contains("failed", true) || updateDownloadStatus.contains("ব্যর্থ")) {
                            TextButton(onClick = { updateProgressDialog = false; updateDownloadId = null; updateDialog = true }) { Text(if (english) "Retry" else "আবার চেষ্টা" ) }
                        } else if (updateDownloadProgress >= 100) {
                            TextButton(onClick = { updateProgressDialog = false }) { Text(if (english) "Later" else "পরে") }
                        }
                    }
                )
            }
        }
        }
    }
}

@Composable
private fun AmbientGlow() {
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Brush.verticalGradient(listOf(NextCutPalette.Background, NextCutPalette.Background, NextCutPalette.Background)))
        drawCircle(Brush.radialGradient(listOf(NextCutPalette.Lime.copy(alpha = 0.12f), Color.Transparent), center = Offset(size.width * .85f, size.height * .08f), radius = size.width * .75f), radius = size.width * .75f, center = Offset(size.width * .85f, size.height * .08f))
        drawCircle(Brush.radialGradient(listOf(NextCutPalette.Lime.copy(alpha = 0.08f), Color.Transparent), center = Offset(size.width * .08f, size.height * .72f), radius = size.width * .62f), radius = size.width * .62f, center = Offset(size.width * .08f, size.height * .72f))
    }
}

@Composable
private fun GlassPanel(
    modifier: Modifier = Modifier,
    radius: Int = 28,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(radius.dp)
    Column(
        modifier.clip(shape)
            .background(NextCutPalette.Surface)
            .border(1.dp, NextCutPalette.Border, shape)
            .padding(18.dp),
        content = content
    )
}

@Composable
private fun MacTrafficLights() {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(Color(0xFFFF6259), Color(0xFFFFC04D), Color(0xFF32C95B)).forEach { color ->
            Box(Modifier.size(9.dp).clip(CircleShape).background(color))
        }
    }
}

@Composable
private fun GlassBottomBar(page: Int, dark: Boolean, english: Boolean, onSelect: (Int) -> Unit) {
    val items = listOf(
        Triple(Icons.Rounded.Home, if (english) "Home" else "হোম", 0),
        Triple(Icons.Rounded.VideoLibrary, if (english) "Projects" else "প্রজেক্ট", 1),
        Triple(Icons.Rounded.CloudUpload, if (english) "Render" else "রেন্ডার", 2),
        Triple(Icons.Rounded.AutoAwesome, if (english) "Prompts" else "প্রম্পট", 3),
        Triple(Icons.Rounded.Settings, if (english) "Settings" else "সেটিংস", 4)
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 3.dp,
        shadowElevation = 10.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(62.dp)
                .padding(horizontal = 7.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { (icon, label, index) ->
                val selected = page == index
                val tint = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                Box(
                    modifier = Modifier
                        .weight(if (selected) 1.75f else 0.82f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(50))
                        .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
                        .clickable(onClick = { onSelect(index) })
                        .animateContentSize(animationSpec = tween(durationMillis = 220)),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = if (selected) 10.dp else 0.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = label,
                            tint = tint,
                            modifier = Modifier.size(21.dp)
                        )
                        AnimatedVisibility(visible = selected) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    text = label,
                                    color = tint,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Clip
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun validateZip(context: Context, uri: Uri): String {
    val temp = File(context.cacheDir, "nextcut-check-${System.currentTimeMillis()}.zip")
    return try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            temp.outputStream().use { output -> input.copyTo(output) }
        } ?: return "ফাইলটি পড়া যায়নি।"

        if (temp.length() == 0L) return "ZIP ফাইলটি খালি।"
        if (temp.length() > 500L * 1024 * 1024) return "ZIP 500 MB-এর বেশি। ছোট ZIP ব্যবহার করো।"

        ZipFile(temp).use { zip ->
            val entries = zip.entries()
            val names = linkedSetOf<String>()
            var count = 0
            var total = 0L

            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                count++
                if (count > 15000) return "ZIP-এ অতিরিক্ত ফাইল রয়েছে (১৫,০০০-এর বেশি)।"

                val path = entry.name.replace('\\', '/')
                val segments = path.split('/').filter { it.isNotEmpty() }
                if (path.startsWith("/") || path.startsWith("\\") ||
                    segments.any { it == ".." } || segments.any { it.contains(':') }) {
                    return "নিরাপত্তার কারণে ZIP বাতিল: অবৈধ ফাইল Path পাওয়া গেছে।"
                }
                names.add(path)

                if (!entry.isDirectory) {
                    total += entry.size.coerceAtLeast(0)
                    if (total > 2L * 1024 * 1024 * 1024) return "ZIP Extract করলে 2 GB-এর বেশি হবে।"
                }
            }

            if (count == 0) return "ZIP-এর মধ্যে কোনো ফাইল নেই।"

            val firstSegments = names.filter { it.isNotBlank() }.map { it.substringBefore('/') }.distinct()
            val hasSingleFolder = firstSegments.size == 1 && names.any { it.startsWith("${firstSegments.first()}/") }
            val root = if (hasSingleFolder && "${firstSegments.first()}/package.json" in names) "${firstSegments.first()}/" else ""

            val packagePath = root + "package.json"
            val contractPath = root + "next-cut.project.json"
            if (packagePath !in names) return "প্রজেক্টের Root-এ package.json পাওয়া যায়নি।"
            if (contractPath !in names) return "next-cut.project.json পাওয়া যায়নি। Gemini Builder Prompt দিয়ে ZIP তৈরি করো।"

            val packageText = zip.getInputStream(zip.getEntry(packagePath)).bufferedReader().use { it.readText().take(300_000) }
            val contractText = zip.getInputStream(zip.getEntry(contractPath)).bufferedReader().use { it.readText().take(100_000) }
            val packageJson = org.json.JSONObject(packageText)
            val contract = org.json.JSONObject(contractText)

            val dependencies = org.json.JSONObject().apply {
                packageJson.optJSONObject("dependencies")?.let { source ->
                    source.keys().forEach { key -> put(key, source.opt(key)) }
                }
                packageJson.optJSONObject("devDependencies")?.let { source ->
                    source.keys().forEach { key -> put(key, source.opt(key)) }
                }
            }
            if (!dependencies.has("remotion") || !dependencies.has("@remotion/cli")) {
                return "package.json-এ remotion এবং @remotion/cli dependency দুটোই থাকতে হবে।"
            }

            val entryPoint = contract.optString("entryPoint")
            val compositionId = contract.optString("compositionId")
            val outputName = contract.optString("output", "next-cut.mp4")
            if (entryPoint.isBlank() || compositionId.isBlank()) {
                return "Project config-এ entryPoint এবং compositionId দিতে হবে।"
            }
            val safeEntry = entryPoint.replace('\\', '/')
            if (safeEntry.startsWith("/") || safeEntry.split('/').any { it == ".." } ||
                root + safeEntry !in names) {
                return "Project config-এর entryPoint ফাইলটি ZIP-এর মধ্যে পাওয়া যায়নি।"
            }
            if (!outputName.endsWith(".mp4", ignoreCase = true) ||
                outputName.contains('/') || outputName.contains('\\') || outputName == "." || outputName == "..") {
                return "Output filename অবশ্যই একটি সাধারণ MP4 ফাইলের নাম হতে হবে।"
            }

            "ZIP পরীক্ষা সফল: ${count}টি ফাইল পাওয়া গেছে। Remotion config, dependency এবং entry point যাচাই হয়েছে।"
        }
    } catch (_: org.json.JSONException) {
        "Project-এর package.json অথবা next-cut.project.json সঠিক JSON নয়।"
    } catch (_: Exception) {
        "ZIP ফাইলটি পড়া যাচ্ছে না বা ফাইলটি ক্ষতিগ্রস্ত।"
    } finally {
        temp.delete()
    }
}


@Composable
private fun RenderProgressOverlay(progress: Int, status: String, english: Boolean) {
    val safeProgress = progress.coerceIn(0, 100)
    val animatedProgress by animateFloatAsState(
        targetValue = safeProgress / 100f,
        animationSpec = tween(650, easing = FastOutSlowInEasing),
        label = "renderProgress"
    )
    val steps = listOf(
        Triple(0, if (english) "Uploading project" else "প্রজেক্ট আপলোড", Icons.Rounded.CloudUpload),
        Triple(3, if (english) "Preparing project" else "প্রজেক্ট প্রস্তুত", Icons.Rounded.FactCheck),
        Triple(10, if (english) "Rendering video" else "ভিডিও রেন্ডার", Icons.Rounded.Movie),
        Triple(99, if (english) "Preparing MP4" else "MP4 প্রস্তুত", Icons.Rounded.Download)
    )
    val phaseIndex = when {
        safeProgress >= 99 -> 3
        safeProgress >= 10 -> 2
        safeProgress >= 3 -> 1
        else -> 0
    }
    Box(Modifier.fillMaxSize().background(NextCutPalette.Background).padding(WindowInsets.safeDrawing.asPaddingValues())) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 22.dp), contentPadding = PaddingValues(top = 22.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("NEXT CUT", color = Color.White, fontWeight = FontWeight.Black, letterSpacing = 2.4.sp, fontSize = 16.sp)
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.clip(CircleShape).background(NextCutPalette.Lime.copy(alpha = 0.08f)).border(1.dp, NextCutPalette.Lime.copy(alpha = 0.4f), CircleShape).padding(horizontal = 11.dp, vertical = 7.dp)) {
                        Text(if (english) "CLOUD RENDER" else "ক্লাউড রেন্ডার", color = NextCutPalette.Lime, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (english) "Creating your video" else "তোমার ভিডিও তৈরি হচ্ছে", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                    Text(if (english) "Your project is rendering on GitHub cloud." else "GitHub ক্লাউডে তোমার ভিডিও রেন্ডার হচ্ছে।", color = NextCutPalette.TextSecondary, fontSize = 12.sp)
                }
            }
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(NextCutPalette.Surface).border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(28.dp)).padding(20.dp), verticalArrangement = Arrangement.spacedBy(15.dp)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("$safeProgress", color = Color.White, fontSize = 54.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-2).sp)
                        Text("%", color = NextCutPalette.Lime, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
                        Spacer(Modifier.weight(1f))
                        Box(Modifier.size(48.dp).clip(CircleShape).background(NextCutPalette.Lime.copy(alpha = 0.13f)), contentAlignment = Alignment.Center) {
                            if (safeProgress >= 100) Icon(Icons.Rounded.CheckCircle, null, tint = Mint, modifier = Modifier.size(27.dp))
                            else CircularProgressIndicator(Modifier.size(25.dp), color = ElectricBlue, strokeWidth = 2.5.dp)
                        }
                    }
                    LinearProgressIndicator(progress = { animatedProgress }, modifier = Modifier.fillMaxWidth().height(9.dp).clip(CircleShape), color = ElectricBlue, trackColor = NextCutPalette.Border)
                    Text(status.ifBlank { if (english) "Waiting for GitHub runner…" else "GitHub রেন্ডারারের অপেক্ষায়…" }, color = NextCutPalette.TextSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                    Text(if (english) "LIVE PROGRESS FROM RENDERED FRAMES" else "রেন্ডার হওয়া ফ্রেম থেকে লাইভ অগ্রগতি", color = NextCutPalette.TextMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                }
            }
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(25.dp)).background(NextCutPalette.Surface).border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(25.dp)).padding(17.dp), verticalArrangement = Arrangement.spacedBy(17.dp)) {
                    Text(if (english) "RENDER PIPELINE" else "রেন্ডার প্রক্রিয়া", color = NextCutPalette.TextPrimary, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                    steps.forEachIndexed { index, step ->
                        val complete = index < phaseIndex
                        val active = index == phaseIndex
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(39.dp).clip(RoundedCornerShape(13.dp)).background(if (complete) NextCutPalette.Lime.copy(alpha = 0.13f) else if (active) NextCutPalette.Lime.copy(alpha = 0.2f) else Color(0x1FFFFFFF)).border(1.dp, if (complete) NextCutPalette.Lime.copy(alpha = 0.4f) else if (active) NextCutPalette.Lime.copy(alpha = 0.4f) else Color(0x22FFFFFF), RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
                                if (complete) Icon(Icons.Rounded.Check, null, tint = Mint, modifier = Modifier.size(19.dp))
                                else Icon(step.third, null, tint = if (active) NextCutPalette.Lime else NextCutPalette.TextMuted, modifier = Modifier.size(19.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(step.second, color = if (complete || active) Color.White else NextCutPalette.TextMuted, fontSize = 13.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                                Text(if (complete) { if (english) "Completed" else "সম্পন্ন" } else if (active) { if (english) "In progress" else "চলছে" } else { if (english) "Waiting" else "অপেক্ষায়" }, color = if (complete) Mint else if (active) NextCutPalette.Lime else NextCutPalette.TextMuted, fontSize = 9.sp)
                            }
                            if (active) CircularProgressIndicator(Modifier.size(17.dp), color = ElectricBlue, strokeWidth = 2.dp)
                        }
                    }
                }
            }
            item {
                Text(if (english) "You can leave Next Cut or lock your screen. Upload and rendering continue in the background." else "তুমি অ্যাপ থেকে বের হতে পারো বা স্ক্রিন লক করতে পারো। আপলোড ও রেন্ডার ব্যাকগ্রাউন্ডে চলতে থাকবে।", color = NextCutPalette.TextMuted, fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun HomePage(
    english: Boolean, dark: Boolean, zipName: String?, validation: String?, validating: Boolean,
    onPick: () -> Unit, onValidate: () -> Unit,
    githubConnected: Boolean, rendering: Boolean, renderStatus: String?, renderProgress: Int,
    renderedFile: String?, onStartRender: () -> Unit
) {
    val validProject = validation.orEmpty().startsWith("ZIP পরীক্ষা সফল")
    val progress = renderProgress.coerceIn(0, 100)
    val stage = when {
        renderedFile != null -> 3
        rendering && progress >= 80 -> 3
        rendering && progress >= 10 -> 2
        rendering -> 1
        validProject -> 1
        zipName != null -> 0
        else -> -1
    }
    val steps = listOf(
        Triple(Icons.Rounded.FolderZip, if (english) "Project" else "প্রজেক্ট", if (english) "Select ZIP" else "ZIP নির্বাচন"),
        Triple(Icons.Rounded.Verified, if (english) "Validate" else "যাচাই", if (english) "Check files" else "ফাইল পরীক্ষা"),
        Triple(Icons.Rounded.Movie, if (english) "Render" else "রেন্ডার", if (english) "Build video" else "ভিডিও তৈরি"),
        Triple(Icons.Rounded.DoneAll, if (english) "Export" else "এক্সপোর্ট", if (english) "Ready MP4" else "MP4 প্রস্তুত")
    )

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 30.dp),
        verticalArrangement = Arrangement.spacedBy(15.dp)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (english) "NEXT CUT  /  CREATOR STUDIO" else "NEXT CUT  /  ক্রিয়েটর স্টুডিও",
                        color = NextCutPalette.Cyan, fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold, letterSpacing = 1.35.sp
                    )
                    Text(
                        if (english) "Your next story starts here." else "তোমার পরের গল্প এখান থেকেই।",
                        fontSize = 25.sp, lineHeight = 31.sp, fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        if (english) "A focused workspace for every video." else "প্রতিটি ভিডিওর জন্য গোছানো একটি স্টুডিও।",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Box(
                    Modifier.size(50.dp).clip(RoundedCornerShape(17.dp))
                        .background(Brush.linearGradient(listOf(NextCutPalette.Blue, NextCutPalette.Cyan))),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.MovieFilter, contentDescription = "Next Cut", tint = Color(0xFF071421), modifier = Modifier.size(27.dp))
                }
            }
        }

        item {
            Surface(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(26.dp),
                color = Color.Transparent,
                border = BorderStroke(1.dp, NextCutPalette.Blue.copy(alpha = 0.35f))
            ) {
                Box(
                    Modifier.background(
                        Brush.linearGradient(
                            listOf(
                                Color(0xFF1A3A59),
                                Color(0xFF172B43),
                                MaterialTheme.colorScheme.surface
                            )
                        )
                    )
                ) {
                    Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    if (english) "STUDIO WORKSPACE" else "স্টুডিও ওয়ার্কস্পেস",
                                    color = NextCutPalette.Cyan, fontSize = 9.sp,
                                    fontWeight = FontWeight.ExtraBold, letterSpacing = 1.4.sp
                                )
                                Text(
                                    if (english) "Create a new video" else "নতুন ভিডিও তৈরি করো",
                                    color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold
                                )
                            }
                            Surface(shape = CircleShape, color = Color.White.copy(alpha = 0.10f)) {
                                Icon(
                                    Icons.Rounded.AutoAwesome, null, tint = NextCutPalette.Cyan,
                                    modifier = Modifier.padding(10.dp).size(20.dp)
                                )
                            }
                        }

                        Surface(
                            Modifier.fillMaxWidth().clickable(enabled = !rendering) { onPick() },
                            shape = RoundedCornerShape(18.dp),
                            color = Color(0xFF0D1B2B).copy(alpha = 0.78f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
                        ) {
                            Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier.size(46.dp).clip(RoundedCornerShape(14.dp))
                                        .background(NextCutPalette.Blue.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        if (zipName == null) Icons.Rounded.FolderZip else Icons.Rounded.CheckCircle,
                                        null, tint = NextCutPalette.Blue, modifier = Modifier.size(24.dp)
                                    )
                                }
                                Spacer(Modifier.width(11.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        zipName ?: if (english) "Choose project ZIP" else "প্রজেক্ট ZIP নির্বাচন করো",
                                        color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        if (zipName == null) (if (english) "Browse files · ZIP package" else "ফাইল থেকে ZIP প্যাকেজ বেছে নাও")
                                        else (if (english) "Project package selected" else "প্রজেক্ট প্যাকেজ নির্বাচিত"),
                                        color = Color(0xFFB8C9DC), fontSize = 10.sp
                                    )
                                }
                                Icon(Icons.Rounded.ChevronRight, null, tint = Color(0xFFB8C9DC))
                            }
                        }

                        if (zipName == null) {
                            Button(
                                onClick = onPick, enabled = !rendering,
                                modifier = Modifier.fillMaxWidth().height(49.dp),
                                shape = RoundedCornerShape(15.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = NextCutPalette.Blue,
                                    contentColor = Color(0xFF071421)
                                )
                            ) {
                                Icon(Icons.Rounded.Add, null)
                                Spacer(Modifier.width(7.dp))
                                Text(if (english) "Select project ZIP" else "প্রজেক্ট ZIP নির্বাচন করো", fontWeight = FontWeight.ExtraBold)
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                OutlinedButton(
                                    onClick = onPick, enabled = !rendering,
                                    modifier = Modifier.weight(1f).height(47.dp),
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                                ) {
                                    Icon(Icons.Rounded.SwapHoriz, null)
                                    Spacer(Modifier.width(5.dp))
                                    Text(if (english) "Change" else "বদলাও", fontSize = 12.sp)
                                }
                                Button(
                                    onClick = onValidate, enabled = !validating && !rendering,
                                    modifier = Modifier.weight(1.25f).height(47.dp),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = NextCutPalette.Blue,
                                        contentColor = Color(0xFF071421)
                                    )
                                ) {
                                    if (validating) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                    else Icon(Icons.Rounded.Verified, null)
                                    Spacer(Modifier.width(5.dp))
                                    Text(if (validating) (if (english) "Checking…" else "যাচাই হচ্ছে…") else (if (english) "Validate ZIP" else "ZIP যাচাই"), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            validation?.let {
                                Text(
                                    it,
                                    color = if (validProject) Color(0xFF8FE4C1) else Color(0xFFFFA6A6),
                                    fontSize = 10.sp, lineHeight = 15.sp
                                )
                            }
                            if (validProject) {
                                Button(
                                    onClick = onStartRender, enabled = !rendering && githubConnected,
                                    modifier = Modifier.fillMaxWidth().height(49.dp),
                                    shape = RoundedCornerShape(15.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = NextCutPalette.Cyan,
                                        contentColor = Color(0xFF071421)
                                    )
                                ) {
                                    Icon(Icons.Rounded.CloudUpload, null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        if (rendering) (if (english) "Rendering…" else "রেন্ডার হচ্ছে…")
                                        else if (english) "Start cloud render" else "ক্লাউড রেন্ডার শুরু",
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                            }
                        }
                        if (!githubConnected) {
                            Text(
                                if (english) "Connect GitHub in Settings to enable cloud rendering."
                                else "ক্লাউড রেন্ডার চালু করতে Settings থেকে GitHub সংযুক্ত করো।",
                                color = Color(0xFFB8C9DC), fontSize = 10.sp
                            )
                        }
                        AnimatedVisibility(renderStatus != null) {
                            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Text(renderStatus.orEmpty(), color = Color.White, fontSize = 11.sp, lineHeight = 16.sp)
                                if (rendering) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        LinearProgressIndicator(
                                            progress = { progress / 100f },
                                            modifier = Modifier.weight(1f).height(6.dp).clip(CircleShape),
                                            color = NextCutPalette.Cyan,
                                            trackColor = Color.White.copy(alpha = 0.16f)
                                        )
                                        Spacer(Modifier.width(9.dp))
                                        Text("$progress%", color = NextCutPalette.Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                if (renderedFile != null) {
                                    Text(
                                        if (english) "Preview ready · Open the Render tab" else "প্রিভিউ প্রস্তুত · Render ট্যাবে দেখো",
                                        color = Color(0xFF8FE4C1), fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (english) "PROJECT FLOW" else "প্রজেক্টের ধাপ",
                            color = MaterialTheme.colorScheme.onBackground,
                            fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.6.sp
                        )
                        Text(
                            if (english) "From ZIP to a finished MP4" else "ZIP থেকে তৈরি MP4 পর্যন্ত",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp
                        )
                    }
                    Surface(shape = RoundedCornerShape(30.dp), color = NextCutPalette.Blue.copy(alpha = 0.12f)) {
                        Text(
                            if (renderedFile != null) (if (english) "COMPLETE" else "সম্পন্ন")
                            else if (rendering) (if (english) "IN PROGRESS" else "চলছে")
                            else if (validProject) (if (english) "READY TO RENDER" else "রেন্ডার প্রস্তুত")
                            else (if (english) "READY" else "প্রস্তুত"),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            color = NextCutPalette.Blue, fontSize = 8.sp, fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
                Surface(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(21.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        steps.forEachIndexed { index, step ->
                            val complete = index < stage || (index == 0 && zipName != null && stage >= 0) ||
                                (index == 1 && validProject) || (index == 3 && renderedFile != null)
                            val active = index == stage
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier.size(37.dp).clip(RoundedCornerShape(12.dp))
                                        .background(
                                            when {
                                                complete -> NextCutPalette.Green.copy(alpha = 0.15f)
                                                active -> NextCutPalette.Blue.copy(alpha = 0.16f)
                                                else -> MaterialTheme.colorScheme.surfaceVariant
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        if (complete) Icons.Rounded.Check else step.first,
                                        null,
                                        tint = if (complete) NextCutPalette.Green else if (active) NextCutPalette.Blue else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(step.second, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    Text(step.third, fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (complete) {
                                    Text(if (english) "DONE" else "সম্পন্ন", color = NextCutPalette.Green, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                } else if (active) {
                                    Text(if (english) "ACTIVE" else "চলছে", color = NextCutPalette.Blue, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                } else {
                                    Text(if (english) "WAITING" else "অপেক্ষায়", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 8.sp)
                                }
                            }
                            if (index != steps.lastIndex) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                            }
                        }
                    }
                }
            }
        }

        item {
            Surface(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(40.dp).clip(RoundedCornerShape(13.dp))
                            .background(NextCutPalette.Green.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.CloudDone, null, tint = NextCutPalette.Green, modifier = Modifier.size(21.dp))
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            if (english) "Background rendering" else "ব্যাকগ্রাউন্ডে রেন্ডার",
                            fontWeight = FontWeight.Bold, fontSize = 12.sp
                        )
                        Text(
                            if (english) "Upload and rendering keep running when you leave the app."
                            else "অ্যাপ থেকে বের হলেও আপলোড ও রেন্ডার চলতে থাকবে।",
                            fontSize = 10.sp, lineHeight = 15.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProjectsPage(english: Boolean, dark: Boolean, zipName: String?, validation: String?, token: String?) {
    var releases by remember { mutableStateOf<List<NextCutProjectRelease>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var selectedRelease by remember { mutableStateOf<NextCutProjectRelease?>(null) }
    var deleteTarget by remember { mutableStateOf<NextCutProjectRelease?>(null) }
    var deletingTag by remember { mutableStateOf<String?>(null) }
    var showDeleteAllConfirm by remember { mutableStateOf(false) }
    var deletingAll by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var searchQuery by remember { mutableStateOf("") }
    val context = androidx.compose.ui.platform.LocalContext.current
    val filteredReleases = remember(releases, searchQuery) {
        if (searchQuery.isBlank()) releases
        else releases.filter { it.title.contains(searchQuery.trim(), ignoreCase = true) }
    }

    LaunchedEffect(token, refreshKey) {
        if (token.isNullOrBlank()) {
            releases = emptyList()
            loadError = if (english) "Connect GitHub in Settings to view your render library." else "রেন্ডার লাইব্রেরি দেখতে Settings থেকে GitHub সংযুক্ত করো।"
            return@LaunchedEffect
        }
        while (true) {
            loading = true
            loadError = null
            try {
                releases = GitHubRepositoryClient.fetchRenderReleases(token)
            } catch (e: Exception) {
                loadError = e.message?.take(220) ?: if (english) "Could not load releases." else "রিলিজ লোড করা যায়নি।"
            } finally {
                loading = false
            }
            delay(60_000)
        }
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp),
        contentPadding = PaddingValues(top = 26.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (english) "Projects" else "প্রজেক্ট", fontSize = 29.sp, fontWeight = FontWeight.Bold)
                    Text(if (english) "Your complete video library." else "তোমার তৈরি করা সব ভিডিও এক জায়গায়।",
                        color = NextCutPalette.TextSecondary, fontSize = 12.sp)
                }
                IconButton(onClick = { refreshKey++ }, enabled = !loading && !deletingAll) {
                    Icon(Icons.Rounded.Refresh, contentDescription = if (english) "Refresh" else "রিফ্রেশ", tint = NextCutPalette.Lime)
                }
                IconButton(
                    onClick = { showDeleteAllConfirm = true },
                    enabled = releases.isNotEmpty() && !loading && !deletingAll && deletingTag == null
                ) {
                    Icon(Icons.Rounded.DeleteForever, contentDescription = if (english) "Delete all projects" else "সব প্রজেক্ট ডিলিট", tint = Color(0xFFFF7B82))
                }
            }
        }
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(18.dp),
                placeholder = { Text(if (english) "Search your videos…" else "ভিডিও খুঁজে দেখো…", fontSize = 12.sp) },
                leadingIcon = { Icon(Icons.Rounded.Search, null, tint = NextCutPalette.TextSecondary) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Rounded.Close, contentDescription = if (english) "Clear search" else "সার্চ মুছো")
                    }
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = NextCutPalette.Lime,
                    unfocusedBorderColor = NextCutPalette.Border,
                    cursorColor = NextCutPalette.Lime
                )
            )
        }
        item {
            GlassPanel(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.VideoLibrary, null, tint = NextCutPalette.Lime, modifier = Modifier.size(25.dp))
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (english) "Render library" else "ভিডিও লাইব্রেরি", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            if (english) "${releases.size} videos · All published render releases" else "${releases.size}টি ভিডিও · সব প্রকাশিত Render Release",
                            color = NextCutPalette.TextSecondary, fontSize = 11.sp
                        )
                    }
                    if (loading) CircularProgressIndicator(Modifier.size(20.dp), color = NextCutPalette.Lime, strokeWidth = 2.dp)
                }
            }
        }
        if (zipName != null) item {
            GlassPanel(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.FolderZip, null, tint = NextCutPalette.Lime, modifier = Modifier.size(23.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(zipName, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(validation ?: if (english) "Selected on device" else "ফোনে নির্বাচন করা হয়েছে",
                            color = NextCutPalette.TextSecondary, fontSize = 10.sp)
                    }
                }
            }
        }
        if (loadError != null) item {
            GlassPanel(Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.CloudOff, null, tint = Color(0xFFFF8A80), modifier = Modifier.size(26.dp))
                Spacer(Modifier.height(8.dp))
                Text(loadError.orEmpty(), color = NextCutPalette.TextSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = { refreshKey++ }, enabled = !loading) {
                    Icon(Icons.Rounded.Refresh, null)
                    Spacer(Modifier.width(6.dp))
                    Text(if (english) "Try again" else "আবার চেষ্টা করো")
                }
            }
        }
        if (!loading && loadError == null && releases.isEmpty()) item {
            Box(Modifier.fillMaxWidth().padding(vertical = 38.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Rounded.VideoLibrary, null, tint = NextCutPalette.TextSecondary, modifier = Modifier.size(48.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(if (english) "No rendered videos yet" else "এখনো কোনো Render করা ভিডিও নেই",
                        color = NextCutPalette.TextSecondary, fontSize = 13.sp)
                    Text(if (english) "Your completed renders will appear here automatically." else "রেন্ডার শেষ হলেই ভিডিও এখানে চলে আসবে।",
                        color = NextCutPalette.TextSecondary, fontSize = 11.sp)
                }
            }
        }
        if (releases.isNotEmpty() && filteredReleases.isEmpty()) item {
            Box(Modifier.fillMaxWidth().padding(vertical = 26.dp), contentAlignment = Alignment.Center) {
                Text(if (english) "No videos match this search." else "এই নামে কোনো ভিডিও পাওয়া যায়নি।", color = NextCutPalette.TextSecondary, fontSize = 12.sp)
            }
        }
        items(filteredReleases.size) { index ->
            val release = filteredReleases[index]
            GlassPanel(Modifier.fillMaxWidth().clickable { selectedRelease = release }, radius = 22) {
                Box(Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(16.dp))) {
                    if (!release.thumbnailUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = release.thumbnailUrl,
                            contentDescription = release.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(Modifier.fillMaxSize().background(NextCutPalette.SurfaceElevated),
                            contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Movie, null, tint = NextCutPalette.Lime, modifier = Modifier.size(58.dp))
                        }
                    }
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(54.dp).background(Color.Black.copy(alpha = 0.62f), CircleShape),
                            contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(38.dp))
                        }
                    }
                    Surface(
                        modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp),
                        color = Color.Black.copy(alpha = 0.78f), shape = RoundedCornerShape(7.dp)
                    ) {
                        Text("MP4", modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(release.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            release.publishedAt.take(10) + "  ·  " + String.format(java.util.Locale.US, "%.1f MB", release.sizeBytes / (1024.0 * 1024.0)),
                            color = NextCutPalette.TextSecondary, fontSize = 11.sp
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { deleteTarget = release },
                            enabled = deletingTag != release.tag
                        ) {
                            if (deletingTag == release.tag) {
                                CircularProgressIndicator(Modifier.size(19.dp), color = Color(0xFFFF7B82), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = if (english) "Delete video" else "ভিডিও ডিলিট", tint = Color(0xFFFF7B82))
                            }
                        }
                        Icon(Icons.Rounded.PlayCircle, null, tint = NextCutPalette.Lime, modifier = Modifier.size(30.dp))
                    }
                }
            }
        }
    }

    selectedRelease?.let { release ->
        val player = remember(release.videoUrl) {
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(Uri.parse(release.videoUrl)))
                prepare()
                playWhenReady = true
            }
        }
        DisposableEffect(player) { onDispose { player.release() } }
        AlertDialog(
            onDismissRequest = { selectedRelease = null },
            title = { Text(release.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    AndroidView(
                        factory = { viewContext ->
                            PlayerView(viewContext).apply {
                                this.player = player
                                useController = true
                                controllerAutoShow = true
                            }
                        },
                        update = { it.player = player },
                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(14.dp))
                    )
                    Text(
                        if (english) "Streaming preview · ${release.publishedAt.take(10)}" else "অনলাইন প্রিভিউ · ${release.publishedAt.take(10)}",
                        color = NextCutPalette.TextSecondary, fontSize = 11.sp
                    )
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { selectedRelease = null }) {
                        Text(if (english) "Close" else "বন্ধ করো")
                    }
                    Button(onClick = {
                        val request = OneTimeWorkRequestBuilder<SaveRenderedVideoWorker>()
                            .setConstraints(
                                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                            )
                            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, java.util.concurrent.TimeUnit.SECONDS)
                            .setInputData(workDataOf(SaveRenderedVideoWorker.KEY_DOWNLOAD_URL to release.videoUrl))
                            .addTag("nextcut-mp4-download").build()
                        WorkManager.getInstance(context).enqueue(request)
                        selectedRelease = null
                        Toast.makeText(context, if (english) "Video download started." else "ভিডিও ডাউনলোড শুরু হয়েছে।", Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(Icons.Rounded.Download, null)
                        Spacer(Modifier.width(5.dp))
                        Text(if (english) "Download" else "ডাউনলোড")
                    }
                }
            },
            containerColor = NextCutPalette.Surface,
            titleContentColor = NextCutPalette.TextPrimary,
            textContentColor = NextCutPalette.TextSecondary
        )
    }

    if (showDeleteAllConfirm) {
        AlertDialog(
            onDismissRequest = { if (!deletingAll) showDeleteAllConfirm = false },
            icon = { Icon(Icons.Rounded.DeleteForever, null, tint = Color(0xFFFF7B82)) },
            title = { Text(if (english) "Delete all projects?" else "সব প্রজেক্ট ডিলিট করবে?") },
            text = {
                Text(
                    if (english) "This will permanently delete all ${releases.size} rendered videos and their MP4 files from GitHub Releases. Source ZIP uploads and Android files are not included. This cannot be undone."
                    else "GitHub Releases থেকে তোমার সব ${releases.size}টি রেন্ডার করা ভিডিও ও MP4 ফাইল স্থায়ীভাবে মুছে যাবে। Source ZIP এবং ফোনের ফাইল মুছবে না। এই কাজ আর ফিরিয়ে আনা যাবে না।"
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !deletingAll,
                    onClick = {
                        val accessToken = token
                        if (accessToken.isNullOrBlank()) {
                            Toast.makeText(context, if (english) "Reconnect GitHub first." else "আগে GitHub আবার সংযুক্ত করো।", Toast.LENGTH_LONG).show()
                            showDeleteAllConfirm = false
                        } else {
                            deletingAll = true
                            scope.launch {
                                val snapshot = releases.toList()
                                val failed = mutableListOf<String>()
                                snapshot.forEach { release ->
                                    try {
                                        GitHubRepositoryClient.deleteRenderRelease(accessToken, release)
                                        releases = releases.filterNot { it.tag == release.tag }
                                    } catch (_: Exception) {
                                        failed.add(release.title)
                                    }
                                }
                                deletingAll = false
                                showDeleteAllConfirm = false
                                if (failed.isEmpty()) {
                                    Toast.makeText(context, if (english) "All rendered projects deleted." else "সব রেন্ডার করা প্রজেক্ট ডিলিট হয়েছে।", Toast.LENGTH_LONG).show()
                                } else {
                                    Toast.makeText(context, if (english) "Deleted ${snapshot.size - failed.size}; ${failed.size} failed. Refresh to retry." else "${snapshot.size - failed.size}টি ডিলিট হয়েছে, ${failed.size}টি ব্যর্থ। আবার রিফ্রেশ করে চেষ্টা করো।", Toast.LENGTH_LONG).show()
                                }
                                refreshKey++
                            }
                        }
                    }
                ) {
                    if (deletingAll) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Text(if (english) "Delete all permanently" else "সব স্থায়ীভাবে ডিলিট", color = Color(0xFFFF7B82))
                }
            },
            dismissButton = {
                TextButton(onClick = { if (!deletingAll) showDeleteAllConfirm = false }, enabled = !deletingAll) {
                    Text(if (english) "Cancel" else "বাতিল")
                }
            },
            containerColor = NextCutPalette.Surface,
            titleContentColor = NextCutPalette.TextPrimary,
            textContentColor = NextCutPalette.TextSecondary
        )
    }

    deleteTarget?.let { release ->
        AlertDialog(
            onDismissRequest = { if (deletingTag == null) deleteTarget = null },
            icon = { Icon(Icons.Rounded.DeleteForever, null, tint = Color(0xFFFF7B82)) },
            title = { Text(if (english) "Delete this video?" else "ভিডিওটি ডিলিট করবে?") },
            text = {
                Text(
                    if (english) "“${release.title}” will be permanently removed from GitHub Releases, including its MP4 file. This cannot be undone."
                    else "“${release.title}” GitHub Releases থেকে MP4 ফাইলসহ স্থায়ীভাবে মুছে যাবে। এটি আর ফিরিয়ে আনা যাবে না।"
                )
            },
            confirmButton = {
                TextButton(
                    enabled = deletingTag == null,
                    onClick = {
                        val accessToken = token
                        if (accessToken.isNullOrBlank()) {
                            Toast.makeText(context, if (english) "Reconnect GitHub first." else "আগে GitHub আবার সংযুক্ত করো।", Toast.LENGTH_LONG).show()
                            deleteTarget = null
                        } else {
                            deletingTag = release.tag
                            scope.launch {
                                try {
                                    GitHubRepositoryClient.deleteRenderRelease(accessToken, release)
                                    releases = releases.filterNot { it.tag == release.tag }
                                    selectedRelease = null
                                    Toast.makeText(context, if (english) "Video permanently deleted." else "ভিডিও স্থায়ীভাবে ডিলিট হয়েছে।", Toast.LENGTH_LONG).show()
                                    deleteTarget = null
                                } catch (error: Exception) {
                                    Toast.makeText(context, (if (english) "Delete failed: " else "ডিলিট করা যায়নি: ") + (error.message ?: "Unknown error"), Toast.LENGTH_LONG).show()
                                } finally {
                                    deletingTag = null
                                }
                            }
                        }
                    }
                ) {
                    if (deletingTag != null) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Text(if (english) "Delete permanently" else "স্থায়ীভাবে ডিলিট", color = Color(0xFFFF7B82))
                }
            },
            dismissButton = {
                TextButton(onClick = { if (deletingTag == null) deleteTarget = null }, enabled = deletingTag == null) {
                    Text(if (english) "Cancel" else "বাতিল")
                }
            }
        )
    }
}

@Composable
private fun RenderStatusPage(
    english: Boolean, rendering: Boolean, progress: Int, status: String?,
    previewUrl: String?, workState: String, token: String?, renderPhase: String,
    uploadProgress: Int, uploadedBytes: Long, uploadTotalBytes: Long, runnerProgress: String,
    onSaveRenderedFile: (String) -> Unit,
    onCancelRender: () -> Unit
) {
    var showCancelConfirm by remember { mutableStateOf(false) }
    var resolvedPreviewUrl by remember(previewUrl) { mutableStateOf(previewUrl) }
    val previewContext = androidx.compose.ui.platform.LocalContext.current

    // Older installed builds may finish successfully without persisting preview_url
    // in WorkManager output. Recover the latest published MP4 from GitHub Releases.
    LaunchedEffect(workState, previewUrl, token) {
        resolvedPreviewUrl = previewUrl
        if (workState == "SUCCEEDED" && previewUrl.isNullOrBlank() && !token.isNullOrBlank()) {
            resolvedPreviewUrl = runCatching {
                GitHubRepositoryClient.fetchRenderReleases(token).firstOrNull()?.videoUrl
            }.getOrNull()
        }
    }

    val previewPlayer = remember(resolvedPreviewUrl) {
        resolvedPreviewUrl?.takeIf { it.isNotBlank() }?.let { url ->
            ExoPlayer.Builder(previewContext).build().apply {
                setMediaItem(MediaItem.fromUri(Uri.parse(url)))
                prepare()
                playWhenReady = false
            }
        }
    }
    DisposableEffect(previewPlayer) { onDispose { previewPlayer?.release() } }
    val safeProgress = progress.coerceIn(0, 100)
    val runnerItems = remember(runnerProgress) {
        runCatching {
            val array = org.json.JSONArray(runnerProgress)
            (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.let { item ->
                    Triple(item.optInt("runner", index + 1), item.optInt("progress", 0).coerceIn(0, 100), item.optString("status", "queued"))
                }
            }
        }.getOrDefault(emptyList())
    }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), contentPadding = PaddingValues(top = 28.dp, bottom = 30.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        if (renderPhase == "Uploading" || (uploadProgress == 100 && renderPhase == "Preparing project")) item {
            val uploadedLabel = String.format(java.util.Locale.US, "%.1f", uploadedBytes / (1024.0 * 1024.0))
            val totalLabel = if (uploadTotalBytes > 0L) String.format(java.util.Locale.US, "%.1f", uploadTotalBytes / (1024.0 * 1024.0)) else null
            GlassPanel(Modifier.fillMaxWidth(), radius = 24) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CloudUpload, null, tint = ElectricBlue, modifier = Modifier.size(23.dp))
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (renderPhase == "Uploading") { if (english) "PROJECT ZIP UPLOAD" else "প্রজেক্ট ZIP আপলোড" } else { if (english) "ZIP UPLOAD COMPLETE" else "ZIP আপলোড সম্পন্ন" }, color = ElectricBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                        Text(if (renderPhase == "Uploading") { if (english) "Sending project chunks to GitHub" else "GitHub-এ প্রজেক্টের ফাইল পাঠানো হচ্ছে" } else { if (english) "Project sent. Preparing the render." else "প্রজেক্ট পাঠানো হয়েছে। রেন্ডারের প্রস্তুতি চলছে।" }, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(if (uploadProgress >= 0) "$uploadProgress%" else "…", fontSize = 25.sp, fontWeight = FontWeight.ExtraBold, color = ElectricBlue)
                }
                if (uploadProgress >= 0) {
                    LinearProgressIndicator(progress = { uploadProgress.coerceIn(0, 100) / 100f }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape), color = ElectricBlue, trackColor = NextCutPalette.Border)
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape), color = ElectricBlue, trackColor = NextCutPalette.Border)
                }
                Text(
                    if (totalLabel != null) "$uploadedLabel MB / $totalLabel MB" else if (english) "$uploadedLabel MB uploaded · total size unavailable" else "$uploadedLabel MB আপলোড হয়েছে · মোট সাইজ পাওয়া যায়নি",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp
                )
            }
        }
        item {
            GlassPanel(Modifier.fillMaxWidth(), radius = 28) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (rendering && renderPhase == "Uploading") (if (english) "UPLOADING PROJECT ZIP" else "প্রজেক্ট ZIP আপলোড হচ্ছে") else if (rendering) (if (english) "CLOUD RENDER RUNNING" else "ক্লাউড রেন্ডার চলছে") else if (workState == "SUCCEEDED") (if (english) "RENDER COMPLETED" else "রেন্ডার সম্পন্ন") else if (workState == "FAILED") (if (english) "RENDER FAILED" else "রেন্ডার ব্যর্থ") else (if (english) "LATEST RENDER" else "সর্বশেষ রেন্ডার"), color = ElectricBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
                        Text("$safeProgress%", fontSize = 52.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-2).sp)
                    }
                    if (rendering) CircularProgressIndicator(Modifier.size(34.dp), color = ElectricBlue, strokeWidth = 3.dp)
                    else Icon(if (workState == "SUCCEEDED") Icons.Rounded.CheckCircle else if (workState == "FAILED") Icons.Rounded.ErrorOutline else Icons.Rounded.CloudQueue, null, tint = if (workState == "SUCCEEDED") Mint else ElectricBlue, modifier = Modifier.size(38.dp))
                }
                LinearProgressIndicator(progress = { safeProgress / 100f }, modifier = Modifier.fillMaxWidth().height(9.dp).clip(CircleShape), color = if (workState == "FAILED") Color(0xFFFF7D8B) else ElectricBlue, trackColor = NextCutPalette.Border)
                Spacer(Modifier.height(10.dp))
                Text(status ?: if (english) "No render has been started yet." else "এখনো কোনো রেন্ডার শুরু করা হয়নি।", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 18.sp)
                Text("WORK STATE · $workState", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                if (rendering) {
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = { showCancelConfirm = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFF7D8B)),
                        border = BorderStroke(1.dp, Color(0xFFFF7D8B).copy(alpha = 0.65f))
                    ) {
                        Icon(Icons.Rounded.Cancel, null)
                        Spacer(Modifier.width(7.dp))
                        Text(if (english) "Cancel upload / render" else "আপলোড / রেন্ডার বাতিল করো", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        if (workState == "SUCCEEDED") item {
            GlassPanel(Modifier.fillMaxWidth(), radius = 24) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.PlayCircle, null, tint = NextCutPalette.Lime, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (english) "VIDEO PREVIEW" else "ভিডিও প্রিভিউ", color = NextCutPalette.Lime, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                        Text(if (english) "Watch your rendered video here" else "এখানেই রেন্ডার করা ভিডিও দেখো", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.height(12.dp))
                if (previewPlayer != null && !resolvedPreviewUrl.isNullOrBlank()) {
                    AndroidView(
                        factory = { viewContext ->
                            PlayerView(viewContext).apply {
                                player = previewPlayer
                                useController = true
                                controllerAutoShow = true
                            }
                        },
                        update = { it.player = previewPlayer },
                        modifier = Modifier.fillMaxWidth().height(210.dp).clip(RoundedCornerShape(16.dp))
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { onSaveRenderedFile(resolvedPreviewUrl!!) },
                        modifier = Modifier.fillMaxWidth().height(49.dp),
                        shape = RoundedCornerShape(15.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = NextCutPalette.Lime, contentColor = NextCutPalette.Background)
                    ) {
                        Icon(Icons.Rounded.Download, null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (english) "Download MP4" else "MP4 ডাউনলোড করো", fontWeight = FontWeight.Bold)
                    }
                } else {
                    Text(
                        if (english) "The MP4 was rendered. Finding its published preview link…" else "MP4 রেন্ডার সম্পন্ন হয়েছে। প্রকাশিত ভিডিওর Preview Link খোঁজা হচ্ছে…",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                }
            }
        }
        if (runnerItems.isNotEmpty()) item {
            GlassPanel(Modifier.fillMaxWidth(), radius = 24) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (english) "PARALLEL RENDER RUNNERS" else "সমান্তরাল রেন্ডার রানার", color = NextCutPalette.Lime, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                        Text(if (english) "Live progress from all five workers" else "পাঁচটি Runner-এর বাস্তব অগ্রগতি", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Text("${runnerItems.count { it.third == "completed" }}/5", color = NextCutPalette.Lime, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                }
                Spacer(Modifier.height(12.dp))
                runnerItems.forEach { (number, percent, state) ->
                    val completed = state == "completed"
                    val active = state == "running"
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(if (completed) NextCutPalette.Lime.copy(alpha = 0.16f) else NextCutPalette.SurfaceElevated), contentAlignment = Alignment.Center) {
                            if (completed) Icon(Icons.Rounded.Check, null, tint = NextCutPalette.Lime, modifier = Modifier.size(17.dp))
                            else Text(number.toString().padStart(2, '0'), color = if (active) NextCutPalette.Lime else NextCutPalette.TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(if (english) "Runner $number" else "রানার $number", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.weight(1f))
                                Text(if (completed) (if (english) "Done" else "সম্পন্ন") else if (active) (if (english) "Rendering" else "রেন্ডার হচ্ছে") else (if (english) "Waiting" else "অপেক্ষায়"), color = if (completed || active) NextCutPalette.Lime else NextCutPalette.TextMuted, fontSize = 9.sp)
                                Spacer(Modifier.width(8.dp))
                                Text("$percent%", color = NextCutPalette.TextPrimary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                            LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape), color = NextCutPalette.Lime, trackColor = NextCutPalette.Border)
                        }
                    }
                    if (number != runnerItems.last().first) Spacer(Modifier.height(12.dp))
                }
                Text(if (english) "Each runner renders a separate frame range. Percentages are reported by the cloud workers." else "প্রতিটি Runner আলাদা Frame Range রেন্ডার করে। শতাংশ সরাসরি Cloud Worker থেকে পাওয়া যায়।", color = NextCutPalette.TextMuted, fontSize = 9.sp, lineHeight = 14.sp)
            }
        }
        item {
            GlassPanel(Modifier.fillMaxWidth(), radius = 22) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.NotificationsActive, null, tint = Violet, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (english) "Background rendering" else "ব্যাকগ্রাউন্ডে রেন্ডার", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(if (english) "You can leave Next Cut or lock your screen. The foreground render task keeps running." else "তুমি Next Cut থেকে বের হতে পারো বা স্ক্রিন Lock করতে পারো। Foreground Render কাজ চলতে থাকবে।", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, lineHeight = 17.sp)
                    }
                }
            }
        }
        item {
        if (showCancelConfirm) {
            AlertDialog(
                onDismissRequest = { showCancelConfirm = false },
                title = { Text(if (english) "Cancel this render?" else "রেন্ডার বাতিল করবে?") },
                text = {
                    Text(
                        if (english) "The ZIP upload will stop and Next Cut will also request GitHub to cancel the matching cloud render job." else "ZIP আপলোড বন্ধ হবে এবং GitHub-এর সংশ্লিষ্ট Cloud Render Job-টিও বাতিল করার অনুরোধ পাঠানো হবে।",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        showCancelConfirm = false
                        onCancelRender()
                    }) {
                        Text(if (english) "Yes, cancel" else "হ্যাঁ, বাতিল করো", color = Color(0xFFFF7D8B))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showCancelConfirm = false }) {
                        Text(if (english) "Keep running" else "চালু থাক")
                    }
                }
            )
        }
        }
    }
}


private fun saveRenderedVideoToGallery(context: Context, sourcePath: String): Boolean {
    val source = File(sourcePath)
    if (!source.exists() || source.length() <= 0L) return false
    val values = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, Uri.parse(sourcePath).lastPathSegment?.substringAfterLast('/')?.takeIf { it.endsWith(".mp4", true) } ?: "Rendered-video.mp4")
        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Next Cut")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
    }
    val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return false
    return try {
        context.contentResolver.openOutputStream(uri)?.use { output ->
            source.inputStream().use { input -> input.copyTo(output) }
        } ?: error("Could not open destination")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val ready = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            context.contentResolver.update(uri, ready, null, null)
        }
        true
    } catch (_: Exception) {
        context.contentResolver.delete(uri, null, null)
        false
    }
}

@Composable
private fun GeminiPromptPage(english: Boolean, onCopy: (GeminiPromptOption) -> Unit) {
    var selectedIndex by remember { mutableIntStateOf(2) }
    val selectedPrompt = GeminiMasterPrompt.options[selectedIndex]
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
        Text(if (english) "Prompt library" else "প্রম্পট লাইব্রেরি", fontSize = 27.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 22.dp))
        Text(if (english) "Ready-to-use creative instructions." else "তোমার কাজের জন্য তৈরি প্রম্পট বেছে নাও।", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
            items(GeminiMasterPrompt.options) { option ->
                val index = GeminiMasterPrompt.options.indexOf(option)
                FilterChip(selected = selectedIndex == index, onClick = { selectedIndex = index }, label = { Text(option.title, maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
        }
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(23.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(selectedPrompt.title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(selectedPrompt.subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(if (english) "PROMPT PREVIEW" else "প্রম্পট প্রিভিউ", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.sp)
                Surface(Modifier.fillMaxWidth().weight(1f, fill = false), shape = RoundedCornerShape(15.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)) {
                    LazyColumn(Modifier.padding(14.dp), contentPadding = PaddingValues(bottom = 10.dp)) { item { Text(selectedPrompt.text, fontSize = 12.sp, lineHeight = 19.sp) } }
                }
                Button(onClick = { onCopy(selectedPrompt) }, modifier = Modifier.fillMaxWidth().height(49.dp), shape = RoundedCornerShape(15.dp)) {
                    Icon(Icons.Rounded.ContentCopy, null); Spacer(Modifier.width(8.dp)); Text(if (english) "Copy prompt" else "প্রম্পট কপি করো", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun SettingsPage(
    english: Boolean, dark: Boolean, checkingUpdate: Boolean, updateMessage: String?,
    onCheckUpdates: () -> Unit, onLanguage: (Boolean) -> Unit, onTheme: (Boolean) -> Unit,
    parallelJobs: Int, onParallelJobs: (Int) -> Unit,
    githubConnected: Boolean, githubBusy: Boolean, githubCode: String?, githubMessage: String?,
    onConnectGitHub: () -> Unit, onDisconnectGitHub: () -> Unit, onCopyCode: (String) -> Unit
) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp), contentPadding = PaddingValues(top = 22.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Text(if (english) "Settings" else "সেটিংস", fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text(if (english) "Your app, your preferences." else "অ্যাপ সাজিয়ে নাও নিজের পছন্দমতো।", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        }
        item {
            GlassPanel(Modifier.fillMaxWidth(), radius = 22) {
                Text(if (english) "APPEARANCE & LANGUAGE" else "থিম ও ভাষা", fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp, color = MaterialTheme.colorScheme.primary)
                Row(Modifier.fillMaxWidth().padding(top = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.DarkMode, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(if (english) "Dark appearance" else "ডার্ক মোড", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(if (english) "Use a darker studio canvas" else "গাঢ় স্টুডিও থিম ব্যবহার করো", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                    }
                    Switch(checked = dark, onCheckedChange = onTheme)
                }
                HorizontalDivider(Modifier.padding(vertical = 9.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Language, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(if (english) "English interface" else "ইংরেজি ভাষা", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(if (english) "Turn off to use Bangla" else "বন্ধ করলে বাংলা ব্যবহার হবে", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                    }
                    Switch(checked = english, onCheckedChange = onLanguage)
                }
            }
        }
        item {
            GlassPanel(Modifier.fillMaxWidth(), radius = 22) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Code, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("GitHub", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(if (githubConnected) (if (english) "Connected · cloud render enabled" else "সংযুক্ত · ক্লাউড রেন্ডার চালু") else (if (english) "Connect to upload and render projects" else "প্রজেক্ট আপলোড ও রেন্ডারের জন্য সংযুক্ত করো"), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                    }
                    Icon(if (githubConnected) Icons.Rounded.CheckCircle else Icons.Rounded.Link, null, tint = if (githubConnected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (githubConnected) OutlinedButton(onClick = onDisconnectGitHub, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(46.dp), shape = RoundedCornerShape(15.dp)) { Text(if (english) "Disconnect GitHub" else "GitHub সংযোগ বিচ্ছিন্ন করো") }
                else Button(onClick = onConnectGitHub, enabled = !githubBusy, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(46.dp), shape = RoundedCornerShape(15.dp)) {
                    if (githubBusy) CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.Link, null)
                    Spacer(Modifier.width(8.dp)); Text(if (english) "Connect GitHub" else "GitHub সংযুক্ত করো")
                }
                githubCode?.let { code ->
                    Text(if (english) "Enter this code on GitHub:" else "GitHub-এ এই কোডটি দাও:", fontSize = 11.sp, modifier = Modifier.padding(top = 10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(code, modifier = Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        IconButton(onClick = { onCopyCode(code) }) { Icon(Icons.Rounded.ContentCopy, contentDescription = if (english) "Copy code" else "কোড কপি") }
                    }
                }
                githubMessage?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp)) }
            }
        }
        item {
            GlassPanel(Modifier.fillMaxWidth(), radius = 22) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.SystemUpdate, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (english) "App updates" else "অ্যাপ আপডেট", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(if (english) "Keep Next Cut up to date" else "সর্বশেষ সংস্করণ ব্যবহার করো", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                    }
                }
                OutlinedButton(onClick = onCheckUpdates, enabled = !checkingUpdate, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(46.dp), shape = RoundedCornerShape(15.dp)) {
                    if (checkingUpdate) CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.Refresh, null)
                    Spacer(Modifier.width(8.dp)); Text(if (checkingUpdate) (if (english) "Checking…" else "চেক করা হচ্ছে…") else (if (english) "Check for updates" else "আপডেট চেক করো"))
                }
                AnimatedVisibility(updateMessage != null) { Text(updateMessage.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp)) }
            }
        }
        item { Text("NEXT CUT  ·  Android", modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp, letterSpacing = 1.sp) }
    }
}

