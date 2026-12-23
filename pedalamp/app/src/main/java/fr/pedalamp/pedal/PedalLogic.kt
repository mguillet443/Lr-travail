package fr.pedalamp.pedal

/**
 * Ce que montre le pédalier. [bank] est la banque affichée. [armed] : on a changé de banque sans avoir
 * encore choisi de canal ; le son ne bouge pas tant qu'on n'appuie pas sur A, B, C ou D (comme un FBV).
 * [position] est le canal actif quand on le connaît (un même preset peut figurer à plusieurs endroits).
 */
data class PedalState(val bank: Int = 0, val armed: Boolean = false, val active: Active? = null) {
    data class Active(val bank: Int, val position: Int)
}

/** Nouvel état, et l'emplacement de l'ampli à charger s'il y en a un. */
data class PedalStep(val state: PedalState, val load: Int? = null)

/** Toutes les règles du pédalier, sans Android, donc testables seules. */
object PedalLogic {

    fun moveBank(s: PedalState, list: Setlist, delta: Int): PedalState {
        val bank = (s.bank + delta).mod(list.banks.size)
        // Revenir sur la banque du son actif annule l'attente.
        return s.copy(bank = bank, armed = s.active?.bank != bank)
    }

    fun press(s: PedalState, list: Setlist, position: Int): PedalStep {
        val slot = list.slot(s.bank, position) ?: return PedalStep(s)
        return PedalStep(s.copy(armed = false, active = PedalState.Active(s.bank, position)), slot)
    }

    /** Preset suivant ou précédent, en sautant les cases vides et en bouclant. */
    fun step(s: PedalState, list: Setlist, delta: Int): PedalStep {
        val total = list.banks.size * PER_BANK
        // Sans son actif dans cette liste, « suivant » donne le premier canal de la banque affichée.
        var at = s.active?.let { it.bank * PER_BANK + it.position } ?: (s.bank * PER_BANK - if (delta > 0) 1 else 0)
        repeat(total) {
            at = (at + delta).mod(total)
            val slot = list.slot(at / PER_BANK, at % PER_BANK)
            if (slot != null) {
                val active = PedalState.Active(at / PER_BANK, at % PER_BANK)
                return PedalStep(PedalState(active.bank, false, active), slot)
            }
        }
        return PedalStep(s)
    }

    /**
     * L'ampli joue maintenant [slot] (changé ici, sur ses boutons ou depuis un autre écran ; null si inconnu).
     * L'affichage suit, sauf si on est en train de choisir une banque.
     */
    fun follow(s: PedalState, list: Setlist, slot: Int?): PedalState {
        val now = s.active
        if (slot != null && now != null && list.slot(now.bank, now.position) == slot) return s
        val found = if (slot == null) null else list.banks.withIndex().firstNotNullOfOrNull { (b, row) ->
            row.indexOf(slot).takeIf { it >= 0 }?.let { PedalState.Active(b, it) }
        }
        val bank = if (s.armed || found == null) s.bank else found.bank
        return PedalState(bank.coerceIn(0, list.banks.lastIndex), s.armed && bank != found?.bank, found)
    }

    /** Emplacement du son actif : celui qu'on vient de charger, sinon celui dont le nom est unique dans l'ampli. */
    fun currentSlot(loading: Int?, loadedFrom: Int?, liveName: String?, presets: List<Pair<Int, String>>): Int? =
        loading ?: loadedFrom ?: liveName?.let { n -> presets.filter { it.second == n }.singleOrNull()?.first }
}
