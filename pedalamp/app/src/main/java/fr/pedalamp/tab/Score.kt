package fr.pedalamp.tab

import fr.pedalamp.audio.Key
import fr.pedalamp.audio.Played
import fr.pedalamp.audio.Struck
import fr.pedalamp.audio.Transcription
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Une attaque placée sur le manche. Les temps sont ceux de l'enregistrement, en secondes.
 * [heard] garde les notes entendues : elles servent si l'accordage choisi ne permet pas de les jouer.
 */
data class Hit(val at: Float, val end: Float, val frets: List<Int>, val chord: String? = null, val heard: List<Int> = emptyList())

/** Un symbole de la portée : durées et positions en doubles croches. [hit] vaut -1 pour un silence. */
data class Symbol(val bar: Int, val pos: Int, val len: Int, val hit: Int, val tiedBefore: Boolean = false, val tiedAfter: Boolean = false)

/**
 * Le morceau écrit. On garde les temps réels et on recalcule le rythme : changer le tempo ou la mesure
 * ne perd donc rien des corrections faites sur les notes.
 */
data class Score(
    val hits: List<Hit>, val tempo: Int, val key: Key? = null, val tuning: Tuning = Tuning.STANDARD,
    val beats: Int = 4, /** Temps vides avant la première note. */ val pickup: Int = 0
) {
    fun notes(h: Hit): List<Int> = h.frets.mapIndexedNotNull { s, f -> if (f == MUTE) null else tuning.open[s] + f }.ifEmpty { h.heard }

    /** Les mêmes sons, avec un autre accordage. */
    fun retune(t: Tuning): Score {
        val frets = Fretboard.arrange(hits.map { Struck(it.at, it.end, it.heard.ifEmpty { notes(it) }, it.chord?.let(Played.Chord::parse)) }, t)
        return copy(tuning = t, hits = hits.mapIndexed { i, h -> h.copy(frets = frets[i]) })
    }

    /** Déplace une case ; en dessous de zéro, la corde devient muette. Le nom d'accord tombe s'il ne correspond plus. */
    fun setFret(hit: Int, string: Int, fret: Int): Score {
        val h = hits[hit]
        val f = h.frets.toMutableList().also { it[string] = fret.coerceIn(MUTE, LAST_FRET) }
        if (f.all { it == MUTE }) return this
        val moved = h.copy(frets = f)
        val sound = notes(moved)
        val same = sound.map { it % 12 }.toSet() == notes(h).map { it % 12 }.toSet()
        return copy(hits = hits.toMutableList().also { it[hit] = moved.copy(chord = h.chord.takeIf { same }, heard = sound) })
    }

    /** Joue la même note seule sur une autre corde. */
    fun moveString(hit: Int): Score {
        val h = hits[hit]
        val note = notes(h).singleOrNull() ?: return this
        val spots = (0 until 6).filter { note - tuning.open[it] in 0..LAST_FRET }
        if (spots.isEmpty()) return this
        val s = spots[(spots.indexOf(h.frets.indexOfFirst { it != MUTE }) + 1) % spots.size]
        return copy(hits = hits.toMutableList().also { l -> l[hit] = h.copy(frets = List(6) { if (it == s) note - tuning.open[s] else MUTE }) })
    }

    fun remove(hit: Int) = copy(hits = hits.filterIndexed { i, _ -> i != hit })

    /** Début et durée de chaque attaque, en doubles croches. */
    fun rhythm(): List<Pair<Int, Int>> {
        if (hits.isEmpty()) return emptyList()
        // Le pas suit le musicien : sans métronome, le tempo respire.
        val base = 15.0 / tempo
        var step = base
        var line = hits[0].at.toDouble()
        var n = pickup * 4
        val starts = ArrayList<Int>(); val steps = ArrayList<Double>()
        starts += n; steps += step
        for (k in 1 until hits.size) {
            val units = max(1, ((hits[k].at - line) / step).roundToInt())
            line += units * step
            val err = hits[k].at - line
            line += 0.5 * err
            step = (step + 0.12 * err / units).coerceIn(base * 0.92, base * 1.08)
            n += units
            starts += n; steps += step
        }
        return hits.mapIndexed { k, h ->
            val sounded = ((h.end - h.at) / steps[k]).roundToInt().coerceAtLeast(1)
            val room = if (k < hits.lastIndex) starts[k + 1] - starts[k] else Int.MAX_VALUE
            // Une note presque tenue jusqu'à la suivante s'écrit pleine : personne ne note ces petits blancs.
            starts[k] to if (room == Int.MAX_VALUE) sounded.coerceAtMost(4 * beats) else if (sounded >= room * 0.6) room else sounded
        }
    }

    /** Portée complète, silences compris, coupée aux barres de mesure. */
    fun symbols(): List<Symbol> {
        val bar = 4 * beats
        val out = ArrayList<Symbol>()
        fun put(from: Int, len: Int, hit: Int) {
            var at = from; var left = len
            while (left > 0) {
                val pos = at % bar
                val room = minOf(left, bar - pos)
                val v = if (pos % 4 != 0) VALUES.first { it <= minOf(room, 4 - pos % 4) }
                    else if (hit < 0 && pos == 0 && room == bar) bar
                    else VALUES.first { it <= room && (hit >= 0 || it != 3 && it != 6 && it != 12) }
                out += Symbol(at / bar, pos, v, hit, hit >= 0 && at > from, hit >= 0 && left > v)
                at += v; left -= v
            }
        }
        var at = 0
        rhythm().forEachIndexed { k, (start, len) ->
            if (start > at) put(at, start - at, -1)
            put(start, len, k); at = start + len
        }
        if (at % bar != 0) put(at, bar - at % bar, -1)
        return out
    }

    fun json(): String = JSONObject().put("version", 1).put("tempo", tempo).put("tuning", tuning.name).put("beats", beats).put("pickup", pickup)
        .apply { key?.let { put("root", it.root); put("minor", it.minor) } }
        .put("hits", JSONArray().apply { hits.forEach { h -> put(JSONObject().put("at", h.at.toDouble()).put("end", h.end.toDouble()).put("frets", JSONArray(h.frets)).put("heard", JSONArray(h.heard)).apply { h.chord?.let { put("chord", it) } }) } })
        .toString()

    companion object {
        private val VALUES = listOf(16, 12, 8, 6, 4, 3, 2, 1)
        const val MIN_TEMPO = 40
        const val MAX_TEMPO = 240

        fun of(t: Transcription, tuning: Tuning = Tuning.STANDARD): Score {
            val frets = Fretboard.arrange(t.events, tuning)
            // Un accord étalé ou complété sonne comme son doigté, pas comme les seules notes repérées.
            val hits = t.events.mapIndexed { i, e -> Hit(e.at, e.end, frets[i], (e.played as? Played.Chord)?.label, e.notes) }
            return Score(hits, tempo(t.events.map { it.at }, t.tempo), t.key, tuning)
        }

        /** Tempo dont les temps et demi-temps tombent le mieux sur les attaques, près de [hint] s'il est connu. */
        internal fun tempo(at: List<Float>, hint: Int?): Int {
            val gaps = (1..3).flatMap { n -> at.windowed(n + 1) { (it.last() - it.first()).toDouble() } }.filter { it in 0.08..3.0 }
            if (gaps.size < 3) return hint ?: 100
            fun fit(bpm: Double): Double {
                val beat = 60 / bpm
                fun wave(unit: Double) = gaps.sumOf { cos(2 * PI * it / unit) } / gaps.size
                return 0.4 * wave(beat) + 0.4 * wave(beat / 2) + 0.2 * wave(beat / 4) - 0.25 * abs(log2(bpm / 110))
            }
            val range = if (hint != null) hint * 0.95..hint * 1.05 else 60.0..180.0
            return generateSequence(range.start) { it + 0.5 }.takeWhile { it <= range.endInclusive }.maxBy(::fit).roundToInt().coerceIn(MIN_TEMPO, MAX_TEMPO)
        }

        fun parse(s: String): Score? = runCatching {
            val o = JSONObject(s)
            val a = o.getJSONArray("hits")
            Score(
                List(a.length()) { i -> a.getJSONObject(i).let { h ->
                    val f = h.getJSONArray("frets"); require(f.length() == 6)
                    Hit(h.getDouble("at").toFloat(), h.getDouble("end").toFloat(), List(6) { f.getInt(it).coerceIn(MUTE, LAST_FRET) }, h.optString("chord").ifEmpty { null },
                        h.optJSONArray("heard")?.let { a -> List(a.length()) { a.getInt(it) } }.orEmpty())
                } },
                o.getInt("tempo").coerceIn(MIN_TEMPO, MAX_TEMPO), if (o.has("root")) Key(o.getInt("root").mod(12), o.getBoolean("minor")) else null,
                Tuning.valueOf(o.getString("tuning")), o.getInt("beats").coerceIn(2, 6), o.getInt("pickup").coerceIn(0, 5)
            )
        }.getOrNull()
    }
}
