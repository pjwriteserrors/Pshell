package dev.pshell.core.ideas

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import dev.pshell.core.App
import dev.pshell.core.MainActivity
import dev.pshell.core.R
import dev.pshell.lib.core.As
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.net.URI

data class Mockup(val v: Int, val at: Long, val note: String, val by: String)

data class Category(val id: String, val name: String, val color: String, val order: Int)

data class Idea(
	val id: String, val title: String, val text: String, val cat: String, val link: String, val at: Long,
	val done: Boolean, val todo: Boolean, val state: String, val pc: String, val error: String, val note: String,
	val mockups: List<Mockup>,
) {
	/** a mockup is asked for or being written */
	val building get() = state == "waiting" || state == "working"
}

/** Where a notification, the tile or a share wants the screens to go. */
sealed class IdeaNav {
	data object List : IdeaNav()
	data class Open(val id: String, val v: Int = 0) : IdeaNav()
	data class New(val title: String = "", val text: String = "", val link: String = "", val voice: Boolean = false) : IdeaNav()
}

/**
 * netcore's Ideas: the member's sync collection `ideas` (docs/core.md
 * "Ideas"). `i:<id>` an idea, `c:<id>` a category. An idea that wants a
 * mockup gets `state: waiting`; a PC with Claude Code or the AI worker on the
 * Pi writes it (scripts/sync/ideaai.py), stores the page on pcore and adds
 * `{v, at, note, by}` to `mockups`; pcore's `idea` event brings the
 * notification (phone/Presence).
 */
class Ideas(private val app: App) {
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
	private val core get() = app.core
	private fun auth() = if (core.deviceToken != null) As.Device else As.Session

	private val remote = object : Remote {
		override suspend fun pull(since: Long): JsonElement = core.call("GET", "/api/sync/ideas?since=$since&limit=500", auth = auth())

		override suspend fun push(records: List<Map<String, Any?>>): JsonElement =
			core.call("POST", "/api/sync/ideas", json(mapOf("records" to records, "changes" to emptyList<Any>())), auth())
	}
	private val records = Records(File(app.filesDir, "sync"), remote, "phone-" + (core.deviceId ?: "x").take(12), "ideas")

	val ideas = MutableStateFlow<List<Idea>>(emptyList())
	val cats = MutableStateFlow<List<Category>>(emptyList())
	val nav = MutableStateFlow<IdeaNav?>(null)

	/** the idea a screen shows (its notification stays away while it is open) */
	@Volatile var showing: String? = null

	init {
		app.getSystemService(NotificationManager::class.java)
			.createNotificationChannel(NotificationChannel(CHANNEL, tr("Ideas"), NotificationManager.IMPORTANCE_DEFAULT))
		publish()
		scope.launch { records.version.collect { publish() } }
	}

	private fun publish() {
		val all = records.all()
		ideas.value = all.filterKeys { it.startsWith("i:") }.map { (id, f) -> idea(id, f) }.sortedByDescending { it.at }
		cats.value = all.filterKeys { it.startsWith("c:") }.map { (id, f) ->
			Category(id.removePrefix("c:"), f["name"].str, f["color"].str.ifEmpty { PALETTE[0] }, f["order"].long.toInt())
		}.sortedWith(compareBy({ it.order }, { it.name.lowercase() }))
	}

	private fun idea(id: String, f: JsonObject) = Idea(
		id, f["title"].str, f["text"].str, f["cat"].str, f["link"].str, f["at"].long, f["done"].bool, f["todo"].bool,
		f["state"].str, f["pc"].str, f["error"].str, f["note"].str,
		f["mockups"].list.mapNotNull { m -> m["v"].long.toInt().takeIf { it > 0 }?.let { Mockup(it, m["at"].long, m["note"].str, m["by"].str) } }.sortedBy { it.v },
	)

	fun get(id: String) = ideas.value.firstOrNull { it.id == id }

	fun cat(id: String) = cats.value.firstOrNull { it.id == id }

	/** Sends what waits, then fetches what changed. */
	fun sync() = scope.launch {
		runCatching { records.flush() }
		runCatching { records.pull() }
		seed()
	}

	private fun write(id: String, fields: Map<String, Any?>) {
		records.put(id, fields)
		scope.launch { runCatching { records.flush() } }
	}

	/** The first categories, once: the same ids on every device, so two phones seed the same ones. */
	private fun seed() {
		val prefs = core.prefs
		if (prefs.getBoolean("ideas_seeded", false) || !records.online.value) return
		if (records.all().keys.none { it.startsWith("c:") }) {
			listOf("shell" to "Shell", "phone" to "netcore & apps", "server" to "Server", "proj" to "Projects").forEachIndexed { i, (id, name) ->
				write("c:$id", mapOf("kind" to "cat", "name" to name, "color" to PALETTE[listOf(0, 1, 5, 6)[i]], "order" to i))
			}
		}
		prefs.edit().putBoolean("ideas_seeded", true).apply()
	}

	fun add(title: String, text: String, cat: String, link: String, mockup: Boolean): String {
		val id = "i:" + java.util.UUID.randomUUID().toString().replace("-", "").take(16)
		val fields = mutableMapOf<String, Any?>(
			"kind" to "idea", "title" to title.trim(), "text" to text.trim(), "cat" to cat, "link" to link.trim(),
			"at" to System.currentTimeMillis(), "done" to false, "todo" to false,
		)
		if (mockup) fields += mapOf("state" to "waiting", "note" to "", "error" to "")
		write(id, fields)
		return id
	}

	fun edit(id: String, title: String, text: String) = write(id, mapOf("title" to title.trim(), "text" to text.trim()))

	fun setCat(id: String, cat: String) = write(id, mapOf("cat" to cat))

	fun setDone(id: String, done: Boolean) = write(id, mapOf("done" to done))

	/** A (new version of the) mockup: [note] says what should change. */
	fun requestMockup(id: String, note: String = "") = write(id, mapOf("state" to "waiting", "note" to note.trim(), "error" to ""))

	fun delete(id: String) {
		records.delete(id)
		scope.launch {
			runCatching { records.flush() }
			runCatching { core.call("DELETE", "/api/ideas/$id/mockups", auth = auth()) }
		}
	}

	fun addCat(name: String, color: String) {
		val id = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(30).ifEmpty { "c" } + "-" + (System.currentTimeMillis() % 100000)
		write("c:$id", mapOf("kind" to "cat", "name" to name.trim(), "color" to color, "order" to (cats.value.maxOfOrNull { it.order } ?: -1) + 1))
	}

	fun deleteCat(id: String) {
		ideas.value.filter { it.cat == id }.forEach { records.put(it.id, mapOf("cat" to "")) }
		records.delete("c:$id")
		scope.launch { runCatching { records.flush() } }
	}

	/** The idea (and its newest mockup) into the PC's Tasks.md, over the PC link (`todos add`). */
	fun toTodo(idea: Idea) = scope.launch {
		val link = app.links.preferred(onlyLinked = true) ?: return@launch app.say(tr("No PC reachable"))
		val last = idea.mockups.lastOrNull()
		val text = idea.title + (last?.let { " – " + url(idea.id, it.v) } ?: "")
		try {
			link.call("todos", "add", JsonObject(mapOf("text" to JsonPrimitive(text))))
			write(idea.id, mapOf("todo" to true))
			app.say(tr("Added to Todos"))
		} catch (error: Exception) {
			app.say(app.links.describe(error))
		}
	}

	fun url(id: String, v: Int) = (core.base.value ?: "") + "/api/ideas/$id/v$v.html"

	/** The page's host, for the web view: it may load nothing else. */
	fun host(): String = runCatching { URI(core.base.value ?: "").host }.getOrNull().orEmpty()

	fun headers(): Map<String, String> = core.deviceToken?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap()

	fun openOnPc(id: String, v: Int) = app.links.openOnPreferred(url(id, v))

	// ── pcore's `idea {id, v, title}` (phone/Presence) ──────────────────────
	fun onEvent(event: JsonElement) {
		val id = event["id"].str.takeIf { it.startsWith("i:") } ?: return
		val v = event["v"].long.toInt()
		sync()
		if (app.foreground.value && app.store.watching) {
			if (showing != id) app.say(tr("Mockup ready · %s", event["title"].str))
			return
		}
		notify(id, v, event["title"].str)
	}

	private fun notify(id: String, v: Int, title: String) {
		val code = id.hashCode()
		val open = PendingIntent.getActivity(
			app, code, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
				.putExtra(MainActivity.EXTRA_IDEA, id).putExtra(MainActivity.EXTRA_IDEA_V, v),
			PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
		)
		val revise = PendingIntent.getBroadcast(
			app, code, Intent(app, IdeaReceiver::class.java).setAction(IdeaReceiver.REVISE).putExtra(IdeaReceiver.ID, id),
			PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
		)
		val input = RemoteInput.Builder(IdeaReceiver.NOTE).setLabel(tr("What should change?")).build()
		val notification = Notification.Builder(app, CHANNEL).setSmallIcon(R.drawable.ic_stat).setShowWhen(true)
			.setContentTitle(tr("Mockup ready")).setContentText(if (title.isNotEmpty()) "$title · v$v" else "v$v")
			.setContentIntent(open).setAutoCancel(true)
			.addAction(Notification.Action.Builder(null, tr("Revise"), revise).addRemoteInput(input).build())
			.addAction(Notification.Action.Builder(null, tr("Open"), open).build())
			.build()
		app.getSystemService(NotificationManager::class.java).notify(code, notification)
	}

	fun cancelNotification(id: String) = app.getSystemService(NotificationManager::class.java).cancel(id.hashCode())

	companion object {
		const val CHANNEL = "ideas"
		val PALETTE = listOf("#ff9971", "#86b1ff", "#84d487", "#ffc671", "#ef99dc", "#29dee6", "#b69cff", "#ff7a7a")
	}
}
