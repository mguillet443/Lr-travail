package fr.pedalamp.pedal

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Quatre canaux A B C D par banque, comme sur un FBV MkII. */
const val PER_BANK = 4

fun letter(position: Int): Char = 'A' + position

/** Emplacement de l'ampli (0..99) en notation de pédalier : 0 -> « 1A », 99 -> « 25D ». */
fun slotLabel(index: Int): String = "${index / PER_BANK + 1}${letter(index.mod(PER_BANK))}"

/** Une suite de banques. Chaque case contient l'emplacement de l'ampli à charger, ou null si elle est vide. */
data class Setlist(val id: String, val name: String, val banks: List<List<Int?>>) {
    val isNative get() = id == NATIVE_ID

    fun slot(bank: Int, position: Int): Int? = banks.getOrNull(bank)?.getOrNull(position)

    fun with(bank: Int, position: Int, slot: Int?): Setlist = copy(
        banks = banks.mapIndexed { b, row -> if (b != bank) row else row.mapIndexed { p, old -> if (p == position) slot else old } }
    )

    fun addBank() = copy(banks = banks + listOf(EMPTY_BANK))

    fun removeBank(bank: Int): Setlist {
        val rest = banks.filterIndexed { i, _ -> i != bank }
        return copy(banks = rest.ifEmpty { listOf(EMPTY_BANK) })
    }

    companion object {
        const val NATIVE_ID = "ampli"
        val EMPTY_BANK: List<Int?> = List(PER_BANK) { null }

        /** Les presets de l'ampli dans leur ordre : 100 presets donnent 25 banques. */
        fun native(slotCount: Int) = Setlist(
            NATIVE_ID, "Ampli",
            (0 until slotCount.coerceAtLeast(1)).chunked(PER_BANK).map { row -> List(PER_BANK) { row.getOrNull(it) } }
        )
    }
}

/** Les banques personnelles, dans un fichier privé écrit en entier puis renommé (jamais à moitié). */
class SetlistStore(private val file: File) {
    fun load(): List<Setlist> = runCatching { if (file.isFile) parse(file.readText()) else emptyList() }.getOrDefault(emptyList())

    fun save(lists: List<Setlist>): Boolean = runCatching {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(format(lists))
        tmp.renameTo(file)
    }.getOrDefault(false)

    companion object {
        fun format(lists: List<Setlist>): String = JSONObject().put("version", 1).put("setlists", JSONArray().apply {
            lists.filter { !it.isNative }.forEach { s ->
                put(JSONObject().put("id", s.id).put("name", s.name).put("banks", JSONArray().apply {
                    s.banks.forEach { row -> put(JSONArray().apply { row.forEach { put(it ?: -1) } }) }
                }))
            }
        }).toString()

        fun parse(text: String): List<Setlist> {
            val arr = JSONObject(text).getJSONArray("setlists")
            return (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val banks = o.getJSONArray("banks")
                Setlist(o.getString("id"), o.getString("name"), (0 until banks.length()).map { b ->
                    val row = banks.getJSONArray(b)
                    List(PER_BANK) { p -> row.optInt(p, -1).takeIf { it >= 0 } }
                }.ifEmpty { listOf(Setlist.EMPTY_BANK) })
            }
        }
    }
}
