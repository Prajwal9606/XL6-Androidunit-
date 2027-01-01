package com.xl6.blackdiamond.launcher

import android.content.Context

class LauncherPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("xl6_black_diamond_v2", Context.MODE_PRIVATE)

    var showBootSplash: Boolean
        get() = prefs.getBoolean("show_boot_splash", true)
        set(v) = prefs.edit().putBoolean("show_boot_splash", v).apply()

    var pendingColdBoot: Boolean
        get() = prefs.getBoolean("pending_cold_boot", true)
        set(v) = prefs.edit().putBoolean("pending_cold_boot", v).apply()

    /**
     * "default" = bundled deep male Suzuki Airlines WAV
     * "file"    = user-selected MP3/WAV audio URI from storage/USB
     * "tts"     = custom typed text spoken via deep-pitch Android TTS
     * "mute"    = silent boot animation
     */
    var voiceMode: String
        get() = prefs.getString("voice_mode", "default") ?: "default"
        set(v) = prefs.edit().putString("voice_mode", v).apply()

    var lastActiveVoiceMode: String
        get() = prefs.getString("last_active_voice_mode", "default") ?: "default"
        set(v) {
            if (v != "mute") prefs.edit().putString("last_active_voice_mode", v).apply()
        }

    var customVoiceUri: String?
        get() = prefs.getString("custom_voice_uri", null)
        set(v) = prefs.edit().putString("custom_voice_uri", v).apply()

    var customTtsText: String
        get() = prefs.getString(
            "custom_tts_text",
            "Welcome aboard Suzuki Airlines. Please fasten your seatbelt. We are ready for takeoff."
        ) ?: "Welcome aboard Suzuki Airlines."
        set(v) = prefs.edit().putString("custom_tts_text", v).apply()

    var ttsPitch: Float
        get() = prefs.getFloat("tts_pitch", 0.68f)
        set(v) = prefs.edit().putFloat("tts_pitch", v.coerceIn(0.5f, 1.2f)).apply()

    var autoNightLights: Boolean
        get() = prefs.getBoolean("auto_night_lights", true)
        set(v) = prefs.edit().putBoolean("auto_night_lights", v).apply()

    var manualLightsOn: Boolean
        get() = prefs.getBoolean("manual_lights_on", false)
        set(v) = prefs.edit().putBoolean("manual_lights_on", v).apply()

    var lockSystemLandscape: Boolean
        get() = prefs.getBoolean("lock_system_landscape", true)
        set(v) = prefs.edit().putBoolean("lock_system_landscape", v).apply()

    fun getSlotPackage(slotKey: String): String? = prefs.getString("slot_$slotKey", null)

    fun setSlotPackage(slotKey: String, pkg: String?) {
        if (pkg.isNullOrBlank()) prefs.edit().remove("slot_$slotKey").apply()
        else prefs.edit().putString("slot_$slotKey", pkg).apply()
    }

    companion object {
        const val SLOT_CALL = "bt_call"
        const val SLOT_NAV = "navigation"
        const val SLOT_RADIO = "fm_radio"
        const val SLOT_MUSIC = "music"
    }
}
