package dev.pshell.messages.data

import dev.pshell.lib.ui.tr
import android.content.Context
import android.net.Uri
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.link.PcState
import dev.pshell.lib.nas.Nas
import dev.pshell.lib.nas.NasError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate

/**
 * A mail sent in a chat, from Send until the PC has it: shown at once as a
 * bubble, its files uploaded first, then the PC's `send`. [linked] are the
 * ids of the picks that go as NAS links; [uploaded] (pick → path of [pc]),
 * [nasPaths] (pick → where on the NAS) and [links] (pick → url) are what is
 * done already, so another try goes on where the last one stopped.
 */
data class Sending(
	val id: String, val key: String, val account: String, val from: String, val to: List<String>, val subject: String, val text: String,
	val reply: String, val picks: List<Pick>, val linked: List<String>, val at: Long, val state: String = WAITING, val error: String = "",
	val pc: String = "", val uploaded: Map<String, String> = emptyMap(), val nasPaths: Map<String, String> = emptyMap(),
	val links: Map<String, String> = emptyMap(), val sentAt: Long = 0,
) {
	/** what goes up from the phone: its files, to the PC or the NAS */
	val total get() = picks.filter { !it.fromNas }.sumOf { it.size }

	/** what is up already */
	val doneBefore get() = picks.filter { !it.fromNas && (it.id in uploaded || it.id in links) }.sumOf { it.size }

	fun json(): JsonObject = json(mapOf(
		"id" to id, "key" to key, "account" to account, "from" to from, "to" to to, "subject" to subject, "text" to text, "reply" to reply,
		"picks" to picks.map { it.json() }, "linked" to linked, "at" to at, "state" to state, "error" to error, "pc" to pc,
		"uploaded" to uploaded, "nasPaths" to nasPaths, "links" to links, "sentAt" to sentAt,
	)) as JsonObject

	companion object {
		const val WAITING = "waiting"
		const val SENDING = "sending"
		const val FAILED = "failed"
		const val SENT = "sent"

		private fun map(json: JsonElement?): Map<String, String> = (json as? JsonObject).orEmpty().mapValues { it.value.str }

		fun of(json: JsonElement?): Sending? {
			val id = json["id"].str.ifEmpty { return null }
			return Sending(
				id, json["key"].str, json["account"].str, json["from"].str, json["to"].list.map { it.str }, json["subject"].str, json["text"].str,
				json["reply"].str, Pick.list(json["picks"]), json["linked"].list.map { it.str }, json["at"].long, json["state"].str.ifEmpty { WAITING },
				json["error"].str, json["pc"].str, map(json["uploaded"]), map(json["nasPaths"]), map(json["links"]), json["sentAt"].long,
			)
		}

		/** what was kept: one under way when the app went is waiting again, the sent ones are gone after a while */
		fun restore(list: List<Sending>, now: Long): List<Sending> = list
			.filterNot { it.state == SENT && now - it.sentAt > SHOWN_SENT }
			.map { if (it.state == SENDING) it.copy(state = WAITING) else it }

		/** whether a failure is one of being offline (it waits and tries again) or of the mail itself (it says so) */
		fun waits(error: Throwable): Boolean = when (error) {
			is LinkError -> error.code in setOf("offline", "timeout", "unreachable", "old-core")
			is NasError -> error.status == 0 || error.status >= 500
			is IOException -> true
			else -> false
		}

		const val SHOWN_SENT = 120_000L

		/** how long a NAS link of a mail holds: 30 days */
		const val LINK_HOURS = 30 * 24
	}
}

/**
 * The mails sent from the phone's chats and the files picked for those not
 * sent yet (docs/messages-app.md › Attachments). Kept in the app (outbox.json,
 * the picks in its prefs), not on pcore: the files are the phone's.
 */
class Outbox(private val context: Context, private val repo: Repo) {
	private val file = File(context.filesDir, "outbox.json")
	private val copies = File(context.filesDir, "outgoing")
	val nas by lazy { Nas(context, repo.core) }

	/** where the camera's photos for mails lie (until sent or taken away) */
	val camera = File(context.filesDir, "camera")
	private val running = Mutex()

	val entries = MutableStateFlow<List<Sending>>(emptyList())

	/** bytes up so far of the one sending now: id → bytes */
	val progress = MutableStateFlow<Map<String, Long>>(emptyMap())

	/** the files picked in a chat and not sent yet: chat → picks (this phone only) */
	val picks = MutableStateFlow<Map<String, List<Pick>>>(emptyMap())

	init {
		runCatching {
			entries.value = Sending.restore(parseJson(file.readText()).list.mapNotNull(Sending::of), System.currentTimeMillis())
		}
		runCatching {
			val kept = parseJson(repo.prefs.getString("picks", null) ?: "{}") as? JsonObject
			picks.value = kept.orEmpty().mapValues { Pick.list(it.value) }.filterValues { it.isNotEmpty() }
		}
	}

	fun start() {
		repo.scope.launch { repo.core.pcs.collect { if (repo.pc(it) != null && entries.value.any { e -> e.state == Sending.WAITING }) kick() } }
		for (entry in entries.value.filter { it.state == Sending.SENT }) forgetLater(entry.id)
	}

	// ── the chips ──────────────────────────────────────────────────────────
	fun picksOf(key: String) = picks.value[key].orEmpty()

	fun setPicks(key: String, list: List<Pick>) {
		picks.value = if (list.isEmpty()) picks.value - key else picks.value + (key to list)
		repo.prefs.edit().putString("picks", JsonObject(picks.value.mapValues { (_, l) -> JsonArray(l.map { it.json() }) }).toString()).apply()
	}

	// ── sending ────────────────────────────────────────────────────────────
	/** a mail of a chat: shown at once, sent when a PC is there */
	suspend fun add(key: String, account: String, from: String, to: List<String>, subject: String, text: String, reply: String, chosen: List<Pick>) {
		val id = "${System.currentTimeMillis()}-${Repo.hex(3)}"
		val split = MailPlan.split(chosen)
		// what goes in the mail is copied into the app, so it can wait for a PC
		val kept = withContext(Dispatchers.IO) {
			chosen.map { pick ->
				if (pick.fromNas || pick in split.linked || pick.uri.startsWith("file:")) return@map pick
				runCatching {
					val folder = File(copies, id).apply { mkdirs() }
					val target = File(folder, MailPlan.freeName(pick.name, folder.list().orEmpty().toSet()))
					open(pick).use { input -> target.outputStream().use { input.copyTo(it) } }
					pick.copy(uri = Uri.fromFile(target).toString())
				}.getOrDefault(pick)
			}
		}
		val entry = Sending(id, key, account, from, to, subject, text, reply, kept, split.linked.map { it.id }, System.currentTimeMillis())
		change { it + entry }
		setPicks(key, emptyList())
		kick()
	}

	fun retry(id: String) {
		change { list -> list.map { if (it.id == id) it.copy(state = Sending.WAITING, error = "") else it } }
		kick()
	}

	fun remove(id: String) {
		val entry = entries.value.firstOrNull { it.id == id }
		change { list -> list.filterNot { it.id == id } }
		File(copies, id).deleteRecursively()
		entry?.picks?.forEach(::discard)
	}

	/** a photo of the camera that is not needed any more */
	fun discard(pick: Pick) {
		val path = Uri.parse(pick.uri).takeIf { it.scheme == "file" }?.path ?: return
		if (path.startsWith(camera.path + "/")) File(path).delete()
	}

	fun kick() = repo.scope.launch { drain() }

	/** every waiting mail, one after another, while a PC is there */
	suspend fun drain() = running.withLock {
		while (true) {
			val entry = entries.value.firstOrNull { it.state == Sending.WAITING } ?: break
			val pc = repo.pc() ?: break
			update(entry.copy(state = Sending.SENDING, error = ""))
			try {
				send(entry.copy(state = Sending.SENDING), pc)
			} catch (error: Exception) {
				val waits = Sending.waits(error)
				val now = entries.value.firstOrNull { it.id == entry.id } ?: break
				update(now.copy(state = if (waits) Sending.WAITING else Sending.FAILED, error = if (waits) "" else repo.describe(error)))
				if (waits) break
			} finally {
				progress.value = progress.value - entry.id
			}
		}
	}

	private suspend fun send(start: Sending, pc: PcState) {
		// another PC than the last try's: what went up to that one is not here
		var e = if (start.pc != pc.id) start.copy(pc = pc.id, uploaded = emptyMap()) else start
		update(e)
		var base = e.doneBefore
		progress.value = progress.value + (e.id to base)
		fun moved(bytes: Long) {
			progress.value = progress.value + (e.id to base + bytes)
		}

		// big ones: onto the NAS, a link for each
		for (pick in e.picks.filter { it.id in e.linked && it.id !in e.links }) {
			if (nas.resolve() == null) throw LinkError("offline", tr("The NAS is not reachable"))
			val path = if (pick.fromNas) pick.nas else e.nasPaths[pick.id] ?: run {
				val folder = MailPlan.nasFolder(LocalDate.now().toString())
				val taken = nas.ls(folder).map { it.name }.toSet() + e.nasPaths.values.filter { it.startsWith("$folder/") }.map { it.substringAfterLast('/') }
				"$folder/${MailPlan.freeName(pick.name, taken)}".also { e = e.copy(nasPaths = e.nasPaths + (pick.id to it)); update(e) }
			}
			if (!pick.fromNas) nas.upload({ open(pick) }, pick.size, System.currentTimeMillis(), path, progress = ::moved)
			val url = nas.share(listOf(path), Sending.LINK_HOURS, "Mail")
			e = e.copy(links = e.links + (pick.id to url))
			update(e)
			if (!pick.fromNas) base += pick.size
			moved(0)
		}

		// the rest: up to the PC, into a folder of its own
		val mailed = e.picks.filter { it.id !in e.linked }
		val up = mailed.filter { !it.fromNas && it.id !in e.uploaded }
		if (up.isNotEmpty()) {
			val ticket = repo.call("uploadTicket", timeout = 20)["ticket"].str.ifEmpty { throw LinkError("failed", "The PC took no files") }
			for (pick in up) {
				val answer = withContext(Dispatchers.IO) {
					repo.core.upload(pc.id, pick.name, open(pick), pick.size, pick.type.ifEmpty { "application/octet-stream" }, mapOf("ticket" to ticket), ::moved)
				}
				val path = answer["path"].str.ifEmpty { throw LinkError("failed", tr("%s did not arrive", pick.name)) }
				e = e.copy(uploaded = e.uploaded + (pick.id to path))
				update(e)
				base += pick.size
				moved(0)
			}
		}

		val links = e.picks.filter { it.id in e.links }.map { it to e.links.getValue(it.id) }
		val args = mutableMapOf<String, Any?>(
			"key" to e.key, "account" to e.account, "from" to e.from, "to" to e.to, "text" to MailPlan.withLinks(e.text, links),
			"mode" to if (e.reply.isNotEmpty()) "replyAll" else "new",
			"files" to mailed.filter { !it.fromNas }.mapNotNull { e.uploaded[it.id] }, "nas" to mailed.filter { it.fromNas }.map { it.nas },
		)
		if (e.reply.isNotEmpty()) args["reply"] = e.reply
		if (e.subject.isNotEmpty()) args["subject"] = e.subject
		repo.call("send", args)
		update(e.copy(state = Sending.SENT, sentAt = System.currentTimeMillis()))
		File(copies, e.id).deleteRecursively()
		e.picks.forEach(::discard)
		forgetLater(e.id)
	}

	private fun forgetLater(id: String) = repo.scope.launch {
		val entry = entries.value.firstOrNull { it.id == id } ?: return@launch
		delay((Sending.SHOWN_SENT - (System.currentTimeMillis() - entry.sentAt)).coerceAtLeast(0))
		change { list -> list.filterNot { it.id == id && it.state == Sending.SENT } }
	}

	private fun open(pick: Pick): InputStream =
		context.contentResolver.openInputStream(Uri.parse(pick.uri)) ?: throw IllegalStateException("${pick.name} can no longer be read")

	private fun update(entry: Sending) = change { list -> list.map { if (it.id == entry.id) entry else it } }

	@Synchronized
	private fun change(how: (List<Sending>) -> List<Sending>) {
		entries.value = how(entries.value)
		val text = JsonArray(entries.value.map { it.json() }).toString()
		runCatching { file.writeText(text) }
	}
}
