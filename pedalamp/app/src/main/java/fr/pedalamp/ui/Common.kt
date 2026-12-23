package fr.pedalamp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Affiche « 7,5 » sur 10 pour un bouton ordinaire, la valeur brute sinon. */
fun dial(v: Float, range: ClosedFloatingPointRange<Float>, scale: Float = 10f): String {
    val unit = range.start >= 0f && range.endInclusive <= 1f
    val x = if (unit) v * scale else v
    return "%.1f".format(java.util.Locale.FRANCE, x)
}

/** Bouton rotatif : glisser vers le haut augmente. [onChange] suit le geste, [onDone] donne la valeur finale. */
@Composable
fun Knob(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>, color: Color, enabled: Boolean,
    modifier: Modifier = Modifier, scale: Float = 10f, onChange: (Float) -> Unit = {}, onDone: (Float) -> Unit
) {
    var held by remember { mutableStateOf<Float?>(null) }
    val shown = held ?: value
    val span = (range.endInclusive - range.start).coerceAtLeast(1e-6f)
    val base by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val text = dial(shown, range, scale)
    Column(
        modifier
            .semantics(mergeDescendants = true) {
                contentDescription = label
                stateDescription = text
                progressBarRangeInfo = ProgressBarRangeInfo(shown.coerceIn(range), range, 19)
                if (enabled) setProgress { done(it.coerceIn(range)); true } else disabled()
            }
            .pointerInput(enabled, range) {
                if (!enabled) return@pointerInput
                var last = 0L
                detectVerticalDragGestures(
                    onDragStart = { held = base },
                    onDragEnd = { held?.let { done(it) }; held = null },
                    onDragCancel = { held?.let { done(it) }; held = null }
                ) { e, dy ->
                    e.consume()
                    val v = ((held ?: base) - dy / 200.dp.toPx() * span).coerceIn(range)
                    held = v
                    // On entend le réglage pendant le geste, sans noyer la liaison Bluetooth.
                    if (e.uptimeMillis - last > 150) { last = e.uptimeMillis; change(v) }
                }
            }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Canvas(Modifier.size(68.dp)) {
            val frac = ((shown - range.start) / span).coerceIn(0f, 1f)
            val w = 4.dp.toPx()
            val box = Size(size.width - w, size.height - w)
            val o = Offset(w / 2, w / 2)
            drawArc(Ink.Line, 135f, 270f, false, o, box, style = Stroke(w, cap = StrokeCap.Round))
            if (enabled) drawArc(color, 135f, 270f * frac, false, o, box, style = Stroke(w, cap = StrokeCap.Round))
            val r = size.width / 2 - 10.dp.toPx()
            drawCircle(Brush.verticalGradient(listOf(Color(0xFF4A4F54), Color(0xFF26292B))), r)
            drawCircle(Color(0xFF17191A), r, style = Stroke(1.dp.toPx()))
            val a = Math.toRadians((135 + 270 * frac).toDouble())
            val dir = Offset(cos(a).toFloat(), sin(a).toFloat())
            drawLine(if (enabled) Ink.Text else Ink.Dim, center + dir * (r * 0.45f), center + dir * (r * 0.88f), 3.dp.toPx(), StrokeCap.Round)
        }
        Text(text, style = MaterialTheme.typography.titleSmall, color = if (held != null) color else Ink.Text)
        Text(label, style = MaterialTheme.typography.bodySmall, color = Ink.Dim, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Led(on: Boolean, color: Color, modifier: Modifier = Modifier) = Box(
    modifier.size(10.dp).background(if (on) color else Ink.Case, CircleShape).border(1.dp, if (on) color else Ink.Line, CircleShape)
)

@Composable
fun Notice(title: String, body: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    Column(modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(body, color = Ink.Dim, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 420.dp))
        Spacer(Modifier.height(20.dp))
        action()
    }
}

class Choice(val title: String, val detail: String?, val selected: Boolean = false, val pick: () -> Unit)

/** Liste plein écran avec recherche : presets, modèles, blocs. */
@Composable
fun ChooserDialog(title: String, choices: List<Choice>, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val shown = remember(query, choices) {
        val words = query.lowercase().split(' ').filter { it.isNotBlank() }
        choices.filter { c -> val hay = (c.title + " " + c.detail.orEmpty()).lowercase(); words.all { it in hay } }
    }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("chooser"), color = Ink.Case) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    IconButton(onDismiss) { Icon(Icons.Default.Close, "Fermer") }
                }
                if (choices.size > 12) SearchField(query, { query = it }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                LazyColumn(Modifier.weight(1f).testTag("chooser_list")) {
                    items(shown) { c ->
                        Row(
                            Modifier.fillMaxWidth().clickable { c.pick() }.heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(c.title, style = MaterialTheme.typography.bodyLarge, color = if (c.selected) Ink.Red else Ink.Text)
                                c.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Ink.Dim) }
                            }
                            if (c.selected) Led(true, Ink.Red)
                        }
                    }
                    if (shown.isEmpty()) item { Text("Aucun résultat pour « $query »", Modifier.padding(20.dp), color = Ink.Dim) }
                }
            }
        }
    }
}

@Composable
fun SearchField(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) = OutlinedTextField(
    value, onChange, modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Rechercher") },
    leadingIcon = { Icon(Icons.Default.Search, null) },
    trailingIcon = { if (value.isNotEmpty()) IconButton({ onChange("") }) { Icon(Icons.Default.Close, "Effacer") } }
)

@Composable
fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismiss, title = { Text(title) },
        text = { OutlinedTextField(name, { name = it.take(32) }, singleLine = true, label = { Text("Nom") }) },
        confirmButton = { TextButton({ onConfirm(name) }, enabled = name.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text("Annuler") } }
    )
}

@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismiss, title = { Text(title) }, text = { Text(body) },
    confirmButton = { TextButton(onConfirm) { Text(confirm) } }, dismissButton = { TextButton(onDismiss) { Text("Annuler") } }
)

val NOTE_NAMES = listOf("A", "A♯", "B", "C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯")
private val SOLFEGE = listOf("La", "La♯", "Si", "Do", "Do♯", "Ré", "Ré♯", "Mi", "Fa", "Fa♯", "Sol", "Sol♯")

/** Note la plus proche et écart en centièmes (-50..50), à partir des demi-tons au-dessus de La donnés par l'ampli. */
fun nearestNote(semitones: Float): Pair<Int, Int> {
    val n = semitones.roundToInt()
    return n.mod(12) to ((semitones - n) * 100).roundToInt()
}

@Composable
fun TunerPanel(note: Float?, modifier: Modifier = Modifier) {
    val near = note?.let(::nearestNote)
    val inTune = near != null && near.second in -3..3
    val color = if (inTune) Ink.Green else Ink.Red
    Column(modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(near?.let { NOTE_NAMES[it.first] } ?: "–", fontFamily = Condensed, fontWeight = FontWeight.Bold, fontSize = 112.sp, lineHeight = 112.sp,
            color = if (near == null) Ink.Line else if (inTune) Ink.Green else Ink.Text)
        Text(near?.let { SOLFEGE[it.first] } ?: "Jouez une corde", color = Ink.Dim, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))
        Canvas(Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = 24.dp).height(56.dp)) {
            for (c in -50..50 step 5) {
                val x = size.width * (c + 50) / 100f
                val h = if (c == 0) size.height else if (c % 25 == 0) size.height * .6f else size.height * .35f
                drawLine(if (c == 0) Ink.Dim else Ink.Line, Offset(x, (size.height - h) / 2), Offset(x, (size.height + h) / 2), 2.dp.toPx())
            }
            if (near != null) {
                val x = size.width * (near.second.coerceIn(-50, 50) + 50) / 100f
                drawLine(color, Offset(x, 0f), Offset(x, size.height), 6.dp.toPx(), StrokeCap.Round)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            when { near == null -> ""; inTune -> "Accordé"; near.second < 0 -> "${near.second} cents : tendez"; else -> "+${near.second} cents : détendez" },
            color = color, style = MaterialTheme.typography.titleMedium
        )
    }
}

val PlateShape = RoundedCornerShape(6.dp)
