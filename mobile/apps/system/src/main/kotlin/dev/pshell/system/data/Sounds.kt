package dev.pshell.system.data

import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

data class SoundPack(val id: String, val name: String, val author: String, val description: String) {
	/** the line under the name */
	val line: String get() = description.ifEmpty { author }
}

/** A moment of the shell that has a sound; [pack]: the name of the pack its sound comes from now. */
data class Moment(val id: String, val kind: String, val title: String, val subtitle: String, val pack: String, val on: Boolean)

/** The PC's own sounds (link topic `sounds`, core/phone/SoundsTopic.qml). */
data class Sounds(
	/** "all", "buttons", "system", "off" */
	val mode: String,
	val volume: Float,
	val quietDnd: Boolean,
	val pack: String,
	val packs: List<SoundPack>,
	val moments: List<Moment>,
	val modified: Boolean,
) {
	val on: Int get() = moments.count { it.on }

	/** the moment switched, before the PC says so */
	fun switched(id: String, value: Boolean) = copy(moments = moments.map { if (it.id == id) it.copy(on = value) else it }, modified = true)

	companion object {
		val MODES get() = listOf("off" to tr("Off"), "buttons" to tr("Buttons"), "all" to tr("All"))

		fun of(json: JsonElement?): Sounds? {
			if (json !is JsonObject || json["mode"].str.isEmpty()) return null
			return Sounds(
				json["mode"].str, (json["volume"].num ?: 0.6).toFloat().coerceIn(0f, 1f), json["quietDnd"].bool, json["pack"].str,
				json["packs"].list.map { SoundPack(it["id"].str, it["name"].str.ifEmpty { it["id"].str }, it["author"].str, it["description"].str) },
				json["moments"].list.map { Moment(it["id"].str, it["kind"].str, it["title"].str, it["subtitle"].str, it["pack"].str, it["on"].bool) },
				json["modified"].bool,
			)
		}
	}
}
