package fr.pedalamp.data

import android.content.Context
import fr.pedalamp.bluetooth.AmplifiBluetoothManager
import fr.pedalamp.bluetooth.ParamInfo
import fr.pedalamp.bluetooth.PresetCodec
import fr.pedalamp.bluetooth.ToneFile
import kotlinx.coroutines.flow.StateFlow

enum class ConnectionState { DISCONNECTED, SCANNING, CONNECTED }

data class HardwareDevice(val name: String, val model: String, val macAddress: String)

data class HardwareState(
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val connectedDevice: HardwareDevice? = null,
    val masterVolume: Float = 6.5f,
    val guitarVolume: Float = 7.0f,
    val bluetoothAudioConnected: Boolean = false,
    val firmwareUpToDate: Boolean = true
)

/** Tout ce que l'interface sait d'un ampli. Deux réalisations : le vrai, en Bluetooth, et la démo. */
interface AmpController {
    val isDemo: Boolean
    val hardware: StateFlow<HardwareState>
    val status: StateFlow<String>
    /** Vrai quand la session est ouverte et que les commandes passent. */
    val ready: StateFlow<Boolean>
    /** Vrai quand il faut que l'utilisateur connecte l'ampli dans les réglages Bluetooth d'Android. */
    val needsLink: StateFlow<Boolean>
    val firmware: StateFlow<String?>

    val slotCount: StateFlow<Int>
    /** Emplacement -> nom. */
    val presets: StateFlow<List<Pair<Int, String>>>
    val scanProgress: StateFlow<Pair<Int, Int>?>
    val activeTone: StateFlow<String?>
    val loadedFrom: StateFlow<Int?>
    val loadingSlot: StateFlow<Int?>

    /** Le son en cours, modifié sur place : [revision] augmente quand il change. */
    val live: StateFlow<PresetCodec.Preset?>
    val revision: StateFlow<Int>
    val dirty: StateFlow<Boolean>
    val paramInfo: StateFlow<Map<String, ParamInfo>>
    val masterVolume: StateFlow<Float?>
    val saveStatus: StateFlow<String?>
    val undoSlot: StateFlow<Int?>
    /** Demi-tons au-dessus de La (0 à 12), null sans note. */
    val tunerNote: StateFlow<Float?>

    fun pairedDevices(): List<HardwareDevice>
    fun connect(device: HardwareDevice)
    fun autoConnect()
    fun disconnect()
    fun close()

    fun load(slot: Int, label: String?)
    fun reload()
    fun rescan()
    fun setFloat(block: String, param: String, value: Float)
    fun setBool(block: String, param: String, value: Boolean)
    fun setInt(block: String, param: String, value: Int)
    fun setMaster(value: Float)
    fun modelChoices(block: String): List<String>
    fun swapModel(block: String, model: String)
    fun symbolName(id: Int): String
    fun save(slot: Int, name: String)
    fun undoSave()
    fun rename(slot: Int, name: String)
    fun clearSaveStatus()

    /** En lecture seule, rien n'est écrit dans la mémoire de l'ampli. C'est l'état de départ. */
    fun setReadOnly(on: Boolean)
    val copies: PresetCopies
    /** (fait, total) pendant une copie des presets. */
    val copyProgress: StateFlow<Pair<Int, Int>?>
    fun copyNow()
    fun restore(copy: PresetCopy, slots: List<Int>)
    fun exportTone(): ToneFile?
    fun importTone(file: ToneFile)
    fun tuner(on: Boolean)
}

/** Le vrai ampli. */
class BluetoothAmp(context: Context) : AmpController {
    private val bt = AmplifiBluetoothManager(context)
    override val isDemo = false
    override val hardware = bt.hardwareState
    override val status = bt.status
    override val ready = bt.ready
    override val needsLink = bt.needsLink
    override val firmware = bt.firmwareVersion
    override val slotCount = bt.slotCount
    override val presets = bt.ampPresets
    override val scanProgress = bt.scanProgress
    override val activeTone = bt.activeTone
    override val loadedFrom = bt.loadedFrom
    override val loadingSlot = bt.loadingSlot
    override val live = bt.livePreset
    override val revision = bt.presetRevision
    override val dirty = bt.dirty
    override val paramInfo = bt.paramInfo
    override val masterVolume = bt.masterVolume
    override val saveStatus = bt.saveStatus
    override val undoSlot = bt.undoSlot
    override val tunerNote = bt.tunerNote

    override fun pairedDevices() = bt.getDiscoveredDevices()
    override fun connect(device: HardwareDevice) = bt.connectToDevice(device)
    override fun autoConnect() = bt.autoConnect()
    override fun disconnect() = bt.disconnect()
    override fun close() = bt.close()
    override fun load(slot: Int, label: String?) = bt.loadStoredPreset(slot, label)
    override fun reload() = bt.refreshLiveTone()
    override fun rescan() = bt.rescanPresets()
    override fun setFloat(block: String, param: String, value: Float) = bt.setLiveParam(block, param, value = value)
    override fun setBool(block: String, param: String, value: Boolean) = bt.setLiveParam(block, param, bool = value)
    override fun setInt(block: String, param: String, value: Int) = bt.setLiveParam(block, param, int = value)
    override fun setMaster(value: Float) = bt.setMasterVolume(value)
    override fun modelChoices(block: String) = bt.modelChoices(block)
    override fun swapModel(block: String, model: String) = bt.swapModel(block, model)
    override fun symbolName(id: Int) = bt.symbolName(id)
    override fun save(slot: Int, name: String) = bt.saveLiveToSlot(slot, name)
    override fun undoSave() = bt.undoLastSave()
    override fun rename(slot: Int, name: String) = bt.renameStoredTone(slot, name)
    override fun clearSaveStatus() = bt.clearSaveStatus()
    override fun setReadOnly(on: Boolean) = bt.setReadOnly(on)
    override val copies = bt.copies
    override val copyProgress = bt.copyProgress
    override fun copyNow() = bt.copyNow()
    override fun restore(copy: PresetCopy, slots: List<Int>) = bt.restoreCopy(copy, slots)
    override fun exportTone() = bt.exportLiveTone()
    override fun importTone(file: ToneFile) = bt.importTone(file)
    override fun tuner(on: Boolean) = if (on) bt.startAmpTuner() else bt.stopAmpTuner()
}
