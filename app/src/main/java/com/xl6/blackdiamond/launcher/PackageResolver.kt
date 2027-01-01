package com.xl6.blackdiamond.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.widget.Toast

object PackageResolver {

    private val BT_PHONE_CANDIDATES = listOf(
        "com.syu.bt", "com.tw.bt", "com.ts.bt", "com.xyauto.bt", "com.qf.bt",
        "com.android.dialer", "com.google.android.dialer"
    )
    private val NAV_CANDIDATES = listOf(
        "com.google.android.apps.maps", "com.waze", "com.mappls.app", "com.sygic.aura"
    )
    private val RADIO_CANDIDATES = listOf(
        "com.syu.radio", "com.tw.radio", "com.ts.radio", "com.xyauto.radio", "com.android.fmradio"
    )
    private val MUSIC_CANDIDATES = listOf(
        "com.spotify.music", "com.google.android.apps.youtube.music",
        "com.syu.music", "com.tw.music", "com.xyauto.music", "com.google.android.youtube"
    )

    fun launchSlot(context: Context, prefs: LauncherPrefs, slotKey: String): Boolean {
        val customPkg = prefs.getSlotPackage(slotKey)
        if (!customPkg.isNullOrBlank() && launchPackage(context, customPkg)) return true

        val candidates = when (slotKey) {
            LauncherPrefs.SLOT_CALL -> BT_PHONE_CANDIDATES
            LauncherPrefs.SLOT_NAV -> NAV_CANDIDATES
            LauncherPrefs.SLOT_RADIO -> RADIO_CANDIDATES
            LauncherPrefs.SLOT_MUSIC -> MUSIC_CANDIDATES
            else -> emptyList()
        }
        for (pkg in candidates) {
            if (launchPackage(context, pkg)) return true
        }

        val keywords = when (slotKey) {
            LauncherPrefs.SLOT_CALL -> listOf("bt", "phone", "dial")
            LauncherPrefs.SLOT_RADIO -> listOf("radio", "fm")
            else -> emptyList()
        }
        if (keywords.isNotEmpty()) {
            val found = findByKeyword(context.packageManager, keywords)
            if (found != null && launchPackage(context, found)) return true
        }

        if (slotKey == LauncherPrefs.SLOT_CALL) {
            return runCatching {
                context.startActivity(Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrDefault(false)
        }

        Toast.makeText(context, "App not found. Long-press any app in Apps to bind it.", Toast.LENGTH_SHORT).show()
        return false
    }

    fun openHotspotSettings(context: Context) {
        val intents = listOf(
            Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.TetherSettings")),
            Intent(Settings.ACTION_WIRELESS_SETTINGS),
            Intent(Settings.ACTION_WIFI_SETTINGS)
        )
        for (i in intents) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(i); true }.getOrDefault(false)) return
        }
        Toast.makeText(context, "Unable to open Hotspot settings on this unit.", Toast.LENGTH_SHORT).show()
    }

    fun launchPackage(context: Context, packageName: String): Boolean {
        LandscapeLockHelper.applyIfEnabled(context, LauncherPrefs(context))
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    private fun findByKeyword(pm: PackageManager, keywords: List<String>): String? {
        val tokenRegex = Regex("[._\\s\\-]+")
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        for (ri in apps) {
            val pkg = ri.activityInfo.packageName.lowercase()
            if (pkg == "com.xl6.blackdiamond.launcher") continue
            val pkgTokens = pkg.split(tokenRegex)
            val lblTokens = ri.loadLabel(pm).toString().lowercase().split(tokenRegex)
            if (keywords.any { kw -> pkgTokens.any { it == kw } || lblTokens.any { it == kw } }) {
                return ri.activityInfo.packageName
            }
        }
        return null
    }
}
