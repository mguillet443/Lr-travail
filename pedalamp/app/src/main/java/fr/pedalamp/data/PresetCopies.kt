package fr.pedalamp.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64

class CopiedPreset(val name: String, val body: ByteArray)

/**
 * Les presets d'un ampli à une date donnée, octet pour octet. [missing] : emplacements que l'ampli n'a pas su lire.
 * [symbols] identifie son dictionnaire : les presets y renvoient par numéros, qui n'ont de sens qu'avec lui.
 */
class PresetCopy(val amp: String, val date: Long, val symbols: String, val presets: Map<Int, CopiedPreset>, val missing: List<Int>) {
    fun json(): String = JSONObject().put("version", 1).put("amp", amp).put("date", date).put("symbols", symbols)
        .put("missing", org.json.JSONArray(missing))
        .put("presets", JSONObject().apply {
            presets.forEach { (i, p) -> put("$i", JSONObject().put("name", p.name).put("body", Base64.getEncoder().encodeToString(p.body)).put("sum", sum(p.body))) }
        }).toString()

    companion object {
        /** Identifie un ampli sans garder son adresse Bluetooth. */
        fun ampId(mac: String) = sum(mac.uppercase().toByteArray())

        private fun sum(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).take(8).joinToString("") { "%02x".format(it) }

        /** Null si le fichier est abîmé, même d'un seul octet : mieux vaut pas de copie qu'une mauvaise. */
        fun parse(s: String): PresetCopy? = runCatching {
            val o = JSONObject(s); val p = o.getJSONObject("presets"); val m = o.getJSONArray("missing")
            PresetCopy(o.getString("amp"), o.getLong("date"), o.getString("symbols"), p.keys().asSequence().associate { k ->
                val e = p.getJSONObject(k); val body = Base64.getDecoder().decode(e.getString("body"))
                require(sum(body) == e.getString("sum"))
                k.toInt() to CopiedPreset(e.getString("name"), body)
            }.toSortedMap(), List(m.length()) { m.getInt(it) })
        }.getOrNull()
    }
}

/** Copies gardées sur le téléphone ; sans [dir], en mémoire seulement (démo). La première complète n'est jamais effacée. */
class PresetCopies(private val dir: File?) {
    private val _all = MutableStateFlow(load())
    /** De la plus récente à la plus ancienne. */
    val all: StateFlow<List<PresetCopy>> = _all.asStateFlow()

    fun hasComplete(amp: String) = _all.value.any { it.amp == amp && it.missing.isEmpty() }

    private fun file(c: PresetCopy) = File(dir, "${c.amp}-${c.date}.json")

    private fun load() = dir?.listFiles { f -> f.extension == "json" }.orEmpty()
        .mapNotNull { f -> runCatching { PresetCopy.parse(f.readText()) }.getOrNull() }.sortedByDescending { it.date }

    @Synchronized fun add(c: PresetCopy) {
        if (dir != null) {
            dir.mkdirs()
            val tmp = File(dir, "copie.tmp")
            tmp.outputStream().use { it.write(c.json().toByteArray()); it.fd.sync() }
            // Relue avant d'être annoncée : une copie n'existe que si on sait la rouvrir.
            if (PresetCopy.parse(tmp.readText()) == null || !tmp.renameTo(file(c))) { tmp.delete(); throw IOException("copie illisible") }
        }
        val mine = (_all.value + c).filter { it.amp == c.amp }.sortedByDescending { it.date }
        val keep = mine.take(MAX) + listOfNotNull(mine.lastOrNull { it.missing.isEmpty() })
        if (dir != null) mine.filter { it !in keep }.forEach { file(it).delete() }
        _all.value = (_all.value + c).filter { it.amp != c.amp || it in keep }.sortedByDescending { it.date }
    }

    private companion object { const val MAX = 5 }
}
