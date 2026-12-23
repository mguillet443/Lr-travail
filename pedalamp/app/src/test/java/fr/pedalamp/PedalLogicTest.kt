package fr.pedalamp

import android.view.KeyEvent
import fr.pedalamp.pedal.*
import fr.pedalamp.pedal.PedalState.Active
import fr.pedalamp.ui.nearestNote
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class PedalLogicTest {
    private val native = Setlist.native(100)
    private val mine = Setlist("x", "Concert", listOf(listOf(40, null, 7, null), listOf(null, null, null, null), listOf(7, 12, null, null)))

    @Test fun centPresetsFontVingtCinqBanques() {
        assertEquals(25, native.banks.size)
        assertEquals("1A", slotLabel(0)); assertEquals("25D", slotLabel(99)); assertEquals("3B", slotLabel(9))
    }

    @Test fun changerDeBanqueNeChargeRienAvantLeCanal() {
        val s = PedalState(0, false, Active(0, 1))
        val up = PedalLogic.moveBank(s, native, 1)
        assertTrue(up.armed); assertEquals(1, up.bank); assertEquals(Active(0, 1), up.active)
        val go = PedalLogic.press(up, native, 2)
        assertEquals(6, go.load); assertFalse(go.state.armed); assertEquals(Active(1, 2), go.state.active)
        assertFalse(PedalLogic.moveBank(up, native, -1).armed)
        assertEquals(24, PedalLogic.moveBank(s, native, -1).bank)
    }

    @Test fun unCanalVideNeFaitRien() {
        val s = PedalState()
        assertEquals(PedalStep(s), PedalLogic.press(s, mine, 1))
    }

    @Test fun suivantSauteLesCasesVidesEtBoucle() {
        var st = PedalLogic.step(PedalState(), mine, 1)
        assertEquals(40, st.load)
        val seen = mutableListOf<Int?>()
        repeat(4) { st = PedalLogic.step(st.state, mine, 1); seen += st.load }
        assertEquals(listOf<Int?>(7, 7, 12, 40), seen)
        assertEquals(12, PedalLogic.step(st.state, mine, -1).load)
        val empty = Setlist("e", "Vide", listOf(Setlist.EMPTY_BANK))
        assertNull(PedalLogic.step(PedalState(), empty, 1).load)
    }

    @Test fun lAffichageSuitLAmpliSaufPendantUnChoixDeBanque() {
        assertEquals(PedalState(2, false, Active(2, 1)), PedalLogic.follow(PedalState(), native, 9))
        val armed = PedalState(5, true, Active(0, 0))
        assertEquals(PedalState(5, true, Active(2, 1)), PedalLogic.follow(armed, native, 9))
        // le même preset à deux endroits : on reste là où on a appuyé
        val here = PedalState(2, false, Active(2, 0))
        assertEquals(here, PedalLogic.follow(here, mine, 7))
        assertNull(PedalLogic.follow(here, mine, 99).active)
    }

    @Test fun leSonActifSeDeduitDuNomSeulementSIlEstUnique() {
        val p = listOf(0 to "Clair", 1 to "Lead", 2 to "Lead")
        assertEquals(0, PedalLogic.currentSlot(null, null, "Clair", p))
        assertNull(PedalLogic.currentSlot(null, null, "Lead", p))
        assertEquals(2, PedalLogic.currentSlot(null, 2, "Lead", p))
        assertEquals(1, PedalLogic.currentSlot(1, 2, "Lead", p))
    }

    @Test fun lesListesSurviventALEnregistrement() {
        assertEquals(listOf(mine), SetlistStore.parse(SetlistStore.format(listOf(native, mine))))
    }

    @Test fun apprendreUneToucheRemplaceLAncienne() {
        val k = KeyMap().learn(PedalAction.NEXT, KeyEvent.KEYCODE_VOLUME_UP)
        assertEquals(PedalAction.NEXT, k.action(KeyEvent.KEYCODE_VOLUME_UP)); assertNull(k.action(KeyEvent.KEYCODE_PAGE_DOWN))
        assertEquals(k, KeyMap.parse(k.format()))
        assertEquals(KeyMap(emptyMap()), KeyMap.parse(KeyMap(emptyMap()).format()))
    }

    @Test fun accordeurNoteEtEcart() {
        assertEquals(7 to 0, nearestNote(7f)); assertEquals(0 to -10, nearestNote(11.9f)); assertEquals(5 to 20, nearestNote(5.2f))
    }
}
