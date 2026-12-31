package app.phonedive

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import kotlin.math.*

/** Captures short speech segments locally. No raw audio is stored or uploaded. */
internal class WakeAudioCapture(private val context: Context) {
    private class Run {
        @Volatile var running = true
        @Volatile var record: AudioRecord? = null
        lateinit var worker: Thread
    }
    @Volatile private var current: Run? = null
    val active get() = current?.running == true
    @Volatile var diagnostic = "mic: idle"
        private set
    @Volatile var clientSilenced = false
        private set

    @Synchronized fun start(continuous: Boolean, onSegment: (ShortArray) -> Boolean, onFailure: () -> Unit, onLevel: (Int) -> Unit = {}, onPrepare: () -> Boolean = { true }) {
        val previous = current
        if (previous?.running == true) return
        // A stopped worker must finish releasing its recorder before a replacement can acquire it.
        if (previous != null && previous.worker.isAlive) {
            runCatching { previous.worker.join(800) }
            if (previous.worker.isAlive) { onFailure(); return }
        }
        val run = Run()
        clientSilenced = false
        diagnostic = "mic: starting"
        run.worker = Thread({
            try { if (onPrepare() && run.running) capture(run, continuous, onSegment, onFailure, onLevel) }
            finally { run.running = false }
        }, "Malak-local-wake")
        current = run
        run.worker.start()
    }
    @Synchronized fun stop() {
        val run = current ?: return
        run.running = false
        runCatching { run.record?.stop() }
        if (run.worker !== Thread.currentThread()) runCatching { run.worker.join(800) }
    }
    @SuppressLint("MissingPermission")
    private fun capture(run: Run, continuous: Boolean, onSegment: (ShortArray) -> Boolean, onFailure: () -> Unit, onLevel: (Int) -> Unit) {
        var local: AudioRecord? = null
        var isolation: MicIsolation? = null
        var failed = false
        try {
            val rate=WakeAcoustics.RATE; val block=320
            val minimum=AudioRecord.getMinBufferSize(rate,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)
            require(minimum>0)
            val rec=AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,rate,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,max(minimum,block*12))
            local=rec; run.record=rec
            require(rec.state==AudioRecord.STATE_INITIALIZED)
            // Train and listen using the same built-in mic where Android supports routing it.
            runCatching {
                val mic = context.getSystemService(AudioManager::class.java)
                    .getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
                if (mic != null) rec.setPreferredDevice(mic)
            }
            if (!run.running) return
            isolation = MicIsolation(context, rec, Prefs(context).isolateVoice)
            rec.startRecording(); require(rec.recordingState==AudioRecord.RECORDSTATE_RECORDING)
            val start=SystemClock.elapsedRealtime(); val frame=ShortArray(block); val prefix=ArrayDeque<ShortArray>()
            var silenceChecks=0; var nextRouteCheck=0L
            val segment=ArrayList<ShortArray>(); var noise=20.0; var voice=false; var quiet=0; var voiced=0; var onset=0; var zeroFrames=0; var levelFrame=0
            while (run.running) {
                val now = SystemClock.elapsedRealtime()
                if (now >= nextRouteCheck) {
                    nextRouteCheck = now + 500
                    runCatching {
                        val config = rec.activeRecordingConfiguration
                        clientSilenced = config?.isClientSilenced == true
                        val device = config?.audioDevice ?: rec.routedDevice
                        val route = when (device?.type) {
                            AudioDeviceInfo.TYPE_BUILTIN_MIC -> "built-in"
                            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET -> "bluetooth"
                            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET -> "headset"
                            null -> "unknown"
                            else -> "other"
                        }
                        diagnostic = "mic: ${if (clientSilenced) "silenced" else "active"} / route: $route"
                        silenceChecks = if (clientSilenced) silenceChecks + 1 else 0
                    }
                    if (silenceChecks >= 4) { failed = true; break }
                }
                if (!continuous && now-start>12000) { failed=true; break }
                var count=0
                while (run.running && count<block) { val n=rec.read(frame,count,block-count); if(n<=0) break; count+=n }
                if (!run.running) break
                if (count != block) { failed=true; break }
                val rms=sqrt(frame.sumOf { it.toDouble()*it }/block)
                // Android or another recorder can silence a technically active AudioRecord.
                // Restart capture on sustained exact-zero frames, not normal quiet audio.
                zeroFrames = if (rms == 0.0) zeroFrames + 1 else 0
                if (zeroFrames >= 200) { diagnostic = "mic: no signal"; failed=true; break }
                if (++levelFrame % 5 == 0) onLevel((20 * log10(rms.coerceAtLeast(1.0))).toInt().coerceIn(0,90))
                val speech=rms>max(40.0,noise*2.15)
                if (!voice) {
                    prefix.addLast(frame.copyOf()); while(prefix.size>5) prefix.removeFirst()
                    if (speech) onset++ else { onset=0; noise=(noise*.96+rms*.04).coerceIn(12.0,1000.0) }
                    if(onset>=2) { voice=true; segment.addAll(prefix); prefix.clear(); quiet=0; voiced=2 }
                } else {
                    segment.add(frame.copyOf())
                    if(speech){quiet=0;voiced++} else quiet++
                    if(quiet>=12 || segment.size>=150) {
                        val ended=quiet>=12; val take=(segment.size-quiet+2).coerceIn(0,segment.size)
                        if(ended && voiced>=7 && take>=10 && take<=143) {
                            val pcm=ShortArray(take*block)
                            for(i in 0 until take) segment[i].copyInto(pcm,i*block)
                            if(onSegment(pcm) || !continuous) break
                        }
                        // A transient click or breath is not a failed enrollment. Keep listening
                        // until there is an actual speech segment or the timeout expires.
                        segment.clear(); prefix.clear(); voice=false; onset=0; quiet=0; voiced=0
                    }
                }
            }
        } catch (_: Exception) { failed=run.running }
        finally {
            runCatching { local?.stop() }; runCatching { local?.release() }; isolation?.release()
            run.record = null
            val notify = failed && run.running && current === run
            run.running = false
            if (notify) onFailure()
        }
    }
}
