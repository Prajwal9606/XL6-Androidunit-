package com.xl6.blackdiamond.launcher

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.speech.tts.TextToSpeech
import java.util.Locale

class VoiceManager(private val context: Context, private val prefs: LauncherPrefs) {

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
        runCatching {
            val mp = MediaPlayer.create(context, R.raw.xl6_welcome_voice) ?: return
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setOnCompletionListener {
                it.release()
                if (mediaPlayer === it) mediaPlayer = null
            }
            mediaPlayer = mp
            mp.start()
        }
    }

    private fun playFromUri(uri: Uri): Boolean {
        return runCatching {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(context, uri)
                setOnCompletionListener {
                    it.release()
                    if (mediaPlayer === it) mediaPlayer = null
                }
                prepare()
                start()
            }
            mediaPlayer = mp
            true
        }.getOrDefault(false)
    }

    private fun speakCustomTts(text: String, pitch: Float) {
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.US
                tts?.setPitch(pitch)
                tts?.setSpeechRate(0.92f)
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "xl6_welcome")
            }
        }
    }

    fun stop() {
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
    }
}
