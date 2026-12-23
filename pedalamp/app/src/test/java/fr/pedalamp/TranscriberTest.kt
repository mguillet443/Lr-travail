package fr.pedalamp

import fr.pedalamp.audio.Struck
import fr.pedalamp.audio.Transcriber
import fr.pedalamp.audio.WavWriter
import fr.pedalamp.tab.Fretboard
import fr.pedalamp.tab.Hit
import fr.pedalamp.tab.Score
import fr.pedalamp.tab.Tuning
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.random.Random

class TranscriberTest {
    private fun wav(x: FloatArray): File = File.createTempFile("prise", ".wav").apply {
        deleteOnExit()
        WavWriter(this, Guitar.SR, 1).use { w -> w.write(ShortArray(x.size) { (x[it] * 32767).toInt().coerceIn(-32768, 32767).toShort() }, x.size) }
    }

    /** Des notes posées à leur instant, qui résonnent [ring] secondes : [ring] long = arpège tenu. */
    private fun play(notes: List<Pair<Double, List<Int>>>, ring: (Int) -> Double, total: Double, drive: Double = 0.0): FloatArray {
        val out = FloatArray((total * Guitar.SR).toInt())
        notes.forEachIndexed { k, (at, n) ->
            val p = Guitar.pluck(n, ring(k), drive, seed = k + 1); val o = ((0.2 + at) * Guitar.SR).toInt()
            for (i in p.indices) if (o + i < out.size) out[o + i] += p[i] * (if (i > p.size - 480) (p.size - i) / 480f else 1f)
        }
        return out
    }

    private fun report(what: String, want: List<Pair<Double, List<Int>>>, got: List<Struck>): Pair<Double, Double> {
        var ok = 0
        for ((at, n) in want) if (got.any { kotlin.math.abs(it.at - 0.2 - at) < 0.06 && it.notes == n }) ok++
        println("$what : $ok/${want.size} justes, ${got.size} trouvées  " + got.take(40).joinToString(" ") { "%.2f%s".format(it.at - 0.2, it.notes) })
        return ok / want.size.toDouble() to ok / got.size.coerceAtLeast(1).toDouble()
    }

    @Test fun melodieEnCroches() {
        val r = Random(5)
        val scale = listOf(45, 48, 50, 52, 55, 57, 60, 62, 64, 67, 69, 72)
        var i = 5
        val want = List(32) { k -> i = (i + r.nextInt(-3, 4)).coerceIn(0, scale.lastIndex); k * 0.25 to listOf(scale[i]) }
        val (recall, precision) = report("mélodie", want, Transcriber.transcribe(wav(play(want, { 0.24 }, 8.6))).events)
        assertTrue("$recall $precision", recall >= 0.9 && precision >= 0.9)
        val (a, b) = report("mélodie saturée", want, Transcriber.transcribe(wav(play(want, { 0.24 }, 8.6, 5.0))).events)
        assertTrue("$a $b", a >= 0.85 && b >= 0.85)
    }

    @Test fun arpegeQuiResonne() {
        // Do puis La mineur, chaque corde laissée libre.
        val c = listOf(48, 52, 55, 60, 64, 60, 55, 52); val am = listOf(45, 52, 57, 60, 64, 60, 57, 52)
        val want = (c + am).mapIndexed { k, n -> k * 0.3 to listOf(n) }
        // Rejouer une corde coupe sa vibration précédente.
        val ring = { k: Int -> minOf(1.5, (want.drop(k + 1).firstOrNull { it.second == want[k].second }?.first ?: 99.0) - want[k].first) }
        val (recall, precision) = report("arpège", want, Transcriber.transcribe(wav(play(want, ring, 5.4))).events)
        assertTrue("$recall $precision", recall >= 0.8 && precision >= 0.8)
    }

    @Test fun accordsEnPositionUsuelle() {
        val shapes = listOf("320003", "xx0232", "022000", "x32010", "x02210", "133211", "022100", "x24432")
        val x = shapes.flatMap { f -> List(2) { Guitar.strum(f, 1.0, seed = it + 3).toList() } }.flatten().toFloatArray()
        val s = Score.of(Transcriber.transcribe(wav(x)))
        val got = s.hits.map { h -> h.frets.joinToString("") { if (it < 0) "x" else "$it" } }
        println(s.hits.map { "%.2f ${it.chord}".format(it.at) }); println(got)
        assertEquals(16, got.size)
        assertTrue("$got", shapes.flatMap { listOf(it, it) }.zip(got).count { it.first == it.second } >= 14)
    }

    @Test fun leRythmeSuitUnTempoQuiRespire() {
        val r = Random(2)
        val units = listOf(4, 2, 2, 4, 4, 2, 2, 2, 2, 8, 4, 3, 1, 4, 4, 2, 6, 4, 4, 8)
        var t = 0.0; var p = 15.0 / 104
        val hits = units.map { u -> val h = Hit((t + r.nextDouble(-0.02, 0.02)).toFloat().coerceAtLeast(0f), 0f, listOf(-1, -1, 2, -1, -1, -1)); t += u * p; p *= 1.003; h.copy(end = t.toFloat()) }
        assertEquals(units, Score(hits, 104).rhythm().map { it.second })
    }

    @Test fun tempoDUnePriseCourte() {
        val r = Random(4)
        for (bpm in listOf(72, 90, 120, 140)) {
            var t = 0.0
            val at = listOf(2, 2, 4, 2, 2, 4, 4, 2, 2, 8, 4, 4).map { u -> t.also { t += u * 15.0 / bpm }.plus(r.nextDouble(-0.01, 0.01)).toFloat() }
            // Des croches à 72 et des noires à 144 sont le même son : les deux écritures sont justes.
            val got = Score.tempo(at, null)
            assertTrue("$bpm -> $got", listOf(bpm, bpm * 2, bpm / 2).any { kotlin.math.abs(got - it) <= 2 })
        }
    }

    @Test fun lesSymbolesRemplissentChaqueMesure() {
        val r = Random(9)
        for (beats in listOf(3, 4)) {
            var t = 0f
            val hits = List(60) { val d = r.nextInt(1, 9) * 0.125f; val h = Hit(t, t + d * r.nextDouble(0.2, 1.0).toFloat(), listOf(0, -1, -1, -1, -1, -1)); t += d; h }
            val s = Score(hits, 120, beats = beats, pickup = 1)
            val y = s.symbols()
            y.groupBy { it.bar }.forEach { (_, l) ->
                assertEquals(4 * beats, l.sumOf { it.len })
                l.zipWithNext { a, b -> assertEquals(a.pos + a.len, b.pos) }
            }
            assertEquals(hits.indices.toList(), y.filter { it.hit >= 0 && !it.tiedBefore }.map { it.hit })
        }
    }

    @Test fun laMainResteEnPlaceSurUneGamme() {
        val notes = listOf(57, 60, 62, 64, 67, 69, 72, 74, 76, 79, 81)       // la mineur pentatonique
        val f = Fretboard.arrange(notes.mapIndexed { i, n -> Struck(i.toFloat(), i + 1f, listOf(n), null) }, Tuning.STANDARD)
        f.forEachIndexed { i, g -> val s = g.indexOfFirst { it >= 0 }; assertEquals(notes[i], Tuning.STANDARD.open[s] + g[s]) }
        println(f)
        assertTrue(f.mapNotNull { g -> g.max().takeIf { it > 0 } }.zipWithNext { a, b -> kotlin.math.abs(a - b) }.max() <= 5)
    }
}
