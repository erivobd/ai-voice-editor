package com.erivo.motionstudio

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class GitHubDeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresIn: Int,
    val interval: Int
)

object GitHubDeviceAuth {
    private const val DEVICE_URL = "https://github.com/login/device/code"
    private const val TOKEN_URL = "https://github.com/login/oauth/access_token"
    private const val KEY_ALIAS = "nextcut_github_token_key"
    private const val PREFS = "nextcut_secure_auth"
    private const val TOKEN_KEY = "github_access_token"
    private val client = OkHttpClient()

    suspend fun requestDeviceCode(): GitHubDeviceCode = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val body = FormBody.Builder()
            .add("client_id", BuildConfig.GITHUB_CLIENT_ID)
            .add("scope", "read:user public_repo")
            .build()
        val request = Request.Builder().url(DEVICE_URL)
            .header("Accept", "application/json").post(body).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("GitHub device authorization failed: HTTP ${response.code}")
            val json = JSONObject(response.body?.string().orEmpty())
            GitHubDeviceCode(
                deviceCode = json.getString("device_code"),
                userCode = json.getString("user_code"),
                verificationUri = json.optString("verification_uri", "https://github.com/login/device"),
                expiresIn = json.optInt("expires_in", 900),
                interval = json.optInt("interval", 5)
            )
        }
    }

    suspend fun waitForAuthorization(code: GitHubDeviceCode): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val deadline = System.currentTimeMillis() + code.expiresIn * 1000L
        var delaySeconds = code.interval.coerceAtLeast(5)
        while (System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(delaySeconds * 1000L)
            val body = FormBody.Builder()
                .add("client_id", BuildConfig.GITHUB_CLIENT_ID)
                .add("device_code", code.deviceCode)
                .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                .build()
            val request = Request.Builder().url(TOKEN_URL)
                .header("Accept", "application/json").post(body).build()
            client.newCall(request).execute().use { response ->
                val json = JSONObject(response.body?.string().orEmpty())
                val token = json.optString("access_token")
                if (response.isSuccessful && token.isNotBlank()) return@withContext token
                when (json.optString("error")) {
                    "authorization_pending" -> Unit
                    "slow_down" -> delaySeconds += 5
                    "access_denied" -> error("GitHub authorization was denied.")
                    "expired_token" -> error("GitHub device code expired. Please try again.")
                    else -> if (!response.isSuccessful) error("GitHub authorization failed: HTTP ${response.code}")
                }
            }
        }
        error("GitHub device code expired. Please try again.")
    }


    /**
     * Returns true for a valid token, false for a revoked/invalid token,
     * and null when connectivity/server errors prevent a reliable check.
     */
    suspend fun validateToken(token: String): Boolean? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("https://api.github.com/rate_limit")
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "NextCut-Android")
                .get().build()
            client.newCall(request).execute().use { response ->
                when {
                    response.code == 401 -> false
                    response.isSuccessful -> true
                    else -> null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    fun saveToken(context: Context, token: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val packed = cipher.iv + encrypted
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(TOKEN_KEY, Base64.encodeToString(packed, Base64.NO_WRAP)).apply()
    }

    fun getToken(context: Context): String? {
        // Each collaborator must use their own GitHub identity for project isolation.
        // The bundled STUDIO_TOKEN remains a fallback for the repository owner only.
        val packedText = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(TOKEN_KEY, null)
        if (!packedText.isNullOrBlank()) return try {
            val packed = Base64.decode(packedText, Base64.NO_WRAP)
            val iv = packed.copyOfRange(0, 12)
            val encrypted = packed.copyOfRange(12, packed.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        } catch (_: Exception) {
            clearToken(context)
            null
        }
        return StudioTokenVault.getBundledToken(context)
    }

    fun clearToken(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(TOKEN_KEY).apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }
}
