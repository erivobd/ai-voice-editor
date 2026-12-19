package com.erivo.motionstudio

import android.content.Context
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.NoCredentialException
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/** Google-only Firebase Authentication for Next Cut. */
object NextCutGoogleAuth {
    @Volatile private var firebaseAuth: FirebaseAuth? = null

    @Synchronized
    fun initialize(context: Context): Boolean {
        if (firebaseAuth != null) return true
        val app = FirebaseApp.getApps(context).firstOrNull { it.name == "[DEFAULT]" }
            ?: FirebaseApp.initializeApp(context)
            ?: return false
        firebaseAuth = FirebaseAuth.getInstance(app)
        return true
    }

    fun currentUser(): FirebaseUser? = firebaseAuth?.currentUser

    suspend fun refreshCurrentUser(): FirebaseUser? = withContext(Dispatchers.IO) {
        val user = currentUser() ?: return@withContext null
        user.reload().await()
        if (user.providerData.none { it.providerId == GoogleAuthProvider.PROVIDER_ID }) {
            firebaseAuth?.signOut()
            return@withContext null
        }
        user
    }

    suspend fun signIn(context: Context): FirebaseUser {
        check(initialize(context)) { "Firebase Authentication could not be initialized." }
        val clientId = "153898117826-m0332q8hlh5fqt447ohmnv1a5fv19ja6.apps.googleusercontent.com"
        require(clientId.isNotBlank()) { "Google OAuth Web Client ID is missing from google-services.json." }

        val credentialManager = CredentialManager.create(context)

        // A visible "Continue with Google" button should use the dedicated
        // Sign in with Google option first. Fall back to the standard Google
        // ID option for devices where the dedicated flow has no available
        // credential.
        val credential = try {
            val signInOption = GetSignInWithGoogleOption.Builder(clientId).build()
            val signInRequest = GetCredentialRequest.Builder()
                .addCredentialOption(signInOption)
                .build()
            credentialManager.getCredential(context, signInRequest).credential
        } catch (e: NoCredentialException) {
            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(clientId)
                .setAutoSelectEnabled(false)
                .build()
            val fallbackRequest = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()
            try {
                credentialManager.getCredential(context, fallbackRequest).credential
            } catch (fallbackError: NoCredentialException) {
                throw IllegalStateException(
                    "No Google account credential was returned. Make sure a Google account is added to this phone and Google Play services is up to date, then try again.",
                    fallbackError
                )
            }
        }
        if (credential !is CustomCredential ||
            credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            error("Google did not return a valid sign-in credential.")
        }
        val googleCredential = try {
            GoogleIdTokenCredential.createFrom(credential.data)
        } catch (e: GoogleIdTokenParsingException) {
            throw IllegalStateException("Could not read the Google account credential.", e)
        }
        val firebaseCredential = GoogleAuthProvider.getCredential(googleCredential.idToken, null)
        return withContext(Dispatchers.IO) {
            firebaseAuth!!.signInWithCredential(firebaseCredential).await().user
                ?: error("Google sign-in did not return a Firebase user.")
        }
    }

    suspend fun signOut(context: Context) {
        firebaseAuth?.signOut()
        runCatching {
            CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
        }
    }
}
