package fr.pedalamp.pedal

import android.view.KeyEvent

/** Ce qu'une touche physique peut déclencher. */
enum class PedalAction(val label: String) {
    PREVIOUS("Preset précédent"), NEXT("Preset suivant"),
    BANK_DOWN("Banque −"), BANK_UP("Banque +"),
    A("Canal A"), B("Canal B"), C("Canal C"), D("Canal D"),
    FX1("Effet 1"), FX2("Effet 2"), FX3("Effet 3"), FX4("Effet 4"), FX5("Effet 5"),
    TUNER("Accordeur"), RECORD("Enregistrer / arrêter")
}

/**
 * Touches physiques -> actions. Un pédalier Bluetooth « tourne-page » (AirTurn, PageFlip, Donner…) se
 * présente à Android comme un clavier : ses touches habituelles marchent d'emblée, les autres s'apprennent.
 */
data class KeyMap(val keys: Map<Int, PedalAction> = DEFAULTS) {
    fun action(keyCode: Int): PedalAction? = keys[keyCode]
    fun keysOf(a: PedalAction): List<Int> = keys.filterValues { it == a }.keys.toList()

    /** La touche choisie remplace celles que l'action avait, et quitte l'action qu'elle avait. */
    fun learn(a: PedalAction, keyCode: Int) = KeyMap(keys.filterValues { it != a } - keyCode + (keyCode to a))
    fun forget(a: PedalAction) = KeyMap(keys.filterValues { it != a })

    fun format(): String = keys.entries.joinToString(",") { "${it.key}:${it.value.name}" }

    companion object {
        val DEFAULTS = mapOf(
            KeyEvent.KEYCODE_PAGE_UP to PedalAction.PREVIOUS,
            KeyEvent.KEYCODE_DPAD_LEFT to PedalAction.PREVIOUS,
            KeyEvent.KEYCODE_PAGE_DOWN to PedalAction.NEXT,
            KeyEvent.KEYCODE_DPAD_RIGHT to PedalAction.NEXT,
            KeyEvent.KEYCODE_DPAD_DOWN to PedalAction.BANK_DOWN,
            KeyEvent.KEYCODE_DPAD_UP to PedalAction.BANK_UP,
            KeyEvent.KEYCODE_1 to PedalAction.A,
            KeyEvent.KEYCODE_2 to PedalAction.B,
            KeyEvent.KEYCODE_3 to PedalAction.C,
            KeyEvent.KEYCODE_4 to PedalAction.D
        )

        fun parse(text: String?): KeyMap = if (text == null) KeyMap() else KeyMap(
            text.split(",").mapNotNull { e ->
                val (k, a) = e.split(":").takeIf { it.size == 2 } ?: return@mapNotNull null
                val code = k.toIntOrNull() ?: return@mapNotNull null
                PedalAction.entries.firstOrNull { it.name == a }?.let { code to it }
            }.toMap()
        )
    }
}
