package app.phonedive

import kotlin.math.*

/** Small offline acoustic template matcher. Not speaker authentication or speech-to-text. */
internal object WakeAcoustics {
    const val RATE = 16000
    private const val FRAME = 400
    private const val HOP = 160
    private const val FFT = 512
    private const val FILTERS = 24
    const val DIM = 12
    private val window = FloatArray(FRAME) { (0.5 - 0.5 * cos(2.0 * PI * it / (FRAME - 1))).toFloat() }
    private fun mel(hz: Double) = 2595.0 * log10(1.0 + hz / 700.0)
    private fun hz(mel: Double) = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)
    private val bins = IntArray(FILTERS + 2) { ((FFT + 1) * hz(mel(100.0) + (mel(7600.0) - mel(100.0)) * it / (FILTERS + 1)) / RATE).toInt().coerceIn(1, FFT / 2) }
    private val dct = Array(DIM) { k -> FloatArray(FILTERS) { j -> cos(PI * (k + 1) * (j + .5) / FILTERS).toFloat() } }

    fun features(pcm: ShortArray): Array<FloatArray>? {
        if (pcm.size < RATE * .28 || pcm.size > RATE * 3.1) return null
        val energy = sqrt(pcm.sumOf { it.toDouble() * it } / pcm.size)
        if (energy < 100) return null
        val n = 1 + (pcm.size - FRAME) / HOP
        val re = DoubleArray(FFT); val im = DoubleArray(FFT); val logs = FloatArray(FILTERS)
        val feats = Array(n) { index ->
            re.fill(0.0); im.fill(0.0); val off = index * HOP
            for (i in 0 until FRAME) {
                val previous = if (off + i > 0) pcm[off + i - 1].toDouble() else 0.0
                re[i] = (pcm[off + i] - .97 * previous) * window[i]
            }
            fft(re, im)
            for (j in 0 until FILTERS) {
                val l = bins[j]; val m = bins[j+1]; val r = bins[j+2]
                var sum = 0.0
                for (k in l..r) {
                    val weight = if (k <= m) (k-l).toDouble() / (m-l).coerceAtLeast(1) else (r-k).toDouble() / (r-m).coerceAtLeast(1)
                    sum += (re[k]*re[k] + im[k]*im[k]) * weight
                }
                logs[j] = ln(sum.coerceAtLeast(1.0)).toFloat()
            }
            FloatArray(DIM) { k -> (0 until FILTERS).sumOf { j -> (logs[j] * dct[k][j]).toDouble() }.toFloat() }
        }
        // Remove channel / loudness bias per utterance without retaining speech audio.
        for (k in 0 until DIM) {
            val mean = feats.sumOf { it[k].toDouble() } / n
            val std = sqrt(feats.sumOf { (it[k] - mean).pow(2) } / n).coerceAtLeast(.6)
            for (row in feats) row[k] = ((row[k]-mean)/std).toFloat()
        }
        // Downsample by 2, preserving temporal movement while keeping DTW inexpensive.
        return Array((n+1)/2) { i -> feats[i*2] }
    }
    private fun fft(re: DoubleArray, im: DoubleArray) {
        var j = 0
        for (i in 1 until FFT) {
            var bit = FFT shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val rr = re[i]; re[i] = re[j]; re[j] = rr; val ii = im[i]; im[i] = im[j]; im[j] = ii }
        }
        var len = 2
        while (len <= FFT) {
            val a = -2 * PI / len; val wr = cos(a); val wi = sin(a)
            for (i in 0 until FFT step len) {
                var u = 1.0; var v = 0.0
                for (k in 0 until len/2) {
                    val x = i+k; val y = x+len/2
                    val tr = re[y]*u - im[y]*v; val ti = re[y]*v + im[y]*u
                    re[y] = re[x]-tr; im[y] = im[x]-ti; re[x] += tr; im[x] += ti
                    val nu = u*wr-v*wi; v = u*wi+v*wr; u = nu
                }
            }
            len *= 2
        }
    }
    fun distance(a: Array<FloatArray>, b: Array<FloatArray>): Double {
        if (a.isEmpty() || b.isEmpty() || a.size.toDouble()/b.size !in .63..1.59) return Double.POSITIVE_INFINITY
        // Constrained time warping prevents a short incidental word matching a longer phrase.
        var prev = DoubleArray(b.size+1) { Double.POSITIVE_INFINITY }; prev[0] = 0.0
        for (i in 1..a.size) {
            val cur = DoubleArray(b.size+1) { Double.POSITIVE_INFINITY }
            val center = (i.toDouble()*b.size/a.size).roundToInt()
            val band = (max(a.size,b.size)*.24).roundToInt().coerceAtLeast(5)
            for (j in max(1,center-band)..min(b.size,center+band)) {
                var ab = 0.0; var aa = 0.0; var bb = 0.0
                for (k in 0 until DIM) { val x=a[i-1][k].toDouble(); val y=b[j-1][k].toDouble(); ab+=x*y; aa+=x*x; bb+=y*y }
                val d = if (aa*bb < 1e-9) 1.0 else (1.0-ab/sqrt(aa*bb)).coerceIn(0.0,2.0)
                cur[j] = d + min(prev[j-1], min(prev[j]+.12, cur[j-1]+.12))
            }
            prev = cur
        }
        return prev[b.size]/max(a.size,b.size)
    }
    fun calibration(samples: List<Array<FloatArray>>): Double? {
        if (samples.size != 3) return null
        val pairs = listOf(distance(samples[0],samples[1]),distance(samples[0],samples[2]),distance(samples[1],samples[2])).sorted()
        if (!pairs[2].isFinite() || pairs[2] > .56) return null
        return (pairs[1]*1.55+.045).coerceIn(.22,.48)
    }
    fun matches(v: Array<FloatArray>, samples: List<Array<FloatArray>>, threshold: Double): Boolean =
        samples.size == 3 && samples.count { distance(v,it) <= threshold } >= 2
}
