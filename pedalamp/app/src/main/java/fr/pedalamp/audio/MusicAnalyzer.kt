package fr.pedalamp.audio

import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

private val PITCH = listOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")
private val PITCH_FR = listOf("Do", "Do♯", "Ré", "Ré♯", "Mi", "Fa", "Fa♯", "Sol", "Sol♯", "La", "La♯", "Si")

/** Ce qu'on joue à un instant : une note seule ou un accord. */
sealed interface Played {
    val label: String
    val french: String

    data class Note(val midi: Int) : Played {
        override val label get() = PITCH[midi.mod(12)] + (midi / 12 - 1)
        override val french get() = PITCH_FR[midi.mod(12)]
    }

    data class Chord(val root: Int, val type: ChordType) : Played {
        override val label get() = PITCH[root] + type.suffix
        override val french get() = PITCH_FR[root] + " " + type.french

        companion object {
            fun parse(label: String): Chord? {
                for (root in PITCH.indices.sortedByDescending { PITCH[it].length }) if (label.startsWith(PITCH[root]))
                    return ChordType.entries.firstOrNull { it.suffix == label.removePrefix(PITCH[root]) }?.let { Chord(root, it) }
                return null
            }
        }
    }
}

/** [cost] freine les accords rares : à vraisemblance égale, le plus simple gagne. */
enum class ChordType(val suffix: String, val french: String, val steps: List<Int>, val cost: Double) {
    MAJOR("", "majeur", listOf(0, 4, 7), 0.0),
    MINOR("m", "mineur", listOf(0, 3, 7), 0.0),
    POWER("5", "quinte", listOf(0, 7), 0.0),
    SEVENTH("7", "septième", listOf(0, 4, 7, 10), 0.02),
    MINOR7("m7", "mineur septième", listOf(0, 3, 7, 10), 0.02),
    MAJOR7("maj7", "majeur septième", listOf(0, 4, 7, 11), 0.02),
    SUS4("sus4", "quarte suspendue", listOf(0, 5, 7), 0.02),
    SUS2("sus2", "seconde suspendue", listOf(0, 2, 7), 0.03),
    DIM("dim", "diminué", listOf(0, 3, 6), 0.03)
}

data class Key(val root: Int, val minor: Boolean) {
    val french get() = PITCH_FR[root] + if (minor) " mineur" else " majeur"
    val label get() = PITCH[root] + if (minor) "m" else ""
}

/** Un accord ou une note tenue, à partir de [at] secondes. */
data class Moment(val at: Float, val played: Played)

data class Analysis(
    val now: Played? = null,
    val history: List<Moment> = emptyList(),
    val key: Key? = null,
    /** Battements par minute, null tant que rien de régulier n'est entendu. */
    val tempo: Int? = null
)

/**
 * Reconnaît notes, accords, tonalité et tempo à partir du son, sans réseau.
 *
 * Une corde produit sa note et toute une série d'harmoniques, qui font croire à d'autres notes. Le spectre est
 * donc expliqué comme une somme de cordes complètes (factorisation positive) avant de chercher l'accord.
 */
class MusicAnalyzer(sampleRate: Int = 48_000) {
    private val factor = (sampleRate / 12_000).coerceAtLeast(1)
    private val rate = sampleRate / factor.toDouble()
    private val decimator = Decimator(factor)
    private val ring = FloatArray(WINDOW)
    private var at = 0
    private var total = 0L
    private val spectrum = Spectrum(WINDOW)

    private val finder = NoteFinder()
    private val chroma get() = finder.chroma

    private var candidate: Played? = null
    private var streak = 0
    private var silent = 0
    private val weights = DoubleArray(12)          // durée cumulée de chaque note, pour la tonalité
    private val tempo = TempoTracker(rate)

    var result = Analysis()
        private set

    /** Ajoute [n] échantillons mono (-1..1). Vrai si [result] a changé. */
    fun feed(x: FloatArray, n: Int): Boolean {
        val before = result
        decimator.feed(x, n) { v ->
            ring[at] = v; at = (at + 1) % WINDOW; total++
            tempo.push(v)
            if (total % HOP == 0L) step()
        }
        return result != before
    }

    private fun step() {
        // Le niveau récent seulement : la fin d'une note ne doit pas masquer un silence.
        var e = 0.0
        for (i in 0 until HOP) { val v = ring[(at - 1 - i).mod(WINDOW)]; e += v * v }
        val level = sqrt(e / HOP)
        val heard = if (level < SILENCE || total < WINDOW / 2) null else recognise()
        val bpm = tempo.estimate()
        if (heard == null) {
            streak = 0; candidate = null
            if (++silent >= 3) result = result.copy(now = null, tempo = bpm ?: result.tempo)
            return
        }
        silent = 0
        for (i in 0 until 12) weights[i] = weights[i] * 0.997 + chroma[i]
        streak = if (heard == candidate) streak + 1 else 1
        candidate = heard
        // Deux trames d'accord avant d'afficher : l'attaque d'un accord passe par des notes isolées.
        if (streak < CONFIRM) { result = result.copy(tempo = bpm ?: result.tempo); return }
        val time = ((total - (WINDOW / 2 + HOP * (CONFIRM - 1))).coerceAtLeast(0) / rate).toFloat()
        val h = result.history
        result = Analysis(
            now = heard,
            history = if (h.lastOrNull()?.played == heard) h else (h + Moment(time, heard)).takeLast(MAX_HISTORY),
            key = if (h.size >= 2) key() else result.key,
            tempo = bpm ?: result.tempo
        )
    }

    private fun recognise(): Played? {
        spectrum.compute(ring, at)
        return if (finder.find(spectrum.mag, rate / WINDOW)) finder.classify() else null
    }

    /** Profils de Krumhansl-Kessler : la gamme qui ressemble le plus aux notes entendues. */
    private fun key(): Key? {
        // Une gamme majeure et sa relative mineure ont les mêmes notes : l'accord de départ les départage.
        val first = result.history.firstNotNullOfOrNull { it.played as? Played.Chord }
        var best: Key? = null; var top = 0.5
        for (minor in listOf(false, true)) for (root in 0 until 12) {
            val p = if (minor) MINOR else MAJOR
            var c = correlation(DoubleArray(12) { weights[(it + root) % 12] }, p)
            if (first != null && first.root == root && minor == (3 in first.type.steps)) c += 0.12
            if (c > top) { top = c; best = Key(root, minor) }
        }
        return best
    }

    private companion object {
        const val WINDOW = 8192          // 0,68 s : assez long pour séparer les notes graves
        const val HOP = 2048             // 0,17 s
        const val CONFIRM = 2
        const val SILENCE = 0.004
        const val MAX_HISTORY = 2000

        val MAJOR = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
        val MINOR = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)

        fun correlation(a: DoubleArray, b: DoubleArray): Double {
            val ma = a.average(); val mb = b.average()
            var ab = 0.0; var aa = 0.0; var bb = 0.0
            for (i in a.indices) { val x = a[i] - ma; val y = b[i] - mb; ab += x * y; aa += x * x; bb += y * y }
            return if (aa <= 0 || bb <= 0) 0.0 else ab / sqrt(aa * bb)
        }
    }
}

/** Explique un spectre comme une somme de cordes complètes, chacune avec ses harmoniques. */
internal class NoteFinder {
    private val seen = DoubleArray(BINS)
    /** Force de chaque note, à partir de [LOW]. */
    val notes = DoubleArray(NOTES)
    val chroma = DoubleArray(12)

    fun find(m: DoubleArray, hz: Double): Boolean {
        seen.fill(0.0)
        var peak = 0.0
        // Seuls les sommets du spectre comptent, placés à leur fréquence exacte.
        for (i in 2 until m.size - 2) {
            if (m[i] <= m[i - 1] || m[i] < m[i + 1]) continue
            val d = m[i - 1] - 2 * m[i] + m[i + 1]
            val f = (i + if (d != 0.0) 0.5 * (m[i - 1] - m[i + 1]) / d else 0.0) * hz
            if (f < 70 || f > 2600) continue
            val bin = (69 + 12 * log2(f / 440)).roundToInt() - LOW
            if (bin in 0 until BINS) { val v = sqrt(m[i]); if (v > seen[bin]) seen[bin] = v; peak = max(peak, v) }
        }
        if (peak <= 0) return false
        for (i in seen.indices) seen[i] = if (seen[i] < peak * 0.12) 0.0 else seen[i] / peak

        notes.fill(1.0)
        repeat(40) {
            for (n in 0 until NOTES) {
                var up = 0.0; var down = 0.0
                val t = TEMPLATES[n]
                for ((k, b) in t.bins.withIndex()) {
                    var y = 1e-9
                    for (c in COVER[b]) y += notes[c.note] * c.gain
                    up += t.gains[k] * seen[b] / y; down += t.gains[k]
                }
                notes[n] *= up / (down + SPARSE)
            }
        }
        val top = notes.max()
        return top > 0
    }

    /** Accord ou note que forment les notes trouvées. Null si rien de net. */
    fun classify(): Played? {
        val top = notes.max()
        if (top <= 0) return null
        chroma.fill(0.0)
        for (n in 0 until NOTES) if (notes[n] > top * 0.15) chroma[(n + LOW).mod(12)] += notes[n]
        val sum = chroma.sum()
        for (i in 0 until 12) chroma[i] /= sum

        val lowest = (0 until NOTES).first { notes[it] > top * 0.35 } + LOW
        if (chroma.max() > 0.78) {
            val pc = chroma.indices.maxBy { chroma[it] }
            return Played.Note((0 until NOTES).first { (it + LOW).mod(12) == pc && notes[it] > top * 0.35 } + LOW)
        }
        val norm = sqrt(chroma.sumOf { it * it })
        var best: Played.Chord? = null; var score = 0.0
        for (root in 0 until 12) for (type in ChordType.entries) {
            var dot = 0.0
            for (s in type.steps) dot += chroma[(root + s) % 12]
            var c = dot / (norm * sqrt(type.steps.size.toDouble())) - type.cost
            if (lowest.mod(12) == root) c += 0.04          // la basse donne souvent la fondamentale
            if (c > score) { score = c; best = Played.Chord(root, type) }
        }
        return best.takeIf { score > 0.72 }
    }

    private class Template(val bins: IntArray, val gains: DoubleArray)
    private class Cover(val note: Int, val gain: Double)

    companion object {
        const val SPARSE = 0.15
        const val LOW = 38               // ré grave (accordage en drop D)
        const val NOTES = 48             // jusqu'à la case 21 de la corde aiguë
        const val BINS = 64

        private val TEMPLATES = List(NOTES) { n ->
            val b = ArrayList<Int>(); val g = ArrayList<Double>()
            for (h in 1..10) {
                val bin = n + (12 * log2(h.toDouble())).roundToInt()
                if (bin < BINS) { b += bin; g += 0.8.pow(h - 1) }
            }
            Template(b.toIntArray(), g.toDoubleArray())
        }
        private val COVER = List(BINS) { b -> TEMPLATES.flatMapIndexed { n, t -> t.bins.indices.filter { t.bins[it] == b }.map { Cover(n, t.gains[it]) } } }
    }
}

/** Tempo d'après la régularité des attaques sur les douze dernières secondes. */
private class TempoTracker(rate: Double) {
    private val frame = (rate / FPS).roundToInt()
    private val fps = rate / frame
    private val onsets = DoubleArray((12 * fps).toInt())
    private var count = 0
    private var acc = 0.0; private var n = 0; private var last = 0.0; private var prev = 0f

    fun push(v: Float) {
        val d = v - prev; prev = v                // les aigus marquent mieux l'attaque du médiator
        acc += d * d
        if (++n < frame) return
        val db = 10 * kotlin.math.log10(acc / n + 1e-7)
        onsets[count++ % onsets.size] = max(0.0, db - last)
        last = db; acc = 0.0; n = 0
    }

    fun estimate(): Int? {
        val size = minOf(count, onsets.size)
        if (size < 5 * fps) return null
        val raw = DoubleArray(size) { onsets[(count - size + it) % onsets.size] }
        // Léger lissage, puis autocorrélation.
        val x = DoubleArray(size) { i -> (raw.getOrElse(i - 1) { 0.0 } + 2 * raw[i] + raw.getOrElse(i + 1) { 0.0 }) / 4 }
        val mean = x.average(); for (i in x.indices) x[i] -= mean
        val zero = x.sumOf { it * it } / size
        if (zero < 0.05) return null
        fun ac(lag: Int): Double { var s = 0.0; for (i in lag until size) s += x[i] * x[i - lag]; return s / (size - lag) / zero }
        var best = 0; var score = 0.0
        val lo = (fps * 60 / 190).toInt(); val hi = (fps * 60 / 55).toInt()
        val c = DoubleArray(hi + 2) { if (it >= lo - 1) ac(it) else 0.0 }
        for (lag in lo..hi) {
            val bpm = 60 * fps / lag
            val s = c[lag] * (1 - 0.25 * abs(log2(bpm / 110)))      // à défaut d'autre indice, un tempo moyen
            if (c[lag] >= c[lag - 1] && c[lag] >= c[lag + 1] && s > score) { score = s; best = lag }
        }
        if (best == 0 || c[best] < 0.35) return null
        val d = c[best - 1] - 2 * c[best] + c[best + 1]
        val exact = best + if (d != 0.0) 0.5 * (c[best - 1] - c[best + 1]) / d else 0.0
        return (60 * fps / exact).roundToInt()
    }

    private companion object { const val FPS = 100.0 }
}
