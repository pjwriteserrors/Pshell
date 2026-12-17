package dev.pshell.smarthome.data

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.isNull
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One light in a scene, as core keeps it (scenes.py): a WLED strip
 * (`wled`: on, bri, col, fx, sx, ix, pal or a source it follows) or a PC's
 * OpenRGB (`pc`: mode).
 * [raw] keeps what the app does not edit.
 */
data class SceneLight(
	val kind: String, val target: String, val on: Boolean, val bri: Int?, val col: List<Rgb>, val fx: Int?, val pal: Int?,
	val follow: String?, val mode: String?, val raw: JsonObject,
) {
	fun json(): JsonObject {
		val out = LinkedHashMap<String, JsonElement>(raw)
		out["kind"] = JsonPrimitive(kind)
		when (kind) {
			"wled" -> {
				out["node"] = JsonPrimitive(target)
				out["on"] = JsonPrimitive(on)
				bri?.let { out["bri"] = JsonPrimitive(it) }
				if (col.isNotEmpty()) out["col"] = JsonArray(col.map { it.json() })
				fx?.let { out["fx"] = JsonPrimitive(it) }
				pal?.let { out["pal"] = JsonPrimitive(it) }
				out["follow"] = follow?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull
			}
			"pc" -> {
				out["pc"] = JsonPrimitive(target)
				out["mode"] = JsonPrimitive(mode ?: "off")
			}
		}
		return JsonObject(out)
	}

	companion object {
		fun of(json: JsonElement?): SceneLight? {
			val obj = json as? JsonObject ?: return null
			val kind = obj["kind"].str
			val target = when (kind) {
				"wled" -> obj["node"].str
				"pc" -> obj["pc"].str
				else -> return null
			}
			if (target.isEmpty()) return null
			return SceneLight(
				kind, target, if (kind == "pc") obj["mode"].str != "off" else obj["on"].bool, obj["bri"].num?.toInt(), colours(obj["col"]),
				obj["fx"].num?.toInt(), obj["pal"].num?.toInt(), obj["follow"].str.ifEmpty { null },
				obj["mode"].str.ifEmpty { null }, obj,
			)
		}
	}
}

/** When a scene starts by itself; null parts are not asked. `series`/`games`: null, "any" (empty set + any) or keys. */
data class When(val from: String?, val to: String?, val days: List<Int>, val anySeries: Boolean, val series: List<String>, val anyGame: Boolean, val games: List<String>) {
	val timed get() = from != null
	val sunset get() = from == "sunset"
	val playing get() = anySeries || series.isNotEmpty() || anyGame || games.isNotEmpty()
	val empty get() = !timed && !playing

	fun json(): JsonElement {
		val time = if (from == null) kotlinx.serialization.json.JsonNull else jsonOf("from" to from, "to" to (to ?: "23:00"), "days" to days.ifEmpty { ALL_DAYS })
		fun list(any: Boolean, keys: List<String>): JsonElement = when {
			any -> JsonPrimitive("any")
			keys.isEmpty() -> kotlinx.serialization.json.JsonNull
			else -> JsonArray(keys.map(::JsonPrimitive))
		}
		return JsonObject(mapOf("time" to time, "series" to list(anySeries, series), "games" to list(anyGame, games)))
	}

	companion object {
		val ALL_DAYS = (0..6).toList()
		val WORKDAYS = (0..4).toList()
		val None = When(null, null, ALL_DAYS, false, emptyList(), false, emptyList())

		fun of(json: JsonElement?): When {
			if (json.isNull) return None
			val time = json["time"]
			fun any(value: JsonElement?) = (value as? JsonPrimitive)?.content == "any"
			return When(
				time["from"].str.ifEmpty { null }, time["to"].str.ifEmpty { null }, time["days"].list.mapNotNull { it.num?.toInt() }.ifEmpty { ALL_DAYS },
				any(json["series"]), json["series"].list.map { it.str }, any(json["games"]), json["games"].list.map { it.str },
			)
		}

		fun days(days: List<Int>): String = when (days.sorted()) {
			ALL_DAYS -> tr("Every day")
			WORKDAYS -> tr("Mo–Fr")
			listOf(5, 6) -> tr("Weekends")
			else -> days.sorted().joinToString(", ") { tr(DAY_NAMES[it]) }
		}

		val DAY_NAMES = listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su")
	}
}

data class Scene(val id: String, val name: String, val icon: String, val lights: List<SceneLight>, val whenever: When, val back: Boolean) {
	fun json(): JsonObject = jsonOf(
		"name" to name, "icon" to icon, "lights" to JsonArray(lights.map { it.json() }), "when" to whenever.json(), "back" to back,
	)

	companion object {
		fun of(json: JsonElement?) = Scene(
			json["id"].str, json["name"].str, json["icon"].str.ifEmpty { "lightbulb_group_outline" },
			json["lights"].list.mapNotNull(SceneLight::of), When.of(json["when"]), json["back"].bool,
		)

		fun blank() = Scene("", "", "lightbulb_group_outline", emptyList(), When.None, true)

		/**
		 * The second line of a scene in the list (mockup screen 5): what starts it
		 * (the series or games by name, sunset, a time range) and how many lights.
		 */
		fun describe(scene: Scene, names: (String) -> String?, allLights: Int): String {
			val w = scene.whenever
			val start = when {
				w.series.isNotEmpty() -> w.series.mapNotNull(names).take(2).joinToString(", ").ifEmpty { tr("Series") }
				w.anySeries -> tr("Any series")
				w.games.isNotEmpty() -> w.games.mapNotNull(names).take(2).joinToString(", ").ifEmpty { tr("Games") }
				w.anyGame -> tr("Any game")
				w.sunset -> tr("Sunset")
				w.timed -> "${w.from} – ${w.to}"
				else -> null
			}
			val count = scene.lights.size
			val lights = if (count >= allLights && allLights > 1 && scene.lights.none { it.on }) tr("all lights") else trn(count, "%d light", "%d lights")
			return listOfNotNull(start, lights).joinToString(" · ")
		}
	}
}

data class Scenes(val scenes: List<Scene>, val active: Set<String>, val sunset: String?) {
	companion object {
		val Empty = Scenes(emptyList(), emptySet(), null)
		fun of(json: JsonElement?) = Scenes(json["scenes"].list.map(Scene::of).filter { it.id.isNotEmpty() }, json["active"].list.map { it.str }.toSet(), json["sunset"].str.ifEmpty { null })
	}
}

/** What a scene can pick from the synced libraries: a series of Streams or a game of Games. */
data class Pickable(val key: String, val name: String, val sub: String)

/**
 * Series from the sync collection `streams` (`se:<id>` records), games from
 * `games` (`g:<host>:<id>`, one per PC). The key is the record id: that is
 * what the shell reports to core as playing (scenes.py matches it).
 */
object Libraries {
	fun series(records: Map<String, JsonObject>): List<Pickable> = records.filterKeys { it.startsWith("se:") }.mapNotNull { (id, fields) ->
		val name = fields["name"].str.ifEmpty { return@mapNotNull null }
		if (fields["status"].str == "removed") return@mapNotNull null
		Pickable(id, name, fields["channels"].list.joinToString(" & ") { it.str })
	}.sortedBy { it.name.lowercase() }

	fun games(records: Map<String, JsonObject>): List<Pickable> = records.filterKeys { it.startsWith("g:") }.mapNotNull { (id, fields) ->
		if (fields["hidden"].bool) return@mapNotNull null
		Pickable(id, fields["name"].str.ifEmpty { fields["id"].str.ifEmpty { id } }, fields["pc"].str)
	}.sortedWith(compareBy<Pickable> { it.name.lowercase() }.thenBy { it.sub })
}
