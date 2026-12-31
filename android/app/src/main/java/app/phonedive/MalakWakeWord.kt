package app.phonedive

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/** Fixed, bundled offline Sana speech recognition; no recording samples required. */
class WakeWord(context: Context, private val arabic: () -> Boolean, onWake: () -> Unit, onUnavailable: () -> Unit) {
    private val detector = MalakWakeWord(context, onWake, onUnavailable)
    val active get() = detector.active
    val diagnostic get() = detector.diagnostic
    fun start() = detector.start()
    fun stop() = detector.stop()
    fun release() = detector.release()
    fun testPcmFile(path: String): String = "Bundled Sana speech detector; use the microphone test."
}

internal object MalakPhrase {
    fun matches(text: String): Boolean = SanaWakeAliases.accepted(text)
}

internal class MalakWakeWord(private val context: Context, private val onWake: () -> Unit, private val onUnavailable: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val capture = WakeAudioCapture(context)
    private val model = SanaWakeRecognizer(context.applicationContext)
    @Volatile private var generation = 0L
    @Volatile private var released = false
    val active get() = capture.active
    @Volatile private var matchDiagnostic: String = "local model: ready to load"
    val diagnostic: String get() = "$matchDiagnostic / ${capture.diagnostic}"

    fun start() {
        if (released || capture.active) return
        val id = ++generation
        capture.start(continuous = true, onSegment = { pcm ->
            val match = runCatching { model.detects(pcm) }.getOrElse { false }
            // Never retain or display incidental speech in the diagnostics.
            matchDiagnostic = if (match) "wake phrase: matched" else "wake phrase: waiting"
            if (match) {
                main.post { if (!released && id == generation) { capture.stop(); chime(); onWake() } }
                true
            } else false
        }, onFailure = {
            L.w("SanaWake", "Local wake audio interrupted; waiting for rearm")
        }, onPrepare = {
            val ok = model.prepare()
            matchDiagnostic = if (ok) "local model: ready" else "local model: unavailable"
            if (!ok) main.post { if (!released && id == generation) unavailable() }
            ok && !released && id == generation
        })
    }
    fun stop() { generation++; capture.stop() }
    fun release() {
        released = true
        stop()
        // Model decode or initialization may still hold the native recognizer lock.
        Thread({ model.release() }, "Sana-release-wake").start()
    }
    private fun chime() {
        runCatching {
            val tone = android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 65)
            tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 100)
            main.postDelayed({ runCatching { tone.release() } }, 200)
        }
    }
    private fun unavailable() {
        if (released) return
        Toast.makeText(context, Strings.of(context, Prefs(context)).getString(R.string.wake_ar_unavailable), Toast.LENGTH_LONG).show()
        onUnavailable()
    }
}
