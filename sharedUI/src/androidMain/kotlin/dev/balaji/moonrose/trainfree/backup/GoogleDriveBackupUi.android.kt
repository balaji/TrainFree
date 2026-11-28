package dev.balaji.moonrose.trainfree.backup

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope

private const val TAG = "GoogleDriveAuth"

internal data class InteractiveAuthOutcome(
    val authorized: Boolean,
    val accessToken: String? = null,
    val accountEmail: String? = null,
    val error: DriveErrorKind? = null,
)

internal fun mapAuthorizationError(statusCode: Int, statusMessage: String?): DriveErrorKind {
    if (statusCode == CommonStatusCodes.CANCELED) return DriveErrorKind.CANCELLED
    if (statusCode == CommonStatusCodes.NETWORK_ERROR) return DriveErrorKind.OFFLINE
    if (statusCode == CommonStatusCodes.DEVELOPER_ERROR) return DriveErrorKind.NOT_CONFIGURED
    if (statusMessage?.contains("UNREGISTERED_ON_API_CONSOLE", ignoreCase = true) == true ||
        statusMessage?.contains("not registered", ignoreCase = true) == true
    ) {
        return DriveErrorKind.NOT_CONFIGURED
    }
    return DriveErrorKind.AUTH_REQUIRED
}

/**
 * Resolves the [ActivityResultContracts.StartIntentSenderForResult] payload from
 * Play Services `AuthorizationClient`. Play Services can return
 * `Activity.RESULT_CANCELED` with a non-canceled error `Status` extra (e.g.
 * `INTERNAL_ERROR` / `UNREGISTERED_ON_API_CONSOLE`) inside `data`, so whenever
 * `hasData` is true we extract and inspect the `ApiException` status rather
 * than blindly assuming the user dismissed the sheet.
 */
internal fun resolveAuthorizationActivityResult(
    resultCode: Int,
    hasData: Boolean,
    onError: (Throwable) -> Unit = {},
    extractResult: () -> Pair<String?, String?>,
): InteractiveAuthOutcome {
    if (!hasData) {
        return InteractiveAuthOutcome(
            authorized = false,
            error = if (resultCode == Activity.RESULT_CANCELED) DriveErrorKind.CANCELLED else DriveErrorKind.UNKNOWN,
        )
    }
    return try {
        val (token, email) = extractResult()
        when {
            !token.isNullOrBlank() -> InteractiveAuthOutcome(
                authorized = true,
                accessToken = token,
                accountEmail = email,
            )
            resultCode == Activity.RESULT_CANCELED -> InteractiveAuthOutcome(
                authorized = false,
                error = DriveErrorKind.CANCELLED,
            )
            else -> InteractiveAuthOutcome(
                authorized = false,
                error = DriveErrorKind.AUTH_REQUIRED,
            )
        }
    } catch (e: ApiException) {
        onError(e)
        InteractiveAuthOutcome(
            authorized = false,
            error = mapAuthorizationError(e.statusCode, e.statusMessage),
        )
    } catch (t: Throwable) {
        onError(t)
        InteractiveAuthOutcome(
            authorized = false,
            error = DriveErrorKind.UNKNOWN,
        )
    }
}

@Composable
actual fun rememberGoogleDriveAuthRequester(
    onResult: (authorized: Boolean, error: DriveErrorKind?) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val latestOnResult by rememberUpdatedState(onResult)

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val activity = context.findActivity()
        if (activity == null) {
            latestOnResult(false, DriveErrorKind.UNKNOWN)
            return@rememberLauncherForActivityResult
        }
        val outcome = resolveAuthorizationActivityResult(
            resultCode = result.resultCode,
            hasData = result.data != null,
            onError = { Log.w(TAG, "Google Drive authorization failed", it) },
        ) {
            val authResult = Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(result.data)
            authResult.accessToken to authResult.toGoogleSignInAccount()?.email
        }
        if (outcome.authorized && !outcome.accessToken.isNullOrBlank()) {
            AndroidDriveAuthCache.record(outcome.accessToken, outcome.accountEmail)
            latestOnResult(true, null)
        } else {
            latestOnResult(false, outcome.error ?: DriveErrorKind.AUTH_REQUIRED)
        }
    }

    return remember(context, launcher) {
        {
            val activity = context.findActivity()
            if (activity == null) {
                latestOnResult(false, DriveErrorKind.UNKNOWN)
            } else {
                val request = AuthorizationRequest.Builder()
                    .setRequestedScopes(listOf(Scope(DRIVE_BACKUP_SCOPE)))
                    .build()
                Identity.getAuthorizationClient(activity)
                    .authorize(request)
                    .addOnSuccessListener { authResult ->
                        if (authResult.hasResolution()) {
                            val intentSender = authResult.pendingIntent?.intentSender
                            if (intentSender != null) {
                                launcher.launch(IntentSenderRequest.Builder(intentSender).build())
                            } else {
                                latestOnResult(false, DriveErrorKind.UNKNOWN)
                            }
                        } else if (!authResult.accessToken.isNullOrBlank()) {
                            AndroidDriveAuthCache.record(
                                authResult.accessToken!!,
                                authResult.toGoogleSignInAccount()?.email,
                            )
                            latestOnResult(true, null)
                        } else {
                            latestOnResult(false, DriveErrorKind.AUTH_REQUIRED)
                        }
                    }
                    .addOnFailureListener { error ->
                        Log.w(TAG, "Google Drive authorize() request failed", error)
                        val kind = if (error is ApiException) {
                            mapAuthorizationError(error.statusCode, error.statusMessage)
                        } else {
                            DriveErrorKind.UNKNOWN
                        }
                        latestOnResult(false, kind)
                    }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
