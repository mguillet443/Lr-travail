package fr.pedalamp.ui

import android.Manifest
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.pedalamp.audio.Analysis
import fr.pedalamp.audio.Played
import fr.pedalamp.audio.Studio
import fr.pedalamp.audio.StudioState
import fr.pedalamp.audio.Take
import fr.pedalamp.audio.clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Exécute l'action une fois le micro autorisé, en le demandant si besoin. */
@Composable
private fun withMic(studio: Studio): (() -> Unit) -> Unit {
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) { studio.refreshInputs(); pending?.invoke() }
        else Toast.makeText(context, "Sans le micro, impossible d'écouter la guitare. Vous pouvez l'autoriser dans les réglages d'Android.", Toast.LENGTH_LONG).show()
        pending = null
    }
    return { action -> if (studio.allowed()) action() else { pending = action; ask.launch(Manifest.permission.RECORD_AUDIO) } }
}

/** Bouton d'enregistrement du pédalier, avec le temps écoulé. */
@Composable
fun RecordButton(vm: PedalViewModel) {
    val s by vm.studio.state.collectAsStateWithLifecycle()
    val mic = withMic(vm.studio)
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (s.recording) Text(clock(s.seconds), color = Ink.Red, style = MaterialTheme.typography.titleSmall)
        IconButton({ mic { vm.toggleRecord() } }, Modifier.testTag("record_pedal")) {
            Icon(if (s.recording) Icons.Default.Stop else Icons.Default.FiberManualRecord, if (s.recording) "Arrêter l'enregistrement" else "Enregistrer", tint = Ink.Red)
        }
    }
}

@Composable
fun StudioScreen(vm: PedalViewModel) {
    val studio = vm.studio
    val s by studio.state.collectAsStateWithLifecycle()
    val takes by studio.takes.collectAsStateWithLifecycle()
    var finding by remember { mutableStateOf(false) }
    val sheet by studio.sheet.collectAsStateWithLifecycle()
    sheet?.let { SheetScreen(studio, it); return }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight) Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(16.dp)) {
            LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(vertical = 8.dp)) { item { Console(vm, s) { finding = true } } }
            LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(vertical = 8.dp)) { takeItems(takes, studio, s) }
        } else LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp)) {
            item { Console(vm, s) { finding = true } }
            takeItems(takes, studio, s)
        }
    }
    if (finding) FindSong(s.analysis, studio::stop) { finding = false }
}

@Composable
private fun Console(vm: PedalViewModel, s: StudioState, onFind: () -> Unit) {
    val studio = vm.studio
    val inputs by studio.inputs.collectAsStateWithLifecycle()
    val mic = withMic(studio)
    val input = remember(inputs) { studio.input(inputs) }
    var menu by remember { mutableStateOf(false) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Studio", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            Box {
                TextButton({ studio.refreshInputs(); menu = true }, enabled = !s.recording) {
                    Text(input?.name ?: "Aucune entrée", maxLines = 1, overflow = TextOverflow.Ellipsis); Icon(Icons.Default.ArrowDropDown, "Choisir l'entrée son")
                }
                DropdownMenu(menu, { menu = false }) {
                    inputs.forEach { i -> DropdownMenuItem({ Text(i.name) }, { menu = false; studio.choose(i) }, leadingIcon = { Led(i == input, Ink.Red) }) }
                    if (inputs.none { it.usb }) DropdownMenuItem(
                        { Text("Pour enregistrer l'ampli en direct, branchez-le au téléphone avec un câble USB-OTG.", Modifier.widthIn(max = 260.dp), color = Ink.Dim, style = MaterialTheme.typography.bodySmall) }, {}, enabled = false)
                }
            }
        }

        // ---- ce qu'on joue ----
        val now = s.analysis.now
        Column(Modifier.fillMaxWidth().background(Color(0xFF070808), PlateShape).padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text(now?.label ?: "–", Modifier.testTag("chord"), fontFamily = Condensed, fontWeight = FontWeight.Bold, fontSize = 84.sp, lineHeight = 88.sp, maxLines = 1,
                        color = when (now) { null -> Ink.Line; is Played.Note -> blockColor("FX2"); is Played.Chord -> Ink.Text })
                    Text(now?.french ?: if (s.active) "Jouez un accord ou une note" else "Touchez Écouter ou Enregistrer", color = Ink.Dim, maxLines = 1)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Fact("Tonalité", s.analysis.key?.french)
                    Fact("Tempo", s.analysis.tempo?.toString())
                }
            }
            Spacer(Modifier.height(12.dp))
            val list = rememberLazyListState()
            val h = s.analysis.history
            LaunchedEffect(h.size) { if (h.isNotEmpty()) list.scrollToItem(h.lastIndex) }
            LazyRow(Modifier.height(36.dp), list, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(h.size) { i -> ChordChip(h[i].played.label, i == h.lastIndex && now != null) }
            }
        }

        // ---- niveau et commandes ----
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Ink.PlateHigh).semantics { contentDescription = "Niveau d'entrée" }) {
            // Échelle en décibels, de -48 à 0 : une échelle droite resterait presque toujours vide.
            val db = if (s.level > 0) (1 + 20 * kotlin.math.log10(s.level) / 48).coerceIn(0f, 1f) else 0f
            Box(Modifier.fillMaxWidth(db).fillMaxHeight().background(if (s.clipped) Ink.Red else Ink.Green))
        }
        if (s.clipped) Text("Son saturé : éloignez le téléphone ou baissez le volume.", Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button({ mic { vm.toggleRecord() } }, Modifier.weight(1f).height(56.dp).testTag("record")) {
                Icon(if (s.recording) Icons.Default.Stop else Icons.Default.FiberManualRecord, null); Spacer(Modifier.width(8.dp))
                Text(if (s.recording) "Arrêter ${clock(s.seconds)}" else "Enregistrer")
            }
            OutlinedButton({ if (s.active) studio.stopListening() else mic { studio.listen() } }, Modifier.weight(1f).height(56.dp).testTag("listen"), enabled = !s.recording) {
                Text(if (s.active && !s.recording) "Ne plus écouter" else "Écouter")
            }
        }
        TextButton(onFind, Modifier.testTag("find")) { Icon(Icons.Default.Search, null); Spacer(Modifier.width(8.dp)); Text("Trouver le titre du morceau") }
        s.message?.let { m ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(m, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                TextButton({ studio.dismissMessage() }) { Text("OK") }
            }
        }
    }
}

@Composable
private fun Fact(label: String, value: String?) {
    Text(label, color = Ink.Dim, style = MaterialTheme.typography.labelSmall)
    Text(value ?: "–", style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun ChordChip(text: String, on: Boolean) = Text(
    text, Modifier.background(if (on) Ink.Red else Ink.PlateHigh, PlateShape).padding(horizontal = 12.dp, vertical = 6.dp),
    color = if (on) Ink.OnRed else Ink.Text, fontFamily = Condensed, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 22.sp, maxLines = 1
)

private fun androidx.compose.foundation.lazy.LazyListScope.takeItems(takes: List<Take>, studio: Studio, s: StudioState) {
    item { Text("Prises", Modifier.padding(top = 8.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium) }
    if (takes.isEmpty()) item { Text("Vos enregistrements apparaîtront ici, avec les accords reconnus.", color = Ink.Dim) }
    items(takes, key = { it.file.name }) { TakeRow(it, studio, canPlay = !s.recording) }
}

@Composable
private fun TakeRow(t: Take, studio: Studio, canPlay: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val playing by studio.playing.collectAsStateWithLifecycle()
    val here = playing?.takeIf { it.file == t.file }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    Column(Modifier.padding(vertical = 4.dp).fillMaxWidth().clip(PlateShape).background(Ink.Plate).border(1.dp, if (here != null) Ink.Red else Ink.Line, PlateShape)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ studio.togglePlay(t) }, enabled = canPlay) { Icon(if (here != null) Icons.Default.Stop else Icons.Default.PlayArrow, if (here != null) "Arrêter la lecture" else "Lire ${t.name}", tint = if (canPlay) Ink.Red else Ink.Dim) }
            Column(Modifier.weight(1f)) {
                Text(t.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                Text((if (here != null) clock(here.position) + " / " else "") + clock(t.seconds) + if (t.summary.isNotBlank()) ", ${t.summary}" else "", color = Ink.Dim, style = MaterialTheme.typography.bodySmall)
            }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Actions sur ${t.name}") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Partager le son") }, { menu = false; shareWav(context, t) })
                    if (t.chords.isNotEmpty()) DropdownMenuItem({ Text("Partager les accords") }, { menu = false; shareChords(context, t) })
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) DropdownMenuItem({ Text("Copier dans Musique") }, {
                        menu = false
                        scope.launch { val ok = withContext(Dispatchers.IO) { copyToMusic(context, t) }; Toast.makeText(context, if (ok) "Copié dans Musique/PédalAmp" else "Copie impossible", Toast.LENGTH_SHORT).show() }
                    })
                    DropdownMenuItem({ Text("Renommer") }, { menu = false; renaming = true })
                    DropdownMenuItem({ Text("Supprimer") }, { menu = false; deleting = true })
                }
            }
        }
        if (t.chords.isNotEmpty()) {
            // Pendant la lecture, la grille suit l'accord en cours.
            val current = here?.let { p -> t.chords.indexOfLast { it.first <= p.position } } ?: -1
            val list = rememberLazyListState()
            LaunchedEffect(current) { if (current >= 0) list.animateScrollToItem((current - 1).coerceAtLeast(0)) }
            LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                items(t.chords.size) { i -> ChordChip(t.chords[i].second, i == current) }
            }
        }
        TextButton({ studio.openSheet(t) }, Modifier.padding(start = 4.dp).testTag("tab_of_take"), enabled = canPlay) {
            Icon(Icons.Default.MusicNote, null); Spacer(Modifier.width(8.dp)); Text("Tablature et partition")
        }
    }
    if (renaming) NameDialog("Renommer la prise", t.name.take(32), "Renommer", { renaming = false }) { renaming = false; studio.rename(t, it) }
    if (deleting) ConfirmDialog("Supprimer cette prise ?", "« ${t.name} » sera effacée du téléphone.", "Supprimer", { deleting = false }) { deleting = false; studio.delete(t) }
}

/** Reconnaître un titre demande une base de millions de morceaux : on passe la main à une application qui l'a. */
@Composable
private fun FindSong(a: Analysis, freeMic: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val chords = remember(a) { a.history.mapNotNull { it.played as? Played.Chord }.map { it.label }.distinct().take(6) }
    fun open(i: Intent?, missing: String) {
        freeMic()
        val ok = i != null && runCatching { context.startActivity(i) }.isSuccess
        if (ok) onDismiss() else Toast.makeText(context, missing, Toast.LENGTH_LONG).show()
    }
    AlertDialog(onDismiss, title = { Text("Trouver le titre") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Jouez la mélodie du chant, en son clair et une note à la fois, pendant 10 à 15 secondes. PédalAmp arrête d'écouter pour laisser le micro à l'autre application.", color = Ink.Dim)
            Option("Recherche sonore Google", "La plus adaptée à une mélodie jouée") {
                open(Intent("com.google.android.googlequicksearchbox.MUSIC_SEARCH"), "Recherche indisponible ici. Ouvrez l'application Google, touchez le micro, puis « Rechercher un titre ».")
            }
            Option("Shazam", "Reconnaît surtout les enregistrements d'origine") {
                open(context.packageManager.getLaunchIntentForPackage("com.shazam.android"), "Shazam n'est pas installé.")
            }
            if (chords.size >= 2) Option("Chercher ces accords sur le web", chords.joinToString(" ")) {
                open(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search").buildUpon().appendQueryParameter("q", "chanson accords " + chords.joinToString(" ").replace("♯", "#")).build()), "Aucun navigateur.")
            }
        }
    }, confirmButton = { TextButton(onDismiss) { Text("Fermer") } })
}

@Composable
private fun Option(title: String, detail: String, onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().clip(PlateShape).background(Ink.Case).clickable(onClick = onClick).padding(12.dp)
) { Text(title, style = MaterialTheme.typography.titleSmall); Text(detail, color = Ink.Dim, style = MaterialTheme.typography.bodySmall) }

private fun shareWav(c: Context, t: Take) {
    val uri = FileProvider.getUriForFile(c, c.packageName + ".files", t.file)
    c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("audio/wav").putExtra(Intent.EXTRA_STREAM, uri)
        .apply { clipData = ClipData.newRawUri(t.name, uri) }.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
}

private fun shareChords(c: Context, t: Take) {
    val text = t.name + "\n" + t.summary + "\n\n" + t.chords.joinToString("\n") { "${clock(it.first)}  ${it.second}" }
    c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
}

@androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
private fun copyToMusic(c: Context, t: Take): Boolean {
    val r = c.contentResolver
    val uri = r.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, t.file.name); put(MediaStore.MediaColumns.MIME_TYPE, "audio/x-wav")
        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/PédalAmp"); put(MediaStore.MediaColumns.IS_PENDING, 1)
    }) ?: return false
    return runCatching {
        r.openOutputStream(uri)!!.use { o -> t.file.inputStream().use { it.copyTo(o) } }
        r.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    }.onFailure { r.delete(uri, null, null) }.isSuccess
}
