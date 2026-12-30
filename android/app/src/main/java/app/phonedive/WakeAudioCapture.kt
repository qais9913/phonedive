package app.phonedive

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import kotlin.math.*

/** Captures short speech segments locally. No raw audio is stored or uploaded. */
internal class WakeAudioCapture {
    @Volatile private var running = false
    @Volatile private var record: AudioRecord? = null
    private var thread: Thread? = null
    val active get() = running

    @Synchronized fun start(continuous: Boolean, onSegment: (ShortArray) -> Boolean, onFailure: () -> Unit) {
        if (running) return
        running = true
        thread = Thread({ capture(continuous, onSegment, onFailure) }, "Malak-local-wake").apply { start() }
    }
    @Synchronized fun stop() {
        running = false
        runCatching { record?.stop() }
        val worker = thread
        if (worker != null && worker !== Thread.currentThread()) runCatching { worker.join(700) }
        thread = null
    }
    @SuppressLint("MissingPermission")
    private fun capture(continuous: Boolean, onSegment: (ShortArray) -> Boolean, onFailure: () -> Unit) {
        var local: AudioRecord? = null
        var failed = false
        try {
            val rate=WakeAcoustics.RATE; val block=320
            val minimum=AudioRecord.getMinBufferSize(rate,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)
            require(minimum>0)
            val rec=AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,rate,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,max(minimum,block*12))
            local=rec; record=rec
            require(rec.state==AudioRecord.STATE_INITIALIZED)
            if (!running) return
            rec.startRecording(); require(rec.recordingState==AudioRecord.RECORDSTATE_RECORDING)
            val start=SystemClock.elapsedRealtime(); val frame=ShortArray(block); val prefix=ArrayDeque<ShortArray>()
            val segment=ArrayList<ShortArray>(); var noise=75.0; var voice=false; var quiet=0; var voiced=0; var onset=0
            while (running) {
                if (!continuous && SystemClock.elapsedRealtime()-start>9000) { failed=true; break }
                var count=0
                while (running && count<block) { val n=rec.read(frame,count,block-count); if(n<=0) break; count+=n }
                if (!running) break
                if (count != block) { failed=true; break }
                val rms=sqrt(frame.sumOf { it.toDouble()*it }/block)
                val speech=rms>max(145.0,noise*2.6)
                if (!voice) {
                    prefix.addLast(frame.copyOf()); while(prefix.size>5) prefix.removeFirst()
                    if (speech) onset++ else { onset=0; noise=(noise*.96+rms*.04).coerceIn(35.0,1000.0) }
                    if(onset>=2) { voice=true; segment.addAll(prefix); prefix.clear(); quiet=0; voiced=2 }
                } else {
                    segment.add(frame.copyOf())
                    if(speech){quiet=0;voiced++} else quiet++
                    if(quiet>=12 || segment.size>=150) {
                        val ended=quiet>=12; val take=(segment.size-quiet+2).coerceIn(0,segment.size)
                        if(ended && voiced>=12 && take>=16 && take<=143) {
                            val pcm=ShortArray(take*block)
                            for(i in 0 until take) segment[i].copyInto(pcm,i*block)
                            if(onSegment(pcm) || !continuous) break
                        } else if(!continuous) { failed=true; break }
                        segment.clear(); prefix.clear(); voice=false; onset=0; quiet=0; voiced=0
                    }
                }
            }
        } catch (_: Exception) { failed=running }
        finally { runCatching { local?.stop() }; runCatching { local?.release() }; if(record===local) record=null; val notify=failed&&running; running=false; if(notify) onFailure() }
    }
}
