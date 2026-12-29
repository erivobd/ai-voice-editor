package com.erivo.motionstudio

import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/** Next Cut visual language: quiet graphite surfaces with a clear blue creator accent. */
object NextCutPalette {
    val Background = Color(0xFF0B1220)
    val Surface = Color(0xFF121D2D)
    val SurfaceElevated = Color(0xFF1B2A3E)
    val Circle = Color(0xFF243650)
    val NavSurface = Color(0xFF121D2D)
    val Border = Color(0xFF30445E)
    val Blue = Color(0xFF70B8FF)
    val Gold = Blue
    val Red = Color(0xFFFF7185)
    val Lime = Blue
    val Cyan = Color(0xFF65E5E0)
    val Green = Color(0xFF77D6B1)
    val TextPrimary = Color(0xFFF2F6FC)
    val TextSecondary = Color(0xFFAFBED1)
    val TextMuted = Color(0xFF8495AB)
}

object NextCutShapes {
    val Card = RoundedCornerShape(24.dp)
    val Button = RoundedCornerShape(16.dp)
    val Navigation = RoundedCornerShape(27.dp)
}
