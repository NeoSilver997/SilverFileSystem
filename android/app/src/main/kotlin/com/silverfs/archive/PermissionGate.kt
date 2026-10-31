package com.silverfs.archive

/**
 * After a photo-permission denial, the permission button opens the app's
 * system settings page. The first ask still uses the system permission dialog.
 */
object PermissionGate {
    fun openSystemSettings(alreadyAsked: Boolean, anyRationale: Boolean): Boolean =
        alreadyAsked || anyRationale
}
