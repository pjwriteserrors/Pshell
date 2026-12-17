package dev.pshell.nas.data

import dev.pshell.lib.ui.tr
import android.content.Context
import android.os.Build
import dev.pshell.lib.core.Secrets
import dev.pshell.lib.core.get
import dev.pshell.lib.core.long
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.LinkError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** What the NAS answered instead of what was asked: its `{error, code}` and the status. */
class NasError(val status: Int, val code: String, message: String) : IOException(message.ifEmpty { code.ifEmpty { "HTTP $status" } })

/** Where the NAS may be: beside core (same Pi, port 8096), then the home and VPN addresses. */
object Where {
	const val PORT = 8096
	const val HOME = "http://192.168.178.22:8096"
	const val VPN = "http://10.8.0.1:8096"
	const val EMULATOR = "http://10.0.2.2:8096"

	fun candidates(core: String?, last: String?, emulator: Boolean): List<String> {
		val beside = core?.toHttpUrlOrNull()?.let { "http://${it.host}:$PORT" }
		return listOfNotNull(beside, last, HOME, VPN, if (emulator) EMULATOR else null).distinct()
	}
}

/**
 * pshell-nas for the app (docs/nas.md › HTTP API). No sign-in of its own: it
 * calls with the base app's device token (the NAS asks core who that is); a
 * device without NAS access gets a NAS token from a linked PC (`nas token`,
 * as the old phone app did) and keeps it. Requests go to http://nas.pshell/…
 * and reach the address that answers.
 */
class Nas(private val context: Context, private val core: CoreConnection) {
	private val prefs = context.getSharedPreferences("nas", Context.MODE_PRIVATE)
	private val secrets = Secrets(prefs)

	/** the address that answers, null while none does */
	val base = MutableStateFlow<String?>(null)

	/** why the NAS cannot be reached ("" when it can) */
	val problem = MutableStateFlow("")

	/** raised by anything that changes files, so open lists read again */
	val changed = MutableStateFlow(0)

	private val resolving = Mutex()
	private val asking = Any()
	@Volatile private var lastAsk = 0L

	private val emulator = Build.FINGERPRINT.startsWith("generic") || Build.HARDWARE.contains("ranchu")

	private val probe = OkHttpClient.Builder().connectTimeout(2500, TimeUnit.MILLISECONDS).readTimeout(3, TimeUnit.SECONDS).callTimeout(4, TimeUnit.SECONDS).build()

	/** The address that answers as the NAS (`/api/hello`, the same server as last time). */
	suspend fun resolve(): String? = resolving.withLock {
		base.value?.let { return@withLock it }
		val known = prefs.getString("server_id", null)
		val reasons = mutableListOf<String>()
		for (address in Where.candidates(core.where.value.base, prefs.getString("last", null), emulator)) {
			val hello = try {
				runInterruptible(Dispatchers.IO) {
					probe.newCall(Request.Builder().url("$address/api/hello").build()).execute().use { response ->
						if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
						parseJson(response.body.string())
					}
				}
			} catch (error: Exception) {
				reasons += error.message ?: error.javaClass.simpleName
				continue
			}
			val id = hello["server_id"].str
			if (id.isEmpty() || known != null && id != known) continue
			prefs.edit().putString("last", address).putString("server_id", id).apply()
			base.value = address
			problem.value = ""
			return@withLock address
		}
		problem.value = tr("NAS not reachable")
		null
	}

	fun forgetAddress() {
		base.value = null
	}

	// ── the token ──────────────────────────────────────────────────────────
	private fun ownToken(): String? = secrets.text("token")

	private fun token(): String? = ownToken() ?: core.deviceToken()

	/** A NAS token from a linked PC (the NAS refused core's device token, or the kept one). */
	private fun askPc(fresh: Boolean): Boolean = synchronized(asking) {
		val now = System.currentTimeMillis()
		if (now - lastAsk < if (fresh) 10 * 60_000 else 60_000) return false
		lastAsk = now
		val answer = try {
			runBlocking { core.call("", "nas", "token", json("fresh" to fresh), timeoutSeconds = 20) }
		} catch (error: LinkError) {
			problem.value = tr("No NAS access")
			return false
		} catch (error: Exception) {
			return false
		}
		val token = answer["token"].str
		if (token.isEmpty()) return false
		secrets.putText("token", token)
		answer["server_id"].str.takeIf { it.isNotEmpty() }?.let { prefs.edit().putString("server_id", it).apply() }
		true
	}

	private fun route(chain: Interceptor.Chain): Response {
		val request = chain.request()
		if (request.url.host != HOST) return chain.proceed(request)
		val address = base.value ?: runBlocking { resolve() } ?: throw IOException(problem.value.ifEmpty { tr("NAS not reachable") })
		val target = address.toHttpUrl()
		val url = request.url.newBuilder().scheme(target.scheme).host(target.host).port(target.port).build()
		fun send(bearer: String?): Response = try {
			chain.proceed(request.newBuilder().url(url).apply { if (bearer != null) header("Authorization", "Bearer $bearer") }.build())
		} catch (error: IOException) {
			// the address went away (another network): looked for again next time
			if (error is ConnectException || error is NoRouteToHostException || error is UnknownHostException || error is SocketTimeoutException && error.message.orEmpty().contains("connect")) base.compareAndSet(address, null)
			throw error
		}
		val own = ownToken()
		val response = send(token())
		if (response.code != 401) return response
		// core's device token has no NAS access, or the kept token was revoked: one from the PC, once
		if (askPc(fresh = own != null)) {
			response.close()
			return send(token())
		}
		return response
	}

	/** Requests to http://nas.pshell/… reach the NAS wherever it is, with the token. */
	val client: OkHttpClient by lazy {
		OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
			.addInterceptor(Interceptor { route(it) }).build()
	}

	fun url(path: String, vararg query: Pair<String, Any?>): String {
		val builder = "http://$HOST$path".toHttpUrl().newBuilder()
		for ((key, value) in query) if (value != null) builder.addQueryParameter(key, value.toString())
		return builder.build().toString()
	}

	fun fileUrl(path: String) = url("/api/file", "path" to path)
	fun thumbUrl(path: String, size: Int = 256) = url("/api/thumb", "path" to path, "size" to size)

	private fun answer(response: Response): JsonElement {
		val text = response.body.string()
		val parsed = if (text.isBlank()) JsonNull else parseJson(text)
		if (!response.isSuccessful) throw NasError(response.code, parsed["code"].str, parsed["error"].str.ifEmpty { if (response.code == 401) tr("No NAS access") else "HTTP ${response.code}" })
		return parsed
	}

	suspend fun get(path: String, vararg query: Pair<String, Any?>): JsonElement = runInterruptible(Dispatchers.IO) {
		client.newCall(Request.Builder().url(url(path, *query)).build()).execute().use { answer(it) }
	}

	suspend fun send(method: String, path: String, body: JsonObject = JsonObject(emptyMap())): JsonElement = runInterruptible(Dispatchers.IO) {
		val request = Request.Builder().url(url(path)).header("X-Pshell", "1").method(method, if (method == "DELETE") null else body.toString().toRequestBody(JSON)).build()
		client.newCall(request).execute().use { answer(it) }
	}

	private fun touched() {
		changed.value += 1
	}

	// ── the calls of docs/nas.md the app uses ──────────────────────────────
	suspend fun status() = Status.of(get("/api/status"))
	suspend fun ls(path: String) = Entry.list(get("/api/ls", "path" to path, "counts" to 1))
	suspend fun stat(path: String): Entry? = try {
		Entry.of(get("/api/stat", "path" to path))
	} catch (error: NasError) {
		if (error.status == 404) null else throw error
	}

	suspend fun search(query: String, kind: String = "", path: String = "", semantic: Boolean = false, limit: Int = 200) =
		Entry.list(get("/api/search", "q" to query, "kind" to kind.ifEmpty { null }, "path" to path.ifEmpty { null }, "semantic" to if (semantic) 1 else null, "limit" to limit))

	suspend fun recent(limit: Int = 20) = Entry.list(get("/api/recent", "limit" to limit))
	suspend fun favorites() = Entry.list(get("/api/meta/favorites"))
	suspend fun favorite(path: String, on: Boolean) = send("PUT", "/api/meta", json("path" to path, "favorite" to on)).also { touched() }
	suspend fun mkdir(path: String) = send("POST", "/api/mkdir", json("path" to path)).also { touched() }
	suspend fun rename(path: String, name: String) = send("POST", "/api/rename", json("path" to path, "name" to name)).also { touched() }
	suspend fun delete(paths: List<String>) = send("POST", "/api/delete", json("paths" to paths)).also { touched() }
	suspend fun trash() = TrashItem.list(get("/api/trash"))
	suspend fun restore(ids: List<String>) = send("POST", "/api/trash/restore", json("ids" to ids)).also { touched() }
	suspend fun emptyTrash(ids: List<String>? = null) = send("POST", "/api/trash/empty", if (ids == null) json() else json("ids" to ids)).also { touched() }
	suspend fun du(path: String = "/", depth: Int = 2) = Du.of(get("/api/du", "path" to path, "depth" to depth, "kinds" to 1))
	suspend fun dupes(mode: String = "exact") = DupeGroup.list(get("/api/dupes", "mode" to mode))
	suspend fun shares() = Share.list(get("/api/shares"))
	suspend fun share(paths: List<String>, kind: String = "download", hours: Int = 0) = send("POST", "/api/shares", json("paths" to paths, "kind" to kind, "expires" to hours))["url"].str
	suspend fun unshare(id: String) = send("DELETE", "/api/shares/$id")
	suspend fun photos(from: Long? = null, to: Long? = null, person: Int? = null, place: String? = null, before: Long? = null, limit: Int = 500) =
		Photo.list(get("/api/photos", "from" to from, "to" to to, "person" to person, "place" to place, "before" to before, "limit" to limit))

	suspend fun people() = Person.list(get("/api/people"))
	suspend fun places() = Place.list(get("/api/places"))
	suspend fun tasks() = NasTask.list(get("/api/tasks"))
	suspend fun task(id: String) = NasTask.of(get("/api/tasks/$id"))
	suspend fun runTask(type: String, paths: List<String>, options: Map<String, Any?> = emptyMap()) = send("POST", "/api/tasks", json("type" to type, "paths" to paths, "options" to options))["id"].str
	suspend fun cancelTask(id: String) = send("DELETE", "/api/tasks/$id")
	suspend fun taskTypes(): Map<String, String> = listIn(get("/api/tasks/types"), "types").associate { it["type"].str to it["label"].str }
	suspend fun backups() = Backup.list(get("/api/kv/backup"))

	// ── uploads (resumable: the NAS keeps a started one by path and size) ──
	/**
	 * Puts a file on the NAS: [open] gives its bytes from the start each time
	 * (a 409 or a new attempt goes on where the NAS says). [progress] hears the
	 * offset the NAS has. Answers the new entry.
	 */
	suspend fun upload(open: () -> InputStream, size: Long, path: String, mtime: Long? = null, conflict: String = "rename", progress: (Long) -> Unit = {}): Entry {
		val start = send("POST", "/api/upload", json("path" to path, "size" to size, "mtime" to mtime?.let { it / 1000.0 }, "conflict" to conflict))
		val id = start["id"].str
		if (id.isEmpty()) throw IOException(tr("The NAS started no upload"))
		var offset = start["offset"].long
		progress(offset)
		val buffer = ByteArray(CHUNK)
		var input = withContext(Dispatchers.IO) { open().also { skip(it, offset) } }
		try {
			while (offset < size) {
				currentCoroutineContext().ensureActive()
				val read = withContext(Dispatchers.IO) { fill(input, buffer) }
				if (read <= 0) throw IOException(tr("The file is shorter than it said"))
				val request = Request.Builder().url(url("/api/upload/$id")).header("Upload-Offset", offset.toString()).header("X-Pshell", "1")
					.put(buffer.toRequestBody(OCTETS, 0, read)).build()
				val next = runInterruptible(Dispatchers.IO) {
					client.newCall(request).execute().use { response ->
						val parsed = parseJson(response.body.string())
						when {
							response.code == 409 -> -(parsed["offset"].long + 1) // where the NAS really is
							!response.isSuccessful -> throw NasError(response.code, parsed["code"].str, parsed["error"].str)
							else -> parsed["offset"].long.takeIf { it > 0 } ?: (offset + read)
						}
					}
				}
				if (next < 0) {
					offset = -next - 1
					withContext(Dispatchers.IO) { input.close() }
					input = withContext(Dispatchers.IO) { open().also { skip(it, offset) } }
				} else offset = next
				progress(offset)
			}
		} finally {
			withContext(Dispatchers.IO) { runCatching { input.close() } }
		}
		return Entry.of(send("POST", "/api/upload/$id/done")).also { touched() }
	}

	private fun skip(input: InputStream, count: Long) {
		var left = count
		while (left > 0) {
			val skipped = input.skip(left)
			if (skipped <= 0) {
				if (input.read() < 0) throw IOException(tr("The file is shorter than the NAS has of it"))
				left -= 1
			} else left -= skipped
		}
	}

	private fun fill(input: InputStream, buffer: ByteArray): Int {
		var total = 0
		while (total < buffer.size) {
			val read = input.read(buffer, total, buffer.size - total)
			if (read < 0) break
			total += read
		}
		return total
	}

	/** Bytes as a file on the NAS (a signature, a small result): one upload. */
	suspend fun put(path: String, bytes: ByteArray, conflict: String = "overwrite"): Entry =
		upload({ bytes.inputStream() }, bytes.size.toLong(), path, System.currentTimeMillis(), conflict)

	// ── downloads ──────────────────────────────────────────────────────────
	/** A NAS file to a local one, through a temporary file beside it. */
	suspend fun download(path: String, target: File, progress: (Long, Long) -> Unit = { _, _ -> }): File = runInterruptible(Dispatchers.IO) {
		target.parentFile?.mkdirs()
		val partial = File(target.parentFile, ".${target.name}.part")
		client.newCall(Request.Builder().url(fileUrl(path)).build()).execute().use { response ->
			if (!response.isSuccessful) answer(response)
			val total = response.body.contentLength()
			response.body.byteStream().use { input ->
				partial.outputStream().use { output ->
					val buffer = ByteArray(256 * 1024)
					var done = 0L
					while (true) {
						if (Thread.interrupted()) throw InterruptedException()
						val read = input.read(buffer)
						if (read < 0) break
						output.write(buffer, 0, read)
						done += read
						progress(done, total)
					}
				}
			}
		}
		if (!partial.renameTo(target)) throw IOException(tr("Could not keep %s", target.name))
		target
	}

	/** A copy in the cache to open or hand on (an offline one when there is one). */
	suspend fun local(path: String, offline: Offline? = null): File =
		offline?.fresh(path) ?: File(context.cacheDir, "nas/${hash(path)}/${path.substringAfterLast('/')}").let { file ->
			if (file.exists()) file else download(path, file)
		}

	companion object {
		const val HOST = "nas.pshell"
		private const val CHUNK = 4 * 1024 * 1024
		private val JSON = "application/json".toMediaType()
		private val OCTETS = "application/offset+octet-stream".toMediaType()

		fun hash(text: String): String = MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
	}
}
