package fr.pedalamp.ui

import android.app.Application
import android.content.Context
import android.view.KeyEvent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import fr.pedalamp.audio.AndroidAudio
import fr.pedalamp.audio.AudioBackend
import fr.pedalamp.audio.Studio
import fr.pedalamp.data.AmpController
import fr.pedalamp.data.BluetoothAmp
import fr.pedalamp.data.DemoAmp
import fr.pedalamp.pedal.KeyMap
import fr.pedalamp.pedal.PER_BANK
import fr.pedalamp.pedal.PedalAction
import fr.pedalamp.pedal.PedalLogic
import fr.pedalamp.pedal.PedalState
import fr.pedalamp.pedal.PedalStep
import fr.pedalamp.pedal.Setlist
import fr.pedalamp.pedal.SetlistStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

enum class Tab(val label: String) { PEDALS("Pédalier"), TONE("Effets"), BANKS("Banques"), TUNER("Accordeur"), STUDIO("Studio") }

/** Blocs que porte l'interrupteur d'effet n° i du pédalier, au départ. */
private val DEFAULT_FX = listOf("FX1", "FX2", "FX3", "FX4", "Wah")

@OptIn(ExperimentalCoroutinesApi::class)
class PedalViewModel @JvmOverloads constructor(app: Application, audio: AudioBackend = AndroidAudio(app)) : AndroidViewModel(app) {
    val studio = Studio(audio, File(app.filesDir, "prises"), viewModelScope)
    private val prefs = app.getSharedPreferences("pedalier", Context.MODE_PRIVATE)
    private val store = SetlistStore(File(app.filesDir, "setlists.json"))
    private val real = BluetoothAmp(app)

    private val _amp = MutableStateFlow<AmpController>(if (prefs.getBoolean("demo", false)) DemoAmp(viewModelScope) else real)
    val amp: StateFlow<AmpController> = _amp.asStateFlow()

    private val _tab = MutableStateFlow(Tab.PEDALS)
    val tab: StateFlow<Tab> = _tab.asStateFlow()
    private val _settings = MutableStateFlow(false)
    val settingsOpen: StateFlow<Boolean> = _settings.asStateFlow()
    private val _tuner = MutableStateFlow(false)
    /** Accordeur affiché par-dessus le pédalier. */
    val pedalTuner: StateFlow<Boolean> = _tuner.asStateFlow()

    private val custom = MutableStateFlow(store.load())
    val setlists: StateFlow<List<Setlist>> = combine(custom, _amp.flatMapLatest { it.slotCount }) { c, n -> listOf(Setlist.native(n)) + c }
        .stateIn(viewModelScope, SharingStarted.Eagerly, listOf(Setlist.native(100)) + custom.value)
    private val _listId = MutableStateFlow(prefs.getString("setlist", null) ?: Setlist.NATIVE_ID)
    val setlist: StateFlow<Setlist> = combine(setlists, _listId) { all, id -> all.firstOrNull { it.id == id } ?: all.first() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, setlists.value.firstOrNull { it.id == _listId.value } ?: setlists.value.first())

    private val _pedal = MutableStateFlow(PedalState())
    val pedal: StateFlow<PedalState> = _pedal.asStateFlow()

    val currentSlot: StateFlow<Int?> = _amp.flatMapLatest { a ->
        combine(a.loadingSlot, a.loadedFrom, a.activeTone, a.presets) { l, f, n, p -> PedalLogic.currentSlot(l, f, n, p) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _fx = MutableStateFlow(
        prefs.getString("fx", null)?.split(",")?.takeIf { it.size == DEFAULT_FX.size } ?: DEFAULT_FX
    )
    val fxBlocks: StateFlow<List<String>> = _fx.asStateFlow()

    private val _keys = MutableStateFlow(KeyMap.parse(prefs.getString("keys", null)))
    val keys: StateFlow<KeyMap> = _keys.asStateFlow()
    private val _learning = MutableStateFlow<PedalAction?>(null)
    val learning: StateFlow<PedalAction?> = _learning.asStateFlow()

    private val _readOnly = MutableStateFlow(prefs.getBoolean("readOnly", true))
    /** Protège la mémoire de l'ampli. Activé tant qu'on ne l'a pas désactivé soi-même. */
    val readOnly: StateFlow<Boolean> = _readOnly.asStateFlow()
    fun setReadOnly(on: Boolean) { _readOnly.value = on; _amp.value.setReadOnly(on); prefs.edit().putBoolean("readOnly", on).apply() }

    private var tunerJob: Job? = null

    init {
        Sprites.init(app)
        viewModelScope.launch(Dispatchers.Default) { Sprites.preload() }

        _amp.value.setReadOnly(_readOnly.value)
        viewModelScope.launch {
            combine(currentSlot, setlist) { slot, list -> slot to list }.collect { (slot, list) ->
                _pedal.update { PedalLogic.follow(it, list, slot) }
            }
        }
    }

    // ---- navigation ----

    fun selectTab(t: Tab) { _settings.value = false; _tab.value = t; _tuner.value = false; applyTuner(); if (t != Tab.STUDIO) studio.stopListening() }
    fun openSettings(open: Boolean) { _settings.value = open; _learning.value = null; applyTuner() }
    fun toggleTuner() { _tuner.value = !_tuner.value; applyTuner() }

    /** L'accordeur de l'ampli ne tourne que pendant qu'on le regarde. */
    private fun applyTuner() {
        val want = !_settings.value && (_tab.value == Tab.TUNER || (_tab.value == Tab.PEDALS && _tuner.value))
        if (want == (tunerJob?.isActive == true)) return
        tunerJob?.cancel(); tunerJob = null
        if (!want) { _amp.value.tuner(false); return }
        tunerJob = viewModelScope.launch {
            _amp.collectLatest { a -> a.ready.collectLatest { if (it) a.tuner(true) } }
        }
    }

    // ---- ampli ou démo ----

    fun setDemo(on: Boolean) {
        if (on == _amp.value.isDemo) return
        prefs.edit().putBoolean("demo", on).apply()
        _amp.value.tuner(false)
        if (on) { real.disconnect(); _amp.value = DemoAmp(viewModelScope) }
        else { _amp.value.close(); real.setReadOnly(_readOnly.value); _amp.value = real; real.autoConnect() }
        _amp.value.setReadOnly(_readOnly.value)
        _pedal.value = PedalState()
    }

    fun autoConnect() { if (!_amp.value.isDemo) real.autoConnect() }

    // ---- pédalier ----

    private fun nameOf(slot: Int) = _amp.value.presets.value.firstOrNull { it.first == slot }?.second

    private fun apply(step: PedalStep) {
        if (step.load != null && !_amp.value.ready.value) return
        _pedal.value = step.state
        step.load?.let { load(it) }
    }

    /** La prise continue quand on change d'onglet : on peut jouer du pédalier en s'enregistrant. */
    fun toggleRecord() = studio.toggleRecord(_amp.value.activeTone.value)

    fun load(slot: Int) = _amp.value.load(slot, nameOf(slot))
    fun press(position: Int) = apply(PedalLogic.press(_pedal.value, setlist.value, position))
    fun bank(delta: Int) { _pedal.update { PedalLogic.moveBank(it, setlist.value, delta) } }
    fun step(delta: Int) = apply(PedalLogic.step(_pedal.value, setlist.value, delta))

    fun toggleBlock(block: String) {
        val a = _amp.value
        if (!a.ready.value) return
        val p = a.live.value?.param(Chain.ROUTING, Chain.switchOf(block)) ?: return
        a.setBool(Chain.ROUTING, p.name, !p.record.asBool)
    }

    fun toggleFx(i: Int) { _fx.value.getOrNull(i)?.let(::toggleBlock) }

    fun assignFx(i: Int, block: String) {
        _fx.update { l -> l.mapIndexed { k, old -> if (k == i) block else old } }
        prefs.edit().putString("fx", _fx.value.joinToString(",")).apply()
    }

    fun perform(a: PedalAction) {
        when (a) {
            PedalAction.PREVIOUS -> step(-1)
            PedalAction.NEXT -> step(1)
            PedalAction.BANK_DOWN -> bank(-1)
            PedalAction.BANK_UP -> bank(1)
            PedalAction.A -> press(0)
            PedalAction.B -> press(1)
            PedalAction.C -> press(2)
            PedalAction.D -> press(3)
            PedalAction.FX1 -> toggleFx(0)
            PedalAction.FX2 -> toggleFx(1)
            PedalAction.FX3 -> toggleFx(2)
            PedalAction.FX4 -> toggleFx(3)
            PedalAction.FX5 -> toggleFx(4)
            PedalAction.TUNER -> toggleTuner()
            PedalAction.RECORD -> toggleRecord()
        }
    }

    // ---- touches physiques ----

    /** Vrai si la touche a été prise en charge. */
    fun onKey(e: KeyEvent): Boolean {
        val learn = _learning.value
        if (learn != null) {
            if (e.keyCode == KeyEvent.KEYCODE_BACK) return false
            if (e.action == KeyEvent.ACTION_UP) { setKeys(_keys.value.learn(learn, e.keyCode)); _learning.value = null }
            return true
        }
        if (_settings.value || _tab.value != Tab.PEDALS) return false
        val a = _keys.value.action(e.keyCode) ?: return false
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) perform(a)
        return true
    }

    fun learn(a: PedalAction?) { _learning.value = a }
    fun forget(a: PedalAction) = setKeys(_keys.value.forget(a))
    fun resetKeys() = setKeys(KeyMap())
    private fun setKeys(k: KeyMap) { _keys.value = k; prefs.edit().putString("keys", k.format()).apply() }

    // ---- banques personnelles ----

    fun selectSetlist(id: String) {
        prefs.edit().putString("setlist", id).apply()
        _pedal.value = PedalState()
        _listId.value = id
        val list = setlists.value.firstOrNull { it.id == id } ?: return
        _pedal.value = PedalLogic.follow(PedalState(), list, currentSlot.value)
    }

    private fun edit(id: String, change: (Setlist) -> Setlist) = put(custom.value.map { if (it.id == id) change(it) else it })
    private fun put(lists: List<Setlist>) {
        custom.value = lists
        viewModelScope.launch(Dispatchers.IO) { synchronized(store) { store.save(custom.value) } }
    }

    /** Nouvelle liste ; [copyOf] reprend les banques d'une autre. */
    fun createSetlist(name: String, copyOf: Setlist? = null) {
        val s = Setlist(UUID.randomUUID().toString(), name.trim().ifEmpty { "Ma liste" }, copyOf?.banks ?: listOf(Setlist.EMPTY_BANK))
        put(custom.value + s)
        prefs.edit().putString("setlist", s.id).apply()
        _pedal.value = PedalState()
        _listId.value = s.id
    }

    fun renameSetlist(id: String, name: String) { if (name.isNotBlank()) edit(id) { it.copy(name = name.trim()) } }
    fun deleteSetlist(id: String) { if (_listId.value == id) selectSetlist(Setlist.NATIVE_ID); put(custom.value.filter { it.id != id }) }
    fun assign(id: String, bank: Int, position: Int, slot: Int?) = edit(id) { it.with(bank, position.coerceIn(0, PER_BANK - 1), slot) }
    fun addBank(id: String) = edit(id) { it.addBank() }
    fun removeBank(id: String, bank: Int) = edit(id) { it.removeBank(bank) }

    override fun onCleared() { studio.close(); _amp.value.tuner(false); real.close(); super.onCleared() }
}
