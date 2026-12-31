package app.phonedive

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/** Only the owner-trained wake phrase is enabled; no bundled branded hotword. */
class WakeWord(context: Context, private val arabic: () -> Boolean, onWake: () -> Unit, onUnavailable: () -> Unit) {
    private val detector = MalakWakeWord(context, onWake, onUnavailable)
    val active get() = detector.active
    val diagnostic get() = detector.diagnostic
    fun start() = detector.start()
    fun stop() = detector.stop()
    fun release() = detector.release()
    fun testPcmFile(path: String): String = "Offline template detector: use the enrollment test."
}

internal object MalakPhrase {
    fun matches(text: String): Boolean = SanaWakeAliases.accepted(text)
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
        val profiles = WakeProfileStore.loadAll(context)
        val id = ++generation
        if (profiles.isEmpty()) { main.post { if (!released && generation == id) unavailable() }; return }
        capture.start(continuous = true, onSegment = { pcm ->
            val template = WakeAcoustics.features(pcm)
            val scores = if (template != null) profiles.mapNotNull { profile ->
                val median = profile.samples.map { WakeAcoustics.distance(template, it) }.sorted().getOrNull(1)
                median?.let { Triple(profile.phrase, it, profile.threshold) }
            } else emptyList()
            // Compare each enrolled phrase independently, not a pooled set of unrelated utterances.
            val best = scores.minByOrNull { it.second / it.third }
            val match = best != null && best.second <= best.third
            matchDiagnostic = if (best == null || !best.second.isFinite()) "—"
                else String.format(java.util.Locale.US, "%s %.2f / %.2f", best.first, best.second, best.third)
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
