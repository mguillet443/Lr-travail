package fr.pedalamp.audio

import fr.pedalamp.tab.Score
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

fun clock(seconds: Float): String = "%d:%02d".format(seconds.toInt() / 60, seconds.toInt() % 60)

/** Une prise : le fichier WAV et, à côté, un fichier texte lisible avec ses accords. */
data class Take(val file: File, val seconds: Float, val summary: String, val chords: List<Pair<Float, String>>) {
    val name: String get() = file.nameWithoutExtension
    val sheet: File get() = sheetOf(file)
    val tab: File get() = tabOf(file)

    companion object {
        fun tabOf(wav: File) = File(wav.parentFile, wav.nameWithoutExtension + ".tab.json")
        fun sheetOf(wav: File) = File(wav.parentFile, wav.nameWithoutExtension + ".txt")

        fun sheet(a: Analysis): String = buildString {
            appendLine(listOfNotNull(a.key?.let { "Tonalité : ${it.french}" }, a.tempo?.let { "Tempo : $it" }).joinToString(", "))
            a.history.forEach { appendLine("%.2f\t%s".format(Locale.US, it.at, it.played.label)) }
        }

        fun read(wav: File): Take? {
            val seconds = WavWriter.seconds(wav) ?: return null
            val lines = runCatching { sheetOf(wav).readLines() }.getOrDefault(emptyList())
            return Take(wav, seconds, lines.firstOrNull().orEmpty(), lines.drop(1).mapNotNull { l ->
                val (t, c) = l.split('\t').takeIf { it.size == 2 } ?: return@mapNotNull null
                t.toFloatOrNull()?.let { it to c }
            })
        }
    }
}

data class StudioState(
    val active: Boolean = false,
    val recording: Boolean = false,
    val seconds: Float = 0f,
    /** Crête récente, 0 à 1. */
    val level: Float = 0f,
    val clipped: Boolean = false,
    val analysis: Analysis = Analysis(),
    val message: String? = null
)

/** La tablature ouverte. [score] reste nul pendant l'analyse. */
data class OpenSheet(val take: Take, val score: Score? = null, val progress: Float = 0f, val error: String? = null, val canUndo: Boolean = false)

data class Playing(val file: File, val position: Float)

/** Écoute la guitare, reconnaît ce qui est joué et, si on le demande, l'enregistre. Rien ne quitte le téléphone. */
class Studio(private val audio: AudioBackend, private val dir: File, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(StudioState())
    val state: StateFlow<StudioState> = _state.asStateFlow()
    private val _takes = MutableStateFlow<List<Take>>(emptyList())
    val takes: StateFlow<List<Take>> = _takes.asStateFlow()
    private val _inputs = MutableStateFlow<List<InputChoice>>(emptyList())
    val inputs: StateFlow<List<InputChoice>> = _inputs.asStateFlow()
    private val chosen = MutableStateFlow<Int?>(null)
    private val _playing = MutableStateFlow<Playing?>(null)
    val playing: StateFlow<Playing?> = _playing.asStateFlow()

    private var job: Job? = null
    private var player: AudioOutput? = null
    private var playJob: Job? = null

    init {
        audio.onInputsChanged(::refreshInputs)
        refreshInputs()
        scope.launch(Dispatchers.IO) { dir.mkdirs(); rescan() }
    }

    fun allowed() = audio.allowed()
    fun refreshInputs() { _inputs.value = audio.inputs() }

    /** L'entrée choisie ; à défaut l'USB, qui prend le son de l'ampli directement. */
    fun input(list: List<InputChoice> = _inputs.value): InputChoice? =
        list.firstOrNull { it.id == chosen.value } ?: list.firstOrNull { it.usb } ?: list.firstOrNull()

    fun choose(i: InputChoice) {
        chosen.value = i.id
        _inputs.value = _inputs.value.toList()
        if (_state.value.active && !_state.value.recording) { stop(); listen() }
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }

    fun listen() = start(null)
    fun stopListening() { if (!_state.value.recording) stop() }
    fun toggleRecord(preset: String?) { if (_state.value.recording) stop() else start(preset.orEmpty()) }

    private fun start(takeName: String?) {
        if (!audio.allowed()) { _state.update { it.copy(message = "Autorisez le micro depuis l'onglet Studio.") }; return }
        val input = input() ?: run { _state.update { it.copy(message = "Aucune entrée son disponible.") }; return }
        stopPlaying()
        val old = job
        old?.cancel()
        _state.value = StudioState(active = true, recording = takeName != null)
        job = scope.launch(Dispatchers.IO) { old?.join(); run(input, takeName) }
    }

    fun stop() {
        if (job == null) return
        job?.cancel(); job = null
        _state.update { it.copy(active = false, recording = false, level = 0f) }
    }

    private fun newFile(preset: String): File {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH'h'mm'm'ss", Locale.US).format(Date())
        return File(dir, clean(if (preset.isBlank()) stamp else "$stamp $preset") + ".wav")
    }

    private suspend fun run(choice: InputChoice, takeName: String?) {
        val me = kotlinx.coroutines.currentCoroutineContext()[Job]
        var input: AudioInput? = null
        var wav: WavWriter? = null
        var file: File? = null
        var problem: String? = null
        var analyzer: MusicAnalyzer? = null
        // L'analyse a sa propre tâche : si elle prend du retard, elle saute des morceaux, l'enregistrement jamais.
        val queue = Channel<FloatArray>(48)
        var worker: Job? = null
        try {
            val inp = audio.open(choice).also { input = it }
            val a = MusicAnalyzer(inp.rate).also { analyzer = it }
            if (takeName != null) { file = newFile(takeName); wav = WavWriter(file!!, inp.rate, inp.channels) }
            worker = scope.launch(Dispatchers.Default) {
                for (x in queue) if (a.feed(x, x.size) && job === me) _state.update { it.copy(analysis = a.result) }
            }
            val buf = ShortArray(inp.rate / 25 * inp.channels)
            var frames = 0L; var hold = 0f; var checked = 0f
            while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                val n = inp.read(buf)
                if (n < 0) { problem = "L'entrée son a été débranchée."; break }
                if (n == 0) { delay(5); continue }
                wav?.write(buf, n)
                val mono = FloatArray(n / inp.channels)
                var peak = 0
                for (i in mono.indices) {
                    var s = 0
                    for (c in 0 until inp.channels) { val v = buf[i * inp.channels + c].toInt(); s += v; peak = maxOf(peak, abs(v)) }
                    mono[i] = s / (32768f * inp.channels)
                }
                queue.trySend(mono)
                frames += mono.size
                val t = frames / inp.rate.toFloat()
                hold = maxOf(peak / 32768f, hold * 0.85f)
                if (job === me) _state.update { it.copy(seconds = t, level = hold, clipped = it.clipped || peak >= 32700) }
                if (wav != null && t - checked > 5) { checked = t; if (dir.usableSpace < MIN_FREE) { problem = "Mémoire presque pleine : prise arrêtée."; break } }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = if (input == null) "Impossible d'ouvrir l'entrée son. Une autre application l'utilise peut-être." else "Enregistrement interrompu : ${e.message}"
        } finally {
            runCatching { input?.close() }
            queue.close()
            val f = file
            if (f != null) {
                val ok = runCatching { wav?.close() }.isSuccess
                if (!ok && problem == null) problem = "La prise n'a pas pu être terminée correctement."
                val length = wav?.seconds ?: 0f
                // Toujours exécuté, même après « stop » : c'est ce qui range la prise.
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    if (length < 0.5f) f.delete()
                    else { worker?.join(); runCatching { Take.sheetOf(f).writeText(Take.sheet(analyzer!!.result)) } }
                    rescan()
                }
            }
            if (problem != null) _state.update { it.copy(active = false, recording = false, level = 0f, message = problem) }
        }
    }

    // ---- tablature ----

    private val _sheet = MutableStateFlow<OpenSheet?>(null)
    val sheet: StateFlow<OpenSheet?> = _sheet.asStateFlow()
    private val past = ArrayDeque<Score>()
    private var sheetJob: Job? = null
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val writer = Dispatchers.IO.limitedParallelism(1)

    /** Ouvre la tablature d'une prise ; [again] la refait depuis le son, sans tenir compte des corrections. */
    fun openSheet(t: Take, again: Boolean = false) {
        if (_state.value.recording) return
        stop(); stopPlaying()
        sheetJob?.cancel()
        val old = _sheet.value?.takeIf { it.take.file == t.file }?.score
        if (old == null) past.clear() else if (again) past.addLast(old)
        _sheet.value = OpenSheet(t)
        sheetJob = scope.launch(Dispatchers.Default) {
            val me = kotlinx.coroutines.currentCoroutineContext()
            try {
                val saved = if (again) null else runCatching { Score.parse(t.tab.readText()) }.getOrNull()
                val s = saved ?: Score.of(Transcriber.transcribe(t.file) { p -> me.ensureActive(); _sheet.update { it?.copy(progress = p) } })
                me.ensureActive()
                _sheet.value = OpenSheet(t, s, 1f, canUndo = past.isNotEmpty())
                if (saved == null) save(t, s)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _sheet.value = OpenSheet(t, error = "Impossible de lire cette prise.")
            }
        }
    }

    fun closeSheet() { sheetJob?.cancel(); stopPlaying(); past.clear(); _sheet.value = null }

    fun edit(change: (Score) -> Score) {
        val o = _sheet.value ?: return
        val old = o.score ?: return
        val new = change(old)
        if (new == old) return
        past.addLast(old); if (past.size > 50) past.removeFirst()
        _sheet.value = o.copy(score = new, canUndo = true)
        save(o.take, new)
    }

    fun undo() {
        val o = _sheet.value ?: return
        val s = past.removeLastOrNull() ?: return
        _sheet.value = o.copy(score = s, canUndo = past.isNotEmpty())
        save(o.take, s)
    }

    private fun save(t: Take, s: Score) = scope.launch(writer) {
        runCatching { val tmp = File(t.tab.path + ".tmp"); tmp.writeText(s.json()); check(tmp.renameTo(t.tab)) }
            .onFailure { _state.update { it.copy(message = "La tablature n'a pas pu être enregistrée.") } }
    }

    // ---- les prises ----

    private fun rescan() {
        _takes.value = dir.listFiles { f -> f.extension == "wav" }.orEmpty()
            .filter { !(_state.value.recording && System.currentTimeMillis() - it.lastModified() < 1500 && WavWriter.seconds(it)?.let { s -> s < 0.5f } != false) }
            .sortedByDescending { it.lastModified() }.mapNotNull(Take::read)
    }

    fun rename(t: Take, name: String) = scope.launch(Dispatchers.IO) {
        val to = File(dir, clean(name) + ".wav")
        if (to.exists()) { if (to != t.file) _state.update { it.copy(message = "Une prise porte déjà ce nom.") }; return@launch }
        if (_playing.value?.file == t.file) stopPlaying()
        if (t.file.renameTo(to)) { t.sheet.renameTo(Take.sheetOf(to)); t.tab.renameTo(Take.tabOf(to)) }
        rescan()
    }

    fun delete(t: Take) = scope.launch(Dispatchers.IO) {
        if (_playing.value?.file == t.file) stopPlaying()
        t.file.delete(); t.sheet.delete(); t.tab.delete(); rescan()
    }

    fun togglePlay(t: Take) {
        if (_playing.value?.file == t.file) { stopPlaying(); return }
        if (_state.value.recording) return
        stop(); stopPlaying()
        val p = runCatching { audio.play(t.file) { stopPlaying() } }.getOrElse { _state.update { s -> s.copy(message = "Lecture impossible.") }; return }
        player = p
        _playing.value = Playing(t.file, 0f)
        playJob = scope.launch { while (true) { _playing.value = Playing(t.file, p.position); delay(100) } }
    }

    @Synchronized fun stopPlaying() {
        playJob?.cancel(); playJob = null
        player?.stop(); player = null
        _playing.value = null
    }

    fun close() { stop(); stopPlaying(); audio.onInputsChanged(null) }

    companion object {
        private const val MIN_FREE = 60L * 1024 * 1024
        fun clean(name: String) = name.map { if (it in "\\/:*?\"<>|" || it < ' ') '-' else it }.joinToString("").trim().trim('.').take(80).ifEmpty { "Prise" }
    }
}
