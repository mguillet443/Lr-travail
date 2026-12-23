package fr.pedalamp.ui

import android.content.Intent
import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.pedalamp.data.AmpController
import fr.pedalamp.data.ConnectionState
import fr.pedalamp.data.HardwareDevice
import fr.pedalamp.data.PresetCopy
import fr.pedalamp.pedal.PedalAction
import fr.pedalamp.pedal.slotLabel

@Composable
fun SettingsScreen(vm: PedalViewModel, amp: AmpController, hasPermission: Boolean, askPermission: () -> Unit) {
    val context = LocalContext.current
    val hw by amp.hardware.collectAsStateWithLifecycle()
    val ready by amp.ready.collectAsStateWithLifecycle()
    val status by amp.status.collectAsStateWithLifecycle()
    val firmware by amp.firmware.collectAsStateWithLifecycle()
    val keys by vm.keys.collectAsStateWithLifecycle()
    val learning by vm.learning.collectAsStateWithLifecycle()
    var devices by remember { mutableStateOf(emptyList<HardwareDevice>()) }
    // Relu à chaque retour des réglages Android : l'ampli vient peut-être d'être associé.
    LifecycleResumeEffect(amp, hasPermission) { devices = amp.pairedDevices(); onPauseOrDispose { } }
    val openBluetooth = { runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }; Unit }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
        Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ vm.openSettings(false) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour") }
            Text("Réglages et connexion", style = MaterialTheme.typography.titleLarge)
        }

        Section("Ampli")
        if (!amp.isDemo) {
            Line(status, hw.connectedDevice?.let { d -> d.name + (firmware?.let { ", firmware $it" } ?: "") })
            when {
                !hasPermission -> Action("Autoriser les appareils à proximité", askPermission)
                devices.isEmpty() -> {
                    Text("Aucun AMPLIFi associé à ce téléphone. Associez-le dans les réglages Bluetooth d'Android, puis revenez ici.",
                        Modifier.padding(horizontal = 20.dp), color = Ink.Dim)
                    Action("Ouvrir les réglages Bluetooth", openBluetooth)
                }
                else -> {
                    devices.forEach { d ->
                        val here = hw.connectedDevice?.macAddress == d.macAddress && hw.connectionState != ConnectionState.DISCONNECTED
                        Row(Modifier.fillMaxWidth().clickable(enabled = !(here && ready)) { amp.connect(d) }.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(d.name, style = MaterialTheme.typography.titleMedium)
                                Text(if (here && ready) "Connecté" else "Toucher pour connecter", color = Ink.Dim, style = MaterialTheme.typography.bodySmall)
                            }
                            Led(here && ready, Ink.Green)
                        }
                    }
                    Row {
                        Action("Réglages Bluetooth", openBluetooth)
                        if (hw.connectionState != ConnectionState.DISCONNECTED) TextButton({ amp.disconnect() }, Modifier.padding(top = 8.dp)) { Text("Déconnecter") }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().clickable { vm.setDemo(!amp.isDemo) }.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Mode démo", style = MaterialTheme.typography.titleMedium)
                Text("Essayer l'application avec un ampli simulé.", color = Ink.Dim, style = MaterialTheme.typography.bodySmall)
            }
            Switch(amp.isDemo, null)
        }

        Protection(vm, amp, ready)

        Section("Pédales et touches physiques")
        Text("Un pédalier Bluetooth de type tourne-page, un clavier ou les boutons de volume peuvent commander l'onglet Pédalier. Touchez une action, puis appuyez sur la pédale.",
            Modifier.padding(horizontal = 20.dp, vertical = 4.dp), color = Ink.Dim)
        PedalAction.entries.forEach { a ->
            val mine = keys.keysOf(a)
            Row(Modifier.fillMaxWidth().clickable { vm.learn(if (learning == a) null else a) }.heightIn(min = 52.dp).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(a.label, Modifier.weight(1f))
                Text(
                    if (learning == a) "Appuyez sur la pédale…" else mine.joinToString(", ") { keyName(it) }.ifEmpty { "Aucune" },
                    color = if (learning == a) Ink.Red else Ink.Dim, modifier = Modifier.padding(end = 8.dp)
                )
                if (mine.isNotEmpty() && learning != a) TextButton({ vm.forget(a) }) { Text("Retirer") }
            }
        }
        Action("Rétablir les touches d'origine") { vm.resetKeys() }

        Section("À propos")
        Text("PédalAmp est un logiciel libre et non officiel, sans lien avec Line 6 ni Yamaha Guitar Group. AMPLIFi, FBV et Line 6 sont des marques de leurs propriétaires. " +
            "La liaison Bluetooth reprend le code d'Amplifree (licence Apache 2.0).", Modifier.padding(horizontal = 20.dp), color = Ink.Dim, style = MaterialTheme.typography.bodySmall)
    }
}

private fun day(t: Long): String = java.text.SimpleDateFormat("d MMMM yyyy 'à' HH:mm", java.util.Locale.FRANCE).format(java.util.Date(t))

@Composable
private fun Protection(vm: PedalViewModel, amp: AmpController, ready: Boolean) {
    val readOnly by vm.readOnly.collectAsStateWithLifecycle()
    val all by amp.copies.all.collectAsStateWithLifecycle()
    val progress by amp.copyProgress.collectAsStateWithLifecycle()
    val result by amp.saveStatus.collectAsStateWithLifecycle()
    var unlocking by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<PresetCopy?>(null) }
    var restoring by remember { mutableStateOf<Pair<PresetCopy, List<Int>>?>(null) }

    Section("Protection des presets")
    Row(Modifier.fillMaxWidth().clickable { if (readOnly) unlocking = true else vm.setReadOnly(true) }.testTag("read_only").padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Lecture seule", style = MaterialTheme.typography.titleMedium)
            Text(if (readOnly) "Aucun preset de l'ampli ne peut être modifié. Le pédalier et les réglages du son en cours restent utilisables."
                else "Enregistrer, renommer et restaurer modifient l'ampli.", color = Ink.Dim, style = MaterialTheme.typography.bodySmall)
        }
        Switch(readOnly, null, Modifier.padding(start = 12.dp))
    }
    val last = all.firstOrNull()
    Line(
        progress?.let { (i, n) -> "Copie en cours… ${i + 1}/$n" } ?: last?.let { "Dernière copie : ${it.presets.size} presets" } ?: "Aucune copie des presets",
        if (progress != null) "Restez à portée de l'ampli." else last?.let { c -> day(c.date) + if (c.missing.isEmpty()) "" else ". Non lus : " + c.missing.joinToString { slotLabel(it) } }
            ?: "Elle se fait seule à la première connexion, sans rien écrire dans l'ampli."
    )
    progress?.let { (i, n) -> LinearProgressIndicator({ i / n.toFloat() }, Modifier.fillMaxWidth().padding(horizontal = 20.dp)) }
    Row {
        OutlinedButton({ amp.copyNow() }, Modifier.padding(start = 20.dp, top = 8.dp, end = 8.dp).testTag("copy_now"), enabled = ready && progress == null) { Text("Copier maintenant") }
        if (last != null) TextButton({ if (all.size == 1) open = last else choosing = true }, Modifier.padding(top = 8.dp).testTag("copy_open")) { Text("Voir et restaurer") }
    }
    result?.let { s ->
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(s, Modifier.weight(1f)); TextButton({ amp.clearSaveStatus() }) { Text("OK") }
        }
    }

    if (unlocking) ConfirmDialog("Désactiver la lecture seule ?",
        (if (last == null) "Aucune copie de vos presets n'existe encore : faites-la d'abord. " else "Vos presets sont copiés sur le téléphone. ") +
            "Vous pourrez enregistrer et renommer dans l'ampli. Commencez par un preset sans importance.",
        "Désactiver", { unlocking = false }) { unlocking = false; vm.setReadOnly(false) }
    if (choosing) ChooserDialog("Copies des presets", all.map { c -> Choice(day(c.date), "${c.presets.size} presets") { choosing = false; open = c } }) { choosing = false }
    open?.let { c ->
        ChooserDialog("Copie du ${day(c.date)}", listOf(Choice("Tout restaurer", "Seulement les presets qui ont changé") { open = null; restoring = c to c.presets.keys.toList() }) +
            c.presets.map { (i, p) -> Choice("${slotLabel(i)}  ${p.name}", null) { open = null; restoring = c to listOf(i) } }) { open = null }
    }
    restoring?.let { (c, slots) ->
        val what = slots.singleOrNull()?.let { "${slotLabel(it)} redeviendra « ${c.presets.getValue(it).name} »." } ?: "Tous les presets de l'ampli redeviendront ceux du ${day(c.date)}. Ce que vous avez enregistré depuis sera remplacé."
        if (readOnly) ReadOnlyDialog(vm) { restoring = null }
        else ConfirmDialog("Restaurer ?", what, "Restaurer", { restoring = null }) { restoring = null; amp.restore(c, slots) }
    }
}

/** Dit pourquoi l'action est bloquée et où changer cela. */
@Composable
fun ReadOnlyDialog(vm: PedalViewModel, onDismiss: () -> Unit) = ConfirmDialog(
    "Lecture seule activée", "Les presets de l'ampli sont protégés. Pour les modifier, désactivez la lecture seule dans les réglages.", "Ouvrir les réglages", onDismiss
) { onDismiss(); vm.openSettings(true) }

private fun keyName(code: Int): String = when (code) {
    KeyEvent.KEYCODE_VOLUME_UP -> "Volume +"
    KeyEvent.KEYCODE_VOLUME_DOWN -> "Volume −"
    KeyEvent.KEYCODE_PAGE_UP -> "Page préc."
    KeyEvent.KEYCODE_PAGE_DOWN -> "Page suiv."
    KeyEvent.KEYCODE_DPAD_LEFT -> "←"
    KeyEvent.KEYCODE_DPAD_RIGHT -> "→"
    KeyEvent.KEYCODE_DPAD_UP -> "↑"
    KeyEvent.KEYCODE_DPAD_DOWN -> "↓"
    in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> (code - KeyEvent.KEYCODE_0).toString()
    else -> KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_").replace('_', ' ')
}

@Composable
private fun Section(title: String) { HorizontalDivider(Modifier.padding(top = 16.dp)); Text(title, Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium, color = Ink.Red) }

@Composable
private fun Line(text: String, detail: String?) = Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
    Text(text)
    detail?.let { Text(it, color = Ink.Dim, style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun Action(text: String, onClick: () -> Unit) { OutlinedButton(onClick, Modifier.padding(start = 20.dp, top = 8.dp, end = 8.dp)) { Text(text) } }
