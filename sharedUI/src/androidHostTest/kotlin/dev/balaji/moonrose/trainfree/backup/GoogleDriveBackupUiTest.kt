package dev.balaji.moonrose.trainfree.backup

import android.app.Activity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Status
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GoogleDriveBackupUiTest {

    @AfterTest
    fun tearDown() {
        AndroidDriveAuthCache.clear()
    }

    @Test
    fun mapAuthorizationErrorMapsStatusCodesAndUnregisteredMessages() {
        assertEquals(
            DriveErrorKind.CANCELLED,
            mapAuthorizationError(CommonStatusCodes.CANCELED, null),
        )
        assertEquals(
            DriveErrorKind.OFFLINE,
            mapAuthorizationError(CommonStatusCodes.NETWORK_ERROR, null),
        )
        assertEquals(
            DriveErrorKind.NOT_CONFIGURED,
            mapAuthorizationError(CommonStatusCodes.DEVELOPER_ERROR, null),
        )
        assertEquals(
            DriveErrorKind.NOT_CONFIGURED,
            mapAuthorizationError(CommonStatusCodes.INTERNAL_ERROR, "status=UNREGISTERED_ON_API_CONSOLE"),
        )
        assertEquals(
            DriveErrorKind.AUTH_REQUIRED,
            mapAuthorizationError(CommonStatusCodes.INTERNAL_ERROR, "Unknown error"),
        )
        assertEquals(
            DriveErrorKind.AUTH_REQUIRED,
            mapAuthorizationError(CommonStatusCodes.INTERNAL_ERROR, null),
        )
        assertEquals(
            DriveErrorKind.AUTH_REQUIRED,
            mapAuthorizationError(CommonStatusCodes.SIGN_IN_REQUIRED, null),
        )
    }

    @Test
    fun resolveAuthorizationActivityResultSurfacesErrorsEvenOnResultCanceled() {
        val noDataCanceled = resolveAuthorizationActivityResult(
            resultCode = Activity.RESULT_CANCELED,
            hasData = false,
        ) { error("should not be called") }
        assertFalse(noDataCanceled.authorized)
        assertEquals(DriveErrorKind.CANCELLED, noDataCanceled.error)

        val noDataOk = resolveAuthorizationActivityResult(
            resultCode = Activity.RESULT_OK,
            hasData = false,
        ) { error("should not be called") }
        assertFalse(noDataOk.authorized)
        assertEquals(DriveErrorKind.UNKNOWN, noDataOk.error)

        var loggedError: Throwable? = null
        val gmsInternalError = resolveAuthorizationActivityResult(
            resultCode = Activity.RESULT_CANCELED,
            hasData = true,
            onError = { loggedError = it },
        ) {
            throw ApiException(Status.RESULT_INTERNAL_ERROR)
        }
        assertFalse(gmsInternalError.authorized)
        assertEquals(DriveErrorKind.AUTH_REQUIRED, gmsInternalError.error)
        assertTrue(loggedError is ApiException)

        val userCanceledStatus = resolveAuthorizationActivityResult(
            resultCode = Activity.RESULT_CANCELED,
            hasData = true,
        ) {
            throw ApiException(Status.RESULT_CANCELED)
        }
        assertFalse(userCanceledStatus.authorized)
        assertEquals(DriveErrorKind.CANCELLED, userCanceledStatus.error)

        val succeeded = resolveAuthorizationActivityResult(
            resultCode = Activity.RESULT_OK,
            hasData = true,
        ) {
            "ya29.token" to "athlete@example.com"
        }
        assertTrue(succeeded.authorized)
        assertEquals("ya29.token", succeeded.accessToken)
        assertEquals("athlete@example.com", succeeded.accountEmail)
        assertNull(succeeded.error)
    }

    @Test
    fun authCacheRespectsTtlAndAccountEmailRules() {
        val t0 = 1_000_000L
        AndroidDriveAuthCache.record("ya29.first", "first@example.com", nowMillis = t0)
        assertEquals("ya29.first", AndroidDriveAuthCache.peekFreshToken(nowMillis = t0 + 1_000L))
        assertEquals("first@example.com", AndroidDriveAuthCache.accountEmail())

        // Expired token is not returned, while account email stays cached for targeted silent refresh.
        assertNull(AndroidDriveAuthCache.peekFreshToken(nowMillis = t0 + AndroidDriveAuthCache.TOKEN_TTL_MS))
        assertEquals("first@example.com", AndroidDriveAuthCache.accountEmail())

        // recordAccountEmailIfUnset does not clobber an existing email.
        AndroidDriveAuthCache.recordAccountEmailIfUnset("other@example.com")
        assertEquals("first@example.com", AndroidDriveAuthCache.accountEmail())

        // clearToken only clears when the token matches.
        AndroidDriveAuthCache.clearToken("ya29.different")
        assertEquals("ya29.first", AndroidDriveAuthCache.peekFreshToken(nowMillis = t0 + 1_000L))
        AndroidDriveAuthCache.clearToken("ya29.first")
        assertNull(AndroidDriveAuthCache.peekFreshToken(nowMillis = t0 + 1_000L))

        AndroidDriveAuthCache.clear()
        assertNull(AndroidDriveAuthCache.accountEmail())

        AndroidDriveAuthCache.recordAccountEmailIfUnset("second@example.com")
        assertEquals("second@example.com", AndroidDriveAuthCache.accountEmail())
    }
}
