package fr.pedalamp

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/** Cordes de synthèse : harmoniques décroissantes, léger désaccord, bruit d'attaque, saturation au choix. */
object Guitar {
    const val SR = 48_000
    private const val sr = SR
    private val open = intArrayOf(40, 45, 50, 55, 59, 64)

    fun strum(frets: String, seconds: Double, drive: Double = 0.0, seed: Int = 1): FloatArray =
        pluck(frets.mapIndexedNotNull { i, c -> if (c == 'x') null else open[i] + c.digitToInt(16) }, seconds, drive, seed)

    fun pluck(notes: List<Int>, seconds: Double, drive: Double = 0.0, seed: Int = 1): FloatArray {
        val r = Random(seed)
        val out = DoubleArray((seconds * sr).toInt())
        notes.forEachIndexed { k, m ->
            val f = 440 * 2.0.pow((m - 69 + r.nextDouble(-0.08, 0.08)) / 12)
            val delay = (k * 0.008 * sr).toInt()
            for (h in 1..14) {
                val fh = h * f * (1 + 0.00005 * h * h); if (fh > 9000) break
                val a = r.nextDouble(0.5, 1.2) / h.toDouble().pow(1.1); val p = r.nextDouble(0.0, 2 * PI)
                for (i in delay until out.size) { val t = (i - delay) / sr.toDouble(); out[i] += a * exp(-t * (0.6 + 0.25 * h)) * sin(2 * PI * fh * t + p) }
            }
        }
        val g = 0.25 / notes.size.coerceAtLeast(1).toDouble().pow(0.5)
        return FloatArray(out.size) { i ->
            val pick = if (i < sr / 100) r.nextDouble(-0.1, 0.1) else 0.0
            var v = out[i] * g + pick + r.nextDouble(-0.002, 0.002)
            if (drive > 0) v = tanh(v * drive) * 0.4
            v.toFloat()
        }
    }

}
