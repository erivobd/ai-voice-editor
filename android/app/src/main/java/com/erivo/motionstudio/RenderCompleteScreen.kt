package com.erivo.motionstudio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.expandVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

private val SuccessMint = Color(0xFF42D6A4)
private val SuccessBlue = Color(0xFF477BFF)
private val SuccessViolet = Color(0xFF8A63F7)

/** Show this only after the GitHub render job reports success. */
@Composable
fun RenderCompleteScreen(fileName: String, onDownload: () -> Unit, modifier: Modifier = Modifier) {
    var reveal by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(120)
        reveal = true
    }
    Box(modifier.fillMaxSize()) {
        if (reveal) CelebrationConfetti(Modifier.fillMaxSize())
        Column(
            Modifier.fillMaxSize().padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Spacer(Modifier.weight(1f))
            AnimatedVisibility(visible = reveal, enter = fadeIn(tween(350)) + expandVertically(tween(420))) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(shape = CircleShape, color = Color(0xFF153E3B), modifier = Modifier.size(112.dp)) {
                        val pop by animateFloatAsState(if (reveal) 1f else 0.45f, tween(520, easing = FastOutSlowInEasing), label = "successPop")
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Check, null, tint = SuccessMint, modifier = Modifier.size(64.dp).scale(pop))
                        }
                    }
                    Text("COMPLETED", color = SuccessMint, letterSpacing = 2.sp, style = MaterialTheme.typography.labelLarge)
                    Text("Render Complete!", style = MaterialTheme.typography.headlineMedium)
                    Text("Your video is ready to watch", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.weight(1f))
            AnimatedVisibility(visible = reveal, enter = fadeIn(tween(500, delayMillis = 250)) + expandVertically(tween(420, delayMillis = 250))) {
                Card(shape = RoundedCornerShape(26.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(52.dp).background(Brush.linearGradient(listOf(SuccessBlue, SuccessViolet)), RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Movie, null, tint = Color.White, modifier = Modifier.size(28.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(fileName, maxLines = 1, style = MaterialTheme.typography.titleMedium)
                                Text("MP4 · H.264", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                            }
                            Text("READY", color = SuccessMint, style = MaterialTheme.typography.labelMedium)
                        }
                        Button(onClick = onDownload, modifier = Modifier.fillMaxWidth().height(54.dp), shape = CircleShape) {
                            Icon(Icons.Rounded.Download, null)
                            Spacer(Modifier.width(8.dp))
                            Text("Download Video")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CelebrationConfetti(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "celebration")
    val progress by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1900, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "confettiFall"
    )
    val colors = listOf(SuccessBlue, SuccessViolet, SuccessMint, Color(0xFFFFC857), Color(0xFFFF78A8))
    Canvas(modifier) {
        for (i in 0 until 36) {
            val seed = i * 137.5 * PI / 180.0
            val startX = (0.5 + 0.46 * sin(seed)).toFloat() * size.width
            val phase = (i % 9) / 9f
            val fall = (progress + phase) % 1f
            val x = (startX + sin(progress * 6.28f + i) * 24f).coerceIn(0f, size.width)
            val y = fall * size.height
            rotate(i * 31f, pivot = Offset(x, y)) {
                drawRoundRect(colors[i % colors.size].copy(alpha = 0.9f - fall * 0.45f), Offset(x, y), Size(7f, 13f))
            }
        }
    }
}
