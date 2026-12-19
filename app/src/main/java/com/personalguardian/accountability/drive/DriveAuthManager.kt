package com.personalguardian.accountability.drive

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.Scope
import com.personalguardian.accountability.util.Constants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Wraps Google Sign-In scoped to `drive.file` ONLY — Guardian can see and manage
 * just the files/folders it creates itself, never the rest of your Drive. There
 * is no client secret involved: the Android OAuth client type Google issues for
 * this (see README) has none to leak, only a client ID tied to your app's own
 * package name + signing certificate, which you generate yourself.
 */
class DriveAuthManager(private val context: Context) {

    private fun client(): GoogleSignInClient {
        val keyStore = com.personalguardian.accountability.GuardianApplication.from(context).secureKeyStore
        val builder = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestScopes(Scope(Constants.DRIVE_SCOPE))
        // Calendar is requested ONLY if the user turned it on in Settings before
        // signing in — otherwise the consent screen never even mentions it.
        if (keyStore.calendarEnabled) {
            builder.requestScopes(Scope(Constants.CALENDAR_SCOPE))
        }
        return GoogleSignIn.getClient(context, builder.build())
    }

    fun signInIntent(): Intent = client().signInIntent

    fun handleSignInResult(data: Intent?, onResult: (email: String?) -> Unit) {
        val task = GoogleSignIn.getSignedInAccountFromIntent(data)
        try {
            val account = task.getResult(com.google.android.gms.common.api.ApiException::class.java)
            onResult(account?.email)
        } catch (e: Exception) {
            onResult(null)
        }
    }

    fun signOut(onDone: () -> Unit) {
        client().signOut().addOnCompleteListener { onDone() }
    }

    fun currentAccount(): GoogleSignInAccount? = GoogleSignIn.getLastSignedInAccount(context)

    /**
     * Fetches a fresh short-lived OAuth access token for REST calls. Must be
     * called off the main thread — GoogleAuthUtil.getToken performs I/O.
     */
    suspend fun getAccessToken(): String? = getAccessTokenForScope(Constants.DRIVE_SCOPE)

    suspend fun getCalendarAccessToken(): String? = getAccessTokenForScope(Constants.CALENDAR_SCOPE)

    private suspend fun getAccessTokenForScope(scope: String): String? = withContext(Dispatchers.IO) {
        val account = currentAccount() ?: return@withContext null
        try {
            GoogleAuthUtil.getToken(context, account.account!!, "oauth2:$scope")
        } catch (t: Throwable) {
            null
        }
    }
}
