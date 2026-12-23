package fr.pedalamp.tab

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.res.ResourcesCompat
import fr.pedalamp.R
import java.io.OutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class SheetView(val label: String, val staff: Boolean, val tab: Boolean) {
    TAB("Tablature", false, true), STAFF("Partition", true, false), BOTH("Les deux", true, true)
}

class SheetColors(val ink: Int, val line: Int, val paper: Int, val accent: Int, val dim: Int) {
    companion object { val PRINT = SheetColors(0xFF000000.toInt(), 0xFF777777.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFF555555.toInt()) }
}

class SheetFonts(context: Context) {
    val music: Typeface = ResourcesCompat.getFont(context, R.font.pedalscore)!!
    val text: Typeface = ResourcesCompat.getFont(context, R.font.barlow_condensed_semibold)!!
}

/** Une ligne de partition prête à dessiner. Les distances sont en interlignes de portée. */
class System internal constructor(internal val bars: List<List<Placed>>, internal val barEnds: List<Float>, val first: Boolean, internal val top: Float, val height: Float, internal val staffTop: Float, internal val tabTop: Float) {
    internal class Placed(val y: Symbol, val x: Float)
    val firstBar get() = bars.first().first().y.bar
    val lastBar get() = bars.last().first().y.bar
    fun contains(hit: Int) = bars.any { b -> b.any { it.y.hit == hit } }

    /** Attaque la plus proche de l'abscisse [x], en interlignes. */
    fun hitAt(x: Float): Int? = bars.flatten().filter { it.y.hit >= 0 }.minByOrNull { abs(it.x + 0.6f - x) }?.takeIf { abs(it.x + 0.6f - x) < 4 }?.y?.hit
}

/** Met en page et dessine, à l'identique à l'écran et dans le PDF. */
class SheetPainter(fonts: SheetFonts, private val score: Score, private val view: SheetView) {
    private val spell = Spelling(score.key)
    private val music = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fonts.music; textSize = 4f }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fonts.text; textAlign = Paint.Align.CENTER }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Position sur la portée, 0 = ligne du bas (mi écrit, une octave au-dessus du son), 1 par interligne ou ligne. */
    private fun place(p: Pitch) = p.step - spellE
    private val spellE = 4 * 7 + 2

    fun layout(width: Float): List<System> {
        val bars = score.symbols().groupBy { it.bar }.values.toList()
        if (bars.isEmpty()) return emptyList()
        val natural = bars.map { b -> LEAD + b.sumOf { space(it).toDouble() }.toFloat() }
        val out = ArrayList<System>()
        var i = 0
        while (i < bars.size) {
            val head = head(i == 0)
            var n = 1; var w = natural[i]
            while (i + n < bars.size && head + w + natural[i + n] <= width) { w += natural[i + n]; n++ }
            val last = i + n == bars.size
            val stretch = ((width - head) / w).let { if (last) min(it, 1.35f) else it }
            var x = head
            val placed = ArrayList<List<System.Placed>>(); val ends = ArrayList<Float>()
            for (b in i until i + n) {
                var at = x + LEAD * stretch
                placed += bars[b].map { s -> System.Placed(s, at + (if (needsRoom(s)) 1.1f else 0f)).also { at += space(s) * stretch } }
                x += natural[b] * stretch; ends += x
            }
            // Hauteur selon les notes réelles : les cases aiguës montent loin au-dessus de la portée.
            val pos = placed.flatten().filter { it.y.hit >= 0 }.flatMap { score.notes(score.hits[it.y.hit]).map { m -> place(spell.of(m)) } }
            val names = placed.flatten().any { it.y.hit >= 0 && score.hits[it.y.hit].chord != null }
            val over = if (view.staff) max(3.2f, ((pos.maxOrNull() ?: 0) - 8) / 2f + 1f) else 0f
            val under = if (view.staff) max(3.4f, -(pos.minOrNull() ?: 0) / 2f + 1f) else 0f
            val top = if (names) 2.6f else 1f
            val tabTop = top + if (view.staff) over + 4 + under + 1f else 1f
            val h = if (view.tab) tabTop + 5 * GAP + (if (view.staff) 1.5f else 4.2f) else top + over + 4 + under
            out += System(placed, ends, i == 0, top, h, top + over, tabTop)
            i += n
        }
        return out
    }

    private fun head(first: Boolean) = if (view.staff) 3.6f + abs(spell.fifths) * 1.0f + (if (first) 2.4f else 0f) else if (first) 4.6f else 2.4f
    private fun needsRoom(s: Symbol) = view.staff && s.hit >= 0 && score.notes(score.hits[s.hit]).any { val p = spell.of(it); p.alter != spell.signature(p.letter) }
    private fun space(s: Symbol) = when { s.len >= 16 -> 8f; s.len >= 12 -> 7f; s.len >= 8 -> 5.8f; s.len >= 6 -> 5f; s.len >= 4 -> 4.2f; s.len == 3 -> 3.7f; s.len == 2 -> 3.1f; else -> 2.5f } + if (needsRoom(s)) 1.1f else 0f

    private fun Canvas.glyph(code: Int, x: Float, y: Float, color: Int) { music.color = color; drawText(String(Character.toChars(code)), x, y, music) }
    private fun Canvas.line(x1: Float, y1: Float, x2: Float, y2: Float, w: Float, color: Int) { stroke.color = color; stroke.strokeWidth = w; drawLine(x1, y1, x2, y2, stroke) }
    private fun Canvas.label(s: String, x: Float, y: Float, size: Float, color: Int) { text.color = color; text.textSize = size; drawText(s, x, y, text) }

    /** Le canevas doit déjà être mis à l'échelle : une unité = un interligne. */
    fun draw(c: Canvas, s: System, colors: SheetColors, current: Int = -1, selected: Int = -1) {
        val right = s.barEnds.last()
        for (p in s.bars.flatten()) if (p.y.hit >= 0 && (p.y.hit == current || p.y.hit == selected)) {
            fill.color = (colors.accent and 0xFFFFFF) or (if (p.y.hit == selected) 0x66000000 else 0x40000000)
            c.drawRoundRect(p.x - 0.7f, s.top - 0.4f, p.x + 1.9f, s.height - 0.4f, 0.5f, 0.5f, fill)
        }
        val t = s.staffTop
        if (view.staff) {
            for (i in 0..4) c.line(0f, t + i, right, t + i, 0.12f, colors.line)
            c.glyph(0xE052, 0.4f, t + 3, colors.ink)
            var x = 3.3f
            for (k in 0 until abs(spell.fifths)) {
                val at = if (spell.fifths > 0) SHARPS[k] else FLATS[k]
                c.glyph(if (spell.fifths > 0) 0xE262 else 0xE260, x, t + 4 - at / 2f, colors.ink); x += 1f
            }
            if (s.first) { c.glyph(0xE080 + score.beats, x + 0.4f, t + 1, colors.ink); c.glyph(0xE084, x + 0.4f, t + 3, colors.ink) }
        }
        val b = s.tabTop
        if (view.tab) {
            for (i in 0..5) c.line(0f, b + i * GAP, right, b + i * GAP, 0.1f, colors.line)
            "TAB".forEachIndexed { i, ch -> c.label("$ch", 1.1f, b + (i + 0.85f) * GAP * 1.5f, 2f, colors.dim) }
            if (!view.staff && s.first) { c.label("${score.beats}", 3.1f, b + 2.1f * GAP, 3.4f, colors.ink); c.label("4", 3.1f, b + 4.5f * GAP, 3.4f, colors.ink) }
        }
        val y0 = if (view.staff) t else b; val y1 = if (view.tab) b + 5 * GAP else t + 4
        c.line(0.06f, y0, 0.06f, y1, 0.14f, colors.line)
        s.barEnds.forEach { c.line(it, y0, it, y1, 0.16f, colors.line) }
        c.label("${s.firstBar + 1}", 0.5f, s.top - 0.3f, 1.3f, colors.dim)

        for (bar in s.bars) {
            for (p in bar) if (p.y.hit >= 0 && !p.y.tiedBefore) score.hits[p.y.hit].chord?.let { c.label(it, p.x + 0.6f, s.top - 0.6f, 2.2f, colors.ink) }
            if (view.staff) staffBar(c, s, bar, right, colors)
            if (view.tab) tabBar(c, s, bar, colors)
        }
    }

    private fun rest(c: Canvas, y: Symbol, x: Float, t: Float, color: Int, whole: Boolean) {
        val code = when { whole || y.len == 16 -> 0xE4E3; y.len >= 8 -> 0xE4E4; y.len >= 4 -> 0xE4E5; y.len >= 2 -> 0xE4E6; else -> 0xE4E7 }
        c.glyph(code, x, t + if (code == 0xE4E3) 1 else 2, color)
        if (y.len in DOTTED && !whole) c.glyph(0xE1E7, x + 1.4f, t + 1.5f, color)
    }

    /** Croches et doubles d'un même temps, reliées par une barre. */
    private fun beams(bar: List<System.Placed>): List<List<System.Placed>> {
        val out = ArrayList<MutableList<System.Placed>>()
        for (p in bar) {
            if (p.y.hit < 0) { out += mutableListOf<System.Placed>(); continue }
            val l = out.lastOrNull()?.lastOrNull()
            if (l != null && p.y.len < 4 && l.y.len < 4 && l.y.pos / 4 == p.y.pos / 4) out.last() += p else out += mutableListOf(p)
        }
        return out.filter { it.isNotEmpty() }
    }

    private fun flags(len: Int) = when { len >= 4 -> 0; len >= 2 -> 1; else -> 2 }

    private fun staffBar(c: Canvas, s: System, bar: List<System.Placed>, right: Float, colors: SheetColors) {
        val t = s.staffTop; val ink = colors.ink
        fun y(pos: Int) = t + 4 - pos / 2f
        for (p in bar) if (p.y.hit < 0) rest(c, p.y, p.x, t, ink, p.y.len == 4 * score.beats)
        val altered = HashMap<Int, Int>()
        for (group in beams(bar)) {
            val spots = group.map { p -> score.notes(score.hits[p.y.hit]).map(spell::of).sortedBy { it.step }.distinct() }
            val all = spots.flatten().map(::place)
            val up = all.max() - 4 < 4 - all.min() || all.max() - 4 == 4 - all.min() && all.average() < 4
            val beamed = group.size > 1
            val tip = if (up) min(y(all.max()) - 3f, t + 2f) else max(y(all.min()) + 3f, t + 2f)
            group.forEachIndexed { k, p ->
                val pos = spots[k].map(::place)
                val head = when { p.y.len >= 16 -> 0xE0A2; p.y.len >= 8 -> 0xE0A3; else -> 0xE0A4 }
                val wide = if (head == 0xE0A2) 1.69f else 1.18f
                var lastShift = false
                val order = if (up) pos.indices else pos.indices.reversed()
                var before: Int? = null
                for (i in order) {
                    // Deux notes voisines ne tiennent pas du même côté de la hampe.
                    val shift = before != null && abs(pos[i] - before) <= 1 && !lastShift
                    before = pos[i]; lastShift = shift
                    val hx = p.x + if (shift) (if (up) wide else -wide) else 0f
                    c.glyph(head, hx, y(pos[i]), ink)
                    for (l in 10..pos[i] step 2) c.line(hx - 0.4f, y(l), hx + wide + 0.4f, y(l), 0.14f, ink)
                    var l = -2; while (l >= pos[i]) { c.line(hx - 0.4f, y(l), hx + wide + 0.4f, y(l), 0.14f, ink); l -= 2 }
                    if (p.y.len in DOTTED) c.glyph(0xE1E7, p.x + wide + 0.5f, y(pos[i] or 1), ink)
                    val n = spots[k][i]
                    if (!p.y.tiedBefore && (altered[n.step] ?: spell.signature(n.letter)) != n.alter) {
                        altered[n.step] = n.alter
                        c.glyph(when (n.alter) { 1 -> 0xE262; -1 -> 0xE260; else -> 0xE261 }, p.x - 1.15f - if (i % 2 == 1 && pos.size > 2) 0.9f else 0f, y(pos[i]), ink)
                    }
                    if (p.y.tiedAfter) tie(c, p.x + wide, bar.getOrNull(bar.indexOf(p) + 1)?.x ?: nextX(s, p) ?: right, y(pos[i]), !up, ink)
                    if (p.y.tiedBefore && s.bars.first().first() === p) tie(c, p.x - 1.8f, p.x, y(pos[i]), !up, ink)
                }
                if (p.y.len < 16) {
                    val sx = stemX(p.x, up)
                    val end = if (beamed) tip else if (up) min(y(pos.max()) - 3.4f, t + 2f) else max(y(pos.min()) + 3.4f, t + 2f)
                    c.line(sx, y(if (up) pos.min() else pos.max()), sx, end, 0.12f, ink)
                    if (!beamed) when (flags(p.y.len)) { 1 -> c.glyph(if (up) 0xE240 else 0xE241, sx - 0.06f, end, ink); 2 -> c.glyph(if (up) 0xE242 else 0xE243, sx - 0.06f, end, ink) }
                }
            }
            if (beamed) bars(c, group, { stemX(it, up) }, tip, if (up) 0.75f else -0.75f, ink)
        }
    }

    private fun stemX(x: Float, up: Boolean) = if (up) x + 1.12f else x + 0.06f
    private fun nextX(s: System, p: System.Placed): Float? { val all = s.bars.flatten(); return all.getOrNull(all.indexOf(p) + 1)?.x }

    private fun bars(c: Canvas, group: List<System.Placed>, sx: (Float) -> Float, y: Float, step: Float, color: Int) {
        val w = 0.5f; val half = if (step > 0) w / 2 else -w / 2
        c.line(sx(group.first().x) - 0.06f, y + half, sx(group.last().x) + 0.06f, y + half, w, color)
        group.forEachIndexed { k, p ->
            if (flags(p.y.len) < 2) return@forEachIndexed
            val next = group.getOrNull(k + 1); val a = sx(p.x)
            if (next != null && flags(next.y.len) == 2) c.line(a - 0.06f, y + step + half, sx(next.x) + 0.06f, y + step + half, w, color)
            else if (k == 0 || flags(group[k - 1].y.len) < 2) c.line(if (k > 0) a - 1.1f else a, y + step + half, if (k > 0) a else a + 1.1f, y + step + half, w, color)
        }
    }

    private fun tie(c: Canvas, x1: Float, x2: Float, y: Float, over: Boolean, color: Int) {
        val d = if (over) -1f else 1f
        stroke.color = color; stroke.strokeWidth = 0.16f
        c.drawPath(Path().apply { moveTo(x1 + 0.2f, y + 0.6f * d); quadTo((x1 + x2) / 2, y + 1.7f * d, max(x2 - 0.2f, x1 + 0.6f), y + 0.6f * d) }, stroke)
    }

    private fun tabBar(c: Canvas, s: System, bar: List<System.Placed>, colors: SheetColors) {
        val b = s.tabTop
        for (p in bar) {
            if (p.y.hit < 0 || p.y.tiedBefore) continue
            val f = score.hits[p.y.hit].frets
            // Son trop grave pour cet accordage : on le signale plutôt que de l'oublier.
            val shown = if (f.all { it == MUTE }) listOf(0 to "?") else f.mapIndexedNotNull { i, v -> if (v == MUTE) null else i to "$v" }
            for ((string, n) in shown) {
                val y = b + (5 - string) * GAP
                text.textSize = 1.95f
                val w = text.measureText(n) / 2 + 0.15f
                fill.color = colors.paper
                c.drawRect(p.x + 0.6f - w, y - 0.5f, p.x + 0.6f + w, y + 0.5f, fill)
                c.label(n, p.x + 0.6f, y + 0.7f, 1.95f, if (n == "?") colors.accent else colors.ink)
            }
        }
        if (view.staff) return
        // Sans portée, le rythme s'écrit sous la tablature.
        val top = b + 5 * GAP + 0.9f; val end = top + 2.1f
        for (p in bar) if (p.y.hit < 0 && p.y.len < 4 * score.beats) rest(c, p.y, p.x, b + 5 * GAP - 0.2f, colors.dim, false)
        for (g in beams(bar)) {
            for (p in g) {
                if (p.y.len < 16) c.line(p.x + 0.6f, if (p.y.len >= 8) top + 1f else top, p.x + 0.6f, end, 0.12f, colors.dim)
                if (p.y.len in DOTTED) c.glyph(0xE1E7, p.x + 1f, end - 0.3f, colors.dim)
                if (g.size == 1) for (k in 0 until flags(p.y.len)) c.line(p.x + 0.6f, end - 0.2f - k * 0.7f, p.x + 1.5f, end - 0.2f - k * 0.7f, 0.4f, colors.dim)
            }
            if (g.size > 1) bars(c, g, { it + 0.6f }, end, -0.75f, colors.dim)
        }
    }

    companion object {
        private const val LEAD = 1.4f
        private const val GAP = 1.45f
        private val SHARPS = intArrayOf(8, 5, 9, 6, 3, 7, 4)
        private val FLATS = intArrayOf(4, 7, 3, 6, 2, 5, 1)

        /** Partition A4, noire sur blanc. */
        fun pdf(fonts: SheetFonts, score: Score, view: SheetView, title: String, out: OutputStream) {
            val doc = PdfDocument()
            try {
                val painter = SheetPainter(fonts, score, view)
                val unit = 5f; val margin = 42f; val width = 595; val height = 842
                val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fonts.text }
                var number = 0; var page: PdfDocument.Page? = null; var y = 0f
                fun next(): PdfDocument.Page {
                    page?.let(doc::finishPage)
                    return doc.startPage(PdfDocument.PageInfo.Builder(width, height, ++number).create()).also {
                        page = it; y = margin
                        if (number == 1) {
                            text.textSize = 22f; it.canvas.drawText(title, margin, y + 16, text)
                            text.textSize = 11f; it.canvas.drawText("Tempo ${score.tempo}, accordage : ${score.tuning.label}", margin, y + 34, text)
                            y += 48
                        }
                        text.textSize = 9f; it.canvas.drawText("$number", width / 2f, height - 22f, text)
                    }
                }
                next()
                for (s in painter.layout((width - 2 * margin) / unit)) {
                    val h = s.height * unit
                    if (y + h > height - margin) next()
                    val c = page!!.canvas
                    c.save(); c.translate(margin, y); c.scale(unit, unit); painter.draw(c, s, SheetColors.PRINT); c.restore()
                    y += h + 10
                }
                page?.let(doc::finishPage); page = null
                doc.writeTo(out)
            } finally { doc.close() }
        }
    }
}
