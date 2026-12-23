package fr.pedalamp.data

import fr.pedalamp.bluetooth.ParamInfo
import fr.pedalamp.bluetooth.PresetCodec
import fr.pedalamp.bluetooth.ToneFile
import fr.pedalamp.bluetooth.ToneImport
import fr.pedalamp.catalog.ModelNames
import fr.pedalamp.pedal.slotLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sin
import kotlin.random.Random

/** Un ampli imaginaire, pour essayer l'application sans matériel. Tous les sons sont inventés ici. */
class DemoAmp(private val scope: CoroutineScope) : AmpController {
    override val isDemo = true
    override val hardware = MutableStateFlow(
        HardwareState(ConnectionState.CONNECTED, HardwareDevice("Démonstration", "Ampli simulé", "demo"))
    )
    override val status = MutableStateFlow("Mode démo : aucun ampli n'est piloté")
    override val ready = MutableStateFlow(true)
    override val needsLink = MutableStateFlow(false)
    override val firmware = MutableStateFlow<String?>(null)
    override val slotCount = MutableStateFlow(100)
    override val presets = MutableStateFlow((0 until 100).map { it to demoName(it) })
    override val scanProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    override val activeTone = MutableStateFlow<String?>(null)
    override val loadedFrom = MutableStateFlow<Int?>(null)
    override val loadingSlot = MutableStateFlow<Int?>(null)
    override val live = MutableStateFlow<PresetCodec.Preset?>(null)
    override val revision = MutableStateFlow(0)
    override val dirty = MutableStateFlow(false)
    override val paramInfo = MutableStateFlow<Map<String, ParamInfo>>(emptyMap())
    override val masterVolume = MutableStateFlow<Float?>(0.45f)
    override val saveStatus = MutableStateFlow<String?>(null)
    override val undoSlot = MutableStateFlow<Int?>(null)
    override val tunerNote = MutableStateFlow<Float?>(null)

    private val stored = HashMap<Int, ByteArray>()
    private var undoBody: ByteArray? = null
    private var tunerJob: Job? = null

    init { show(0) }

    private fun body(slot: Int) = stored.getOrPut(slot) { build(slot) }

    private fun show(slot: Int) {
        val p = PresetCodec.decode(body(slot), SYMBOLS)
        live.value = p; activeTone.value = p.name; loadedFrom.value = slot; dirty.value = false
        revision.value++
    }

    override fun pairedDevices() = emptyList<HardwareDevice>()
    override fun connect(device: HardwareDevice) {}
    override fun autoConnect() {}
    override fun disconnect() {}
    override fun close() { tunerJob?.cancel() }
    override fun load(slot: Int, label: String?) { if (slot in 0 until 100) show(slot) }
    override fun reload() { loadedFrom.value?.let { show(it) } }
    override fun rescan() {}

    private fun edit(block: String, param: String, change: (PresetCodec.Record) -> Unit) {
        live.value?.param(block, param)?.let { change(it.record); dirty.value = true; revision.value++ }
    }

    override fun setFloat(block: String, param: String, value: Float) = edit(block, param) { it.setFloat(value) }
    override fun setBool(block: String, param: String, value: Boolean) = edit(block, param) { it.setBool(value) }
    override fun setInt(block: String, param: String, value: Int) = edit(block, param) { it.setInt(value) }
    override fun setMaster(value: Float) { masterVolume.value = value }
    override fun modelChoices(block: String) = ModelNames.choices(block, SYMBOLS, emptyList())

    override fun swapModel(block: String, model: String) {
        val p = live.value ?: return
        val from = loadedFrom.value
        val specs = chainOf(p).map { if (it.block == block) Spec(block, model, paramsFor(block, model)) else it }
        live.value = PresetCodec.decode(encode(p.name, specs), SYMBOLS)
        loadedFrom.value = from; dirty.value = true; revision.value++
    }

    override fun symbolName(id: Int) = SYMBOLS.getOrElse(id) { "#$id" }

    override fun save(slot: Int, name: String) {
        if (locked()) return
        val p = live.value ?: return
        undoBody = body(slot); undoSlot.value = slot
        if (name.isNotBlank()) p.name = ascii(name)
        put(slot, p.encode(), p.name)
        loadedFrom.value = slot; activeTone.value = p.name; dirty.value = false; revision.value++
        saveStatus.value = "Enregistré en ${slotLabel(slot)} : « ${p.name} » (démo)"
    }

    private fun put(slot: Int, bytes: ByteArray, name: String) {
        stored[slot] = bytes
        presets.value = presets.value.map { if (it.first == slot) slot to name else it }
    }

    override fun undoSave() {
        if (locked()) return
        val slot = undoSlot.value ?: return
        val b = undoBody ?: return
        put(slot, b, PresetCodec.decode(b, SYMBOLS).name)
        undoSlot.value = null; saveStatus.value = "${slotLabel(slot)} restauré"
    }

    override fun rename(slot: Int, name: String) {
        if (locked()) return
        val p = PresetCodec.decode(body(slot), SYMBOLS)
        p.name = ascii(name); put(slot, p.encode(), p.name)
        if (loadedFrom.value == slot) { activeTone.value = p.name; live.value?.name = p.name; revision.value++ }
    }

    private var readOnly = true
    override fun setReadOnly(on: Boolean) { readOnly = on }
    private fun locked() = readOnly.also { if (it) saveStatus.value = "Lecture seule : rien n'a été modifié dans l'ampli" }

    override val copies = PresetCopies(null)
    override val copyProgress = MutableStateFlow<Pair<Int, Int>?>(null)

    override fun copyNow() {
        if (copyProgress.value != null) return
        copyProgress.value = 0 to 100
        scope.launch {
            val got = (0 until 100).associateWith { i -> copyProgress.value = i to 100; delay(10); CopiedPreset(PresetCodec.decode(body(i), SYMBOLS).name, body(i)) }
            copies.add(PresetCopy("demo", System.currentTimeMillis(), "demo", got, emptyList()))
            copyProgress.value = null
        }
    }

    override fun restore(copy: PresetCopy, slots: List<Int>) {
        if (locked()) return
        val changed = slots.filter { s -> copy.presets[s]?.let { !it.body.contentEquals(body(s)) } == true }
        changed.forEach { s -> copy.presets.getValue(s).let { put(s, it.body, it.name) } }
        undoSlot.value = null
        if (loadedFrom.value in changed && !dirty.value) reload()
        saveStatus.value = if (changed.isEmpty()) "Rien à restaurer : l'ampli est identique à la copie" else "${changed.size} preset(s) restauré(s) (démo)"
    }

    override fun clearSaveStatus() { saveStatus.value = null }
    override fun exportTone() = live.value?.let { p -> ToneFile.fromPreset(p) { symbolName(it) } }

    override fun importTone(file: ToneFile) {
        val idOf: (String) -> Int? = { n -> SYMBOLS.indexOf(n).takeIf { it >= 0 } }
        val p = live.value ?: return
        ToneImport.planSwaps(file, p.blocks(), idOf, "GuitarProc").swaps.forEach { swapModel(it.slot, it.model) }
        ToneImport.planParams(file, live.value!!.blocks(), emptyMap(), idOf).sets.forEach { s ->
            when (s.kind) {
                ToneImport.Setting.Kind.FLOAT -> setFloat(s.slot, s.presetName, s.value as Float)
                ToneImport.Setting.Kind.BOOL -> setBool(s.slot, s.presetName, s.value as Boolean)
                ToneImport.Setting.Kind.INT -> setInt(s.slot, s.presetName, s.value as Int)
            }
        }
        live.value?.name = file.name; activeTone.value = file.name; dirty.value = true; revision.value++
    }

    override fun tuner(on: Boolean) {
        tunerJob?.cancel(); tunerNote.value = null
        if (on) tunerJob = scope.launch {
            var t = 0
            while (true) { tunerNote.value = 7f + 0.35f * sin(t / 14f) * (1f - (t % 90) / 90f); t++; delay(70) }
        }
    }

    // ---- fabrication des sons ----

    private class Spec(val block: String, val model: String?, val params: List<Pair<String, Any>>)

    private fun chainOf(p: PresetCodec.Preset) = p.blocks().map { b ->
        Spec(b.symbol, b.flow, b.params.map { it.name to (if (it.isBool) it.record.asBool else if (it.isFloat) it.record.asFloat else it.record.asInt) })
    }

    private companion object {
        fun ascii(s: String) = s.filter { it.code in 32..126 }.trim().take(32).ifEmpty { "Preset" }

        val NAMES = listOf(
            "Clair cristal", "Crunch blues", "Lead chantant", "Rythmique metal", "Funk serre", "Country slap", "Ambiance large", "Fuzz desert",
            "Jazz feutre", "Plexi ouvert", "Solo stade", "Shoegaze", "Surf 62", "Texas shuffle", "Drop D lourd", "Nappes lentes"
        )

        fun demoName(i: Int) = NAMES[i % NAMES.size] + if (i >= NAMES.size) " ${i / NAMES.size + 1}" else ""

        val SWITCHES = listOf("Gate", "VolumePedal", "Wah", "FX1", "FX2", "FX3", "FX4", "Amp", "Cab", "PostComp", "PostEQ")
        val PARAMS = listOf(
            "DriveState", "BassState", "MidState", "TrebleState", "PresenceState", "VolumeState", "ToneState", "OutputState",
            "SpeedState", "DepthState", "TimeState", "FeedbackState", "DecayState", "PredelayState", "PositionState",
            "ThresholdState", "SustainState", "LevelState", "LowGainState", "HighGainState"
        )
        val SYMBOLS: List<String> = (
            listOf("GuitarProc", "StudioCab", "GuitarFlow", "ChannelVolumeState") + SWITCHES + SWITCHES.map { it + "EnableState" } +
                (1..4).flatMap { listOf("FX${it}MixState", "FX${it}PostState") } + PARAMS +
                ModelNames.AMPS + ModelNames.EFFECTS + ModelNames.REVERBS + ModelNames.WAHS +
                listOf("4x12BritV30Studio57OnAxis", "2x12BlackfaceStudio421", "1x12TweedStudioU67", "NoiseGate", "Volume", "Comp", "EQ4")
            ).distinct()

        fun paramsFor(block: String, model: String?): List<Pair<String, Any>> {
            val r = Random((block + model).hashCode())
            fun f(vararg n: String) = n.map { it + "State" to (r.nextInt(25, 80) / 100f) as Any }
            val m = model.orEmpty()
            return when {
                block == "Amp" -> f("Drive", "Bass", "Mid", "Treble", "Presence", "Volume")
                block == "Wah" -> f("Position")
                block == "VolumePedal" -> listOf("VolumeState" to 1f)
                block == "FX4" -> f("Decay", "Predelay", "Tone")
                block == "Gate" -> f("Threshold", "Decay")
                block == "PostComp" -> f("Threshold", "Level")
                block == "PostEQ" -> f("LowGain", "Mid", "HighGain")
                block == "StudioCab" -> emptyList()
                listOf("Delay", "Echo", "Eko").any { it in m } -> f("Time", "Feedback", "Bass", "Treble")
                listOf("Comp").any { it in m } -> f("Sustain", "Level")
                listOf("Chorus", "Flang", "Phas", "Trem", "Vibe", "Rotary", "Pann").any { it in m } -> f("Speed", "Depth", "Feedback")
                else -> f("Drive", "Tone", "Output")
            }
        }

        val DEMO_FX1 = listOf("RedComp", "Screamer", "TubeDrive", "FuzzPi", "ClassicDistortion", "KillerZ", "FacialFuzz")
        val DEMO_FX2 = listOf("AnalogChorus", "Phaser", "UVibe", "JetFlanger", "OptoTremolo", "RotaryDrum")
        val DEMO_FX3 = listOf("TapeEcho", "AnalogDelay", "L6DigitalDelay", "L6PingPongDelay", "SweepEcho")

        fun build(i: Int): ByteArray {
            val r = Random(i * 31 + 7)
            fun s(b: String, m: String?) = Spec(b, m, paramsFor(b, m))
            val routing = Spec("GuitarProc", "GuitarFlow",
                SWITCHES.map { it + "EnableState" to (it in setOf("Amp", "Cab", "VolumePedal") || (it.startsWith("FX") && r.nextInt(10) < 5) || (it == "Gate" && i % 4 == 3)) as Any } +
                    (1..4).map { "FX${it}MixState" to r.nextInt(20, 70) / 100f } +
                    (1..4).map { "FX${it}PostState" to (it > 2) } + listOf("ChannelVolumeState" to 0.7f))
            return encode(demoName(i), listOf(
                routing, s("Gate", "NoiseGate"), s("VolumePedal", "Volume"), s("Wah", ModelNames.WAHS[i % ModelNames.WAHS.size]),
                s("FX1", DEMO_FX1[i % DEMO_FX1.size]), s("Amp", ModelNames.AMPS[(i * 7 + 1) % ModelNames.AMPS.size]),
                s("StudioCab", "4x12BritV30Studio57OnAxis"), s("FX2", DEMO_FX2[i % DEMO_FX2.size]), s("FX3", DEMO_FX3[i % DEMO_FX3.size]),
                s("FX4", ModelNames.REVERBS[i % ModelNames.REVERBS.size]), s("PostComp", "Comp"), s("PostEQ", "EQ4")
            ))
        }

        fun encode(name: String, chain: List<Spec>): ByteArray {
            val bb = ByteBuffer.allocate(16_384).order(ByteOrder.LITTLE_ENDIAN)
            fun rec(key: Int, type: Int, v: Int) { bb.putInt(key); bb.putShort(type.toShort()); bb.putInt(v) }
            fun id(n: String) = SYMBOLS.indexOf(n).also { require(it >= 0) { "symbole absent : $n" } }
            rec(PresetCodec.KEY_SECTION, PresetCodec.TYPE_INT, PresetCodec.SECTION_PS)
            val text = (name + '\u0000').toByteArray(Charsets.US_ASCII)
            bb.putInt(0); bb.putShort(PresetCodec.TYPE_STRING.toShort()); bb.putInt(text.size); bb.put(text)
            bb.putInt(PresetCodec.KEY_SECTION_END); bb.putShort(0)
            rec(PresetCodec.KEY_SECTION, PresetCodec.TYPE_INT, PresetCodec.SECTION_DSP)
            for (s in chain) {
                rec(PresetCodec.KEY_BLOCK, PresetCodec.TYPE_ENUM, id(s.block))
                s.model?.let { rec(PresetCodec.KEY_FLOW, PresetCodec.TYPE_ENUM, id(it)) }
                rec(PresetCodec.KEY_PARAM_COUNT, PresetCodec.TYPE_INT, s.params.size)
                for ((n, v) in s.params) when (v) {
                    is Boolean -> rec(id(n), PresetCodec.TYPE_BOOL, if (v) 1 else 0)
                    is Float -> rec(id(n), PresetCodec.TYPE_FLOAT, v.toRawBits())
                    is Int -> rec(id(n), PresetCodec.TYPE_INT, v)
                }
            }
            bb.putInt(PresetCodec.KEY_SECTION_END); bb.putShort(0)
            return bb.array().copyOf(bb.position())
        }
    }
}
