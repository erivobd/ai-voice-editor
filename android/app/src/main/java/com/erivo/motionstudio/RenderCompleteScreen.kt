package com.erivo.motionstudio

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.expandVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

private val SuccessMint = Color(0xFF55E0B5)
private val SuccessBlue = Color(0xFF5D8CFF)
private val SuccessViolet = Color(0xFF9B79FF)
private val RenderNight = Color(0xFF080B13)

/** Show only after the render job reports success. Supply previewUri when the rendered MP4 is available locally. */
@Composable
fun RenderCompleteScreen(
    fileName: String,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
    previewUri: Uri? = null
) {
    var reveal by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(100)
        reveal = true
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    val player = remember(previewUri, context) {
        previewUri?.let {
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(it))
                prepare()
                playWhenReady = false
            }
        }
    }
    DisposableEffect(player) {
        onDispose { player?.release() }
    }

    Box(modifier.fillMaxSize().background(RenderNight)) {
        RenderAmbientGlow()
        if (reveal) CelebrationConfetti(Modifier.fillMaxSize())
        Column(
            Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(15.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("NEXT CUT", color = Color.White, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.4.sp, fontSize = 15.sp)
                Spacer(Modifier.weight(1f))
                Surface(color = Color(0x2255E0B5), shape = CircleShape, border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x6655E0B5))) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Verified, null, tint = SuccessMint, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("COMPLETED", color = SuccessMint, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                    }
                }
            }

            AnimatedVisibility(visible = reveal, enter = fadeIn(tween(350)) + expandVertically(tween(400))) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val pop by animateFloatAsState(if (reveal) 1f else .4f, tween(650, easing = FastOutSlowInEasing), label = "successPop")
                    Box(
                        Modifier.size(82.dp).scale(pop).clip(CircleShape)
                            .background(Brush.linearGradient(listOf(Color(0xFF174F49), Color(0xFF123A42))))
                            .border(1.dp, Color(0x7755E0B5), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Check, null, tint = SuccessMint, modifier = Modifier.size(48.dp))
                    }
                    Text("Render Complete!", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                    Text("Your video is ready to watch", color = Color(0xFF9AA7C0), fontSize = 12.sp)
                }
            }

            AnimatedVisibility(visible = reveal, enter = fadeIn(tween(500, delayMillis = 180)) + expandVertically(tween(420, delayMillis = 180))) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(27.dp))
                        .background(Brush.linearGradient(listOf(Color(0xE81B263B), Color(0xE8111928))))
                        .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(27.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(13.dp)
                ) {
                    Box(
                        Modifier.fillMaxWidth().height(174.dp).clip(RoundedCornerShape(19.dp))
                            .background(Brush.linearGradient(listOf(Color(0xFF182D5A), Color(0xFF3C2A68), Color(0xFF101B30)))),
                        contentAlignment = Alignment.Center
                    ) {
                        if (player != null) {
                            AndroidView(
                                factory = { context -> PlayerView(context).apply { this.player = player; useController = true } },
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.size(52.dp).clip(CircleShape).background(Color(0x33FFFFFF)).border(1.dp, Color(0x66FFFFFF), CircleShape), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(32.dp))
                                }
                                Spacer(Modifier.height(9.dp))
                                Text("VIDEO PREVIEW", color = Color(0xCCFFFFFF), fontSize = 9.sp, letterSpacing = 1.8.sp, fontWeight = FontWeight.Bold)
                                Text("Preview will appear when the MP4 is attached", color = Color(0x99FFFFFF), fontSize = 9.sp)
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(45.dp).clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(listOf(SuccessBlue, SuccessViolet))), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Movie, null, tint = Color.White, modifier = Modifier.size(24.dp))
                        }
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text(fileName, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1)
                            Text("MP4  ·  H.264", color = Color(0xFF9AA7C0), fontSize = 10.sp)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("READY", color = SuccessMint, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Text("100%", color = Color(0xFF9AA7C0), fontSize = 9.sp)
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        RenderMetaCard("FORMAT", "MP4", Modifier.weight(1f))
                        RenderMetaCard("CODEC", "H.264", Modifier.weight(1f))
                        RenderMetaCard("STATUS", "Ready", Modifier.weight(1f), SuccessMint)
                    }

                    Button(
                        onClick = onDownload,
                        modifier = Modifier.fillMaxWidth().height(54.dp),
                        shape = RoundedCornerShape(17.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = SuccessBlue)
                    ) {
                        Icon(Icons.Rounded.Download, null)
                        Spacer(Modifier.width(9.dp))
                        Text("Download Video", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Text("MADE WITH NEXT CUT", color = Color(0x557F8DA8), fontSize = 9.sp, letterSpacing = 2.sp)
        }
    }
}

@Composable
private fun RenderMetaCard(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color = Color.White) {
    Column(
        modifier.clip(RoundedCornerShape(13.dp)).background(Color(0x1FFFFFFF))
            .border(1.dp, Color(0x20FFFFFF), RoundedCornerShape(13.dp)).padding(horizontal = 10.dp, vertical = 9.dp)
    ) {
        Text(label, color = Color(0xFF8795AE), fontSize = 8.sp, letterSpacing = .8.sp)
        Spacer(Modifier.height(4.dp))
        Text(value, color = valueColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun RenderAmbientGlow() {
    Canvas(Modifier.fillMaxSize()) {
        drawCircle(Brush.radialGradient(listOf(Color(0x443B68D8), Color.Transparent), Offset(size.width * .86f, size.height * .12f), size.width * .72f), size.width * .72f, Offset(size.width * .86f, size.height * .12f))
        drawCircle(Brush.radialGradient(listOf(Color(0x33965BEA), Color.Transparent), Offset(size.width * .1f, size.height * .68f), size.width * .65f), size.width * .65f, Offset(size.width * .1f, size.height * .68f))
    }
}

@Composable
private fun CelebrationConfetti(modifier: Modifier = Modifier) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(2800, easing = FastOutSlowInEasing)) }
    val colors = listOf(SuccessBlue, SuccessViolet, SuccessMint, Color(0xFFFFC857), Color(0xFFFF78A8))
    Canvas(modifier) {
        for (i in 0 until 42) {
            val seed = i * 137.5 * PI / 180.0
            val startX = (.5 + .46 * sin(seed)).toFloat() * size.width
            val phase = (i % 9) / 9f
            val fall = (progress.value + phase).coerceAtMost(1f)
            val x = (startX + sin(progress.value * 6.28f + i) * 24f).coerceIn(0f, size.width)
            val y = fall * size.height
            val alpha = (1f - progress.value).coerceIn(0f, 1f)
            rotate(i * 31f + progress.value * 220f, pivot = Offset(x, y)) {
                drawRoundRect(colors[i % colors.size].copy(alpha = alpha), Offset(x, y), Size(7f, 13f))
            }
        }
    }
}
