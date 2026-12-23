package fr.pedalamp

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import fr.pedalamp.ui.PedalTheme
import fr.pedalamp.ui.PedalViewModel
import fr.pedalamp.ui.Tab
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** L'application entière, sur l'ampli de démonstration. SHOTS=<dossier> enregistre des captures. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "w891dp-h411dp-land-xhdpi")
class AppTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var vm: PedalViewModel

    @Before fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("pedalier", Context.MODE_PRIVATE).edit().clear().putBoolean("demo", true).commit()
        vm = PedalViewModel(app)
    }

    private fun start() = rule.setContent { PedalTheme { App(vm, true, {}, { _, _ -> }) } }

    private fun shot(name: String) {
        val dir = System.getenv("SHOTS") ?: return
        rule.waitForIdle()
        File(dir).mkdirs()
        lateinit var b: Bitmap
        rule.runOnUiThread {
            val dialog = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }
            val v = (dialog?.window ?: rule.activity.window).decorView
            b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(b).apply { drawColor(0xFF121314.toInt()) })
        }
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun leCanalChargeAuContact() {
        start()
        shot("pedalier-paysage")
        rule.onNodeWithTag("channel_C").performTouchInput { down(center) }          // sans relâcher
        rule.runOnIdle { assertEquals(2, vm.amp.value.loadedFrom.value) }
        rule.onNodeWithTag("channel_C").performTouchInput { up() }
        rule.onNodeWithTag("place").assertTextEquals("1C")
    }

    @Test fun banquePuisCanal() {
        start()
        rule.mainClock.autoAdvance = false           // la banque en attente clignote sans fin
        rule.onNodeWithTag("bank_up").performSemanticsAction(SemanticsActions.OnClick)
        rule.mainClock.advanceTimeBy(200)
        assertEquals(0, vm.amp.value.loadedFrom.value)
        assertTrue(vm.pedal.value.armed)
        rule.onNodeWithTag("channel_B").performSemanticsAction(SemanticsActions.OnClick)
        rule.mainClock.advanceTimeBy(200)
        assertEquals(5, vm.amp.value.loadedFrom.value)
        rule.onNodeWithTag("place").assertTextEquals("2B")
    }

    @Test fun lInterrupteurDEffetBasculeLeBloc() {
        start()
        fun on() = vm.amp.value.live.value!!.param("GuitarProc", "FX1EnableState")!!.record.asBool
        val before = on()
        rule.onNodeWithTag("fx_0").performTouchInput { click() }
        rule.runOnIdle { assertEquals(!before, on()); assertTrue(vm.amp.value.dirty.value) }
    }

    @Test fun unePedaleBluetoothChangeDePreset() {
        start()
        val next = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_PAGE_DOWN)
        rule.runOnIdle { assertTrue(vm.onKey(next)); assertTrue(vm.onKey(next)) }
        rule.runOnIdle { assertEquals(2, vm.amp.value.loadedFrom.value) }
        rule.runOnIdle { vm.selectTab(Tab.TONE); assertFalse(vm.onKey(next)) }      // seulement sur le pédalier
    }

    @Test fun affecterLesCanauxCreeUneListe() {
        start()
        rule.onNodeWithTag("edit_mode").performClick()
        rule.onNodeWithTag("channel_A").performTouchInput { click() }
        rule.onNodeWithText("Créer la copie").performClick()
        rule.onNodeWithTag("channel_A").performTouchInput { click() }
        rule.onNodeWithTag("chooser_list").performScrollToNode(hasText("Plexi ouvert"))
        rule.onNodeWithText("Plexi ouvert").performClick()
        rule.runOnIdle { assertEquals(9, vm.setlist.value.slot(0, 0)); assertFalse(vm.setlist.value.isNative) }
    }

    @Test @Config(qualifiers = "w411dp-h891dp-port-xhdpi") fun ecransEnPortrait() {
        start()
        shot("pedalier-portrait")
        rule.onNodeWithTag("tab_TONE").performClick()
        rule.onNodeWithTag("tile_FX3").performScrollTo().performClick()
        rule.onNodeWithTag("knob_FeedbackState").assertExists()
        shot("effets")
        rule.onNodeWithTag("model").performClick()
        shot("modeles")
        rule.onNodeWithText("Analog Delay").performClick()
        rule.runOnIdle { assertEquals("AnalogDelay", vm.amp.value.live.value!!.blocks().first { it.symbol == "FX3" }.flow) }
    }

    @Test @Config(qualifiers = "w411dp-h891dp-port-xhdpi") fun banquesEtReglages() {
        start()
        rule.onNodeWithTag("tab_BANKS").performClick()
        rule.onNodeWithTag("slot_2A").performClick()
        rule.runOnIdle { assertEquals(4, vm.amp.value.loadedFrom.value) }
        shot("banques")
        rule.runOnIdle { vm.openSettings(true) }
        rule.onNodeWithText("Mode démo").assertExists()
        shot("reglages")
    }

    @Test fun regleUnBoutonEtEnregistre() {
        start()
        rule.runOnIdle { vm.selectTab(Tab.TONE) }
        shot("effets-paysage")
        val before = vm.amp.value.live.value!!.param("Amp", "DriveState")!!.record.asFloat
        rule.onNodeWithTag("knob_DriveState").performTouchInput { swipeUp(centerY, centerY - 80f) }
        val after = vm.amp.value.live.value!!.param("Amp", "DriveState")!!.record.asFloat
        assertTrue("$before -> $after", after > before)
        rule.runOnIdle { vm.amp.value.save(3, "Essai") ; vm.load(0); vm.load(3) }
        assertEquals(after, vm.amp.value.live.value!!.param("Amp", "DriveState")!!.record.asFloat, 1e-6f)
    }

    @Test fun sansAmpliLesCommandesSontInertes() {
        rule.runOnIdle { vm.setDemo(false) }
        start()
        rule.onNodeWithTag("channel_A").assertIsNotEnabled()
        shot("non-connecte")
    }
}
