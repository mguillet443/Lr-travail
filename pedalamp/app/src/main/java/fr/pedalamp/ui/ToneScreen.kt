package fr.pedalamp.ui

import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import fr.pedalamp.R
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.pedalamp.bluetooth.ParamInfo
import fr.pedalamp.bluetooth.PresetCodec
import fr.pedalamp.bluetooth.ToneFile
import fr.pedalamp.bluetooth.parseToneText
import fr.pedalamp.catalog.Equivalences
import fr.pedalamp.catalog.ModelNames
import fr.pedalamp.data.AmpController
import fr.pedalamp.pedal.slotLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Le son en cours : la chaîne de signal en haut, les réglages du bloc choisi dessous. */
@Composable
fun ToneScreen(vm: PedalViewModel, amp: AmpController) {
    val ready by amp.ready.collectAsStateWithLifecycle()
    val status by amp.status.collectAsStateWithLifecycle()
    val preset by amp.live.collectAsStateWithLifecycle()
    val rev by amp.revision.collectAsStateWithLifecycle()
    val dirty by amp.dirty.collectAsStateWithLifecycle()
    val info by amp.paramInfo.collectAsStateWithLifecycle()
    val master by amp.masterVolume.collectAsStateWithLifecycle()
    val saveStatus by amp.saveStatus.collectAsStateWithLifecycle()
    val undo by amp.undoSlot.collectAsStateWithLifecycle()
    val presets by amp.presets.collectAsStateWithLifecycle()
    val slot by vm.currentSlot.collectAsStateWithLifecycle()
    val p = preset
    if (p == null) {
        Notice(if (ready) "Lecture du son en cours…" else "Ampli non connecté", status) {
            if (!ready) Button({ vm.openSettings(true) }) { Text("Connecter l'ampli") }
        }
        return
    }
    val blocks = remember(p, rev) { p.blocks() }
    val chain = remember(blocks) { Chain.ordered(blocks) }
    var selected by rememberSaveable { mutableStateOf("Amp") }
    var choosing by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf(false) }
    val readOnly by vm.readOnly.collectAsStateWithLifecycle()
    var reloading by remember { mutableStateOf(false) }
    val shown = blocks.firstOrNull { it.symbol == selected } ?: chain.firstOrNull() ?: return

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val text = amp.exportTone()?.toJson()
        if (uri != null && text != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) } }.isSuccess }
            Toast.makeText(context, if (ok) "Son exporté" else "Export impossible", Toast.LENGTH_SHORT).show()
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val text = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)!!.use { ToneFile.readLimited(it) } }.getOrNull() }
            when (val r = text?.let(::parseToneText)) {
                is ToneFile.Parsed.Ok -> amp.importTone(r.tone)
                is ToneFile.Parsed.Refused -> Toast.makeText(context, r.reason, Toast.LENGTH_LONG).show()
                null -> Toast.makeText(context, "Fichier illisible", Toast.LENGTH_LONG).show()
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.name.ifBlank { "Son en cours" }, style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when { !ready -> "Non connecté : réglages en lecture seule"; dirty -> "Modifié, non enregistré"; else -> slot?.let { "Preset ${slotLabel(it)}" } ?: "Son en cours" },
                    style = MaterialTheme.typography.bodySmall, color = if (dirty) blockColor("FX1") else Ink.Dim
                )
            }
            Button({ if (readOnly) locked = true else saving = true }, enabled = ready) { Text("Enregistrer") }
            var menu by remember { mutableStateOf(false) }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Autres actions") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Annuler les modifications") }, { menu = false; reloading = true }, enabled = ready && dirty)
                    DropdownMenuItem({ Text("Exporter ce son…") }, { menu = false; exporter.launch(p.name.filter { it.isLetterOrDigit() || it in " -_" }.trim().ifEmpty { "son" } + ".json") })
                    DropdownMenuItem({ Text("Importer un son…") }, { menu = false; importer.launch(arrayOf("*/*")) }, enabled = ready)
                }
            }
        }
        saveStatus?.let { s ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(s, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                if (undo != null) TextButton({ amp.undoSave() }) { Text("Annuler") }
                TextButton({ amp.clearSaveStatus() }) { Text("OK") }
            }
        }

        // ---- la chaîne ----
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 36.dp, vertical = 10.dp), Arrangement.spacedBy(TILE_GAP), Alignment.Bottom) {
            chain.forEachIndexed { i, b -> ChainTile(b, Chain.isOn(blocks, b.symbol), b.symbol == shown.symbol, i) { selected = b.symbol } }
            blocks.firstOrNull { it.symbol == Chain.ROUTING }?.let { r -> ChainTile(r, null, r.symbol == shown.symbol, chain.size) { selected = r.symbol } }
        }

        // ---- le bloc choisi ----
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            BlockPanel(shown, Chain.isOn(blocks, shown.symbol), info, amp, ready, onModel = { choosing = shown.symbol }, onToggle = { vm.toggleBlock(shown.symbol) })
            Spacer(Modifier.height(12.dp))
            master?.let { m ->
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Knob("Master", m, 0f..1f, Ink.Text, ready, Modifier.width(96.dp), scale = 11f, onChange = amp::setMaster, onDone = amp::setMaster)
                    Text("Volume général de l'ampli. Il ne fait pas partie du preset.", Modifier.padding(start = 12.dp), color = Ink.Dim, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    choosing?.let { b ->
        val current = blocks.firstOrNull { it.symbol == b }?.flow
        ChooserDialog("${Chain.name(b)} : modèle", amp.modelChoices(b).map { m ->
            Choice(ModelNames.name(m), Equivalences.original(b, m), m == current) { choosing = null; if (m != current) amp.swapModel(b, m) }
        }) { choosing = null }
    }
    if (reloading) ConfirmDialog("Annuler les modifications ?", "Le preset enregistré dans l'ampli est rechargé.", "Recharger", { reloading = false }) {
        reloading = false; slot?.let(vm::load) ?: amp.reload()
    }
    if (locked) ReadOnlyDialog(vm) { locked = false }
    if (saving) SaveDialog(p.name, slot ?: 0, presets, { saving = false }) { s, n -> saving = false; amp.save(s, n) }
}

private val TILE_GAP = 36.dp

/** Un maillon de la chaîne, tel qu'on le verrait posé là : pédale, pédale d'expression, ampli ou baffle. */
@Composable
private fun ChainTile(b: PresetCodec.Block, on: Boolean?, selected: Boolean, index: Int, onClick: () -> Unit) {
    val look = look(b.symbol)
    val dark = on == false
    val ink = if (dark) Color(0xFFE9E0CC) else look.ink
    val model = if (b.symbol == Chain.ROUTING) "Dosages" else b.flow?.let { ModelNames.name(it) }.orEmpty()
    val cab = b.symbol.endsWith("Cab")
    val h = 122.dp
    val w = when { b.symbol == "Amp" -> 142.dp; cab -> h; b.symbol == "Wah" || b.symbol == "VolumePedal" -> 58.dp; else -> 84.dp }
    Column(
        Modifier.width(w).clickable(remember { MutableInteractionSource() }, null, role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected; if (on != null) stateDescription = if (on) "Allumé" else "Éteint" }.testTag("tile_${b.symbol}"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.size(w, h).patched(if (index == 0) null else TILE_GAP, 30.dp, index)) {
            when {
                b.symbol == "Amp" || cab -> {
                    Image(Sprites[if (cab) R.drawable.tile_cab else R.drawable.tile_amp], null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, alpha = if (dark) .5f else 1f)
                    if (on != null) Led(on, lampColor(b.symbol), Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 12.dp))
                }
                w == 58.dp -> {
                    Box(Modifier.fillMaxSize().nine(TreadleTop, 7.8.dp, dark))
                    if (on != null) Led(on, Ink.Red, Modifier.align(Alignment.TopCenter).offset(y = (-3).dp))
                }
                else -> Column(Modifier.fillMaxSize().nine(look.box, 11.dp, dark).padding(horizontal = 6.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val knobs = b.params.filter { it.isFloat && it.record.asFloat in 0f..1f }.take(3).map { it.record.asFloat }
                    if (knobs.isNotEmpty()) Canvas(Modifier.fillMaxWidth().height(25.dp)) {
                        val step = size.width / knobs.size; val r = minOf(step / 2, size.height / 2)
                        knobs.forEachIndexed { i, v -> potard(look.knob, Offset(step * (i + .5f), center.y), r, v, ink, enabled = !dark, ticks = 4) }
                    }
                    val type = (72f / (model.split(' ').maxOf { it.length }.coerceAtLeast(1) * .5f)).coerceIn(10f, 15.5f)
                    Text(model.uppercase(), Modifier.weight(1f).padding(top = 3.dp), color = ink, fontFamily = Stencil, fontWeight = FontWeight.Black, fontSize = type.sp, lineHeight = (type * 1.02f).sp,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.Bottom) {
                        if (on != null) Led(on, Ink.Red) else Spacer(Modifier.width(14.dp))
                        Footswitch(42.dp, false); Spacer(Modifier.width(14.dp))
                    }
                }
            }
        }
        Box(Modifier.height(32.dp).wrapContentWidth(unbounded = true), Alignment.BottomCenter) {
            if (selected) Tape(Chain.name(b.symbol), index + 60, size = 14.sp)
            else Text(Chain.name(b.symbol), Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.labelMedium, color = Ink.Dim, maxLines = 1)
        }
    }
}

/** Le matériel du bloc en grand : une pédale peinte, ou l'ampli et sa façade dorée. */
@Composable
private fun Housing(block: String, content: @Composable ColumnScope.() -> Unit) {
    if (block != "Amp" && !block.endsWith("Cab")) Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().nine(look(block).box, 14.dp).padding(horizontal = 20.dp, vertical = 18.dp), content = content)
    else Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().nine(AmpFront, 15.dp).padding(18.dp)) {
        Column(Modifier.fillMaxWidth().nine(PlateGold, 14.dp).padding(horizontal = 14.dp, vertical = 10.dp), content = content)
        Box(Modifier.fillMaxWidth().height(120.dp), Alignment.Center) {
            Text("PédalAmp", Modifier.nine(BlackBox, 6.dp).padding(horizontal = 18.dp, vertical = 6.dp), color = Color(0xFFE2BE6A), fontFamily = Marker, fontSize = 22.sp)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BlockPanel(b: PresetCodec.Block, on: Boolean?, info: Map<String, ParamInfo>, amp: AmpController, ready: Boolean, onModel: () -> Unit, onToggle: () -> Unit) {
    val routing = b.symbol == Chain.ROUTING
    val color = blockColor(b.symbol)
    val amplifier = b.symbol == "Amp" || b.symbol.endsWith("Cab")
    val look = look(b.symbol)
    val ink = if (amplifier) Ink.OnRed else look.ink
    CompositionLocalProvider(LocalContentColor provides ink) {
    Housing(b.symbol) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(Chain.name(b.symbol).uppercase(), fontFamily = Stencil, fontWeight = FontWeight.Black, fontSize = 38.sp, lineHeight = 39.sp)
            val model = b.flow
            if (!routing && model != null) {
                val can = ready && remember(b.symbol, model, info) { amp.modelChoices(b.symbol).size > 1 }
                Row(
                    Modifier.clip(PlateShape).clickable(can, onClickLabel = "Changer de modèle", onClick = onModel).heightIn(min = 48.dp).testTag("model"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(ModelNames.name(model), style = MaterialTheme.typography.titleMedium)
                        Equivalences.original(b.symbol, model)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                    if (can) Icon(Icons.Default.ArrowDropDown, null)
                }
            }
        }
        if (on != null) FootToggle(on, ready, Ink.Red, Modifier.testTag("block_switch").semantics { contentDescription = "Allumer ${Chain.name(b.symbol)}" }, onToggle)
    }

    val params = b.params.filter { !(routing && (it.name.endsWith("EnableState") || it.name.endsWith("MixTypeState"))) }
    fun rangeOf(p: PresetCodec.Param): ClosedFloatingPointRange<Float>? {
        val v = p.record.asFloat
        return info[(b.flow ?: b.symbol) + "." + p.name]?.sliderRange(v) ?: if (v in 0f..1f) 0f..1f else null
    }
    val knobs = params.filter { it.isFloat }
    if (knobs.isNotEmpty()) FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        knobs.forEach { p ->
            key(b.symbol, b.flow, p.name) {
                val r = rangeOf(p)
                val set: (Float) -> Unit = { amp.setFloat(b.symbol, p.name, it) }
                Knob(Chain.param(p.name), p.record.asFloat, r ?: (p.record.asFloat..p.record.asFloat + 1f), color, ready && r != null, Modifier.width(96.dp).testTag("knob_${p.name}"), ink = ink, kind = if (amplifier) R.drawable.knob_metal else look.knob, onChange = set, onDone = set)
            }
        }
    }
    params.filter { it.isBool }.forEach { p ->
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(Chain.param(p.name), Modifier.weight(1f))
            Switch(p.record.asBool, { amp.setBool(b.symbol, p.name, it) }, Modifier.semantics { contentDescription = Chain.param(p.name) }, enabled = ready)
        }
    }
    params.filter { it.isInt }.forEach { p ->
        val enum = p.record.type == PresetCodec.TYPE_ENUM
        val nameOf: (Int) -> String = { if (enum) ModelNames.tidy(amp.symbolName(it)) else it.toString() }
        val options = (info[(b.flow ?: b.symbol) + "." + p.name]?.values.orEmpty() + p.record.asInt).distinct().sorted()
        var open by remember(b.symbol, p.name) { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(Chain.param(p.name), Modifier.weight(1f))
            Box {
                OutlinedButton({ open = true }, enabled = ready && options.size > 1) { Text(nameOf(p.record.asInt)); if (options.size > 1) Icon(Icons.Default.ArrowDropDown, null) }
                DropdownMenu(open, { open = false }) { options.forEach { o -> DropdownMenuItem({ Text(nameOf(o)) }, { open = false; amp.setInt(b.symbol, p.name, o) }) } }
            }
        }
    }
    if (params.isEmpty()) Text("Ce bloc n'a pas de réglage.")
    }
    }
}

@Composable
private fun SaveDialog(name: String, slot: Int, presets: List<Pair<Int, String>>, onDismiss: () -> Unit, onSave: (Int, String) -> Unit) {
    var target by remember { mutableIntStateOf(slot) }
    var text by remember { mutableStateOf(name) }
    var picking by remember { mutableStateOf(false) }
    val old = presets.firstOrNull { it.first == target }?.second
    AlertDialog(
        onDismiss, title = { Text("Enregistrer dans l'ampli") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(text, { text = it.take(32) }, singleLine = true, label = { Text("Nom") }, supportingText = { Text("Sans accents : l'ampli ne les affiche pas.") })
                OutlinedButton({ picking = true }, Modifier.fillMaxWidth()) { Text("Emplacement ${slotLabel(target)}") }
                if (old != null) Text("Remplace « $old ». L'ancien preset est gardé pour pouvoir annuler.", style = MaterialTheme.typography.bodySmall, color = Ink.Dim)
            }
        },
        confirmButton = { TextButton({ onSave(target, text) }, enabled = text.isNotBlank()) { Text("Enregistrer") } },
        dismissButton = { TextButton(onDismiss) { Text("Annuler") } }
    )
    if (picking) ChooserDialog("Emplacement", (0..maxOf(99, presets.maxOfOrNull { it.first } ?: 0)).map { i ->
        Choice(slotLabel(i), presets.firstOrNull { it.first == i }?.second ?: "Vide", i == target) { target = i; picking = false }
    }) { picking = false }
}
