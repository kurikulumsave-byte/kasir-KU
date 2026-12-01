package com.example.data.remote

import android.accounts.Account
import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.example.R
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.UserRecoverableAuthException
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

sealed class GoogleAuthStep {
    data class Authorized(val email: String, val accessToken: String) : GoogleAuthStep()
    data class NeedsScopeResolution(val email: String, val pendingIntent: PendingIntent) : GoogleAuthStep()
    data class FallbackToLegacySignIn(val intent: Intent) : GoogleAuthStep()
    data class Cancelled(val message: String) : GoogleAuthStep()
    data class Failed(val message: String) : GoogleAuthStep()
}

@Suppress("DEPRECATION")
class GoogleAuthHelper(private val context: Context) {

    companion object {
        private const val TAG = "GoogleAuthHelper"
        // Non-sensitive per-app Drive scope: grants read/write access to files & folders
        // created or opened by Kasir KU (including Google Spreadsheets via Sheets API v4)
        // without requiring Google's restricted/sensitive verification audit.
        const val SCOPE_DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
        private const val OAUTH_SCOPE = "oauth2:$SCOPE_DRIVE_FILE"
        private const val TOKEN_CACHE_TTL_MS = 40 * 60 * 1000L
    }

    @Volatile
    private var cachedAccessToken: String? = null

    @Volatile
    private var cachedTokenEmail: String? = null

    @Volatile
    private var cachedTokenAtMs: Long = 0L

    private fun buildClient(): GoogleSignInClient {
        val builder = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestScopes(Scope(SCOPE_DRIVE_FILE))
        val webClientId = runCatching { context.getString(R.string.default_web_client_id) }.getOrNull()
        if (!webClientId.isNullOrBlank()) {
            builder.requestIdToken(webClientId)
        }
        return GoogleSignIn.getClient(context, builder.build())
    }

    fun getSignInIntent(): Intent = buildClient().signInIntent

    fun getLastSignedInAccount(): GoogleSignInAccount? {
        return GoogleSignIn.getLastSignedInAccount(context)
    }

    suspend fun signInAndAuthorize(activity: Activity): GoogleAuthStep {
        val clientId = runCatching { context.getString(R.string.default_web_client_id) }.getOrNull()
        if (clientId.isNullOrBlank()) {
            return GoogleAuthStep.FallbackToLegacySignIn(getSignInIntent())
        }

        // Clear any previously cached credential/account state so user can freely pick any Google email
        val credentialManager = CredentialManager.create(activity)
        runCatching { credentialManager.clearCredentialState(ClearCredentialStateRequest()) }
        runCatching {
            suspendCancellableCoroutine<Unit> { cont ->
                buildClient().signOut().addOnCompleteListener {
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        }
        cachedAccessToken = null
        cachedTokenEmail = null
        cachedTokenAtMs = 0L

        val signInOption = GetSignInWithGoogleOption.Builder(clientId).build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(signInOption)
            .build()

        return try {
            val result = credentialManager.getCredential(activity, request)
            val cred = result.credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val googleCred = GoogleIdTokenCredential.createFrom(cred.data)
                val email = googleCred.id
                if (email.isBlank()) {
                    GoogleAuthStep.Failed("Email akun Google tidak terbaca.")
                } else {
                    authorizeDriveAndSheets(email)
                }
            } else {
                GoogleAuthStep.FallbackToLegacySignIn(getSignInIntent())
            }
        } catch (e: GetCredentialCancellationException) {
            Log.w(TAG, "Google Sign-In cancelled or dismissed: ${e.message}", e)
            GoogleAuthStep.Cancelled("Login Google dibatalkan. Silakan pilih akun Google untuk melanjutkan.")
        } catch (e: GetCredentialException) {
            Log.w(TAG, "CredentialManager fallback (${e::class.simpleName}): ${e.message}", e)
            GoogleAuthStep.FallbackToLegacySignIn(getSignInIntent())
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error during CredentialManager sign-in", e)
            GoogleAuthStep.FallbackToLegacySignIn(getSignInIntent())
        }
    }

    suspend fun authorizeDriveAndSheets(email: String): GoogleAuthStep = withContext(Dispatchers.Main) {
        val authRequest = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(SCOPE_DRIVE_FILE)))
            .build()

        suspendCancellableCoroutine { cont ->
            Identity.getAuthorizationClient(context)
                .authorize(authRequest)
                .addOnSuccessListener { result ->
                    if (!cont.isActive) return@addOnSuccessListener
                    val pendingIntent = result.pendingIntent
                    val accessToken = result.accessToken
                    when {
                        result.hasResolution() && pendingIntent != null -> {
                            cont.resume(GoogleAuthStep.NeedsScopeResolution(email, pendingIntent))
                        }
                        !accessToken.isNullOrBlank() -> {
                            cacheToken(email, accessToken)
                            cont.resume(GoogleAuthStep.Authorized(email, accessToken))
                        }
                        else -> {
                            cont.resume(
                                GoogleAuthStep.Failed("Token akses Google Drive kosong.")
                            )
                        }
                    }
                }
                .addOnFailureListener { e ->
                    if (!cont.isActive) return@addOnFailureListener
                    Log.w(TAG, "AuthorizationClient failed: ${e.message}", e)
                    val msg = if (e is ApiException) {
                        mapAuthErrorCode(e.statusCode, e.localizedMessage)
                    } else {
                        e.localizedMessage ?: "Gagal meminta izin akses Google Drive."
                    }
                    cont.resume(GoogleAuthStep.Failed(msg))
                }
        }
    }

    fun parseScopeResolutionResult(email: String, data: Intent?): Result<String> {
        return try {
            val authResult = Identity.getAuthorizationClient(context)
                .getAuthorizationResultFromIntent(data)
            val token = authResult.accessToken
            if (!token.isNullOrBlank()) {
                cacheToken(email, token)
                Result.success(token)
            } else {
                Result.failure(
                    IllegalStateException(
                        "Akses ditolak atau belum disetujui. Jika muncul pesan 'Access blocked: has not completed the Google verification process', pemilik project Google Cloud (kurikulumsave@gmail.com) perlu klik 'Publish App' atau menambahkan email tersebut ke 'Test Users' pada OAuth Consent Screen."
                    )
                )
            }
        } catch (e: ApiException) {
            Result.failure(IllegalStateException(mapAuthErrorCode(e.statusCode, e.localizedMessage), e))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun parseSignInResult(data: Intent?): Result<GoogleSignInAccount> {
        return try {
            val task = GoogleSignIn.getSignedInAccountFromIntent(data)
            val account = task.getResult(ApiException::class.java)
            if (account != null) {
                Result.success(account)
            } else {
                Result.failure(IllegalStateException("Akun Google tidak ditemukan."))
            }
        } catch (e: ApiException) {
            Result.failure(IllegalStateException(mapAuthErrorCode(e.statusCode, e.localizedMessage), e))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun mapAuthErrorCode(statusCode: Int, fallbackMsg: String?): String {
        return when (statusCode) {
            12501 -> "Login Google dibatalkan atau akses diblokir ('has not completed Google verification'). Pastikan OAuth Consent Screen sudah di-Publish atau email ditambahkan ke Test Users di Google Cloud Console."
            12500 -> "Login Google gagal (12500): Akun email belum diizinkan pada OAuth Consent Screen atau Google Play Services perlu diperbarui."
            10 -> "Konfigurasi OAuth Google Sign-In belum terdaftar untuk aplikasi ini (DEVELOPER_ERROR)."
            7 -> "Koneksi internet tidak tersedia. Periksa jaringan Anda."
            else -> "Google Sign-In gagal (Kode $statusCode): ${fallbackMsg ?: "Kesalahan tidak diketahui"}"
        }
    }

    suspend fun getAccessToken(accountEmail: String? = null): String = withContext(Dispatchers.IO) {
        val currentCached = cachedAccessToken
        val validByEmail = accountEmail.isNullOrBlank() || cachedTokenEmail.equals(accountEmail, ignoreCase = true)
        if (!currentCached.isNullOrBlank() && validByEmail &&
            (System.currentTimeMillis() - cachedTokenAtMs) < TOKEN_CACHE_TTL_MS
        ) {
            return@withContext currentCached
        }

        val authClientToken = runCatching {
            val authRequest = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(SCOPE_DRIVE_FILE)))
                .build()
            suspendCancellableCoroutine<String?> { cont ->
                Identity.getAuthorizationClient(context)
                    .authorize(authRequest)
                    .addOnSuccessListener { result ->
                        if (cont.isActive) {
                            cont.resume(if (!result.hasResolution()) result.accessToken else null)
                        }
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(null)
                    }
            }
        }.getOrNull()

        if (!authClientToken.isNullOrBlank()) {
            cacheToken(accountEmail ?: cachedTokenEmail.orEmpty(), authClientToken)
            return@withContext authClientToken
        }

        val signedIn = getLastSignedInAccount()
        val account: Account = signedIn?.account
            ?: accountEmail?.takeIf { it.isNotBlank() }?.let { Account(it, "com.google") }
            ?: throw IllegalStateException("Sesi Google belum terhubung. Silakan hubungkan akun Google Anda.")

        try {
            val token = GoogleAuthUtil.getToken(context, account, OAUTH_SCOPE)
            cacheToken(account.name, token)
            token
        } catch (e: UserRecoverableAuthException) {
            throw IllegalStateException(
                "Izin Google Drive perlu disetujui ulang. Buka Pengaturan Koneksi Database lalu klik Hubungkan.",
                e
            )
        }
    }

    suspend fun invalidateToken(token: String) = withContext(Dispatchers.IO) {
        cachedAccessToken = null
        cachedTokenAtMs = 0L
        runCatching { GoogleAuthUtil.clearToken(context, token) }
    }

    suspend fun signOutGoogle() {
        cachedAccessToken = null
        cachedTokenEmail = null
        cachedTokenAtMs = 0L
        runCatching {
            CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
        }
        runCatching {
            suspendCancellableCoroutine<Unit> { cont ->
                buildClient().signOut().addOnCompleteListener {
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        }
    }

    private fun cacheToken(email: String, token: String) {
        cachedAccessToken = token
        cachedTokenEmail = email
        cachedTokenAtMs = System.currentTimeMillis()
    }
}
