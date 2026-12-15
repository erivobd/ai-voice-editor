package com.erivo.motionstudio

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.Brush
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.*
import androidx.compose.ui.draw.scale
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

private val Context.settingsStore by preferencesDataStore(name = "next_cut_settings")
private val KEY_DARK = booleanPreferencesKey("dark_theme")
private val KEY_ENGLISH = booleanPreferencesKey("english_language")
private val Blue = Color(0xFF245BDB)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { NextCutApp(applicationContext) }
    }
}

@Composable
private fun NextCutApp(context: Context) {
    val scope = rememberCoroutineScope()
    val prefs by context.settingsStore.data.collectAsState(initial = null)
    var page by remember { mutableIntStateOf(0) }
    var zipUri by remember { mutableStateOf<Uri?>(null) }
    var zipName by remember { mutableStateOf<String?>(null) }
    var validation by remember { mutableStateOf<String?>(null) }
    var validating by remember { mutableStateOf(false) }
    val dark = prefs?.get(KEY_DARK) ?: true
    val english = prefs?.get(KEY_ENGLISH) ?: false

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            zipUri = uri
            zipName = uri.lastPathSegment?.substringAfterLast('/') ?: "Project.zip"
            validation = null
        }
    }
    val colors = if (dark) darkColorScheme(primary = Color(0xFFAAC2FF), background = Color(0xFF101318), surface = Color(0xFF191E26)) else lightColorScheme(primary = Blue, background = Color(0xFFF5F7FC), surface = Color.White)

    MaterialTheme(colorScheme = colors) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            bottomBar = {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp).height(76.dp).clip(CircleShape),
                    windowInsets = WindowInsets.navigationBars
                ) {
                    val items = listOf(
                        Triple(Icons.Rounded.Home, if (english) "Home" else "হোম", 0),
                        Triple(Icons.Rounded.VideoLibrary, if (english) "Projects" else "প্রজেক্ট", 1),
                        Triple(Icons.Rounded.Settings, if (english) "Settings" else "সেটিংস", 2)
                    )
                    items.forEach { (icon, label, index) ->
                        NavigationBarItem(
                            selected = page == index,
                            onClick = { page = index },
                            icon = {
                                val selectedScale by animateFloatAsState(if (page == index) 1.12f else 1f, tween(220), label = "navScale")
                                Icon(icon, contentDescription = label, modifier = Modifier.scale(selectedScale))
                            },
                            label = { Text(label, fontSize = 11.sp, maxLines = 1) },
                            alwaysShowLabel = true,
                            colors = NavigationBarItemDefaults.colors(
                                indicatorColor = if (dark) Color(0xFF263B68) else Color(0xFFE4ECFF),
                                selectedIconColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }
                }
            }
        ) { padding ->
            AnimatedContent(
                targetState = page,
                modifier = Modifier.fillMaxSize().padding(padding),
                transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(180)) },
                label = "pageTransition"
            ) { targetPage ->
            when (targetPage) {
                0 -> HomePage(
                    english, zipName, validation, validating,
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
                1 -> ProjectsPage(english, zipName, validation)
                else -> SettingsPage(
                    english, dark,
                    onLanguage = { value -> scope.launch { context.settingsStore.edit { it[KEY_ENGLISH] = value } } },
                    onTheme = { value -> scope.launch { context.settingsStore.edit { it[KEY_DARK] = value } } }
                )
            }
            }
        }
    }
}

private fun validateZip(context: Context, uri: Uri): String {
    val temp = File(context.cacheDir, "nextcut-check-${System.currentTimeMillis()}.zip")
    return try {
        context.contentResolver.openInputStream(uri)?.use { input -> temp.outputStream().use { output -> input.copyTo(output) } }
            ?: return "ফাইলটি পড়া যায়নি।"
        if (temp.length() == 0L) return "ZIP ফাইলটি খালি।"
        if (temp.length() > 500L * 1024 * 1024) return "ZIP 500 MB-এর বেশি। ছোট ZIP ব্যবহার করো।"
        ZipFile(temp).use { zip ->
            val entries = zip.entries()
            var count = 0
            var total = 0L
            var hasPackage = false
            var hasSource = false
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                count++
                if (count > 15000) return "ZIP-এ অতিরিক্ত ফাইল রয়েছে (১৫,০০০-এর বেশি)।"
                val path = entry.name.replace('\\', '/')
                if (path.startsWith("/") || path.split("/").any { it == ".." }) return "নিরাপত্তার কারণে ZIP বাতিল: অবৈধ ফাইল Path পাওয়া গেছে।"
                if (!entry.isDirectory) {
                    total += entry.size.coerceAtLeast(0)
                    if (total > 2L * 1024 * 1024 * 1024) return "ZIP Extract করলে 2 GB-এর বেশি হবে।"
                    if (path.endsWith("package.json")) {
                        val text = zip.getInputStream(entry).bufferedReader().use { it.readText().take(300_000) }
                        if (text.contains("remotion")) hasPackage = true
                    }
                    if (path.contains("src/") || path.endsWith("Root.tsx") || path.endsWith("Root.jsx")) hasSource = true
                }
            }
            when {
                count == 0 -> "ZIP-এর মধ্যে কোনো ফাইল নেই।"
                !hasPackage -> "ZIP খোলা গেছে, কিন্তু Remotion dependency-সহ package.json পাওয়া যায়নি।"
                !hasSource -> "Remotion Source/Composition ফাইল পাওয়া যায়নি।"
                else -> "ZIP পরীক্ষা সফল: ${count}টি Entry পাওয়া গেছে। Remotion Project-এর প্রাথমিক কাঠামো ঠিক আছে।"
            }
        }
    } catch (_: Exception) {
        "ZIP ফাইলটি পড়া যাচ্ছে না বা ফাইলটি ক্ষতিগ্রস্ত।"
    } finally {
        temp.delete()
    }
}

@Composable
private fun HomePage(
    english: Boolean, zipName: String?, validation: String?, validating: Boolean,
    onPick: () -> Unit, onValidate: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
        contentPadding = PaddingValues(top = 28.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = RoundedCornerShape(16.dp), color = Blue, modifier = Modifier.size(48.dp)) {
                    Box(contentAlignment = Alignment.Center) { Text("N", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Black) }
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("NEXT CUT", fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
                    Text(if (english) "VIDEO RENDER STUDIO" else "ভিডিও রেন্ডার স্টুডিও", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.weight(1f))
                Icon(Icons.Rounded.CloudDone, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (english) "Your story.\nReady for the next cut." else "তোমার গল্প,\nএবার হবে Next Cut।", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, lineHeight = 38.sp)
                Text(if (english) "Choose a Remotion project ZIP. Validate it before sending it to the render service." else "Remotion Project ZIP নির্বাচন করো। Render-এর আগে ফাইলগুলো যাচাই করো।", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            Card(modifier = Modifier.animateContentSize(tween(280)), shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.FolderZip, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp), contentDescription = null)
                        Spacer(Modifier.width(10.dp))
                        Text(if (english) "Project ZIP" else "প্রজেক্ট ZIP", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                    MotionOutlinedButton(onClick = onPick, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.UploadFile, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (english) "Choose ZIP file" else "ZIP ফাইল নির্বাচন")
                    }
                    androidx.compose.animation.AnimatedVisibility(visible = zipName != null, enter = fadeIn(tween(220)) + androidx.compose.animation.expandVertically(tween(240)), exit = fadeOut(tween(140))) {
            if (zipName != null) {
                        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(16.dp)) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Text(zipName, modifier = Modifier.weight(1f), maxLines = 1)
                            }
                        }
                        MotionOutlinedButton(onClick = onValidate, enabled = !validating, modifier = Modifier.fillMaxWidth()) {
                            if (validating) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.FactCheck, null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (english) "Validate ZIP" else "ZIP যাচাই করো")
                        }
                    }
                    if (validation != null) {
                        Text(validation, color = if (validation.startsWith("ZIP পরীক্ষা সফল")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    }
                    Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth().height(52.dp), shape = CircleShape) {
                        Icon(Icons.Rounded.RocketLaunch, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (english) "Upload & Render · service setup pending" else "আপলোড ও রেন্ডার · সার্ভিস সংযোগ বাকি")
                    }
                    Text(if (english) "The secure upload gateway and background transfer are the next integration step." else "নিরাপদ Upload Gateway যুক্ত হলে Background Upload ও Render চালু হবে।", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            Card(shape = RoundedCornerShape(24.dp)) {
                Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.VideoFile, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp), contentDescription = null)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(if (english) "MP4 Preview" else "MP4 প্রিভিউ", fontWeight = FontWeight.Bold)
                        Text(if (english) "Preview the rendered video before saving it." else "MP4 তৈরি হলে ডাউনলোডের আগে ভিডিও দেখে নিতে পারবে।", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun MotionOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.975f else 1f, tween(130), label = "buttonPress")
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.scale(scale).heightIn(min = 52.dp),
        shape = CircleShape,
        interactionSource = interaction,
        content = content
    )
}

@Composable
private fun ProjectsPage(english: Boolean, zipName: String?, validation: String?) {
    Column(Modifier.fillMaxSize().padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (english) "Projects" else "প্রজেক্ট", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(if (english) "Render history will appear here after the gateway is connected." else "Render Gateway যুক্ত হলে এখানে ভিডিওর History দেখা যাবে।", color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (zipName != null) ListItem(headlineContent = { Text(zipName) }, supportingContent = { Text(validation ?: if (english) "Selected locally" else "ফোনে নির্বাচন করা হয়েছে") }, leadingContent = { Icon(Icons.Rounded.FolderZip, null) })
    }
}

@Composable
private fun SettingsPage(english: Boolean, dark: Boolean, onLanguage: (Boolean) -> Unit, onTheme: (Boolean) -> Unit) {
    Column(Modifier.fillMaxSize().padding(22.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text(if (english) "Settings" else "সেটিংস", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Card(shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(if (english) "Language" else "ভাষা", fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("বাংলা", modifier = Modifier.weight(1f))
                    Switch(checked = english, onCheckedChange = onLanguage)
                    Text("English")
                }
            }
        }
        Card(shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(if (english) "Appearance" else "থিম", fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (english) "Dark mode" else "ডার্ক মোড", modifier = Modifier.weight(1f))
                    Switch(checked = dark, onCheckedChange = onTheme)
                }
            }
        }
        ListItem(headlineContent = { Text("Next Cut") }, supportingContent = { Text("Version 1.0.0 · Android") }, leadingContent = { Icon(Icons.Rounded.Info, null) })
    }
}
