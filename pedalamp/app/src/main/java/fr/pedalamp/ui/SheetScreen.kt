package fr.pedalamp.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.pedalamp.audio.OpenSheet
import fr.pedalamp.audio.Studio
import fr.pedalamp.tab.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Taille d'un interligne à l'écran. */
private val UNIT = 7.dp

@Composable
fun SheetScreen(studio: Studio, sheet: OpenSheet) {
    BackHandler { studio.closeSheet() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fonts = remember { SheetFonts(context) }
    var view by rememberSaveable { mutableStateOf(SheetView.BOTH) }
    var selected by remember(sheet.take.file) { mutableIntStateOf(-1) }
    var redo by remember { mutableStateOf(false) }
    val playing by studio.playing.collectAsStateWithLifecycle()
    val score = sheet.score
    val message by studio.state.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ studio.closeSheet() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour au studio") }
            Text(sheet.take.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            if (score != null) {
                IconButton({ studio.undo() }, enabled = sheet.canUndo) { Icon(Icons.AutoMirrored.Filled.Undo, "Annuler la modification") }
                IconButton({ studio.togglePlay(sheet.take) }) { Icon(if (playing != null) Icons.Default.Stop else Icons.Default.PlayArrow, if (playing != null) "Arrêter la lecture" else "Écouter en suivant", tint = Ink.Red) }
                var menu by remember { mutableStateOf(false) }
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Default.Share, "Partager ou refaire") }
                    DropdownMenu(menu, { menu = false }) {
                        fun item(ext: String, type: String, write: (File) -> Unit): () -> Unit = {
                            menu = false
                            scope.launch {
                                val f = withContext(Dispatchers.IO) { runCatching { export(context, sheet.take.name, ext, write) }.getOrNull() }
                                if (f == null) Toast.makeText(context, "Export impossible", Toast.LENGTH_SHORT).show() else share(context, f, type)
                            }
                        }
                        val name = sheet.take.name
                        DropdownMenuItem({ Text("PDF à imprimer") }, item("pdf", "application/pdf") { f -> f.outputStream().use { SheetPainter.pdf(fonts, score, view, name, it) } })
                        DropdownMenuItem({ Text("Texte (tablature simple)") }, item("txt", "text/plain") { it.writeText(score.asText(name)) })
                        DropdownMenuItem({ Text("MusicXML (MuseScore, Guitar Pro)") }, item("musicxml", "application/vnd.recordare.musicxml+xml") { it.writeText(score.asMusicXml(name)) })
                        HorizontalDivider()
                        DropdownMenuItem({ Text("Refaire depuis l'enregistrement") }, { menu = false; redo = true })
                    }
                }
            }
        }
        message.message?.let { Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error) }
        when {
            sheet.error != null -> Notice("Tablature impossible", sheet.error)
            score == null -> Notice("Écriture de la tablature", "PédalAmp réécoute la prise pour retrouver chaque note.") {
                LinearProgressIndicator({ sheet.progress }, Modifier.widthIn(max = 280.dp).fillMaxWidth())
            }
            score.hits.isEmpty() -> Notice("Aucune note trouvée", "Le son est trop faible ou trop bruité. Rapprochez le téléphone de l'ampli, ou branchez l'ampli en USB.")
            else -> {
                if (selected > score.hits.lastIndex) selected = -1
                Controls(studio, score, view) { view = it }
                Pages(Modifier.weight(1f), score, fonts, view, selected, playing?.let { p -> score.hits.indexOfLast { it.at <= p.position + 0.03f } } ?: -1) { selected = if (it == selected) -1 else it }
                if (selected >= 0) NoteEditor(studio, score, selected) { selected = -1 }
                else Text("Touchez une note pour la corriger.", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = Ink.Dim, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (redo) ConfirmDialog("Refaire la tablature ?", "Vos corrections seront remplacées. Vous pourrez encore annuler tant que la tablature reste ouverte.", "Refaire", { redo = false }) { redo = false; selected = -1; studio.openSheet(sheet.take, again = true) }
}

@Composable
private fun Controls(studio: Studio, score: Score, view: SheetView, onView: (SheetView) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        SheetView.entries.forEach { v -> FilterChip(v == view, { onView(v) }, { Text(v.label) }, Modifier.testTag("view_${v.name}")) }
        fun tempo(t: Int) = studio.edit { it.copy(tempo = t.coerceIn(Score.MIN_TEMPO, Score.MAX_TEMPO)) }
        var menu by remember { mutableStateOf(false) }
        Box {
            AssistChip({ menu = true }, { Text("Tempo ${score.tempo}") }, Modifier.testTag("tempo"))
            DropdownMenu(menu, { menu = false }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ tempo(score.tempo - 1) }) { Icon(Icons.Default.Remove, "Tempo plus lent") }
                    Text("${score.tempo}", style = MaterialTheme.typography.titleMedium)
                    IconButton({ tempo(score.tempo + 1) }) { Icon(Icons.Default.Add, "Tempo plus rapide") }
                }
                DropdownMenuItem({ Text("Deux fois plus rapide") }, { tempo(score.tempo * 2) }, enabled = score.tempo * 2 <= Score.MAX_TEMPO)
                DropdownMenuItem({ Text("Deux fois plus lent") }, { tempo(score.tempo / 2) }, enabled = score.tempo / 2 >= Score.MIN_TEMPO)
            }
        }
        AssistChip({ studio.edit { it.copy(beats = if (it.beats == 4) 3 else 4, pickup = 0) } }, { Text("Mesure ${score.beats}/4") })
        AssistChip({ studio.edit { it.copy(pickup = (it.pickup + 1) % it.beats) } }, { Text("Début : temps ${score.pickup + 1}") })
        var tunings by remember { mutableStateOf(false) }
        Box {
            AssistChip({ tunings = true }, { Text(score.tuning.label) })
            DropdownMenu(tunings, { tunings = false }) { Tuning.entries.forEach { t -> DropdownMenuItem({ Text(t.label) }, { tunings = false; studio.edit { it.retune(t) } }) } }
        }
    }
}

@Composable
private fun Pages(modifier: Modifier, score: Score, fonts: SheetFonts, view: SheetView, selected: Int, current: Int, onTap: (Int) -> Unit) = BoxWithConstraints(modifier.fillMaxWidth()) {
    val width = maxWidth - 24.dp
    val unit = with(LocalDensity.current) { UNIT.toPx() }
    val painter = remember(score, view) { SheetPainter(fonts, score, view) }
    val systems = remember(painter, width) { painter.layout(width / UNIT) }
    val colors = remember { SheetColors(Ink.Text.toArgb(), 0xFF6B7278.toInt(), Ink.Case.toArgb(), Ink.Red.toArgb(), Ink.Dim.toArgb()) }
    val list = rememberLazyListState()
    val row = if (current < 0) -1 else systems.indexOfFirst { it.contains(current) }
    LaunchedEffect(row) { if (row >= 0) list.animateScrollToItem((row - 1).coerceAtLeast(0)) }
    val tap by rememberUpdatedState(onTap)
    LazyColumn(Modifier.fillMaxSize().testTag("sheet"), list, contentPadding = PaddingValues(12.dp)) {
        items(systems) { s ->
            val here = s.contains(current); val chosen = s.contains(selected)
            Canvas(
                Modifier.fillMaxWidth().height(UNIT * s.height + 10.dp)
                    .semantics { contentDescription = "Mesures ${s.firstBar + 1} à ${s.lastBar + 1}" }
                    .pointerInput(s) { detectTapGestures { o -> s.hitAt(o.x / unit)?.let { tap(it) } } }
            ) {
                drawIntoCanvas { c ->
                    c.nativeCanvas.save(); c.nativeCanvas.scale(unit, unit)
                    painter.draw(c.nativeCanvas, s, colors, if (here) current else -1, if (chosen) selected else -1)
                    c.nativeCanvas.restore()
                }
            }
        }
    }
}

/** Six cordes, chacune avec sa case : corriger une note ou un accord revient au même geste. */
@Composable
private fun NoteEditor(studio: Studio, score: Score, hit: Int, onClose: () -> Unit) {
    val h = score.hits[hit]
    val names = remember(score.tuning) { score.tuning.open.map { val p = Spelling(null).of(it); "" + "CDEFGAB"[p.letter] + if (p.alter > 0) "♯" else "" } }
    Column(Modifier.fillMaxWidth().background(Ink.Plate).padding(8.dp).testTag("editor")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(h.chord ?: "Note", Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
            if (score.notes(h).size == 1) TextButton({ studio.edit { it.moveString(hit) } }) { Text("Autre corde") }
            TextButton({ onClose(); studio.edit { it.remove(hit) } }) { Text("Supprimer") }
            IconButton(onClose) { Icon(Icons.Default.Close, "Fermer la correction") }
        }
        Row(Modifier.fillMaxWidth()) {
            h.frets.forEachIndexed { s, f ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(names[s], color = Ink.Dim, style = MaterialTheme.typography.labelSmall)
                    IconButton({ studio.edit { it.setFret(hit, s, f + 1) } }, Modifier.testTag("up_$s")) { Icon(Icons.Default.KeyboardArrowUp, "Corde ${6 - s}, case suivante") }
                    Text(if (f == MUTE) "–" else "$f", style = MaterialTheme.typography.titleMedium, color = if (f == MUTE) Ink.Dim else Ink.Text)
                    IconButton({ studio.edit { it.setFret(hit, s, f - 1) } }, Modifier.testTag("down_$s"), enabled = f != MUTE) { Icon(Icons.Default.KeyboardArrowDown, "Corde ${6 - s}, case précédente") }
                }
            }
        }
    }
}

private fun export(c: Context, name: String, ext: String, write: (File) -> Unit): File {
    val dir = File(c.cacheDir, "partage").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
    return File(dir, Studio.clean(name) + "." + ext).also(write)
}

private fun share(c: Context, f: File, type: String) {
    val uri = FileProvider.getUriForFile(c, c.packageName + ".files", f)
    c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
        .apply { clipData = ClipData.newRawUri(f.name, uri) }.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
}
