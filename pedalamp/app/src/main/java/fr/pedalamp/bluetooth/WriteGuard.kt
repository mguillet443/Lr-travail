package fr.pedalamp.bluetooth

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Seul passage vers la mémoire de l'ampli. Hors de [write], aucune commande d'écriture ne part, d'où qu'elle vienne.
 * Une écriture commencée va au bout même si on verrouille entre-temps : sa remise en état en cas d'échec en dépend.
 */
class WriteGuard {
    @Volatile var readOnly = true
    @Volatile private var open = false
    private val lock = Mutex()

    val busy get() = lock.isLocked

    fun allows(cmd: Int) = cmd != AmplifiProtocol.CMD_LIB_SET_PRESET_FILE || open

    /** Faux si la lecture seule a empêché [block]. */
    suspend fun write(block: suspend () -> Unit): Boolean = lock.withLock {
        if (readOnly) return@withLock false
        open = true
        try { block() } finally { open = false }
        true
    }
}
