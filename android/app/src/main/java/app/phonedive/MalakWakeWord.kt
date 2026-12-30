package app.phonedive

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/** Local trained wake phrase, with the original offline Jarvis detector as an explicit alternative. */
class WakeWord(context: Context, private val arabic: () -> Boolean, onWake: () -> Unit, onUnavailable: () -> Unit) {
    private val jarvis = JarvisWakeWord(context, onWake)
    private val malak = MalakWakeWord(context, onWake, onUnavailable)
    val active get() = jarvis.active || malak.active
    val diagnostic get() = if (arabic()) malak.diagnostic else "Hey Jarvis"
    fun start() { if (arabic()) { jarvis.stop(); malak.start() } else { malak.stop(); jarvis.start() } }
    fun stop() { malak.stop(); jarvis.stop() }
    fun release() { malak.release(); jarvis.release() }
    fun testPcmFile(path: String): String = jarvis.testPcmFile(path)
}

internal object MalakPhrase {
    fun matches(text: String): Boolean {
        val normalized = text.replace(Regex("[\\u064B-\\u065F\\u0670\\u0640]"), "")
            .replace(Regex("[أإآٱ]"), "ا").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
        return normalized == "يا ملك" || normalized == "يا ابو ملك"
    }
}

/** No OS language pack or cloud recognizer. Only local acoustic templates enrolled by the owner. */
internal class MalakWakeWord(private val context: Context, private val onWake: () -> Unit, private val onUnavailable: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val capture = WakeAudioCapture(context)
    @Volatile private var generation = 0L
    @Volatile private var released = false
    val active get() = capture.active
    @Volatile private var matchDiagnostic: String = "—"
    val diagnostic: String get() = "$matchDiagnostic / ${capture.diagnostic}"

    fun start() {
        if (released || capture.active) return
        val profile = WakeProfileStore.load(context)
        val id = ++generation
        if (profile == null) { main.post { if (!released && generation == id) unavailable() }; return }
        capture.start(continuous = true, onSegment = { pcm ->
            val template = WakeAcoustics.features(pcm)
            val distances = if (template != null) profile.samples.map { WakeAcoustics.distance(template, it) }.sorted() else emptyList()
            val median = distances.getOrNull(1)
            val match = median != null && median <= profile.threshold
            matchDiagnostic = if (median == null || !median.isFinite()) "—"
                else String.format(java.util.Locale.US, "%.2f / %.2f", median, profile.threshold)
            if (match) {
                main.post { if (!released && id == generation) { capture.stop(); chime(); onWake() } }
                true
            } else false
        }, onFailure = {
            // Temporary microphone contention/silencing is recoverable. The service watchdog
            // will restart this detector as soon as it is safe to do so.
            L.w("MalakWakeWord", "Local wake audio interrupted; waiting for rearm")
        })
    }
    fun stop() { generation++; capture.stop() }
    fun release() { released = true; stop() }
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
