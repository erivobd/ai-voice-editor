package com.erivo.motionstudio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun EmailAuthScreen(
    configured: Boolean,
    userEmail: String?,
    busy: Boolean,
    onRetryConfig: () -> Unit,
    onGoogleSignIn: () -> Unit,
    onSignOut: () -> Unit
) {
    Box(
        Modifier.fillMaxSize().background(NextCutPalette.Background),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp)
                .background(NextCutPalette.Surface, RoundedCornerShape(28.dp)).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Box(
                Modifier.size(62.dp).background(NextCutPalette.Lime, RoundedCornerShape(20.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text("N", color = NextCutPalette.Background, fontSize = 34.sp, fontWeight = FontWeight.Black)
            }
            Text("NEXT CUT", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
            if (!configured) {
                Text("Firebase setup required", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Google sign-in could not be initialized. Check the Firebase configuration and internet connection, then try again.",
                    color = NextCutPalette.TextSecondary, fontSize = 12.sp, lineHeight = 18.sp
                )
                Button(
                    onClick = onRetryConfig, enabled = !busy,
                    modifier = Modifier.fillMaxWidth().height(50.dp), shape = CircleShape
                ) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Text("Try again")
                }
            } else if (!userEmail.isNullOrBlank()) {
                Icon(Icons.Rounded.VerifiedUser, null, tint = NextCutPalette.Lime, modifier = Modifier.size(42.dp))
                Text("Signed in successfully", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(userEmail, color = NextCutPalette.Lime, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                OutlinedButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth(), shape = CircleShape) {
                    Text("Use another Google account")
                }
            } else {
                Text("Welcome to Next Cut", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Continue securely with your Google Account. No password or email verification is needed.",
                    color = NextCutPalette.TextSecondary, fontSize = 12.sp, lineHeight = 18.sp
                )
                Button(
                    onClick = onGoogleSignIn, enabled = !busy,
                    modifier = Modifier.fillMaxWidth().height(52.dp), shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White, contentColor = Color(0xFF202124)
                    )
                ) {
                    if (busy) CircularProgressIndicator(Modifier.size(19.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.AccountCircle, null, modifier = Modifier.size(21.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(if (busy) "Connecting…" else "Continue with Google", fontWeight = FontWeight.Bold)
                }
            }
            Text("Secure Google authentication", color = NextCutPalette.TextMuted, fontSize = 10.sp)
        }
    }
}
