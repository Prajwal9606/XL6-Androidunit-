package com.xl6.blackdiamond.launcher

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.speech.tts.TextToSpeech
import java.util.Locale

class VoiceManager(context: Context, private val prefs: LauncherPrefs) {

    private val appContext = context.applicationContext
    private var mediaPlayer: MediaPlayer? = null
    private var tts: TextToSpeech? = null

    fun playWelcomeVoice() {
        stop()
        when (prefs.voiceMode) {
            "mute" -> return
            "file" -> {
                val uriStr = prefs.customVoiceUri
                if (!uriStr.isNullOrBlank() && playFromUri(Uri.parse(uriStr))) return
                playBundledDefault()
            }
            "tts" -> speakCustomTts(prefs.customTtsText, prefs.ttsPitch)
            else -> playBundledDefault()
        }
    }

    private fun playBundledDefault() {
        var mp: MediaPlayer? = null
        try {
            val afd = appContext.resources.openRawResourceFd(R.raw.xl6_welcome_voice) ?: return
            mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            afd.use {
                mp.setDataSource(it.fileDescriptor, it.startOffset, it.length)
            }
            mp.setOnCompletionListener { player ->
                runCatching { player.release() }
                if (mediaPlayer === player) mediaPlayer = null
            }
            mp.setOnErrorListener { player, _, _ ->
                runCatching { player.release() }
                if (mediaPlayer === player) mediaPlayer = null
                true
            }
            mp.prepare()
            mediaPlayer = mp
            mp.start()
        } catch (_: Throwable) {
            runCatching { mp?.release() }
            if (mediaPlayer === mp) mediaPlayer = null
        }
    }

    private fun playFromUri(uri: Uri): Boolean {
        var mp: MediaPlayer? = null
        return try {
            mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(appContext, uri)
                setOnCompletionListener { player ->
                    runCatching { player.release() }
                    if (mediaPlayer === player) mediaPlayer = null
                }
                setOnErrorListener { player, _, _ ->
                    runCatching { player.release() }
                    if (mediaPlayer === player) mediaPlayer = null
                    true
                }
                prepare()
                start()
            }
            mediaPlayer = mp
            true
        } catch (_: Throwable) {
            runCatching { mp?.release() }
            if (mediaPlayer === mp) mediaPlayer = null
            false
        }
    }

    private fun speakCustomTts(text: String, pitch: Float) {
        var createdTts: TextToSpeech? = null
        createdTts = TextToSpeech(appContext) { status ->
            val active = createdTts ?: return@TextToSpeech
            if (tts !== active || status != TextToSpeech.SUCCESS) return@TextToSpeech
            val langResult = active.setLanguage(Locale.US)
            if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                active.language = Locale.getDefault()
            }
            active.setPitch(pitch)
            active.setSpeechRate(0.92f)
            active.speak(text, TextToSpeech.QUEUE_FLUSH, null, "xl6_welcome")
        }
        tts = createdTts
    }

    fun stop() {
        val player = mediaPlayer
        mediaPlayer = null
        if (player != null) {
            runCatching {
                if (player.isPlaying) player.stop()
            }
            runCatching { player.release() }
        }
        val currentTts = tts
        tts = null
        if (currentTts != null) {
            runCatching { currentTts.stop() }
            runCatching { currentTts.shutdown() }
        }
    }
}
