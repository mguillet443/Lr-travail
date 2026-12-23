package fr.pedalamp.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.pedalamp.bluetooth.PresetCodec
import fr.pedalamp.catalog.ModelNames
import fr.pedalamp.data.AmpController
import fr.pedalamp.pedal.PER_BANK
import fr.pedalamp.pedal.letter
import fr.pedalamp.pedal.slotLabel

/** Ce qui se passe quand on touche un interrupteur : jouer, ou choisir ce qu'il commande. */
private sealed interface Assigning {
    data class Channel(val bank: Int, val position: Int) : Assigning
    data class Fx(val index: Int) : Assigning
    data object NativeList : Assigning
}

/**
 * Le pédalier, dans la disposition d'un FBV Shortboard MkII : effets en haut, canaux A B C D en bas,
 * banques à gauche, accordeur à droite, pédale de volume sur le côté.
 */
@Composable
fun PedalboardScreen(vm: PedalViewModel, amp: AmpController, fullscreen: Boolean, onFullscreen: () -> Unit) {
    val ready by amp.ready.collectAsStateWithLifecycle()
    val status by amp.status.collectAsStateWithLifecycle()
    val live by amp.live.collectAsStateWithLifecycle()
    val rev by amp.revision.collectAsStateWithLifecycle()
    val dirty by amp.dirty.collectAsStateWithLifecycle()
    val presets by amp.presets.collectAsStateWithLifecycle()
    val loading by amp.loadingSlot.collectAsStateWithLifecycle()
    val activeTone by amp.activeTone.collectAsStateWithLifecycle()
    val note by amp.tunerNote.collectAsStateWithLifecycle()
    val pedal by vm.pedal.collectAsStateWithLifecycle()
    val list by vm.setlist.collectAsStateWithLifecycle()
    val lists by vm.setlists.collectAsStateWithLifecycle()
    val fx by vm.fxBlocks.collectAsStateWithLifecycle()
    val tuner by vm.pedalTuner.collectAsStateWithLifecycle()

    val names = remember(presets) { presets.toMap() }
    val blocks = remember(live, rev) { live?.blocks().orEmpty() }
    var editing by remember { mutableStateOf(false) }
    var assigning by remember { mutableStateOf<Assigning?>(null) }

    val shownSlot = loading ?: pedal.active?.let { list.slot(it.bank, it.position) }
    val title = shownSlot?.let { names[it] } ?: activeTone ?: if (ready) "Son en cours" else "Ampli non connecté"
    val place = when {
        pedal.armed -> "${pedal.bank + 1}"
        pedal.active != null -> "${pedal.active!!.bank + 1}${letter(pedal.active!!.position)}"
        else -> "–"
    }

    val display: @Composable (Modifier) -> Unit = { m ->
        Display(
            m, place, title,
            sub = when {
                editing -> "Touchez un interrupteur pour choisir ce qu'il commande"
                pedal.armed -> "Banque ${pedal.bank + 1} : choisissez A, B, C ou D"
                !ready -> if (status == "Non connecté") "Touchez la roue dentée pour le connecter ou essayer la démo" else status
                loading != null -> "Chargement…"
                dirty -> "Modifié, non enregistré"
                else -> list.name + if (amp.isDemo) " (démo)" else ""
            },
            blink = pedal.armed, ready = ready
        ) {
            var menu by remember { mutableStateOf(false) }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Default.QueueMusic, "Choisir la liste de banques") }
                DropdownMenu(menu, { menu = false }) {
                    lists.forEach { l ->
                        DropdownMenuItem({ Text(l.name) }, { menu = false; vm.selectSetlist(l.id) },
                            leadingIcon = { Led(l.id == list.id, Ink.Red) })
                    }
                }
            }
            RecordButton(vm)
            IconToggleButton(editing, { editing = it }, Modifier.testTag("edit_mode")) {
                Icon(Icons.Default.Edit, if (editing) "Terminer l'affectation" else "Affecter les interrupteurs", tint = if (editing) Ink.Red else LocalContentColor.current)
            }
            IconButton(onFullscreen) {
                Icon(if (fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen, if (fullscreen) "Quitter le plein écran" else "Plein écran")
            }
            IconButton({ vm.openSettings(true) }) { Icon(Icons.Default.Settings, "Réglages et connexion") }
        }
    }

    val channel: @Composable (Int, Modifier) -> Unit = { pos, m ->
        val slot = list.slot(pedal.bank, pos)
        val on = !pedal.armed && pedal.active?.let { it.bank == pedal.bank && it.position == pos } == true
        ChannelSwitch(
            letter(pos).toString(), slot?.let { names[it] ?: "Preset ${slotLabel(it)}" } ?: if (editing) "Choisir…" else "Vide",
            seed = slot ?: -1 - pos, on = on, loading = on && loading != null, enabled = editing || (ready && slot != null), waiting = pedal.armed && slot != null, modifier = m.testTag("channel_${letter(pos)}")
        ) {
            if (!editing) vm.press(pos)
            else assigning = if (list.isNative) Assigning.NativeList else Assigning.Channel(pedal.bank, pos)
        }
    }
    // Les pédales posées sur la planche, de gauche à droite ; le signal arrive de la guitare par la droite.
    val effect: @Composable (Int, Boolean, Boolean, Modifier) -> Unit = { i, first, last, m ->
        val b = fx[i]
        val on = Chain.isOn(blocks, b)
        val holder = blocks.firstOrNull { it.symbol == b } ?: if (b == "Cab") blocks.firstOrNull { it.symbol.endsWith("Cab") } else null
        val knobs = holder?.params.orEmpty().filter { it.isFloat && it.record.asFloat in 0f..1f }.take(3).map { it.record.asFloat }
        FxSwitch(b, if (on == null && live != null) "Absent" else holder?.flow?.let { ModelNames.name(it) }.orEmpty(), knobs, on == true,
            enabled = editing || (ready && on != null), first = first, last = last, seed = i, modifier = m, tag = "fx_$i") {
            if (editing) assigning = Assigning.Fx(i) else vm.toggleFx(i)
        }
    }
    val bank: @Composable (Int, Modifier) -> Unit = { d, m ->
        PlainSwitch(if (d > 0) "Banque +" else "Banque −", m.testTag(if (d > 0) "bank_up" else "bank_down")) { vm.bank(d) }
    }
    val tune: @Composable (Boolean, Boolean, Modifier) -> Unit = { first, last, m ->
        PedalBody(TUNER, "Accordeur", "", emptyList(), tuner, true, first, last, 5, m, "tuner_switch", null) { vm.toggleTuner() }
    }

    BoxWithConstraints(Modifier.fillMaxSize().padding(8.dp)) {
        val gap = Arrangement.spacedBy(8.dp)
        if (maxWidth > maxHeight) {
            Row(horizontalArrangement = gap) {
                Column(Modifier.weight(1f), gap) {
                    display(Modifier.fillMaxWidth())
                    if (tuner) Row(Modifier.weight(1f), gap) {
                        TunerPanel(note, Modifier.weight(1f))
                        tune(true, true, Modifier.width(150.dp).height(180.dp).align(Alignment.CenterVertically))
                    } else {
                        Row(Modifier.weight(1f).rails()) {
                            for (i in 0..4) effect(i, i == 0, false, Modifier.weight(1f).fillMaxHeight())
                            tune(false, true, Modifier.weight(1f).fillMaxHeight())
                        }
                        Row(Modifier.weight(1.12f).nine(BlackBox, 11.dp)) {
                            Column(Modifier.weight(.8f).fillMaxHeight()) {
                                bank(1, Modifier.weight(1f).fillMaxWidth()); bank(-1, Modifier.weight(1f).fillMaxWidth())
                            }
                            for (p in 0 until PER_BANK) channel(p, Modifier.weight(1f).fillMaxHeight())
                        }
                    }
                }
                ExpressionPedal(live, rev, ready, Modifier.width(88.dp).fillMaxHeight()) { b, p, v -> amp.setFloat(b, p, v) }
            }
        } else {
            Column(verticalArrangement = gap) {
                display(Modifier.fillMaxWidth())
                if (tuner) {
                    TunerPanel(note, Modifier.weight(1f))
                    tune(true, true, Modifier.fillMaxWidth().height(170.dp).rails())
                } else {
                    Row(Modifier.weight(1f).rails()) { for (i in 0..2) effect(i, i == 0, i == 2, Modifier.weight(1f).fillMaxHeight()) }
                    Row(Modifier.weight(1f).rails()) {
                        for (i in 3..4) effect(i, i == 3, false, Modifier.weight(1f).fillMaxHeight())
                        tune(false, true, Modifier.weight(1f).fillMaxHeight())
                    }
                    Column(Modifier.weight(2.45f).nine(BlackBox, 12.dp)) {
                        for (row in 0..1) Row(Modifier.weight(1f)) { for (p in 0..1) channel(row * 2 + p, Modifier.weight(1f).fillMaxHeight()) }
                        Row(Modifier.height(78.dp)) {
                            bank(-1, Modifier.weight(1f).fillMaxHeight())
                            bank(1, Modifier.weight(1f).fillMaxHeight())
                        }
                    }
                }
            }
        }
    }

    when (val a = assigning) {
        null -> {}
        is Assigning.Channel -> ChooserDialog(
            "Banque ${a.bank + 1}, canal ${letter(a.position)}",
            listOf(Choice("Vide", "Ne charge rien") { vm.assign(list.id, a.bank, a.position, null); assigning = null }) +
                presetChoices(presets, list.slot(a.bank, a.position)) { vm.assign(list.id, a.bank, a.position, it); assigning = null },
            { assigning = null }
        )
        is Assigning.Fx -> ChooserDialog(
            "Interrupteur d'effet ${a.index + 1}",
            (live?.let { Chain.switchable(it) } ?: listOf("Gate", "Wah", "FX1", "FX2", "FX3", "FX4", "Amp")).map { b ->
                Choice(Chain.name(b), null, fx[a.index] == b) { vm.assignFx(a.index, b); assigning = null }
            },
            { assigning = null }
        )
        Assigning.NativeList -> ConfirmDialog(
            "Créer une liste modifiable ?",
            "La liste « Ampli » suit l'ordre des presets de l'ampli. Pour ranger les presets autrement, faites-en une copie : l'ampli n'est pas modifié.",
            "Créer la copie", { assigning = null }
        ) { vm.createSetlist("Ma liste", list); assigning = null }
    }
}

fun presetChoices(presets: List<Pair<Int, String>>, selected: Int?, pick: (Int) -> Unit) =
    presets.map { (i, n) -> Choice(n, slotLabel(i), i == selected) { pick(i) } }

@Composable
private fun Display(m: Modifier, place: String, title: String, sub: String, blink: Boolean, ready: Boolean, actions: @Composable RowScope.() -> Unit) {
    val pulse = if (blink) rememberInfiniteTransition(label = "banque").animateFloat(1f, .25f, infiniteRepeatable(tween(350), RepeatMode.Reverse), label = "a").value else 1f
    val texts: @Composable (Modifier) -> Unit = { mm ->
        Row(mm, verticalAlignment = Alignment.CenterVertically) {
            SegmentDisplay(place, 3, 50.dp, Modifier.padding(vertical = 7.dp).testTag("place"), pulse)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, Modifier.testTag("tone_name"), fontFamily = Stencil, fontWeight = FontWeight.Black, fontSize = 34.sp, lineHeight = 35.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sub, color = if (ready) Ink.Dim else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    BoxWithConstraints(m.recess().padding(start = 16.dp, end = 8.dp, top = 5.dp, bottom = 5.dp)) {
        if (maxWidth > 520.dp) Row(verticalAlignment = Alignment.CenterVertically) { texts(Modifier.weight(1f)); actions() }
        else Column { texts(Modifier.fillMaxWidth().padding(end = 8.dp)); Row(Modifier.fillMaxWidth(), Arrangement.End) { actions() } }
    }
}

/** Réagit dès le contact, pas au relâchement : au pied, chaque dixième compte. */
@Composable
private fun Modifier.stomp(enabled: Boolean, label: String, selected: Boolean?, pressed: MutableState<Boolean>, action: () -> Unit): Modifier {
    val haptics = LocalHapticFeedback.current
    val act by rememberUpdatedState(action)
    return this
        .semantics(mergeDescendants = true) {
            contentDescription = label
            role = Role.Button
            if (selected != null) stateDescription = if (selected) "Actif" else "Inactif"
            if (enabled) onClick { act(); true } else disabled()
        }
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                awaitFirstDown().consume()
                pressed.value = true
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                act()
                waitForUpOrCancellation()
                pressed.value = false
            }
        }
}

/** Un canal du pédalier : gaffer écrit au marqueur, lettre au pochoir, voyant. Actif, la lettre s'allume et rougeoie sur la tôle. */
@Composable
private fun ChannelSwitch(letter: String, name: String, seed: Int, on: Boolean, loading: Boolean, enabled: Boolean, waiting: Boolean, modifier: Modifier, onPress: () -> Unit) {
    val pressed = remember { mutableStateOf(false) }
    val lit = if (loading) .55f else 1f
    BoxWithConstraints(
        modifier.graphicsLayer().drawBehind {
            if (on) {
                // Un cercle aplati aux dimensions de la case : la lueur s'éteint juste avant ses bords.
                scale(size.width / size.height, 1f) { drawCircle(Brush.radialGradient(0f to Ink.Red.copy(alpha = .95f * lit), .55f to Ink.Red.copy(alpha = .5f * lit), 1f to Color.Transparent, center = center, radius = size.height * .54f), size.height * .54f) }
            }
        }.stomp(enabled, "Canal $letter, $name", on, pressed, onPress).padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 10.dp)
    ) {
        val big = maxHeight > 125.dp && maxWidth > 140.dp
        val type = TextStyle(fontFamily = Stencil, fontWeight = FontWeight.Black, fontSize = if (big) 100.sp else 80.sp, lineHeight = if (big) 100.sp else 80.sp,
            shadow = if (on) Shadow(Ink.Red, blurRadius = 40f) else null)
        Text(letter, Modifier.align(Alignment.BottomStart).offset(y = if (big) 12.dp else 9.dp), style = type,
            color = if (on) Color(0xFFFFE3D6) else if (waiting) Ink.Red else if (enabled) Ink.Tape else Ink.Line)
        // Un mot long rapetisse plutôt que d'être coupé en deux.
        val base = if (big) 23f else 18f
        val room = (maxWidth.value - 19f) / (name.split(' ').maxOf { it.length }.coerceAtLeast(1) * .6f)
        Tape(name, seed, Modifier.align(Alignment.TopStart), base.coerceAtMost(room).coerceAtLeast(11f).sp, if (big) 1 else 2, dim = !enabled)
        Column(Modifier.align(Alignment.BottomEnd), horizontalAlignment = Alignment.CenterHorizontally) {
            Led(on || waiting, Ink.Red); Spacer(Modifier.height(5.dp))
            Footswitch(if (big) 72.dp else 58.dp, pressed.value)
        }
    }
}

private const val TUNER = "Accordeur"

/** Une pédale d'effet de la rangée ; ses potards montrent les vrais réglages du bloc. */
@Composable
private fun FxSwitch(block: String, model: String, knobs: List<Float>, on: Boolean, enabled: Boolean, first: Boolean, last: Boolean, seed: Int, modifier: Modifier, tag: String, onPress: () -> Unit) =
    PedalBody(block, model.ifEmpty { Chain.name(block) }, if (model.isEmpty()) "" else Chain.name(block), knobs, on, enabled, first, last, seed, modifier, tag, "${Chain.name(block)}, $model", onPress)

@Composable
private fun PedalBody(
    block: String, title: String, small: String, knobs: List<Float>, on: Boolean, enabled: Boolean, first: Boolean, last: Boolean, seed: Int,
    modifier: Modifier, tag: String, label: String?, onPress: () -> Unit
) {
    val pressed = remember { mutableStateOf(false) }
    val tuner = block == TUNER
    val look = if (tuner) look("Gate") else look(block)
    val dark = !on && !tuner
    val ink = if (dark) Color(0xFFE9E0CC) else look.ink
    // Toute la case réagit au pied, pas seulement le boîtier.
    // Chacune son calque : un voyant qui change ne fait pas redessiner toute la planche.
    BoxWithConstraints(modifier.graphicsLayer().stomp(enabled, label ?: title, on, pressed, onPress).testTag(tag), Alignment.Center) {
        val h = maxHeight - 10.dp
        val w = minOf(maxWidth - 33.dp, h * .8f)
        Box(Modifier.size(w, h).patched(if (first) null else maxWidth - w, h * .2f, seed, last).nine(look.box, 11.dp, dark).padding(horizontal = 6.dp, vertical = 8.dp)) {
            val foot = minOf(w * .62f, h * .38f)
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (knobs.isNotEmpty()) Canvas(Modifier.fillMaxWidth().height(minOf(27.dp, h * .22f))) {
                    val step = size.width / knobs.size; val r = minOf(step / 2, size.height / 2)
                    // Trois potards se resserrent, un ou deux prennent leurs aises.
                    knobs.forEachIndexed { i, v -> potard(look.knob, Offset(step * (i + .5f), center.y), r, v, ink, enabled = !dark, ticks = 4) }
                } else if (tuner) Canvas(Modifier.fillMaxWidth().height(minOf(27.dp, h * .22f))) {
                    for (i in 0..4) jewel(Offset(size.width * (i + .5f) / 5, center.y), 3.dp.toPx(), on && i == 2, if (i == 2) Ink.Green else Ink.Red)
                }
                // Le nom tient entre les potards et l'interrupteur, sur une ligne si possible.
                val room = h.value - 8 - minOf(27f, h.value * .22f) - 3 - foot.value - 10
                val one = (w.value - 12f) / (title.length.coerceAtLeast(1) * .47f)
                val word = (w.value - 12f) / (title.split(' ').maxOf { it.length }.coerceAtLeast(1) * .5f)
                val double = one < 15f && ' ' in title
                val type = (if (double) minOf(word, room / 2.06f) else minOf(one, room / 1.03f)).coerceIn(10f, 19f)
                val left = room - type * 1.03f * (if (double) 2 else 1)
                Text(title.uppercase(), Modifier.padding(top = 3.dp), color = ink, fontFamily = Stencil, fontWeight = FontWeight.Black, fontSize = type.sp, lineHeight = (type * 1.02f).sp,
                    textAlign = TextAlign.Center, maxLines = if (double) 2 else 1, overflow = TextOverflow.Ellipsis)
                if (small.isNotEmpty() && left > 12f) Text(small, color = ink, fontSize = 10.sp, lineHeight = 11.sp, maxLines = 1)
            }
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp)) { Footswitch(foot, pressed.value) }
            Led(on, if (block == "Amp") lampColor("Amp") else Ink.Red, Modifier.align(Alignment.BottomStart).padding(bottom = foot * .72f))
        }
    }
}

@Composable
private fun PlainSwitch(label: String, modifier: Modifier, onPress: () -> Unit) {
    val pressed = remember { mutableStateOf(false) }
    BoxWithConstraints(modifier.stomp(true, label, null, pressed, onPress).padding(horizontal = 12.dp, vertical = 6.dp), Alignment.Center) {
        val roomy = maxWidth > 130.dp
        val foot = minOf(58.dp, maxHeight - 4.dp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (roomy) label.uppercase() else label.uppercase().replace(' ', '\n'), color = Ink.Tape, fontFamily = Stencil, fontWeight = FontWeight.Black, fontSize = if (roomy) 20.sp else 15.sp,
                lineHeight = if (roomy) 21.sp else 16.sp, textAlign = TextAlign.Center, softWrap = false)
            Footswitch(foot, pressed.value)
        }
    }
}

/** Pédale d'expression : wah quand elle est allumée et réglable, volume sinon. */
@Composable
private fun ExpressionPedal(live: PresetCodec.Preset?, rev: Int, ready: Boolean, modifier: Modifier, set: (String, String, Float) -> Unit) {
    val (block, param) = remember(live, rev) {
        val b = live?.blocks().orEmpty()
        val wah = b.firstOrNull { it.symbol == "Wah" }?.params?.firstOrNull { it.isFloat && it.name.contains("Pos", true) && it.record.asFloat in 0f..1f }
        if (wah != null && Chain.isOn(b, "Wah") == true) "Wah" to wah
        else "VolumePedal" to b.firstOrNull { it.symbol == "VolumePedal" }?.params?.firstOrNull { it.isFloat && it.name == "VolumeState" }
    }
    var held by remember(block) { mutableStateOf<Float?>(null) }
    val v = held ?: param?.record?.asFloat?.coerceIn(0f, 1f) ?: 0f
    val enabled = ready && param != null
    val audible = remember(live, rev, block) { Chain.isOn(live?.blocks().orEmpty(), block) != false }
    val name = param?.name.orEmpty()
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (block == "Wah") "WAH" else "VOLUME", fontFamily = Stencil, fontWeight = FontWeight.Black, fontSize = 18.sp, lineHeight = 19.sp)
        // Bloc éteint dans ce preset : la pédale bouge mais ne s'entend pas, autant le dire.
        Text(if (enabled && !audible) "Éteinte" else if (enabled) "${(v * 100).toInt()} %" else "–", style = MaterialTheme.typography.labelSmall, color = Ink.Dim)
        Spacer(Modifier.height(4.dp))
        Canvas(
            Modifier.weight(1f).fillMaxWidth().graphicsLayer()
                .semantics {
                    contentDescription = if (block == "Wah") "Pédale wah" else "Pédale de volume"
                    progressBarRangeInfo = ProgressBarRangeInfo(v, 0f..1f)
                    if (enabled) setProgress { set(block, name, it.coerceIn(0f, 1f)); true } else disabled()
                }
                .pointerInput(enabled, block, name) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        var e = awaitFirstDown()
                        var last = 0L
                        while (true) {
                            e.consume()
                            val x = (1f - e.position.y / size.height).coerceIn(0f, 1f)
                            held = x
                            if (e.uptimeMillis - last > 80 || !e.pressed) { last = e.uptimeMillis; set(block, name, x) }
                            if (!e.pressed) break
                            e = awaitPointerEvent().changes.firstOrNull { it.id == e.id } ?: break
                        }
                        held = null
                    }
                }
        ) {
            // La pédale bascule sous le pied : la partie enfoncée passe dans l'ombre. Les voyants donnent la position.
            val lamp = 16.dp.toPx(); val w = size.width - lamp
            inset(0f, 3.dp.toPx(), lamp, 3.dp.toPx()) {
                nine(TreadleTop, 9.4.dp, !enabled)
                if (enabled) drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = .5f * v), .5f to Color.Transparent, 1f to Color.Black.copy(alpha = .5f * (1 - v))), Offset(w * .13f, w * .13f), Size(w * .74f, size.height - w * .26f))
            }
            val n = 11
            for (i in 0 until n) jewel(Offset(size.width - lamp * .4f, size.height * (1 - (i + .5f) / n)), 3.2.dp.toPx(), enabled && audible && v > i / n.toFloat(), Ink.Red)
        }
    }
}
