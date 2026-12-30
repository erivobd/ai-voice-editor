package com.erivo.motionstudio

import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/** Central visual tokens for the Next Cut Rewire-inspired dark interface. */
object NextCutPalette {
    val Background = Color(0xFF0B0D0C)
    val Surface = Color(0xFF151816)
    val SurfaceElevated = Color(0xFF1D211D)
    val Circle = Color(0xFF171C16)
    val NavSurface = Color(0xFF121612)
    val Border = Color(0xFF293026)
    val Lime = Color(0xFFC8FF00)
    val TextPrimary = Color(0xFFF5F7F2)
    val TextSecondary = Color(0xFFA1A89A)
    val TextMuted = Color(0xFF6F776A)
}

object NextCutShapes {
    val Card = RoundedCornerShape(28.dp)
    val Button = RoundedCornerShape(50)
    val Navigation = RoundedCornerShape(32.dp)
}
