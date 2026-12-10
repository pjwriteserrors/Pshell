package dev.pshell.core.phone

import android.content.Context
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonArray
import java.io.File

/**
 * The clipboard between the phone and the PCs, kept on the phone: what came
 * from a PC (its name) and what the phone sent ("" = this phone), newest
 * first. The PCs' own histories (`clipboard history`) are shown next to it,
 * not kept here.
 */
object ClipHistory {
	data class Entry(val text: String, val from: String, val at: Long)

	const val LIMIT = 200
	private const val TEXT_MAX = 64 * 1024

	val entries = MutableStateFlow<List<Entry>>(emptyList())

	/** entries of the PCs' histories taken off the list here ("<pc>:<id>") */
	val hidden = MutableStateFlow<Set<String>>(emptySet())
	private var file: File? = null
	private var prefs: android.content.SharedPreferences? = null

	fun install(context: Context) {
		if (file != null) return
		file = File(context.filesDir, "clipboard-history.json")
		entries.value = decode(runCatching { file!!.readText() }.getOrNull())
		prefs = context.getSharedPreferences("clipboard", Context.MODE_PRIVATE)
		hidden.value = prefs?.getStringSet("hidden", emptySet()).orEmpty().toSet()
	}

	@Synchronized
	fun hide(key: String) {
		// the PCs keep 750 at most; older keys are of entries long gone
		hidden.value = (hidden.value + key).toList().takeLast(2000).toSet()
		prefs?.edit()?.putStringSet("hidden", hidden.value)?.apply()
	}

	/** [from] the PC's name, "" for this phone. */
	@Synchronized
	fun add(text: String, from: String, now: Long = System.currentTimeMillis()) {
		save(added(entries.value, text, from, now))
	}

	@Synchronized
	fun remove(entry: Entry) = save(entries.value - entry)

	@Synchronized
	fun clear() = save(emptyList())

	private fun save(next: List<Entry>) {
		if (next == entries.value) return
		entries.value = next
		val target = file ?: return
		runCatching {
			val tmp = File(target.parentFile, target.name + ".tmp")
			tmp.writeText(encode(next))
			tmp.renameTo(target)
		}
	}

	// ── pure, for the tests ─────────────────────────────────────────────────
	/** The same text again moves to the top; blank text and long text stay out. */
	fun added(list: List<Entry>, text: String, from: String, now: Long, limit: Int = LIMIT): List<Entry> {
		if (text.isBlank() || text.length > TEXT_MAX) return list
		return (listOf(Entry(text, from, now)) + list.filter { it.text != text }).take(limit)
	}

	private val code = Regex("""(^\$ )|( --?[A-Za-z])|(&&)|(\| )|(\(\))|(=>)|(::)|(;$)""")

	/** A command or a line of code: shown in the monospace font. */
	fun looksLikeCode(text: String): Boolean {
		val line = text.trim()
		return line.isNotEmpty() && line.length <= 200 && '\n' !in line && !line.startsWith("http") && code.containsMatchIn(line)
	}

	fun matches(text: String, query: String): Boolean = query.isBlank() || text.contains(query.trim(), ignoreCase = true)

	fun encode(list: List<Entry>): String = JsonArray(list.map { json("text" to it.text, "from" to it.from, "at" to it.at) }).toString()

	fun decode(text: String?): List<Entry> =
		parseJson(text ?: return emptyList()).list.map { Entry(it["text"].str, it["from"].str, it["at"].long) }.filter { it.text.isNotEmpty() }
}
