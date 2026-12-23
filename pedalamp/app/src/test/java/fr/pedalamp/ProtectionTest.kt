package fr.pedalamp

import android.app.Application
import fr.pedalamp.bluetooth.AmplifiProtocol
import fr.pedalamp.bluetooth.WriteGuard
import fr.pedalamp.data.CopiedPreset
import fr.pedalamp.data.PresetCopies
import fr.pedalamp.data.PresetCopy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ProtectionTest {
    private val write = AmplifiProtocol.CMD_LIB_SET_PRESET_FILE

    @Test fun leVerrouEstFermeAuDepartEtNeBloqueQueLesEcritures() = runTest {
        val g = WriteGuard()
        assertFalse(g.allows(write))
        assertTrue(g.allows(AmplifiProtocol.CMD_LIB_GET_PRESET_FILE)); assertTrue(g.allows(AmplifiProtocol.CMD_LIB_LOAD_HARDWARE_PRESET))
        assertFalse(g.write { fail() })
        g.readOnly = false
        assertFalse("hors d'une écriture voulue, rien ne part", g.allows(write))
        assertTrue(g.write { assertTrue(g.allows(write)) })
        runCatching { g.write { error("panne") } }
        assertFalse(g.allows(write))
    }

    @Test fun uneEcritureCommenceeVaAuBout() = runTest {
        val g = WriteGuard().apply { readOnly = false }
        val go = CompletableDeferred<Unit>()
        val w = async { g.write { go.await(); assertTrue(g.allows(write)) } }
        yield(); g.readOnly = true; go.complete(Unit)
        assertTrue(w.await()); assertFalse(g.write { fail() })
    }

    private fun copy(date: Long, missing: List<Int> = emptyList(), amp: String = "a") =
        PresetCopy(amp, date, "crc", (0 until 100).filter { it !in missing }.associateWith { CopiedPreset("P$it", Random(it + date.toInt()).nextBytes(1200)) }, missing)

    private fun dir() = File.createTempFile("copies", "").let { it.delete(); it.mkdirs(); it }

    @Test fun laCopieSeRelitOctetPourOctet() {
        val d = dir(); val c = copy(1)
        PresetCopies(d).add(c)
        val r = PresetCopies(d).all.value.single()
        assertEquals(c.presets.keys, r.presets.keys)
        c.presets.forEach { (i, p) -> assertArrayEquals(p.body, r.presets.getValue(i).body); assertEquals(p.name, r.presets.getValue(i).name) }
    }

    @Test fun unFichierAbimeEstIgnore() {
        val d = dir(); PresetCopies(d).add(copy(1))
        val f = d.listFiles()!!.single(); val s = f.readText(); val i = s.indexOf("\"body\":\"") + 40
        f.writeText(s.substring(0, i) + (if (s[i] == 'A') 'B' else 'A') + s.substring(i + 1))
        assertTrue(PresetCopies(d).all.value.isEmpty())
        f.writeText(s.take(s.length / 2)); assertFalse(PresetCopies(d).hasComplete("a"))
    }

    @Test fun laPremiereCopieCompleteEstGardee() {
        val d = dir(); val p = PresetCopies(d)
        p.add(copy(1, listOf(4))); assertFalse(p.hasComplete("a"))
        (2L..12L).forEach { p.add(copy(it)) }; p.add(copy(3, amp = "b"))
        assertEquals(listOf(12L, 11L, 10L, 9L, 8L, 2L), p.all.value.filter { it.amp == "a" }.map { it.date })
        assertEquals(p.all.value.map { it.date }.sorted(), PresetCopies(d).all.value.map { it.date }.sorted())
        assertNotEquals("AA:BB", PresetCopy.ampId("AA:BB"))
    }
}
