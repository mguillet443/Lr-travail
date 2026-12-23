// Issu d'Amplifree (Copyright 2026 Amplifree contributors, Apache License 2.0) ; modifié pour PédalAmp. Voir NOTICE.md.
package fr.pedalamp.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager as SysBluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.SystemClock
import android.util.Log
import fr.pedalamp.BuildConfig
import fr.pedalamp.data.CopiedPreset
import fr.pedalamp.data.PresetCopies
import fr.pedalamp.data.PresetCopy
import fr.pedalamp.data.ConnectionState
import fr.pedalamp.data.HardwareDevice
import fr.pedalamp.data.HardwareState
import fr.pedalamp.catalog.ModelNames
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Talks to an AMPLIFi amplifier over Bluetooth SPP (unofficial; not affiliated
 * with Line 6).
 *
 * Nothing from the manufacturer ships with this app. On connect it:
 *   1. opens the Editor and Librarian streams (see [ServiceStream]),
 *   2. downloads the amp's symbol table (cached in app-private storage),
 *   3. handshakes both services with that table's CRC,
 *   4. reads the tone that is live on the amp right now, and
 *   5. downloads the names of the presets stored on the amp.
 *
 * After that, tones are loaded by reading a stored preset and writing it to the
 * live slot, and individual knobs/switches are changed with single Editor commands.
 */
class AmplifiBluetoothManager(private val context: Context) {

    companion object {
        private const val TAG = "AmplifiBT"
        private val SPP_UUID = UUID.fromString(AmplifiProtocol.SPP_UUID_STRING)
        private const val STEP_TIMEOUT_MS = 4_000L
        private const val KEEPALIVE_QUIET_MS = 2_500L
        private const val LINK_DEAD_MS = 10_000L
        private const val MAX_NAME_LENGTH = 32
        /** A stored tone is a little over a kilobyte; anything much bigger is not one. */
        private const val MAX_STORED_BYTES = 4096
        private const val SESSION_RETRIES = 3
        private const val SESSION_RETRY_WAIT_MS = 10_000L
        /** Slot id the amp uses for device-wide settings such as master volume. */
        private const val GLOBAL_SLOT = -1
        private const val MAX_BACKUPS = 30
        private const val LATE_REPLY_GRACE_MS = 1_000L
        private const val MAX_REOPEN_FAILURES = 3
        private const val NAME_CACHE = "preset_names.json"
        private const val MODEL_CACHE = "models.json"
        private const val SYMBOL_CACHE_PREFIX = "symbols_"
    }

    /** One service's stream plus the plumbing around it. */
    private class Service(val aux: Int) {
        val stream = ServiceStream(aux)
        val parser = RecordParser()
        val responses = Channel<Record>(Channel.UNLIMITED)
        val connected = CompletableDeferred<Unit>()
        /** Completed once the version/handshake exchange for this stream is done: it can take commands. */
        val handshaken = CompletableDeferred<Unit>()
        /** A command timed out, so its late answer may still arrive and be mistaken for the next one. */
        @Volatile var suspect = false
        /** Set when the amp has closed this stream; it answers nothing more until it is reopened. */
        @Volatile var closed = false
        /** Commands are answered strictly in order, so only one may be in flight. */
        val callLock = Mutex()
    }

    // ---- observable state ----------------------------------------------------

    private val _hardwareState = MutableStateFlow(
        HardwareState(
            connectionState = ConnectionState.DISCONNECTED,
            connectedDevice = null,
            masterVolume = 6.5f,
            guitarVolume = 7.0f,
            bluetoothAudioConnected = false,
            firmwareUpToDate = true
        )
    )
    val hardwareState: StateFlow<HardwareState> = _hardwareState.asStateFlow()

    private val _status = MutableStateFlow("Non connecté")
    val status: StateFlow<String> = _status.asStateFlow()

    /** True once both services are initialised and commands can be sent. */
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    /** The tone currently live on the amp, decoded and editable. */
    private val _livePreset = MutableStateFlow<PresetCodec.Preset?>(null)
    val livePreset: StateFlow<PresetCodec.Preset?> = _livePreset.asStateFlow()

    /** Bumped on every change so Compose re-reads the (mutated-in-place) preset. */
    private val _presetRevision = MutableStateFlow(0)
    val presetRevision: StateFlow<Int> = _presetRevision.asStateFlow()

    private val _activeTone = MutableStateFlow<String?>(null)
    val activeTone: StateFlow<String?> = _activeTone.asStateFlow()

    /** Presets stored on the amp: index -> name. */
    private val _ampPresets = MutableStateFlow<List<Pair<Int, String>>>(emptyList())
    val ampPresets: StateFlow<List<Pair<Int, String>>> = _ampPresets.asStateFlow()

    /** (done, total) while the preset list is downloading, else null. */
    private val _scanProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    val scanProgress: StateFlow<Pair<Int, Int>?> = _scanProgress.asStateFlow()

    /** True while the amp's own tuner is engaged and reporting. */
    private val _ampTunerEngaged = MutableStateFlow(false)
    val ampTunerEngaged: StateFlow<Boolean> = _ampTunerEngaged.asStateFlow()

    /** Pitch reported by the amp's own tuner, in Hz; null when no note is detected. */
    private val _tunerNote = MutableStateFlow<Float?>(null)
    val tunerNote: StateFlow<Float?> = _tunerNote.asStateFlow()

    /** True once the tone has been changed here and not yet saved (or re-read from the amp). */
    private val _dirty = MutableStateFlow(false)
    val dirty: StateFlow<Boolean> = _dirty.asStateFlow()

    /** The stored slot the current tone was loaded from, if we know it. */
    private val _loadedFrom = MutableStateFlow<Int?>(null)
    val loadedFrom: StateFlow<Int?> = _loadedFrom.asStateFlow()

    /** How many preset slots the amp has. */
    private val _slotCount = MutableStateFlow(100)
    val slotCount: StateFlow<Int> = _slotCount.asStateFlow()

    /** Progress and outcome of the last save; null when idle. */
    private val _saveStatus = MutableStateFlow<String?>(null)
    val saveStatus: StateFlow<String?> = _saveStatus.asStateFlow()

    /** Slot and bytes of the tone that the last save replaced, so it can be put back. */
    private val _undoSlot = MutableStateFlow<Int?>(null)
    val undoSlot: StateFlow<Int?> = _undoSlot.asStateFlow()
    private var undoBody: ByteArray? = null

    // ---- link state ------------------------------------------------------------

    /** Monotonic clock: unaffected by the wall clock being changed. */
    private fun now(): Long = SystemClock.elapsedRealtime()

    /** An uncaught exception in a coroutine fails the session, not the whole process. */
    private val errorHandler = CoroutineExceptionHandler { _, e -> onUnexpectedError(e) }
    private val appScope = CoroutineScope(Dispatchers.IO + SupervisorJob() + errorHandler)
    @Volatile private var sessionScope = CoroutineScope(Dispatchers.IO + SupervisorJob() + errorHandler)
    /** Identifies the current connection; every loop of an older one sees it change and stops. */
    private val sessionId = java.util.concurrent.atomic.AtomicInteger(0)

    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var input: InputStream? = null
    @Volatile private var output: OutputStream? = null
    @Volatile private var isRunning = false
    @Volatile private var stalled = false
    @Volatile private var lastRx = 0L
    @Volatile private var lastAckProgress = 0L

    // RSMC: one sequence counter, advanced only by payload frames.
    private val txLock = Mutex()
    @Volatile private var txSeq = 0
    @Volatile private var rxSeq = 0
    @Volatile private var peerAck = 0
    @Volatile private var synced = false
    @Volatile private var sawFrame = CompletableDeferred<Unit>()
    @Volatile private var decoder = AmplifiProtocol.RsmcDecoder()

    // Streams. Frames are produced under [streamLock] so counters match send order.
    @Volatile private var editor: Service? = null
    @Volatile private var librarian: Service? = null
    private val streamLock = Mutex()
    @Volatile private var outbox = Channel<ByteArray>(Channel.UNLIMITED)

    private var symbols: SymbolTable? = null
    @Volatile private var tunerActive = false
    /** (slot, param) pairs we have successfully subscribed to this session. */
    private val subscribed: MutableSet<Long> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    @Volatile private var eventParams: Map<Long, PresetCodec.Param> = emptyMap()
    @Volatile private var tunerSlotId = -1
    @Volatile private var tunerNoteId = -1
    @Volatile private var suppressPatchEventsUntil = 0L
    private var patchRefreshJob: Job? = null

    // ---- devices -----------------------------------------------------------------

    @SuppressLint("MissingPermission")
    fun getDiscoveredDevices(): List<HardwareDevice> {
        val adapter = systemAdapter() ?: return emptyList()
        return try {
            adapter.bondedDevices.orEmpty()
                .filter {
                    (it.name ?: "").contains("AMPLIFi", true) ||
                    (it.name ?: "").contains("Line 6", true)
                }
                .map { HardwareDevice(it.name ?: it.address, "AMPLIFi amp", it.address) }
        } catch (e: SecurityException) {
            Log.w(TAG, "BLUETOOTH_CONNECT not granted: ${e.message}"); emptyList()
        } catch (e: Exception) {
            Log.w(TAG, "bonded lookup failed: ${e.message}"); emptyList()
        }
    }

    private fun systemAdapter(): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? SysBluetoothManager)?.adapter

    // ---- connection ----------------------------------------------------------------
    //
    // All connecting, reconnecting and tearing down goes through one actor, which does one thing at a
    // time: before it starts anything it stops the previous attempt completely. That way two attempts
    // can never own the socket and the session state at once, and a Disconnect can never lose a race
    // with an attempt that is half-way through publishing its socket.

    private val linkMonitor = LinkMonitor(context).also { it.onAdapterOn = { onBluetoothOn() } }
    private val prefs = context.getSharedPreferences("ampli", Context.MODE_PRIVATE)

    /** True while we are waiting for the user to connect the amp in Android's Bluetooth settings. */
    private val _needsLink = MutableStateFlow(false)
    val needsLink: StateFlow<Boolean> = _needsLink.asStateFlow()

    private sealed interface ConnCmd {
        class Connect(val device: HardwareDevice, val gen: Int, val delayMs: Long) : ConnCmd
        object Disconnect : ConnCmd
        object Close : ConnCmd
    }

    private val connCmds = Channel<ConnCmd>(Channel.UNLIMITED)

    /** Bumped for every request, so an attempt can tell it has been superseded. */
    private val generation = java.util.concurrent.atomic.AtomicInteger(0)
    private val reconnectQueued = java.util.concurrent.atomic.AtomicBoolean(false)
    /** False after the user taps Disconnect: no automatic reconnects until they connect again. */
    @Volatile private var wantConnected = false
    @Volatile private var lastDevice: HardwareDevice? = null
    /** The socket currently being opened; closing it aborts a blocking connect(). */
    @Volatile private var pendingSocket: BluetoothSocket? = null
    /** Unexpected exceptions in a row, so a bug cannot cause an endless reconnect loop. */
    @Volatile private var errorStreak = 0

    init { appScope.launch { connectionActor() } }

    /** Is the amp connected as far as Android is concerned? */
    fun isLinked(mac: String): Boolean = linkMonitor.isLinked(mac)

    /** Reconnect to the amp used last time, if it is still paired. Call once permissions are in. */
    fun autoConnect() {
        linkMonitor.start()
        if (_hardwareState.value.connectionState != ConnectionState.DISCONNECTED) return
        val mac = prefs.getString("last_mac", null) ?: return
        val dev = getDiscoveredDevices().firstOrNull { it.macAddress == mac } ?: return
        connectToDevice(dev)
    }

    /** Called by the app when the user connects. */
    fun connectToDevice(device: HardwareDevice) {
        wantConnected = true
        lastDevice = device
        errorStreak = 0
        prefs.edit().putString("last_mac", device.macAddress).apply()
        enqueueConnect(device, 0)
    }

    private fun enqueueConnect(device: HardwareDevice, delayMs: Long) {
        val gen = generation.incrementAndGet()
        abortPendingConnect()
        connCmds.trySend(ConnCmd.Connect(device, gen, delayMs))
    }

    private fun abortPendingConnect() {
        try { pendingSocket?.close() } catch (_: Exception) {}
    }

    private fun current(gen: Int) = gen == generation.get() && wantConnected

    private suspend fun connectionActor() {
        var job: Job? = null
        for (cmd in connCmds) {
            // Stop whatever is running, completely, before starting the next thing.
            abortPendingConnect()
            job?.cancelAndJoin(); job = null
            when (cmd) {
                is ConnCmd.Connect -> {
                    reconnectQueued.set(false)
                    job = appScope.launch {
                        if (cmd.delayMs > 0) delay(cmd.delayMs)
                        if (current(cmd.gen)) connectLoop(cmd.device, cmd.gen)
                    }
                }
                ConnCmd.Disconnect -> { stopTunerBeforeClosing(); teardown("Non connecté") }
                ConnCmd.Close -> { stopTunerBeforeClosing(); teardown("Non connecté"); appScope.cancel(); return }
            }
        }
    }

    /** Leave the amp's tuner off when we go away. */
    private suspend fun stopTunerBeforeClosing() {
        if (tunerActive && isRunning) withTimeoutOrNull(1_500) { doStopTuner() }
    }

    /** The user asked to disconnect: stay disconnected until they connect again. */
    fun disconnect() {
        wantConnected = false
        generation.incrementAndGet()
        _needsLink.value = false
        abortPendingConnect()
        connCmds.trySend(ConnCmd.Disconnect)
    }

    /** Release everything; the manager cannot be used afterwards. Call when its owner is cleared. */
    fun close() {
        wantConnected = false
        generation.incrementAndGet()
        abortPendingConnect()
        connCmds.trySend(ConnCmd.Close)
        linkMonitor.stop()
    }

    /** The link dropped by itself (or a safety net fired): get back without bothering the user. */
    private fun requestReconnect(reason: String) {
        val device = lastDevice ?: return
        if (!wantConnected) return
        if (!reconnectQueued.compareAndSet(false, true)) return          // one is already on its way
        Log.w(TAG, "reconnecting: $reason")
        _status.value = "Connexion perdue. Reconnexion…"
        enqueueConnect(device, 1_000)
    }

    /** Bluetooth was switched back on while we wanted to be connected. */
    private fun onBluetoothOn() {
        val device = lastDevice ?: return
        if (wantConnected && _hardwareState.value.connectionState == ConnectionState.DISCONNECTED) {
            enqueueConnect(device, 1_500)
        }
    }

    /** Anything uncaught in a coroutine: log it and fail the session, never the whole process. */
    private fun onUnexpectedError(e: Throwable) {
        Log.e(TAG, "unexpected error: ${e.message}", e)
        if (++errorStreak <= 3) requestReconnect("unexpected error") else fail("Erreur interne. Touchez l'ampli pour réessayer.")
    }

    private enum class ConnectOutcome { ESTABLISHED, NOT_ACCEPTED, STOPPED, LINK_RESTORED }

    /**
     * Open the link, retrying quietly. A first RFCOMM attempt right after the amp powers up, or just
     * after Android has connected it, often fails and then succeeds; giving up at the first error is
     * a big part of why the manufacturer's app felt flaky. If it still will not open and Android does
     * not list the amp as connected, ask the user to connect it and carry on automatically when they
     * do. If the amp accepts the link but not a session (it keeps a cut-off one open for a while),
     * wait and try again a few times.
     */
    private suspend fun connectLoop(device: HardwareDevice, gen: Int) {
        var sessionTries = 0
        while (current(gen)) {
            val outcome = connectOnce(device, gen)
            when (SessionRetry.decide(outcome.toPolicy(), sessionTries, SESSION_RETRIES)) {
                SessionRetry.Action.DONE -> return
                SessionRetry.Action.RETRY_NOW -> Unit
                SessionRetry.Action.WAIT_AND_RETRY -> {
                    sessionTries++
                    _status.value = "En attente de l'ampli…"
                    delay(SESSION_RETRY_WAIT_MS)
                }
                SessionRetry.Action.GIVE_UP -> {
                    fail("L'ampli a refusé la connexion. Éteignez-le, rallumez-le et réessayez.")
                    return
                }
            }
        }
    }

    private fun ConnectOutcome.toPolicy() = when (this) {
        ConnectOutcome.ESTABLISHED -> SessionRetry.Outcome.ESTABLISHED
        ConnectOutcome.NOT_ACCEPTED -> SessionRetry.Outcome.NOT_ACCEPTED
        ConnectOutcome.STOPPED -> SessionRetry.Outcome.STOPPED
        ConnectOutcome.LINK_RESTORED -> SessionRetry.Outcome.LINK_RESTORED
    }

    @SuppressLint("MissingPermission")
    private suspend fun connectOnce(device: HardwareDevice, gen: Int): ConnectOutcome {
        teardown("Connexion à ${device.name}…")
        _needsLink.value = false
        _hardwareState.value = _hardwareState.value.copy(
            connectionState = ConnectionState.SCANNING, connectedDevice = device
        )
        linkMonitor.start()

        val adapter = systemAdapter()
        if (adapter == null || !adapter.isEnabled) {
            fail("Le Bluetooth est coupé. Activez-le, la reconnexion est automatique."); return ConnectOutcome.STOPPED
        }

        var tries = 0
        var opened: BluetoothSocket? = null
        while (current(gen) && opened == null) {
            _status.value = if (tries == 0) "Connexion à ${device.name}…"
                            else "Connexion à ${device.name}… (essai ${tries + 1})"
            var sock: BluetoothSocket? = null
            try {
                sock = adapter.getRemoteDevice(device.macAddress).createInsecureRfcommSocketToServiceRecord(SPP_UUID)
                pendingSocket = sock
                sock.connect()
                opened = sock
            } catch (e: SecurityException) {
                closeQuietly(sock)
                if (!current(gen)) return ConnectOutcome.STOPPED
                // Retrying cannot fix a missing permission, so say so instead of "can't reach".
                Log.w(TAG, "Bluetooth permission problem: ${e.message}")
                fail("L'autorisation « Appareils à proximité » est nécessaire. Accordez-la dans les réglages de l'application.")
                return ConnectOutcome.STOPPED
            } catch (e: Exception) {
                closeQuietly(sock)             // never leak the half-open socket
                if (!current(gen)) return ConnectOutcome.STOPPED   // we were told to stop: connect() was aborted
                Log.w(TAG, "RFCOMM connect failed (try ${tries + 1}): ${e.message}")
                val wait = ReconnectPolicy.delayMs(tries)
                tries++
                // Not connected in Android and a quiet retry did not help: stop hammering, ask
                // the user, and resume on their connect event.
                if (tries >= 2 && !linkMonitor.isLinked(device.macAddress)) {
                    return if (awaitUserLink(device, gen)) ConnectOutcome.LINK_RESTORED else ConnectOutcome.STOPPED
                }
                if (wait == null || tries >= ReconnectPolicy.MAX_ATTEMPTS) {
                    fail("Ampli injoignable. Vérifiez qu'il est allumé et à portée, puis touchez-le à nouveau.")
                    return ConnectOutcome.STOPPED
                }
                delay(wait)
            } finally {
                pendingSocket = null
            }
        }
        val s = opened ?: return ConnectOutcome.STOPPED
        if (!current(gen)) { closeQuietly(s); return ConnectOutcome.STOPPED }

        // Everything that belongs to one connection is created fresh here, and the old session's
        // loops are retired by the new session id, so nothing leaks from one session into the next.
        val sid = sessionId.incrementAndGet()
        sessionScope = CoroutineScope(Dispatchers.IO + SupervisorJob() + errorHandler)
        tunerOps = Channel(Channel.UNLIMITED)
        sessionScope.launch { for (on in tunerOps) { if (on) doStartTuner() else doStopTuner() } }
        subscribed.clear(); eventParams = emptyMap(); badSlots.clear()
        recovering = false; reopenFailures = 0
        decoder = AmplifiProtocol.RsmcDecoder()
        socket = s; input = s.inputStream; output = s.outputStream
        isRunning = true; stalled = false; synced = false
        txSeq = 0; rxSeq = 0; peerAck = 0
        lastRx = now(); lastAckProgress = now()
        outbox = Channel(Channel.UNLIMITED)
        editor = null; librarian = null

        _hardwareState.value = _hardwareState.value.copy(
            connectionState = ConnectionState.CONNECTED,
            connectedDevice = device, bluetoothAudioConnected = true
        )
        val inp = s.inputStream; val dec = decoder
        sessionScope.launch { readLoop(sid, inp, dec) }

        // A previous session that ended badly (app killed mid-transfer) can leave the amp
        // half-way through a conversation. End it explicitly before starting ours.
        sendRaw(AmplifiProtocol.IAP_STOP); delay(500)
        sendRaw(AmplifiProtocol.IAP_OK); delay(300)
        sendRaw(AmplifiProtocol.IAP_START); delay(600)
        if (!syncToPeer()) return ConnectOutcome.STOPPED
        sessionScope.launch { for (p in outbox) { if (isRunning) sendPayload(p) } }
        sessionScope.launch { keepAlive(sid) }

        return when (startSession(device)) {
            SessionStart.OK -> { errorStreak = 0; ConnectOutcome.ESTABLISHED }
            SessionStart.NOT_ACCEPTED -> ConnectOutcome.NOT_ACCEPTED
            SessionStart.FAILED -> ConnectOutcome.STOPPED
        }
    }

    private fun closeQuietly(s: BluetoothSocket?) { try { s?.close() } catch (_: Exception) {} }

    /**
     * The amp is paired but Android has not connected it: prompt, then wait for the connection.
     * Returns true when it connected (and the caller should try again).
     */
    private suspend fun awaitUserLink(device: HardwareDevice, gen: Int): Boolean {
        _needsLink.value = true
        _status.value = "Connectez ${device.name} dans les réglages Bluetooth (touchez-le jusqu'à voir " +
                        "« Connecté »). La suite est automatique."
        _hardwareState.value = _hardwareState.value.copy(
            connectionState = ConnectionState.DISCONNECTED, bluetoothAudioConnected = false
        )
        // Wait up to ten minutes, e.g. while the user switches the amp on or visits settings.
        val linked = linkMonitor.awaitLinked(device.macAddress, 10 * 60_000L)
        if (!current(gen)) return false
        if (!linked) {
            _needsLink.value = false
            _status.value = "L'ampli ne s'est pas connecté. Touchez-le pour réessayer."
            return false
        }
        delay(1_500)                       // let the amp finish bringing its services up
        _needsLink.value = false
        return current(gen)
    }

    /** Give up for now: show [msg], release the link, and leave the app in a clean disconnected state. */
    private fun fail(msg: String) {
        Log.w(TAG, msg)
        teardown(msg)
    }

    /**
     * Close everything that belongs to the current session. Safe to call more than once; runs on
     * whichever IO thread asks (never the UI thread) because it writes to and closes the socket.
     */
    private fun teardown(status: String) {
        val wasRunning = isRunning
        synchronized(loadLock) { wantedLoad = null; loadJob = null; _loadingSlot.value = null }
        isRunning = false
        sessionId.incrementAndGet()              // retires every loop of the old session
        _ready.value = false
        tunerActive = false
        val out = output
        try { if (wasRunning) { out?.write(AmplifiProtocol.IAP_STOP); out?.flush() } } catch (_: Exception) {}
        sessionScope.cancel()
        outbox.close()
        try { input?.close() } catch (_: Exception) {}
        try { out?.close() } catch (_: Exception) {}
        try { socket?.close() } catch (_: Exception) {}
        input = null; output = null; socket = null
        editor = null; librarian = null
        synchronized(senderLock) { pendingParams.clear(); senderJob = null }
        _dirty.value = false
        _loadedFrom.value = null
        _undoSlot.value = null; undoBody = null
        _scanProgress.value = null
        _tunerNote.value = null
        _ampTunerEngaged.value = false
        _hardwareState.value = _hardwareState.value.copy(
            connectionState = ConnectionState.DISCONNECTED,
            connectedDevice = null, bluetoothAudioConnected = false
        )
        _status.value = status
    }

    // ---- RSMC link ---------------------------------------------------------------------

    /**
     * Adopt the amp's live RSMC counters. It does not reset them when a client
     * reconnects, so starting at seq 1 would be ignored; and it only speaks in reply to
     * a frame from us, so we probe rather than wait.
     */
    private suspend fun syncToPeer(timeoutMs: Long = 4000): Boolean {
        val deadline = now() + timeoutMs
        var heard = false
        while (now() < deadline) {
            sawFrame = CompletableDeferred()
            sendHeartbeat()
            if (withTimeoutOrNull(400) { sawFrame.await() } != null) { heard = true; break }
        }
        if (!heard) {
            fail("L'ampli ne répond pas. Redémarrez-le, reconnectez-le dans les réglages Bluetooth et réessayez.")
            return false
        }
        txLock.withLock { txSeq = peerAck }
        synced = true
        Log.i(TAG, "synced: txSeq=$txSeq rxSeq=$rxSeq")
        return true
    }

    /**
     * The amp only speaks when spoken to: its idle heartbeats are replies to ours, so a single lost
     * frame ends the exchange and the link goes quiet while looking connected. Probe it when it falls
     * silent, and treat a long silence, or frames that are never acknowledged, as a dead link.
     */
    private suspend fun keepAlive(sid: Int) {
        lastRx = now()
        while (sessionId.get() == sid && isRunning) {
            delay(1_000)
            if (sessionId.get() != sid) return
            sendStreamHeartbeats()
            checkStreams()
            val quiet = now() - lastRx
            if (quiet > KEEPALIVE_QUIET_MS) {
                if (BuildConfig.DEBUG) Log.d(TAG, "quiet for ${quiet}ms, probing")
                sendHeartbeat()
            }
            val unacked = ((txSeq - peerAck) and 0xFF) > 0
            if (quiet > LINK_DEAD_MS || (unacked && now() - lastAckProgress > LINK_DEAD_MS)) {
                Log.w(TAG, "no progress from the amp (quiet for ${quiet}ms)")
                requestReconnect("no word from the amp")
                return
            }
        }
    }

    @Volatile private var recovering = false
    @Volatile private var reopenFailures = 0

    private fun markClosed(svc: Service, why: String) {
        if (svc.closed) return
        Log.w(TAG, "$why: the ${if (svc.aux == AmplifiProtocol.AUX_EDITOR) "editor" else "preset"} stream will be reopened")
        svc.closed = true
    }

    /** If a stream was closed (by the amp, or because it broke), open it again, one at a time. */
    private fun checkStreams() {
        if (recovering || !_ready.value) return
        val dead = listOfNotNull(librarian, editor).firstOrNull { it.closed } ?: return
        recovering = true
        val sid = sessionId.get()
        sessionScope.launch {
            try {
                if (reopenStream(dead.aux)) reopenFailures = 0
                else if (++reopenFailures >= MAX_REOPEN_FAILURES && sessionId.get() == sid) {
                    requestReconnect("a stream would not reopen")
                }
            } finally { recovering = false }
        }
    }

    /**
     * Open [aux]'s stream again with a fresh connect and repeat that service's handshake. The
     * amp is happy to start a new stream on a port it has closed.
     */
    private suspend fun reopenStream(aux: Int): Boolean {
        val table = symbols ?: return false
        val isEditor = aux == AmplifiProtocol.AUX_EDITOR
        val name = if (isEditor) "editor" else "preset"
        Log.i(TAG, "reopening the $name stream")
        val svc = Service(aux)
        if (!isEditor) svc.parser.skip = AmplifiProtocol.LIBRARIAN_HELLO.size
        if (isEditor) editor = svc else librarian = svc
        var ok = false
        try {
            streamLock.withLock { outbox.trySend(svc.stream.connectSegment()) }
            if (withTimeoutOrNull(STEP_TIMEOUT_MS) { svc.connected.await() } == null) {
                Log.w(TAG, "the amp did not accept a new $name stream"); return false
            }
            if (!isEditor) {
                if (!streamWrite(svc, AmplifiProtocol.LIBRARIAN_HELLO)) return false
                withTimeoutOrNull(STEP_TIMEOUT_MS) { while (svc.parser.skip > 0) delay(20) }
            }
            call(svc, AmplifiProtocol.CMD_GET_VERSION) ?: run { Log.w(TAG, "$name stream: no version reply"); return false }
            val hs = call(svc, AmplifiProtocol.CMD_HANDSHAKE, table.crcBytes())
            if (hs == null || hs.result != 0) { Log.w(TAG, "$name stream: handshake failed"); return false }
            svc.handshaken.complete(Unit)
            ok = true
        } finally {
            if (!ok) svc.closed = true       // so it is tried again, and eventually escalated
        }
        Log.i(TAG, "the $name stream is back")
        if (isEditor) {
            subscribed.clear()
            startSubscribe()
            readMaster()
        } else {
            // The tone list may have been cut short when the stream closed; finish it.
            val mac = connectedMac()
            if (mac != null && _ampPresets.value.size < _slotCount.value) {
                sessionScope.launch { scanPresets(mac, _slotCount.value) }
            }
        }
        return true
    }


    /** Keep both streams alive from our side too; see [ServiceStream.heartbeatSegment]. */
    private suspend fun sendStreamHeartbeats() {
        for (svc in listOfNotNull(editor, librarian)) {
            if (!svc.connected.isCompleted) continue
            streamLock.withLock { outbox.trySend(svc.stream.heartbeatSegment()) }
        }
    }

    private suspend fun readLoop(sid: Int, inp: InputStream, dec: AmplifiProtocol.RsmcDecoder) = withContext(Dispatchers.IO) {
        val buf = ByteArray(4096)
        while (sessionId.get() == sid) {
            val n = try { inp.read(buf) } catch (e: Exception) {
                if (sessionId.get() == sid) Log.w(TAG, "read failed: ${e.message}")
                -1
            }
            if (n < 0) {
                if (sessionId.get() == sid) { Log.w(TAG, "link closed"); requestReconnect("link closed") }
                break
            }
            for (f in dec.push(buf, n)) {
                if (sessionId.get() != sid) break
                onRsmcFrame(f)
            }
        }
    }

    private suspend fun onRsmcFrame(f: AmplifiProtocol.RsmcFrame) {
        lastRx = now()
        if (BuildConfig.DEBUG) Log.d("AmplifiRX",
            "rsmc seq=${f.seq} ack=${f.ack} len=${f.payload.size} rxSeq=$rxSeq txSeq=$txSeq")
        if (f.ack != peerAck || ((txSeq - f.ack) and 0xFF) == 0) lastAckProgress = now()
        peerAck = f.ack
        if (!synced) {
            rxSeq = f.seq                     // before sync we just track the amp's position
        } else if (f.payload.isNotEmpty()) {
            val expected = (rxSeq + 1) and 0xFF
            if (f.seq == expected) { rxSeq = f.seq; dispatchPayload(f.payload) }
            // seq == rxSeq is a retransmission and anything else is a gap; either way we
            // just re-ack and let the amp resend.
        }
        sendHeartbeat()
        if (!sawFrame.isCompleted) sawFrame.complete(Unit)
    }

    /** Never send more than the amp's 8-frame window beyond its last ack. */
    private suspend fun awaitWindow(timeoutMs: Long = 3000): Boolean {
        val deadline = now() + timeoutMs
        while (now() < deadline) {
            if (((txSeq - peerAck) and 0xFF) < AmplifiProtocol.WINDOW - 1) return true
            delay(10)
        }
        Log.w(TAG, "RSMC window stalled: txSeq=$txSeq peerAck=$peerAck")
        stalled = true
        // A stall means the amp stopped acknowledging us: replace the session rather than carry on
        // looking connected while every command is dropped.
        requestReconnect("RSMC window stalled")
        return false
    }

    private suspend fun sendPayload(payload: ByteArray) {
        if (stalled || !awaitWindow()) return
        if (BuildConfig.DEBUG) for (f in Bsp.splitFrames(payload)) Segment.parse(f)?.let {
            Log.d("AmplifiRX", "out aux=${it.aux.toString(16)} type=${it.type} ctr=${it.ctr} " +
                "fl=${it.flags.toString(16)} win=${it.window} len=${it.payload.size}")
        }
        // Take the sequence number and write the frame in one step, so frames reach the amp in the
        // order their numbers were handed out.
        txLock.withLock {
            txSeq = (txSeq + 1) and 0xFF
            sendRaw(AmplifiProtocol.packRsmcFrame(txSeq, rxSeq, (rxSeq + AmplifiProtocol.WINDOW) and 0xFF, AmplifiProtocol.padTo4(payload)))
        }
    }

    private suspend fun sendHeartbeat() {
        txLock.withLock {
            sendRaw(AmplifiProtocol.packRsmcFrame(txSeq, rxSeq, (rxSeq + AmplifiProtocol.WINDOW) and 0xFF))
        }
    }

    /** Write one frame. A failed write means the amp never saw it, so the link is no longer trustworthy. */
    private fun sendRaw(bytes: ByteArray): Boolean {
        val out = output ?: return false
        return try { out.write(bytes); out.flush(); true }
        catch (e: Exception) {
            Log.e(TAG, "write failed: ${e.message}")
            if (isRunning) requestReconnect("write failed")
            false
        }
    }

    // ---- streams -------------------------------------------------------------------------

    private fun serviceForSrc(src: Int): Service? = when (src) {
        AmplifiProtocol.SRC_EDITOR -> editor
        AmplifiProtocol.SRC_LIBRARIAN -> librarian
        else -> null
    }

    /**
     * An RSMC payload may carry several BSP frames back to back (about one in eight
     * does), so split before routing: reading only the first drops the rest.
     */
    private suspend fun dispatchPayload(payload: ByteArray) {
        val touched = linkedSetOf<Service>()
        for (frame in Bsp.splitFrames(payload)) {
            val seg = Segment.parse(frame) ?: continue
            val svc = serviceForSrc(seg.aux) ?: continue
            val inbound = svc.stream.onFrame(frame)
            if ((seg.flags and ServiceStream.FLAG_CLOSED) != 0 && seg.type == 1) markClosed(svc, "the amp closed it")
            if (svc.stream.broken) markClosed(svc, "a segment was lost")
            if (BuildConfig.DEBUG) Log.d("AmplifiRX", "in  aux=${seg.aux.toString(16)} type=${seg.type} ctr=${seg.ctr} " +
                "fl=${seg.flags.toString(16)} win=${seg.window} len=${seg.payload.size} new=${inbound.newBytes.size}")
            if (inbound.isConnect && !svc.connected.isCompleted) svc.connected.complete(Unit)
            if (inbound.newBytes.isEmpty()) continue
            touched += svc
            for (rec in svc.parser.feed(inbound.newBytes)) route(svc, rec)
            if (svc.parser.broken) markClosed(svc, "unreadable data")
        }
        // Tell the amp how much we have consumed, or it stops sending after 4 KB.
        for (svc in touched) {
            if (svc.stream.needsAck()) streamLock.withLock { outbox.trySend(svc.stream.ackSegment()) }
        }
    }

    private fun route(svc: Service, rec: Record) {
        if (rec.type == Record.TYPE_RESPONSE) {
            svc.responses.trySend(rec)
        } else {
            if (BuildConfig.DEBUG) Log.d("AmplifiRX", "event svc=${svc.aux.toString(16)} type=${rec.type} len=${rec.data.size} " +
                rec.data.take(24).joinToString("") { "%02x".format(it) })
            onEvent(svc, rec)
        }
    }

    /** Write bytes to a service's stream, respecting the MTU and the amp's flow-control credit. */
    private suspend fun streamWrite(svc: Service, data: ByteArray, timeoutMs: Long = 10_000): Boolean {
        var off = 0
        val deadline = now() + timeoutMs
        while (off < data.size) {
            if (stalled || !isRunning) return false
            var sent = 0
            streamLock.withLock {
                val n = minOf(data.size - off, svc.stream.credit(), svc.stream.maxSegment())
                if (n > 0) { outbox.trySend(svc.stream.dataSegment(data, off, n)); sent = n }
            }
            if (sent > 0) { off += sent; continue }
            if (now() > deadline) {
                Log.w(TAG, "no flow-control credit from the amp for ${timeoutMs}ms")
                return false
            }
            delay(10)
        }
        return true
    }

    /** Send one command and wait for its response (they are answered in order). */
    private suspend fun call(
        svc: Service, cmd: Int, args: ByteArray = ByteArray(0), timeoutMs: Long = STEP_TIMEOUT_MS
    ): Record? = svc.callLock.withLock {
        if (svc.closed) return@withLock null
        // Le numéro 0x0C veut dire autre chose pour l'éditeur : seul le service des presets est concerné.
        if (svc.aux == AmplifiProtocol.AUX_LIBRARIAN && !guard.allows(cmd)) { Log.w(TAG, "write refused: read-only"); return@withLock null }
        if (svc.suspect) {
            // The previous command timed out, so its answer may still be on its way. Give it a
            // moment, then throw it away so it cannot be mistaken for this command's answer.
            delay(LATE_REPLY_GRACE_MS)
            svc.suspect = false
        }
        while (svc.responses.tryReceive().isSuccess) { /* discard stale */ }
        if (!streamWrite(svc, AmplifiProtocol.command(cmd, args))) return@withLock null
        val r = withTimeoutOrNull(timeoutMs) { svc.responses.receive() }
        if (r == null) svc.suspect = true
        r
    }

    // ---- session start --------------------------------------------------------------------

    private enum class SessionStart { OK, NOT_ACCEPTED, FAILED }

    private suspend fun startSession(device: HardwareDevice): SessionStart {
        _status.value = "Ouverture de la session…"
        val ed = Service(AmplifiProtocol.AUX_EDITOR)
        val lib = Service(AmplifiProtocol.AUX_LIBRARIAN)
        editor = ed; librarian = lib

        // The Librarian stream opens with a 4-byte version word in each direction.
        lib.parser.skip = AmplifiProtocol.LIBRARIAN_HELLO.size
        streamLock.withLock {
            outbox.trySend(ed.stream.connectSegment())
            outbox.trySend(lib.stream.connectSegment())
        }
        val connected = withTimeoutOrNull(STEP_TIMEOUT_MS) { ed.connected.await(); lib.connected.await() }
        if (connected == null) return SessionStart.NOT_ACCEPTED

        if (!streamWrite(lib, AmplifiProtocol.LIBRARIAN_HELLO)) { fail("Impossible d'ouvrir le service de presets"); return SessionStart.FAILED }
        withTimeoutOrNull(STEP_TIMEOUT_MS) { while (lib.parser.skip > 0) delay(20) }

        val libVersion = call(lib, AmplifiProtocol.CMD_GET_VERSION) ?: run { fail("L'ampli ne répond pas"); return SessionStart.FAILED }
        noteVersion("librarian", libVersion)
        val count = call(lib, AmplifiProtocol.CMD_LIB_GET_NUM_PRESETS)?.data?.let { le32(it) } ?: 0
        if (count in 1..1000) _slotCount.value = count

        val cache = File(context.filesDir, SYMBOL_CACHE_PREFIX + device.macAddress.replace(":", ""))
        var downloadedThisTime = !cache.exists()
        val table: SymbolTable
        val crc: ByteArray
        while (true) {
            val t = obtainSymbolTable(lib, device) ?: return SessionStart.FAILED
            symbols = t
            _status.value = "Synchronisation…"
            val c = t.crcBytes()
            val libHs = call(lib, AmplifiProtocol.CMD_HANDSHAKE, c)
            if (libHs != null && libHs.result == 0) { table = t; crc = c; break }
            // A cached table that does not match this amp (different model or firmware): drop it and
            // fetch a fresh one, once, instead of asking the user to reconnect by hand.
            cache.delete()
            if (downloadedThisTime) {
                fail("L'ampli a refusé sa propre table de symboles (code ${libHs?.result}).")
                return SessionStart.FAILED
            }
            downloadedThisTime = true
        }
        lib.handshaken.complete(Unit)
        noteVersion("editor", call(ed, AmplifiProtocol.CMD_GET_VERSION))
        val edHs = call(ed, AmplifiProtocol.CMD_HANDSHAKE, crc)
        if (edHs == null || edHs.result != 0) { fail("Le service d'édition a refusé la synchronisation"); return SessionStart.FAILED }
        ed.handshaken.complete(Unit)

        // Read-only queries the original app also makes at startup.
        call(ed, AmplifiProtocol.CMD_ED_GET_DIRTY_STATE)
        call(ed, AmplifiProtocol.CMD_ED_GET_FBV_STATUS)

        _ready.value = true
        _status.value = "Connecté"
        Log.i(TAG, "session ready: $count presets, ${table.size} symbols")
        sessionScope.launch { readMaster() }

        readLivePreset()
        loadCachedNames(device.macAddress)
        loadCachedModels(device.macAddress)
        sessionScope.launch {
            scanPresets(device.macAddress, if (count in 1..1000) count else 100)
            if (!copies.hasComplete(PresetCopy.ampId(device.macAddress))) copyPresets(device.macAddress)
            if (_models.value.isEmpty() || _paramInfo.value.isEmpty()) harvestModels(device.macAddress)
        }
        return SessionStart.OK
    }

    private fun le32(b: ByteArray): Int =
        if (b.size >= 4) ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).int else 0

    /** Cached table if we have one, otherwise download it from the amp. */
    private suspend fun obtainSymbolTable(lib: Service, device: HardwareDevice): SymbolTable? {
        val cache = File(context.filesDir, SYMBOL_CACHE_PREFIX + device.macAddress.replace(":", ""))
        if (cache.exists()) {
            val raw = cache.readBytes()
            if (SymbolTable.looksValid(raw)) return SymbolTable(raw)
            cache.delete()
        }
        _status.value = "Première connexion : lecture du dictionnaire de l'ampli…"
        val sizeRec = call(lib, AmplifiProtocol.CMD_GET_SYMBOL_TABLE_SIZE)
        val expected = sizeRec?.data?.let { le32(it) } ?: 0
        if (expected !in 64..500_000) { fail("L'ampli n'a pas donné la taille de sa table de symboles"); return null }

        val rec = call(lib, AmplifiProtocol.CMD_GET_SYMBOL_TABLE, timeoutMs = 60_000)
        if (rec == null) { fail("Délai dépassé en lisant la table de symboles"); return null }
        // Depending on the command the response may or may not carry a leading result code.
        val raw = when (rec.data.size) {
            expected -> rec.data
            expected + 4 -> rec.data.copyOfRange(4, rec.data.size)
            else -> rec.data
        }
        if (!SymbolTable.looksValid(raw)) {
            fail("Table de symboles invalide (${rec.data.size} octets au lieu de $expected)")
            return null
        }
        cache.writeBytes(raw)
        return SymbolTable(raw)
    }

    // ---- reading tones -----------------------------------------------------------------------

    private fun publish(body: ByteArray): Boolean {
        val table = symbols ?: return false
        return runCatching {
            val p = PresetCodec.decode(body, table.names)
            if (BuildConfig.DEBUG) p.blocks().firstOrNull { it.symbol == AmplifiProtocol.ROUTING_BLOCK }?.params?.forEach {
                Log.d("AmplifiRX", "routing param ${it.name} type=${it.record.type} value=${it.record.asInt}/${it.record.asFloat}")
            }
            _livePreset.value = p
            _dirty.value = false              // what we show is what the amp has
            _activeTone.value = p.name.ifBlank { null }
            _presetRevision.value = _presetRevision.value + 1
        }.onFailure { Log.w(TAG, "could not decode preset: ${it.message}") }.isSuccess
    }

    /** Read the tone that is live on the amp right now into the editor. */
    suspend fun readLivePreset(from: Int? = null): Boolean {
        val lib = librarian ?: return false
        val r = call(lib, AmplifiProtocol.CMD_LIB_GET_PRESET_FILE, AmplifiProtocol.u32(AmplifiProtocol.LIVE_PRESET), 10_000)
        if (r == null || r.result != 0 || r.body.isEmpty()) {
            Log.w(TAG, "readLivePreset failed: ${r?.result}"); return false
        }
        _loadedFrom.value = from              // null: the live tone's origin is unknown
        val ok = publish(r.body)
        if (ok) startSubscribe()
        return ok
    }

    fun refreshLiveTone() { sessionScope.launch { if (_ready.value) readLivePreset() } }

    /** Slots that would not answer even after a retry; skipped so they cannot stall the rest. Cleared per session. */
    private val badSlots: MutableSet<Int> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** The preset stream once it is usable (opened and handshaken), waiting a while if it is being reopened. */
    private suspend fun awaitLibrarian(timeoutMs: Long = 10_000): Service? {
        val end = now() + timeoutMs
        while (isRunning && now() < end) {
            librarian?.let { if (!it.closed && it.handshaken.isCompleted) return it }
            delay(100)
        }
        return null
    }

    /** Ask for [cmd] on the preset stream, once more after a failure; null if the slot never answers. */
    private suspend fun libCallForSlot(slot: Int, cmd: Int, timeoutMs: Long): Record? {
        repeat(2) {
            val lib = awaitLibrarian() ?: return null
            call(lib, cmd, AmplifiProtocol.u32(slot), timeoutMs)?.let { return it }
        }
        Log.w(TAG, "slot $slot does not answer; skipping it")
        badSlots.add(slot)
        return null
    }

    private val scanning = java.util.concurrent.atomic.AtomicBoolean(false)

    private suspend fun scanPresets(mac: String, total: Int) {
        if (!scanning.compareAndSet(false, true)) return          // one scan at a time
        try {
            val known = _ampPresets.value.toMap()
            val found = LinkedHashMap<Int, String>()
            var complete = true
            for (i in 0 until total) {
                if (!isRunning) { complete = false; break }
                if (i in badSlots) { complete = false; continue }
                yieldToLoads()
                _scanProgress.value = i to total
                val r = libCallForSlot(i, AmplifiProtocol.CMD_LIB_GET_PRESET_NAME, 3_000)
                if (r == null || r.result != 0) { complete = false; continue }
                val name = AmplifiProtocol.parsePresetName(r.body)
                if (name.isNotEmpty()) found[i] = name
                if (i % 10 == 9) _ampPresets.value = NameList.merge(known, found)
            }
            val merged = NameList.merge(known, found)
            if (merged.isNotEmpty()) _ampPresets.value = merged
            // Only a complete pass may replace the saved list; a partial one must not erase it.
            if (complete && merged.isNotEmpty()) saveCachedNames(mac, merged)
            Log.i(TAG, "preset list: ${found.size} read of $total, ${merged.size} known" +
                if (badSlots.isNotEmpty()) " (skipped $badSlots)" else "")
        } finally {
            _scanProgress.value = null
            scanning.set(false)
        }
    }

    fun rescanPresets() {
        val mac = _hardwareState.value.connectedDevice?.macAddress ?: return
        if (!_ready.value || _scanProgress.value != null) return
        sessionScope.launch { scanPresets(mac, _slotCount.value) }
    }

    // ---- loading tones --------------------------------------------------------------------------

    /**
     * Make one of the amp's stored presets the live tone, then read the live tone back into the
     * editor. The amp loads the preset itself (LoadHardwarePreset). Uploading the tone with
     * SetPresetFile instead was tried first: on a real amp it left the preset service silent.
     */
    fun loadStoredPreset(index: Int, label: String? = null) {
        if (!_ready.value) { _status.value = "Non connecté"; return }
        // Au pied on enchaîne vite les presets : un seul chargement à la fois, et seul le dernier demandé compte.
        synchronized(loadLock) {
            wantedLoad = index to label
            _loadingSlot.value = index
            if (loadJob?.isActive == true) return
            loadJob = sessionScope.launch { drainLoads() }
        }
    }

    private val loadLock = Any()
    private var wantedLoad: Pair<Int, String?>? = null
    private var loadJob: Job? = null

    /** Emplacement en cours de chargement, ou null. */
    private val _loadingSlot = MutableStateFlow<Int?>(null)
    val loadingSlot: StateFlow<Int?> = _loadingSlot.asStateFlow()

    private suspend fun drainLoads() {
        while (true) {
            val (index, label) = synchronized(loadLock) {
                wantedLoad.also { wantedLoad = null; if (it == null) { loadJob = null; _loadingSlot.value = null } }
            } ?: return
            loadNow(index, label ?: slotName(index))
        }
    }

    private suspend fun loadNow(index: Int, label: String) {
        val lib = awaitLibrarian(3_000) ?: run { _status.value = "Le service de presets ne répond pas"; return }
        _status.value = "Chargement de $label…"
        awaitParamsSent(1_000)                     // un réglage en attente vise l'ancien son, pas le nouveau
        suppressPatchEventsUntil = now() + 2_000   // our own load echoes as an event
        val r = call(lib, AmplifiProtocol.CMD_LIB_LOAD_HARDWARE_PRESET, AmplifiProtocol.u32(index), 8_000)
        if (r == null || r.result != 0) {
            Log.w(TAG, "load $index: reply=${r != null} result=${r?.result}")
            _status.value = "L'ampli n'a pas chargé $label"; return
        }
        _loadedFrom.value = index                  // le son a déjà changé : l'afficher sans attendre la relecture
        if (newerLoadWanted()) return
        delay(300)
        if (newerLoadWanted()) return
        if (!readLivePreset(from = index)) { _status.value = "Chargé, mais la relecture du son a échoué"; return }
        _status.value = "Chargé : ${_activeTone.value ?: label}"
    }

    private fun newerLoadWanted() = synchronized(loadLock) { wantedLoad != null }

    /** Les lectures de fond laissent passer les changements de preset. */
    private suspend fun yieldToLoads() { while (_loadingSlot.value != null && isRunning) delay(50) }

    /** 0 -> « 1A », 99 -> « 25D » : la numérotation d'un pédalier à quatre canaux par banque. */
    private fun slotName(index: Int) = fr.pedalamp.pedal.slotLabel(index)

    // ---- models (which amp / cab / pedal a block can hold) -------------------------------------------

    /** block symbol -> model names seen in this amp's own stored tones. Learned at runtime, nothing bundled. */
    private val _models = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val models: StateFlow<Map<String, List<String>>> = _models.asStateFlow()

    /** The amp's master volume (a device setting, not part of a tone), 0..1; null until read. */
    /**
     * The firmware version the amp reports when each service opens, e.g. "2.60.0".
     */
    private val _firmwareVersion = MutableStateFlow<String?>(null)
    val firmwareVersion: StateFlow<String?> = _firmwareVersion.asStateFlow()

    private fun noteVersion(service: String, reply: Record?) {
        val d = reply?.data ?: return
        if (d.size < 4) return
        val word = le32(d)
        val text = AmplifiProtocol.formatVersion(word)
        Log.i(TAG, "$service version word = 0x%08x -> $text".format(word))
        if (service == "editor") _firmwareVersion.value = text
    }

    private val _masterVolume = MutableStateFlow<Float?>(null)
    val masterVolume: StateFlow<Float?> = _masterVolume.asStateFlow()
    @Volatile private var masterParamId = -1

    private suspend fun readMaster() {
        val table = symbols ?: return
        val ed = editor ?: return
        val pid = table.id("Master") ?: return
        masterParamId = pid
        val r = call(ed, AmplifiProtocol.CMD_ED_GET_DSP_MODEL_PARAM, AmplifiProtocol.dspEventArgs(GLOBAL_SLOT, pid), 2_000)
        if (r != null && r.result == 0 && r.body.size >= 8) {
            val bb = ByteBuffer.wrap(r.body).order(ByteOrder.LITTLE_ENDIAN)
            val type = bb.int
            if (type == AmplifiProtocol.VALUE_TYPE_FLOAT) _masterVolume.value = bb.float
        }
        call(ed, AmplifiProtocol.CMD_ED_REGISTER_DSP_EVENT, AmplifiProtocol.dspEventArgs(GLOBAL_SLOT, pid), 1_500)
        Log.i(TAG, "master volume = ${_masterVolume.value}")
    }

    fun setMasterVolume(vol: Float) {
        val pid = masterParamId
        if (pid < 0 || !_ready.value) return
        _masterVolume.value = vol
        enqueueParam("master", AmplifiProtocol.setDspParamFloat(GLOBAL_SLOT, pid, vol))
    }

    /** What the amp's stored tones tell us about each parameter, keyed "<model>.<param>". */
    private val _paramInfo = MutableStateFlow<Map<String, ParamInfo>>(emptyMap())
    val paramInfo: StateFlow<Map<String, ParamInfo>> = _paramInfo.asStateFlow()

    /** Key under which a block's parameter is remembered: by model where there is one. */
    private fun paramKey(b: PresetCodec.Block, name: String) = (b.flow ?: b.symbol) + "." + name

    private fun record(stats: ParamStatsBuilder, blocks: List<PresetCodec.Block>) {
        for (b in blocks) for (p in b.params) when {
            p.isFloat -> stats.addFloat(paramKey(b, p.name), p.record.asFloat)
            p.isInt -> stats.addChoice(paramKey(b, p.name), p.record.type, p.record.asInt)
            p.isBool -> stats.addChoice(paramKey(b, p.name), PresetCodec.TYPE_BOOL, p.record.asInt)
        }
    }

    /** Symbol name for an id (choice parameters store their value as a symbol id). */
    fun symbolName(id: Int): String = symbols?.name(id) ?: "#$id"

    /** Read every stored tone once and note which model each block has held, and how parameters range. */
    private suspend fun harvestModels(mac: String) {
        val table = symbols ?: return
        val found = LinkedHashMap<String, MutableSet<String>>()
        val stats = ParamStatsBuilder()
        _livePreset.value?.blocks()?.let { bl ->
            bl.forEach { b -> b.flow?.let { found.getOrPut(b.symbol) { sortedSetOf() }.add(it) } }
            record(stats, bl)
        }
        for (i in 0 until _slotCount.value) {
            if (!isRunning) return
            _status.value = "Apprentissage des modèles de l'ampli… ${i + 1}/${_slotCount.value}"
            if (i in badSlots) continue
            yieldToLoads()
            val r = libCallForSlot(i, AmplifiProtocol.CMD_LIB_GET_PRESET_FILE, 10_000) ?: continue
            if (r.result != 0 || r.body.isEmpty()) continue
            runCatching { PresetCodec.decode(r.body, table.names).blocks() }.getOrNull()?.let { bl ->
                bl.forEach { b -> b.flow?.let { found.getOrPut(b.symbol) { sortedSetOf() }.add(it) } }
                record(stats, bl)
            }
            if (i % 10 == 9) _models.value = found.mapValues { it.value.toList() }
        }
        _models.value = found.mapValues { it.value.toList() }
        _paramInfo.value = stats.build()
        saveCachedModels(mac)
        if (_ready.value) _status.value = "Connecté"
        Log.i(TAG, "models learned: " + _models.value.entries.joinToString { "${it.key}=${it.value.size}" })
    }

    /** Models to offer for [block]: those seen in this amp's tones plus all the amp's table knows. */
    fun modelChoices(block: String): List<String> {
        val learned = _models.value[block].orEmpty()
        val table = symbols?.names ?: return learned
        return ModelNames.choices(block, table, learned)
    }

    /**
     * Swap the model in [block] (e.g. "Amp", "FX1") for [model]. The amp loads the model with its own
     * defaults; the live tone is then read back so the editor shows the new controls. Unverified on
     * hardware until the first real run.
     */
    fun swapModel(block: String, model: String) {
        sessionScope.launch { swapModelNow(block, model) }
    }

    /** Load [model] into [block], read the tone back and say so; true if the amp accepted it. */
    private suspend fun swapModelNow(block: String, model: String): Boolean {
        val table = symbols; val ed = editor
        if (table == null || ed == null || !_ready.value) { _status.value = "Non connecté"; return false }
        val slot = table.id(block); val mid = table.id(model)
        if (slot == null || mid == null) { Log.w(TAG, "unknown symbol: $block($slot) $model($mid)"); return false }
        awaitParamsSent()
        _status.value = "Chargement de $model…"
        val args = AmplifiProtocol.u32(slot) + AmplifiProtocol.u32(mid)
        val r = call(ed, AmplifiProtocol.CMD_ED_LOAD_DSP_MODEL, args, 5_000)
        Log.i(TAG, "LoadDspModel($block, $model) -> reply=${r != null} result=${r?.result}")
        if (r == null || r.result != 0) { _status.value = "L'ampli a refusé $model"; return false }
        delay(300)
        val keepFrom = _loadedFrom.value
        readLivePreset()
        _loadedFrom.value = keepFrom
        Log.i(TAG, "after swap: $block is " + _livePreset.value?.blocks()?.firstOrNull { it.symbol == block }?.flow)
        _dirty.value = true                  // the live tone no longer matches the stored one
        _status.value = "$block : $model"
        return true
    }

    // ---- sharing tones --------------------------------------------------------------------------

    /** The live tone as a shareable file, or null before it has been read. */
    fun exportLiveTone(): ToneFile? {
        val preset = _livePreset.value ?: return null
        return ToneFile.fromPreset(preset) { symbolName(it) }
    }

    /**
     * Apply a tone file to the live tone: swap in the models it names, set its values, read the tone
     * back. Only the live tone changes; nothing stored on the amp is touched. Values are kept to
     * ranges that make sense, and whatever the amp does not recognise is skipped and counted.
     */
    fun importTone(file: ToneFile) {
        sessionScope.launch {
            val table = symbols
            if (table == null || editor == null || !_ready.value) { _status.value = "Non connecté"; return@launch }
            val idOf: (String) -> Int? = { table.id(it) }
            val live = _livePreset.value?.blocks() ?: run { _status.value = "Le son n'a pas encore été lu"; return@launch }

            val swaps = ToneImport.planSwaps(file, live, idOf, AmplifiProtocol.ROUTING_BLOCK).swaps
            var refused = 0
            for ((i, s) in swaps.withIndex()) {
                _status.value = "Import de ${file.name} : ${s.slot} (${i + 1}/${swaps.size})…"
                if (!swapModelNow(s.slot, s.model)) refused++
            }
            val now = _livePreset.value?.blocks() ?: return@launch
            val plan = ToneImport.planParams(file, now, _paramInfo.value, idOf)
            for ((i, set) in plan.sets.withIndex()) {
                if (!isRunning || !_ready.value) return@launch
                if (i % 10 == 0) _status.value = "Import de ${file.name} : réglage ${i + 1}/${plan.sets.size}…"
                when (set.kind) {
                    ToneImport.Setting.Kind.FLOAT -> setLiveParam(set.slot, set.presetName, value = set.value as Float)
                    ToneImport.Setting.Kind.BOOL -> setLiveParam(set.slot, set.presetName, bool = set.value as Boolean)
                    ToneImport.Setting.Kind.INT -> setLiveParam(set.slot, set.presetName, int = set.value as Int)
                }
            }
            awaitParamsSent(15_000)
            val keepFrom = _loadedFrom.value
            readLivePreset()
            _loadedFrom.value = keepFrom
            // The amp has no way to rename the live tone, so the imported name is kept here: it is
            // shown now and is what the tone will be called when it is saved to a slot.
            _livePreset.value?.name = file.name
            _activeTone.value = file.name
            _presetRevision.value = _presetRevision.value + 1
            _dirty.value = true
            val skipped = plan.skipped + refused
            _status.value = "${file.name} importé : ${plan.sets.size} réglages appliqués" +
                (if (skipped > 0) ", $skipped ignorés" else "") +
                (if (plan.unmatched.isNotEmpty()) ". Absent de cet ampli : " + plan.unmatched.joinToString { it.substringAfter(": ") } else "")
            Log.i(TAG, "import ${file.name}: swaps=${swaps.size} refused=$refused sets=${plan.sets.size} skipped=${plan.skipped}")
        }
    }

    private fun loadCachedModels(mac: String) {
        runCatching {
            val f = File(context.filesDir, MODEL_CACHE)
            if (!f.exists()) { _models.value = emptyMap(); _paramInfo.value = emptyMap(); return }
            val o = JSONObject(f.readText())
            if (o.optString("mac") != mac) { _models.value = emptyMap(); _paramInfo.value = emptyMap(); return }
            val m = o.getJSONObject("models")
            _models.value = m.keys().asSequence().associateWith { k ->
                m.getJSONArray(k).let { a -> (0 until a.length()).map { a.getString(it) } }
            }
            o.optJSONObject("params")?.let { pi ->
                _paramInfo.value = pi.keys().asSequence().associateWith { k ->
                    val e = pi.getJSONObject(k)
                    ParamInfo(e.getInt("t"), e.getDouble("lo").toFloat(), e.getDouble("hi").toFloat(),
                        e.getJSONArray("v").let { a -> (0 until a.length()).map { a.getInt(it) } })
                }
            }
        }
    }

    private fun saveCachedModels(mac: String) {
        runCatching {
            val m = JSONObject()
            _models.value.forEach { (k, v) -> m.put(k, JSONArray(v)) }
            val pi = JSONObject()
            _paramInfo.value.forEach { (k, v) ->
                pi.put(k, JSONObject().put("t", v.type).put("lo", v.min.toDouble()).put("hi", v.max.toDouble())
                    .put("v", JSONArray(v.values)))
            }
            File(context.filesDir, MODEL_CACHE).writeText(
                JSONObject().put("mac", mac).put("models", m).put("params", pi).toString()
            )
        }
    }

    // ---- live editing ------------------------------------------------------------------------------

    /**
     * Change one parameter on the amp. [block] and [param] are the names used inside a
     * preset (e.g. "Amp", "DriveState" or "GuitarProc", "FX1EnableState").
     */
    fun setLiveParam(block: String, param: String, value: Float? = null, bool: Boolean? = null, int: Int? = null) {
        val table = symbols
        val ed = editor
        if (table == null || ed == null || !_ready.value) { _status.value = "Non connecté"; return }
        val slotId = table.id(block)
        val editorName = AmplifiProtocol.editorParamName(block, param)
        val paramId = table.id(editorName)
        if (slotId == null || paramId == null) {
            Log.w(TAG, "unknown symbol: $block($slotId) $editorName($paramId)"); return
        }
        val args = when {
            value != null -> AmplifiProtocol.setDspParamFloat(slotId, paramId, value)
            bool != null -> AmplifiProtocol.setDspParamBool(slotId, paramId, bool)
            int != null -> AmplifiProtocol.setDspParamInt(slotId, paramId, int)
            else -> return
        }
        // Keep the app's own copy of the tone in step, so a later Save has every change whichever way it was made.
        _livePreset.value?.param(block, param)?.record?.let { r ->
            when {
                value != null -> r.setFloat(value)
                bool != null -> r.setBool(bool)
                int != null -> r.setInt(int)
            }
        }
        _dirty.value = true
        _presetRevision.value = _presetRevision.value + 1
        enqueueParam("$block.$editorName", args)
    }

    // Changes are sent by one worker, newest value per control only. Fired as separate jobs
    // they could reach the amp out of order (leaving it different from the screen), and a
    // fast drag would queue a command for every value passed through.
    private val pendingParams = LatestWinsQueue<ByteArray>()
    private val senderLock = Any()
    private var senderJob: Job? = null

    private fun enqueueParam(key: String, args: ByteArray) {
        pendingParams.put(key, args)
        synchronized(senderLock) {
            if (senderJob?.isActive == true) return
            senderJob = sessionScope.launch { drainParams() }
        }
    }

    private suspend fun drainParams() {
        while (true) {
            val next = synchronized(senderLock) {
                pendingParams.take().also { if (it == null) senderJob = null }
            } ?: return
            val ed = editor ?: return            // the editor stream may have been reopened meanwhile
            val r = call(ed, AmplifiProtocol.CMD_ED_SET_DSP_MODEL_PARAM, next.second, 2_500)
            Log.i(TAG, "set ${next.first} -> result=${r?.result}")
            if (r == null || r.result != 0) _status.value = "L'ampli a refusé ce réglage"
        }
    }

    /** Wait (briefly) until every queued change has been sent. */
    private suspend fun awaitParamsSent(timeoutMs: Long = 4_000) {
        withTimeoutOrNull(timeoutMs) {
            while (synchronized(senderLock) { !pendingParams.isEmpty() || senderJob?.isActive == true }) delay(20)
        }
    }

    // ---- lecture seule et copie des presets ----------------------------------------------------

    private val guard = WriteGuard()
    fun setReadOnly(on: Boolean) { guard.readOnly = on }

    val copies = PresetCopies(File(context.filesDir, "copies"))
    private val _copyProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    val copyProgress: StateFlow<Pair<Int, Int>?> = _copyProgress.asStateFlow()

    private fun launchWrite(block: suspend () -> Unit) {
        sessionScope.launch {
            if (_copyProgress.value != null) { _saveStatus.value = "Copie des presets en cours. Réessayez dans un instant."; return@launch }
            if (!guard.write(block)) _saveStatus.value = "Lecture seule : rien n'a été modifié dans l'ampli"
        }
    }

    fun copyNow() {
        val mac = connectedMac() ?: return
        if (guard.busy) { _saveStatus.value = "Un preset est en cours d'écriture. Réessayez dans un instant."; return }
        if (_ready.value) sessionScope.launch { copyPresets(mac) }
    }

    private val copying = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Lit chaque preset, sans rien écrire, et range le tout sur le téléphone. Une copie interrompue n'est pas gardée. */
    private suspend fun copyPresets(mac: String) {
        val table = symbols ?: return
        if (!copying.compareAndSet(false, true)) return
        try {
            val total = _slotCount.value
            val got = LinkedHashMap<Int, CopiedPreset>(); val missing = ArrayList<Int>()
            for (i in 0 until total) {
                if (!isRunning) return
                _copyProgress.value = i to total
                _status.value = "Copie de sécurité des presets… ${i + 1}/$total"
                yieldToLoads()
                val r = libCallForSlot(i, AmplifiProtocol.CMD_LIB_GET_PRESET_FILE, 10_000)
                if (r == null) { missing += i; continue }
                if (r.result != 0 || r.body.isEmpty()) continue           // emplacement vide
                val name = runCatching { PresetCodec.decode(r.body, table.names).name }.getOrNull().orEmpty()
                got[i] = CopiedPreset(name.ifBlank { _ampPresets.value.firstOrNull { it.first == i }?.second ?: slotName(i) }, r.body)
            }
            if (!isRunning || got.isEmpty()) return
            copies.add(PresetCopy(PresetCopy.ampId(mac), System.currentTimeMillis(), symbolsId(table), got, missing))
            Log.i(TAG, "copy: ${got.size} presets, missing $missing")
        } catch (e: java.io.IOException) {
            Log.w(TAG, "copy failed: ${e.message}")
            _saveStatus.value = "La copie des presets n'a pas pu être enregistrée sur le téléphone"
        } finally {
            _copyProgress.value = null
            copying.set(false)
            if (_ready.value) _status.value = "Connecté"
        }
    }

    private fun symbolsId(t: SymbolTable) = t.crcBytes().joinToString("") { "%02x".format(it) }

    /**
     * Remet dans l'ampli les [slots] de [copy] qui ont changé. Chaque écriture est relue ; au premier doute
     * l'emplacement est remis comme il était et tout s'arrête.
     */
    fun restoreCopy(copy: PresetCopy, slots: List<Int>) = launchWrite {
        val table = symbols; val mac = connectedMac()
        if (librarian == null || table == null || mac == null || !_ready.value) { _saveStatus.value = "Non connecté"; return@launchWrite }
        if (copy.amp != PresetCopy.ampId(mac)) { _saveStatus.value = "Cette copie vient d'un autre ampli ; rien n'a été modifié"; return@launchWrite }
        if (copy.symbols != symbolsId(table)) { _saveStatus.value = "L'ampli a changé de version depuis cette copie ; rien n'a été modifié"; return@launchWrite }
        val todo = slots.filter { it in copy.presets && it in 0 until _slotCount.value }
        var done = 0; var problem: String? = null
        for ((k, i) in todo.withIndex()) {
            _saveStatus.value = "Restauration ${k + 1}/${todo.size}…"
            yieldToLoads()
            val lib = awaitLibrarian()
            val want = copy.presets.getValue(i)
            val old = lib?.let { call(it, AmplifiProtocol.CMD_LIB_GET_PRESET_FILE, AmplifiProtocol.u32(i), 10_000) }
            if (lib == null || old == null) { problem = "l'ampli ne répond plus"; break }
            val previous = old.body.takeIf { old.result == 0 && it.isNotEmpty() }
            if (previous != null && previous.contentEquals(want.body)) continue
            if (previous != null) backUp(i, previous)
            suppressPatchEventsUntil = now() + 3_000
            val set = call(lib, AmplifiProtocol.CMD_LIB_SET_PRESET_FILE, AmplifiProtocol.setPresetFileArgs(want.body, i), 15_000)
            val back = if (set?.result == 0) call(lib, AmplifiProtocol.CMD_LIB_GET_PRESET_FILE, AmplifiProtocol.u32(i), 10_000) else null
            if (back == null || back.result != 0 || !back.body.contentEquals(want.body)) {
                val intact = previous != null && putBackIfChanged(i, previous)
                problem = "${slotName(i)} a été refusé" + if (intact) " et reste comme avant" else " et n'a pas pu être vérifié"
                if (previous != null) { undoBody = previous; _undoSlot.value = i }
                break
            }
            done++
            if (todo.size == 1) { undoBody = previous; _undoSlot.value = if (previous != null) i else null }
            _ampPresets.value = (_ampPresets.value.filter { it.first != i } + (i to want.name)).sortedBy { it.first }
        }
        if (todo.size > 1 && problem == null) { undoBody = null; _undoSlot.value = null }
        saveCachedNames(mac, _ampPresets.value)
        _saveStatus.value = when {
            problem != null -> "Restauration arrêtée : $problem. $done preset(s) restauré(s)."
            done == 0 -> "Rien à restaurer : l'ampli est identique à la copie"
            todo.size == 1 -> "${slotName(todo[0])} restauré : « ${copy.presets.getValue(todo[0]).name} »"
            else -> "$done preset(s) restauré(s), les autres étaient identiques"
        }
        // Le son en cours vient peut-être d'un emplacement restauré : on le recharge s'il n'a pas de retouche.
        _loadedFrom.value?.let { if (done > 0 && it in todo && !_dirty.value) loadStoredPreset(it) }
    }

    // ---- saving ------------------------------------------------------------------------------------

    /**
     * Write the tone shown in the editor into stored slot [index], under [newName].
     *
     * Overwriting a stored tone is hard to take back, so first the slot's current contents are
     * kept in app-private storage and in memory (for [undoLastSave]), the write is read back, and
     * the result is reported honestly. Storing to a slot other than the live one is not yet
     * verified on hardware.
     */
    fun saveLiveToSlot(index: Int, newName: String) {
        launchWrite {
            val lib = librarian
            val preset = _livePreset.value
            if (lib == null || preset == null || !_ready.value) { _saveStatus.value = "Non connecté"; return@launchWrite }
            if (index !in 0 until _slotCount.value) { _saveStatus.value = "Emplacement inexistant"; return@launchWrite }
            _saveStatus.value = "Enregistrement en ${slotName(index)}…"
            awaitParamsSent()

            val clean = newName.filter { it.code in 32..126 }.trim().take(MAX_NAME_LENGTH)
            if (clean.isNotEmpty() && clean != preset.name) preset.name = clean

            // A stored tone is the live one without a few live-only values; the copy of the tone it came
            // from (when known) says which, so the rule follows what this amp really stores.
            val table = symbols
            val sourceBody = _loadedFrom.value?.takeIf { it in 0 until _slotCount.value }?.let {
                call(lib, AmplifiProtocol.CMD_LIB_GET_PRESET_FILE, AmplifiProtocol.u32(it), 10_000)?.takeIf { r -> r.result == 0 && r.body.isNotEmpty() }?.body
            }
            val source = if (table != null && sourceBody != null) runCatching { PresetCodec.decode(sourceBody, table.names) }.getOrNull()?.takeIf { it.isComplete } else null
            val stored = StoredForm.of(preset, source)
            val body = stored.encode()
            val check = if (table != null) runCatching { PresetCodec.decode(body, table.names) }.getOrNull() else null
            if (check == null || !check.isComplete || check.blocks().size != preset.blocks().size || body.size > MAX_STORED_BYTES) {
                Log.w(TAG, "save: the stored form did not check out (${body.size} bytes)")
                _saveStatus.value = "Ce son n'a pas pu être préparé ; rien n'a été modifié"
                return@launchWrite
            }

            // Keep what is there now. A timeout means we can't tell, so don't overwrite blind;
            // a clean "no such preset" answer means the slot is empty.
            val old = call(lib, AmplifiProtocol.CMD_LIB_GET_PRESET_FILE, AmplifiProtocol.u32(index), 10_000)
            if (old == null) { Log.w(TAG, "save: no answer reading slot $index"); _saveStatus.value = "L'ampli n'a pas répondu ; rien n'a été modifié"; return@launchWrite }
            val previous = old.body.takeIf { old.result == 0 && it.isNotEmpty() }
            if (previous != null) backUp(index, previous)

            suppressPatchEventsUntil = now() + 3_000
            val set = call(lib, AmplifiProtocol.CMD_LIB_SET_PRESET_FILE, AmplifiProtocol.setPresetFileArgs(body, index), 15_000)
            if (set == null || set.result != 0) {
                Log.w(TAG, "save: SetPresetFile refused: reply=${set != null} result=${set?.result} bytes=${body.size}")
                val intact = previous == null || putBackIfChanged(index, previous)
                _saveStatus.value = if (intact) "L'ampli n'a pas enregistré (code ${set?.result}). ${slotName(index)} est inchangé."
                                    else "Enregistrement douteux et ${slotName(index)} n'a pas pu être vérifié. Utilisez Annuler pour restaurer."
                if (!intact && previous != null) { undoBody = previous; _undoSlot.value = index }
                return@launchWrite
            }

            val back = call(lib, AmplifiProtocol.CMD_LIB_GET_PRESET_FILE, AmplifiProtocol.u32(index), 10_000)
            val verified = back != null && back.result == 0 && back.body.contentEquals(body)
            if (!verified && previous != null) {
                // What is in the slot is not what was sent (a write cut short, say): put back what was there.
                val undo = call(lib, AmplifiProtocol.CMD_LIB_SET_PRESET_FILE, AmplifiProtocol.setPresetFileArgs(previous, index), 15_000)
                Log.w(TAG, "save: read-back differed; restored the old tone: ${undo?.result}")
                _saveStatus.value = if (undo != null && undo.result == 0) "Enregistrement incorrect : ${slotName(index)} a été remis comme avant"
                                    else "${slotName(index)} est mal enregistré et n'a pas pu être restauré. Utilisez Annuler."
                _undoSlot.value = index; undoBody = previous
                return@launchWrite
            }

            undoBody = previous
            _undoSlot.value = if (previous != null) index else null
            val name = preset.name.ifBlank { slotName(index) }
            val list = _ampPresets.value.filter { it.first != index } + (index to name)
            _ampPresets.value = list.sortedBy { it.first }
            connectedMac()?.let { saveCachedNames(it, _ampPresets.value) }
            _loadedFrom.value = index
            _activeTone.value = name
            _presetRevision.value = _presetRevision.value + 1
            _dirty.value = false
            Log.i(TAG, "save: slot $index name='$name' verified=$verified bytes=${body.size}")
            _saveStatus.value = if (verified) "Enregistré en ${slotName(index)} : « $name »"
                                else "Enregistré en ${slotName(index)}, mais la relecture diffère. Vérifiez sur l'ampli."
        }
    }

    /**
     * After a write that got no proper answer, make sure slot [index] still holds [previous] and put it
     * back if the amp stored something else (a write cut short can leave half a tone). True if the slot
     * is known to hold [previous] again.
     */
    private suspend fun putBackIfChanged(index: Int, previous: ByteArray): Boolean {
        val lib = awaitLibrarian(20_000) ?: return false
        val now = call(lib, AmplifiProtocol.CMD_LIB_GET_PRESET_FILE, AmplifiProtocol.u32(index), 10_000) ?: return false
        if (now.result == 0 && now.body.contentEquals(previous)) return true
        val w = call(lib, AmplifiProtocol.CMD_LIB_SET_PRESET_FILE, AmplifiProtocol.setPresetFileArgs(previous, index), 15_000)
        Log.w(TAG, "put back slot $index after a failed write: result=${w?.result}")
        return w != null && w.result == 0
    }

    /** A tone name the amp can hold: printable ASCII, trimmed, not too long. */
    private fun cleanToneName(name: String) = name.filter { it.code in 32..126 }.trim().take(MAX_NAME_LENGTH)

    /**
     * Rename the tone stored in slot [index].
     *
     * The amp has no rename command: a tone's name is a string inside the tone, so this reads the
     * stored tone, changes only that string and writes the whole thing back. The slot's old contents
     * are kept first (for [undoLastSave]), the tone is refused if re-encoding it would change
     * anything but the name, and the write is read back and checked.
     */
    fun renameStoredTone(index: Int, newName: String) {
        launchWrite {
            val lib = librarian; val table = symbols
            if (lib == null || table == null || !_ready.value) { _saveStatus.value = "Non connecté"; return@launchWrite }
            if (index !in 0 until _slotCount.value) { _saveStatus.value = "Emplacement inexistant"; return@launchWrite }
            val clean = cleanToneName(newName)
            if (clean.isEmpty()) { _saveStatus.value = "Donnez un nom au preset"; return@launchWrite }
            _saveStatus.value = "Renommage de ${slotName(index)}…"
            awaitParamsSent()

            val old = call(lib, AmplifiProtocol.CMD_LIB_GET_PRESET_FILE, AmplifiProtocol.u32(index), 10_000)
            if (old == null) { _saveStatus.value = "L'ampli n'a pas répondu ; rien n'a été modifié"; return@launchWrite }
            if (old.result != 0 || old.body.isEmpty()) { _saveStatus.value = "${slotName(index)} est vide"; return@launchWrite }
            val preset = runCatching { PresetCodec.decode(old.body, table.names) }.getOrNull()
            if (preset == null || !preset.encode().contentEquals(old.body)) {
                Log.w(TAG, "rename: slot $index does not re-encode exactly; refusing")
                _saveStatus.value = "Ce preset ne peut pas être modifié sans risque ; il est laissé intact"
                return@launchWrite
            }
            if (preset.name == clean) { _saveStatus.value = "${slotName(index)} s'appelle déjà « $clean »"; return@launchWrite }
            backUp(index, old.body)
            preset.name = clean
            val body = preset.encode()

            suppressPatchEventsUntil = now() + 3_000
            val set = call(lib, AmplifiProtocol.CMD_LIB_SET_PRESET_FILE, AmplifiProtocol.setPresetFileArgs(body, index), 15_000)
            if (set == null || set.result != 0) {
                Log.w(TAG, "rename: SetPresetFile refused: reply=${set != null} result=${set?.result}")
                val intact = putBackIfChanged(index, old.body)
                _saveStatus.value = if (intact) "Nouveau nom refusé (code ${set?.result}). ${slotName(index)} est inchangé."
                                    else "Renommage douteux et ${slotName(index)} n'a pas pu être vérifié. Utilisez Annuler pour restaurer."
                if (!intact) { undoBody = old.body; _undoSlot.value = index }
                return@launchWrite
            }
            val back = call(lib, AmplifiProtocol.CMD_LIB_GET_PRESET_FILE, AmplifiProtocol.u32(index), 10_000)
            val verified = back != null && back.result == 0 && back.body.contentEquals(body)

            undoBody = old.body
            _undoSlot.value = index
            _ampPresets.value = (_ampPresets.value.filter { it.first != index } + (index to clean)).sortedBy { it.first }
            connectedMac()?.let { saveCachedNames(it, _ampPresets.value) }
            if (_loadedFrom.value == index) {
                _activeTone.value = clean
                _livePreset.value?.name = clean
                _presetRevision.value = _presetRevision.value + 1
            }
            Log.i(TAG, "rename: slot $index -> '$clean' verified=$verified")
            _saveStatus.value = if (verified) "${slotName(index)} s'appelle maintenant « $clean »"
                                else "${slotName(index)} renommé, mais la relecture diffère. Vérifiez sur l'ampli."
        }
    }

    /** Put back whatever the last save replaced. */
    fun undoLastSave() {
        val index = _undoSlot.value ?: return
        val body = undoBody ?: return
        launchWrite {
            val lib = librarian ?: return@launchWrite
            _saveStatus.value = "Restauration de ${slotName(index)}…"
            val set = call(lib, AmplifiProtocol.CMD_LIB_SET_PRESET_FILE, AmplifiProtocol.setPresetFileArgs(body, index), 15_000)
            if (set == null || set.result != 0) { _saveStatus.value = "Impossible de restaurer ${slotName(index)}"; return@launchWrite }
            undoBody = null; _undoSlot.value = null
            _saveStatus.value = "${slotName(index)} restauré"
            // The list name may have changed; refresh just that entry.
            call(lib, AmplifiProtocol.CMD_LIB_GET_PRESET_NAME, AmplifiProtocol.u32(index), 3_000)?.let { r ->
                val n = AmplifiProtocol.parsePresetName(r.body)
                if (r.result == 0 && n.isNotEmpty()) {
                    _ampPresets.value = (_ampPresets.value.filter { it.first != index } + (index to n)).sortedBy { it.first }
                    connectedMac()?.let { saveCachedNames(it, _ampPresets.value) }
                }
            }
        }
    }






    fun clearSaveStatus() { _saveStatus.value = null }

    private fun connectedMac(): String? = _hardwareState.value.connectedDevice?.macAddress

    /** Copy of a tone about to be overwritten, in app-private storage (the user's own data). */
    private fun backUp(index: Int, body: ByteArray) {
        runCatching {
            val dir = File(context.filesDir, "backups").apply { mkdirs() }
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
            File(dir, "slot${index}_$stamp.bin").writeBytes(body)
            dir.listFiles()?.sortedBy { it.lastModified() }?.dropLast(MAX_BACKUPS)?.forEach { it.delete() }
        }.onFailure { Log.w(TAG, "backup failed: ${it.message}") }
    }

    // ---- events from the amp -------------------------------------------------------------------------

    private fun onEvent(svc: Service, rec: Record) {
        if (svc.aux != AmplifiProtocol.AUX_EDITOR) return
        when (rec.type) {
            Record.TYPE_PATCH_EVENT -> {
                // The tone changed on the amp itself (e.g. its own buttons). Re-read it so
                // the editor shows what is really playing -- unless we caused it.
                if (now() < suppressPatchEventsUntil) return
                patchRefreshJob?.cancel()
                patchRefreshJob = sessionScope.launch { delay(500); readLivePreset() }
            }
            Record.TYPE_PARAM_EVENT, Record.TYPE_PARAM_CHANGED -> {
                if (rec.data.size >= 16) {
                    val bb = ByteBuffer.wrap(rec.data).order(ByteOrder.LITTLE_ENDIAN)
                    val slot = bb.int; val param = bb.int; val valueType = bb.int; val raw = bb.int
                    if (tunerActive && slot == tunerSlotId && param == tunerNoteId && valueType == AmplifiProtocol.VALUE_TYPE_FLOAT) {
                        val v = java.lang.Float.intBitsToFloat(raw)
                        _tunerNote.value = if (v.isNaN() || v < 0f) null else v   // -1 means no note
                    } else {
                        onParamChanged(slot, param, valueType, raw)
                    }
                }
            }
        }
    }

    // ---- the amp's own tuner ------------------------------------------------------------------------------

    // Tuner commands go through one queue so they reach the amp in the order they were asked for.
    // As separate background jobs, "stop" (leaving the tab) could land after a later "start".
    @Volatile private var tunerOps = Channel<Boolean>(Channel.UNLIMITED)

    /** Engage the amp's tuner and start receiving its readings. */
    fun startAmpTuner() { tunerOps.trySend(true) }

    private suspend fun doStartTuner() {
        val table = symbols; val ed = editor
        if (table == null || ed == null || !_ready.value) return
        val slot = table.id(AmplifiProtocol.SYM_TUNER)
        val enable = table.id(AmplifiProtocol.SYM_TUNER_ENABLE)
        val note = table.id(AmplifiProtocol.SYM_TUNER_NOTE)
        if (slot == null || enable == null || note == null) { Log.w(TAG, "tuner symbols missing"); return }
        tunerSlotId = slot; tunerNoteId = note
        val on = call(ed, AmplifiProtocol.CMD_ED_SET_DSP_MODEL_PARAM, AmplifiProtocol.setDspParamInt(slot, enable, 1))
        val reg = call(ed, AmplifiProtocol.CMD_ED_REGISTER_DSP_EVENT, AmplifiProtocol.dspEventArgs(slot, note))
        tunerActive = on?.result == 0 && reg?.result == 0
        _ampTunerEngaged.value = tunerActive
        Log.i(TAG, "amp tuner: enable=${on?.result} register=${reg?.result} active=$tunerActive")
    }

    private fun eventKey(slot: Int, param: Int): Long = (slot.toLong() shl 32) or (param.toLong() and 0xFFFFFFFFL)

    @Volatile private var subscribeJob: Job? = null

    /** (Re)subscribe for the tone now live; a newer request replaces one that is still running. */
    private fun startSubscribe() {
        subscribeJob?.cancel()
        subscribeJob = sessionScope.launch { subscribeToParamEvents() }
    }

    /**
     * Ask the amp to tell us when any parameter of the live tone changes, so turning a knob on the
     * amp moves the matching control here. Each (slot, parameter) is subscribed once per session.
     */
    private suspend fun subscribeToParamEvents() {
        val table = symbols ?: return
        val ed = editor ?: return
        val preset = _livePreset.value ?: return
        val map = HashMap<Long, PresetCodec.Param>()
        val todo = ArrayList<Triple<Long, Int, Int>>()
        for (b in preset.blocks()) {
            val slot = table.id(b.symbol) ?: continue
            for (pr in b.params) {
                if (!(pr.isFloat || pr.isBool || pr.isInt)) continue
                val pid = table.id(AmplifiProtocol.editorParamName(b.symbol, pr.name)) ?: continue
                val k = eventKey(slot, pid)
                map[k] = pr
                todo += Triple(k, slot, pid)
            }
        }
        // Publish the new tone's parameters first, so changes made on the amp land in this tone even
        // while the subscriptions below are still being made.
        eventParams = map
        for ((k, slot, pid) in todo) {
            if (!isRunning) return
            if (k in subscribed) continue
            val r = call(ed, AmplifiProtocol.CMD_ED_REGISTER_DSP_EVENT, AmplifiProtocol.dspEventArgs(slot, pid), 1_500)
            if (r != null && r.result == 0) subscribed.add(k)       // a failed one is retried next time
            delay(20)           // don't burst: the amp has been seen to close a stream under load
        }
        Log.i(TAG, "subscribed to ${subscribed.size} parameters")
    }

    /** A parameter changed on the amp itself: mirror it into the editor. */
    private fun onParamChanged(slot: Int, param: Int, valueType: Int, raw: Int) {
        if (slot == GLOBAL_SLOT && param == masterParamId && valueType == AmplifiProtocol.VALUE_TYPE_FLOAT) {
            _masterVolume.value = java.lang.Float.intBitsToFloat(raw)
            return
        }
        val pr = eventParams[eventKey(slot, param)] ?: return
        val changed = when (valueType) {
            AmplifiProtocol.VALUE_TYPE_FLOAT -> {
                val v = java.lang.Float.intBitsToFloat(raw)
                (pr.record.asFloat != v).also { if (it) pr.record.setFloat(v) }
            }
            AmplifiProtocol.VALUE_TYPE_BOOL -> {
                (pr.record.asBool != (raw != 0)).also { if (it) pr.record.setBool(raw != 0) }
            }
            AmplifiProtocol.VALUE_TYPE_INT -> {
                (pr.record.asInt != raw).also { if (it) pr.record.setInt(raw) }
            }
            else -> false
        }
        if (changed) {
            if (BuildConfig.DEBUG) Log.d("AmplifiRX", "amp changed ${pr.name} (type $valueType)")
            _dirty.value = true
            _presetRevision.value = _presetRevision.value + 1
        }
    }



    fun stopAmpTuner() {
        tunerActive = false
        _ampTunerEngaged.value = false
        _tunerNote.value = null
        tunerOps.trySend(false)
    }

    private suspend fun doStopTuner() {
        val table = symbols; val ed = editor
        if (table == null || ed == null || !_ready.value) return
        val slot = table.id(AmplifiProtocol.SYM_TUNER) ?: return
        val enable = table.id(AmplifiProtocol.SYM_TUNER_ENABLE) ?: return
        val note = table.id(AmplifiProtocol.SYM_TUNER_NOTE) ?: return
        call(ed, AmplifiProtocol.CMD_ED_UNREGISTER_DSP_EVENT, AmplifiProtocol.dspEventArgs(slot, note))
        call(ed, AmplifiProtocol.CMD_ED_SET_DSP_MODEL_PARAM, AmplifiProtocol.setDspParamInt(slot, enable, 0))
    }

    // ---- preset name cache (the user's own data, in app-private storage) --------------------------------

    private fun loadCachedNames(mac: String) {
        runCatching {
            val f = File(context.filesDir, NAME_CACHE)
            if (!f.exists()) { _ampPresets.value = emptyList(); return }
            val o = JSONObject(f.readText())
            if (o.optString("mac") != mac) { _ampPresets.value = emptyList(); return }
            val arr = o.getJSONArray("names")
            _ampPresets.value = (0 until arr.length()).map { arr.getJSONObject(it).let { e -> e.getInt("i") to e.getString("n") } }
        }
    }

    private fun saveCachedNames(mac: String, names: List<Pair<Int, String>>) {
        runCatching {
            val arr = JSONArray()
            names.forEach { (i, n) -> arr.put(JSONObject().put("i", i).put("n", n)) }
            File(context.filesDir, NAME_CACHE).writeText(JSONObject().put("mac", mac).put("names", arr).toString())
        }
    }

    // ---- UI contract kept for the existing screens ---------------------------------------------------------

    fun setGuitarVolume(vol: Float) {
        _hardwareState.value = _hardwareState.value.copy(guitarVolume = vol)
    }

}
