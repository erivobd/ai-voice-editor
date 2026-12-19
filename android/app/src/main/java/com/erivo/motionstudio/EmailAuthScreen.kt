package com.erivo.motionstudio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MarkEmailRead
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private enum class EmailAuthMode { SIGN_IN, REGISTER, VERIFY, RESET }

@Composable
fun EmailAuthScreen(
    configured: Boolean,
    userEmail: String?,
    busy: Boolean,
    onRetryConfig: () -> Unit,
    onRegister: (String, String) -> Unit,
    onSignIn: (String, String) -> Unit,
    onResendVerification: () -> Unit,
    onCheckVerification: () -> Unit,
    onPasswordReset: (String) -> Unit,
    onSignOut: () -> Unit
) {
    var mode by remember(userEmail) {
        mutableStateOf(if (!userEmail.isNullOrBlank()) EmailAuthMode.VERIFY else EmailAuthMode.SIGN_IN)
    }
    var email by remember(userEmail) { mutableStateOf(userEmail.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize().background(NextCutPalette.Background), contentAlignment = Alignment.Center) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).background(NextCutPalette.Surface, RoundedCornerShape(28.dp)).padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(13.dp)
        ) {
            Box(Modifier.size(58.dp).background(NextCutPalette.Lime, RoundedCornerShape(19.dp)), contentAlignment = Alignment.Center) {
                Text("N", color = NextCutPalette.Background, fontSize = 32.sp, fontWeight = FontWeight.Black)
            }
            Text("NEXT CUT", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
            Text(
                when {
                    !configured -> "Firebase setup required"
                    mode == EmailAuthMode.VERIFY -> "Verify your email"
                    mode == EmailAuthMode.REGISTER -> "Create your account"
                    mode == EmailAuthMode.RESET -> "Reset your password"
                    else -> "Welcome back"
                },
                color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold
            )
            Text(
                when {
                    !configured -> "Firebase Authentication could not be initialized. Check the app configuration and internet connection, then try again."
                    mode == EmailAuthMode.VERIFY -> "A verification link was sent to"
                    mode == EmailAuthMode.REGISTER -> "Use your email address to create a Next Cut account."
                    mode == EmailAuthMode.RESET -> "Enter your account email. We will send a password reset link."
                    else -> "Sign in with your verified email and password."
                },
                color = NextCutPalette.TextSecondary, fontSize = 12.sp, lineHeight = 18.sp
            )
            if (!configured) {
                Button(onClick = onRetryConfig, enabled = !busy, modifier = Modifier.fillMaxWidth().height(48.dp), shape = CircleShape) {
                    Text(if (busy) "Checking…" else "Check configuration again")
                }
            } else if (mode == EmailAuthMode.VERIFY) {
                Text(userEmail.orEmpty(), color = NextCutPalette.Lime, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Icon(Icons.Rounded.MarkEmailRead, null, tint = NextCutPalette.Lime, modifier = Modifier.size(42.dp))
                Text("Open the email and tap the verification link. Then return here and check again.", color = NextCutPalette.TextSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                Button(onClick = onCheckVerification, enabled = !busy, modifier = Modifier.fillMaxWidth().height(48.dp), shape = CircleShape) {
                    Icon(Icons.Rounded.VerifiedUser, null); Spacer(Modifier.width(8.dp)); Text("I've verified my email")
                }
                OutlinedButton(onClick = onResendVerification, enabled = !busy, modifier = Modifier.fillMaxWidth().height(46.dp), shape = CircleShape) {
                    Text("Resend verification email")
                }
                TextButton(onClick = onSignOut) { Text("Use another account", color = NextCutPalette.TextSecondary) }
            } else {
                OutlinedTextField(
                    value = email, onValueChange = { email = it; message = null },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Email address") }, leadingIcon = { Icon(Icons.Rounded.Email, null) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    shape = RoundedCornerShape(15.dp)
                )
                if (mode != EmailAuthMode.RESET) {
                    OutlinedTextField(
                        value = password, onValueChange = { password = it; message = null },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Password (at least 8 characters)") }, leadingIcon = { Icon(Icons.Rounded.Lock, null) },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        shape = RoundedCornerShape(15.dp)
                    )
                }
                if (mode == EmailAuthMode.REGISTER) {
                    OutlinedTextField(
                        value = confirmPassword, onValueChange = { confirmPassword = it; message = null },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Confirm password") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        shape = RoundedCornerShape(15.dp)
                    )
                }
                if (message != null) Text(message.orEmpty(), color = Color(0xFFFF929B), fontSize = 11.sp)
                Button(
                    onClick = {
                        val cleanEmail = email.trim()
                        when (mode) {
                            EmailAuthMode.SIGN_IN -> if (cleanEmail.isBlank() || password.isBlank()) message = "Enter your email and password." else onSignIn(cleanEmail, password)
                            EmailAuthMode.REGISTER -> when {
                                cleanEmail.isBlank() -> message = "Enter your email address."
                                password.length < 8 -> message = "Password must contain at least 8 characters."
                                password != confirmPassword -> message = "Passwords do not match."
                                else -> onRegister(cleanEmail, password)
                            }
                            EmailAuthMode.RESET -> if (cleanEmail.isBlank()) message = "Enter your email address." else onPasswordReset(cleanEmail)
                            else -> Unit
                        }
                    },
                    enabled = !busy, modifier = Modifier.fillMaxWidth().height(49.dp), shape = CircleShape
                ) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Text(when (mode) {
                        EmailAuthMode.SIGN_IN -> "Sign in"
                        EmailAuthMode.REGISTER -> "Create account"
                        EmailAuthMode.RESET -> "Send reset link"
                        else -> "Continue"
                    })
                }
                TextButton(onClick = {
                    message = null
                    mode = when (mode) {
                        EmailAuthMode.SIGN_IN -> EmailAuthMode.REGISTER
                        EmailAuthMode.REGISTER, EmailAuthMode.RESET -> EmailAuthMode.SIGN_IN
                        else -> EmailAuthMode.SIGN_IN
                    }
                }) {
                    Text(if (mode == EmailAuthMode.SIGN_IN) "New here? Create account" else "Back to sign in", color = NextCutPalette.Lime)
                }
                if (mode == EmailAuthMode.SIGN_IN) {
                    TextButton(onClick = { message = null; mode = EmailAuthMode.RESET }) {
                        Text("Forgot password?", color = NextCutPalette.TextSecondary)
                    }
                }
            }
            Text("Secure email authentication", color = NextCutPalette.TextMuted, fontSize = 10.sp)
        }
    }
}
