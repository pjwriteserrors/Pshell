package dev.pshell.remote.widget

import android.content.Context
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.remote.App
import dev.pshell.remote.data.CanvasState
import dev.pshell.remote.data.Media
import dev.pshell.remote.data.Pc
import dev.pshell.remote.data.Tile
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/**
 * What the widgets draw: the last the app saw (what plays, the PCs, the
 * scenes, which tiles are lit, the member's commands), kept on disk since a
 * widget is drawn without the app in front.
 */
class WidgetCache(context: Context) {
	private val prefs = context.getSharedPreferences("widget-cache", Context.MODE_PRIVATE)
	val artFile = File(context.filesDir, "widget-art")

	data class Playing(val title: String, val artist: String, val playing: Boolean, val pc: String, val art: String)
	data class PcLook(val id: String, val name: String, val kind: String, val awake: Boolean, val linked: Boolean, val steer: Boolean = true)

	fun playing(): Playing? {
		val json = parseJson(prefs.getString("media", null) ?: return null)
		if (json["title"].str.isEmpty()) return null
		return Playing(json["title"].str, json["artist"].str, json["playing"].bool, json["pc"].str, json["art"].str)
	}

	/** what plays now; the art is fetched once per picture */
	suspend fun media(media: Media, app: App) {
		val before = playing()
		val pc = app.remote.pc.value?.name.orEmpty()
		val art = media.art.orEmpty()
		val title = if (media.has) media.title.ifEmpty { media.player } else ""
		val changed = before?.title != title || before.playing != media.playing || before.art != art || before.artist != media.artist
		if (!changed) return
		if (art.isNotEmpty() && art != before?.art) {
			app.core.blob(app.remote.pcId, art)?.let { runCatching { artFile.writeBytes(it) } }
		} else if (art.isEmpty()) artFile.delete()
		prefs.edit().putString("media", JsonObject(mapOf(
			"title" to JsonPrimitive(title), "artist" to JsonPrimitive(media.artist), "playing" to JsonPrimitive(media.playing),
			"pc" to JsonPrimitive(pc), "art" to JsonPrimitive(art),
		)).toString()).apply()
		Widgets.update(app)
	}

	fun pcs(): List<PcLook> = parseJson(prefs.getString("pcs", null) ?: "[]").list.map {
		PcLook(it["id"].str, it["name"].str, it["kind"].str, it["awake"].bool, it["linked"].bool, it["steer"].let { s -> s == null || s.bool })
	}

	fun pcs(list: List<Pc>) {
		prefs.edit().putString("pcs", JsonArray(list.map {
			JsonObject(mapOf("id" to JsonPrimitive(it.id), "name" to JsonPrimitive(it.name), "kind" to JsonPrimitive(it.kind),
				"awake" to JsonPrimitive(it.awake), "linked" to JsonPrimitive(it.linked), "steer" to JsonPrimitive(it.steer)))
		}).toString()).apply()
	}

	fun scenes(): List<CanvasState.Scene> = parseJson(prefs.getString("scenes", null) ?: "[]").list.map { CanvasState.Scene(it["id"].str, it["name"].str) }

	fun scenes(list: List<CanvasState.Scene>) {
		prefs.edit().putString("scenes", JsonArray(list.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "name" to JsonPrimitive(it.name))) }).toString()).apply()
	}

	fun lit(): Set<String> = prefs.getStringSet("lit", emptySet()).orEmpty()

	/** true when it changed */
	fun lit(ids: Set<String>): Boolean {
		if (ids == lit()) return false
		prefs.edit().putStringSet("lit", ids).apply()
		return true
	}

	fun commands(): List<Tile> = parseJson(prefs.getString("commands", null) ?: "[]").list.map { Tile(it["id"].str, it["label"].str, it["icon"].str) }

	fun commands(tiles: List<Tile>) {
		prefs.edit().putString("commands", JsonArray(tiles.map {
			JsonObject(mapOf("id" to JsonPrimitive(it.id), "label" to JsonPrimitive(it.label), "icon" to JsonPrimitive(it.icon)))
		}).toString()).apply()
	}
}
