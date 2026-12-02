package dev.caraalink.mirror

import android.content.Intent
import android.media.projection.MediaProjection

/**
 * Process-lifetime holder for the [MediaProjection] consent result.
 *
 * The token is obtained once per process via [MainActivity]'s
 * `ActivityResultLauncher` for `createScreenCaptureIntent()`. On Android 14+
 * the token cannot be saved across process restarts, so it is re-requested
 * every time the app is foregrounded with mirror enabled.
 *
 * [projection] is non-null once [UsbLinkForegroundService] has called
 * [MediaProjectionManager.getMediaProjection] and the foreground service has
 * been promoted to include the `mediaProjection` type.
 */
object MediaProjectionHolder {
    /** Raw result from the screen-capture consent Activity. */
    var resultCode: Int = 0
    var resultData: Intent? = null

    /** Live projection — set by UsbLinkForegroundService, consumed by PhoneMirrorView. */
    @Volatile var projection: MediaProjection? = null

    fun hasConsent(): Boolean = resultData != null

    fun clear() {
        projection?.stop()
        projection = null
        resultCode = 0
        resultData = null
    }
}
