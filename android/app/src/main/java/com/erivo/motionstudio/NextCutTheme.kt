package com.erivo.motionstudio

import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/** Central visual tokens for the Next Cut Rewire-inspired dark interface. */
object NextCutPalette {
    val Background = Color(0xFF121212)
    val Surface = Color(0xFF232323)
    val SurfaceElevated = Color(0xFF2A2A2A)
    val Circle = Color(0xFF262626)
    val NavSurface = Color(0xFF1E1E1E)
    val Border = Color(0xFF2E2E2E)
    val Lime = Color(0xFFC6FF00)
    val TextPrimary = Color(0xFFF5F5F5)
    val TextSecondary = Color(0xFF9E9E9E)
    val TextMuted = Color(0xFF777777)
}

object NextCutShapes {
    val Card = RoundedCornerShape(28.dp)
    val Button = RoundedCornerShape(50)
    val Navigation = RoundedCornerShape(32.dp)
}
