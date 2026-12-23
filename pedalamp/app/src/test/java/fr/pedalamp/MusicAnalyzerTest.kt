package fr.pedalamp

import fr.pedalamp.audio.ChordType
import fr.pedalamp.audio.Key
import fr.pedalamp.audio.MusicAnalyzer
import fr.pedalamp.audio.Played
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class MusicAnalyzerTest {
    private val sr = Guitar.SR
    private fun strum(frets: String, seconds: Double, drive: Double = 0.0, seed: Int = 1) = Guitar.strum(frets, seconds, drive, seed)
    private fun pluck(notes: List<Int>, seconds: Double) = Guitar.pluck(notes, seconds)

    private fun hear(vararg parts: FloatArray): MusicAnalyzer {
        val a = MusicAnalyzer(sr)
        parts.forEach { p -> var i = 0; while (i < p.size) { val n = minOf(1920, p.size - i); a.feed(p.copyOfRange(i, i + n), n); i += n } }
        return a
    }

    private val shapes = mapOf(
        "C" to "x32010", "A" to "x02220", "G" to "320003", "E" to "022100", "D" to "xx0232", "F" to "133211", "Bm" to "x24432",
        "Am" to "x02210", "Em" to "022000", "Dm" to "xx0231", "F♯m" to "244222", "Cm" to "x35543", "B" to "x24442", "G♯m" to "466444"
    )

    @Test fun accordsMajeursEtMineursEnSonClair() {
        val wrong = shapes.mapNotNull { (name, f) -> hear(strum(f, 1.6)).result.now?.label.takeIf { it != name }.let { if (hear(strum(f, 1.6)).result.now?.label == name) null else "$name -> $it" } }
        assertTrue("$wrong", wrong.isEmpty())
    }

    @Test fun plusieursJeuxDeCordes() {
        var ok = 0; var n = 0; val bad = ArrayList<String>()
        for (seed in 2..6) shapes.forEach { (name, f) -> n++; val l = hear(strum(f, 1.4, seed = seed)).result.now?.label; if (l == name) ok++ else bad += "$name -> $l" }
        println("accords justes : $ok/$n $bad")
        assertTrue("$ok/$n $bad", ok >= n * 0.9)
    }

    @Test fun accordsDeSeptieme() {
        val seven = mapOf("G7" to "320001", "E7" to "020100", "A7" to "x02020", "D7" to "xx0212", "Am7" to "x02010", "Cmaj7" to "x32000")
        val bad = seven.mapNotNull { (n, f) -> hear(strum(f, 1.6)).result.now?.label.let { if (it == n) null else "$n -> $it" } }
        println("septièmes manquées : $bad")
        assertTrue("$bad", bad.size <= 1)
    }

    @Test fun quintesSaturees() {
        for ((n, f) in mapOf("E5" to "022xxx", "G5" to "355xxx", "A5" to "x022xx", "C5" to "x355xx")) {
            val h = hear(strum(f, 1.5, drive = 6.0)).result.now
            assertEquals(n, h?.label)
        }
    }

    @Test fun notesSeulesSurToutLeManche() {
        val bad = (40..84 step 2).mapNotNull { m -> val h = hear(pluck(listOf(m), 1.2)).result.now; if (h == Played.Note(m)) null else "${Played.Note(m).label} -> ${h?.label}" }
        println("notes manquées : $bad")
        assertTrue("$bad", bad.size <= 1)
        assertEquals("E2", Played.Note(40).label); assertEquals("Mi", Played.Note(40).french)
    }

    @Test fun suiteTonaliteEtTempo() {
        // Sol, Ré, Mi mineur, Do : un accord toutes les deux secondes, en noires à 120.
        val beats = listOf("320003", "xx0232", "022000", "x32010").let { it + it }.flatMap { f -> List(4) { strum(f, 0.5, seed = it + 1) } }
        val r = hear(*beats.toTypedArray()).result
        println(r.history.map { "%.1f ${it.played.label}".format(it.at) }); println("${r.key} ${r.tempo}")
        assertEquals(Key(7, false), r.key)
        assertTrue("${r.tempo}", r.tempo!! in 117..123 || r.tempo!! in 58..62)
        val chords = r.history.map { it.played.label }
        assertEquals(listOf("G", "D", "Em", "C"), chords.filter { it in setOf("G", "D", "Em", "C") }.take(4))
        assertTrue("$chords", chords.size <= 11)
    }

    @Test fun leSilenceEtLeSouffleNeDonnentRien() {
        val r = Random(3)
        assertNull(hear(FloatArray(sr * 2)).result.now)
        assertNull(hear(FloatArray(sr * 2) { r.nextDouble(-0.003, 0.003).toFloat() }).result.now)
        assertNull(hear(strum("x32010", 1.0), FloatArray(sr)).result.now)
        assertEquals(9, ChordType.entries.size)
    }
}
