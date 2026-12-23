package fr.pedalamp

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.pedalamp.ui.*

class MainActivity : ComponentActivity() {
    private val vm: PedalViewModel by viewModels()

    private fun canConnect() = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /** Les pédaliers Bluetooth arrivent comme des touches de clavier : on les prend avant l'interface. */
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = vm.onKey(event) || super.dispatchKeyEvent(event)

    /** Android coupe le micro d'une application en arrière-plan : mieux vaut une prise finie qu'une prise de silence. */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) vm.studio.stop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        setContent {
            PedalTheme {
                var allowed by remember { mutableStateOf(canConnect()) }
                val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it; if (it) vm.autoConnect() }
                LaunchedEffect(Unit) { if (allowed) vm.autoConnect() else ask.launch(Manifest.permission.BLUETOOTH_CONNECT) }
                App(vm, allowed, { ask.launch(Manifest.permission.BLUETOOTH_CONNECT) }, ::stage)
            }
        }
    }

    /** Sur le pédalier l'écran reste allumé ; en plein écran les barres d'Android disparaissent aussi. */
    private fun stage(awake: Boolean, immersive: Boolean) {
        if (awake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (immersive) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

private fun icon(t: Tab) = when (t) {
    Tab.PEDALS -> Icons.Default.GridView
    Tab.TONE -> Icons.Default.Tune
    Tab.BANKS -> Icons.Default.LibraryMusic
    Tab.TUNER -> Icons.Default.GraphicEq
    Tab.STUDIO -> Icons.Default.Mic
}

@Composable
fun App(vm: PedalViewModel, hasPermission: Boolean, askPermission: () -> Unit, stage: (awake: Boolean, immersive: Boolean) -> Unit) {
    val amp by vm.amp.collectAsStateWithLifecycle()
    val tab by vm.tab.collectAsStateWithLifecycle()
    val settings by vm.settingsOpen.collectAsStateWithLifecycle()
    var full by rememberSaveable { mutableStateOf(false) }
    val onPedals = tab == Tab.PEDALS && !settings
    val immersive = full && onPedals
    val studio by vm.studio.state.collectAsStateWithLifecycle()
    val awake = onPedals || studio.active
    LaunchedEffect(awake, immersive) { stage(awake, immersive) }
    BackHandler(settings) { vm.openSettings(false) }
    BackHandler(immersive) { full = false }
    val states = rememberSaveableStateHolder()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val rail = maxWidth > maxHeight || maxWidth >= 600.dp
        val bars = !immersive && !settings
        Scaffold(
            contentWindowInsets = if (immersive) WindowInsets.displayCutout else WindowInsets.safeDrawing,
            bottomBar = {
                if (bars && !rail) NavigationBar {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(t == tab, { vm.selectTab(t) }, { Icon(icon(t), null) }, Modifier.testTag("tab_${t.name}"), label = { Text(t.label) })
                    }
                }
            }
        ) { pad ->
            Row(Modifier.padding(pad).consumeWindowInsets(pad)) {
                if (bars && rail) NavigationRail(windowInsets = WindowInsets(0)) {
                    Spacer(Modifier.weight(1f))
                    Tab.entries.forEach { t ->
                        NavigationRailItem(t == tab, { vm.selectTab(t) }, { Icon(icon(t), null) }, Modifier.testTag("tab_${t.name}"), label = { Text(t.label) })
                    }
                    Spacer(Modifier.weight(1f))
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    key(amp) {
                        if (settings) SettingsScreen(vm, amp, hasPermission, askPermission)
                        else states.SaveableStateProvider(tab) {
                            when (tab) {
                                Tab.PEDALS -> PedalboardScreen(vm, amp, full) { full = !full }
                                Tab.TONE -> ToneScreen(vm, amp)
                                Tab.BANKS -> BanksScreen(vm, amp)
                                Tab.STUDIO -> StudioScreen(vm)
                                Tab.TUNER -> {
                                    val note by amp.tunerNote.collectAsStateWithLifecycle()
                                    val ready by amp.ready.collectAsStateWithLifecycle()
                                    if (ready) TunerPanel(note) else Notice("Ampli non connecté", "L'accordeur écoute la guitare à travers l'ampli.") {
                                        Button({ vm.openSettings(true) }) { Text("Connecter l'ampli") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
