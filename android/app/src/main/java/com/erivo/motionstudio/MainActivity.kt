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
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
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
private val ElectricBlue = Color(0xFFD8B4FE)
private val Violet = Color(0xFFC4B5FD)
private val Mint = Color(0xFFE9D5FF)
private val Night = Color(0xFF171020)
private val MacGraphite = Color(0xFF241A31)
private val MacSilver = Color(0xFFD8C9E8)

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
    val renderedFile = renderWork?.outputData?.getString("preview_url")
    val dark = prefs?.get(KEY_DARK) ?: true
    val english = prefs?.get(KEY_ENGLISH) ?: false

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
            zipName = uri.lastPathSegment?.substringAfterLast('/') ?: "Project.zip"
            validation = null
        }
    }

    val scheme = if (dark) darkColorScheme(
        primary = ElectricBlue, onPrimary = Color(0xFF241331),
        secondary = Violet, onSecondary = Color(0xFF28183A),
        background = Color(0xFF171020), onBackground = Color(0xFFF8F1FF),
        surface = Color(0xFF241A31), onSurface = Color(0xFFF8F1FF),
        surfaceVariant = Color(0xFF342541), onSurfaceVariant = Color(0xFFD0C2DF),
        outline = Color(0xFF655174), error = Color(0xFFFF9298), onError = Color(0xFF35171A)
    ) else lightColorScheme(
        primary = Color(0xFF8B5CF6), onPrimary = Color.White,
        secondary = Color(0xFF9B7ED0), onSecondary = Color.White,
        background = Color(0xFFF7F1FF), onBackground = Color(0xFF30233D),
        surface = Color(0xFFFFFBFF), onSurface = Color(0xFF30233D),
        surfaceVariant = Color(0xFFEDE3F8), onSurfaceVariant = Color(0xFF6C5B7B),
        outline = Color(0xFFD5C5E5), error = Color(0xFFB42335), onError = Color.White
    )

    SideEffect {
        val activity = context as? ComponentActivity
        activity?.window?.let { window ->
            window.statusBarColor = (if (dark) Color(0xFF171020) else Color(0xFFF7F1FF)).toArgb()
            window.navigationBarColor = (if (dark) Color(0xFF171020) else Color(0xFFF7F1FF)).toArgb()
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }

    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalContentColor provides scheme.onBackground) {
        Box(Modifier.fillMaxSize().background(scheme.background)) {
            if (dark) AmbientGlow()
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
                            renderedFile = renderedFile,
                            onStartRender = {
                                val uri = zipUri
                                val token = GitHubDeviceAuth.getToken(context)
                                if (uri == null) {
                                    Toast.makeText(context, if (english) "Choose a project ZIP first." else "আগে একটি ZIP নির্বাচন করো।", Toast.LENGTH_SHORT).show()
                                } else if (token == null) {
                                    Toast.makeText(context, if (english) "Connect GitHub in Settings first." else "আগে Settings থেকে GitHub সংযুক্ত করো।", Toast.LENGTH_SHORT).show()
                                    page = 4
                                } else if (rendering) {
                                    page = 2
                                } else {
                                    val request = OneTimeWorkRequestBuilder<NextCutRenderWorker>()
                                        .setInputData(workDataOf(NextCutRenderWorker.KEY_ZIP_URI to uri.toString()))
                                        .addTag(NextCutRenderWorker.TAG)
                                        .build()
                                    WorkManager.getInstance(context).enqueueUniqueWork(NextCutRenderWorker.UNIQUE_WORK_NAME, ExistingWorkPolicy.KEEP, request)
                                    renderPrefs.edit().putString("last_work_id", request.id.toString()).apply()
                                    renderWorkId = request.id.toString()
                                    page = 2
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
                        1 -> ProjectsPage(english, dark, zipName, validation)
                        2 -> RenderStatusPage(
                            english, rendering, renderProgress, renderStatus, renderedFile, renderWork?.state?.name ?: "IDLE",
                            onSaveRenderedFile = { url ->
                                scope.launch {
                                    try {
                                        Toast.makeText(context, if (english) "Downloading MP4…" else "MP4 ডাউনলোড হচ্ছে…", Toast.LENGTH_SHORT).show()
                                        val downloaded = withContext(Dispatchers.IO) { GitHubRepositoryClient.downloadMp4ForSaving(context, url) }
                                        val saved = withContext(Dispatchers.IO) { saveRenderedVideoToGallery(context, downloaded.absolutePath) }
                                        Toast.makeText(context, if (saved) {
                                            if (english) "MP4 saved to Movies/Next Cut." else "MP4 Movies/Next Cut ফোল্ডারে সেভ হয়েছে।"
                                        } else {
                                            if (english) "Could not save MP4. Please try again." else "MP4 সেভ করা যায়নি। আবার চেষ্টা করো।"
                                        }, Toast.LENGTH_LONG).show()
                                    } catch (error: Exception) {
                                        Toast.makeText(context, error.message ?: if (english) "MP4 download failed." else "MP4 ডাউনলোড ব্যর্থ হয়েছে।", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        )
                        3 -> GeminiPromptPage(english) {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Next Cut Gemini Master Prompt", GeminiMasterPrompt.text))
                            Toast.makeText(context, if (english) "Gemini Master Prompt copied" else "Gemini Master Prompt কপি হয়েছে", Toast.LENGTH_SHORT).show()
                        }
                        else -> SettingsPage(
                            english, dark, checkingUpdate, updateError,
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
        drawRect(Brush.verticalGradient(listOf(Color(0xFF30213F), Color(0xFF171020), Color(0xFF100B17))))
        drawCircle(Brush.radialGradient(listOf(Color(0x33B78AFF), Color.Transparent), center = Offset(size.width * .85f, size.height * .08f), radius = size.width * .75f), radius = size.width * .75f, center = Offset(size.width * .85f, size.height * .08f))
        drawCircle(Brush.radialGradient(listOf(Color(0x229B7ED0), Color.Transparent), center = Offset(size.width * .08f, size.height * .72f), radius = size.width * .62f), radius = size.width * .62f, center = Offset(size.width * .08f, size.height * .72f))
    }
}

@Composable
private fun GlassPanel(
    modifier: Modifier = Modifier,
    radius: Int = 24,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(radius.dp)
    Column(
        modifier.shadow(18.dp, shape, ambientColor = Color(0x44000000), spotColor = Color(0x33000000))
            .clip(shape)
            .background(Brush.linearGradient(listOf(
                MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
                MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.78f)
            )))
            .border(1.dp, if (MaterialTheme.colorScheme.background == Color(0xFF17191F)) Color(0xFF424752) else Color.White, shape)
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
        Triple(Icons.Rounded.Dashboard, if (english) "Home" else "হোম", 0),
        Triple(Icons.Rounded.FolderCopy, if (english) "Projects" else "প্রজেক্ট", 1),
        Triple(Icons.Rounded.Movie, if (english) "Render" else "রেন্ডার", 2),
        Triple(Icons.Rounded.AutoAwesome, if (english) "Gemini" else "জেমিনি", 3),
        Triple(Icons.Rounded.Settings, if (english) "Settings" else "সেটিংস", 4)
    )
    val shape = RoundedCornerShape(26.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 9.dp)
            .shadow(18.dp, shape, ambientColor = Color(0x44000000))
            .clip(shape)
            .background(if (dark) Color(0xF5261C32) else Color(0xFDFCF9FF))
            .border(1.dp, if (dark) Color(0xFF59466D) else Color(0xFFE7DDF1), shape)
            .padding(horizontal = 7.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEach { (icon, label, index) ->
            val selected = page == index
            val tint = if (selected) Color(0xFFB99AFF) else MaterialTheme.colorScheme.onSurfaceVariant
            val scale by animateFloatAsState(if (selected) 1.04f else 1f,
                spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow), label = "navScale")
            Column(
                Modifier.weight(1f).scale(scale).clip(RoundedCornerShape(18.dp))
                    .background(if (selected) Color(0x337E57C2) else Color.Transparent)
                    .clickable { onSelect(index) }.padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(if (selected) 21.dp else 19.dp))
                Text(label, color = tint, fontSize = 9.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
                if (selected) Box(Modifier.width(13.dp).height(2.dp).clip(CircleShape).background(tint))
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
    Box(Modifier.fillMaxSize().background(Color(0xFF171020)).padding(WindowInsets.safeDrawing.asPaddingValues())) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(Brush.radialGradient(listOf(Color(0x443D6FFF), Color.Transparent), Offset(size.width * .85f, size.height * .12f), size.width * .78f), size.width * .78f, Offset(size.width * .85f, size.height * .12f))
            drawCircle(Brush.radialGradient(listOf(Color(0x339B70FF), Color.Transparent), Offset(size.width * .08f, size.height * .72f), size.width * .62f), size.width * .62f, Offset(size.width * .08f, size.height * .72f))
        }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 22.dp), contentPadding = PaddingValues(top = 22.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("NEXT CUT", color = Color.White, fontWeight = FontWeight.Black, letterSpacing = 2.4.sp, fontSize = 16.sp)
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.clip(CircleShape).background(Color(0x225D8CFF)).border(1.dp, Color(0x66B78AFF), CircleShape).padding(horizontal = 11.dp, vertical = 7.dp)) {
                        Text(if (english) "CLOUD RENDER" else "ক্লাউড রেন্ডার", color = Color(0xFF9CB8FF), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (english) "Creating your video" else "তোমার ভিডিও তৈরি হচ্ছে", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                    Text(if (english) "Your project is rendering on GitHub cloud." else "GitHub ক্লাউডে তোমার ভিডিও রেন্ডার হচ্ছে।", color = Color(0xFF9BAAC4), fontSize = 12.sp)
                }
            }
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Brush.linearGradient(listOf(Color(0xE91B2941), Color(0xE9101828)))).border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(28.dp)).padding(20.dp), verticalArrangement = Arrangement.spacedBy(15.dp)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("$safeProgress", color = Color.White, fontSize = 54.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-2).sp)
                        Text("%", color = Color(0xFF8FAEFF), fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
                        Spacer(Modifier.weight(1f))
                        Box(Modifier.size(48.dp).clip(CircleShape).background(Color(0x2255E0B5)), contentAlignment = Alignment.Center) {
                            if (safeProgress >= 100) Icon(Icons.Rounded.CheckCircle, null, tint = Mint, modifier = Modifier.size(27.dp))
                            else CircularProgressIndicator(Modifier.size(25.dp), color = ElectricBlue, strokeWidth = 2.5.dp)
                        }
                    }
                    LinearProgressIndicator(progress = { animatedProgress }, modifier = Modifier.fillMaxWidth().height(9.dp).clip(CircleShape), color = ElectricBlue, trackColor = Color(0x334B5D7A))
                    Text(status.ifBlank { if (english) "Waiting for GitHub runner…" else "GitHub রেন্ডারারের অপেক্ষায়…" }, color = Color(0xFFB9C7DE), fontSize = 12.sp, lineHeight = 18.sp)
                    Text(if (english) "LIVE PROGRESS FROM RENDERED FRAMES" else "রেন্ডার হওয়া ফ্রেম থেকে লাইভ অগ্রগতি", color = Color(0xFF7586A5), fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                }
            }
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(25.dp)).background(Color(0xC8172030)).border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(25.dp)).padding(17.dp), verticalArrangement = Arrangement.spacedBy(17.dp)) {
                    Text(if (english) "RENDER PIPELINE" else "রেন্ডার প্রক্রিয়া", color = Color(0xFF91A6CB), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                    steps.forEachIndexed { index, step ->
                        val complete = index < phaseIndex
                        val active = index == phaseIndex
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(39.dp).clip(RoundedCornerShape(13.dp)).background(if (complete) Color(0x2255E0B5) else if (active) Color(0x335D8CFF) else Color(0x1FFFFFFF)).border(1.dp, if (complete) Color(0x6655E0B5) else if (active) Color(0x66B78AFF) else Color(0x22FFFFFF), RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
                                if (complete) Icon(Icons.Rounded.Check, null, tint = Mint, modifier = Modifier.size(19.dp))
                                else Icon(step.third, null, tint = if (active) Color(0xFF9CB8FF) else Color(0xFF71809A), modifier = Modifier.size(19.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(step.second, color = if (complete || active) Color.White else Color(0xFF78869F), fontSize = 13.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                                Text(if (complete) { if (english) "Completed" else "সম্পন্ন" } else if (active) { if (english) "In progress" else "চলছে" } else { if (english) "Waiting" else "অপেক্ষায়" }, color = if (complete) Mint else if (active) Color(0xFF9CB8FF) else Color(0xFF71809A), fontSize = 9.sp)
                            }
                            if (active) CircularProgressIndicator(Modifier.size(17.dp), color = ElectricBlue, strokeWidth = 2.dp)
                        }
                    }
                }
            }
            item {
                Text(if (english) "Keep Next Cut open while your render is running." else "রেন্ডার চলার সময় Next Cut অ্যাপটি খোলা রাখো।", color = Color(0xFF71809A), fontSize = 10.sp)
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
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val panel = if (dark) Color(0xFF241A31) else Color(0xFFFFFBFF)
    val heroShape = RoundedCornerShape(30.dp)
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(17.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(43.dp).clip(RoundedCornerShape(15.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFFB99AFF), Color(0xFF7650B8)))),
                    contentAlignment = Alignment.Center
                ) { Text("N", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Black) }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text("NEXT CUT", fontWeight = FontWeight.Black, fontSize = 16.sp, letterSpacing = 2.sp)
                    Text(if (english) "CREATOR WORKSPACE" else "ক্রিয়েটর ওয়ার্কস্পেস", color = muted, fontSize = 9.sp, letterSpacing = 1.5.sp)
                }
                Box(
                    Modifier.clip(CircleShape).background(if (githubConnected) Color(0x2225B887) else Color(0x22A78BFA))
                        .padding(horizontal = 11.dp, vertical = 8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (githubConnected) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff, null,
                            tint = if (githubConnected) Color(0xFF43C99B) else Color(0xFFB79AFF), modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(if (githubConnected) (if (english) "CONNECTED" else "সংযুক্ত") else (if (english) "OFFLINE" else "সংযুক্ত নয়"),
                            fontSize = 9.sp, fontWeight = FontWeight.Bold,
                            color = if (githubConnected) Color(0xFF43C99B) else Color(0xFFB79AFF))
                    }
                }
            }
        }
        item {
            Box(
                Modifier.fillMaxWidth().clip(heroShape)
                    .background(Brush.linearGradient(
                        if (dark) listOf(Color(0xFF563B78), Color(0xFF342147), Color(0xFF21172E))
                        else listOf(Color(0xFF9D78D8), Color(0xFF7952B4), Color(0xFF4B3472))
                    ))
                    .padding(22.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (english) "YOUR NEXT STORY STARTS HERE" else "তোমার পরের গল্পের শুরু এখানে",
                            color = Color(0xFFE9D9FF), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
                        Spacer(Modifier.weight(1f))
                        Icon(Icons.Rounded.AutoAwesome, null, tint = Color(0xFFE9D9FF), modifier = Modifier.size(19.dp))
                    }
                    Text(if (english) "Create something\nworth watching." else "এমন ভিডিও তৈরি করো,\nযা সবাই দেখতে চাইবে।",
                        color = Color.White, fontSize = 29.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-.6).sp)
                    Text(if (english) "Upload your project. Let the cloud handle the render." else "প্রজেক্ট আপলোড করো, ক্লাউডে ভিডিও রেন্ডার হতে দাও।",
                        color = Color(0xFFE6DDF1), fontSize = 11.sp, lineHeight = 17.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.clip(CircleShape).background(Color(0x2FFFFFFF)).padding(horizontal = 10.dp, vertical = 7.dp)) {
                            Text("16:9  ·  MP4", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                        Box(Modifier.clip(CircleShape).background(Color(0x2FFFFFFF)).padding(horizontal = 10.dp, vertical = 7.dp)) {
                            Text(if (english) "CLOUD RENDER" else "ক্লাউড রেন্ডার", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (english) "New project" else "নতুন প্রজেক্ট", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(if (english) "Start with a Remotion ZIP package" else "Remotion ZIP ফাইল দিয়ে শুরু করো", color = muted, fontSize = 11.sp)
                }
                Text("01 / 03", color = Color(0xFFAE8BE7), fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
        item {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(25.dp))
                    .background(panel)
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = .35f), RoundedCornerShape(25.dp))
                    .padding(17.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(Color(0x227E57C2)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.FolderZip, null, tint = Color(0xFFB99AFF), modifier = Modifier.size(23.dp))
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (english) "Project package" else "প্রজেক্ট প্যাকেজ", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(if (english) "ZIP file · Remotion project" else "ZIP ফাইল · Remotion প্রজেক্ট", fontSize = 10.sp, color = muted)
                    }
                    Icon(Icons.Rounded.MoreVert, null, tint = muted)
                }
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                        .background(if (dark) Color(0xFF30233E) else Color(0xFFF2EAFB))
                        .border(1.dp, Color(0x557E57C2), RoundedCornerShape(20.dp))
                        .clickable { onPick() }.padding(vertical = 23.dp, horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(48.dp).clip(CircleShape).background(Color(0x337E57C2)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.CloudUpload, null, tint = Color(0xFFB99AFF), modifier = Modifier.size(25.dp))
                        }
                        Text(if (zipName == null) (if (english) "Tap to choose project ZIP" else "প্রজেক্ট ZIP নির্বাচন করতে চাপো") else zipName,
                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (english) "Browse files on your phone" else "ফোনের ফাইল থেকে নির্বাচন করো", color = muted, fontSize = 10.sp)
                    }
                }
                if (zipName != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.InsertDriveFile, null, tint = Color(0xFFB99AFF), modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(zipName, Modifier.weight(1f), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(Icons.Rounded.CheckCircle, null, tint = Color(0xFF43C99B), modifier = Modifier.size(17.dp))
                    }
                    OutlinedButton(
                        onClick = onValidate, enabled = !validating,
                        modifier = Modifier.fillMaxWidth().height(47.dp), shape = RoundedCornerShape(14.dp)
                    ) {
                        if (validating) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Rounded.FactCheck, null)
                        Spacer(Modifier.width(7.dp))
                        Text(if (validating) (if (english) "Checking package…" else "প্রজেক্ট যাচাই হচ্ছে…") else (if (english) "Validate project" else "প্রজেক্ট যাচাই করো"))
                    }
                    AnimatedVisibility(validation != null) {
                        Text(validation.orEmpty(), color = if (validation.orEmpty().contains("সফল") || validation.orEmpty().contains("success", true)) Color(0xFF43C99B) else Color(0xFFFF8796),
                            fontSize = 10.sp, lineHeight = 15.sp)
                    }
                    if (validation.orEmpty().contains("সফল") || validation.orEmpty().contains("success", true)) {
                        Button(
                            onClick = onStartRender, enabled = !rendering && githubConnected,
                            modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(15.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF9B79D1), contentColor = Color.White)
                        ) {
                            Icon(if (rendering) Icons.Rounded.Sync else Icons.Rounded.PlayArrow, null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (rendering) (if (english) "Rendering…" else "রেন্ডার হচ্ছে…") else (if (english) "Upload & render video" else "আপলোড করে ভিডিও তৈরি করো"),
                                fontWeight = FontWeight.Bold)
                        }
                        if (!githubConnected) Text(if (english) "Connect GitHub in Settings first." else "প্রথমে Settings থেকে GitHub সংযুক্ত করো।", color = muted, fontSize = 10.sp)
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(
                    Triple(Icons.Rounded.FolderOpen, if (english) "SELECT" else "নির্বাচন", "01"),
                    Triple(Icons.Rounded.Verified, if (english) "CHECK" else "যাচাই", "02"),
                    Triple(Icons.Rounded.MovieCreation, if (english) "RENDER" else "রেন্ডার", "03")
                ).forEach { step ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
                            .background(if (dark) Color(0xFF241A31) else Color(0xFFFFFBFF))
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = .28f), RoundedCornerShape(18.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(step.third, color = Color(0xFFB99AFF), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        Icon(step.first, null, tint = Color(0xFFB99AFF), modifier = Modifier.size(21.dp))
                        Text(step.second, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
        }
        if (rendering || renderStatus != null) item {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                    .background(if (dark) Color(0xFF241A31) else Color(0xFFFFFBFF))
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = .3f), RoundedCornerShape(22.dp))
                    .clickable { onStartRender() }.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CloudSync, null, tint = Color(0xFFB99AFF))
                    Spacer(Modifier.width(8.dp))
                    Text(if (english) "Latest render" else "সর্বশেষ রেন্ডার", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text("$renderProgress%", color = Color(0xFFB99AFF), fontWeight = FontWeight.ExtraBold)
                }
                if (rendering) LinearProgressIndicator(progress = { (renderProgress.coerceIn(0,100))/100f }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape))
                Text(renderStatus.orEmpty(), color = muted, fontSize = 10.sp, lineHeight = 15.sp)
                if (renderedFile != null) Text(if (english) "Preview is ready · Open Render" else "প্রিভিউ তৈরি · Render ট্যাবে যাও", color = Color(0xFF43C99B), fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}


@Composable
private fun MiniInfoChip(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String) {
    Row(Modifier.clip(CircleShape).background(Color(0x1CFFFFFF)).padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Color(0xFFE0C9FF), modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun WorkflowStep(number: String, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier) {
    GlassPanel(modifier, radius = 18) {
        Text(number, color = ElectricBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Icon(icon, null, tint = Color(0xFFE0C9FF), modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(7.dp))
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ProjectsPage(english: Boolean, dark: Boolean, zipName: String?, validation: String?) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 22.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(17.dp)
    ) {
        item {
            Text(if (english) "Your workspace" else "তোমার ওয়ার্কস্পেস", fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
            Text(if (english) "Keep every project in one place." else "সব প্রজেক্ট এক জায়গায় গুছিয়ে রাখো।", color = muted, fontSize = 11.sp)
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(
                    Triple(Icons.Rounded.FolderZip, if (english) "Selected ZIP" else "নির্বাচিত ZIP", if (zipName != null) "1" else "0"),
                    Triple(Icons.Rounded.Movie, if (english) "Rendered" else "রেন্ডার", "—")
                ).forEach { stat ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(21.dp))
                            .background(if (dark) Color(0xFF2A2036) else Color(0xFFFFFBFF))
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = .3f), RoundedCornerShape(21.dp))
                            .padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(stat.first, null, tint = Color(0xFFB99AFF), modifier = Modifier.size(21.dp))
                        Text(stat.third, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                        Text(stat.second, color = muted, fontSize = 10.sp)
                    }
                }
            }
        }
        item {
            Text(if (english) "PROJECT FILE" else "প্রজেক্ট ফাইল", color = Color(0xFFB99AFF), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
            if (zipName != null) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                        .background(if (dark) Color(0xFF2A2036) else Color(0xFFFFFBFF))
                        .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = .3f), RoundedCornerShape(22.dp))
                        .padding(16.dp), verticalArrangement = Arrangement.spacedBy(11.dp)
                ) {
                    Box(Modifier.fillMaxWidth().height(116.dp).clip(RoundedCornerShape(16.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF65468B), Color(0xFF32233F)))),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.MovieFilter, null, tint = Color(0xFFE8D9FF), modifier = Modifier.size(48.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.FolderZip, null, tint = Color(0xFFB99AFF))
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(zipName, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(validation ?: if (english) "Selected on this device" else "ফোনে নির্বাচন করা হয়েছে", color = muted, fontSize = 10.sp)
                        }
                        Icon(Icons.Rounded.MoreHoriz, null, tint = muted)
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                        .background(if (dark) Color(0xFF2A2036) else Color(0xFFFFFBFF))
                        .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = .3f), RoundedCornerShape(24.dp))
                        .padding(vertical = 35.dp, horizontal = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Box(Modifier.size(60.dp).clip(CircleShape).background(Color(0x227E57C2)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.FolderOpen, null, tint = Color(0xFFB99AFF), modifier = Modifier.size(29.dp))
                    }
                    Text(if (english) "No projects yet" else "এখনো কোনো প্রজেক্ট নেই", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(if (english) "Choose a Remotion ZIP from Home to get started." else "শুরু করতে Home থেকে Remotion ZIP নির্বাচন করো।",
                        color = muted, fontSize = 10.sp, lineHeight = 16.sp)
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Info, null, tint = muted, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(7.dp))
                Text(if (english) "Project history is stored as the latest active workspace." else "এখানে বর্তমানে সর্বশেষ নির্বাচিত প্রজেক্ট দেখানো হচ্ছে।",
                    color = muted, fontSize = 9.sp, lineHeight = 14.sp)
            }
        }
    }
}


@Composable
private fun RenderStatusPage(
    english: Boolean, rendering: Boolean, progress: Int, status: String?,
    renderedFile: String?, workState: String, onSaveRenderedFile: (String) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val previewUrl = renderedFile?.takeIf { it.startsWith("https://") }
    val player = remember(previewUrl) {
        previewUrl?.let { url ->
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(Uri.parse(url)))
                prepare()
                playWhenReady = false
            }
        }
    }
    DisposableEffect(player) { onDispose { player?.release() } }
    val safeProgress = progress.coerceIn(0, 100)
    val success = workState == "SUCCEEDED"
    val failed = workState == "FAILED"
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 22.dp, bottom = 30.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text(if (english) "Render room" else "রেন্ডার রুম", fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
            Text(if (english) "Track your cloud render and preview the result." else "ক্লাউড রেন্ডারের অগ্রগতি দেখো এবং ভিডিও প্রিভিউ করো।",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
        }
        item {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
                    .background(Brush.linearGradient(
                        if (failed) listOf(Color(0xFF693B52), Color(0xFF2D1C30))
                        else if (success) listOf(Color(0xFF426E67), Color(0xFF1F302F))
                        else listOf(Color(0xFF674A8D), Color(0xFF2C203B))
                    )).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(15.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (rendering) (if (english) "RENDER IN PROGRESS" else "রেন্ডার চলছে")
                            else if (success) (if (english) "RENDER COMPLETE" else "রেন্ডার সম্পন্ন")
                            else if (failed) (if (english) "RENDER FAILED" else "রেন্ডার ব্যর্থ")
                            else (if (english) "RENDER STATUS" else "রেন্ডার স্ট্যাটাস"),
                            color = Color(0xFFE9D9FF), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                        Text("$safeProgress%", color = Color.White, fontSize = 48.sp, fontWeight = FontWeight.Black, letterSpacing = (-2).sp)
                    }
                    Box(Modifier.size(54.dp).clip(RoundedCornerShape(18.dp)).background(Color(0x22FFFFFF)), contentAlignment = Alignment.Center) {
                        Icon(if (success) Icons.Rounded.CheckCircle else if (failed) Icons.Rounded.ErrorOutline else Icons.Rounded.CloudSync,
                            null, tint = Color.White, modifier = Modifier.size(29.dp))
                    }
                }
                LinearProgressIndicator(
                    progress = { safeProgress / 100f },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                    color = Color(0xFFE5D3FF), trackColor = Color(0x44FFFFFF)
                )
                Text(status ?: if (english) "No render has been started yet." else "এখনো কোনো রেন্ডার শুরু করা হয়নি।",
                    color = Color(0xFFE8DDF2), fontSize = 11.sp, lineHeight = 17.sp)
                Text("WORK STATE  ·  $workState", color = Color(0xFFC9B8D9), fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(
                    Triple(Icons.Rounded.Cloud, if (english) "Cloud" else "ক্লাউড", if (rendering) "Active" else if (success) "Done" else "Ready"),
                    Triple(Icons.Rounded.Security, if (english) "Background" else "ব্যাকগ্রাউন্ড", if (english) "WorkManager" else "চালু"),
                    Triple(Icons.Rounded.VideoFile, if (english) "Output" else "আউটপুট", "MP4")
                ).forEach { info ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(17.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = .28f), RoundedCornerShape(17.dp))
                            .padding(11.dp), verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(info.first, null, tint = Color(0xFFB99AFF), modifier = Modifier.size(18.dp))
                        Text(info.second, fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(info.third, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        }
        item {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(19.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = .28f), RoundedCornerShape(19.dp))
                    .padding(15.dp), verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.NotificationsActive, null, tint = Color(0xFFB99AFF), modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (english) "Background rendering" else "ব্যাকগ্রাউন্ড রেন্ডার", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Text(if (english) "You can leave Next Cut or lock your screen. WorkManager keeps the task running and the status is restored when you return."
                    else "তুমি অ্যাপ থেকে বের হতে পারো বা স্ক্রিন লক করতে পারো। WorkManager কাজ চালিয়ে রাখে এবং ফিরে এলে স্ট্যাটাস আবার দেখা যায়।",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp, lineHeight = 16.sp)
            }
        }
        if (previewUrl != null && player != null) item {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = .3f), RoundedCornerShape(24.dp))
                    .padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (english) "YOUR VIDEO" else "তোমার ভিডিও", color = Color(0xFFB99AFF), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                        Text(if (english) "Preview without downloading" else "ডাউনলোড ছাড়াই প্রিভিউ", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                    Icon(Icons.Rounded.PlayCircle, null, tint = Color(0xFFB99AFF), modifier = Modifier.size(27.dp))
                }
                AndroidView(
                    factory = { viewContext -> PlayerView(viewContext).apply {
                        this.player = player
                        useController = true
                        controllerAutoShow = true
                    } },
                    update = { it.player = player },
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp))
                )
                Button(
                    onClick = { onSaveRenderedFile(previewUrl) },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(15.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF9B79D1), contentColor = Color.White)
                ) {
                    Icon(Icons.Rounded.Download, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (english) "Download MP4" else "MP4 ডাউনলোড করো", fontWeight = FontWeight.Bold)
                }
                Text(if (english) "Video streams from GitHub. It is saved to Movies/Next Cut only after you tap Download MP4."
                    else "ভিডিও GitHub থেকে স্ট্রিম হবে। Download MP4 চাপলেই শুধু Movies/Next Cut ফোল্ডারে সেভ হবে।",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp, lineHeight = 15.sp)
            }
        }
    }
}


private fun saveRenderedVideoToGallery(context: Context, sourcePath: String): Boolean {
    val source = File(sourcePath)
    if (!source.exists() || source.length() <= 0L) return false
    val values = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, "NextCut-${System.currentTimeMillis()}.mp4")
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
private fun GeminiPromptPage(english: Boolean, onCopy: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Text(if (english) "Gemini Master Prompt" else "Gemini মাস্টার প্রম্পট", fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 26.dp))
        Text(if (english) "Complete documentary ZIP builder instructions." else "ডকুমেন্টারি ZIP তৈরির সম্পূর্ণ নির্দেশনা।", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp, bottom = 14.dp))
        Button(onClick = onCopy, modifier = Modifier.fillMaxWidth().height(49.dp), shape = RoundedCornerShape(15.dp), colors = ButtonDefaults.buttonColors(containerColor = Violet)) {
            Icon(Icons.Rounded.ContentCopy, null)
            Spacer(Modifier.width(8.dp))
            Text(if (english) "Copy complete master prompt" else "সম্পূর্ণ মাস্টার প্রম্পট কপি করো", fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(14.dp))
        Surface(modifier = Modifier.weight(1f).fillMaxWidth(), shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))) {
            LazyColumn(Modifier.padding(15.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
                item { Text(GeminiMasterPrompt.text, fontSize = 10.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurface) }
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun SettingsPage(
    english: Boolean, dark: Boolean, checkingUpdate: Boolean, updateMessage: String?,
    onCheckUpdates: () -> Unit, onLanguage: (Boolean) -> Unit, onTheme: (Boolean) -> Unit,
    githubConnected: Boolean, githubBusy: Boolean, githubCode: String?, githubMessage: String?,
    onConnectGitHub: () -> Unit, onDisconnectGitHub: () -> Unit, onCopyCode: (String) -> Unit
) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), contentPadding = PaddingValues(top = 28.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Text(if (english) "Settings" else "সেটিংস", fontSize = 29.sp, fontWeight = FontWeight.Bold)
            Text(if (english) "Make Next Cut feel like yours." else "Next Cut সাজিয়ে নাও নিজের মতো।", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        }
        item {
            GlassPanel(Modifier.fillMaxWidth()) {
                Text(if (english) "PREFERENCES" else "পছন্দসমূহ", color = ElectricBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp)
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Language, null, tint = Violet)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (english) "Language" else "ভাষা", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(if (english) "বাংলা / English" else "বাংলা অথবা English", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                    }
                    Switch(checked = english, onCheckedChange = onLanguage)
                }
                HorizontalDivider(color = Color(0x22FFFFFF), modifier = Modifier.padding(vertical = 8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.DarkMode, null, tint = ElectricBlue)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (english) "Dark appearance" else "ডার্ক থিম", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(if (english) "Deep dark glass interface" else "ডার্ক লিকুইড গ্লাস ইন্টারফেস", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                    }
                    Switch(checked = dark, onCheckedChange = onTheme)
                }
            }
        }
        item {
            if (!githubConnected) {
            GlassPanel(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(Color(0xFF172B20)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Code, null, tint = Color(0xFF8BE6A6), modifier = Modifier.size(25.dp))
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text("GITHUB CONNECTION", color = ElectricBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                        Text(if (githubConnected) (if (english) "Connected" else "সংযুক্ত") else (if (english) "Not connected" else "এখনো সংযুক্ত নয়"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(if (english) "Secure Device Flow · Token encrypted on this device" else "নিরাপদ Device Flow · টোকেন এই ফোনে এনক্রিপ্ট করে রাখা হয়", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp, lineHeight = 14.sp)
                    }
                    Icon(if (githubConnected) Icons.Rounded.CheckCircle else Icons.Rounded.Link, null, tint = if (githubConnected) Mint else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!githubConnected) {
                    Spacer(Modifier.height(13.dp))
                    Button(onClick = onConnectGitHub, enabled = !githubBusy, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(15.dp)) {
                        if (githubBusy) CircularProgressIndicator(Modifier.size(17.dp), color = Color.White, strokeWidth = 2.dp)
                        else Icon(Icons.Rounded.Link, null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (githubBusy) (if (english) "Waiting for GitHub…" else "GitHub-এর অপেক্ষায়…") else (if (english) "Connect GitHub" else "GitHub সংযুক্ত করো"))
                    }
                    if (githubCode != null) {
                        Spacer(Modifier.height(10.dp))
                        Text(if (english) "Your one-time code" else "তোমার একবার ব্যবহারযোগ্য কোড", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(Color(0x18A879E8)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(githubCode, modifier = Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 3.sp)
                            TextButton(onClick = { onCopyCode(githubCode) }) { Text(if (english) "COPY" else "কপি") }
                        }
                    }
                } else {
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = onDisconnectGitHub, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                        Icon(Icons.Rounded.LinkOff, null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (english) "Disconnect GitHub" else "GitHub বিচ্ছিন্ন করো")
                    }
                }
                AnimatedVisibility(githubMessage != null) {
                    Text(githubMessage.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 9.dp))
                }
            }
            }
        }
        item {
            GlassPanel(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(listOf(ElectricBlue, Violet))), contentAlignment = Alignment.Center) {
                        Text("N", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Black)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("NEXT CUT", fontWeight = FontWeight.ExtraBold, letterSpacing = 1.8.sp)
                        Text("Version 1.0.1 · Android", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                    }
                }
                Spacer(Modifier.height(13.dp))
                Text(if (english) "Designed for creators. Built to keep your workflow simple." else "ক্রিয়েটরদের জন্য তৈরি, কাজের অভিজ্ঞতা সহজ রাখার জন্য ডিজাইন করা।", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, lineHeight = 16.sp)
                Spacer(Modifier.height(14.dp))
                OutlinedButton(
                    onClick = onCheckUpdates, enabled = !checkingUpdate,
                    modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(15.dp)
                ) {
                    if (checkingUpdate) CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.SystemUpdate, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (checkingUpdate) (if (english) "Checking…" else "চেক করা হচ্ছে…") else (if (english) "Check for updates" else "আপডেট চেক করো"))
                }
                AnimatedVisibility(updateMessage != null) {
                    Text(updateMessage.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp, modifier = Modifier.padding(top = 7.dp))
                }
            }
        }
    }
}