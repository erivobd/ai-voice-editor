package com.erivo.motionstudio

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * Email/password identity for Next Cut.
 *
 * Firebase project values are injected at build time. No GitHub credential is
 * used as an end-user identity. Render authorization remains a separate,
 * server-side concern and must never trust a client-supplied user ID.
 */
object NextCutEmailAuth {
    @Volatile private var initialized = false

    @Synchronized
    fun initialize(context: Context): Boolean {
        if (initialized) return true
        val apiKey = "AIzaSyCRW1e_6Tpv61koosb97n9-nMCqRMSPlI".trim()
        val appId = "1:153898117826:android:c004323c316b6b09a6a95b"
        val projectId = "next-cut-b1d21"
        if (apiKey.isBlank() || appId.isBlank() || projectId.isBlank()) return false

        val options = FirebaseOptions.Builder()
            .setApiKey(apiKey)
            .setApplicationId(appId)
            .setProjectId(projectId)
            .build()
        val app = FirebaseApp.getApps(context).firstOrNull()
            ?: FirebaseApp.initializeApp(context, options)
            ?: return false
        FirebaseAuth.getInstance(app).useAppLanguage()
        initialized = true
        return true
    }

    fun isConfigured(): Boolean = initialized

    suspend fun refreshCurrentUser(): FirebaseUser? = withContext(Dispatchers.IO) {
        val user = currentUser() ?: return@withContext null
        user.reload().await()
        user
    }

    fun currentUser(): FirebaseUser? =
        if (initialized) FirebaseAuth.getInstance().currentUser else null

    suspend fun register(context: Context, email: String, password: String): FirebaseUser =
        withContext(Dispatchers.IO) {
            check(initialize(context)) { "Email sign-in is not configured yet. Firebase project settings are required." }
            require(email.trim().matches(Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+$"))) { "Enter a valid email address." }
            require(password.length >= 8) { "Password must contain at least 8 characters." }
            val auth = FirebaseAuth.getInstance()
            val result = auth.createUserWithEmailAndPassword(email.trim(), password).await()
            val user = result.user ?: error("Account creation did not return a user.")
            user.sendEmailVerification().await()
            user
        }

    suspend fun signIn(context: Context, email: String, password: String): FirebaseUser =
        withContext(Dispatchers.IO) {
            check(initialize(context)) { "Email sign-in is not configured yet. Firebase project settings are required." }
            val result = FirebaseAuth.getInstance()
                .signInWithEmailAndPassword(email.trim(), password).await()
            val user = result.user ?: error("Login did not return a user.")
            user.reload().await()
            if (!user.isEmailVerified) {
                error("Verify your email first. Check your inbox and spam folder.")
            }
            user
        }

    suspend fun resendVerification(): Unit = withContext(Dispatchers.IO) {
        val user = currentUser() ?: error("No signed-in account.")
        if (!user.isEmailVerified) user.sendEmailVerification().await()
    }

    suspend fun sendPasswordReset(email: String): Unit = withContext(Dispatchers.IO) {
        check(initializeOrThrow()) { "Email sign-in is not configured yet." }
        require(email.isNotBlank()) { "Enter your email address." }
        FirebaseAuth.getInstance().sendPasswordResetEmail(email.trim()).await()
    }

    fun signOut() {
        if (initialized) FirebaseAuth.getInstance().signOut()
    }

    private fun initializeOrThrow(): Boolean = initialized
}
