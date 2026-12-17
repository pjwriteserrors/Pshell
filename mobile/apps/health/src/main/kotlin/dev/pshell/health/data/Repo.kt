package dev.pshell.health.data

import dev.pshell.lib.ui.tr
import android.content.Context
import android.os.Build
import dev.pshell.health.watch.Link
import dev.pshell.health.watch.Prefs
import dev.pshell.lib.core.get
import dev.pshell.lib.core.long
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.link.PcState
import dev.pshell.zepp.HealthStore
import dev.pshell.zepp.importGadgetbridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom

/**
 * Everything the screens show: the watch's days and nights (fetched here, by a
 * PC, or through sync), water, breaks and headaches (sync `health`, a PC's
 * breaks topic live), screen time (sync `screentime`), and what the user does
 * (a glass, a headache) – docs/health-app.md.
 */
class Repo(private val context: Context, val core: CoreConnection, val prefs: Prefs, val scope: CoroutineScope) {
	val node: String = prefs.raw.getString("node", null) ?: ("phone-" + hex(8)).also { prefs.raw.edit().putString("node", it).apply() }
	val deviceName: String = (Build.MODEL ?: "Phone").ifBlank { "Phone" }
	private val dir = File(context.filesDir, "sync")
	val health = Records(dir, CoreRemote(core.api, "health") { ready() }, node, "health")
	val screentime = Records(dir, CoreRemote(core.api, "screentime") { ready() }, node, "screentime")
	/** the workout planner's: the user's own, and the household's dishes and ingredients */
	val training = Records(dir, CoreRemote(core.api, "training") { ready() }, node, "training")
	val food = Records(dir, CoreRemote(core.api, "food", scope = "household") { ready() }, node, "food")
	val train = Training(context, this)
	/** progress photos (files, NAS) and the body reminders */
	val progress = Progress(context, this)
	val store: HealthStore get() = Link.store(context)
	/** the store is the link's too, which works on the main thread: changed there only */
	private suspend fun <T> onStore(block: () -> T): T = withContext(Dispatchers.Main) { block() }

	/** bumped whenever something shown changed */
	val version = MutableStateFlow(0)
	val message = MutableStateFlow<String?>(null)
	/** the PCs' breaks topics, by PC id, while somebody looks */
	val live = MutableStateFlow<Map<String, Live>>(emptyMap())

	init {
		scope.launch { health.version.collect { bump() } }
		scope.launch { screentime.version.collect { bump() } }
		scope.launch { training.version.collect { bump() } }
		scope.launch { food.version.collect { bump() } }
	}

	fun bump() {
		version.value += 1
	}

	fun say(text: String) {
		message.value = text
	}

	private suspend fun ready() {
		if (core.where.value.base == null) withTimeoutOrNull(8000) { core.where.first { it.base != null } }
	}

	// ── pcore and the PCs ──────────────────────────────────────────────────
	suspend fun refresh() {
		runCatching { health.flush() }
		runCatching { health.pull() }
		runCatching { screentime.pull() }
		train.sync()
		runCatching { progress.schedule() }
		takeSynced()
		// what a PC fetched itself (its amazfit plugin) and the face handed over
		for (pc in core.pcs.value.filter { it.linked }) runCatching {
			val view = core.call(pc.id, "health", "get") ?: return@runCatching
			onStore { store.merge(JSONObject(view.toString())); store.save() }
		}
		bump()
	}

	fun refreshSoon(): Job = scope.launch { refresh() }

	/** The watch's days and nights others put into sync. */
	private suspend fun takeSynced() = onStore {
		var changed = false
		for ((id, fields) in health.all()) {
			if (id.startsWith("wd:")) changed = store.takeDay(JSONObject(fields.toString())) || changed
			else if (id.startsWith("wn:")) changed = store.takeNight(JSONObject(fields.toString())) || changed
			else if (id.startsWith("wo:")) changed = store.takeWorkout(JSONObject(fields.toString())) || changed
		}
		if (changed) store.save()
	}

	/** After a fetch: into sync and on to the PCs (their >watch and history). */
	fun built(days: List<JSONObject>, nights: List<JSONObject>, workouts: List<JSONObject> = emptyList()) {
		if (days.isEmpty() && nights.isEmpty() && workouts.isEmpty()) return
		bump()
		scope.launch {
			for (day in days) health.put("wd:${day.getString("date")}", parseJson(day.toString()) as JsonObject)
			for (night in nights) health.put("wn:${night.getString("date")}", parseJson(night.toString()) as JsonObject)
			for (workout in workouts) health.put("wo:${workout.getLong("start")}", parseJson(workout.toString()) as JsonObject)
			runCatching { health.flush() }
			val args = JSONObject().put("days", org.json.JSONArray(days)).put("nights", org.json.JSONArray(nights)).put("workouts", org.json.JSONArray(workouts))
				.put("synced", System.currentTimeMillis() / 1000)
			Link.flow.value.battery?.let { args.put("battery", it) }
			val payload = parseJson(args.toString()) as JsonObject
			for (pc in core.pcs.value.filter { it.linked }) runCatching { core.call(pc.id, "health", "add", payload) }
		}
	}

	/** Gadgetbridge's database export (read only): its history into the store, sync and the PCs. */
	fun importGadgetbridge(file: File) = scope.launch {
		val (days, nights, workouts) = runCatching {
			withContext(Dispatchers.IO) {
				val raw = HealthStore(null)
				val dates = raw.importGadgetbridge(file.path)
				Triple(raw, dates, Unit)
			}.let { (raw, dates, _) ->
				onStore {
					val built = raw.build(dates)
					built.first.forEach { store.takeDay(it) }
					built.second.forEach { store.takeNight(it) }
					built.third.forEach { store.takeWorkout(it) }
					store.save()
					built
				}
			}
		}.getOrElse {
			say(tr("Could not read it"))
			return@launch
		}
		file.delete()
		say(tr("%1\$d days, %2\$d nights and %3\$d workouts from Gadgetbridge", days.size, nights.size, workouts.size))
		built(days, nights, workouts)
	}

	fun watchReady() {
		bump()
	}

	/** The PCs hear whether this phone owns the watch and is in use: their amazfit plugin stands back then (one path). */
	fun tellPcs(owner: Boolean, inUse: Boolean) {
		val args = JsonObject(mapOf("owner" to JsonPrimitive(owner), "inUse" to JsonPrimitive(inUse)))
		for (pc in core.pcs.value.filter { it.linked }) runCatching { core.send(pc.id, "health", "phone", args) }
	}

	fun tellPcsAsync(owner: Boolean, inUse: Boolean) = scope.launch { tellPcs(owner, inUse) }

	/** the PC whose breaks are shown: the first linked one that has a topic */
	fun livePc(): Live? = fresh().maxByOrNull { it.at }

	/** what the PCs said lately (a widget's one-off read goes stale) */
	private fun fresh(): List<Live> = live.value.values.filter { System.currentTimeMillis() - it.at < 20 * 60_000L }

	fun takeLive(pc: PcState, data: kotlinx.serialization.json.JsonElement?) {
		val next = HashMap(live.value)
		val parsed = Live.of(pc.id, pc.name, data, System.currentTimeMillis())
		if (parsed == null) next.remove(pc.id) else next[pc.id] = parsed
		live.value = next
		bump()
	}

	fun dropLive(pc: String) {
		if (pc !in live.value) return
		live.value = live.value - pc
		bump()
	}

	// ── what is shown ──────────────────────────────────────────────────────
	fun today(): String = Format.today()

	fun nights(): List<Night> = store.nights.values.map(Night::of)

	fun days(): List<WatchDay> = store.days.values.map(WatchDay::of)

	fun night(date: String): Night? = store.nights[date]?.let(Night::of)

	fun day(date: String): WatchDay? = store.days[date]?.let(WatchDay::of)

	fun waterDays(): List<WaterDay> = health.all().filterKeys { it.startsWith("day:") }.values.mapNotNull(WaterDay::of)

	fun headaches(): List<Headache> = health.all().filterKeys { it.startsWith("h:") }.mapNotNull { (id, f) -> Headache.of(id, f) }.sortedBy { it.at }

	/** seconds on screens by date, all devices (sync `screentime`) */
	fun screenByDate(): Map<String, Long> = screentime.all().values.groupBy { it["day"].str }.filterKeys { it.isNotEmpty() }.mapValues { (_, list) -> list.sumOf { it["seconds"].long } }

	private fun mine(date: String) = "day:$node:$date"

	/** today's water: every device's count, a linked PC's live one in place of its record */
	fun waterToday(): Int {
		val today = today()
		val liveNow = fresh()
		val records = waterDays().filter { it.date == today && liveNow.none { l -> l.pcName.equals(it.device, ignoreCase = true) } }
		return records.sumOf { it.ml } + liveNow.sumOf { it.ml }
	}

	fun glassesToday(): Int {
		val today = today()
		val liveNow = fresh()
		return waterDays().filter { it.date == today && liveNow.none { l -> l.pcName.equals(it.device, ignoreCase = true) } }.sumOf { it.glasses } + liveNow.sumOf { it.glasses }
	}

	fun goal(): Int = livePc()?.goal ?: prefs.goal.value.toIntOrNull() ?: 1500

	/** water of a date, all devices */
	fun water(date: String): Int = if (date == today()) waterToday() else waterDays().filter { it.date == date }.sumOf { it.ml }

	fun screenToday(): Long = maxOf(screenByDate()[today()] ?: 0L, livePc()?.screen ?: 0L)

	fun breaksToday(): Int = livePc()?.taken ?: waterDays().filter { it.date == today() }.sumOf { it.breaks }

	/** Everything known about each date, for Insights. */
	fun facts(): Map<String, Facts> {
		val water = waterDays().groupBy { it.date }
		val screens = screenByDate()
		val hurt = headaches().map { it.date }.toSet()
		val dates = (water.keys + screens.keys + hurt + store.nights.keys + store.days.keys).toSortedSet()
		return dates.associateWith { date ->
			val w = water[date].orEmpty()
			Facts(
				date, date in hurt,
				sleep = store.nights[date]?.optInt("total")?.takeIf { it > 0 },
				water = w.takeIf { it.isNotEmpty() }?.sumOf { it.ml },
				screen = screens[date] ?: w.maxOfOrNull { it.screen }?.takeIf { it > 0 },
				breaks = w.takeIf { it.isNotEmpty() }?.sumOf { it.breaks },
				stress = store.days[date]?.optInt("stressDay")?.takeIf { it > 0 },
				swing = w.mapNotNull { it.swing }.maxOrNull(),
			)
		}
	}

	// ── water ──────────────────────────────────────────────────────────────
	private suspend fun onPc(action: String, args: Map<String, Any?> = emptyMap()): Boolean {
		val pc = livePc() ?: return false
		return try {
			core.call(pc.pc, "breaks", action, json(args) as JsonObject)
			true
		} catch (error: LinkError) {
			say(error.message ?: tr("The PC is not reachable"))
			true
		}
	}

	/** A glass: on the PC when one counts (its reminders start again), else here. */
	fun glass(ml: Int = 250) = scope.launch {
		if (onPc("glass")) return@launch
		addMine(ml, 1)
	}

	fun undoGlass() = scope.launch {
		if (onPc("removeGlass")) return@launch
		addMine(-250, -1)
	}

	fun refill() = scope.launch { onPc("refill") }

	fun bottleSize(ml: Int) = scope.launch { onPc("bottleSize", mapOf("ml" to ml)) }

	fun eyeRest() = scope.launch { onPc("eyeRest") }

	fun took() = scope.launch { onPc("took") }

	private suspend fun addMine(ml: Int, glasses: Int) {
		val id = mine(today())
		val old = health.get(id)
		val nowMl = maxOf(0, old?.let { it["ml"] }.long.toInt() + ml)
		val nowGlasses = maxOf(0, old?.let { it["glasses"] }.long.toInt() + glasses)
		health.put(id, mapOf("device" to deviceName, "kind" to "phone", "date" to today(), "ml" to nowMl, "glasses" to nowGlasses))
		runCatching { health.flush() }
	}

	// ── headaches ──────────────────────────────────────────────────────────
	/** what the moment looks like: water, screen, the time since the last break, the pressure */
	fun snapshot(): Headache {
		val now = System.currentTimeMillis()
		val pc = livePc()
		return Headache("h:$now", now, today(), deviceName, 0, emptyList(), emptyList(), waterToday(), screenToday(),
			pc?.let { (it.moveSince / 60).toInt() }, pc?.hPa, pc?.change3h)
	}

	fun logHeadache(strength: Int, where: List<String>, taken: List<String>, at: Headache = snapshot()) = scope.launch {
		health.put(at.id, at.copy(strength = strength, where = where, taken = taken).fields())
		runCatching { health.flush() }
	}

	fun editHeadache(h: Headache, strength: Int, where: List<String>, taken: List<String>) = scope.launch {
		health.put(h.id, mapOf("strength" to strength, "where" to where, "taken" to taken))
		runCatching { health.flush() }
	}

	fun deleteHeadache(h: Headache) = scope.launch {
		health.delete(h.id)
		runCatching { health.flush() }
	}

	companion object {
		private val random = SecureRandom()
		fun hex(bytes: Int) = ByteArray(bytes).also(random::nextBytes).joinToString("") { "%02x".format(it) }
	}
}
