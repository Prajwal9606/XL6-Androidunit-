package com.xl6.blackdiamond.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.net.Uri
import android.provider.Settings
import android.view.Display
import android.view.Surface
import android.widget.Toast

/**
 * Locks all XL6 Black Diamond screens to fixed landscape and, when the user grants
 * "Modify system settings" (WRITE_SETTINGS), disables system auto-rotate and keeps
 * the device locked to landscape for apps launched from the head unit.
 */
object LandscapeLockHelper {

    fun lockActivity(activity: Activity) {
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    }

    fun canWriteSystemSettings(context: Context): Boolean =
        Settings.System.canWrite(context)

    fun applyIfEnabled(context: Context, prefs: LauncherPrefs): Boolean {
        if (!prefs.lockSystemLandscape) return false
        return applySystemLandscapeLock(context)
    }

    fun applySystemLandscapeLock(context: Context): Boolean {
        if (!canWriteSystemSettings(context)) return false
        val targetRotation = resolveLandscapeRotation(context)
        return runCatching {
            val cr = context.contentResolver
            Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0)
            Settings.System.putInt(cr, Settings.System.USER_ROTATION, targetRotation)
            true
        }.getOrDefault(false)
    }

    fun openWriteSettingsScreen(context: Context) {
        val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            context.startActivity(intent)
        }.onFailure {
            Toast.makeText(
                context,
                "Open Settings → Apps → Special Access → Modify system settings to lock rotation.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    /**
     * Determines the correct landscape USER_ROTATION value for both native-landscape
     * car head units (where ROTATION_0 is landscape) and portrait-native phones/tablets
     * (where ROTATION_90 is landscape).
     */
    private fun resolveLandscapeRotation(context: Context): Int {
        val dm = context.getSystemService(DisplayManager::class.java)
        val rotation = dm?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        return if (isLandscape) {
            rotation
        } else {
            if (rotation == Surface.ROTATION_0 || rotation == Surface.ROTATION_180) {
                Surface.ROTATION_90
            } else {
                Surface.ROTATION_0
            }
        }
    }
}
