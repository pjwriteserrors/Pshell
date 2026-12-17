package dev.pshell.skin.data

import android.content.Context
import android.content.SharedPreferences
import dev.pshell.lib.core.get
import dev.pshell.lib.link.CoreConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.security.SecureRandom
import java.time.LocalDate

/** One slot of one day: what it holds and how much of it was used. */
data class SlotState(val ids: List<String>, val done: Int, val marks: Map<String, String>) {
	val total get() = ids.size
	val full get() = ids.isNotEmpty() && done == ids.size
}

/**
 * Skin's data: the records of `skin` (this member's, on pcore and in a file
 * here, so the app works without pcore) and, read only, the training plan of
 * Health (`training` › `plan.split`) for the sport days.
 */
@OptIn(FlowPreview::class)
class Repo(private val context: Context, val core: CoreConnection, val scope: CoroutineScope) {
	val prefs: SharedPreferences = context.getSharedPreferences("skin-app", Context.MODE_PRIVATE)
	private val node: String = prefs.getString("node", null) ?: ("phone-" + hex(8)).also { prefs.edit().putString("node", it).apply() }
	val records = Records(File(context.filesDir, "sync"), CoreRemote(core.api, "skin") { ready() }, node, "skin")
	private val training = Records(File(context.filesDir, "health"), CoreRemote(core.api, "training") { ready() }, node, "training")
	/** the household's AI requests: a PC of a member with Claude Code answers `sk:` (scripts/sync/skinai.py) */
	private val ai = Records(File(context.filesDir, "ai"), CoreRemote(core.api, "ai", scope = "household") { ready() }, node, "ai")
	/** product id → waiting | working | failed: <why> */
	val rating = MutableStateFlow<Map<String, String>>(emptyMap())

	val products = MutableStateFlow<Map<String, Product>>(emptyMap())
	val routine = MutableStateFlow(Routine())
	val days = MutableStateFlow<Map<LocalDate, DayLog>>(emptyMap())
	val reminders = MutableStateFlow<List<Reminder>>(emptyList())
	val profile = MutableStateFlow(Profile())
	val settings = MutableStateFlow(Settings())
	/** weekdays (Monday 0) with training in Health's plan */
	val sport = MutableStateFlow<Set<Int>>(emptySet())
	val message = MutableStateFlow<String?>(null)

	/** widgets and alarms follow every change (set by App) */
	var changed: () -> Unit = {}

	init {
		decode()
		readSport()
		scope.launch { records.version.debounce(60).collect { decode(); changed() } }
		scope.launch { training.version.debounce(200).collect { readSport() } }
		scope.launch { ai.version.debounce(100).collect { takeRatings() } }
	}

	fun say(text: String) { message.value = text }

	private suspend fun ready() {
		if (core.where.value.base == null) withTimeoutOrNull(8000) { core.where.first { it.base != null } }
	}

	private fun decode() {
		val all = records.all()
		val ps = HashMap<String, Product>()
		val ds = HashMap<LocalDate, DayLog>()
		val rs = ArrayList<Reminder>()
		for ((id, o) in all) when {
			id.startsWith("p:") -> ps[id.removePrefix("p:")] = Product.of(id.removePrefix("p:"), o)
			id.startsWith("d:") -> DayLog.of(o)?.let { ds[it.date] = it }
			id.startsWith("r:") -> Reminder.of(id.removePrefix("r:"), o)?.let(rs::add)
		}
		products.value = ps
		days.value = ds
		reminders.value = rs.sortedWith(compareBy({ it.date }, { it.time }))
		routine.value = Routine.of(all["routine"])
		profile.value = Profile.of(all["profile"])
		settings.value = Settings.of(all["settings"])
	}

	private fun readSport() {
		val split = training.get("plan")?.get("split") as? JsonObject
		val keys = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
		sport.value = split?.keys?.mapNotNull { k -> keys.indexOf(k).takeIf { it >= 0 } }?.toSet().orEmpty()
	}

	// ── reading ───────────────────────────────────────────────────────────
	fun today(): LocalDate = LocalDate.now()

	fun day(date: LocalDate): DayLog = days.value[date] ?: DayLog(date)

	fun slot(slot: Slot, date: LocalDate = today()): SlotState {
		val log = days.value[date]
		val ids = Planner.scheduled(slot, date, routine.value, products.value, log, today())
		val marks = log?.of(slot).orEmpty()
		return SlotState(ids, ids.count { marks[it] == "d" }, marks)
	}

	/** days in a row with morning and evening done (today counts once it is) */
	fun streak(): Int {
		val t = today()
		var n = 0
		var d = t.minusDays(1)
		while (n < 400) {
			if (days.value[d] == null) break
			if (slot(Slot.Am, d).full && slot(Slot.Pm, d).full) n++ else break
			d = d.minusDays(1)
		}
		if (slot(Slot.Am, t).full && slot(Slot.Pm, t).full) n++
		return n
	}

	/** uses a week over the last four weeks */
	fun perWeek(id: String): Double {
		val t = today()
		val n = (0 until 28).count { i -> days.value[t.minusDays(i.toLong())]?.let { log -> Slot.entries.any { log.of(it)[id] == "d" } } == true }
		return n / 4.0
	}

	private var planKey: Any? = null
	private var planValue: Planner.ShowerPlan? = null

	fun showerPlan(): Planner.ShowerPlan? {
		val s = settings.value
		if (!s.plan) return null
		val t = today()
		val showered = days.value.values.filter { it.shower && !it.date.isBefore(t.minusDays(60)) }.map { it.date }.toSet()
		val sp = if (s.sportFromHealth) sport.value else emptySet()
		val k = listOf(t, showered, s.per, sp)
		if (k == planKey) return planValue
		planKey = k
		planValue = Planner.showers(t, showered, s.per, sp)
		return planValue
	}

	fun planned(date: LocalDate): Boolean = showerPlan()?.days?.contains(date) == true

	fun conflicts(): List<Conflict> = Planner.conflicts(routine.value, products.value)

	fun dueSlot(): Slot {
		val h = java.time.LocalTime.now().hour
		if (h < 12 && !slot(Slot.Am).full) return Slot.Am
		if (day(today()).shower && !slot(Slot.Sh).full && h < 21) return Slot.Sh
		return Slot.Pm
	}

	fun check(p: Product): Check = dev.pshell.skin.data.check(p, products.value.values.toList(), profile.value)

	// ── writing ───────────────────────────────────────────────────────────
	private fun put(id: String, fields: Map<String, Any?>) {
		records.put(id, fields)
		decode()
		changed()
		flushSoon()
	}

	private fun putDay(log: DayLog) = put("d:${log.date}", log.fields())

	fun tick(slot: Slot, id: String, date: LocalDate = today()) {
		val log = day(date)
		val marks = log.of(slot).toMutableMap()
		if (marks[id] == "d") marks.remove(id) else marks[id] = "d"
		putDay(log.copy(marks = log.marks + (slot to marks)))
	}

	/** done → skipped → nothing → done */
	fun cycle(slot: Slot, id: String, date: LocalDate = today()) {
		val log = day(date)
		val marks = log.of(slot).toMutableMap()
		when (marks[id]) {
			"d" -> marks[id] = "s"
			"s" -> marks.remove(id)
			else -> marks[id] = "d"
		}
		putDay(log.copy(marks = log.marks + (slot to marks)))
	}

	fun markAll(slot: Slot, mark: String, date: LocalDate = today()) {
		val log = day(date)
		val ids = slot(slot, date).ids
		putDay(log.copy(marks = log.marks + (slot to log.of(slot) + ids.associateWith { mark })))
	}

	fun setWhy(slot: Slot, why: String?, date: LocalDate = today()) {
		val log = day(date)
		putDay(log.copy(why = if (why == null) log.why - slot else log.why + (slot to why)))
	}

	fun setShower(on: Boolean, date: LocalDate = today()) {
		val log = day(date)
		putDay(log.copy(shower = on, marks = if (on) log.marks else log.marks - Slot.Sh))
	}

	fun saveProduct(p: Product) = put("p:${p.id}", p.fields())

	fun newId(): String = hex(6)

	fun deleteProduct(id: String) {
		val r = routine.value
		val cleaned = Routine(Slot.entries.associateWith { s -> r[s].filter { it.p != id } })
		if (cleaned != r) records.put("routine", cleaned.fields())
		records.delete("p:$id")
		decode()
		changed()
		flushSoon()
	}

	fun setStatus(id: String, status: Status) {
		val p = products.value[id] ?: return
		var next = p.copy(status = status)
		if (status == Status.Mine && p.status == Status.Wish) next = next.copy(opened = today(), left = 100)
		if (status == Status.Used) {
			next = next.copy(left = 0)
			saveRoutine(Routine(Slot.entries.associateWith { s -> routine.value[s].filter { it.p != id } }))
		}
		saveProduct(next)
	}

	fun saveRoutine(r: Routine) = put("routine", r.fields())

	fun addStep(slot: Slot, id: String) {
		val r = routine.value
		if (r[slot].any { it.p == id }) return
		val p = products.value[id] ?: return
		val days = when {
			p.task || p.rec >= 7 -> ALL_DAYS
			"retinoid" in p.tags -> setOf(1, 3, 5)
			else -> listOf(0, 2, 4, 6).take(maxOf(1, p.rec)).toSet()
		}
		val list = r[slot].toMutableList()
		val ps = products.value
		// before the cream and the SPF, so the order stays thin to thick
		val at = if (p.task) list.size else list.indexOfFirst { s -> ps[s.p]?.let { it.cat == "spf" || it.task || Regex("(?i)cream|creme|balm").containsMatchIn(it.name) } == true }
		list.add(if (at < 0) list.size else at, Step(id, days))
		saveRoutine(r.with(slot, list))
	}

	fun removeStep(slot: Slot, id: String) {
		val r = routine.value
		saveRoutine(r.with(slot, r[slot].filter { it.p != id }))
	}

	fun setDays(slot: Slot, id: String, days: Set<Int>) {
		val r = routine.value
		saveRoutine(r.with(slot, r[slot].map { if (it.p == id) it.copy(days = days) else it }))
	}

	fun move(slot: Slot, id: String, by: Int) {
		val list = routine.value[slot].toMutableList()
		val i = list.indexOfFirst { it.p == id }
		val j = i + by
		if (i < 0 || j !in list.indices) return
		val s = list.removeAt(i)
		list.add(j, s)
		saveRoutine(routine.value.with(slot, list))
	}

	fun addTask(slot: Slot, name: String, icon: String) {
		val existing = products.value.values.firstOrNull { it.task && it.name.equals(name, true) }
		val id = existing?.id ?: newId().also { saveProduct(Product(it, name, task = true, icon = icon, added = System.currentTimeMillis())) }
		addStep(slot, id)
	}

	fun saveReminder(r: Reminder) = put("r:${r.id}", r.fields())

	fun deleteReminder(id: String) {
		records.delete("r:$id")
		decode()
		changed()
		flushSoon()
	}

	fun reminderDone(id: String) {
		val r = reminders.value.firstOrNull { it.id == id } ?: return
		val t = today()
		val log = day(t)
		putDay(log.copy(done = log.done + (r.name to r.icon)))
		if (r.repeat == Repeat.Once) deleteReminder(id) else saveReminder(r.copy(date = r.next(t)))
	}

	fun saveProfile(p: Profile) = put("profile", p.fields())

	fun toggleAvoid(name: String) {
		val p = profile.value
		saveProfile(p.copy(avoid = if (p.avoid.any { it.equals(name, true) }) p.avoid.filterNot { it.equals(name, true) } else p.avoid + name))
	}

	fun saveSettings(s: Settings) = put("settings", s.fields())

	// ── the online rating by Claude on a household PC ─────────────────────
	fun requestRating(p: Product) {
		ai.put("sk:${p.id}", mapOf(
			"kind" to "skin_rate", "state" to "waiting", "at" to System.currentTimeMillis(), "error" to "", "result" to null, "pc" to null, "claimed" to null,
			"input" to mapOf("name" to p.name, "brand" to p.brand, "size" to p.size, "price" to p.price, "ings" to p.ings.take(150)),
		))
		takeRatings()
		watching?.cancel()
		watching = scope.launch {
			runCatching { ai.flush() }
			// answered within minutes when a PC is on; looked at until then (or the app goes)
			repeat(60) {
				delay(15_000)
				runCatching { ai.pull() }
				if (rating.value.values.none { it == "waiting" || it == "working" }) return@launch
			}
		}
	}

	private var watching: Job? = null

	/** done requests go into their product and away; the others are shown */
	private fun takeRatings() {
		val states = HashMap<String, String>()
		for ((id, o) in ai.all()) {
			if (!id.startsWith("sk:")) continue
			val pid = id.removePrefix("sk:")
			val p = products.value[pid]
			when (val state = (o["state"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()) {
				"done" -> {
					val r = o["result"] as? JsonObject
					val q = (r?.get("quality") as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull()
					val f = (r?.get("formula") as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull()
					val pr = (r?.get("price") as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull()
					val notes = (r?.get("notes") as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty()
					if (p != null && q != null && f != null) saveProduct(p.copy(online = listOf(q, f, pr), onlineNotes = notes))
					ai.delete(id)
					scope.launch { runCatching { ai.flush() } }
				}
				"failed" -> states[pid] = "failed: " + (o["error"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
				"waiting", "working" -> states[pid] = state
			}
		}
		rating.value = states
	}

	// ── sync ──────────────────────────────────────────────────────────────
	private var flushing: Job? = null

	private fun flushSoon() {
		flushing?.cancel()
		flushing = scope.launch {
			delay(400)
			runCatching { records.flush() }
		}
	}

	suspend fun refresh() {
		runCatching { records.flush() }
		runCatching { records.pull() }
		runCatching { training.pull() }
		runCatching { ai.flush() }
		runCatching { ai.pull() }
	}

	fun refreshSoon(): Job = scope.launch { refresh() }

	companion object {
		fun hex(bytes: Int): String = ByteArray(bytes).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
	}
}
