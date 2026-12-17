package dev.pshell.smarthome.data

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

// The washing machine of Home Assistant's hOn integration (pcore washer.py,
// the portal's web/js/views/washer.js): its entities by short key, the
// programs folded into families, the setup of the next run, presets, runs.

// ── entities by short key (washer.py and vacuum.py both send them so) ─────
/** One entity of a device: `{id, s, a, c, t, off?}`. */
data class DevEntity(val id: String, val s: String?, val a: JsonObject, val category: String?, val off: Boolean) {
	val live: Boolean get() = !off && s != null && s != "unavailable" && s != "unknown"
	val number: Double? get() = s?.toDoubleOrNull()
	val options: List<String> get() = a["options"].list.map { it.str }
	val unit: String get() = a["unit_of_measurement"].str

	/** a change of event `hass` (no id there) */
	fun merged(json: JsonElement?): DevEntity = DevEntity(
		id, if (json is JsonObject && "s" in json) stateOf(json["s"]) else s, json["a"] as? JsonObject ?: a,
		if (json is JsonObject && "c" in json) json["c"].str.ifEmpty { null } else category, json["off"].let { it is JsonPrimitive && it.content == "true" },
	)

	companion object {
		fun stateOf(json: JsonElement?): String? = (json as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

		fun of(json: JsonElement?) = DevEntity(
			json["id"].str, stateOf(json["s"]), json["a"] as? JsonObject ?: JsonObject(emptyMap()), json["c"].str.ifEmpty { null },
			json["off"].let { it is JsonPrimitive && it.content == "true" },
		)
	}
}

/** A device's entities: short key (`select.suction_level`, `vacuum`) → entity. */
class DevEntities(val byKey: Map<String, DevEntity>) {
	private val keyOf: Map<String, String> = byKey.entries.associate { it.value.id to it.key }

	operator fun get(key: String?): DevEntity? = key?.let { byKey[it] }
	fun st(key: String?): String? = this[key]?.s
	fun has(key: String?): Boolean = this[key]?.off == false
	fun live(key: String?): Boolean = this[key]?.live == true
	fun num(key: String?): Double? = this[key]?.number
	fun at(key: String?): JsonObject = this[key]?.a ?: JsonObject(emptyMap())
	fun on(key: String?): Boolean = st(key) == "on"
	fun keyOf(entityId: String): String? = keyOf[entityId]

	/** Event `hass`'s `{states: {entity_id: …}}` on these; null when none of them changed. */
	fun merge(states: JsonElement?): DevEntities? {
		val changes = (states as? JsonObject) ?: return null
		var next: HashMap<String, DevEntity>? = null
		for ((entityId, value) in changes) {
			val key = keyOf[entityId] ?: continue
			val map = next ?: HashMap(byKey).also { next = it }
			map[key] = map.getValue(key).merged(value)
		}
		return next?.let { DevEntities(it) }
	}

	/** one entity set to a value here at once (Home Assistant's answer follows as event) */
	fun with(key: String, state: String): DevEntities {
		val entity = byKey[key] ?: return this
		return DevEntities(byKey + (key to entity.copy(s = state)))
	}

	companion object {
		val Empty = DevEntities(emptyMap())
		fun of(json: JsonElement?) = DevEntities((json as? JsonObject).orEmpty().mapValues { (_, value) -> DevEntity.of(value) })
	}
}

// ── programs: hOn's keys → families with steam and length variants ─────────
data class WasherFamily(
	val id: String, val name: String, val cat: String, val icon: String,
	/** length + `|s` for steam → the program key */
	val keys: Map<String, String>, val lens: List<String>, val steam: Boolean,
) {
	/** the name in the language in use */
	val label: String get() = tr(name)

	val firstKey: String get() = keys[lens.firstOrNull() ?: ""] ?: keys.values.first()
}

data class ProgramKey(val fam: String, val len: String, val steam: Boolean)

class WasherPrograms(val fams: Map<String, WasherFamily>, val keys: Map<String, ProgramKey>) {
	fun familyOf(key: String?): WasherFamily? = keys[key]?.let { fams[it.fam] }

	fun nameOf(key: String?): String {
		val k = keys[key] ?: return key?.replace(Regex("^iot_wash_|^iot_"), "")?.let(::sentenceCase).orEmpty()
		val family = fams[k.fam] ?: return ""
		return tr(family.name) + if (k.len.isEmpty()) "" else " " + washerLen(k.len)
	}

	/** the program key for a family, a length and steam */
	fun keyFor(fam: String, len: String, steam: Boolean): String? {
		val f = fams[fam] ?: return null
		return (if (steam) f.keys["$len|s"] else null) ?: f.keys[len] ?: f.keys["$len|s"] ?: f.keys.values.firstOrNull()
	}

	fun steamOk(fam: String, len: String) = fams[fam]?.keys?.containsKey("$len|s") == true

	companion object {
		val Empty = WasherPrograms(emptyMap(), emptyMap())

		fun of(options: List<String>): WasherPrograms {
			val fams = LinkedHashMap<String, MutableFamily>()
			val keys = LinkedHashMap<String, ProgramKey>()
			for (key in options) {
				val steam = key.endsWith("_steam")
				val b = key.replace(Regex("^iot_wash_"), "").replace(Regex("^iot_"), "").replace(Regex("_steam$"), "")
					.replace(Regex("_new_energy_label$"), "").replace("colored", "coloured")
				val m = Regex("^(.*?)_(\\d+|xl)$").find(b)
				val fam = if (m != null && !Regex("^(eco_40|refresh_14)").containsMatchIn(b)) m.groupValues[1] else b
				val len = if (m != null && fam != b) m.groupValues[2] else ""
				val f = fams.getOrPut(fam) {
					MutableFamily(fam, NAMES[fam] ?: sentenceCase(fam), RULES.firstOrNull { it.second.containsMatchIn(fam) }?.first ?: "everyday",
						ICONS.firstOrNull { it.first.containsMatchIn(fam) }?.second ?: "washing_machine")
				}
				if (len.isNotEmpty() && len !in f.lens) f.lens += len
				if (steam) f.steam = true
				// the plain one wins over a twin with the same name (colored / coloured)
				val slot = len + if (steam) "|s" else ""
				if (slot !in f.keys) f.keys[slot] = key
				keys[key] = ProgramKey(fam, len, steam)
			}
			return WasherPrograms(fams.mapValues { (_, f) ->
				WasherFamily(f.id, f.name, f.cat, f.icon, f.keys, f.lens.sortedWith(compareBy<String>({ it == "xl" }, { it.toIntOrNull() ?: 0 })), f.steam)
			}, keys)
		}

		private class MutableFamily(val id: String, val name: String, val cat: String, val icon: String) {
			val keys = LinkedHashMap<String, String>()
			val lens = ArrayList<String>()
			var steam = false
		}

		private val NAMES = mapOf(
			"100_custom_wash" to "Custom wash", "20_degrees" to "20° wash", "eco_40_60" to "Eco 40–60", "all_in_one" to "All in one", "men_s_trousers" to "Trousers",
			"resistant_cotton" to "Cotton", "cotton" to "Cotton plus", "synthetic_and_coloured" to "Synthetics & colours", "night_and_day" to "Night & day",
			"refresh_14_min" to "Refresh", "checkup" to "Check-up", "quick_drum_cleaner" to "Drum clean", "pets_odours_stains_removal" to "Pet odours",
			"pets_hair_removal" to "Pet hair", "swimsuits_and_bikinis" to "Swimwear", "denim_jeans" to "Denim", "drain_spin" to "Drain & spin",
			"darks_and_coloured" to "Darks & colours", "mix_and_coloured" to "Mixed & colours", "ariel_clean_cycle" to "Ariel clean", "ariel_cold_cycle" to "Ariel cold",
			"ariel_fresh_cycle" to "Ariel fresh", "dash_clean_cycle" to "Dash clean", "dash_cold_cycle" to "Dash cold", "dash_fresh_cycle" to "Dash fresh",
			"masks_sanification" to "Mask sanitising", "baby_sanitizer" to "Baby sanitiser", "anti_mites" to "Anti-mites", "sport_anti_odor" to "Sport anti-odour",
			"coloured_anti_stain" to "Colours anti-stain", "handwash_wool" to "Hand wash & wool",
		)
		private val RULES = listOf(
			"steps" to Regex("^(rinse|spin|drain_spin|tumbling|autoclean|autocare|quick_drum_cleaner|checkup)$"),
			"quick" to Regex("rapid|refresh|^care$|fresh_care|masks_refresh|super_saving"),
			"hygiene" to Regex("hygiene|allerg|mites|baby|sanif|bleach|pets"),
			"stains" to Regex("stain|ariel|dash"),
			"sport" to Regex("fitness|sport|gym|technical|down_jackets|ski|diving|swim|trainers|backpacks|active_wash"),
			"home" to Regex("bed_linen|bathrobe|mats|cuddly|playsuits|trousers|denim|curtains|tablecloths"),
			"delicate" to Regex("delicate|handwash|wool|silk|cashmere|lingerie|soft_care|new_clothes|shirts"),
		)
		private val ICONS = listOf(
			"custom" to "tune_variant", "eco" to "leaf", "20_deg|cold" to "snowflake", "night" to "weather_night", "rapid|refresh" to "lightning_bolt",
			"care$|fresh_care" to "flower_outline", "wool|cashmere" to "sheep", "hand" to "hand_wash_outline", "baby" to "baby_face_outline",
			"bed_linen" to "bed_king_outline", "curtains" to "curtains", "shirts|trousers|tablecloths" to "hanger", "pets" to "paw",
			"trainers" to "shoe_sneaker", "ski|down_jackets|technical|backpacks" to "hiking", "swim|diving" to "swim", "gym|fitness" to "dumbbell",
			"sport|active" to "run", "mites|allerg" to "bacteria_outline", "masks" to "virus_outline", "hygiene|sanit|bleach" to "shield_check_outline",
			"ariel|dash" to "bottle_tonic_outline", "stain" to "spray_bottle", "silk|lingerie|delicate|soft" to "heart_outline", "cuddly|playsuits" to "emoticon_outline",
			"mats|bathrobe" to "layers_outline", "rinse" to "water_outline", "drain" to "water_percent", "^spin" to "sync", "tumbling" to "rotate_right",
			"drum|autoclean|autocare" to "broom", "checkup" to "check_circle", "intensive|all_in_one" to "fire", "white" to "star_outline",
			"dark" to "weather_night", "synthetic|mix" to "tshirt_v_outline", "cotton|colou?r|denim" to "tshirt_crew_outline",
		).map { Regex(it.first) to it.second }
	}
}

fun sentenceCase(text: String) = text.replace('_', ' ').replaceFirstChar { it.uppercaseChar() }

fun washerLen(len: String) = if (len == "xl") "XL" else "$len′"

// ── the machine ────────────────────────────────────────────────────────────
enum class WasherState(val label: String, val icon: String) {
	Off("Off", "power"), Ready("Ready", "check_circle_outline"), Running("Running", "play"), Paused("Paused", "pause"),
	Scheduled("Scheduled", "clock_outline"), Done("Done", "check_circle_outline"), Error("Error", "alert_circle_outline");

	/** it is busy with a run: the running view */
	val working: Boolean get() = this == Running || this == Paused || this == Scheduled
}

/** a finished run (washer.py runs_from), newest first */
data class WasherRun(val start: Long, val end: Long, val program: String, val phases: List<Int>, val temp: String?, val spin: Int?) {
	val minutes: Int get() = phases.sum()

	companion object {
		fun of(json: JsonElement?) = WasherRun(
			json["start"].num?.toLong() ?: 0, json["end"].num?.toLong() ?: 0, json["program"].str,
			json["phases"].list.map { it.num?.roundToInt() ?: 0 }.let { if (it.size >= 3) it.take(3) else it + List(3 - it.size) { 0 } },
			json["temp"].str.ifEmpty { null }, json["spin"].num?.toInt(),
		)
	}
}

/** One of the user's presets (`PUT …/washer/presets`). */
data class WasherPreset(
	val id: String, val name: String, val program: String, val temp: String, val spin: String, val soil: Int,
	val prewash: Int, val rinse: Int, val hygiene: Int, val anticrease: Int, val acquaplus: Int, val goodnight: Int,
) {
	fun json(): JsonObject = jsonOf(
		"id" to id, "name" to name, "program" to program, "temp" to temp, "spin" to spin, "soil" to soil, "prewash" to prewash,
		"rinse" to rinse, "hygiene" to hygiene, "anticrease" to anticrease, "acquaplus" to acquaplus, "goodnight" to goodnight,
	)

	/** what it sets, without its name (the portal's sig) */
	val sig: List<Any> get() = listOf(program, temp, spin, soil, prewash, rinse, hygiene, anticrease, acquaplus, goodnight)

	companion object {
		fun of(json: JsonElement?): WasherPreset {
			fun n(key: String) = json[key].num?.toInt() ?: 0
			return WasherPreset(
				json["id"].str, json["name"].str, json["program"].str, json["temp"].str, json["spin"].str, n("soil").coerceAtLeast(1),
				n("prewash"), n("rinse"), n("hygiene"), n("anticrease"), n("acquaplus"), n("goodnight"),
			)
		}

		fun body(presets: List<WasherPreset>): JsonObject = jsonOf("presets" to presets.map { it.json() })
	}
}

/** What is set up here for the next run (local until it starts). */
data class WasherSetup(
	val fam: String = "", val len: String = "", val steam: Boolean = false, val temp: String = "30", val spin: String = "1200",
	val soil: Int = 1, val delay: Int = 0, val prewash: Int = 0, val rinse: Int = 0, val hygiene: Int = 0, val anticrease: Int = 0,
	val acquaplus: Int = 0, val goodnight: Int = 0,
) {
	fun program(programs: WasherPrograms): String? = programs.keyFor(fam, len, steam)

	fun preset(programs: WasherPrograms, id: String, name: String) = WasherPreset(
		id, name, program(programs).orEmpty(), temp, spin, soil, prewash, rinse, hygiene, anticrease, acquaplus, goodnight,
	)

	/** the preset this setup is, if any */
	fun matching(programs: WasherPrograms, presets: List<WasherPreset>): WasherPreset? {
		val mine = preset(programs, "", "").sig
		return presets.firstOrNull { it.sig == mine }
	}

	/** `POST …/washer/start`: hOn's parameters (washer.py OPTIONS) */
	fun startBody(programs: WasherPrograms): JsonObject? {
		val program = program(programs) ?: return null
		val options = linkedMapOf<String, Any>(
			"temp" to (temp.toIntOrNull() ?: 0), "spinSpeed" to (spin.toIntOrNull() ?: 0), "dirtyLevel" to soil, "prewash" to prewash,
			"hygiene" to hygiene, "anticrease" to anticrease, "acquaplus" to acquaplus, "goodNight" to goodnight, "delayTime" to delay,
		)
		for (i in 1..3) options["extraRinse$i"] = if (rinse >= i) 1 else 0
		return jsonOf("program" to program, "options" to options)
	}

	companion object {
		/** a preset back into a setup; null when the machine has no such program any more */
		fun of(preset: WasherPreset, programs: WasherPrograms, delay: Int = 0): WasherSetup? {
			val k = programs.keys[preset.program] ?: return null
			return WasherSetup(
				k.fam, k.len, k.steam, preset.temp, preset.spin, preset.soil.coerceIn(1, 3), delay, preset.prewash, preset.rinse,
				preset.hygiene, preset.anticrease, preset.acquaplus, preset.goodnight,
			)
		}
	}
}

/** `GET /api/smarthome/nodes/<id>/washer` */
data class WasherInfo(
	val name: String, val roles: Map<String, String>, val entities: DevEntities, val presets: List<WasherPreset>, val runs: List<WasherRun>,
	val maker: String, val model: String,
) {
	val programs: WasherPrograms by lazy { WasherPrograms.of(entities.at(roles["program"])["options"].list.map { it.str }) }

	fun role(name: String): String? = roles[name]

	val state: WasherState
		get() {
			val power = entities.st("binary_sensor.status")
			val mode = entities.st(role("mode"))
			if (power == "off" || power == "unavailable" || mode == "unavailable") return WasherState.Off
			return when (mode) {
				"2" -> WasherState.Running
				"3" -> WasherState.Paused
				"4" -> WasherState.Scheduled
				"5" -> WasherState.Error
				"7" -> WasherState.Done
				else -> WasherState.Ready
			}
		}

	/** the remote start of the machine: null when it has no such sensor */
	val remote: Boolean? get() = role("remote")?.let { entities.st(it) == "on" }

	/** Start is refused: off, or its remote start is off */
	val locked: Boolean get() = state == WasherState.Off || remote == false

	val temps: List<String>
		get() = entities.at(role("temp"))["options"].list.map { it.str }.filter { it.toIntOrNull() != null }.sortedBy { it.toInt() }
			.ifEmpty { listOf("0", "20", "30", "40", "60", "90") }

	val spins: List<String>
		get() = entities.at(role("spin"))["options"].list.map { it.str }.filter { it.toIntOrNull() != null }.sortedBy { it.toInt() }
			.ifEmpty { listOf("0", "400", "800", "1200", "1600") }

	/** the phase now: 0 wash, 1 rinse, 2 spin */
	val phase: Int? get() = Washer.phaseKind(entities.st(role("phase")))

	val remaining: Double? get() = entities.num(role("remaining"))

	/** the program that runs (its key), null when none does */
	val runningProgram: String? get() = entities.st(role("name"))?.takeIf { it.isNotEmpty() && it != "No program" && it != "unknown" && it != "unavailable" }

	/** a meter of the machine by its unit (water in l, energy in kWh), the current run's before a total */
	fun meter(vararg units: String): DevEntity? {
		val all = entities.byKey.entries.filter { it.key.startsWith("sensor.") && it.value.live && it.value.unit.lowercase() in units.map { u -> u.lowercase() } }
		return (all.firstOrNull { "current" in it.key } ?: all.firstOrNull { "total" !in it.key } ?: all.firstOrNull())?.value
	}

	/** the device's own settings for "More": select, number, switch, button and helper (but not the three the setup uses) */
	val settings: List<Pair<String, DevEntity>>
		get() {
			val skip = setOf(role("program"), role("spin"), role("temp"))
			return entities.byKey.entries.filter { (key, entity) ->
				key !in skip && !entity.off && key.substringBefore('.') in setOf("select", "number", "switch", "button", "input_boolean") &&
					key != "input_boolean.notifications"
			}.map { it.key to it.value }.sortedBy { it.first.substringBefore('.') + it.first }
		}

	/** the setup the machine has now: its program and options */
	fun setupNow(): WasherSetup {
		val k = programs.keys[entities.st(role("program"))] ?: programs.keys.values.firstOrNull()
		val numOn = { key: String -> if ((entities.num(key) ?: 0.0) > 0) 1 else 0 }
		return WasherSetup(
			fam = k?.fam.orEmpty(), len = k?.len.orEmpty(), steam = k?.steam == true,
			temp = entities.st(role("temp"))?.takeIf { it in temps } ?: "30",
			spin = entities.st(role("spin"))?.takeIf { it in spins } ?: spins.firstOrNull { it == "1200" } ?: spins.last(),
			soil = (entities.num("number.dirtylevel")?.toInt() ?: 1).coerceIn(1, 3),
			prewash = numOn("number.prewash"), hygiene = numOn("number.hygiene"), anticrease = numOn("number.anticrease"),
			acquaplus = numOn("number.acquaplus"), goodnight = numOn("number.goodnight"),
			rinse = listOf("number.extrarinse1", "number.extrarinse2", "number.extrarinse3").count { numOn(it) == 1 },
		)
	}

	companion object {
		fun of(json: JsonElement?) = WasherInfo(
			json["node"]["view"]["name"].str.ifEmpty { tr("Washing machine") },
			(json["roles"] as? JsonObject).orEmpty().mapValues { it.value.str },
			DevEntities.of(json["entities"]),
			json["presets"].list.map(WasherPreset::of),
			json["runs"].list.map(WasherRun::of),
			json["node"]["view"]["manufacturer"].str, json["node"]["view"]["model"].str,
		)
	}
}

object Washer {
	private val WASH = setOf(1, 2, 14, 15, 16, 25, 26, 27, 9, 12, 13)
	private val RINSE = setOf(4, 5, 6, 17, 18)
	private val SPIN = setOf(3, 11)
	val PHASES = listOf("Wash", "Rinse", "Spin")

	/** hOn's prPhase → 0 wash, 1 rinse, 2 spin (washer.py phase_kind) */
	fun phaseKind(value: String?): Int? {
		val n = value?.toDoubleOrNull()?.toInt() ?: return null
		return when (n) {
			in WASH -> 0
			in RINSE -> 1
			in SPIN -> 2
			else -> null
		}
	}

	val CATS = listOf(
		"everyday" to "Everyday", "quick" to "Quick", "delicate" to "Delicate", "hygiene" to "Hygiene", "stains" to "Stains",
		"sport" to "Sport", "home" to "Home", "steps" to "Steps",
	)

	fun catLabel(cat: String) = CATS.firstOrNull { it.first == cat }?.second?.let { tr(it) } ?: sentenceCase(cat)

	// rough lengths where nothing better is known (the machine tells only once it runs)
	private val BASE_LEN = mapOf("everyday" to 118, "quick" to 30, "delicate" to 62, "hygiene" to 150, "stains" to 128, "sport" to 74, "home" to 112, "steps" to 18)
	private val STEP_LEN = mapOf(
		"rinse" to listOf(0, 14, 6), "spin" to listOf(0, 0, 12), "drain_spin" to listOf(0, 0, 10), "tumbling" to listOf(16, 0, 0),
		"autoclean" to listOf(70, 14, 6), "autocare" to listOf(70, 14, 6), "quick_drum_cleaner" to listOf(40, 10, 5), "checkup" to listOf(10, 4, 4),
	)

	/** the minutes of wash, rinse, spin of this program in its own runs, null without any */
	fun known(runs: List<WasherRun>, key: String?): List<Int>? {
		val same = runs.filter { it.program == key && it.minutes > 0 }
		if (same.isEmpty()) return null
		return (0..2).map { i -> (same.sumOf { it.phases[i] }.toDouble() / same.size).roundToInt() }
	}

	fun phasesOf(family: WasherFamily, len: String, key: String?, runs: List<WasherRun>): List<Int> {
		known(runs, key)?.let { return it }
		STEP_LEN[family.id]?.let { return it }
		var total = when {
			len == "xl" -> 90
			len.isNotEmpty() -> len.toIntOrNull() ?: BASE_LEN.getValue("everyday")
			else -> BASE_LEN[family.cat] ?: 118
		}
		if ("eco" in family.id) total = 208
		if (Regex("20_deg|cold").containsMatchIn(family.id)) total = 75
		val a = (total * 0.62).roundToInt()
		val b = (total * 0.24).roundToInt()
		return listOf(a, b, total - a - b)
	}

	/** the minutes of wash, rinse, spin of a setup: its runs, or a guess with the options */
	fun plan(setup: WasherSetup, programs: WasherPrograms, runs: List<WasherRun>): List<Int> {
		val family = programs.fams[setup.fam] ?: return listOf(0, 0, 0)
		val key = setup.program(programs)
		val p = phasesOf(family, setup.len, key, runs).toMutableList()
		if (known(runs, key) != null) return p
		if (p[0] > 0) {
			p[0] += setup.prewash * 16 + setup.hygiene * 28 + (setup.soil - 1) * 9 + setup.goodnight * 34 + setup.acquaplus * 6 +
				if (setup.steam && programs.steamOk(setup.fam, setup.len)) 12 else 0
			if (setup.temp == "90") p[0] += 22 else if (setup.temp == "60") p[0] += 10
		}
		if (p[1] > 0) p[1] += setup.rinse * 8 + setup.acquaplus * 6
		if (p[2] > 0 && setup.spin == "0") p[2] = 2
		if (p[2] > 0 && setup.anticrease > 0) p[2] += 4
		return p
	}

	fun isKnown(setup: WasherSetup, programs: WasherPrograms, runs: List<WasherRun>) = known(runs, setup.program(programs)) != null

	/** the families on the start page: the most washed, the current one, then the usual ones */
	fun favourites(programs: WasherPrograms, runs: List<WasherRun>, current: String, count: Int = 4): List<WasherFamily> {
		val counts = runs.mapNotNull { programs.familyOf(it.program)?.id }.groupingBy { it }.eachCount()
		val ids = LinkedHashSet<String>()
		counts.entries.sortedByDescending { it.value }.forEach { ids += it.key }
		ids += current
		ids += listOf("eco_40_60", "resistant_cotton", "rapid", "synthetic_and_coloured", "wool", "delicates", "100_custom_wash")
		val out = ids.mapNotNull { programs.fams[it] }.take(count).toMutableList()
		if (out.size < count) programs.fams.values.filter { it !in out }.take(count - out.size).forEach { out += it }
		return out
	}

	/** the families matching a search, by category */
	fun search(programs: WasherPrograms, query: String): List<Pair<String, List<WasherFamily>>> {
		val q = query.trim().lowercase()
		val all = programs.fams.values.filter { q.isEmpty() || q in it.name.lowercase() }
		return CATS.mapNotNull { (cat, _) -> all.filter { it.cat == cat }.sortedBy { it.name }.takeIf { it.isNotEmpty() }?.let { cat to it } }
	}

	/** the setup on choosing a family: the length and options of its last run, else the usual one */
	fun pick(setup: WasherSetup, family: WasherFamily, programs: WasherPrograms, runs: List<WasherRun>, temps: List<String>): WasherSetup {
		val last = runs.firstOrNull { programs.familyOf(it.program)?.id == family.id }
		val lastKey = last?.let { programs.keys[it.program] }
		return setup.copy(
			fam = family.id,
			len = lastKey?.len ?: if ("44" in family.lens) "44" else family.lens.firstOrNull().orEmpty(),
			steam = lastKey?.steam == true,
			temp = last?.temp?.takeIf { it in temps } ?: setup.temp,
			spin = last?.spin?.toString() ?: setup.spin,
		)
	}

	fun tempLabel(temp: String?) = when {
		temp == null -> "–"
		temp == "0" -> tr("Cold")
		else -> "$temp °C"
	}

	fun spinLabel(spin: String?) = if (spin == "0") tr("No spin") else spin ?: "–"

	val SOILS = listOf("Light", "Normal", "Heavy")

	/** `2 h 51` / `42 min` */
	fun minutes(m: Int): String = if (m >= 60) "${m / 60} h ${(m % 60).toString().padStart(2, '0')}" else "$m min"

	fun clock(millis: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))

	/** the options set, as the running view lists them */
	fun optionWords(setup: WasherSetup): List<String> = buildList {
		if (setup.prewash > 0) add(tr("Prewash"))
		if (setup.rinse > 0) add(if (setup.rinse > 1) tr("Extra rinse ×%d", setup.rinse) else tr("Extra rinse"))
		if (setup.hygiene > 0) add(tr("Hygiene+"))
		if (setup.anticrease > 0) add(tr("Anti-crease"))
		if (setup.acquaplus > 0) add(tr("AquaPlus"))
		if (setup.goodnight > 0) add(tr("Good night"))
		if (setup.steam) add(tr("Steam"))
	}

	/** the last run for "More": `Mon · Synthetics 30°` */
	fun runLine(run: WasherRun, programs: WasherPrograms): String {
		val day = SimpleDateFormat("EEE", Lang.locale).format(Date(run.start * 1000))
		val name = programs.nameOf(run.program).ifEmpty { tr("Run") }
		return "$day · $name" + (run.temp?.let { if (it == "0") " " + tr("cold") else " $it°" } ?: "")
	}

	/** the next 30-minute steps of the "ends at" choice (hOn's delayTime 0…1410) */
	fun delays(): List<Int> = (0..1410 step 30).toList()

	fun newPresetId(now: Long = System.currentTimeMillis()) = "p" + now.toString(36)
}

// ── through core ───────────────────────────────────────────────────────────
private fun washerPath(id: String) = "/api/smarthome/nodes/${Repo.enc(id)}/washer"

/** the washer's page data; throws [ApiError] */
suspend fun Repo.washer(id: String): WasherInfo = WasherInfo.of(call("GET", washerPath(id)))

suspend fun Repo.washerStart(id: String, body: JsonObject): Boolean = act { call("POST", "${washerPath(id)}/start", body) } != null

suspend fun Repo.washerStop(id: String): Boolean = act { call("POST", "${washerPath(id)}/stop") } != null

suspend fun Repo.washerCall(id: String, service: String, entity: String, data: JsonObject = JsonObject(emptyMap())): Boolean =
	act { call("POST", "${washerPath(id)}/call", jsonOf("service" to service, "entity" to entity, "data" to data)) } != null

/** the presets kept on core, as core took them; null on error */
suspend fun Repo.washerPresets(id: String, presets: List<WasherPreset>): List<WasherPreset>? =
	act { call("PUT", "${washerPath(id)}/presets", WasherPreset.body(presets)) }?.let { answer -> answer["presets"].list.map(WasherPreset::of) }
