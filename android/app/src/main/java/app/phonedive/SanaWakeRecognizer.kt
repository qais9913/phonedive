package app.phonedive

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig

/**
 * Bundled multilingual speech model, forced Arabic for the fixed wake phrase.
 * Only short microphone utterances are processed in RAM; no enrollment, files, cloud or
 * access to the playback stream. The whole utterance must match an allowed wake spelling.
 */
internal class SanaWakeRecognizer(private val context: Context) {
    private var recognizer: OfflineRecognizer? = null
    private var closed = false

    @Synchronized
    fun prepare(): Boolean {
        if (closed) return false
        if (recognizer != null) return true
        return runCatching {
            recognizer = OfflineRecognizer(
                assetManager = context.assets,
                config = OfflineRecognizerConfig(
                    modelConfig = OfflineModelConfig(
                        whisper = OfflineWhisperModelConfig(
                            encoder = "sana-wake/tiny-encoder.int8.onnx",
                            decoder = "sana-wake/tiny-decoder.int8.onnx",
                            language = "ar",
                            task = "transcribe",
                            tailPaddings = 1000
                        ),
                        tokens = "sana-wake/tiny-tokens.txt",
                        numThreads = 2,
                        debug = false
                    )
                )
            )
            true
        }.getOrElse { L.w("SanaWake", "Local model initialization failed"); false }
    }

    @Synchronized
    fun detects(pcm: ShortArray): Boolean {
        val model = recognizer ?: return false
        if (closed || pcm.size !in 3200..48000) return false
        val stream = model.createStream()
        return try {
            stream.acceptWaveform(FloatArray(pcm.size) { pcm[it] / 32768f }, 16000)
            model.decode(stream)
            SanaWakeAliases.recognized(model.getResult(stream).text)
        } finally {
            stream.release()
        }
    }

    @Synchronized
    fun release() {
        closed = true
        runCatching { recognizer?.release() }
        recognizer = null
    }
}
