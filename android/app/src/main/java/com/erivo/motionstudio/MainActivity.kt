package com.erivo.motionstudio

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Blue = Color(0xFF245BDB)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ErivoApp() }
    }
}

@Composable
private fun ErivoApp() {
    var dark by remember { mutableStateOf(false) }
    var english by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf(0) }
    var zipUri by remember { mutableStateOf<Uri?>(null) }
    var zipName by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            zipUri = uri
            zipName = uri.lastPathSegment?.substringAfterLast('/') ?: "Project.zip"
        }
    }
    val colors = if (dark) darkColorScheme(primary = Color(0xFF9DB8FF), background = Color(0xFF101318), surface = Color(0xFF191E26)) else lightColorScheme(primary = Blue, background = Color(0xFFF5F7FC), surface = Color.White)
    MaterialTheme(colorScheme = colors) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp).height(76.dp),
                    windowInsets = WindowInsets(0)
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
                            icon = { Icon(icon, contentDescription = label) },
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
            when (page) {
                0 -> HomePage(english, zipName, onPick = { picker.launch(arrayOf("application/zip", "application/x-zip-compressed")) })
                1 -> ProjectsPage(english, zipName)
                else -> SettingsPage(english, dark, onLanguage = { english = it }, onTheme = { dark = it })
            }
        }
    }
}

@Composable
private fun HomePage(english: Boolean, zipName: String?, onPick: () -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
        contentPadding = PaddingValues(top = 28.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = RoundedCornerShape(16.dp), color = Blue, modifier = Modifier.size(48.dp)) {
                    Box(contentAlignment = Alignment.Center) { Text("E", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Black) }
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("ERIVO", fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
                    Text("MOTION STUDIO", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.weight(1f))
                Icon(Icons.Rounded.CloudDone, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (english) "Your story.\nReady to render." else "তোমার গল্প,\nএবার ভিডিও হবে।", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, lineHeight = 38.sp)
                Text(if (english) "Upload a Remotion project ZIP and render MP4 with GitHub Actions." else "Remotion Project ZIP আপলোড করো, GitHub Actions ভিডিও তৈরি করবে।", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            Card(shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.FolderZip, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp), contentDescription = null)
                        Spacer(Modifier.width(10.dp))
                        Text(if (english) "Project ZIP" else "প্রজেক্ট ZIP", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                    Text(if (english) "Select the ZIP created by Gemini. The app will validate the package before upload." else "Gemini-এর তৈরি ZIP নির্বাচন করো। আপলোডের আগে প্যাকেজ যাচাই করা হবে।", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = onPick, modifier = Modifier.fillMaxWidth(), shape = CircleShape) {
                        Icon(Icons.Rounded.UploadFile, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (english) "Choose ZIP file" else "ZIP ফাইল নির্বাচন")
                    }
                    if (zipName != null) {
                        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(16.dp)) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Text(zipName!!, modifier = Modifier.weight(1f), maxLines = 1)
                            }
                        }
                    }
                    Button(onClick = { }, enabled = false, modifier = Modifier.fillMaxWidth().height(52.dp), shape = CircleShape) {
                        Icon(Icons.Rounded.RocketLaunch, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (english) "Upload & Render (setup pending)" else "আপলোড ও রেন্ডার (সেটআপ বাকি)")
                    }
                    Text(if (english) "Background upload and resumable transfer will be enabled with the secure render service." else "নিরাপদ Render Service যুক্ত হলে Background Upload ও Resume চালু হবে।", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
private fun ProjectsPage(english: Boolean, zipName: String?) {
    Column(Modifier.fillMaxSize().padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (english) "Projects" else "প্রজেক্ট", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(if (english) "Your recent renders will appear here." else "তোমার সাম্প্রতিক Render এখানে দেখা যাবে।", color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (zipName != null) ListItem(headlineContent = { Text(zipName) }, supportingContent = { Text(if (english) "Selected ZIP · not uploaded" else "নির্বাচিত ZIP · এখনো আপলোড হয়নি") }, leadingContent = { Icon(Icons.Rounded.FolderZip, null) })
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
        ListItem(headlineContent = { Text("ERIVO Motion Studio") }, supportingContent = { Text("Version 1.0.0 · Android") }, leadingContent = { Icon(Icons.Rounded.Info, null) })
    }
}
