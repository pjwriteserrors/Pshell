package dev.pshell.remote.data

import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.isNull
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// The topics of the phone daemon and the shell (mobile/protocol/protocol.json,
// core/phone/*Topic.qml) and pcore's power and canvas, read without a schema.

/** a `{"$blob"}` of the shell, as the daemon hands it out: `/blob/<token>` */
private fun blob(json: JsonElement?): String? = json.str.takeIf { it.startsWith("/blob/") }

/** a number that is one: NaN and the infinities (Python's json writes them) count as missing */
private val JsonElement?.finite: Double? get() = num?.takeIf { it.isFinite() }

/** topic `media` (core/phone/MediaTopic.qml) */
data class Media(
	val has: Boolean, val playing: Boolean, val title: String, val artist: String, val album: String, val art: String?,
	val length: Double, val position: Double, val positionAt: Long, val rate: Double,
	val canSeek: Boolean, val canNext: Boolean, val canPrevious: Boolean, val canControl: Boolean,
	val player: String, val players: List<Player>,
) {
	data class Player(val name: String, val playing: Boolean, val current: Boolean)

	/** where it is now: the snapshot holds a position at a time, playing counts on */
	fun positionAt(now: Long): Double {
		val at = if (playing && positionAt > 0) position + (now - positionAt) / 1000.0 * rate else position
		if (!at.isFinite()) return 0.0
		return if (length > 0) at.coerceIn(0.0, length) else at.coerceAtLeast(0.0)
	}

	/** how far through, 0..1 (0 without a length) */
	fun progress(now: Long): Float = if (length > 0) (positionAt(now) / length).toFloat().takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f else 0f

	companion object {
		fun of(json: JsonElement?): Media? {
			if (json !is JsonObject) return null
			return Media(
				json["has"].bool, json["playing"].bool, json["title"].str, json["artist"].str, json["album"].str, blob(json["art"]),
				json["length"].finite?.coerceAtLeast(0.0) ?: 0.0, json["position"].finite?.coerceAtLeast(0.0) ?: 0.0,
				json["positionAt"].finite?.toLong() ?: 0L, json["rate"].finite ?: 1.0,
				json["canSeek"].bool, json["canNext"].bool, json["canPrevious"].bool, json["canControl"].bool,
				json["player"].str, json["players"].list.map { Player(it["name"].str, it["playing"].bool, it["current"].bool) },
			)
		}
	}
}

/** topic `sound` (core/phone/SoundTopic.qml) */
data class Sound(val volume: Double, val muted: Boolean, val sink: String, val sinks: List<Sink>, val streams: List<Stream>) {
	data class Sink(val name: String, val title: String, val active: Boolean, val headphones: Boolean)
	data class Stream(val id: Long, val name: String, val title: String, val volume: Double, val muted: Boolean)

	companion object {
		fun of(json: JsonElement?): Sound? {
			if (json !is JsonObject) return null
			return Sound(
				json["volume"].finite ?: 0.0, json["muted"].bool, json["sink"].str,
				json["sinks"].list.map { Sink(it["name"].str, it["title"].str.ifEmpty { it["name"].str }, it["active"].bool, it["headphones"].bool) },
				json["streams"].list.map { Stream(it["id"].long, it["name"].str, it["title"].str, it["volume"].finite ?: 0.0, it["muted"].bool) },
			)
		}
	}
}

/** topic `windows` (core/phone/WindowsTopic.qml) */
data class Windows(val outputs: List<Output>, val workspaces: List<Workspace>, val windows: List<Window>) {
	data class Output(val name: String, val x: Int, val y: Int, val width: Int, val height: Int)
	data class Workspace(val id: Long, val idx: Int, val name: String, val output: String, val active: Boolean, val focused: Boolean)
	data class Window(val id: Long, val title: String, val app: String, val icon: String?, val workspace: Long, val focused: Boolean)

	fun workspace(id: Long) = workspaces.firstOrNull { it.id == id }

	companion object {
		fun of(json: JsonElement?): Windows? {
			if (json !is JsonObject) return null
			return Windows(
				json["outputs"].list.map { Output(it["name"].str, it["x"].long.toInt(), it["y"].long.toInt(), it["width"].long.toInt(), it["height"].long.toInt()) },
				json["workspaces"].list.map { Workspace(it["id"].long, it["idx"].long.toInt(), it["name"].str, it["output"].str, it["active"].bool, it["focused"].bool) },
				json["windows"].list.map { Window(it["id"].long, it["title"].str, it["app"].str, blob(it["icon"]), it["workspace"].long, it["focused"].bool) },
			)
		}
	}
}

/** topic `quick` (core/phone/QuickTopic.qml): what the PC has, null where it has not */
data class Quick(
	val dnd: Boolean?, val keepAwake: Boolean?, val backlight: Double?, val monitors: List<Monitor>, val bluetooth: Boolean?,
) {
	/** a monitor's brightness over DDC; [bus] goes back as it came */
	data class Monitor(val bus: JsonElement?, val label: String, val value: Double)

	companion object {
		fun of(json: JsonElement?): Quick? {
			if (json !is JsonObject) return null
			fun on(key: String) = json[key].takeUnless { it.isNull }?.let { it["on"].bool }
			return Quick(
				on("dnd"), on("keepAwake"), json["backlight"].takeUnless { it.isNull }?.let { it["value"].num },
				json["monitors"].list.map { Monitor(it["bus"], it["label"].str, it["value"].num ?: 0.0) },
				json["bluetooth"].takeUnless { it.isNull }?.let { it["powered"].bool },
			)
		}
	}
}

/** topic `session` (core/phone/SessionTopic.qml) */
data class Session(
	val locked: Boolean, val host: String, val canLock: Boolean, val canPower: Boolean,
	val canLaser: Boolean, val laser: Boolean, val slides: Slides?,
) {
	data class Slides(val title: String, val page: Int, val pages: Int)

	companion object {
		fun of(json: JsonElement?): Session? {
			if (json !is JsonObject) return null
			val slides = json["slides"].takeUnless { it.isNull }?.let { Slides(it["title"].str, it["page"].long.toInt(), it["pages"].long.toInt()) }
			return Session(json["locked"].bool, json["host"].str, json["canLock"].bool, json["canPower"].bool, json["canLaser"].bool, json["laser"].bool, slides)
		}
	}
}

/** topic `recording` */
data class Recording(val active: Boolean) {
	companion object {
		fun of(json: JsonElement?): Recording? = (json as? JsonObject)?.let { Recording(it["active"].bool) }
	}
}

/** topic `commands` (scripts/phone/pshell_phone/features/commands.py): the member's own tiles */
data class UserCommand(
	val id: String, val label: String, val icon: String, val color: String, val confirm: Boolean, val output: Boolean,
	val fields: List<Field>, val on: Boolean?, val text: String,
) {
	data class Field(val id: String, val label: String, val type: String, val options: List<String>)

	companion object {
		fun list(json: JsonElement?): List<UserCommand> {
			val states = json["states"]
			return json["tiles"].list.filter { it["id"].str.isNotEmpty() && !it["terminal"].bool }.map {
				val id = it["id"].str
				val state = states[id]
				UserCommand(
					id, it["label"].str.ifEmpty { id }, it["icon"].str, it["color"].str, it["confirm"].bool, it["output"].bool,
					it["fields"].list.map { f -> Field(f["id"].str, f["label"].str, f["type"].str, f["options"].list.map { o -> o.str }) },
					state.takeUnless { s -> s.isNull }?.let { s -> s["on"].bool }, state["text"].str,
				)
			}
		}
	}
}

/** a PC as pcore's remote power sees it (`:lib:stream`) */
typealias PowerPc = dev.pshell.lib.stream.PowerPc

/** pcore's canvas (`GET /api/canvas`, docs/core.md "Canvas") */
data class CanvasState(val devices: List<Device>, val scenes: List<Scene>) {
	/** [raw]: the monitors as pcore keeps them, for saving them as a scene */
	data class Device(val id: String, val name: String, val online: Boolean, val outputs: List<Output>, val history: List<Snapshot>, val raw: JsonElement? = null)

	/** a monitor: a canvas (camera, zoom, windows) or tiling (the active workspace's windows) */
	data class Output(
		val name: String, val canvas: Boolean, val viewW: Double, val viewH: Double, val zoom: Double,
		val cameraX: Double, val cameraY: Double, val windows: List<Win>, val workspace: String,
	) {
		/** the world rectangle the monitor shows */
		val worldW get() = if (canvas) viewW / zoom.coerceAtLeast(0.05) else viewW
		val worldH get() = if (canvas) viewH / zoom.coerceAtLeast(0.05) else viewH
	}

	data class Win(val id: Long, val app: String, val title: String, val x: Double, val y: Double, val w: Double, val h: Double, val focused: Boolean)
	data class Snapshot(val id: String, val at: Double, val windows: Int)
	data class Scene(val id: String, val name: String)

	fun device(id: String) = devices.firstOrNull { it.id == id }

	companion object {
		private fun pair(json: JsonElement?): Pair<Double, Double> = (json.list.getOrNull(0).num ?: 0.0) to (json.list.getOrNull(1).num ?: 0.0)

		private fun win(it: JsonElement): Win {
			val (x, y) = pair(it["pos"])
			val (w, h) = pair(it["size"])
			return Win(it["id"].long, it["app_id"].str, it["title"].str, x, y, w, h, it["focused"].bool)
		}

		fun output(o: JsonElement): Output {
			val (vw, vh) = pair(o["view"])
			val canvas = o["mode"].str == "canvas"
			return if (canvas) {
				val (cx, cy) = pair(o["camera"])
				Output(o["output"].str, true, vw, vh, o["zoom"].num ?: 1.0, cx, cy, o["windows"].list.map(::win), "")
			} else {
				val active = o["workspaces"].list.firstOrNull { it["active"].bool }
				Output(o["output"].str, false, vw, vh, 1.0, 0.0, 0.0, active?.get("windows").list.map(::win),
					active?.let { it["name"].str.ifEmpty { it["idx"].str } }.orEmpty())
			}
		}

		fun of(json: JsonElement?): CanvasState = CanvasState(
			json["devices"].list.map { d ->
				Device(d["id"].str, d["name"].str, d["online"].bool, d["outputs"].list.map(::output),
					d["history"].list.map { Snapshot(it["id"].str, it["at"].num ?: 0.0, it["windows"].long.toInt()) }, d["outputs"])
			},
			json["scenes"].list.map { Scene(it["id"].str, it["name"].str) },
		)
	}
}
