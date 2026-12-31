package app.phonedive

import android.content.Context
import android.media.AudioManager
import android.media.AudioRecord
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor

/** Best-effort microphone-only processing. Never records Android's playback audio stream. */
internal class MicIsolation(private val context: Context, record: AudioRecord, enabled: Boolean, duckMedia: Boolean = false) {
    private val echo = if (enabled) runCatching {
        if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(record.audioSessionId)?.apply { this.enabled = true } else null
    }.getOrNull() else null
    private val noise = if (enabled) runCatching {
        if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(record.audioSessionId)?.apply { this.enabled = true } else null
    }.getOrNull() else null
    val echoEnabled get() = runCatching { echo?.enabled == true }.getOrDefault(false)
    private val guard = duckMedia && Prefs(context).mediaGuard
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
    }
}
