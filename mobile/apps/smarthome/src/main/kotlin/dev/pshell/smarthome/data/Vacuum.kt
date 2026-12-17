package dev.pshell.smarthome.data

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlin.math.roundToInt

// The robot vacuum of Home Assistant's dreame_vacuum integration (pcore
// vacuum.py, the portal's web/js/views/vacuum.js): its entities, the map of
// `GET …/vacuum/map` (rooms as runs of pixels), what it does, the services
// that clean, and every setting in groups.

/** `GET /api/smarthome/nodes/<id>/vacuum` */
data class VacuumInfo(val name: String, val vacuum: String, val slug: String, val entities: DevEntities, val notes: List<VacNote> = emptyList()) {
	companion object {
		fun of(json: JsonElement?) = VacuumInfo(
			json["node"]["view"]["name"].str.ifEmpty { tr("Robot") }, json["vacuum"].str, json["slug"].str, DevEntities.of(json["entities"]),
			VacNote.list(json["notes"]),
		)
	}
}

/** One of Home Assistant's notifications of the robot ("Clean the sensors"); [at] ISO time or "". */
data class VacNote(val id: String, val kind: String, val title: String, val text: String, val at: String) {
	/** an icon by what it asks for */
	val icon get() = when {
		"filter" in kind -> "air_filter"
		"brush" in kind || "mop" in kind -> "wrench_outline"
		kind == "cleanup_completed" -> "check"
		else -> "alert_circle_outline"
	}

	companion object {
		fun list(json: JsonElement?) = json.list.map { VacNote(it["id"].str, it["kind"].str, it["title"].str, it["text"].str, it["at"].str) }
			.filter { it.id.isNotEmpty() }
	}
}

// ── the map ────────────────────────────────────────────────────────────────
/** A run of map pixels: [x, y] and [length] to the right. */
data class VacRun(val x: Int, val y: Int, val length: Int)

data class VacRoom(
	val id: Int, val name: String, val runs: List<VacRun>, val order: Int?, val icon: String, val label: Pair<Float, Float>?, val colour: Int?,
) {
	/** where its name goes: core's label or the middle of its pixels */
	val labelAt: Pair<Float, Float> get() = label ?: Vacuum.center(runs)

	fun contains(x: Float, y: Float): Boolean {
		val row = kotlin.math.floor(y).toInt()
		return runs.any { it.y == row && x >= it.x && x < it.x + it.length }
	}
}

data class VacSpot(val x: Float, val y: Float, val angle: Float)

data class VacObstacle(val x: Float, val y: Float, val type: String, val ignored: Boolean)

data class VacShape(val kind: String, val points: List<Float>)

/** a box on the map in map pixels (the zone tool) */
data class VacBox(val x: Float, val y: Float, val w: Float, val h: Float) {
	companion object {
		/** the box between two corners, whichever way it was drawn */
		fun between(ax: Float, ay: Float, bx: Float, by: Float) = VacBox(minOf(ax, bx), minOf(ay, by), kotlin.math.abs(bx - ax), kotlin.math.abs(by - ay))
	}
}

data class VacMap(
	val pixel: Double, val sizeX: Double, val sizeY: Double, val bounds: List<Float>, val walls: List<VacRun>, val rooms: List<VacRoom>,
	val robot: VacSpot?, val charger: VacSpot?, val path: List<List<Float>>, val obstacles: List<VacObstacle>, val zones: List<VacShape>,
	val version: String,
) {
	/** the part of the map that is drawn: its bounds and a margin */
	fun box(pad: Float = 8f): VacBox {
		val (x0, y0, x1, y1) = bounds
		return VacBox(x0 - pad, y0 - pad, x1 - x0 + pad * 2, y1 - y0 + pad * 2)
	}

	/** map pixels → the robot's own mm (around the charger's origin, y up) */
	fun toRobot(x: Float, y: Float): Pair<Int, Int> =
		((x * pixel - sizeX / 2) * 10).roundToInt() to ((sizeY / 2 - y * pixel) * 10).roundToInt()

	/** the robot's mm → map pixels */
	fun fromRobot(mmX: Double, mmY: Double): Pair<Float, Float> =
		((mmX / 10 + sizeX / 2) / pixel).toFloat() to ((sizeY / 2 - mmY / 10) / pixel).toFloat()

	fun roomAt(x: Float, y: Float): VacRoom? = rooms.firstOrNull { it.contains(x, y) }
		?: rooms.minByOrNull { r -> r.labelAt.let { (lx, ly) -> (lx - x) * (lx - x) + (ly - y) * (ly - y) } }
			?.takeIf { r -> r.labelAt.let { (lx, ly) -> (lx - x) * (lx - x) + (ly - y) * (ly - y) } < 36f }

	/** the rooms in the robot's own order */
	val ordered: List<VacRoom> get() = rooms.sortedBy { it.order ?: 99 }

	companion object {
		private fun runs(json: JsonElement?): List<VacRun> {
			val values = json.list.map { it.num?.toInt() ?: 0 }
			return (0 until values.size / 3).map { VacRun(values[it * 3], values[it * 3 + 1], values[it * 3 + 2]) }
		}

		private fun spot(json: JsonElement?): VacSpot? = json["x"].num?.let { x -> VacSpot(x.toFloat(), (json["y"].num ?: 0.0).toFloat(), (json["a"].num ?: 0.0).toFloat()) }

		fun of(json: JsonElement?): VacMap? {
			val map = json["map"] ?: json
			if (map !is JsonObject || map["pixel"] == null) return null
			val size = map["size"].list
			return VacMap(
				map["pixel"].num ?: 5.0, size.getOrNull(0).num ?: 0.0, size.getOrNull(1).num ?: 0.0,
				map["bounds"].list.map { (it.num ?: 0.0).toFloat() }.let { if (it.size == 4) it else listOf(0f, 0f, 0f, 0f) },
				runs(map["walls"]),
				map["rooms"].list.map { room ->
					VacRoom(
						room["id"].num?.toInt() ?: 0, room["name"].str, runs(room["runs"]), room["order"].num?.toInt(),
						room["icon"].str.removePrefix("mdi:").replace('-', '_'),
						room["label"].list.takeIf { it.size >= 2 }?.let { (it[0].num ?: 0.0).toFloat() to (it[1].num ?: 0.0).toFloat() },
						room["color_index"].num?.toInt(),
					)
				},
				spot(map["robot"]), spot(map["charger"]),
				map["path"].list.map { line -> line.list.map { (it.num ?: 0.0).toFloat() } },
				map["obstacles"].list.mapNotNull { o ->
					o["x"].num?.let { VacObstacle(it.toFloat(), (o["y"].num ?: 0.0).toFloat(), o["type"].str, o["ignored"].str == "true") }
				},
				map["zones"].list.map { z -> VacShape(z["kind"].str, z["points"].list.map { (it.num ?: 0.0).toFloat() }) },
				map["version"].str,
			)
		}
	}
}

/** One finished run of the robot (the history sensor's attributes). */
data class VacHistory(val at: Long, val minutes: Double, val area: Double, val done: Boolean, val blocked: List<String>)

/** What the main button does now. */
enum class VacAction { Start, Pause, Resume, Stop, WashStop, DryStop, Clear }

/** How the map is picked on: rooms (tap), a zone (draw a box), a point. */
enum class VacTool { Rooms, Zone, Point }

/** a row of the settings page */
sealed interface VacRow {
	data class Toggle(val key: String, val label: String, val kids: List<VacRow> = emptyList()) : VacRow
	data class Choice(val key: String, val label: String) : VacRow
	data class Number(val key: String, val label: String, val unit: String = "") : VacRow
	data class Times(val label: String, val start: String, val end: String) : VacRow
	data class Info(val label: String, val key: String) : VacRow
	data class Buttons(val buttons: List<Triple<String, String, String>>) : VacRow
	data object Parts : VacRow
	data object Rooms : VacRow
	data object Schedule : VacRow
	data object Drive : VacRow
}

data class VacGroup(val title: String, val rows: List<VacRow>)

/** a part that wears (Care), its sensors `sensor.<key>_left` and `_time_left` */
data class VacPart(val key: String, val name: String, val reset: String)

object Vacuum {
	private val WORDS = mapOf(
		"sweeping" to "Vacuum", "mopping" to "Mop", "sweeping_and_mopping" to "Both", "mopping_after_sweeping" to "Mop after",
		"quiet" to "Quiet", "standard" to "Standard", "strong" to "Strong", "turbo" to "Turbo", "slightly_dry" to "Slightly dry", "moist" to "Moist",
		"wet" to "Wet", "quick" to "Quick", "off" to "Off", "in_deep_mode" to "Deep mode", "in_all_modes" to "Always", "avoidance" to "Avoid",
		"adaptation" to "Adapt", "vacuum_and_mop" to "Vacuum & mop", "ignore" to "Ignore", "high_frequency" to "Often", "low_frequency" to "Rarely",
		"by_area" to "Area", "by_time" to "Time", "by_room" to "Room", "light" to "Light", "deep" to "Deep", "intelligent" to "Smart", "high" to "High",
		"routine_cleaning" to "Genius", "deep_cleaning" to "Deep", "mop_after_vacuum" to "Mop after", "1x" to "1×", "2x" to "2×", "3x" to "3×",
		"horizontal" to "Across", "vertical" to "Along", "visible" to "Shown", "hidden" to "Hidden", "on" to "On",
		"installed" to "In", "no_warning" to "OK", "not_installed" to "Missing", "low_water" to "Low", "full" to "Full", "enabled" to "On", "disabled" to "Off",
	)

	fun word(value: String?): String = value?.let { WORDS[it]?.let { word -> tr(word) } ?: sentenceCase(it) }.orEmpty()

	val MODE_ICON = mapOf("sweeping" to "fan", "mopping" to "water_outline", "sweeping_and_mopping" to "broom", "mopping_after_sweeping" to "sync")

	val PARTS = listOf(
		VacPart("main_brush", "Main brush", "button.reset_main_brush"), VacPart("side_brush", "Side brush", "button.reset_side_brush"),
		VacPart("filter", "Filter", "button.reset_filter"), VacPart("sensor_dirty", "Sensors", "button.reset_sensor"),
		VacPart("wheel_dirty", "Wheel", "button.reset_wheel"), VacPart("mop_pad", "Mop pads", "button.reset_mop_pad"),
		VacPart("silver_ion", "Silver ion", "button.reset_silver_ion"), VacPart("detergent", "Detergent", "button.reset_detergent"),
	)

	/** the station's tanks and bag (the main page's `.station`) */
	val STATION = listOf(
		"sensor.clean_water_tank_status" to "Clean water", "sensor.dirty_water_tank_status" to "Dirty water", "sensor.dust_bag_status" to "Dust bag",
		"sensor.detergent_status" to "Detergent", "sensor.mop_pad" to "Mop pads", "sensor.low_water_warning" to "Water",
	)

	/** what the robot does now (the portal's phase) */
	fun phase(e: DevEntities, remote: Boolean = false): String {
		val v = e.st("vacuum")
		val a = e.at("vacuum")
		if (e["vacuum"] == null || v == "unavailable") return "offline"
		if (remote) return "remote"
		if (v == "error") return "error"
		if (v == "cleaning") return if (a["mapping"].str == "true") "mapping" else "cleaning"
		if (v == "paused") return "paused"
		if (v == "returning") return "returning"
		if (a["washing"].str == "true" || e.st("sensor.self_wash_base_status") == "washing") return "washing"
		if (a["drying"].str == "true" || e.st("sensor.self_wash_base_status") == "drying") return "drying"
		if (e.st("sensor.auto_empty_status") in setOf("active", "emptying", "collecting")) return "emptying"
		if (v == "docked") return "docked"
		return "idle"
	}

	fun phaseWord(phase: String) = when (phase) {
		"offline" -> tr("offline")
		"docked" -> tr("docked")
		"cleaning" -> tr("cleaning")
		"mapping" -> tr("mapping")
		"paused" -> tr("paused")
		"returning" -> tr("going home")
		"washing" -> tr("washing mop")
		"drying" -> tr("drying mop")
		"emptying" -> tr("emptying")
		"error" -> tr("needs help")
		"remote" -> tr("driven")
		else -> tr("waiting")
	}

	fun busy(phase: String) = phase == "cleaning" || phase == "mapping" || phase == "returning" || phase == "paused"

	/** the main button: what it does, its icon and label */
	fun mainAction(phase: String, tool: VacTool, rooms: Int, zone: Boolean, pin: Boolean): Triple<VacAction, String, String> = when (phase) {
		"cleaning", "mapping", "returning" -> Triple(VacAction.Stop, "stop", tr("Stop"))
		"paused" -> Triple(VacAction.Resume, "play", tr("Resume"))
		"washing" -> Triple(VacAction.WashStop, "stop", tr("Stop"))
		"drying" -> Triple(VacAction.DryStop, "stop", tr("Stop"))
		"emptying" -> Triple(VacAction.Stop, "stop", tr("Stop"))
		"error" -> Triple(VacAction.Clear, "check", tr("Clear"))
		else -> when {
			tool == VacTool.Zone && zone -> Triple(VacAction.Start, "play", tr("Zone"))
			tool == VacTool.Point && pin -> Triple(VacAction.Start, "map_marker", tr("Go here"))
			tool == VacTool.Rooms && rooms > 0 -> Triple(VacAction.Start, "play", trn(rooms, "%d room", "%d rooms"))
			else -> Triple(VacAction.Start, "play", tr("All"))
		}
	}

	fun batteryIcon(level: Double?, charging: Boolean): String {
		if (charging) return "battery_charging"
		val l = level?.roundToInt() ?: return "battery_unknown"
		return when {
			l >= 95 -> "battery"
			l < 10 -> "battery_outline"
			else -> "battery_${l / 10 * 10}"
		}
	}

	/** a room picked or let go; the list is the order it is cleaned in */
	fun toggle(order: List<Int>, id: Int): List<Int> = if (id in order) order - id else order + id

	/** `dreame_vacuum.vacuum_clean_segment` */
	fun segmentData(rooms: List<Int>, repeats: Int): JsonObject = jsonOf("segments" to rooms, "repeats" to repeats.coerceIn(1, 3))

	/** `dreame_vacuum.vacuum_clean_zone`: the box's corners in the robot's mm (y up, so the box's bottom is its first y) */
	fun zoneData(map: VacMap, zone: VacBox, repeats: Int): JsonObject {
		val a = map.toRobot(zone.x, zone.y + zone.h)
		val b = map.toRobot(zone.x + zone.w, zone.y)
		return jsonOf("zone" to listOf(a.first, a.second, b.first, b.second), "repeats" to repeats.coerceIn(1, 3))
	}

	/** `dreame_vacuum.vacuum_goto` */
	fun gotoData(map: VacMap, x: Float, y: Float): JsonObject {
		val (rx, ry) = map.toRobot(x, y)
		return jsonOf("x" to rx, "y" to ry)
	}

	/** a step of the remote control from a stick of −1…1 (x right, y down) */
	fun driveData(x: Float, y: Float): JsonObject = jsonOf("rotation" to (-x * 120).roundToInt(), "velocity" to (-y * 250).roundToInt())

	/** the middle of a room's pixels */
	fun center(runs: List<VacRun>): Pair<Float, Float> {
		var sx = 0.0
		var sy = 0.0
		var n = 0.0
		for (r in runs) {
			sx += (r.x + r.length / 2.0) * r.length
			sy += (r.y + 0.5) * r.length
			n += r.length
		}
		return if (n > 0) (sx / n).toFloat() to (sy / n).toFloat() else 0f to 0f
	}

	/** the order the robot cleans in when nothing is picked: its own sequence or the rooms' order */
	fun ownOrder(e: DevEntities, map: VacMap): List<Int> =
		e.at("vacuum")["cleaning_sequence"].list.mapNotNull { it.num?.toInt() }.ifEmpty { map.ordered.map { it.id } }

	/** the cleaning history, oldest first */
	fun history(e: DevEntities): List<VacHistory> = e.at("sensor.cleaning_history").values.mapNotNull { v ->
		val at = v["timestamp"].num ?: return@mapNotNull null
		VacHistory(
			(at * 1000).toLong(), v["cleaning_time"].str.toDoubleOrNull() ?: v["cleaning_time"].num ?: 0.0,
			v["cleaned_area"].str.toDoubleOrNull() ?: v["cleaned_area"].num ?: 0.0, v["completed"].str != "false",
			(v["blocked_rooms"] as? JsonObject)?.keys?.toList().orEmpty(),
		)
	}.sortedBy { it.at }

	/** `Yesterday · 42 m² · 38 min` */
	fun runLine(run: VacHistory, now: Long = System.currentTimeMillis()): String {
		val day = dayWord(run.at, now)
		if (!run.done) return tr("%s · not finished", day)
		return "$day · ${run.area.roundToInt()} m² · ${run.minutes.roundToInt()} min"
	}

	fun dayWord(at: Long, now: Long = System.currentTimeMillis()): String {
		val zone = java.util.TimeZone.getDefault()
		val day = (at + zone.getOffset(at)) / 86_400_000L
		val today = (now + zone.getOffset(now)) / 86_400_000L
		return when (today - day) {
			0L -> tr("Today")
			1L -> tr("Yesterday")
			in 2..6 -> java.text.SimpleDateFormat("EEEE", Lang.locale).format(java.util.Date(at))
			else -> java.text.SimpleDateFormat("d MMM", Lang.locale).format(java.util.Date(at))
		}
	}

	/** a station cell: its value and a fill (null for a status that is no number) */
	fun level(e: DevEntities, key: String): Pair<String, Float?> {
		val n = e.num(key)
		if (n != null) return "${n.roundToInt()} %" to (n / 100).toFloat().coerceIn(0f, 1f)
		return word(e.st(key)) to null
	}

	/** whether a station status is fine */
	fun good(state: String?) = state in setOf("installed", "no_warning", "enabled", "available") || state?.toDoubleOrNull()?.let { it >= 15 } == true

	fun minutes(value: Double?): String {
		if (value == null) return ""
		val h = (value / 60).toInt()
		val m = (value % 60).roundToInt()
		return if (h > 0) "$h h ${m.toString().padStart(2, '0')}" else "$m min"
	}

	/** Info rows: an entity's state, or one of the robot's own facts */
	fun info(e: DevEntities, key: String): String? = when (key) {
		"@ip" -> e.at("vacuum")["ap"]["ip"].str.ifEmpty { null }
		"@wifi" -> e.at("vacuum")["ap"].let { ap -> if (ap is JsonObject) "${ap["ssid"].str} · ${ap["rssi"].str} dBm" else null }
		"@first" -> e.st("sensor.first_cleaning_date")?.takeIf { e.live("sensor.first_cleaning_date") }?.take(10)
		else -> if (e.live(key)) word(e.st(key)) else null
	}

	/** the rooms' own settings when it cleans per room */
	val ROOM_SELECTS = listOf("cleaning_mode" to "Mode", "suction_level" to "Suction", "mop_pad_humidity" to "Water", "cleaning_times" to "Passes")

	/** the settings page, as the portal's groups (rows the robot does not have are left out when drawn) */
	val GROUPS = listOf(
		VacGroup("Cleaning", listOf(
			VacRow.Choice("select.cleangenius", "CleanGenius"), VacRow.Toggle("switch.customized_cleaning", "Per room"), VacRow.Rooms,
			VacRow.Choice("select.cleaning_route", "Route"), VacRow.Number("number.wetness_level", "Wetness"),
			VacRow.Choice("select.carpet_cleaning", "Carpets"), VacRow.Toggle("switch.carpet_boost", "Carpet boost"),
			VacRow.Toggle("switch.intensive_carpet_cleaning", "Intensive carpets"), VacRow.Toggle("switch.clean_carpets_first", "Carpets first"),
			VacRow.Choice("select.auto_recleaning", "Re-clean dirty spots"),
			VacRow.Toggle("switch.mop_extend", "Mop extend", listOf(VacRow.Choice("select.mop_extend_frequency", "Frequency"))),
			VacRow.Toggle("switch.mopping_under_furnitures", "Mop under furniture"), VacRow.Toggle("switch.gap_cleaning_extension", "Gap cleaning"),
			VacRow.Toggle("switch.floor_direction_cleaning", "Along the floor boards"), VacRow.Toggle("switch.max_suction_power", "Max suction"),
			VacRow.Toggle("switch.stain_avoidance", "Stain avoidance"), VacRow.Toggle("switch.resume_cleaning", "Resume after charging"),
		)),
		VacGroup("Station", listOf(
			VacRow.Choice("select.auto_empty_mode", "Auto empty"),
			VacRow.Toggle("switch.self_clean", "Mop washing", listOf(
				VacRow.Choice("select.self_clean_frequency", "Every"), VacRow.Number("number.self_clean_area", "Area", " m²"),
				VacRow.Number("number.self_clean_time", "Time", " min"),
			)),
			VacRow.Choice("select.washing_mode", "Washing"), VacRow.Choice("select.auto_rewashing", "Re-wash"),
			VacRow.Toggle("switch.smart_mop_washing", "Smart mop washing"),
			VacRow.Toggle("switch.auto_drying", "Drying", listOf(VacRow.Choice("select.drying_time", "Duration"))),
			VacRow.Toggle("switch.auto_add_detergent", "Detergent"), VacRow.Toggle("switch.auto_water_refilling", "Water refill"),
			VacRow.Info("Hot water", "sensor.hot_water_status"),
			VacRow.Buttons(listOf(
				Triple("button.start_auto_empty", "Empty", "tray_arrow_down"), Triple("button.self_clean", "Wash mop", "water_outline"),
				Triple("button.manual_drying", "Dry", "weather_windy"), Triple("button.base_station_cleaning", "Clean station", "water_outline"),
				Triple("button.base_station_self_repair", "Self repair", "wrench_outline"), Triple("button.water_tank_draining", "Drain tank", "water_off"),
				Triple("button.empty_water_tank", "Empty tank", "water_minus_outline"),
			)),
		)),
		VacGroup("Care", listOf(VacRow.Parts)),
		VacGroup("Obstacles", listOf(
			VacRow.Toggle("switch.obstacle_avoidance", "Obstacle avoidance"), VacRow.Toggle("switch.ai_obstacle_detection", "AI obstacles"),
			VacRow.Toggle("switch.fuzzy_obstacle_detection", "Fuzzy obstacles"), VacRow.Toggle("switch.ai_furniture_detection", "Furniture"),
			VacRow.Toggle("switch.ai_pet_detection", "Pets", listOf(
				VacRow.Toggle("switch.pet_focused_detection", "Pet focused"), VacRow.Toggle("switch.pet_picture", "Pet pictures"),
			)),
			VacRow.Toggle("switch.ai_fluid_detection", "Liquids"), VacRow.Toggle("switch.collision_avoidance", "Collision avoidance"),
			VacRow.Toggle("switch.dynamic_obstacle_cleaning", "Around moving obstacles"),
			VacRow.Toggle("switch.ai_obstacle_picture", "Obstacle pictures", listOf(VacRow.Toggle("switch.ai_obstacle_image_upload", "Upload to Dreame"))),
			VacRow.Toggle("switch.fill_light", "Fill light"), VacRow.Toggle("switch.camera_light_brightness_auto", "Camera light auto"),
			VacRow.Number("number.camera_light_brightness", "Camera light", " %"),
		)),
		VacGroup("Schedule", listOf(VacRow.Schedule)),
		VacGroup("Do not disturb", listOf(
			VacRow.Toggle("switch.dnd", "Do not disturb", listOf(
				VacRow.Times("Time", "time.dnd_start", "time.dnd_end"), VacRow.Toggle("switch.dnd_reduce_volume", "Lower volume"),
				VacRow.Toggle("switch.dnd_disable_auto_empty", "No auto empty"), VacRow.Toggle("switch.dnd_disable_resume_cleaning", "No resume"),
			)),
			VacRow.Toggle("switch.off_peak_charging", "Off-peak charging", listOf(VacRow.Times("Time", "time.off_peak_charging_start", "time.off_peak_charging_end"))),
		)),
		VacGroup("Robot", listOf(
			VacRow.Toggle("switch.child_lock", "Child lock"), VacRow.Number("number.volume", "Volume", " %"),
			VacRow.Toggle("switch.streaming_voice_prompt", "Voice while streaming"),
			VacRow.Toggle("switch.voice_assistant", "Voice assistant", listOf(VacRow.Choice("select.voice_assistant_language", "Language"))),
			VacRow.Toggle("switch.human_follow", "Follow me"), VacRow.Drive,
			VacRow.Buttons(listOf(Triple("locate", "Find robot", "volume_high"), Triple("button.clear_warning", "Clear warning", "alert_circle_outline"))),
		)),
		VacGroup("Map", listOf(
			VacRow.Choice("select.selected_map", "Map"), VacRow.Choice("select.map_rotation", "Rotation"), VacRow.Toggle("switch.multi_floor_map", "Several floors"),
			VacRow.Buttons(listOf(Triple("button.start_fast_mapping", "Fast mapping", "map_outline"), Triple("button.backup_saved_map", "Back up map", "history"))),
		)),
		VacGroup("Device", listOf(
			VacRow.Info("Firmware", "sensor.firmware_version"), VacRow.Info("Address", "@ip"), VacRow.Info("Wi-Fi", "@wifi"), VacRow.Info("First run", "@first"),
		)),
	)

	/** whether a row has anything to show on this robot */
	fun shows(row: VacRow, e: DevEntities, map: VacMap?): Boolean = when (row) {
		is VacRow.Toggle -> e.has(row.key)
		is VacRow.Choice -> e.has(row.key) && e[row.key]!!.options.isNotEmpty()
		is VacRow.Number -> e.has(row.key)
		is VacRow.Times -> e.has(row.start) && e.has(row.end)
		is VacRow.Info -> info(e, row.key) != null
		is VacRow.Buttons -> row.buttons.any { it.first == "locate" || e.has(it.first) }
		VacRow.Parts -> PARTS.any { e.has("sensor.${it.key}_left") }
		VacRow.Rooms -> e.on("switch.customized_cleaning") && map != null && map.rooms.any { r -> ROOM_SELECTS.any { e.has("select.room_${r.id}_${it.first}") } }
		VacRow.Schedule -> e.has("input_boolean.schedule_enabled")
		VacRow.Drive -> e.has("vacuum")
	}

	/** `service` for setting a select of this domain */
	fun selectService(key: String) = if (key.startsWith("input_select.")) "input_select.select_option" else "select.select_option"

	fun switchService(key: String, on: Boolean) = "${key.substringBefore('.')}.turn_${if (on) "on" else "off"}"

	/** `HH:MM:SS` of a time entity → `HH:MM` */
	fun hhmm(value: String?) = value?.take(5).orEmpty()
}

// ── through core ───────────────────────────────────────────────────────────
private fun vacuumPath(id: String) = "/api/smarthome/nodes/${Repo.enc(id)}/vacuum"

/** the robot's page data; throws ApiError */
suspend fun Repo.vacuum(id: String): VacuumInfo = VacuumInfo.of(call("GET", vacuumPath(id)))

/** the map, null when there is none (the map data camera is off); throws nothing */
suspend fun Repo.vacuumMap(id: String): VacMap? = runCatching { VacMap.of(call("GET", "${vacuumPath(id)}/map")) }.getOrNull()

/** dismisses one of its notes in Home Assistant; the error is said */
suspend fun Repo.vacuumDismiss(id: String, note: String): Boolean =
	act { call("POST", "${vacuumPath(id)}/dismiss", jsonOf("id" to note)) } != null

/** a service on the robot (`entity` null) or one of its entities; the error is said */
suspend fun Repo.vacuumCall(id: String, service: String, entity: String? = null, data: JsonObject = JsonObject(emptyMap())): Boolean =
	act { call("POST", "${vacuumPath(id)}/call", jsonOf("service" to service, "entity" to entity, "data" to data)) } != null
