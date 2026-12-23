package fr.pedalamp.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/*
 * Le matériel : tolex, métal peint, interrupteurs, gaffer, afficheur à segments.
 * La lumière vient toujours d'en haut à gauche.
 */

/** Grain du revêtement d'ampli, répété sur tout l'écran. */
private val tolex: ImageBitmap by lazy {
    val n = 96; val r = Random(7)
    val h = Array(n) { FloatArray(n) }
    // Petites bosses irrégulières ; le motif se raccorde sur ses bords.
    repeat(900) {
        val x = r.nextInt(n); val y = r.nextInt(n); val v = r.nextFloat()
        for (dy in -2..2) for (dx in -2..2) if (dx * dx + dy * dy < 6) { val a = (y + dy).mod(n); val b = (x + dx).mod(n); h[a][b] = maxOf(h[a][b], v * (1 - (dx * dx + dy * dy) / 7f)) }
    }
    val px = IntArray(n * n) { i ->
        val x = i % n; val y = i / n
        val slope = h[y][x] - h[(y - 1).mod(n)][(x - 1).mod(n)]
        val c = (15 + slope * 14).toInt().coerceIn(6, 34)
        (0xFF shl 24) or (c shl 16) or ((c * .95f).toInt() shl 8) or (c * .9f).toInt()
    }
    Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888).asImageBitmap()
}

private val tolexBrush by lazy { ShaderBrush(ImageShader(tolex, TileMode.Repeated, TileMode.Repeated)) }
fun Modifier.tolex(): Modifier = background(tolexBrush)

/** Tôle peinte : arête claire en haut, ombre en bas. */
fun Modifier.enamel(color: Color, radius: Dp = 4.dp): Modifier = drawBehind {
    val r = CornerRadius(radius.toPx()); val e = 2.dp.toPx()
    drawRoundRect(lerp(color, Color.Black, .6f), cornerRadius = r)
    drawRoundRect(lerp(color, Color.White, .38f), size = Size(size.width, size.height - e), cornerRadius = r)
    drawRoundRect(Brush.verticalGradient(listOf(lerp(color, Color.White, .06f), color, lerp(color, Color.Black, .14f))), Offset(0f, e * .6f), Size(size.width, size.height - e * 1.6f), r)
}

/** Afficheur encastré dans son cadre de métal. */
fun Modifier.recess(): Modifier = nine(Bezel, 9.dp)

@Composable
fun Led(on: Boolean, color: Color, modifier: Modifier = Modifier) = Canvas(modifier.size(14.dp)) { jewel(center, 5.dp.toPx(), on, color) }

/** Bande de gaffer blanc écrite au marqueur, posée à la main donc jamais tout à fait droite. */
@Composable
fun Tape(label: String, seed: Int, modifier: Modifier = Modifier, size: TextUnit = 18.sp, lines: Int = 1, dim: Boolean = false) {
    val tilt = remember(seed) { Random(seed * 7919 + 3).nextFloat() * 2.4f - 1.2f }
    Text(
        label,
        modifier.graphicsLayer { rotationZ = tilt }.drawWithCache {
            val r = Random(seed + 11); val t = 3.dp.toPx(); val w = this.size.width; val h = this.size.height
            // Bouts déchirés, bords longs nets.
            val p = Path().apply {
                moveTo(t * r.nextFloat(), 0f); lineTo(w - t * r.nextFloat(), 0f)
                for (i in 1..5) lineTo(w - t * r.nextFloat(), h * i / 5)
                for (i in 5 downTo 1) lineTo(t * r.nextFloat(), h * i / 5)
                close()
            }
            val paper = if (dim) Color(0xFF8D877A) else Ink.Tape
            onDrawBehind {
                drawPath(p.apply { translate(Offset(0f, 1.5.dp.toPx())) }, Color(0x73000000)); p.translate(Offset(0f, -1.5.dp.toPx()))
                drawPath(p, paper)
                clipPath(p) {
                    // Trame du tissu.
                    var y = 0f; while (y < h) { drawLine(Color(0x12000000), Offset(0f, y), Offset(w, y), 1f); y += 3.dp.toPx() }
                    drawRect(Color(0x26FFFFFF), size = Size(w, h * .3f))
                }
            }
        }.padding(horizontal = 9.dp, vertical = 3.dp),
        color = Color(0xFF14110F), fontFamily = Marker, fontSize = size, lineHeight = size * 1.08f, maxLines = lines, overflow = TextOverflow.Ellipsis
    )
}

private val SEGMENTS = mapOf(
    '0' to "abcdef", '1' to "bc", '2' to "abged", '3' to "abgcd", '4' to "fgbc", '5' to "afgcd", '6' to "afgedc", '7' to "abc", '8' to "abcdefg", '9' to "abcdfg",
    'A' to "abcefg", 'B' to "cdefg", 'C' to "adef", 'D' to "bcdeg", '–' to "g"
)

/** Afficheur rouge à sept segments, comme sur un vrai pédalier : B et D s'y lisent en minuscules. */
@Composable
fun SegmentDisplay(value: String, digits: Int, height: Dp, modifier: Modifier = Modifier, lit: Float = 1f) {
    val w = height * .56f
    Canvas(modifier.semantics { text = AnnotatedString(value) }.size(w * digits, height)) {
        val cell = w.toPx(); val s = cell * .115f
        val left = cell * .14f; val right = cell * .8f; val top = s; val bottom = size.height - s; val mid = size.height / 2
        value.takeLast(digits).padStart(digits).forEachIndexed { i, ch ->
            fun seg(name: Char, a: Offset, b: Offset) {
                val on = name in SEGMENTS[ch].orEmpty()
                val o = Offset(i * cell, 0f); val lean = { p: Offset -> o + Offset(p.x + (size.height / 2 - p.y) * .07f, p.y) }
                val d = if (a.y == b.y) Offset(s * .75f, 0f) else Offset(0f, s * .75f)
                if (on) drawLine(Ink.Red.copy(alpha = .28f * lit), lean(a + d), lean(b - d), s * 2.6f, StrokeCap.Round)
                drawLine(if (on) lerp(Color(0xFF2A0705), Ink.Red, lit) else Color(0xFF1E0605), lean(a + d), lean(b - d), s * 1.25f, StrokeCap.Butt)
            }
            seg('a', Offset(left, top), Offset(right, top)); seg('g', Offset(left, mid), Offset(right, mid)); seg('d', Offset(left, bottom), Offset(right, bottom))
            seg('f', Offset(left, top), Offset(left, mid)); seg('b', Offset(right, top), Offset(right, mid))
            seg('e', Offset(left, mid), Offset(left, bottom)); seg('c', Offset(right, mid), Offset(right, bottom))
        }
    }
}

// ---- commandes ordinaires, aux couleurs du matériel. Elles remplacent celles de Material dans ce paquet. ----

private val Cut = RoundedCornerShape(3.dp)

@Composable
fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    androidx.compose.material3.Button(onClick, modifier.heightIn(min = 48.dp), enabled, Cut, content = content)

@Composable
fun OutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    androidx.compose.material3.Button(onClick, modifier.heightIn(min = 48.dp), enabled, Cut,
        ButtonDefaults.buttonColors(containerColor = Ink.PlateHigh, contentColor = Ink.Text, disabledContainerColor = Ink.Plate, disabledContentColor = Ink.Line), content = content)

@Composable
fun TextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    androidx.compose.material3.TextButton(onClick, modifier, enabled, Cut, ButtonDefaults.textButtonColors(contentColor = Ink.Tape), content = content)

@Composable
fun FilterChip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier) =
    androidx.compose.material3.FilterChip(selected, onClick, label, modifier, shape = Cut, border = null,
        colors = FilterChipDefaults.filterChipColors(containerColor = Ink.PlateHigh, labelColor = Ink.Text, selectedContainerColor = Ink.Tape, selectedLabelColor = Ink.Case))

@Composable
fun AssistChip(onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier, leadingIcon: @Composable (() -> Unit)? = null) =
    androidx.compose.material3.AssistChip(onClick, label, modifier, leadingIcon = leadingIcon, shape = Cut, border = null,
        colors = androidx.compose.material3.AssistChipDefaults.assistChipColors(containerColor = Ink.PlateHigh, labelColor = Ink.Text, leadingIconContentColor = Ink.Text))

/** Inverseur à glissière. [onChange] nul : simple témoin, la ligne entière est touchable. */
@Composable
fun Switch(checked: Boolean, onChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true, color: Color = Ink.Red) = Box(
    modifier.then(if (onChange != null) Modifier.toggleable(checked, enabled, Role.Switch, onChange) else Modifier).defaultMinSize(60.dp, 48.dp), Alignment.Center
) {
    Canvas(Modifier.size(56.dp, 28.dp)) {
        val r = CornerRadius(3.dp.toPx())
        drawRoundRect(Color(0xFF4A443D), cornerRadius = r)
        drawRoundRect(if (checked && enabled) color else Color(0xFF0B0A09), Offset(1.dp.toPx(), 1.dp.toPx()), Size(size.width - 2.dp.toPx(), size.height - 2.5.dp.toPx()), r)
        val w = size.width * .46f; val m = 3.dp.toPx(); val x = if (checked) size.width - w - m else m
        val h = size.height - 2 * m
        drawRoundRect(Color(0x80000000), Offset(x, m + 1.5.dp.toPx()), Size(w, h), r)
        drawRoundRect(Brush.verticalGradient(if (enabled) listOf(Color(0xFFF1EDE4), Color(0xFF8F8A80)) else listOf(Color(0xFF6E6960), Color(0xFF46423C))), Offset(x, m), Size(w, h), r, style = Fill)
        for (i in -1..1) drawLine(Color(0x66000000), Offset(x + w / 2 + i * 4.dp.toPx(), m + h * .25f), Offset(x + w / 2 + i * 4.dp.toPx(), m + h * .75f), 1.5.dp.toPx())
    }
}

/** Titre d'écran au pochoir. */
@Composable
fun ScreenTitle(s: String, modifier: Modifier = Modifier) = Text(s.uppercase(), modifier, style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
