package com.lmerynda.shoppinglist.ui

import android.app.Activity
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.lmerynda.shoppinglist.BuildConfig

/** What asking Google gave: an ID token for the server, or why not (null message: the shopper closed the sheet). */
sealed interface GoogleResult {
    data class Token(val idToken: String) : GoogleResult
    data class Failed(val message: String?) : GoogleResult
}

/**
 * Shows Google's account sheet (Credential Manager, "Sign in with Google") and returns an ID token issued for the
 * app's web client id, which the server checks.
 */
suspend fun requestGoogleIdToken(activity: Activity): GoogleResult {
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(GetSignInWithGoogleOption.Builder(BuildConfig.GOOGLE_SERVER_CLIENT_ID).build())
        .build()
    return try {
        val credential = CredentialManager.create(activity).getCredential(activity, request).credential
        if (credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            GoogleResult.Token(GoogleIdTokenCredential.createFrom(credential.data).idToken)
        } else {
            GoogleResult.Failed("Google didn't return an account. Try again.")
        }
    } catch (closed: GetCredentialCancellationException) {
        GoogleResult.Failed(null)
    } catch (none: NoCredentialException) {
        GoogleResult.Failed("No Google account is available. Add one in the phone's Settings, then try again.")
    } catch (failure: GetCredentialException) {
        GoogleResult.Failed("Google sign-in didn't work: ${failure.errorMessage ?: failure.type}")
    }
}
