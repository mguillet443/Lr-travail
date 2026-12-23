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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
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
    val effect: @Composable (Int, Modifier) -> Unit = { i, m ->
        val b = fx[i]
        val on = Chain.isOn(blocks, b)
        val holder = blocks.firstOrNull { it.symbol == b } ?: if (b == "Cab") blocks.firstOrNull { it.symbol.endsWith("Cab") } else null
        FxSwitch(Chain.name(b), if (on == null && live != null) "Absent" else holder?.flow?.let { ModelNames.name(it) }.orEmpty(), on == true, blockColor(b),
            enabled = editing || (ready && on != null), modifier = m.testTag("fx_$i")) {
            if (editing) assigning = Assigning.Fx(i) else vm.toggleFx(i)
        }
    }
    val bank: @Composable (Int, Modifier) -> Unit = { d, m ->
        PlainSwitch(if (d > 0) "Banque +" else "Banque −", if (d > 0) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
            false, m.testTag(if (d > 0) "bank_up" else "bank_down")) { vm.bank(d) }
    }
    val tune: @Composable (Modifier) -> Unit = { m ->
        PlainSwitch("Accordeur", Icons.Default.GraphicEq, tuner, m.testTag("tuner_switch")) { vm.toggleTuner() }
    }

    BoxWithConstraints(Modifier.fillMaxSize().padding(8.dp)) {
        val gap = Arrangement.spacedBy(8.dp)
        if (maxWidth > maxHeight) {
            Row(horizontalArrangement = gap) {
                Column(Modifier.weight(1f), gap) {
                    display(Modifier.fillMaxWidth())
                    if (tuner) {
                        TunerPanel(note, Modifier.weight(1f))
                        tune(Modifier.fillMaxWidth().height(64.dp))
                    } else {
                        Row(Modifier.weight(1f), gap) {
                            bank(1, Modifier.weight(.8f).fillMaxHeight())
                            for (i in 0..4) effect(i, Modifier.weight(1f).fillMaxHeight())
                        }
                        Row(Modifier.weight(1.25f), gap) {
                            bank(-1, Modifier.weight(.8f).fillMaxHeight())
                            for (p in 0 until PER_BANK) channel(p, Modifier.weight(1.05f).fillMaxHeight())
                            tune(Modifier.weight(.8f).fillMaxHeight())
                        }
                    }
                }
                ExpressionPedal(live, rev, ready, Modifier.width(84.dp).fillMaxHeight()) { b, p, v -> amp.setFloat(b, p, v) }
            }
        } else {
            Column(verticalArrangement = gap) {
                display(Modifier.fillMaxWidth())
                if (tuner) {
                    TunerPanel(note, Modifier.weight(1f))
                    tune(Modifier.fillMaxWidth().height(88.dp))
                } else {
                    Row(Modifier.weight(.8f), gap) { for (i in 0..2) effect(i, Modifier.weight(1f).fillMaxHeight()) }
                    Row(Modifier.weight(.8f), gap) {
                        for (i in 3..4) effect(i, Modifier.weight(1f).fillMaxHeight())
                        tune(Modifier.weight(1f).fillMaxHeight())
                    }
                    Row(Modifier.weight(1.1f), gap) { for (p in 0..1) channel(p, Modifier.weight(1f).fillMaxHeight()) }
                    Row(Modifier.weight(1.1f), gap) { for (p in 2..3) channel(p, Modifier.weight(1f).fillMaxHeight()) }
                    Row(Modifier.height(76.dp), gap) {
                        bank(-1, Modifier.weight(1f).fillMaxHeight())
                        bank(1, Modifier.weight(1f).fillMaxHeight())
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
            SegmentDisplay(place, 3, 50.dp, Modifier.padding(vertical = 10.dp).testTag("place"), pulse)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, Modifier.testTag("tone_name"), fontFamily = Stencil, fontWeight = FontWeight.Black, fontSize = 34.sp, lineHeight = 35.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sub, color = if (ready) Ink.Dim else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    BoxWithConstraints(m.recess().padding(start = 12.dp, end = 4.dp)) {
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

/** Un canal : plaque noire, nom au marqueur sur du gaffer, lettre au pochoir. Allumé, toute la plaque passe au rouge. */
@Composable
private fun ChannelSwitch(letter: String, name: String, seed: Int, on: Boolean, loading: Boolean, enabled: Boolean, waiting: Boolean, modifier: Modifier, onPress: () -> Unit) {
    val pressed = remember { mutableStateOf(false) }
    BoxWithConstraints(
        modifier.enamel(if (on) Ink.Red.copy(alpha = 1f).let { if (loading) lerp(it, Color.Black, .3f) else it } else Color(0xFF24211E))
            .stomp(enabled, "Canal $letter, $name", on, pressed, onPress).padding(10.dp)
    ) {
        val big = maxHeight > 150.dp && maxWidth > 150.dp
        val switch = if (big) 74.dp else 54.dp
        Text(letter, Modifier.align(Alignment.BottomStart).offset(y = if (big) 12.dp else 8.dp), color = if (on) Ink.OnRed else if (waiting) Ink.Red else if (enabled) Ink.Text else Ink.Line,
            fontFamily = Stencil, fontWeight = FontWeight.Black, fontSize = if (big) 104.sp else 76.sp, lineHeight = if (big) 104.sp else 76.sp)
        // Un mot long rapetisse plutôt que d'être coupé en deux.
        val base = if (big) 23f else 17f
        val room = (maxWidth.value - 19f) / (name.split(' ').maxOf { it.length }.coerceAtLeast(1) * .6f)
        Tape(name, seed, Modifier.align(Alignment.TopStart).padding(top = 2.dp), base.coerceAtMost(room).coerceAtLeast(11f).sp, 2, dim = !enabled)
        Box(Modifier.align(Alignment.BottomEnd)) { Footswitch(switch, pressed.value) }
    }
}

/** Une pédale d'effet : boîtier peint à sa couleur, éclairé quand elle est en marche. */
@Composable
private fun FxSwitch(name: String, model: String, on: Boolean, color: Color, enabled: Boolean, modifier: Modifier, onPress: () -> Unit) {
    val pressed = remember { mutableStateOf(false) }
    val ink = if (on) Ink.OnRed else if (enabled) lerp(color, Color.White, .45f) else Ink.Dim
    val lamp = if (color == blockColor("Amp")) lampColor("Amp") else Ink.Red
    BoxWithConstraints(
        modifier.enamel(if (on) color else unlit(color), 7.dp).stomp(enabled, "$name, $model", on, pressed, onPress).padding(9.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name.uppercase(), Modifier.weight(1f), color = ink, fontFamily = Stencil, fontWeight = FontWeight.Black, fontSize = 22.sp, lineHeight = 23.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Led(on, lamp)
            }
            Text(model, color = ink, style = MaterialTheme.typography.labelMedium, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.align(Alignment.BottomCenter)) { Footswitch(if (this@BoxWithConstraints.maxHeight > 118.dp) 58.dp else 42.dp, pressed.value) }
    }
}

@Composable
private fun PlainSwitch(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, on: Boolean, modifier: Modifier, onPress: () -> Unit) {
    val pressed = remember { mutableStateOf(false) }
    BoxWithConstraints(modifier.enamel(Color(0xFF37332E)).stomp(true, label, null, pressed, onPress).padding(8.dp), Alignment.Center) {
        val words: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Trop étroit pour les deux : le mot suffit.
                val wide = this@BoxWithConstraints.maxWidth > 104.dp
                if (wide) Icon(icon, null, Modifier.size(24.dp), tint = if (on) Ink.Red else Ink.Text)
                Text(label.uppercase(), Modifier.padding(start = 2.dp), color = if (on) Ink.Red else Ink.Text, fontFamily = Stencil, fontWeight = FontWeight.Black, fontSize = if (wide) 18.sp else 15.sp, lineHeight = 19.sp, maxLines = 1, softWrap = false)
            }
        }
        if (maxHeight < 92.dp) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { words(); if (this@BoxWithConstraints.maxWidth > 150.dp) Footswitch(48.dp, pressed.value) }
        else { Box(Modifier.align(Alignment.TopCenter)) { words() }; Box(Modifier.align(Alignment.BottomCenter)) { Footswitch(54.dp, pressed.value) } }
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
    val color = if (block == "Wah") blockColor("Wah") else Ink.Text
    Column(modifier.enamel(Color(0xFF24211E)).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (block == "Wah") "WAH" else "VOLUME", fontFamily = Stencil, fontWeight = FontWeight.Black, fontSize = 18.sp, lineHeight = 19.sp)
        // Bloc éteint dans ce preset : la pédale bouge mais ne s'entend pas, autant le dire.
        Text(if (enabled && !audible) "Éteinte" else if (enabled) "${(v * 100).toInt()} %" else "–", style = MaterialTheme.typography.labelSmall, color = Ink.Dim)
        Spacer(Modifier.height(6.dp))
        Canvas(
            Modifier.weight(1f).fillMaxWidth()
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
            // Semelle de caoutchouc striée ; les voyants du côté montrent la position.
            val lamp = 14.dp.toPx(); val w = size.width - lamp
            val r = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx())
            drawRoundRect(Color(0xFF8C867B), size = androidx.compose.ui.geometry.Size(w, size.height), cornerRadius = r)
            val e = 2.dp.toPx()
            drawRoundRect(Color(0xFF141211), androidx.compose.ui.geometry.Offset(e, e), androidx.compose.ui.geometry.Size(w - 2 * e, size.height - 2 * e), r)
            var y = 14.dp.toPx()
            while (y < size.height - 10.dp.toPx()) {
                drawLine(Color(0xFF35312C), androidx.compose.ui.geometry.Offset(7.dp.toPx(), y), androidx.compose.ui.geometry.Offset(w - 7.dp.toPx(), y), 4.dp.toPx())
                drawLine(Color(0xFF050404), androidx.compose.ui.geometry.Offset(7.dp.toPx(), y + 3.dp.toPx()), androidx.compose.ui.geometry.Offset(w - 7.dp.toPx(), y + 3.dp.toPx()), 2.dp.toPx())
                y += 11.dp.toPx()
            }
            if (enabled) {
                val at = size.height * (1 - v)
                drawRect(color.copy(alpha = if (audible) 1f else .4f), androidx.compose.ui.geometry.Offset(e, at.coerceIn(e, size.height - 5.dp.toPx())), androidx.compose.ui.geometry.Size(w - 2 * e, 3.dp.toPx()))
            }
            val n = 11
            for (i in 0 until n) jewel(androidx.compose.ui.geometry.Offset(size.width - lamp * .4f, size.height * (1 - (i + .5f) / n)), 3.dp.toPx(), enabled && audible && v > i / n.toFloat(), Ink.Red)
        }
    }
}
