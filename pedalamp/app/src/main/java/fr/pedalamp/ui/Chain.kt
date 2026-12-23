package fr.pedalamp.ui

import fr.pedalamp.bluetooth.PresetCodec

/** Noms français et ordre de la chaîne de signal. */
object Chain {
    /** Le bloc qui porte les interrupteurs et les niveaux de mélange des autres. */
    const val ROUTING = "GuitarProc"

    private val NAMES = mapOf(
        "Gate" to "Noise gate", "VolumePedal" to "Pédale volume", "Wah" to "Wah", "FX1" to "Effet 1", "FX2" to "Effet 2",
        "FX3" to "Effet 3", "FX4" to "Reverb", "Amp" to "Ampli", "Cab" to "Baffle", "StudioCab" to "Baffle studio",
        "LiveCab" to "Baffle live", "Air" to "Air", "PostComp" to "Compresseur", "PostEQ" to "Égaliseur", ROUTING to "Mélange"
    )

    fun name(block: String) = NAMES[block] ?: block

    fun switchOf(block: String) = (if (block == "StudioCab" || block == "LiveCab") "Cab" else block) + "EnableState"

    /** Blocs que l'ampli sait allumer et éteindre dans ce son. */
    fun switchable(p: PresetCodec.Preset): List<String> = p.blocks().firstOrNull { it.symbol == ROUTING }?.params.orEmpty()
        .filter { it.isBool && it.name.endsWith("EnableState") }.map { it.name.removeSuffix("EnableState") }

    fun isOn(blocks: List<PresetCodec.Block>, block: String): Boolean? =
        blocks.firstOrNull { it.symbol == ROUTING }?.params?.firstOrNull { it.name == switchOf(block) && it.isBool }?.record?.asBool

    /** De la guitare vers la sortie ; un effet réglé « après l'ampli » est rangé après l'ampli. */
    fun ordered(blocks: List<PresetCodec.Block>): List<PresetCodec.Block> {
        val routing = blocks.firstOrNull { it.symbol == ROUTING }
        fun post(name: String) = routing?.params?.firstOrNull { it.name == name + "PostState" && it.isBool }?.record?.asBool
        fun rank(b: String): Int = when (b) {
            "Gate" -> 0
            "VolumePedal" -> if (post("Volume") == true) 60 else 1
            "Wah" -> if (post("Wah") == true) 61 else 2
            "FX1", "FX2", "FX3", "FX4" -> (if (post(b) ?: (b == "FX4")) 60 else 10) + b.last().digitToInt() + 1
            "Amp" -> 30
            "StudioCab" -> 40
            "LiveCab" -> 41
            "Air" -> 42
            "PostComp" -> 80
            "PostEQ" -> 81
            else -> 90
        }
        return blocks.filter { it.symbol != ROUTING }.sortedBy { rank(it.symbol) }
    }

    private val PARAMS = mapOf(
        "Drive" to "Gain", "Bass" to "Basses", "Mid" to "Médiums", "Middle" to "Médiums", "Treble" to "Aigus", "Presence" to "Présence",
        "Volume" to "Volume", "ChannelVolume" to "Volume canal", "Tone" to "Tonalité", "Output" to "Sortie", "Level" to "Niveau",
        "Speed" to "Vitesse", "Rate" to "Vitesse", "Depth" to "Profondeur", "Time" to "Temps", "Feedback" to "Répétitions", "Decay" to "Durée",
        "Predelay" to "Pré-délai", "PreDelay" to "Pré-délai", "Position" to "Position", "Threshold" to "Seuil", "Sustain" to "Sustain"
    )

    /** « DriveState » -> « Gain » ; « FX1MixState » -> « Effet 1 : dosage ». Un nom inconnu reste celui de l'ampli. */
    fun param(raw: String): String {
        val n = raw.removeSuffix("State")
        PARAMS[n]?.let { return it }
        for ((suffix, label) in listOf("Mix" to "dosage", "Post" to "après l'ampli")) {
            if (n.endsWith(suffix) && n != suffix) {
                val b = n.removeSuffix(suffix)
                return (if (b == "Volume") "Pédale volume" else name(b)) + " : " + label
            }
        }
        return n.replace(Regex("(?<=[a-z])(?=[A-Z0-9])|(?<=[0-9])(?=[A-Z])"), " ").replaceFirstChar { it.uppercase() }
    }
}
