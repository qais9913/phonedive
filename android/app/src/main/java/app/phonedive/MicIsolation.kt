package app.phonedive

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioRecord
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor

/** Best-effort microphone-only processing. Never records Android's playback audio stream. */
internal class MicIsolation(private val context: Context, record: AudioRecord, enabled: Boolean, duckMedia: Boolean = false) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val echo = if (enabled) runCatching {
        if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(record.audioSessionId)?.apply { this.enabled = true } else null
    }.getOrNull() else null
    private val noise = if (enabled) runCatching {
        if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(record.audioSessionId)?.apply { this.enabled = true } else null
    }.getOrNull() else null
    val echoEnabled get() = runCatching { echo?.enabled == true }.getOrDefault(false)
    private val guard = duckMedia && Prefs(context).mediaGuard
    private val focus = if (duckMedia && (enabled || guard)) runCatching {
        val request = AudioFocusRequest.Builder(if (guard) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE else AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener { }
            .build()
        if (manager?.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) request else null
    }.getOrNull() else null
    /** Do not stream real microphone frames when loud output is still active. Android may refuse to pause an app. */
    fun shouldMuteForMedia(): Boolean = guard && audibleMedia(context)
    companion object {
        fun audibleMedia(context: Context): Boolean = runCatching {
            context.getSystemService(AudioManager::class.java)?.let {
                it.isMusicActive && it.getStreamVolume(AudioManager.STREAM_MUSIC) > 0
            } ?: true
        }.getOrDefault(true)
    }
    fun release() {
        runCatching { echo?.release() }
        runCatching { noise?.release() }
        runCatching { focus?.let { manager?.abandonAudioFocusRequest(it) } }
    }
}
