package fr.pedalamp.audio

import java.io.File
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/** Des cordes attaquées ensemble. [notes] : numéros MIDI, du grave à l'aigu. */
data class Struck(val at: Float, val end: Float, val notes: List<Int>, val played: Played?)

data class Transcription(val events: List<Struck>, val tempo: Int?, val key: Key?)

/** Relit une prise à tête reposée : chaque attaque, puis les cordes qu'elle a fait sonner. */
object Transcriber {
    const val MAX_SECONDS = 600
    private const val WINDOW = 8192
    private const val FLUX = 512
    private const val HOP = 120
    private const val SILENCE = 0.004
    private val OVERTONES = setOf(0, 7, 12, 19, 24, 28, 31)

    fun transcribe(wav: File, progress: (Float) -> Unit = {}): Transcription {
        val (x, rate) = WavReader.mono(wav, 12_000, MAX_SECONDS)
        return transcribe(x, rate, progress)
    }

    internal fun transcribe(sound: FloatArray, rate: Double, progress: (Float) -> Unit = {}): Transcription {
        // Un peu de silence devant : une prise peut commencer en pleine attaque.
        val pad = (rate * 0.1).toInt()
        val x = FloatArray(sound.size + pad); sound.copyInto(x, pad)
        // Tonalité et tempo : l'analyse en direct, passée sur toute la prise.
        val live = MusicAnalyzer(rate.toInt())
        val tempos = HashMap<Int, Int>()
        val step = rate.toInt() / 2
        for (i in x.indices step step) {
            val n = minOf(step, x.size - i)
            live.feed(x.copyOfRange(i, i + n), n)
            live.result.tempo?.let { tempos.merge(it, 1, Int::plus) }
            progress(0.4f * i / x.size)
        }
        val on = onsets(x, rate)
        progress(0.5f)
        val out = ArrayList<Struck>()
        val spectrum = Spectrum(WINDOW)
        val finder = NoteFinder()
        val before = DoubleArray(WINDOW / 2)
        val fresh = DoubleArray(WINDOW / 2)
        val near = (rate * 0.04).toInt()
        val hz = rate / WINDOW
        for ((k, a) in on.withIndex()) {
            val next = on.getOrElse(k + 1) { x.size }
            // On saute le bruit du médiator, sauf si la note est très brève.
            val skip = if (next - a > rate * 0.12) (rate * 0.02).toInt() else 0
            val len = minOf(next - a - skip, WINDOW)
            if (len < rate * 0.035) continue
            val prev = if (k == 0) 0 else on[k - 1]
            val back = minOf(len, a - prev, a)
            if (back > rate * 0.03) { spectrum.computeShort(x, a - back, back); spectrum.mag.copyInto(before) } else before.fill(0.0)
            spectrum.computeShort(x, a + skip, len)
            if (rms(x, a + skip, len) < SILENCE) continue
            // Une corde qui résonne encore n'a pas été rejouée : on retire du spectre ce qui sonnait déjà.
            val now = spectrum.mag
            val w = max(2, WINDOW / len)
            for (i in fresh.indices) {
                var old = 0.0
                for (j in (i - w).coerceAtLeast(0)..(i + w).coerceAtMost(before.size - 1)) old = max(old, before[j])
                fresh[i] = max(0.0, now[i] - old)
            }
            val jump = rms(x, a, near) / (rms(x, (a - near).coerceAtLeast(0), near) + 1e-6)
            val clear = fresh.max() > 0.2 * now.max() && finder.find(fresh, hz)
            if (!clear && jump < 1.15) continue           // fausse attaque : la note d'avant continue
            fun strong(): List<Int> { val top = finder.notes.max(); return finder.notes.indices.filter { finder.notes[it] > top * 0.2 } }
            var struck = if (clear) strong() else emptyList()
            // Dans un arpège, les cordes déjà jouées faiblissent : seules celles qui montent comptent.
            if (struck.size > 1 && back > near) struck.filter { growth(now, before, it, hz, 1) > 1.0 }.let { if (it.isNotEmpty()) struck = it }
            // Au moins trois cordes d'un coup : l'accord entier vient d'être gratté.
            val strum = struck.size >= 3
            if (strum || !clear) { if (!finder.find(now, hz)) continue; struck = strong() }
            if (!clear) {
                // Corde rejouée au même niveau : c'est celle qui a faibli le moins, les autres s'éteignent.
                val g = struck.associateWith { growth(now, before, it, hz, 5) }
                val best = g.values.max()
                val again = struck.filter { g.getValue(it) > best * 0.88 }
                if (again.size < 3) struck = again
            } else if (!strum) {
                // Une note répétée laisse un reste d'harmoniques qu'on prendrait pour une note plus aiguë.
                val last = out.lastOrNull()?.notes.orEmpty().map { it - NoteFinder.LOW }.filter { it in finder.notes.indices }
                val again = last.firstOrNull { n -> struck.all { it - n in OVERTONES } && growth(now, before, n, hz, 1) > 0.95 }
                if (again != null) { struck = listOf(again); finder.notes[again] = finder.notes.max() }
            }
            for (i in finder.notes.indices) if (i !in struck) finder.notes[i] = 0.0
            val played = finder.classify()
            val notes = if (played is Played.Note) listOf(played.midi)
                else struck.sortedByDescending { finder.notes[it] }.take(6).map { it + NoteFinder.LOW }.sorted()
            out.lastOrNull()?.let { if (it.end * rate > a) out[out.lastIndex] = it.copy(end = (a / rate).toFloat()) }
            out += Struck((a / rate).toFloat(), (fadeOut(x, a, rate) / rate).toFloat(), notes, played)
            progress(0.5f + 0.5f * k / on.size)
        }
        progress(1f)
        val shift = (pad / rate).toFloat()
        return Transcription(out.map { it.copy(at = (it.at - shift).coerceAtLeast(0f), end = it.end - shift) }, tempos.maxByOrNull { it.value }?.key, live.result.key)
    }

    private fun rms(x: FloatArray, from: Int, n: Int): Double {
        var e = 0.0
        val to = minOf(from + n, x.size)
        for (i in from until to) e += x[i] * x[i]
        return if (to > from) sqrt(e / (to - from)) else 0.0
    }

    private fun fadeOut(x: FloatArray, a: Int, rate: Double): Int {
        val w = (rate * 0.04).toInt()
        var i = a; var peak = 0.0
        while (i + w <= x.size) {
            val v = rms(x, i, w)
            peak = max(peak, v)
            if (i > a + 2 * w && v < max(SILENCE, peak * 0.06)) return i
            i += w
        }
        return x.size
    }

    /** Évolution médiane des [count] premières harmoniques d'une note. */
    private fun growth(now: DoubleArray, before: DoubleArray, note: Int, hz: Double, count: Int): Double {
        val f = 440 * 2.0.pow((note + NoteFinder.LOW - 69) / 12.0)
        fun near(m: DoubleArray, h: Int): Double {
            var v = 0.0
            for (i in (h * f * 0.985 / hz).toInt()..minOf((h * f * 1.015 / hz).toInt() + 1, m.size - 1)) v = max(v, m[i])
            return v
        }
        val a = (1..count).map { near(now, it) }
        val floor = a.max() * 0.05
        val r = a.indices.filter { a[it] > floor }.map { a[it] / (near(before, it + 1) + 1e-6) }.sorted()
        return if (r.isEmpty()) 0.0 else r[r.size / 2]
    }

    /** Instants (en échantillons) où l'énergie d'une partie du spectre monte d'un coup. */
    private fun onsets(x: FloatArray, rate: Double): List<Int> {
        val frames = (x.size - FLUX) / HOP
        if (frames < 3) return emptyList()
        val s = Spectrum(FLUX)
        val hist = Array(3) { DoubleArray(FLUX / 2) { -4.0 } }
        val flux = DoubleArray(frames)
        for (f in 0 until frames) {
            s.computeShort(x, f * HOP, FLUX)
            val old = hist[f % 3]                         // trois trames plus tôt : une attaque s'étale un peu
            var sum = 0.0
            for (b in 2 until 200) {
                val v = max(log10(s.mag[b] + 1e-9), -3.3)
                if (f >= 3) sum += max(0.0, v - max(old[b], -3.3))
                old[b] = v
            }
            flux[f] = sum / 198
        }
        val out = ArrayList<Int>()
        val gap = (rate * 0.07 / HOP).toInt()
        val sorted = flux.sortedArray()
        val strong = sorted[(sorted.size * 0.99).toInt().coerceAtMost(sorted.size - 1)]
        var last = -gap
        for (f in 0 until frames) {
            val lo = (f - 4).coerceAtLeast(0); val hi = (f + 4).coerceAtMost(frames - 1)
            if ((lo..hi).any { flux[it] > flux[f] || (flux[it] == flux[f] && it < f) }) continue
            val from = (f - 25).coerceAtLeast(0); val to = (f + 25).coerceAtMost(frames - 1)
            val local = (from..to).map { flux[it] }.sorted()
            if (flux[f] < max(0.07, max(local[local.size / 2] * 2.2, strong * 0.12))) continue
            // Le sommet du flux arrive quand l'attaque emplit la fenêtre.
            if (f - last < gap) continue
            last = f
            out += (f * HOP + FLUX / 2).coerceAtMost(x.size - 1)
        }
        return out
    }
}

object WavReader {
    /** Son mono d'une prise, ramené à [target] Hz environ, et sa fréquence exacte. */
    fun mono(file: File, target: Int, maxSeconds: Int): Pair<FloatArray, Double> = file.inputStream().buffered(1 shl 16).use { s ->
        val h = ByteArray(WavWriter.HEADER)
        java.io.DataInputStream(s).readFully(h)
        val b = java.nio.ByteBuffer.wrap(h).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val channels = b.getShort(22).toInt(); val rate = b.getInt(24)
        require(channels in 1..2 && rate > 0) { "fichier illisible" }
        val factor = (rate / target).coerceAtLeast(1)
        val dec = Decimator(factor)
        val frames = minOf((file.length() - h.size) / (2 * channels), maxSeconds.toLong() * rate)
        val out = FloatArray((frames / factor).toInt())
        val buf = ByteArray(8192 * 2 * channels)
        var n = 0
        while (n < out.size) {
            val got = s.readNBytesCompat(buf)
            if (got <= 0) break
            var i = 0
            while (i + 2 * channels <= got && n < out.size) {
                var v = 0
                repeat(channels) { v += (buf[i].toInt() and 255) or (buf[i + 1].toInt() shl 8); i += 2 }
                dec.push(v / (32768f * channels))?.let { out[n++] = it }
            }
        }
        out to rate / factor.toDouble()
    }

    private fun java.io.InputStream.readNBytesCompat(b: ByteArray): Int {
        var n = 0
        while (n < b.size) { val r = read(b, n, b.size - n); if (r < 0) break; n += r }
        return n
    }
}
