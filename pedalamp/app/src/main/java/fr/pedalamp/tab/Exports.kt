package fr.pedalamp.tab

import fr.pedalamp.audio.ChordType
import fr.pedalamp.audio.Played

private val LETTERS = "CDEFGAB"

/** Tablature en texte, comme on en trouve en ligne. Une colonne par double croche. */
fun Score.asText(title: String): String = buildString {
    appendLine(title)
    appendLine("Tempo $tempo, $beats/4, accordage : ${tuning.label}")
    val rhythm = rhythm()
    val bar = 4 * beats
    val bars = (rhythm.lastOrNull()?.first ?: return@buildString) / bar + 1
    val names = tuning.open.map { val p = Spelling(null).of(it); "" + LETTERS[p.letter] + if (p.alter > 0) "#" else " " }
    val at = rhythm.withIndex().associate { it.value.first to hits[it.index] }
    val drawn = (0 until bars).map { b ->
        val top = StringBuilder(" "); val lines = List(6) { StringBuilder("-") }
        for (p in 0 until bar) {
            val h = at[b * bar + p]
            val w = (h?.frets?.maxOf { if (it == MUTE) 1 else it.toString().length } ?: 1) + 1
            lines.forEachIndexed { s, l -> l.append((h?.frets?.get(s)?.takeIf { it != MUTE }?.toString() ?: "").padEnd(w, '-')) }
            val gap = lines[0].length - w - top.length
            if (gap > 0) top.append(" ".repeat(gap))
            h?.chord?.let { if (gap >= 0) top.append(it.replace("♯", "#")) }
        }
        top.toString() to lines.map { it.toString() }
    }
    var i = 0
    while (i < bars) {
        var n = 1; var width = drawn[i].second[0].length + 4
        while (i + n < bars && width + drawn[i + n].second[0].length + 1 <= 80) { width += drawn[i + n].second[0].length + 1; n++ }
        val row = drawn.subList(i, i + n)
        appendLine()
        appendLine(("   " + row.joinToString(" ") { it.first.padEnd(it.second[0].length) }).trimEnd())
        for (s in 5 downTo 0) appendLine(names[s] + "|" + row.joinToString("|") { it.second[s] } + "|")
        i += n
    }
}

/** Partition MusicXML, que MuseScore, Guitar Pro et d'autres savent ouvrir. */
fun Score.asMusicXml(title: String): String = buildString {
    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    val spell = Spelling(key)
    append("""<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE score-partwise PUBLIC "-//Recordare//DTD MusicXML 3.1 Partwise//EN" "http://www.musicxml.org/dtds/partwise.dtd">
<score-partwise version="3.1"><work><work-title>${esc(title)}</work-title></work>
<part-list><score-part id="P1"><part-name>Guitare</part-name></score-part></part-list><part id="P1">
""")
    val all = symbols()
    val types = mapOf(1 to "16th", 2 to "eighth", 3 to "eighth", 4 to "quarter", 6 to "quarter", 8 to "half", 12 to "half", 16 to "whole")
    all.groupBy { it.bar }.forEach { (b, line) ->
        append("<measure number=\"${b + 1}\">")
        if (b == 0) {
            append("<attributes><divisions>4</divisions><key><fifths>${spell.fifths}</fifths>${if (key != null) "<mode>${if (key.minor) "minor" else "major"}</mode>" else ""}</key>")
            append("<time><beats>$beats</beats><beat-type>4</beat-type></time><clef><sign>G</sign><line>2</line><clef-octave-change>-1</clef-octave-change></clef>")
            append("<staff-details>")
            tuning.open.forEachIndexed { i, m -> val p = spell.of(m); append("<staff-tuning line=\"${i + 1}\"><tuning-step>${LETTERS[p.letter]}</tuning-step>${if (p.alter != 0) "<tuning-alter>${p.alter}</tuning-alter>" else ""}<tuning-octave>${p.octave}</tuning-octave></staff-tuning>") }
            append("</staff-details></attributes><direction placement=\"above\"><direction-type><metronome><beat-unit>quarter</beat-unit><per-minute>$tempo</per-minute></metronome></direction-type><sound tempo=\"$tempo\"/></direction>")
        }
        for (y in line) {
            if (y.hit < 0) {
                append("<note><rest${if (y.len == 4 * beats) " measure=\"yes\"" else ""}/><duration>${y.len}</duration>")
                append(if (y.len == 4 * beats) "</note>" else "<type>${types[y.len]}</type>${if (y.len in DOTTED) "<dot/>" else ""}</note>")
                continue
            }
            val h = hits[y.hit]
            if (!y.tiedBefore) h.chord?.let(Played.Chord::parse)?.let { c ->
                val p = spell.of(60 + c.root)
                append("<harmony><root><root-step>${LETTERS[p.letter]}</root-step>${if (p.alter != 0) "<root-alter>${p.alter}</root-alter>" else ""}</root><kind text=\"${c.type.suffix}\">${kind(c.type)}</kind></harmony>")
            }
            val used = h.frets.indices.filter { h.frets[it] != MUTE }
            notes(h).forEachIndexed { i, m ->
                val p = spell.of(m)
                append("<note>${if (i > 0) "<chord/>" else ""}<pitch><step>${LETTERS[p.letter]}</step>${if (p.alter != 0) "<alter>${p.alter}</alter>" else ""}<octave>${p.octave}</octave></pitch><duration>${y.len}</duration>")
                if (y.tiedBefore) append("<tie type=\"stop\"/>")
                if (y.tiedAfter) append("<tie type=\"start\"/>")
                append("<type>${types[y.len]}</type>${if (y.len in DOTTED) "<dot/>" else ""}<notations>")
                if (y.tiedBefore) append("<tied type=\"stop\"/>")
                if (y.tiedAfter) append("<tied type=\"start\"/>")
                used.getOrNull(i)?.let { s -> append("<technical><string>${6 - s}</string><fret>${h.frets[s]}</fret></technical>") }
                append("</notations></note>")
            }
        }
        append("</measure>\n")
    }
    if (all.isEmpty()) append("<measure number=\"1\"><note><rest measure=\"yes\"/><duration>${4 * beats}</duration></note></measure>")
    append("</part></score-partwise>\n")
}

internal val DOTTED = setOf(3, 6, 12)

private fun kind(t: ChordType) = when (t) {
    ChordType.MAJOR -> "major"; ChordType.MINOR -> "minor"; ChordType.POWER -> "power"
    ChordType.SEVENTH -> "dominant"; ChordType.MINOR7 -> "minor-seventh"; ChordType.MAJOR7 -> "major-seventh"
    ChordType.SUS4 -> "suspended-fourth"; ChordType.SUS2 -> "suspended-second"; ChordType.DIM -> "diminished"
}
