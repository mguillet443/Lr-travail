package fr.pedalamp.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Transformée de Fourier (taille puissance de deux) avec fenêtre de Hann, réutilisable sans allocation. */
class Spectrum(val size: Int) {
    private val re = DoubleArray(size)
    private val im = DoubleArray(size)
    private val window = DoubleArray(size) { 0.5 - 0.5 * cos(2 * PI * it / size) }
    private val cosT = DoubleArray(size / 2) { cos(2 * PI * it / size) }
    private val sinT = DoubleArray(size / 2) { sin(2 * PI * it / size) }
    val mag = DoubleArray(size / 2)

    init { require(size.countOneBits() == 1) }

    /** Amplitudes de [x], lu comme un tampon circulaire dont le plus ancien échantillon est en [start]. */
    fun compute(x: FloatArray, start: Int) {
        for (i in 0 until size) { re[i] = x[(start + i) % x.size] * window[i]; im[i] = 0.0 }
        transform(size)
    }

    /** Amplitudes de [length] échantillons à partir de [start], complétés par des zéros. */
    fun computeShort(x: FloatArray, start: Int, length: Int) {
        val n = minOf(length, size, x.size - start)
        re.fill(0.0); im.fill(0.0)
        for (i in 0 until n) re[i] = x[start + i] * (0.5 - 0.5 * cos(2 * PI * i / n))
        transform(n)
    }

    private fun transform(length: Int) {
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t }
        }
        var len = 2
        while (len <= size) {
            val half = len / 2; val step = size / len
            var i = 0
            while (i < size) {
                for (k in 0 until half) {
                    val c = cosT[k * step]; val s = -sinT[k * step]
                    val a = i + k; val b = a + half
                    val tr = re[b] * c - im[b] * s; val ti = re[b] * s + im[b] * c
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                }
                i += len
            }
            len = len shl 1
        }
        for (i in mag.indices) mag[i] = sqrt(re[i] * re[i] + im[i] * im[i]) * 4 / length
    }
}

/** Divise la fréquence d'échantillonnage par [factor], après un filtre passe-bas. */
class Decimator(private val factor: Int) {
    private val taps = 16 * factor + 1
    private val h = DoubleArray(taps).also { h ->
        val fc = 0.42 / factor
        for (i in h.indices) {
            val n = i - (taps - 1) / 2.0
            h[i] = (if (n == 0.0) 2 * fc else sin(2 * PI * fc * n) / (PI * n)) * (0.54 - 0.46 * cos(2 * PI * i / (taps - 1)))
        }
        val s = h.sum(); for (i in h.indices) h[i] /= s
    }
    private val line = FloatArray(taps)
    private var at = 0
    private var phase = 0

    inline fun feed(x: FloatArray, n: Int, out: (Float) -> Unit) { for (i in 0 until n) push(x[i])?.let(out) }

    fun push(v: Float): Float? {
        line[at] = v
        at = (at + 1) % taps
        phase = (phase + 1) % factor
        if (phase != 0) return null
        var s = 0.0
        for (i in 0 until taps) s += h[i] * line[(at + i) % taps]
        return s.toFloat()
    }
}
