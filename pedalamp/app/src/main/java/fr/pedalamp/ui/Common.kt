package fr.pedalamp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
    modifier: Modifier = Modifier, scale: Float = 10f, ink: Color = Ink.Text, onChange: (Float) -> Unit = {}, onDone: (Float) -> Unit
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
        Canvas(Modifier.size(76.dp)) {
            val frac = ((shown - range.start) / span).coerceIn(0f, 1f)
            val r = size.width / 2
            fun dir(f: Float) = Math.toRadians((135 + 270 * f).toDouble()).let { Offset(cos(it).toFloat(), sin(it).toFloat()) }
            // Graduations sérigraphiées, de 0 à 10.
            for (i in 0..10) { val d = dir(i / 10f); drawLine(ink.copy(alpha = if (enabled) 1f else .4f), center + d * (r * .84f), center + d * (r * if (i % 5 == 0) 1f else .94f), (if (i % 5 == 0) 2.5f else 1.5f).dp.toPx()) }
            val k = r * .72f
            drawCircle(Color(0x80000000), k * 1.04f, center + Offset(k * .06f, k * .14f))
            // Jupe crantée, puis capuchon.
            drawCircle(Color(0xFF0D0C0B), k)
            for (i in 0 until 24) { val a = i * Math.PI / 12; val d = Offset(cos(a).toFloat(), sin(a).toFloat()); drawLine(Color(0xFF3B3733), center + d * (k * .84f), center + d * (k * .98f), 1.5.dp.toPx()) }
            drawCircle(Brush.linearGradient(listOf(Color(0xFF55504A), Color(0xFF171513)), center - Offset(k, k) * .6f, center + Offset(k, k) * .6f), k * .78f)
            drawLine(if (enabled) (if (held != null) color else Color(0xFFFBF6EA)) else Ink.Dim, center + dir(frac) * (k * .12f), center + dir(frac) * (k * .96f), 3.5.dp.toPx())
        }
        Text(text, style = MaterialTheme.typography.titleSmall, color = ink)
        Text(label, style = MaterialTheme.typography.labelMedium, color = ink, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
    }
}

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

/** Accordeur de pédalier : la note en grand, une rangée de voyants pour l'écart. */
@Composable
fun TunerPanel(note: Float?, modifier: Modifier = Modifier) {
    val near = note?.let(::nearestNote)
    val inTune = near != null && near.second in -3..3
    Column(modifier.fillMaxSize().padding(8.dp).recess().padding(horizontal = 16.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(near?.let { NOTE_NAMES[it.first] } ?: "–", fontFamily = Stencil, fontWeight = FontWeight.Black, fontSize = 150.sp, lineHeight = 150.sp,
            color = if (near == null) Ink.Line else if (inTune) Ink.Green else Ink.Text)
        Text(near?.let { SOLFEGE[it.first] } ?: "Jouez une corde", color = Ink.Dim, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))
        Canvas(Modifier.widthIn(max = 560.dp).fillMaxWidth().height(44.dp)) {
            // Un voyant tous les cinq centièmes ; celui du milieu est vert.
            val n = 21; val step = size.width / n; val r = (step * .3f).coerceAtMost(8.dp.toPx())
            val at = near?.let { if (inTune) 10 else (10 + it.second / 5f).roundToInt().coerceIn(0, 20).let { i -> if (i == 10) (if (near.second < 0) 9 else 11) else i } }
            for (i in 0 until n) jewel(Offset(step * (i + .5f), center.y), if (i == 10) r * 1.35f else r, i == at, if (i == 10) Ink.Green else Ink.Red)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            when { near == null -> ""; inTune -> "Accordé"; near.second < 0 -> "${near.second} cents : tendez"; else -> "+${near.second} cents : détendez" },
            color = if (inTune) Ink.Green else Ink.Text, style = MaterialTheme.typography.titleMedium
        )
    }
}

val PlateShape = RoundedCornerShape(4.dp)
