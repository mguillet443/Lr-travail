package fr.pedalamp.audio

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Fichier WAV 16 bits écrit au fil de l'eau. L'en-tête est remis à jour chaque seconde : une coupure laisse un fichier lisible. */
class WavWriter(file: File, private val rate: Int, private val channels: Int) : Closeable {
    private val out = RandomAccessFile(file, "rw").apply { setLength(0) }
    private var data = 0L
    private var synced = 0L
    private var bytes = ByteBuffer.allocate(0)

    val seconds: Float get() = data / (2f * channels * rate)

    init { header() }

    fun write(x: ShortArray, n: Int) {
        if (bytes.capacity() < n * 2) bytes = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.clear()
        for (i in 0 until n) bytes.putShort(x[i])
        out.write(bytes.array(), 0, n * 2)
        data += n * 2
        if (data - synced > 2L * channels * rate) header()
    }

    private fun header() {
        val b = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt((data + 36).toInt()).put("WAVEfmt ".toByteArray()).putInt(16)
        b.putShort(1).putShort(channels.toShort()).putInt(rate).putInt(rate * channels * 2).putShort((channels * 2).toShort()).putShort(16)
        b.put("data".toByteArray()).putInt(data.toInt())
        out.seek(0); out.write(b.array()); out.seek(HEADER + data)
        synced = data
    }

    override fun close() { try { header() } finally { out.close() } }

    companion object {
        const val HEADER = 44

        /** Durée d'un fichier produit ici, ou null si ce n'en est pas un. */
        fun seconds(file: File): Float? = runCatching {
            RandomAccessFile(file, "r").use { f ->
                val b = ByteArray(HEADER); f.readFully(b)
                if (String(b, 0, 4) != "RIFF") return null
                val perSecond = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getInt(28)
                if (perSecond <= 0) null else (file.length() - HEADER) / perSecond.toFloat()
            }
        }.getOrNull()
    }
}
