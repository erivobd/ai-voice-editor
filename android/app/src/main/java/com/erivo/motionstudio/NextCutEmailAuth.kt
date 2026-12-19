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
 * Firebase email/password identity for Next Cut.
 *
 * Firebase client configuration is public app configuration, not an admin
 * credential. Render authorization must still be enforced by a trusted backend
 * that verifies Firebase ID tokens and derives the owner UID from the token.
 */
object NextCutEmailAuth {
    @Volatile private var firebaseAuth: FirebaseAuth? = null

    @Synchronized
    fun initialize(context: Context): Boolean {
        if (firebaseAuth != null) return true

        val options = FirebaseOptions.Builder()
            .setApiKey("AIzaSyCRW1e_6Tpv61koosb97n_9-nMCqRMSPlI")
            .setApplicationId("1:153898117826:android:c004323c316b6b09a6a95b")
            .setProjectId("next-cut-b1d21")
            .setStorageBucket("next-cut-b1d21.firebasestorage.app")
            .setGcmSenderId("153898117826")
            .build()

        val app = FirebaseApp.getApps(context)
            .firstOrNull { it.name == "[DEFAULT]" }
            ?: FirebaseApp.initializeApp(context, options)
            ?: return false

        firebaseAuth = FirebaseAuth.getInstance(app).also { it.useAppLanguage() }
        return true
    }

    fun isConfigured(): Boolean = firebaseAuth != null

    private fun authOrThrow(): FirebaseAuth =
        firebaseAuth ?: error("Firebase Authentication is not initialized.")

    suspend fun refreshCurrentUser(): FirebaseUser? = withContext(Dispatchers.IO) {
        val user = currentUser() ?: return@withContext null
        user.reload().await()
        user
    }

    fun currentUser(): FirebaseUser? = firebaseAuth?.currentUser

    suspend fun register(context: Context, email: String, password: String): FirebaseUser =
        withContext(Dispatchers.IO) {
            check(initialize(context)) { "Firebase Authentication could not be initialized." }
            require(email.trim().matches(Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+$"))) {
                "Enter a valid email address."
            }
            require(password.length >= 8) { "Password must contain at least 8 characters." }
            val result = authOrThrow().createUserWithEmailAndPassword(email.trim(), password).await()
            val user = result.user ?: error("Account creation did not return a user.")
            user.sendEmailVerification().await()
            user
        }

    suspend fun signIn(context: Context, email: String, password: String): FirebaseUser =
        withContext(Dispatchers.IO) {
            check(initialize(context)) { "Firebase Authentication could not be initialized." }
            val result = authOrThrow()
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
        require(email.isNotBlank()) { "Enter your email address." }
        authOrThrow().sendPasswordResetEmail(email.trim()).await()
    }

    fun signOut() {
        firebaseAuth?.signOut()
    }
}
