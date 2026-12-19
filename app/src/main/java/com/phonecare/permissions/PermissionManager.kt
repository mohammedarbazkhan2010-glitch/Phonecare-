package com.phonecare.permissions

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

data class PermissionItem(
    val permission: String,
    val title: String,
    val reason: String
)

object PermissionManager {

    val requiredPermissions = listOf(
        PermissionItem(
            Manifest.permission.POST_NOTIFICATIONS,
            "Notifications",
            "Required to show the permanent monitoring notification."
        ),
        PermissionItem(
            Manifest.permission.CAMERA,
            "Camera",
            "Used only during visible, user-approved camera sessions."
        ),
        PermissionItem(
            Manifest.permission.RECORD_AUDIO,
            "Microphone",
            "Used only during visible, user-approved microphone sessions."
        ),
        PermissionItem(
            Manifest.permission.ACCESS_FINE_LOCATION,
            "Location",
            "Used only when you explicitly enable location sharing."
        )
    )

    fun isGranted(context: Context, permission: String): Boolean {
        return ContextCompat.checkSelfPermission(context, permission) ==
                PackageManager.PERMISSION_GRANTED
    }

    fun getMissingPermissions(context: Context): List<PermissionItem> {
        return requiredPermissions.filterNot { isGranted(context, it.permission) }
    }
}
