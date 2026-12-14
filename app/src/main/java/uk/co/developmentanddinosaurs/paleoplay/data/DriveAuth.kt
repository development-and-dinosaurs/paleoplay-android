package uk.co.developmentanddinosaurs.paleoplay.data

import android.content.Context
import android.content.Intent
import android.content.IntentSender
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.tasks.await

sealed class DriveAuthResult {
    data class Authorized(val accessToken: String) : DriveAuthResult()
    data class NeedsConsent(val intentSender: IntentSender) : DriveAuthResult()
    data class Error(val message: String) : DriveAuthResult()
}

object DriveAuth {
    private const val DRIVE_SCOPE = "https://www.googleapis.com/auth/drive"

    private fun buildRequest(): AuthorizationRequest =
        AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(DRIVE_SCOPE)))
            .build()

    suspend fun authorize(context: Context): DriveAuthResult {
        return try {
            val result = Identity.getAuthorizationClient(context)
                .authorize(buildRequest())
                .await()
            if (result.hasResolution()) {
                val pending = result.pendingIntent
                if (pending != null) {
                    DriveAuthResult.NeedsConsent(pending.intentSender)
                } else {
                    DriveAuthResult.Error("Google authorization required but no consent intent returned")
                }
            } else {
                val token = result.accessToken
                if (!token.isNullOrBlank()) {
                    DriveAuthResult.Authorized(token)
                } else {
                    DriveAuthResult.Error("Google authorization succeeded but returned an empty token")
                }
            }
        } catch (e: Exception) {
            DriveAuthResult.Error(e.message ?: "Google Drive authorization failed")
        }
    }

    fun extractTokenFromIntent(context: Context, data: Intent?): DriveAuthResult {
        if (data == null) return DriveAuthResult.Error("Sign-in cancelled")
        return try {
            val result = Identity.getAuthorizationClient(context)
                .getAuthorizationResultFromIntent(data)
            val token = result.accessToken
            if (!token.isNullOrBlank()) {
                DriveAuthResult.Authorized(token)
            } else {
                DriveAuthResult.Error("No access token returned")
            }
        } catch (e: Exception) {
            DriveAuthResult.Error(e.message ?: "Failed to complete Google Drive sign-in")
        }
    }
}
