package dev.pshell.files.nas

import dev.pshell.lib.ui.tr
import android.content.Context
import android.os.Build
import dev.pshell.files.data.Entry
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
 * pshell-nas for the Files app (docs/nas.md › HTTP API), the same client as the NAS app's. No sign-in of its own: it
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
	suspend fun ls(path: String) = NasEntry.list(get("/api/ls", "path" to path, "counts" to 1))
	suspend fun stat(path: String): Entry? = try {
		NasEntry.of(get("/api/stat", "path" to path))
	} catch (error: NasError) {
		if (error.status == 404) null else throw error
	}
	suspend fun search(query: String, path: String = "", limit: Int = 200) =
		NasEntry.list(get("/api/search", "q" to query, "path" to path.ifEmpty { null }, "limit" to limit))
	suspend fun favorite(path: String, on: Boolean) = send("PUT", "/api/meta", json("path" to path, "favorite" to on)).also { touched() }
	suspend fun mkdir(path: String) = send("POST", "/api/mkdir", json("path" to path)).also { touched() }
	suspend fun rename(path: String, name: String) = send("POST", "/api/rename", json("path" to path, "name" to name)).also { touched() }
	suspend fun delete(paths: List<String>) = send("POST", "/api/delete", json("paths" to paths)).also { touched() }
	suspend fun share(paths: List<String>, kind: String = "download", hours: Int = 0) = send("POST", "/api/shares", json("paths" to paths, "kind" to kind, "expires" to hours))["url"].str

	/** A file as a stream and its size (-1 when the NAS does not say); closing the stream ends the request. */
	suspend fun stream(path: String): Pair<InputStream, Long> = runInterruptible(Dispatchers.IO) {
		val response = client.newCall(Request.Builder().url(fileUrl(path)).build()).execute()
		if (!response.isSuccessful) response.use { answer(it) }
		response.body.byteStream() to response.body.contentLength()
	}

	/** A small file's bytes (a thumbnail), null when the NAS has none. */
	suspend fun bytes(url: String, max: Int = 4 shl 20): ByteArray? = runInterruptible(Dispatchers.IO) {
		client.newCall(Request.Builder().url(url).build()).execute().use { response ->
			if (!response.isSuccessful) null else response.body.bytes().takeIf { it.size <= max }
		}
	}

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
	suspend fun local(path: String, offline: NasOffline? = null, progress: (Long, Long) -> Unit = { _, _ -> }): File =
		offline?.fresh(path) ?: File(context.cacheDir, "nas/${hash(path)}/${path.substringAfterLast('/')}").let { file ->
			if (file.exists()) file else download(path, file, progress)
		}

	companion object {
		const val HOST = "nas.pshell"
		private val JSON = "application/json".toMediaType()

		fun hash(text: String): String = MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
	}
}
