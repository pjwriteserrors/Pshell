package dev.pshell.system.data

import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.isNull
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlin.math.roundToInt

/** `system` › disks */
data class Disk(val name: String, val usage: Float, val used: String, val total: String)

/** What `system` says of a PC (core/phone/SystemTopic.qml), the task manager's part when it is on. */
data class Stats(
	val cpu: Float,
	val cores: Int,
	val cpuHistory: List<Float>,
	val memory: Float,
	/** KiB, as SysStats has them */
	val memoryUsed: Long,
	val memoryTotal: Long,
	val memoryHistory: List<Float>,
	val disks: List<Disk>,
	val battery: Int?,
	val charging: Boolean,
	/** the task manager is on and running on the PC */
	val tasks: Boolean,
	val temp: Double?,
	val gpu: Float?,
	val gpuTemp: Double?,
	/** bytes a second */
	val down: Double,
	val up: Double,
	val top: List<Task>,
	val alarms: Alarms?,
	val alerts: List<Alert>,
) {
	companion object {
		fun of(json: JsonElement?): Stats? {
			if (json.isNull || json !is JsonObject) return null
			val tasks = json["tasks"]
			val on = tasks is JsonObject
			return Stats(
				json["cpu"].num?.toFloat() ?: 0f, json["cores"].num?.toInt() ?: 0,
				json["cpuHistory"].list.map { it.num?.toFloat() ?: 0f },
				json["memory"].num?.toFloat() ?: 0f, json["memoryUsed"].long, json["memoryTotal"].long,
				json["memoryHistory"].list.map { it.num?.toFloat() ?: 0f },
				json["disks"].list.map { Disk(it["name"].str, it["usage"].num?.toFloat() ?: 0f, it["usedText"].str, it["totalText"].str) },
				json["battery"]["percent"].num?.roundToInt(), (json["battery"]["charging"].num ?: 0.0) > 0 || json["battery"]["charging"].bool,
				on, tasks["temp"].num, tasks["gpu"].num?.toFloat(), tasks["gpuTemp"].num,
				tasks["net"]["down"].num ?: 0.0, tasks["net"]["up"].num ?: 0.0,
				tasks["top"].list.map { Task.of(it) },
				Alarms.of(tasks["alarms"]), tasks["alerts"].list.map(Alert::of),
			)
		}
	}
}

/** A task (`system tasks`, `top`): an app's group or one process. [cpu] in cores (6.12 = 612 %). */
data class Task(
	val key: String, val name: String, val kind: String, val icon: String, val cpu: Double, val mem: Long,
	val threads: Int, val count: Int, val paused: Boolean, val window: Boolean,
) {
	companion object {
		fun of(json: JsonElement?) = Task(
			json["key"].str, json["name"].str.ifEmpty { json["key"].str }, json["kind"].str, json["icon"].str,
			json["cpu"].num ?: 0.0, json["mem"].long, json["threads"].num?.toInt() ?: 0, json["count"].num?.toInt() ?: 1,
			json["paused"].bool, json["window"].bool,
		)
	}
}

/** `system tasks`: one view of the list and how many each view has. */
data class TaskList(val apps: Int, val all: Int, val paused: Int, val items: List<Task>) {
	companion object {
		val Empty = TaskList(0, 0, 0, emptyList())

		fun of(json: JsonElement?) = TaskList(
			json["counts"]["apps"].num?.toInt() ?: 0, json["counts"]["all"].num?.toInt() ?: 0, json["counts"]["paused"].num?.toInt() ?: 0,
			json["items"].list.map(Task::of),
		)
	}
}

/** `system task`: the sheet's numbers. [uptime] in seconds. */
data class TaskDetail(
	val key: String, val name: String, val kind: String, val icon: String, val pid: Long, val threads: Int, val uptime: Long,
	val cpu: Double, val mem: Long, val count: Int, val paused: Boolean, val windows: Int, val command: String,
) {
	companion object {
		fun of(json: JsonElement?) = TaskDetail(
			json["key"].str, json["name"].str, json["kind"].str, json["icon"].str, json["pid"].long, json["threads"].num?.toInt() ?: 0,
			json["uptime"].long, json["cpu"].num ?: 0.0, json["mem"].long, json["count"].num?.toInt() ?: 1, json["paused"].bool,
			json["windows"].list.size, json["command"].str,
		)
	}
}

/** Which alerts the task manager gives (TaskManager settings.alerts), and whether its alerts plugin is on. */
data class Alarms(val plugin: Boolean, val on: Map<String, Boolean>) {
	fun on(kind: String) = on[kind] ?: true

	companion object {
		val KINDS = listOf("heat", "memory", "leak", "busy")

		fun of(json: JsonElement?): Alarms? {
			if (json !is JsonObject) return null
			return Alarms(json["plugin"].bool, (KINDS + "oom").associateWith { kind -> json[kind]?.let { it.bool } ?: true })
		}
	}
}

/** An alert of the task manager, as its desktop notification says it. [at] in ms. */
data class Alert(val id: String, val kind: String, val key: String, val name: String, val text: String, val detail: String, val at: Long) {
	companion object {
		const val FRESH = 30 * 60_000L

		/**
		 * Which of [list] become notifications, oldest first, and the newest seen after: those newer than
		 * [seen] and not older than half an hour. The first look ([seen] < 0) only remembers where it
		 * stands, unless [pushed] (one the PC just sent, new by itself).
		 */
		fun fresh(seen: Long, list: List<Alert>, now: Long, pushed: Boolean = false): Pair<Long, List<Alert>> {
			if (list.isEmpty()) return seen to emptyList()
			val newest = maxOf(seen, list.maxOf { it.at })
			if (seen < 0 && !pushed) return newest to emptyList()
			return newest to list.filter { it.at > seen && now - it.at < FRESH }.sortedBy { it.at }
		}

		fun of(json: JsonElement?) = Alert(
			json["id"].str.ifEmpty { "${json["kind"].str}-${json["at"].long}" }, json["kind"].str, json["key"].str, json["name"].str,
			json["text"].str, json["detail"].str, json["at"].long,
		)
	}
}

data class Package(val name: String, val current: String, val next: String, val aur: Boolean)
data class News(val title: String, val link: String)

/** `updates` (core/phone/UpdatesTopic.qml). [lastCheck] in ms. */
data class Updates(
	val count: Int, val repo: Int, val aur: Int, val packages: List<Package>, val checking: Boolean, val running: Boolean,
	val runningNames: List<String>, val progress: Float, val progressLabel: String, val result: String, val error: String,
	val lastCheck: Long, val rebootNeeded: Boolean, val news: List<News>,
) {
	companion object {
		fun of(json: JsonElement?): Updates? {
			if (json !is JsonObject) return null
			return Updates(
				json["count"].num?.toInt() ?: 0, json["repo"].num?.toInt() ?: 0, json["aur"].num?.toInt() ?: 0,
				json["packages"].list.map { Package(it["name"].str, it["current"].str, it["next"].str, it["source"].str == "aur") },
				json["checking"].bool, json["running"].bool, json["runningNames"].list.map { it.str },
				json["progress"].num?.toFloat() ?: 0f, json["progressLabel"].str, json["result"].str, json["error"].str,
				json["lastCheck"].long, json["rebootNeeded"].bool, json["news"].list.map { News(it["title"].str, it["link"].str) },
			)
		}
	}
}

/** `vpn status` (scripts/phone/pshell_phone/features/vpn.py). */
data class Vpn(
	val host: String, val configured: Boolean, val active: Boolean, val autoconnect: Boolean, val address: String, val network: String,
	val serverAddress: String, val serverPing: Double, val serverLan: String, val clients: List<Client>, val problems: List<Problem>,
) {
	/** [handshake] in s since the epoch; [ping] ms, -1 none */
	data class Client(
		val name: String, val address: String, val enabled: Boolean, val handshake: Long, val rx: Long, val tx: Long,
		val self: Boolean, val online: Boolean, val ping: Double,
	)

	data class Problem(val level: String, val text: String, val hint: String)

	val online get() = clients.count { it.online || it.self && active }

	companion object {
		fun of(json: JsonElement?): Vpn? {
			if (json !is JsonObject) return null
			val tunnel = json["tunnel"]
			val server = json["server"]
			return Vpn(
				json["host"].str, tunnel["configured"].bool, tunnel["active"].bool, tunnel["autoconnect"].bool, tunnel["address"].str,
				json["network"].str.ifEmpty { tunnel["network"].str },
				server["address"].str, server["ping"].num ?: -1.0, server["lan"].str,
				json["clients"].list.map {
					Client(it["name"].str, it["address"].str, it["enabled"].bool, it["handshake"].long, it["rx"].long, it["tx"].long,
						it["self"].bool, it["online"].bool, it["ping"].num ?: -1.0)
				},
				json["problems"].list.map { Problem(it["level"].str, it["text"].str, it["hint"].str) },
			)
		}
	}
}

/** One plugin of a PC (`plugins list`). [missing]: names of required plugins that are off. */
data class Plugin(
	val id: String, val name: String, val category: String, val icon: String, val requires: List<String>,
	val wanted: Boolean, val on: Boolean, val missing: List<String>,
)

data class Plugins(val host: String, val categories: List<String>, val plugins: List<Plugin>) {
	/** A plugin shown under the one it needs (Task manager › Alerts): it requires exactly one plugin of its category. */
	fun parentOf(plugin: Plugin): String? =
		plugin.requires.singleOrNull()?.takeIf { required -> plugins.any { it.id == required && it.category == plugin.category } }

	/** The category's plugins, each followed by the ones under it. */
	fun ordered(category: String): List<Pair<Plugin, Boolean>> {
		val mine = plugins.filter { it.category == category }
		val children = mine.groupBy { parentOf(it) }
		val out = ArrayList<Pair<Plugin, Boolean>>()
		fun add(plugin: Plugin, sub: Boolean, depth: Int) {
			out += plugin to sub
			if (depth < 4) children[plugin.id].orEmpty().forEach { add(it, true, depth + 1) }
		}
		mine.filter { parent -> parentOf(parent).let { it == null || mine.none { other -> other.id == it } } }.forEach { add(it, false, 0) }
		return out
	}

	companion object {
		fun of(json: JsonElement?): Plugins? {
			if (json !is JsonObject) return null
			val list = json["plugins"].list.map {
				Plugin(it["id"].str, it["name"].str.ifEmpty { it["id"].str }, it["category"].str, it["icon"].str, it["requires"].list.map { r -> r.str },
					it["wanted"].bool, it["on"].bool, it["missing"].list.map { m -> m.str })
			}
			val categories = json["categories"].list.map { it.str }.ifEmpty { list.map { it.category }.distinct() }
			return Plugins(json["host"].str, categories, list)
		}

		/** Where another PC differs: id → whether it is on there (only the ids whose state differs). */
		fun differences(mine: Plugins?, other: Plugins?): Map<String, Boolean> {
			if (mine == null || other == null) return emptyMap()
			val there = other.plugins.associate { it.id to it.on }
			return mine.plugins.mapNotNull { plugin -> there[plugin.id]?.takeIf { it != plugin.on }?.let { plugin.id to it } }.toMap()
		}
	}
}

/** The look of a device (sync `looks`, `studio look`): what Studio put on it. */
data class Look(
	val device: String, val wallpaper: String, val wallpaperName: String, val theme: String, val palette: String, val style: String,
	val combination: String, val motion: String, val branch: String, val icons: String, val cursor: String, val cursorSize: Int,
	val background: String, val foreground: String, val colors: List<String>, val at: Long, val json: JsonObject,
) {
	/** "Northern lights · Glass": what it is called, as short as it goes */
	val title: String
		get() = listOf(
			combination.ifEmpty { wallpaperName.substringBeforeLast('.').replace('-', ' ').replace('_', ' ').replaceFirstChar { it.uppercase() } },
			branch.substringAfterLast('/').replaceFirstChar { it.uppercase() },
		).filter { it.isNotEmpty() }.distinct().joinToString(" · ")

	/** Whether taking [other] would change anything here. */
	fun same(other: Look) = wallpaperName == other.wallpaperName && palette == other.palette && style == other.style &&
		combination == other.combination && motion == other.motion && branch == other.branch && icons == other.icons && cursor == other.cursor

	companion object {
		fun of(json: JsonElement?): Look? {
			if (json !is JsonObject || json["device"].str.isEmpty()) return null
			return Look(
				json["device"].str, json["wallpaper"].str, json["wallpaperName"].str.ifEmpty { json["wallpaper"].str.substringAfterLast('/') },
				json["theme"].str, json["palette"].str, json["style"].str, json["combination"].str, json["motion"].str, json["branch"].str,
				json["icons"].str, json["cursor"].str, json["cursorSize"].num?.toInt() ?: 0, json["background"].str, json["foreground"].str,
				json["colors"].list.map { it.str }, json["at"].long, JsonObject(json.filterKeys { !it.startsWith("_") && it != "preview" }),
			)
		}

		/** `GET /api/sync/looks`: every device's look, by device name (the newest record of a name). */
		fun all(page: JsonElement?): Map<String, Look> = page["records"].list
			.filter { !it["fields"]["_deleted"].bool }
			.mapNotNull { of(it["fields"]) }
			.groupBy { it.device.lowercase() }
			.mapValues { (_, looks) -> looks.maxBy { it.at } }
	}
}

/** One source of the picture of the day (`studio dailies`). [preview]/[picture] are `/blob/…` paths of that PC. */
data class Daily(
	val provider: String, val name: String, val title: String, val detail: String, val credit: String, val date: String,
	val video: Boolean, val preview: String, val picture: String, val current: Boolean,
) {
	companion object {
		val PROVIDERS = listOf("bing" to "Bing", "apod" to "NASA", "commons" to "Commons", "wallhaven" to "Wallhaven", "moewalls" to "MoeWalls", "motionbgs" to "MotionBGs")

		fun name(provider: String) = PROVIDERS.firstOrNull { it.first == provider }?.second ?: provider

		/** The answer's sources in [PROVIDERS] order, and the PC's daily source ("" none). */
		fun of(json: JsonElement?): Pair<List<Daily>, String> {
			val found = json["providers"].list.associate { item ->
				item["provider"].str to Daily(
					item["provider"].str, item["name"].str.ifEmpty { name(item["provider"].str) }, item["title"].str, item["detail"].str,
					item["credit"].str, item["date"].str, item["kind"].str == "video", item["preview"].str, item["picture"].str, item["current"].bool,
				)
			}
			val list = PROVIDERS.map { (id, label) -> found[id] ?: Daily(id, label, "", "", "", "", false, "", "", false) } +
				found.values.filter { daily -> PROVIDERS.none { it.first == daily.provider } }
			return list to json["auto"].str
		}
	}
}

/** pcore's own numbers (`GET /api/health/now` › sample), for the Server chip. */
data class Server(val cpu: Double?, val temp: Double?, val load: Double?, val memUsedMb: Double?, val memTotalMb: Double?, val diskUsed: Double?, val diskTotal: Double?) {
	companion object {
		fun of(json: JsonElement?): Server? {
			if (json !is JsonObject) return null
			val total = json["mem_total"].num
			val available = json["mem_available"].num
			return Server(
				json["cpu"].num, json["temp"].num, json["load1"].num,
				if (total != null && available != null) total - available else null, total, json["disk"]["used"].num, json["disk"]["total"].num,
			)
		}
	}
}

/** How numbers are said. */
object Format {
	private fun scaled(bytes: Double, short: Boolean): String {
		val units = if (short) listOf("B", "K", "M", "G", "T") else listOf("B", "KB", "MB", "GB", "TB")
		var value = bytes
		var unit = 0
		while (value >= 1000 && unit < units.lastIndex) {
			value /= 1024
			unit += 1
		}
		val number = if (value >= 100 || unit == 0) value.roundToInt().toString() else "%.1f".format(java.util.Locale.ROOT, value)
		return if (short) "$number ${units[unit]}" else "$number ${units[unit]}"
	}

	/** "1.1 GB" */
	fun bytes(bytes: Long): String = scaled(bytes.toDouble(), false)

	/** "1.1 G", the task list's column */
	fun short(bytes: Long): String = scaled(bytes.toDouble(), true)

	/** "4.1" of MB/s, the unit apart: the facts row says "↓ 4.1" over "MB/s · ↑ 0.3" */
	fun rate(bytes: Double): Pair<String, String> {
		val mb = bytes / (1024 * 1024)
		return if (mb >= 0.1) "%.1f".format(java.util.Locale.ROOT, mb) to "MB/s" else "${(bytes / 1024).roundToInt()}" to "KB/s"
	}

	/** a share of one core as percent: 6.12 → "612 %" */
	fun cores(value: Double) = "${(value * 100).roundToInt()} %"

	fun percent(value: Float) = "${(value * 100).roundToInt()} %"

	/** "1 h 12 min", "40 s", "3 d" */
	fun duration(seconds: Long): String = when {
		seconds < 60 -> "$seconds s"
		seconds < 3600 -> "${seconds / 60} min"
		seconds < 86400 -> if (seconds % 3600 / 60 == 0L) "${seconds / 3600} h" else "${seconds / 3600} h ${seconds % 3600 / 60} min"
		else -> "${seconds / 86400} d"
	}

	/** "12 s ago", from a time in seconds */
	fun ago(epochSeconds: Long, now: Long = System.currentTimeMillis() / 1000): String =
		if (epochSeconds <= 0) tr("never") else tr("%s ago", duration((now - epochSeconds).coerceAtLeast(0)))

	/** "18:02" of a time in ms */
	fun clock(ms: Long): String = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ms))

	/** KiB → "11.2 GB" */
	fun kib(kib: Long) = bytes(kib * 1024)
}

/** An agent session on a PC (topic `agents`): [state] waiting, busy or done; times in ms. */
data class Agent(val pc: String, val pcName: String, val window: Int, val agent: String, val state: String, val topic: String, val question: String, val since: Long, val waitingSince: Long) {
	val waiting: Boolean get() = state == "waiting"

	companion object {
		fun list(pc: String, name: String, data: JsonElement?): List<Agent> = data["agents"].list.map {
			Agent(
				pc, it["host"].str.ifEmpty { name }, it["window"].long.toInt(), it["agent"].str.ifEmpty { "Agent" }, it["state"].str, it["topic"].str,
				it["question"].str, it["since"].long, it["waitingSince"].long,
			)
		}

		fun sorted(list: List<Agent>): List<Agent> = list.sortedWith(compareBy({ !it.waiting }, { it.state != "busy" }, { -maxOf(it.since, it.waitingSince) }))
	}
}
