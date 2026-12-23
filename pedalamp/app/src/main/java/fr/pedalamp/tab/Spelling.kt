package fr.pedalamp.tab

import fr.pedalamp.audio.Key

/** Nom écrit d'une note : [step] compte les lettres depuis le do MIDI 0 (do=0, ré=1…), [alter] vaut -1, 0 ou 1. */
data class Pitch(val step: Int, val alter: Int) {
    val letter get() = step.mod(7)
    val octave get() = step / 7 - 1
}

/** Armure et orthographe des notes selon la tonalité. */
class Spelling(key: Key?) {
    /** Dièses à la clé, négatif pour des bémols. */
    val fifths: Int = key?.let { FIFTHS[(it.root + if (it.minor) 3 else 0) % 12] } ?: 0

    fun of(midi: Int): Pitch {
        val pc = midi.mod(12)
        if (fifths == 6 && pc == 5) return Pitch(midi / 12 * 7 + 2, 1)      // mi dièse
        val i = if (fifths >= 0) SHARP else FLAT
        val natural = NATURAL[i[pc]]
        return Pitch(midi / 12 * 7 + i[pc], pc - natural)
    }

    /** Altération que l'armure donne déjà à une lettre. */
    fun signature(letter: Int): Int = when {
        fifths > 0 && ORDER.indexOf(letter) < fifths -> 1
        fifths < 0 && 6 - ORDER.indexOf(letter) < -fifths -> -1
        else -> 0
    }

    companion object {
        private val FIFTHS = intArrayOf(0, -5, 2, -3, 4, -1, 6, 1, -4, 3, -2, 5)
        private val SHARP = intArrayOf(0, 0, 1, 1, 2, 3, 3, 4, 4, 5, 5, 6)
        private val FLAT = intArrayOf(0, 1, 1, 2, 2, 3, 4, 4, 5, 5, 6, 6)
        private val NATURAL = intArrayOf(0, 2, 4, 5, 7, 9, 11)
        /** Fa do sol ré la mi si : l'ordre des dièses. */
        val ORDER = listOf(3, 0, 4, 1, 5, 2, 6)
    }
}
