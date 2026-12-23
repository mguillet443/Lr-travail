package fr.pedalamp.ui

import android.content.Context
import android.content.res.Resources
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import fr.pedalamp.R
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/*
 * Le matériel en images : rendus 3D faits d'avance (art/render.py), décodés une seule fois.
 * À l'écran il ne reste que des copies d'images, ce que le téléphone fait sans effort.
 */
object Sprites {
    private lateinit var res: Resources
    private val cache = ConcurrentHashMap<Int, ImageBitmap>()

    fun init(context: Context) { if (!::res.isInitialized) res = context.applicationContext.resources }

    operator fun get(id: Int): ImageBitmap = cache.getOrPut(id) {
        BitmapFactory.decodeResource(res, id, BitmapFactory.Options().apply { inScaled = false }).asImageBitmap().also { it.prepareToDraw() }
    }

    /** À appeler hors du fil d'affichage : le premier écran s'ouvre sans attendre le décodage. */
    fun preload() = intArrayOf(
        R.drawable.bezel, R.drawable.box_black, R.drawable.rail, R.drawable.treadle, R.drawable.switch_up, R.drawable.switch_down,
        R.drawable.box_orange, R.drawable.box_blue, R.drawable.box_green, R.drawable.box_yellow, R.drawable.box_silver, R.drawable.box_bone, R.drawable.box_red,
        R.drawable.knob_black, R.drawable.knob_cream, R.drawable.knob_metal, R.drawable.led_off, R.drawable.led_red, R.drawable.led_amber, R.drawable.led_green,
        R.drawable.jack_left, R.drawable.jack_right, R.drawable.tile_amp, R.drawable.tile_cab, R.drawable.plate_gold, R.drawable.amp
    ).forEach { get(it) }
}

/**
 * Image découpée en neuf : les coins gardent leur taille, le milieu suit celle de l'objet. En centimètres du modèle :
 * [ppc] pixels par cm, [margin] autour de l'objet (l'ombre), [corner] taille des coins. [crop] : une matière à motif
 * se recadre au lieu de s'étirer.
 */
class Nine(val image: Int, val ppc: Float, val margin: Float, val corner: Float, val crop: Boolean = false)

private fun box(id: Int) = Nine(id, 56f, .7f, 1f)
val Bezel = Nine(R.drawable.bezel, 56f, .35f, .65f)
val PlateGold = Nine(R.drawable.plate_gold, 56f, .3f, .5f)
val AmpFront = Nine(R.drawable.amp, 40f, .5f, 2.9f, crop = true)
val TreadleTop = Nine(R.drawable.treadle, 36f, .4f, 2.6f)
val BlackBox = box(R.drawable.box_black)
val RedBox = box(R.drawable.box_red)

/** Allure d'un bloc : son boîtier, ses potards, la couleur de sa sérigraphie. */
class Look(val box: Nine, val knob: Int, val ink: Color)

private val LOOKS = mapOf(
    "FX1" to Look(box(R.drawable.box_orange), R.drawable.knob_cream, Ink.OnRed),
    "FX2" to Look(box(R.drawable.box_blue), R.drawable.knob_metal, Color.White),
    "FX3" to Look(box(R.drawable.box_green), R.drawable.knob_black, Ink.OnRed),
    "FX4" to Look(box(R.drawable.box_yellow), R.drawable.knob_black, Ink.OnRed),
    "Wah" to Look(box(R.drawable.box_silver), R.drawable.knob_black, Ink.OnRed),
    "Amp" to Look(RedBox, R.drawable.knob_cream, Ink.OnRed),
    Chain.ROUTING to Look(BlackBox, R.drawable.knob_metal, Ink.Text)
)
private val OTHER = Look(box(R.drawable.box_bone), R.drawable.knob_black, Ink.OnRed)
fun look(block: String) = LOOKS[block] ?: OTHER

private val DARK = ColorFilter.lighting(Color(0xFF6B6B6B), Color.Black)

fun DrawScope.nine(n: Nine, unit: Dp, dark: Boolean = false) {
    val img = Sprites[n.image]
    val u = min(unit.toPx(), min(size.width, size.height) / (2 * n.corner))
    val m = n.margin * u; val c = (n.margin + n.corner) * u
    val sc = ((n.margin + n.corner) * n.ppc).roundToInt()
    fun cut(len: Float, src: Int): Triple<IntArray, IntArray, IntArray> {
        val d = intArrayOf((-m).roundToInt(), (c - m).roundToInt(), (len + m - c).roundToInt(), (len + m).roundToInt())
        val mid = src - 2 * sc
        val used = if (n.crop) min(mid, ((d[2] - d[1]) / u * n.ppc).roundToInt().coerceAtLeast(1)) else mid
        return Triple(d, intArrayOf(0, sc, src - sc), intArrayOf(sc, used, sc))
    }
    val (dx, sx, sw) = cut(size.width, img.width); val (dy, sy, sh) = cut(size.height, img.height)
    for (j in 0..2) for (i in 0..2) {
        val w = dx[i + 1] - dx[i]; val h = dy[j + 1] - dy[j]
        if (w > 0 && h > 0) drawImage(img, IntOffset(sx[i], sy[j]), IntSize(sw[i], sh[j]), IntOffset(dx[i], dy[j]), IntSize(w, h), colorFilter = if (dark) DARK else null)
    }
}

fun Modifier.nine(n: Nine, unit: Dp, dark: Boolean = false) = drawBehind { nine(n, unit, dark) }

private fun DrawScope.stamp(id: Int, c: Offset, w: Float, h: Float = w, filter: ColorFilter? = null) {
    val img = Sprites[id]
    drawImage(img, IntOffset.Zero, IntSize(img.width, img.height), IntOffset((c.x - w / 2).roundToInt(), (c.y - h / 2).roundToInt()), IntSize(w.roundToInt(), h.roundToInt()), colorFilter = filter)
}

/** Voyant serti ; [r] est le rayon du verre. */
fun DrawScope.jewel(c: Offset, r: Float, on: Boolean, color: Color) {
    if (on) drawCircle(Brush.radialGradient(listOf(color.copy(alpha = .8f), color.copy(alpha = .22f), color.copy(alpha = 0f)), c, r * 4f), r * 4f, c)
    stamp(if (!on) R.drawable.led_off else when (color) { Ink.Green -> R.drawable.led_green; Ink.Red -> R.drawable.led_red; else -> R.drawable.led_amber }, c, r * 3.6f)
}

/** Interrupteur au pied. */
@Composable
fun Footswitch(size: Dp, pressed: Boolean) = Canvas(Modifier.size(size)) { stamp(if (pressed) R.drawable.switch_down else R.drawable.switch_up, center, this.size.width * 1.2f) }

@Composable
fun FootToggle(on: Boolean, enabled: Boolean, lamp: Color, modifier: Modifier = Modifier, onToggle: () -> Unit) =
    Canvas(modifier.toggleable(on, enabled, Role.Switch) { onToggle() }.size(76.dp, 104.dp)) {
        jewel(Offset(center.x, 14.dp.toPx()), 6.dp.toPx(), on, lamp)
        stamp(R.drawable.switch_up, Offset(center.x, size.height - 38.dp.toPx()), 86.dp.toPx())
    }

/** Potard. [frac] de 0 à 1 sur 270°, graduations comprises ; [r] est le rayon total. */
fun DrawScope.potard(kind: Int, c: Offset, r: Float, frac: Float, ink: Color, held: Boolean = false, enabled: Boolean = true, ticks: Int = 10) {
    fun dir(f: Float) = Math.toRadians((135 + 270 * f).toDouble()).let { Offset(cos(it).toFloat(), sin(it).toFloat()) }
    for (i in 0..ticks) {
        val d = dir(i / ticks.toFloat()); val long = i % (ticks / 2) == 0
        drawLine(ink.copy(alpha = if (enabled) 1f else .4f), c + d * (r * .86f), c + d * (r * if (long) 1f else .95f), r * if (long) .065f else .04f)
    }
    val k = r * .76f
    stamp(kind, c, k / 1.12f * 3f, filter = if (enabled) null else DARK)
    val d = dir(frac.coerceIn(0f, 1f))
    // Repère gravé : blanc sur la jupe, sombre sur un capot clair.
    val top = if (kind == R.drawable.knob_black) Color.White else Color(0xFF161311)
    drawLine(if (held) Ink.Red else top, c + d * (k * .2f), c + d * (k * .68f), r * .085f)
    drawLine(if (held) Ink.Red else if (kind == R.drawable.knob_cream) top else Color.White, c + d * (k * .76f), c + d * (k * .98f), r * .085f)
}

/** Les rails de la planche, sous une rangée de pédales. */
fun Modifier.rails(): Modifier = drawBehind {
    val img = Sprites[R.drawable.rail]; val h = 40.dp.toPx(); val sw = min(img.width, (size.width / h * img.height).roundToInt())
    for (f in floatArrayOf(.24f, .78f)) drawImage(img, IntOffset.Zero, IntSize(sw, img.height), IntOffset(0, (size.height * f - h / 2).roundToInt()), IntSize(size.width.roundToInt(), h.roundToInt()))
}

private val CABLES = listOf(Color(0xFFB3261B), Color(0xFF3A3734), Color(0xFFC9A24E), Color(0xFF2458A8))

/**
 * Le câblage : relie cette pédale à sa voisine de gauche, à [gap] de là. Sans voisine ([gap] nul), le câble file sous
 * la planche ; [last] ajoute l'arrivée de la guitare à droite. Prises à [y] du haut.
 */
fun Modifier.patched(gap: Dp?, y: Dp, seed: Int, last: Boolean = false, unit: Dp = 9.dp): Modifier = drawWithCache {
    val full = this.size
    val u = unit.toPx(); val r = Random(seed * 31 + 5)
    val top = y.toPx() + 1.5f * u; val out = 1.05f * u; val sag = (2.6f + r.nextFloat() * 1.4f) * u
    val paths = buildList {
        if (gap != null) add(Path().apply {
            val a = -gap.toPx() + out; val b = -out; val skew = (r.nextFloat() - .5f) * u
            moveTo(a, top); cubicTo(a - u * .2f + skew, top + sag, b + u * .2f + skew, top + sag, b, top)
        } to CABLES[seed.mod(CABLES.size)])
        else add(Path().apply { moveTo(-out, top); cubicTo(-out, top + 3 * u, -out - 1.2f * u, top + 5 * u, -out - .4f * u, full.height + 3 * u) } to CABLES[1])
        if (last) add(Path().apply { val x = full.width + out; moveTo(x, top); cubicTo(x, top + 3 * u, x + 1.2f * u, top + 5 * u, x + .3f * u, full.height + 3 * u) } to CABLES[1])
    }
    val w = .4f * u
    val shade = Stroke(w * 1.7f, cap = StrokeCap.Round); val body = Stroke(w, cap = StrokeCap.Round); val shine = Stroke(w * .28f, cap = StrokeCap.Round)
    onDrawBehind {
        val sz = Size(2.4f * u, 3.4f * u)
        fun right(x: Float) = stamp(R.drawable.jack_right, Offset(x + out, y.toPx() + .55f * u), sz.width, sz.height)
        for ((p, c) in paths) {
            drawContext.transform.translate(w * .5f, w * .8f); drawPath(p, Color(0x66000000), style = shade); drawContext.transform.translate(-w * .5f, -w * .8f)
        }
        stamp(R.drawable.jack_left, Offset(-out, y.toPx() + .55f * u), sz.width, sz.height)
        if (gap != null) right(-gap.toPx())
        if (last) right(size.width)
        for ((p, c) in paths) {
            drawPath(p, c, style = body)
            drawContext.transform.translate(-w * .16f, -w * .16f); drawPath(p, Color(0x59FFFFFF), style = shine); drawContext.transform.translate(w * .16f, w * .16f)
        }
    }
}
