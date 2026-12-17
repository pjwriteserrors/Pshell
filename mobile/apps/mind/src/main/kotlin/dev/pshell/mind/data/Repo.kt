package dev.pshell.mind.data

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.os.Environment
import android.provider.MediaStore
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.long
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import dev.pshell.mind.crypto.Recovery
import dev.pshell.mind.crypto.Seal
import dev.pshell.mind.crypto.SeedStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.security.SecureRandom

enum class KeyState { NoKey, Locked, Open }

/**
 * Mind's data. The records of `mind` are kept here and on pcore sealed; what
 * they say exists only in memory while the app is unlocked ([lock] forgets
 * it). The sources are read from pcore and never written (see [Sources]).
 */
@OptIn(FlowPreview::class)
class Repo(private val context: Context, val core: CoreConnection, val scope: CoroutineScope) {
	val prefs: SharedPreferences = context.getSharedPreferences("mind-app", Context.MODE_PRIVATE)
	private val node: String = prefs.getString("node", null) ?: ("phone-" + hex(8)).also { prefs.edit().putString("node", it).apply() }
	val seeds = SeedStore(context)
	val records = Records(File(context.filesDir, "sync"), CoreRemote(core.api, "mind") { ready() }, node, "mind")
	val sources = Sources(File(context.filesDir, "sources"), core.api, node) { ready() }
	val table: List<String> by lazy { context.assets.open("words.txt").bufferedReader().use { it.readText() }.split(Regex("\\s+")).filter { it.isNotEmpty() } }

	val state = MutableStateFlow(if (seeds.has) KeyState.Locked else KeyState.NoKey)
	val entries = MutableStateFlow<List<Entry>>(emptyList())
	val mindPrefs = MutableStateFlow(MindPrefs())
	val facts = MutableStateFlow<Map<LocalDate, DayFacts>>(emptyMap())
	val message = MutableStateFlow<String?>(null)
	/** the headaches of `health` (Mind logs them, Health reads them) */
	val headaches = MutableStateFlow<List<Headache>>(emptyList())
	/** the notes of `notes` (the PCs' desktop notes; moved over from Work) */
	val notes = MutableStateFlow<List<Note>>(emptyList())
	val noteRecords = dev.pshell.mind.notes.Records(File(context.filesDir, "notes"), dev.pshell.mind.notes.CoreRemote(core.api, "notes") { ready() }, node, "notes")

	private var key: ByteArray? = null
	private var seed: ByteArray? = null
	private val opened = HashMap<String, Pair<String, Entry?>>()
	private var sourcesAt = 0L

	init {
		scope.launch { records.version.debounce(60).collect { decrypt() } }
		scope.launch { sources.healthRecords.version.debounce(60).collect { headaches.value = Headache.all(sources.healthRecords.all()) } }
		scope.launch { noteRecords.version.debounce(60).collect { recomputeNotes() } }
	}

	fun say(text: String) {
		message.value = text
	}

	private suspend fun ready() {
		if (core.where.value.base == null) withTimeoutOrNull(8000) { core.where.first { it.base != null } }
	}

	// ── the key ───────────────────────────────────────────────────────────
	/** Whether pcore already has entries of another phone (then only the recovery key gets in). */
	suspend fun remoteHasKey(): Boolean {
		runCatching { records.pull() }
		return records.get("key") != null
	}

	/** Whether [candidate] opens what is there (true when nothing is there yet). */
	fun fits(candidate: ByteArray): Boolean {
		val proof = records.get("key") ?: return true
		return Seal.open(proof["n"].str, proof["c"].str, "key", Seal.keyOf(candidate)) != null
	}

	/** Right after the fingerprint or PIN: keeps [candidate] and opens. */
	fun adopt(candidate: ByteArray) {
		seeds.keep(candidate)
		open(candidate)
		if (records.get("key") == null) put("key", mapOf("kind" to "key", "v" to 1))
	}

	/** Right after the fingerprint or PIN; false when the Keystore did not let the seed out. */
	fun unlock(): Boolean {
		val s = runCatching { seeds.read() }.getOrNull() ?: return false
		open(s)
		return true
	}

	private fun open(s: ByteArray) {
		seed = s
		key = Seal.keyOf(s)
		state.value = KeyState.Open
		decrypt()
		refreshSoon()
	}

	fun lock() {
		if (state.value != KeyState.Open) return
		key?.fill(0)
		seed?.fill(0)
		key = null
		seed = null
		synchronized(opened) { opened.clear() }
		entries.value = emptyList()
		facts.value = emptyMap()
		state.value = KeyState.Locked
	}

	fun recoveryWords(): List<String> = seed?.let { Recovery.words(table, it) } ?: emptyList()

	// ── records ───────────────────────────────────────────────────────────
	private fun put(id: String, plain: Map<String, Any?>) {
		val k = key ?: return
		val (n, c) = Seal.seal(json(plain).toString().toByteArray(), id, k)
		records.put(id, mapOf("n" to n, "c" to c))
	}

	private fun decrypt() {
		val k = key ?: return
		val all = records.all()
		val list = ArrayList<Entry>()
		var prefsRecord: JsonObject? = null
		synchronized(opened) {
			opened.keys.retainAll(all.keys)
			for ((id, fields) in all) {
				val c = fields["c"].str
				if (c.isEmpty()) continue
				val known = opened[id]
				val plain: Entry?
				if (known != null && known.first == c) plain = known.second
				else {
					val bytes = Seal.open(fields["n"].str, c, id, k)
					val o = bytes?.let { parseJson(String(it)) as? JsonObject }
					if (id == "prefs") prefsRecord = o
					plain = o?.let { Entry.of(id, it) }
					opened[id] = c to plain
				}
				if (id == "prefs" && prefsRecord == null) prefsRecord = Seal.open(fields["n"].str, c, id, k)?.let { parseJson(String(it)) as? JsonObject }
				plain?.let(list::add)
			}
		}
		entries.value = list.sortedByDescending { it.at }
		mindPrefs.value = MindPrefs.of(prefsRecord)
		recomputeFacts()
	}

	fun save(entry: Entry) {
		put(entry.id, entry.fields())
		if (entry is CheckIn) {
			prefs.edit().putString("done-${entry.slot.name}", entry.day().toString()).apply()
			if (mindPrefs.value.shareMood) shareMood(entry)
		}
		flushSoon()
	}

	fun delete(id: String) {
		records.put(id, mapOf("_deleted" to true, "n" to null, "c" to null))
		records.delete(id)
		flushSoon()
	}

	fun savePrefs(next: MindPrefs) {
		mindPrefs.value = next
		put("prefs", next.fields())
		flushSoon()
		sourcesAt = 0
		refreshSoon()
	}

	/** The day's mood into Health (`health` › `md:<date>`), only with "Mood to Health" on. */
	private fun shareMood(saved: CheckIn) {
		val day = saved.day()
		val mood = dailyMood(entries.value.filter { it.id != saved.id } + saved)[day] ?: return
		sources.healthRecords.put("md:$day", mapOf("date" to day.toString(), "mood" to Math.round(mood * 10) / 10.0))
		scope.launch { runCatching { sources.healthRecords.flush() } }
	}

	/** Every record gone, here and on pcore (ciphertext and all), and the key with it. */
	suspend fun deleteEverything() {
		for (id in records.all().keys) records.put(id, mapOf("_deleted" to true, "n" to null, "c" to null))
		for (id in records.all().keys.toList()) records.delete(id)
		runCatching { records.flush() }
		lock()
		seeds.forget()
		prefs.edit().remove("done-Morning").remove("done-Evening").apply()
		state.value = KeyState.NoKey
	}

	/** Everything in plain JSON into Downloads; the file's name, or null. */
	suspend fun export(): String? = withContext(Dispatchers.IO) {
		val name = "mind-${LocalDate.now()}.json"
		val text = json(mapOf("exported" to System.currentTimeMillis(), "entries" to entries.value.map { mapOf("id" to it.id) + it.fields() })).toString()
		runCatching {
			val values = ContentValues().apply {
				put(MediaStore.Downloads.DISPLAY_NAME, name)
				put(MediaStore.Downloads.MIME_TYPE, "application/json")
				put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
			}
			val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return@runCatching null
			context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
			name
		}.getOrNull()
	}

	// ── sync ──────────────────────────────────────────────────────────────
	private var flushing: Job? = null

	private fun flushSoon() {
		flushing?.cancel()
		flushing = scope.launch {
			kotlinx.coroutines.delay(400)
			runCatching { records.flush() }
		}
	}

	suspend fun refresh() {
		runCatching { records.flush() }
		runCatching { records.pull() }
		runCatching { sources.healthRecords.flush() }
		runCatching { sources.healthRecords.pull() }
		runCatching { noteRecords.flush() }
		runCatching { noteRecords.pull() }
		if (state.value == KeyState.Open && System.currentTimeMillis() - sourcesAt > 10 * 60_000) {
			sourcesAt = System.currentTimeMillis()
			sources.pull(mindPrefs.value)
			recomputeFacts()
		}
	}

	fun refreshSoon(): Job = scope.launch { refresh() }

	private fun recomputeFacts() {
		if (state.value != KeyState.Open) return
		facts.value = runCatching { sources.facts(mindPrefs.value) }.getOrDefault(emptyMap())
	}

	// ── headaches (`health` › `h:<ms>`, the fields Health writes) ─────────
	fun logHeadache(strength: Int, where: List<String>, taken: List<String>) {
		val now = System.currentTimeMillis()
		val today = LocalDate.now(ZoneId.systemDefault()).toString()
		val ml = sources.healthRecords.all().filter { (id, f) -> id.startsWith("day:") && f["date"].str == today }.values.sumOf { it["ml"].long }.toInt()
		val screen = sources.screenRecords.all().values.filter { it["day"].str == today }.sumOf { it["seconds"].long }
		sources.healthRecords.put("h:$now", mapOf(
			"id" to "h:$now", "at" to now, "date" to today, "device" to (android.os.Build.MODEL ?: "Phone"), "strength" to strength, "where" to where, "taken" to taken,
			"ml" to ml.takeIf { it > 0 }, "screen" to screen.takeIf { it > 0 }, "sinceMove" to null, "hPa" to null, "change3h" to null,
		))
		scope.launch { runCatching { sources.healthRecords.flush() } }
	}

	fun editHeadache(h: Headache, strength: Int, where: List<String>, taken: List<String>) {
		sources.healthRecords.put(h.id, mapOf("strength" to strength, "where" to where, "taken" to taken))
		scope.launch { runCatching { sources.healthRecords.flush() } }
	}

	fun deleteHeadache(h: Headache) {
		sources.healthRecords.delete(h.id)
		scope.launch { runCatching { sources.healthRecords.flush() } }
	}

	// ── notes (`notes`, the text as an Automerge document as on the PCs) ──
	private suspend fun recomputeNotes() {
		val all = noteRecords.all().filter { !it.value["_deleted"].bool }
		for ((id, fields) in all) if (fields["_text"].bool && !noteRecords.hasDoc(id)) runCatching { noteRecords.ensureText(id) }
		notes.value = all.map { (id, f) -> Note(id, f["title"].str, noteRecords.text(id) ?: "", f["pinned"].str != "false", f["order"].long) }
			.sortedWith(compareBy({ !it.pinned }, { it.order }, { it.id }))
	}

	fun newNoteId(): String = "${System.currentTimeMillis()}-${SecureRandom().nextInt(100_000)}"

	/** A note's title and body as typed; a new one goes to the end, on the PCs' desktop like the ones made there. */
	suspend fun saveNote(id: String, title: String, body: String) {
		val old = noteRecords.get(id)
		if (old == null) {
			if (title.isBlank() && body.isBlank()) return
			val order = (noteRecords.all().values.maxOfOrNull { it["order"].long } ?: -1) + 1
			noteRecords.put(id, mapOf("title" to title.trim(), "pinned" to true, "order" to order, "_text" to true), send = false)
		} else if (old["title"].str != title.trim()) noteRecords.put(id, mapOf("title" to title.trim()), send = false)
		if (old != null && old["_text"].bool && !noteRecords.hasDoc(id)) runCatching { noteRecords.ensureText(id) }
		// the body only onto its document (one made here anew would double it when they meet)
		if (old == null || !old["_text"].bool || noteRecords.hasDoc(id)) {
			if ((noteRecords.text(id) ?: "") != body || old == null) noteRecords.setText(id, body)
			if (old != null && !old["_text"].bool) noteRecords.put(id, mapOf("_text" to true), send = false)
		}
		runCatching { noteRecords.flush() }
		recomputeNotes()
	}

	suspend fun deleteNote(id: String) {
		if (noteRecords.get(id) == null) return
		noteRecords.delete(id)
		recomputeNotes()
	}

	// ── settings kept on this phone ───────────────────────────────────────
	var lockAfter: Int
		get() = prefs.getInt("lockAfter", 30)
		set(value) = prefs.edit().putInt("lockAfter", value).apply()

	fun reminder(slot: Slot): String = prefs.getString("time-${slot.name}", if (slot == Slot.Morning) "08:30" else "21:30")!!
	fun reminderOn(slot: Slot): Boolean = prefs.getBoolean("on-${slot.name}", true)
	fun setReminder(slot: Slot, time: String, on: Boolean) = prefs.edit().putString("time-${slot.name}", time).putBoolean("on-${slot.name}", on).apply()
	fun doneToday(slot: Slot): Boolean = prefs.getString("done-${slot.name}", null) == LocalDate.now(ZoneId.systemDefault()).toString()

	companion object {
		fun hex(bytes: Int): String = ByteArray(bytes).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
	}
}
