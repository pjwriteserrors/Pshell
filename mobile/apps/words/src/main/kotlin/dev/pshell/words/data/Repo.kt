package dev.pshell.words.data

import android.content.Context
import android.content.SharedPreferences
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.get
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.LinkError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The Words app's data: lookups from pcore (`/api/words/lookup`, the same
 * code as the launcher's >d) kept here a month (a miss a day), so a word
 * once looked up is there without pcore; translations straight from Google
 * or MyMemory (no pcore needed); the history as the sync collection `words`.
 * The converter needs nothing but money: the PC's table of rates (link
 * topic `convert`, action `rates`), kept here for when no PC is there.
 */
@OptIn(FlowPreview::class)
class Repo(private val context: Context, val core: CoreConnection, val scope: CoroutineScope) {
	val prefs: SharedPreferences = context.getSharedPreferences("words-app", Context.MODE_PRIVATE)
	private val node: String = prefs.getString("node", null) ?: ("phone-" + hex(8)).also { prefs.edit().putString("node", it).apply() }
	private val cache = File(context.cacheDir, "lookups")
	val records = Records(File(context.filesDir, "sync"), CoreRemote(core.api, "words") { ready() }, node, "words")
	val translator = Translator.http()

	val words = MutableStateFlow<List<HistoryItem>>(emptyList())
	val translations = MutableStateFlow<List<HistoryItem>>(emptyList())
	val message = MutableStateFlow<String?>(null)

	/** the dictionary's language chip: auto, de, en */
	val lang = MutableStateFlow(prefs.getString("lang", "auto") ?: "auto")

	/** the translator's pickers */
	val source = MutableStateFlow(prefs.getString("source", "auto") ?: "auto")
	val target = MutableStateFlow(prefs.getString("target", "auto") ?: "auto")

	/** the last translation's direction for the widget: "EN → DE" */
	val lastDirection = MutableStateFlow(prefs.getString("direction", "Auto → DE") ?: "Auto → DE")

	/** the converter's last table of rates, null until a PC gave one */
	val rates = MutableStateFlow(loadRates())
	private var asking: Job? = null

	init {
		recompute()
		scope.launch { records.version.debounce(80).collect { recompute() } }
	}

	private fun recompute() {
		val all = records.all()
		words.value = History.items(all, "d")
		translations.value = History.items(all, "t")
	}

	fun say(text: String) {
		message.value = text
	}

	fun setLang(value: String) {
		lang.value = value
		prefs.edit().putString("lang", value).apply()
	}

	fun setSource(value: String) {
		source.value = value
		prefs.edit().putString("source", value).apply()
	}

	fun setTarget(value: String) {
		target.value = value
		prefs.edit().putString("target", value).apply()
	}

	// ── pcore ──────────────────────────────────────────────────────────────
	/** core, once the base app said where it is (up to 8 s) */
	private suspend fun ready() {
		if (core.where.value.base == null) withTimeoutOrNull(8000) { core.where.first { it.base != null } }
	}

	/** the history with pcore: what waits goes, what changed comes */
	suspend fun refresh() {
		runCatching { records.flush() }
		runCatching { records.pull() }
		prune()
	}

	fun refreshSoon(): Job = scope.launch { refresh() }

	// ── the dictionary ────────────────────────────────────────────────────
	private fun cacheFile(word: String, lang: String) =
		File(cache, MessageDigest.getInstance("SHA-1").digest("$lang\n$word".toByteArray()).joinToString("") { "%02x".format(it) }.take(24) + ".json")

	/** kept: the answer and how old it is */
	private fun cached(word: String, lang: String): Pair<JsonElement, Long>? {
		val file = cacheFile(word, lang)
		if (!file.exists()) return null
		val json = runCatching { parseJson(file.readText()) }.getOrNull()?.takeUnless { it is JsonNull } ?: return null
		return json to (System.currentTimeMillis() - file.lastModified())
	}

	private fun keep(word: String, lang: String, json: JsonElement) {
		runCatching {
			cache.mkdirs()
			val file = cacheFile(word, lang)
			val temp = File(cache, file.name + ".tmp")
			temp.writeText(json.toString())
			temp.renameTo(file)
		}
	}

	/** What [word] means; [remember] puts it into the history. */
	suspend fun lookup(word: String, lang: String = this.lang.value, remember: Boolean = true, refresh: Boolean = false): Lookup {
		val value = word.trim().replace(Regex("\\s+"), " ")
		if (value.isEmpty()) return Lookup.None
		val known = if (refresh) null else cached(value, lang)
		val fresh = known != null && when (known.first["type"].str) {
			"none" -> known.second < DAY
			else -> known.second < MONTH
		}
		val answer: JsonElement = if (fresh) known.first else try {
			ready()
			core.api.call("GET", "/api/words/lookup?word=${enc(value)}&lang=${enc(lang)}" + if (refresh) "&refresh=1" else "").also { keep(value, lang, it) }
		} catch (error: ApiError) {
			// away from pcore: an older answer is better than none
			if (known != null && known.first["type"].str == "entry") known.first
			else return failed(error)
		}
		if (answer["type"].str == "none") return Lookup.None
		val entry = Entry.of(answer) ?: return Lookup.None
		if (remember) remember(entry)
		return Lookup.Found(entry)
	}

	private fun failed(error: ApiError): Lookup.Failed = when {
		core.status.value == CoreConnection.Status.Missing -> Lookup.Failed("netcore", "Install netcore")
		core.status.value == CoreConnection.Status.Denied -> Lookup.Failed("netcore", "Open netcore")
		error.status == 0 -> Lookup.Failed("offline", "Server not reachable")
		error.status == 401 -> Lookup.Failed("signin", "Sign in with netcore")
		error.status == 502 -> Lookup.Failed("upstream", error.message ?: "Wiktionary did not answer")
		else -> Lookup.Failed("failed", error.message ?: "Lookup failed")
	}

	fun remember(entry: Entry) {
		val item = History.word(entry.word, entry.lang, entry.gloss, System.currentTimeMillis())
		records.put(item.id, History.fields(item))
		send()
	}

	fun forget(item: HistoryItem) {
		records.delete(item.id)
		send()
	}

	// ── translation ───────────────────────────────────────────────────────
	suspend fun translate(text: String, source: String = this.source.value, target: String = this.target.value): Translation? {
		val done = translator.translate(text, source, target) ?: return null
		val shown = direction(done.source, done.target)
		if (shown != lastDirection.value) {
			lastDirection.value = shown
			prefs.edit().putString("direction", shown).apply()
		}
		return done
	}

	/** a translation that stayed: into the history */
	fun remember(done: Translation) {
		if (done.input.isBlank() || done.text.isBlank()) return
		val (item, gone) = History.translation(records.all(), done.input, done.text, done.source, done.target, System.currentTimeMillis())
		gone.forEach(records::delete)
		records.put(item.id, History.fields(item))
		send()
	}

	/** a word's line in the other language ("DE: Fernweh, Reiselust"): German words to English, the rest to German */
	suspend fun alternatives(entry: Entry): Pair<String, List<String>>? {
		val target = if (entry.lang == "de") "en" else "de"
		val found = runCatching { translator.alternatives(entry.word, target) }.getOrDefault(emptyList())
		return if (found.isEmpty()) null else target to found
	}

	// ── the history's upkeep ──────────────────────────────────────────────
	private var sending: Job? = null

	private fun send() {
		sending?.cancel()
		sending = scope.launch {
			delay(400)
			prune()
			runCatching { records.flush() }
		}
	}

	private fun prune() {
		History.beyond(records.all()).forEach(records::delete)
	}

	// ── the converter's rates ──────────────────────────────────────────────
	private fun loadRates(): Rates? = runCatching {
		val json = parseJson(prefs.getString("rates", null) ?: return null)
		ConvertView.rates(json)?.copy(at = ((json as JsonObject)["at"] as? JsonPrimitive)?.longOrNull ?: 0L)
	}.getOrNull()

	/**
	 * Fresh rates from a linked PC, as the PC fetches them itself: not when
	 * the table is of today, no more than once an hour.
	 */
	fun refreshRates(force: Boolean = false) {
		val have = rates.value
		val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date())
		if (!force && have != null && (have.date == today || System.currentTimeMillis() - have.at < 3_600_000)) return
		if (asking?.isActive == true) return
		asking = scope.launch {
			for (pc in core.pcs.value.filter { it.linked }) {
				val got = try {
					ConvertView.rates(core.call(pc.id, "convert", "rates", JsonObject(emptyMap()), 30))
				} catch (error: LinkError) {
					// a shell from before `rates`: what one euro is in every listed currency
					if (error.code == "unknown-action") runCatching {
						ConvertView.fromRows(core.call(pc.id, "convert", "convert", JsonObject(mapOf("query" to JsonPrimitive("1 eur"))), 30))
					}.getOrNull() else null
				} ?: continue
				rates.value = got
				val table = JsonObject(got.rates.mapValues { JsonPrimitive(it.value) })
				prefs.edit().putString("rates", JsonObject(mapOf("date" to JsonPrimitive(got.date), "at" to JsonPrimitive(got.at), "rates" to table)).toString()).apply()
				return@launch
			}
		}
	}

	companion object {
		const val DAY = 24 * 3600 * 1000L
		const val MONTH = 30 * DAY

		fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

		private fun hex(bytes: Int) = ByteArray(bytes).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
	}
}

