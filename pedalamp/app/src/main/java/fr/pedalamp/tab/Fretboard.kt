package fr.pedalamp.tab

import fr.pedalamp.audio.ChordType
import fr.pedalamp.audio.Played
import fr.pedalamp.audio.Struck
import kotlin.math.abs

/** [open] : cordes à vide, de la plus grave à la plus aiguë. */
enum class Tuning(val label: String, val open: List<Int>) {
    STANDARD("Standard", listOf(40, 45, 50, 55, 59, 64)),
    DROP_D("Drop D", listOf(38, 45, 50, 55, 59, 64)),
    HALF_DOWN("Demi-ton plus bas", listOf(39, 44, 49, 54, 58, 63))
}

const val MUTE = -1
const val LAST_FRET = 22

/** Choisit où jouer chaque note : six cases (grave à aigu), [MUTE] pour une corde muette. */
object Fretboard {
    private class Grip(val frets: List<Int>, val cost: Double) {
        val low = frets.filter { it > 0 }.minOrNull()
        val high = frets.max()
    }

    /** Le chemin le moins fatigant pour la main, calculé sur tout le morceau. */
    fun arrange(events: List<Struck>, tuning: Tuning): List<List<Int>> {
        if (events.isEmpty()) return emptyList()
        val options = events.map { grips(it, tuning) }
        // Position de la main après chaque choix : une corde à vide ne la déplace pas.
        var cost = options[0].map { it.cost }
        var hand = options[0].map { it.low?.toDouble() ?: 2.0 }
        val from = ArrayList<IntArray>()
        for (k in 1 until options.size) {
            val back = IntArray(options[k].size); val c = ArrayList<Double>(); val h = ArrayList<Double>()
            options[k].forEachIndexed { j, g ->
                var best = Double.MAX_VALUE; var bi = 0; var bh = 0.0
                for (i in cost.indices) {
                    // Quatre cases tombent sous les doigts sans bouger.
                    val to = if (g.low == null) hand[i] else if (g.high - hand[i] > 3 || g.low < hand[i]) (if (g.low < hand[i]) g.low.toDouble() else g.high - 3.0) else hand[i]
                    val v = cost[i] + 0.55 * abs(to - hand[i]) + g.cost
                    if (v < best) { best = v; bi = i; bh = to }
                }
                back[j] = bi; c += best; h += bh
            }
            from += back; cost = c; hand = h
        }
        val pick = IntArray(options.size)
        pick[pick.lastIndex] = cost.indices.minBy { cost[it] }
        for (k in pick.lastIndex downTo 1) pick[k - 1] = from[k - 1][pick[k]]
        return pick.mapIndexed { k, i -> options[k][i].frets }
    }

    private fun grips(e: Struck, tuning: Tuning): List<Grip> {
        val chord = e.played as? Played.Chord
        val shaped = if (chord != null) shapes(chord, e.notes, tuning) else emptyList()
        return shaped.ifEmpty { exact(e.notes, tuning) }
    }

    /** Toutes les façons de jouer exactement ces notes ; à défaut, on retire les moins jouables. */
    private fun exact(notes: List<Int>, tuning: Tuning): List<Grip> {
        val out = ArrayList<Grip>()
        val f = IntArray(6) { MUTE }
        fun place(i: Int) {
            if (i == notes.size) {
                val low = f.filter { it > 0 }.minOrNull() ?: 0; val high = f.max()
                if (high - low <= 4 || low == 0) out += Grip(f.toList(), f.sumOf { if (it > 12) 0.12 * (it - 12) else if (it > 0) 0.03 * it else 0.0 } + 0.1 * (high - low))
                return
            }
            for (s in 0 until 6) if (f[s] == MUTE && (notes[i] - tuning.open[s]) in 0..LAST_FRET) { f[s] = notes[i] - tuning.open[s]; place(i + 1); f[s] = MUTE }
        }
        place(0)
        if (out.isEmpty()) return if (notes.size > 1) exact(notes.dropLast(1), tuning) else listOf(Grip(List(6) { MUTE }, 0.0))
        return out.sortedBy { it.cost }.take(24)
    }

    /**
     * Doigtés complets d'un accord. Les cordes doublées à l'octave se fondent dans les harmoniques et ne s'entendent
     * pas une à une : on retient les positions usuelles qui expliquent le mieux les notes entendues.
     */
    private fun shapes(c: Played.Chord, heard: List<Int>, tuning: Tuning): List<Grip> {
        val tones = c.type.steps.map { (c.root + it) % 12 }
        val power = c.type == ChordType.POWER
        val out = ArrayList<Grip>()
        val f = IntArray(6) { MUTE }
        fun judge() {
            val used = (0 until 6).filter { f[it] != MUTE }
            if (used.size < if (power) 2 else tones.size.coerceAtLeast(3)) return
            if (power && used.size > 3) return
            if (used.last() - used.first() != used.size - 1) return
            val midi = used.map { f[it] + tuning.open[it] }
            if (midi.map { it % 12 }.toSet().size < tones.size) return
            val fretted = f.filter { it > 0 }
            if (fretted.isNotEmpty()) {
                val low = fretted.min()
                if (fretted.max() - low > 3) return
                val first = f.indexOfFirst { it == low }
                val barre = fretted.count { it == low } > 1 && (first until 6).none { f[it] == 0 }
                if (fretted.size - (if (barre) fretted.count { it == low } - 1 else 0) > 4) return
            }
            val missed = heard.count { it !in midi }
            val bass = if (midi.first() == heard.first()) 0.0 else 1.2
            val root = if (midi.first() % 12 == c.root) 0.0 else 0.5
            val width = fretted.let { if (it.isEmpty()) 0 else it.max() - it.min() }
            out += Grip(f.toList(), 1.3 * missed + bass + root + 0.12 * width + 0.04 * (fretted.minOrNull() ?: 0) - 0.25 * midi.toSet().size + 0.3 * (midi.size - midi.toSet().size) - 0.08 * f.count { it == 0 })
        }
        for (p in 1..12) {
            fun string(s: Int) {
                if (s == 6) { judge(); return }
                f[s] = MUTE; string(s + 1)
                if (p <= 4 && (tuning.open[s] % 12) in tones) { f[s] = 0; string(s + 1) }
                for (x in p..p + 3) if (((tuning.open[s] + x) % 12) in tones) { f[s] = x; string(s + 1) }
                f[s] = MUTE
            }
            string(0)
        }
        return out.distinctBy { it.frets }.sortedBy { it.cost }.take(8)
    }
}
