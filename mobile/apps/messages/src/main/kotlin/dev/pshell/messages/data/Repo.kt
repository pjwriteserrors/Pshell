package dev.pshell.messages.data

import dev.pshell.lib.ui.tr
import android.content.Context
import android.content.SharedPreferences
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.link.PcState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.security.SecureRandom

/** What the assistant wrote: the text, and the model that wrote it. */
data class Help(val text: String, val model: String, val isDefault: Boolean)

/**
 * The Messages app's data (docs/messages-app.md):
 * - the mail from the PC's mail daemon through the base app's link (topic
 *   `messages`, core/phone/MessagesTopic.qml), kept as it was last seen so the
 *   chats are there while no PC is on;
 * - snoozed chats, drafts and the notify levels as the sync collection `mail`,
 *   the customers as `customers` (scripts/sync/adapters.py), both through pcore;
 * - newsletters (topic `newsletters`), identities from the vault
 *   (`secret("identities")`) with their codes from the PC (topic `identities`);
 * - a parcel number to core's watches (the Calendar app's parcels).
 */
@OptIn(FlowPreview::class)
class Repo(private val context: Context, val core: CoreConnection, val scope: CoroutineScope) {
	val prefs: SharedPreferences = context.getSharedPreferences("messages-app", Context.MODE_PRIVATE)
	private val node: String = prefs.getString("node", null) ?: ("phone-" + hex(8)).also { prefs.edit().putString("node", it).apply() }
	val mail = Records(File(context.filesDir, "sync"), CoreRemote(core.api, "mail") { ready() }, node, "mail")
	val customerRecords = Records(File(context.filesDir, "sync"), CoreRemote(core.api, "customers") { ready() }, node, "customers")
	private val cacheFile = File(context.filesDir, "messages.json")
	private val threadsFile = File(context.filesDir, "threads.json")

	val snapshot = MutableStateFlow(Snapshot.Empty)

	/** whether [snapshot] is what a PC shows now (false: the last one seen) */
	val live = MutableStateFlow(false)

	/** when the last snapshot came, ms */
	val seenAt = MutableStateFlow(0L)

	/** the mails of chats opened before, for when no PC is on: chat → mails */
	val threads = MutableStateFlow<Map<String, List<Mail>>>(emptyMap())

	val snoozed = MutableStateFlow<Map<String, Long>>(emptyMap())
	val drafts = MutableStateFlow<Map<String, Draft>>(emptyMap())
	val levels = MutableStateFlow<Map<String, String>>(emptyMap())
	val customers = MutableStateFlow<List<Customer>>(emptyList())

	val letters = MutableStateFlow(Letters.Empty)
	val identities = MutableStateFlow<List<Identity>>(emptyList())
	val identityState = MutableStateFlow("")
	val codes = MutableStateFlow<Map<String, Code>>(emptyMap())

	val message = MutableStateFlow<String?>(null)

	/** the open chat, while the app shows one */
	val opened = MutableStateFlow("")

	/** mails of the chats on their way, with their files, and the files picked for the next */
	val outbox = Outbox(context, this)

	init {
		runCatching { Snapshot.of(parseJson(cacheFile.readText()))?.let { snapshot.value = it.copy(open = null) } }
		seenAt.value = prefs.getLong("seen-at", 0L)
		runCatching {
			val saved = parseJson(threadsFile.readText()) as? JsonObject
			threads.value = saved.orEmpty().mapValues { (_, list) -> list.list.map(Mail::of) }
		}
		recompute()
		scope.launch { mail.version.debounce(60).collect { recompute() } }
		scope.launch { customerRecords.version.debounce(60).collect { recompute() } }
	}

	private fun recompute() {
		val records = mail.all()
		snoozed.value = Shared.snoozed(records)
		drafts.value = Shared.drafts(records)
		levels.value = Shared.levels(records)
		customers.value = Shared.customers(customerRecords.all())
	}

	fun say(text: String) {
		message.value = text
	}

	fun describe(error: Throwable): String = when {
		error is LinkError && error.code == "offline" -> tr("No PC is connected")
		error is LinkError && error.code == "plugin-off" -> tr("Mail is off on the PC")
		error is LinkError && error.code == "timeout" -> tr("The PC did not answer")
		error is ApiError && error.status == 0 -> tr("pcore is not reachable")
		else -> error.message ?: tr("Failed")
	}

	// ── pcore ──────────────────────────────────────────────────────────────
	private suspend fun ready() {
		if (core.where.value.base == null) withTimeoutOrNull(8000) { core.where.first { it.base != null } }
	}

	suspend fun refresh() {
		for (records in listOf(mail, customerRecords)) {
			runCatching { records.flush() }
			runCatching { records.pull() }
		}
	}

	fun refreshSoon(): Job = scope.launch { refresh() }

	private fun flushSoon() {
		scope.launch {
			runCatching { mail.flush() }
			runCatching { customerRecords.flush() }
		}
	}

	// ── the PC ─────────────────────────────────────────────────────────────
	/** the PC whose mail daemon is asked: a linked one with mail on, the one used last first */
	fun pc(pcs: List<PcState> = core.pcs.value): PcState? {
		val usable = pcs.filter { it.linked && (it.plugins.isEmpty() || (it.on("messages") && it.on("mail"))) }
		return usable.firstOrNull { it.id == prefs.getString("pc", null) } ?: usable.firstOrNull()
	}

	/** A snapshot of the topic `messages` came (null: the PC went). */
	fun take(json: JsonElement?) {
		val next = Snapshot.of(json)
		if (next == null || json !is JsonObject) {
			live.value = false
			return
		}
		snapshot.value = next
		live.value = true
		seenAt.value = System.currentTimeMillis()
		val open = json["open"] as? JsonObject
		val mails = open?.get("messages") as? JsonArray
		val keep = open != null && !open["loading"].bool && !mails.isNullOrEmpty()
		if (keep) {
			val id = open!!["id"].str
			kept = JsonObject((kept - id).entries.toList().takeLast(39).associate { it.key to it.value } + (id to mails!!))
			threads.value = kept.mapValues { (_, list) -> list.list.map(Mail::of) }
		}
		val text = JsonObject(json - "open").toString()
		val keptText = if (keep) kept.toString() else null
		scope.launch(Dispatchers.IO) {
			runCatching {
				cacheFile.writeText(text)
				prefs.edit().putLong("seen-at", seenAt.value).apply()
				if (keptText != null) threadsFile.writeText(keptText)
			}
		}
	}

	/** the mails of the chats opened last (at most 40), as the topic sent them */
	private var kept: JsonObject = runCatching { parseJson(threadsFile.readText()) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())

	suspend fun call(action: String, args: Map<String, Any?> = emptyMap(), topic: String = "messages", timeout: Int = 20): JsonElement? {
		val pc = pc() ?: throw LinkError("offline", tr("No PC is connected"))
		prefs.edit().putString("pc", pc.id).apply()
		return core.call(pc.id, topic, action, json(args) as JsonObject, timeout)
	}

	/** a call whose failure is said, not thrown */
	fun act(action: String, args: Map<String, Any?> = emptyMap(), topic: String = "messages", done: (JsonElement?) -> Unit = {}): Job = scope.launch {
		try {
			done(call(action, args, topic))
		} catch (error: Exception) {
			say(describe(error))
		}
	}

	// ── chats ──────────────────────────────────────────────────────────────
	fun open(chat: String) {
		opened.value = chat
		if (pc() != null) act("open", mapOf("id" to chat))
	}

	fun close() {
		opened.value = ""
		if (pc() != null) scope.launch { runCatching { call("close") } }
	}

	fun markRead(chat: String, value: Boolean) = act("read", mapOf("id" to chat, "value" to value))
	fun flag(chat: String, value: Boolean) = act("flag", mapOf("id" to chat, "value" to value))
	fun archive(chat: String) = act("archive", mapOf("id" to chat))
	fun remove(chat: String) = act("remove", mapOf("id" to chat))
	fun search(query: String) = act("search", mapOf("query" to query))
	fun older() = act("older")

	fun snooze(chat: String, until: Long) {
		mail.put(Shared.id("z", chat), Shared.snoozeFields(chat, until))
		flushSoon()
		say(tr("Snoozed"))
	}

	fun wake(chat: String) {
		mail.delete(Shared.id("z", chat))
		flushSoon()
		if (pc() != null) act("read", mapOf("id" to chat, "value" to false))
	}

	fun setLevel(account: String, level: String) {
		mail.put(Shared.id("n", account), Shared.levelFields(account, level))
		flushSoon()
	}

	fun level(account: String): String = levels.value[account] ?: snapshot.value.account(account)?.notify ?: Notify.IMPORTANT

	// ── writing ────────────────────────────────────────────────────────────
	private val pendingDraft = MutableStateFlow<Draft?>(null)

	init {
		scope.launch {
			pendingDraft.debounce(800).collect { draft ->
				draft ?: return@collect
				if (draft.text.isBlank()) mail.delete(Shared.id("d", draft.key)) else mail.put(Shared.id("d", draft.key), Shared.draftFields(draft))
				flushSoon()
			}
		}
	}

	/** what is typed, kept on every device a moment after typing stopped */
	fun keepDraft(draft: Draft) {
		pendingDraft.value = draft.copy(at = System.currentTimeMillis())
	}

	fun dropDraft(key: String) {
		pendingDraft.value = null
		if (drafts.value.containsKey(key)) {
			mail.delete(Shared.id("d", key))
			flushSoon()
		}
	}

	/** a mail: an answer in [chat] or a new one ("new"); null when it did not go */
	suspend fun send(key: String, account: String, from: String, to: List<String>, subject: String, text: String, reply: String?): Boolean = try {
		val args = mutableMapOf<String, Any?>("key" to key, "account" to account, "from" to from, "to" to to, "text" to text,
			"mode" to if (reply != null) "replyAll" else "new")
		if (reply != null) args["reply"] = reply
		if (subject.isNotEmpty()) args["subject"] = subject
		call("send", args)
		dropDraft(key)
		true
	} catch (error: Exception) {
		say(describe(error))
		false
	}

	/** the assistant on the PC: [whole] the whole mail from notes, else greeting and closing around [text] */
	suspend fun assist(chat: String, text: String, whole: Boolean, fast: Boolean): Help? = try {
		val answer = call("assist", mapOf("chat" to chat, "text" to text, "draft" to if (whole) "" else text, "whole" to whole, "speed" to if (fast) "fast" else "good"), timeout = 180)
		if (whole) Help(answer["text"].str, answer["model"].str, answer["default"].bool)
		else Help(listOf(answer["greeting"].str, answer["thanks"].str, text.trim(), answer["closing"].str).filter { it.isNotBlank() }.joinToString("\n\n"),
			answer["model"].str, answer["default"].bool)
	} catch (error: Exception) {
		say(describe(error))
		null
	}

	suspend fun summarize(chat: String, fast: Boolean): Help? = try {
		val answer = call("summarize", mapOf("chat" to chat, "speed" to if (fast) "fast" else "good"), timeout = 180)
		Help(answer["text"].str, answer["model"].str, answer["default"].bool)
	} catch (error: Exception) {
		say(describe(error))
		null
	}

	/** an attachment in the app's cache, to open or share; null when it could not be had */
	suspend fun attachment(chat: String, mail: String, attachment: Attachment): File? {
		val pc = pc() ?: return null.also { say(tr("No PC is connected")) }
		return try {
			val answer = call("attachmentFile", mapOf("chat" to chat, "message" to mail, "attachment" to attachment.id), timeout = 60)
			val path = answer["file"].str
			withContext(Dispatchers.IO) {
				val stream = core.stream(pc.id, path) ?: return@withContext null
				val dir = File(context.cacheDir, "attachments").apply { mkdirs() }
				val name = attachment.name.replace(Regex("[/\\\\]"), "_").ifEmpty { answer["name"].str.ifEmpty { "attachment" } }
				val file = File(dir, name)
				stream.use { input -> file.outputStream().use { input.copyTo(it) } }
				file
			}
		} catch (error: Exception) {
			say(describe(error))
			null
		}
	}

	// ── customers ──────────────────────────────────────────────────────────
	fun saveCustomer(customer: Customer) {
		customerRecords.put(Shared.customerId(customer.id), Shared.customerFields(customer))
		flushSoon()
	}

	fun newCustomer(name: String, account: String, people: List<String>): Customer {
		val customer = Customer("${System.currentTimeMillis()}-${SecureRandom().nextInt(100000)}", name.trim(), account, people.map { it.lowercase() }, emptyList())
		saveCustomer(customer)
		return customer
	}

	fun removeCustomer(customer: Customer) {
		customerRecords.delete(Shared.customerId(customer.id))
		flushSoon()
	}

	// ── parcels ────────────────────────────────────────────────────────────
	/** the number to core's watches: the Calendar app shows it under Parcels */
	fun track(parcel: Parcel, title: String) = scope.launch {
		try {
			core.api.call("POST", "/api/watches", json(mapOf("kind" to "parcel", "number" to parcel.number, "carrier" to parcel.carrier, "title" to title)))
			say(tr("%s parcel in Calendar", parcel.carrierName))
		} catch (error: ApiError) {
			say(if (error.code == "exists") tr("Already in Calendar") else describe(error))
		}
	}

	// ── newsletters ────────────────────────────────────────────────────────
	fun takeLetters(json: JsonElement?) {
		Letters.of(json)?.let { letters.value = it }
	}

	fun leave(ids: List<String>) = act("unsubscribe", mapOf("ids" to ids), topic = "newsletters") { say(tr("Leaving %d", ids.size)) }

	// ── identities ─────────────────────────────────────────────────────────
	suspend fun loadIdentities() {
		try {
			val fields = core.secret("identities")
			if (fields == null) {
				identityState.value = tr("netcore is too old")
				return
			}
			identities.value = Identity.all(fields)
			identityState.value = ""
		} catch (error: LinkError) {
			identityState.value = when (error.code) {
				"missing" -> ""
				"denied" -> tr("Not allowed by netcore")
				"vault" -> tr("This phone is not in the vault")
				else -> tr("pcore is not reachable")
			}
			if (error.code == "missing") identities.value = emptyList()
		}
	}

	/** the PC's `identities` snapshot: the newest code each identity's inbox received */
	fun takeCodes(json: JsonElement?) {
		val inbox = json["inbox"] as? JsonObject ?: return
		val id = inbox["id"].str
		val mails = inbox["mails"].list.mapNotNull { m -> m["code"].str.takeIf { it.isNotEmpty() }?.let { Code(it, m["at"].long, false) } }
		val sms = inbox["sms"].list.mapNotNull { m -> m["code"].str.takeIf { it.isNotEmpty() }?.let { Code(it, m["at"].long, true) } }
		val newest = (mails + sms).maxByOrNull { it.at }
		codes.value = if (newest == null) codes.value - id else codes.value + (id to newest)
	}

	fun createIdentity() = act("create", topic = "identities") { say(tr("Making an identity on the PC")) }

	companion object {
		fun hex(bytes: Int): String = ByteArray(bytes).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
	}
}
