package app.phonedive

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast

/** Keep the upstream offline Jarvis ONNX detector available as an explicit alternative. */
class WakeWord(context: Context, private val arabic: () -> Boolean, onWake: () -> Unit, onUnavailable: () -> Unit) {
    private val jarvis = JarvisWakeWord(context, onWake)
    private val malak = MalakWakeWord(context, onWake, onUnavailable)
    val active get() = jarvis.active || malak.active
    fun start() {
        if (arabic()) { jarvis.stop(); malak.start() } else { malak.stop(); jarvis.start() }
    }
    fun stop() { malak.stop(); jarvis.stop() }
    fun release() { malak.release(); jarvis.release() }
fun testPcmFile(path: String): String = jarvis.testPcmFile(path)
}

internal object MalakPhrase {
    fun matches(text: String): Boolean {
        val normalized = text.replace(Regex("[\\u064B-\\u065F\\u0670\\u0640]"), "")
            .replace(Regex("[أإآٱ]"), "ا").replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
        return normalized == "يا ملك" || normalized == "يا ابو ملك"
    }
}

/** Uses Android's local-only recognizer. Never falls back to a remote recognizer.
 *  Android's speech recognizer is not a dedicated always-on hotword engine; device/language availability and latency vary.
 *  Wake-word recognition consumes short local recognition windows and accepts only a complete exact phrase.
 */
internal class MalakWakeWord(private val context: Context, private val onWake: () -> Unit, private val onUnavailable: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    @Volatile private var listening = false
    @Volatile private var released = false
    private var generation = 0L
    private var failures = 0
    val active get() = listening

    fun start() = onMain {
        if (!released && !listening) {
            listening = true; failures = 0; generation++
            if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) fail()
            else begin(generation)
        }
    }
    fun stop() = onMain { stopInternal() }
    fun release() = onMain { released = true; stopInternal() }
    private fun onMain(action: () -> Unit) { if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post { action() } }
    private fun stopInternal() {
        listening = false; generation++; main.removeCallbacksAndMessages(null)
        recognizer?.let { runCatching { it.cancel(); it.destroy() } }; recognizer = null
    }
    private fun fail() {
        stopInternal()
        Toast.makeText(context, Strings.of(context, Prefs(context)).getString(R.string.wake_ar_unavailable), Toast.LENGTH_LONG).show()
        onUnavailable()
    }
    private fun next(id: Long, wait: Long) {
        if (listening && id == generation) main.postDelayed({ if (listening && id == generation) begin(id) }, wait)
    }
    private fun begin(id: Long) {
        if (!listening || released || id != generation || Build.VERSION.SDK_INT < 31) return
        recognizer?.let { runCatching { it.destroy() } }
        try {
            val sr = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            recognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
                override fun onResults(results: Bundle?) {
                    if (!listening || id != generation || recognizer !== sr) return
                    failures = 0
                    val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (MalakPhrase.matches(phrase)) { stopInternal(); onWake() }
                    else next(id, 250)
                }
                override fun onError(error: Int) {
                    if (!listening || id != generation || recognizer !== sr) return
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> { failures = 0; next(id, 300) }
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> fail()
                        else -> { failures++; if (failures >= 3) fail() else next(id, 1000L * failures) }
                    }
                }
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-JO")
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            sr.startListening(intent)
        } catch (_: Exception) { failures++; if (failures >= 3) fail() else next(id, 1000L * failures) }
    }
}
