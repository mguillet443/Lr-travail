package fr.pedalamp.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import java.io.File
import java.io.IOException

/** Une entrée son. L'ampli branché en USB en est une ; sinon c'est le micro du téléphone. */
data class InputChoice(val id: Int, val name: String, val usb: Boolean)

interface AudioInput {
    val rate: Int
    val channels: Int
    /** Remplit [x] et donne le nombre d'échantillons lus ; négatif si l'entrée a disparu. */
    fun read(x: ShortArray): Int
    fun close()
}

interface AudioOutput {
    val position: Float
    fun stop()
}

/** Ce que le Studio attend du téléphone ; remplacé par un faux dans les tests. */
interface AudioBackend {
    fun allowed(): Boolean
    fun inputs(): List<InputChoice>
    fun onInputsChanged(listener: (() -> Unit)?)
    fun open(input: InputChoice): AudioInput
    fun play(file: File, onEnd: () -> Unit): AudioOutput
}

class AndroidAudio(private val context: Context) : AudioBackend {
    private val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var callback: AudioDeviceCallback? = null

    override fun allowed() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun devices() = manager.getDevices(AudioManager.GET_DEVICES_INPUTS)

    override fun inputs(): List<InputChoice> = devices().mapNotNull { d ->
        when (d.type) {
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY ->
                InputChoice(d.id, "USB : ${d.productName}", true)
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> InputChoice(d.id, "Prise casque", false)
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> InputChoice(d.id, "Micro du téléphone", false)
            else -> null
        }
    }.distinctBy { it.name }

    override fun onInputsChanged(listener: (() -> Unit)?) {
        callback?.let(manager::unregisterAudioDeviceCallback); callback = null
        if (listener == null) return
        callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = listener()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = listener()
        }.also { manager.registerAudioDeviceCallback(it, null) }
    }

    @SuppressLint("MissingPermission")
    override fun open(input: InputChoice): AudioInput {
        // Une source « brute » : les traitements de voix (réduction de bruit, gain automatique) abîment une guitare.
        val raw = manager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val source = if (raw && !input.usb) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.VOICE_RECOGNITION
        for (stereo in if (input.usb) listOf(true, false) else listOf(false)) for (rate in listOf(48_000, 44_100)) {
            val mask = if (stereo) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
            val min = AudioRecord.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) continue
            val n = if (stereo) 2 else 1
            val r = runCatching { AudioRecord(source, rate, mask, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate * n * 2)) }.getOrNull() ?: continue
            if (r.state == AudioRecord.STATE_INITIALIZED) {
                devices().firstOrNull { it.id == input.id }?.let { r.preferredDevice = it }
                r.startRecording()
                if (r.recordingState == AudioRecord.RECORDSTATE_RECORDING) return object : AudioInput {
                    override val rate = rate
                    override val channels = n
                    override fun read(x: ShortArray) = r.read(x, 0, x.size)
                    override fun close() { runCatching { r.stop() }; r.release() }
                }
            }
            r.release()
        }
        throw IOException("entrée refusée")
    }

    override fun play(file: File, onEnd: () -> Unit): AudioOutput {
        val p = MediaPlayer()
        try {
            p.setDataSource(file.path); p.setOnCompletionListener { onEnd() }; p.prepare(); p.start()
        } catch (e: Exception) { p.release(); throw e }
        return object : AudioOutput {
            override val position get() = runCatching { p.currentPosition / 1000f }.getOrDefault(0f)
            override fun stop() { runCatching { p.stop() }; p.release() }
        }
    }
}
