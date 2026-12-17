package dev.pshell.chat.data

import dev.pshell.lib.ui.tr
import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.link.PcState
import dev.pshell.lib.stream.Power
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/** A chat not sent yet: the model it will use and its switches. */
data class Draft(val ref: Ref?, val thinking: Boolean = false, val short: Boolean = false)

/** A PC as the app shows it: core's PC, the host it calls itself, what it said to `chat models`. */
data class Pc(val state: PcState, val host: String, val models: PcModels?) {
	val linked get() = state.linked
	val name get() = state.name.ifEmpty { host }
	val icon get() = when (state.kind) {
		"laptop" -> "laptop"
		"pc" -> "monitor"
		else -> "desktop_tower"
	}
}

/**
 * The AI Chat app's data: the PCs and their models (topic `chat` of each
 * PC's phone daemon, docs/chat-app.md), the answers as they stream in, the
 * chats and the default model as the sync collection `chats`.
 */
@OptIn(FlowPreview::class)
class Repo(private val context: Context, val core: CoreConnection, val scope: CoroutineScope) {
	val prefs: SharedPreferences = context.getSharedPreferences("chat-app", Context.MODE_PRIVATE)
	private val node: String = prefs.getString("node", null) ?: ("phone-" + hex(8)).also { prefs.edit().putString("node", it).apply() }
	val records = Records(File(context.filesDir, "sync"), CoreRemote(core.api, "chats") { ready() }, node, "chats")
	private val images = File(context.filesDir, "images")
	private val modelsFile = File(context.filesDir, "models.json")
	val power = Power(core.api) { say(describe(it)) }

	val chats = MutableStateFlow<List<Chat>>(emptyList())
	val setting = MutableStateFlow(Setting.None)
	val message = MutableStateFlow<String?>(null)

	/** what each PC said to `chat models`, by core's device id */
	val answers = MutableStateFlow<Map<String, PcModels>>(emptyMap())
	val pcs = MutableStateFlow<List<Pc>>(emptyList())
	val loading = MutableStateFlow(false)

	/** answers being written (and the last of each chat), by chat id or the popup's key */
	val live = MutableStateFlow<Map<String, Answer>>(emptyMap())
	val drafts = MutableStateFlow<Map<String, Draft>>(emptyMap())

	/** installs that run, by core's device id */
	val pulls = MutableStateFlow<Map<String, List<Pull>>>(emptyMap())

	private val listening = ConcurrentHashMap<String, Job>()
	private val waiting = ConcurrentHashMap<String, (Answer) -> Unit>()

	init {
		runCatching {
			val saved = parseJson(modelsFile.readText()) as? JsonObject
			answers.value = saved.orEmpty().mapNotNull { (id, json) -> PcModels.of(json)?.let { id to it } }.toMap()
		}
		recompute()
		scope.launch { records.version.debounce(80).collect { recompute() } }
		scope.launch {
			core.pcs.collect { list ->
				combine()
				for (pc in list.filter { it.linked }) listen(pc.id)
				if (list.any { it.linked && answers.value[it.id] == null }) refreshModels()
			}
		}
	}

	private fun recompute() {
		val all = records.all()
		chats.value = Chats.of(all)
		setting.value = Defaults.of(all[Chats.DEFAULT]?.takeUnless { it["_deleted"].bool })
	}

	private fun combine() {
		val said = answers.value
		val hosts = prefs.getString("hosts", null)?.let { parseJson(it) as? JsonObject }.orEmpty()
		pcs.value = core.pcs.value.map { state ->
			val models = said[state.id]
			Pc(state, models?.host ?: hosts[state.id].str.ifEmpty { state.name }, models)
		}
	}

	fun say(text: String) {
		message.value = text
	}

	fun describe(error: Throwable): String = when {
		error is LinkError && error.code == "offline" -> tr("The PC is not connected")
		error is LinkError && error.code == "plugin-off" -> tr("AI chat is off on the PC")
		error is LinkError && error.code == "timeout" -> tr("The PC did not answer")
		error is LinkError && error.code == "no-ollama" -> tr("Ollama is not running on the PC")
		error is ApiError && error.status == 0 -> tr("pcore is not reachable")
		else -> error.message ?: tr("Failed")
	}

	// ── pcore ──────────────────────────────────────────────────────────────
	private suspend fun ready() {
		if (core.where.value.base == null) withTimeoutOrNull(8000) { core.where.first { it.base != null } }
	}

	suspend fun refresh() {
		runCatching { records.flush() }
		runCatching { records.pull() }
	}

	fun refreshSoon(): Job = scope.launch {
		refresh()
		refreshModels()
	}

	// ── the PCs and their models ──────────────────────────────────────────
	/** every linked PC's `chat models`, at the same time */
	suspend fun refreshModels() {
		loading.value = true
		try {
			power.refresh()
			val linked = core.pcs.value.filter { it.linked && (it.plugins.isEmpty() || it.on("chat")) }
			val results = linked.map { pc ->
				scope.launch {
					val answer = try {
						core.call(pc.id, "chat", "models", timeoutSeconds = 20)
					} catch (error: LinkError) {
						null
					}
					val models = PcModels.of(answer) ?: return@launch
					answers.value = answers.value + (pc.id to models)
					pulls.value = pulls.value + (pc.id to models.pulls)
				}
			}
			results.forEach { it.join() }
			saveModels()
			combine()
		} finally {
			loading.value = false
		}
	}

	private fun saveModels() {
		val all = answers.value
		runCatching {
			val text = json(all.mapValues { (_, m) -> modelJson(m) }).toString()
			modelsFile.writeText(text)
			prefs.edit().putString("hosts", json(all.mapValues { it.value.host }).toString()).apply()
		}
	}

	private fun modelJson(m: PcModels): Map<String, Any?> = mapOf(
		"host" to m.host, "gpu" to m.gpu, "ollama" to m.ollama,
		"models" to m.models.map { mapOf("name" to it.name, "size" to it.size, "parameters" to it.parameters, "family" to it.family, "vision" to it.vision, "thinking" to it.thinking, "loaded" to false, "used" to it.used) },
		"disk" to mapOf("used" to m.used, "free" to m.free),
		"tools" to m.tools.map { tool -> mapOf("provider" to tool.provider, "label" to tool.label, "models" to tool.models.map { mapOf("id" to it.id, "name" to it.name, "note" to it.note) }) },
	)

	/** the PC that calls itself [host] */
	fun pcOf(host: String): Pc? = pcs.value.firstOrNull { it.host.equals(host, ignoreCase = true) }
		?: pcs.value.firstOrNull { it.state.name.equals(host, ignoreCase = true) }
		?: power.devices.value.firstOrNull { it.host.equals(host, ignoreCase = true) }?.let { look -> pcs.value.firstOrNull { it.state.id == look.id } }

	fun linkedHosts(): List<String> = pcs.value.filter { it.linked && it.models != null }.map { it.host }

	/** provider → the hosts whose daemon said they have that CLI */
	fun cliHosts(): Map<String, List<String>> {
		val out = HashMap<String, MutableList<String>>()
		for (pc in pcs.value) for (tool in pc.models?.tools.orEmpty()) out.getOrPut(tool.provider) { mutableListOf() } += pc.host
		return out
	}

	fun tools(): List<Tool> = pcs.value.flatMap { it.models?.tools.orEmpty() }

	/** where [ref] can run now (Claude/Codex: its PC, else another linked one with the CLI) */
	fun runnable(ref: Ref): Ref? = Defaults.usable(ref, linkedHosts(), cliHosts())

	/** what the default means now */
	fun use(): Use? = Defaults.resolve(setting.value, linkedHosts(), cliHosts())

	fun wake(host: String) {
		val pc = pcOf(host) ?: return say(tr("%s is not known to pcore", host))
		scope.launch {
			if (power.wake(pc.state.id)) {
				say(tr("Waking %s", pc.name))
				repeat(24) {
					delay(5000)
					if (core.pcs.value.any { it.id == pc.state.id && it.linked }) {
						refreshModels()
						return@launch
					}
				}
			}
		}
	}

	// ── the events of each PC's topic `chat` ──────────────────────────────
	private fun listen(pcId: String) {
		if (listening[pcId]?.isActive == true) return
		listening[pcId] = scope.launch {
			core.events(pcId, "chat").collect { event ->
				val data = event.data
				when (event.name) {
					"delta", "thinking", "done" -> stream(event.name, data)
					"pull" -> pulled(pcId, PcModels.pullOf(data), false)
					"pulled" -> pulled(pcId, PcModels.pullOf(data), true)
				}
			}
		}
	}

	private fun stream(name: String, data: JsonElement?) {
		val id = data["id"].str
		val now = System.currentTimeMillis()
		var finished: Answer? = null
		live.value = live.value.mapValues { (_, answer) ->
			if (answer.id != id) answer
			else Stream.apply(answer, name, data, now).also { if (it.done && !answer.done) finished = it }
		}
		finished?.let(::finish)
	}

	private fun pulled(pcId: String, pull: Pull, over: Boolean) {
		val list = pulls.value[pcId].orEmpty().filter { it.model != pull.model }
		pulls.value = pulls.value + (pcId to if (over) list else list + pull)
		if (over) {
			if (pull.error.isNotEmpty()) say(pull.error) else say(tr("%s is installed", Names.pretty(pull.model)))
			scope.launch { refreshModels() }
		}
	}

	// ── chats ──────────────────────────────────────────────────────────────
	fun chat(id: String): Chat? = chats.value.firstOrNull { it.id == id }

	/** A new chat's id; it is kept once something is sent. */
	fun newChat(ref: Ref? = use()?.ref): String {
		val id = Chats.makeId("chat")
		drafts.value = drafts.value + (id to Draft(ref))
		return id
	}

	fun refOf(chatId: String): Ref? = chat(chatId)?.ref?.takeIf { it.model.isNotEmpty() || it.isCli } ?: drafts.value[chatId]?.ref

	fun thinking(chatId: String) = chat(chatId)?.thinking ?: drafts.value[chatId]?.thinking ?: false
	fun short(chatId: String) = chat(chatId)?.short ?: drafts.value[chatId]?.short ?: false

	fun setRef(chatId: String, ref: Ref) {
		val chat = chat(chatId)
		if (chat == null) drafts.value = drafts.value + (chatId to (drafts.value[chatId] ?: Draft(null)).copy(ref = ref))
		else put(chat.copy(provider = ref.provider, model = ref.model, pc = ref.pc))
	}

	fun toggleThinking(chatId: String) {
		val chat = chat(chatId)
		if (chat == null) drafts.value = drafts.value + (chatId to (drafts.value[chatId] ?: Draft(null)).let { it.copy(thinking = !it.thinking) })
		else put(chat.copy(thinking = !chat.thinking))
	}

	fun toggleShort(chatId: String) {
		val chat = chat(chatId)
		if (chat == null) drafts.value = drafts.value + (chatId to (drafts.value[chatId] ?: Draft(null)).let { it.copy(short = !it.short) })
		else put(chat.copy(short = !chat.short))
	}

	private fun put(chat: Chat) {
		records.put(Chats.chatId(chat.id), Chats.chatFields(chat))
		send()
	}

	private fun putMessage(chat: String, message: Message) {
		records.put(Chats.messageId(chat, message.id), Chats.messageFields(chat, message))
	}

	fun delete(chat: Chat) {
		Chats.all(chat).forEach(records::delete)
		chat.messages.forEach { forgetImages(it.id) }
		live.value = live.value - chat.id
		send()
	}

	/** Sends [text] (with what is attached) in chat [chatId], made when new. */
	fun send(chatId: String, text: String, attached: List<Pending>) {
		if (live.value[chatId]?.running == true) return
		val ref = refOf(chatId) ?: return say(tr("Pick a model first"))
		val now = System.currentTimeMillis()
		val existing = chat(chatId)
		val content = text.trim().ifEmpty { if (attached.isNotEmpty()) "Analyze the attached files." else return }
		val chat = existing?.copy(updated = now) ?: Chat(
			chatId, Chats.title(content), ref.provider, ref.model, ref.pc, thinking(chatId), short(chatId), now, now, emptyList(),
		)
		val message = Message(Chats.makeId("user", now), (chat.messages.maxOfOrNull { it.seq } ?: -1) + 1, "user", content, model = chat.model, at = now, attachments = keep(attached), provider = chat.provider)
		keepImages(message.id, attached)
		put(chat)
		putMessage(chat.id, message)
		drafts.value = drafts.value - chatId
		prune()
		ask(chat.copy(messages = chat.messages + message))
	}

	/** Message [message] says [text] now: what came after it is dropped and answered anew. */
	fun edit(chatId: String, message: Message, text: String) {
		val chat = chat(chatId) ?: return
		if (live.value[chatId]?.running == true || text.isBlank()) return
		Chats.after(chat, message.seq).forEach(records::delete)
		val edited = message.copy(content = text.trim(), at = System.currentTimeMillis())
		putMessage(chat.id, edited)
		val updated = chat.copy(updated = System.currentTimeMillis(), title = if (chat.messages.firstOrNull()?.id == message.id) Chats.title(text) else chat.title)
		put(updated)
		ask(updated.copy(messages = chat.messages.filter { it.seq < message.seq } + edited))
	}

	/** The last answer again. */
	fun again(chatId: String) {
		val chat = chat(chatId) ?: return
		if (live.value[chatId]?.running == true) return
		val last = chat.messages.lastOrNull()
		val messages = if (last?.role == "assistant") {
			records.delete(Chats.messageId(chat.id, last.id))
			chat.messages.dropLast(1)
		} else chat.messages
		if (messages.isEmpty()) return
		ask(chat.copy(messages = messages))
	}

	fun stop(key: String) {
		val answer = live.value[key] ?: return
		if (!answer.running) return
		val pc = pcOf(answer.ref.pc)?.state?.id ?: return
		scope.launch {
			try {
				core.call(pc, "chat", "stop", obj("id" to answer.id))
			} catch (error: LinkError) {
				stream("done", json(mapOf("id" to answer.id, "stopped" to true)))
			}
		}
	}

	/** Asks the chat's model for the next answer. */
	private fun ask(chat: Chat) {
		val wanted = chat.ref
		val ref = runnable(wanted)
		if (ref == null) {
			live.value = live.value + (chat.id to Answer("", chat.id, wanted, System.currentTimeMillis(), done = true, error = tr("%s is off", pcOf(wanted.pc)?.name ?: wanted.pc)))
			return
		}
		val messages = Chats.request(chat.messages) { images(it.id) }
		request(chat.id, ref, messages, chat.thinking, chat.short)
	}

	/** One request: the answer goes to [live] under [key], [onDone] when it is over. */
	fun request(key: String, ref: Ref, messages: List<Map<String, Any?>>, think: Boolean, short: Boolean, onDone: ((Answer) -> Unit)? = null): String {
		val id = Chats.makeId("assistant")
		val pc = pcOf(ref.pc)?.state?.id
		val answer = Answer(id, key, ref, System.currentTimeMillis())
		live.value = live.value + (key to answer)
		if (onDone != null) waiting[id] = onDone
		if (pc == null) {
			stream("done", json(mapOf("id" to id, "error" to tr("%s is not connected", ref.pc))))
			return id
		}
		scope.launch {
			try {
				core.call(pc, "chat", "send", json(mapOf(
					"id" to id, "provider" to ref.provider, "model" to ref.model, "messages" to messages, "think" to think, "short" to short,
				)) as JsonObject, timeoutSeconds = 30)
				markUsed(ref)
			} catch (error: LinkError) {
				stream("done", json(mapOf("id" to id, "error" to describe(error))))
			}
		}
		return id
	}

	private fun markUsed(ref: Ref) {
		prefs.edit().putLong("used:${ref.provider}:${ref.model}:${ref.pc.lowercase()}", System.currentTimeMillis()).apply()
	}

	/** An answer is over: into the chat's records (a chat's, not the popup's). */
	private fun finish(answer: Answer) {
		waiting.remove(answer.id)?.invoke(answer)
		val chat = chat(answer.key) ?: return
		if (answer.text.isEmpty() && answer.thinking.isEmpty()) {
			if (answer.error.isNotEmpty() && !answer.stopped) say(answer.error)
			return
		}
		val now = System.currentTimeMillis()
		val content = answer.text.ifEmpty { answer.error }
		val message = Message(answer.id, (chat.messages.maxOfOrNull { it.seq } ?: -1) + 1, "assistant", content, answer.thinking, answer.ref.model, now, thought = answer.thought, provider = answer.ref.provider)
		putMessage(chat.id, message)
		put(chat.copy(updated = now, provider = answer.ref.provider, model = answer.ref.model, pc = answer.ref.pc))
	}

	/** The popup's question and answer as a chat of its own. */
	fun keepAsChat(ref: Ref, question: String, answer: String, thinking: String = ""): String {
		val now = System.currentTimeMillis()
		val id = Chats.makeId("chat", now)
		val chat = Chat(id, Chats.title(question.substringBefore("\n\n<attached_file")), ref.provider, ref.model, ref.pc, false, false, now, now, emptyList())
		put(chat)
		putMessage(id, Message(Chats.makeId("user", now), 0, "user", question, model = ref.model, at = now, provider = ref.provider))
		putMessage(id, Message(Chats.makeId("assistant", now + 1), 1, "assistant", answer, thinking, ref.model, now + 1, provider = ref.provider))
		send()
		return id
	}

	// ── what is attached ──────────────────────────────────────────────────
	/** something picked to send: a picture (base64 JPEG) or a text file */
	data class Pending(val name: String, val text: String = "", val image: String = "")

	private fun keep(attached: List<Pending>): List<Attachment> =
		attached.map { if (it.image.isNotEmpty()) Attachment(it.name, "image") else Attachment(it.name, "text", it.text) }

	private fun keepImages(messageId: String, attached: List<Pending>) {
		val pictures = attached.filter { it.image.isNotEmpty() }
		if (pictures.isEmpty()) return
		runCatching {
			images.mkdirs()
			pictures.forEachIndexed { index, picture -> File(images, "$messageId-$index.jpg").writeBytes(Base64.decode(picture.image, Base64.NO_WRAP)) }
		}
	}

	/** the pictures of a message sent from this phone, base64 */
	fun images(messageId: String): List<String> = imageFiles(messageId).mapNotNull { runCatching { Base64.encodeToString(it.readBytes(), Base64.NO_WRAP) }.getOrNull() }

	fun imageFiles(messageId: String): List<File> = (0 until 6).map { File(images, "$messageId-$it.jpg") }.filter { it.exists() }

	private fun forgetImages(messageId: String) = imageFiles(messageId).forEach { it.delete() }

	// ── models on a PC ────────────────────────────────────────────────────
	fun pull(pcId: String, name: String) {
		val model = name.trim()
		if (model.isEmpty()) return
		pulls.value = pulls.value + (pcId to (pulls.value[pcId].orEmpty().filter { it.model != model } + Pull(model, "starting", 0, 0, 0.0, 0.0)))
		scope.launch {
			try {
				core.call(pcId, "chat", "pull", obj("model" to model), timeoutSeconds = 30)
			} catch (error: LinkError) {
				pulls.value = pulls.value + (pcId to pulls.value[pcId].orEmpty().filter { it.model != model })
				say(describe(error))
			}
		}
	}

	fun cancelPull(pcId: String, model: String) {
		scope.launch {
			runCatching { core.call(pcId, "chat", "cancel-pull", obj("model" to model)) }
			pulls.value = pulls.value + (pcId to pulls.value[pcId].orEmpty().filter { it.model != model })
		}
	}

	fun remove(pcId: String, model: String) {
		scope.launch {
			try {
				core.call(pcId, "chat", "remove", obj("model" to model), timeoutSeconds = 30)
				refreshModels()
			} catch (error: LinkError) {
				say(describe(error))
			}
		}
	}

	// ── the default for other apps ────────────────────────────────────────
	fun setDefault(ref: Ref) = writeSetting(setting.value.copy(default = ref))

	fun setFallback(ref: Ref?) = writeSetting(setting.value.copy(fallback = ref))

	private fun writeSetting(value: Setting) {
		records.put(Chats.DEFAULT, Defaults.fields(value, System.currentTimeMillis()))
		send()
	}

	// ── upkeep ────────────────────────────────────────────────────────────
	private var sending: Job? = null

	private fun send() {
		sending?.cancel()
		sending = scope.launch {
			delay(400)
			runCatching { records.flush() }
		}
	}

	private fun prune() {
		for (chat in Chats.beyond(Chats.of(records.all()))) {
			Chats.all(chat).forEach(records::delete)
			chat.messages.forEach { forgetImages(it.id) }
		}
	}

	/** waits for the base app up to [millis] (the content provider's first call) */
	suspend fun awaitPcs(millis: Long) {
		if (core.status.value == CoreConnection.Status.Connected && pcs.value.isNotEmpty()) return
		withTimeoutOrNull(millis) { core.pcs.first { it.isNotEmpty() } }
		combine()
	}

	companion object {
		fun obj(vararg pairs: Pair<String, Any?>) = json(mapOf(*pairs)) as JsonObject

		private fun hex(bytes: Int) = ByteArray(bytes).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
	}
}
