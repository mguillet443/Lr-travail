package fr.pedalamp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.pedalamp.data.AmpController
import fr.pedalamp.pedal.PER_BANK
import fr.pedalamp.pedal.letter
import fr.pedalamp.pedal.slotLabel

private sealed interface BankDialog {
    data class Rename(val slot: Int, val name: String) : BankDialog
    data class Assign(val bank: Int, val position: Int) : BankDialog
    data class Discard(val slot: Int) : BankDialog
    data class RemoveBank(val bank: Int) : BankDialog
    data object New : BankDialog
    data object RenameList : BankDialog
    data object DeleteList : BankDialog
}

@Composable
fun BanksScreen(vm: PedalViewModel, amp: AmpController) {
    val ready by amp.ready.collectAsStateWithLifecycle()
    val presets by amp.presets.collectAsStateWithLifecycle()
    val scan by amp.scanProgress.collectAsStateWithLifecycle()
    val dirty by amp.dirty.collectAsStateWithLifecycle()
    val lists by vm.setlists.collectAsStateWithLifecycle()
    val list by vm.setlist.collectAsStateWithLifecycle()
    val slotNow by vm.currentSlot.collectAsStateWithLifecycle()
    val names = remember(presets) { presets.toMap() }
    var query by rememberSaveable { mutableStateOf("") }
    var dialog by remember { mutableStateOf<BankDialog?>(null) }
    val readOnly by vm.readOnly.collectAsStateWithLifecycle()
    val close = { dialog = null }
    val load: (Int) -> Unit = { s -> if (ready) { if (dirty) dialog = BankDialog.Discard(s) else vm.load(s) } }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            ScreenTitle("Banques", Modifier.weight(1f))
            var menu by remember { mutableStateOf(false) }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Actions sur la liste") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Dupliquer cette liste") }, { menu = false; vm.createSetlist(if (list.isNative) "Ma liste" else list.name + " (copie)", list) })
                    if (list.isNative) DropdownMenuItem({ Text("Relire les presets de l'ampli") }, { menu = false; amp.rescan() }, enabled = ready && scan == null)
                    else {
                        DropdownMenuItem({ Text("Renommer la liste") }, { menu = false; dialog = BankDialog.RenameList })
                        DropdownMenuItem({ Text("Supprimer la liste") }, { menu = false; dialog = BankDialog.DeleteList })
                    }
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            lists.forEach { l -> FilterChip(l.id == list.id, { vm.selectSetlist(l.id) }, { Text(l.name) }) }
            AssistChip({ dialog = BankDialog.New }, { Text("Nouvelle liste") }, leadingIcon = { Icon(Icons.Default.Add, null, Modifier.size(18.dp)) })
        }
        SearchField(query, { query = it }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        scan?.let { (i, n) -> LinearProgressIndicator({ i / n.toFloat() }, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) }

        if (presets.isEmpty()) {
            Notice(if (scan != null) "Lecture des presets…" else "Aucun preset", if (ready) "Les noms arrivent un par un depuis l'ampli." else "Connectez l'ampli pour lire ses presets.") {
                if (!ready) Button({ vm.openSettings(true) }) { Text("Connecter l'ampli") }
            }
            return@Column
        }

        BoxWithConstraints(Modifier.weight(1f)) {
            val perRow = if (maxWidth > 620.dp) 4 else 2
            val words = query.lowercase().split(' ').filter { it.isNotBlank() }
            // La recherche montre les banques qui contiennent un preset correspondant.
            val shown = list.banks.withIndex().filter { (_, row) -> words.isEmpty() || row.any { s -> s != null && names[s].orEmpty().lowercase().let { n -> words.all { it in n } } } }
            LazyColumn(contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                itemsIndexed(shown, key = { _, e -> list.id + e.index }) { _, (b, row) ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("BANQUE ${b + 1}", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, color = Ink.Text)
                            if (!list.isNative) TextButton({ dialog = BankDialog.RemoveBank(b) }) { Text("Supprimer") }
                        }
                        row.indices.chunked(perRow).forEach { cells ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                cells.forEach { p ->
                                    val s = row[p]
                                    SlotTile(letter(p), s?.let { names[it] ?: "Preset ${slotLabel(it)}" }, s != null && s == slotNow,
                                        dim = words.isNotEmpty() && !(s != null && words.all { it in names[s].orEmpty().lowercase() }), Modifier.weight(1f).testTag("slot_${b + 1}${letter(p)}"),
                                        onClick = { if (s != null) load(s) else if (!list.isNative) dialog = BankDialog.Assign(b, p) },
                                        actions = buildList {
                                            if (s != null && ready) add("Renommer dans l'ampli" to { dialog = BankDialog.Rename(s, names[s].orEmpty()) })
                                            if (!list.isNative) {
                                                add("Choisir un preset" to { dialog = BankDialog.Assign(b, p) })
                                                if (s != null) add("Vider ce canal" to { vm.assign(list.id, b, p, null) })
                                            }
                                        })
                                }
                            }
                        }
                    }
                }
                if (shown.isEmpty()) item { Text("Aucun preset ne correspond à « $query ».", color = Ink.Dim) }
                if (!list.isNative && words.isEmpty()) item {
                    OutlinedButton({ vm.addBank(list.id) }, Modifier.fillMaxWidth()) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Ajouter une banque") }
                }
            }
        }
    }

    when (val d = dialog) {
        null -> {}
        is BankDialog.Rename -> if (readOnly) ReadOnlyDialog(vm, close) else NameDialog("Renommer ${slotLabel(d.slot)}", d.name, "Renommer", close) { close(); amp.rename(d.slot, it) }
        is BankDialog.Assign -> ChooserDialog("Banque ${d.bank + 1}, canal ${letter(d.position.coerceIn(0, PER_BANK - 1))}",
            presetChoices(presets, list.slot(d.bank, d.position)) { close(); vm.assign(list.id, d.bank, d.position, it) }, close)
        is BankDialog.Discard -> ConfirmDialog("Changer de preset ?", "Les modifications du son en cours ne sont pas enregistrées et seront perdues.", "Changer", close) { close(); vm.load(d.slot) }
        is BankDialog.RemoveBank -> ConfirmDialog("Supprimer la banque ${d.bank + 1} ?", "Les presets restent dans l'ampli.", "Supprimer", close) { close(); vm.removeBank(list.id, d.bank) }
        BankDialog.New -> NameDialog("Nouvelle liste", "", "Créer", close) { close(); vm.createSetlist(it) }
        BankDialog.RenameList -> NameDialog("Renommer la liste", list.name, "Renommer", close) { close(); vm.renameSetlist(list.id, it) }
        BankDialog.DeleteList -> ConfirmDialog("Supprimer « ${list.name} » ?", "Les presets restent dans l'ampli.", "Supprimer", close) { close(); vm.deleteSetlist(list.id) }
    }
}

@Composable
private fun SlotTile(letter: Char, name: String?, active: Boolean, dim: Boolean, modifier: Modifier, onClick: () -> Unit, actions: List<Pair<String, () -> Unit>>) {
    val fg = if (active) Ink.OnRed else if (name == null || dim) Ink.Dim else Ink.Text
    var menu by remember { mutableStateOf(false) }
    Row(
        modifier.height(60.dp).nine(if (active) RedBox else BlackBox, 7.dp, dark = !active).clip(PlateShape)
            .clickable(onClick = onClick).padding(start = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(letter.toString(), fontFamily = Stencil, fontWeight = FontWeight.Black, fontSize = 38.sp, lineHeight = 40.sp, color = if (active) Ink.OnRed else if (name == null || dim) Ink.Line else Ink.Red)
        Text(name ?: "Vide", Modifier.weight(1f).padding(start = 10.dp, end = if (actions.isEmpty()) 10.dp else 0.dp), color = fg, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (actions.isNotEmpty()) Box {
            IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Actions sur ${name ?: "ce canal"}", tint = fg) }
            DropdownMenu(menu, { menu = false }) { actions.forEach { (t, a) -> DropdownMenuItem({ Text(t) }, { menu = false; a() }) } }
        }
    }
}
