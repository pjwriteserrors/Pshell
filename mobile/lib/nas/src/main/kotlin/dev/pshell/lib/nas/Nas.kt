package dev.pshell.lib.nas

import android.content.Context
import dev.pshell.lib.core.Secrets
import dev.pshell.lib.core.get
import dev.pshell.lib.core.long
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.LinkError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
import java.util.concurrent.TimeUnit

class NasError(val status: Int, message: String) : IOException(message.ifEmpty { "HTTP $status" })

/** A file or folder as `/api/ls` lists it (the fields a feature app needs). */
data class NasEntry(val name: String, val path: String, val dir: Boolean, val size: Long, /** seconds */ val mtime: Long)

/**
 * pshell-nas for a feature app (docs/nas.md › HTTP API), as the NAS app
 * reaches it: the base app's device token, else a NAS token from a linked PC
 * (`nas token`), kept. Requests go to http://nas.pshell/… and reach the
 * address that answers: beside core (port 8096), the last one, home, VPN.
 */
class Nas(context: Context, private val core: CoreConnection) {
	private val prefs = context.getSharedPreferences("nas", Context.MODE_PRIVATE)
	private val secrets = Secrets(prefs)
	@Volatile private var base: String? = null
	private val resolving = Mutex()
	private val asking = Any()
	@Volatile private var lastAsk = 0L

	private val probe = OkHttpClient.Builder().connectTimeout(2500, TimeUnit.MILLISECONDS).readTimeout(3, TimeUnit.SECONDS).callTimeout(4, TimeUnit.SECONDS).build()

	suspend fun resolve(): String? = resolving.withLock {
		base?.let { return@withLock it }
		val known = prefs.getString("server_id", null)
		val beside = core.where.value.base?.toHttpUrlOrNull()?.let { "http://${it.host}:$PORT" }
		for (address in listOfNotNull(beside, prefs.getString("last", null), HOME, VPN).distinct()) {
			val hello = try {
				runInterruptible(Dispatchers.IO) {
					probe.newCall(Request.Builder().url("$address/api/hello").build()).execute().use { response ->
						if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
						parseJson(response.body.string())
					}
				}
			} catch (error: Exception) {
				continue
			}
			val id = hello["server_id"].str
			if (id.isEmpty() || known != null && id != known) continue
			prefs.edit().putString("last", address).putString("server_id", id).apply()
			base = address
			return@withLock address
		}
		null
	}

	private fun ownToken(): String? = secrets.text("token")

	private fun token(): String? = ownToken() ?: core.deviceToken()

	private fun askPc(fresh: Boolean): Boolean = synchronized(asking) {
		val now = System.currentTimeMillis()
		if (now - lastAsk < if (fresh) 10 * 60_000 else 60_000) return false
		lastAsk = now
		val answer = try {
			runBlocking { core.call("", "nas", "token", JsonObject(mapOf("fresh" to JsonPrimitive(fresh))), timeoutSeconds = 20) }
		} catch (error: LinkError) {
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
		val address = base ?: runBlocking { resolve() } ?: throw IOException("NAS not reachable")
		val target = address.toHttpUrl()
		val url = request.url.newBuilder().scheme(target.scheme).host(target.host).port(target.port).build()
		fun send(bearer: String?): Response = try {
			chain.proceed(request.newBuilder().url(url).apply { if (bearer != null) header("Authorization", "Bearer $bearer") }.build())
		} catch (error: IOException) {
			base = null
			throw error
		}
		val own = ownToken()
		val response = send(token())
		if (response.code != 401) return response
		if (askPc(fresh = own != null)) {
			response.close()
			return send(token())
		}
		return response
	}

	val client: OkHttpClient by lazy {
		OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).addInterceptor(Interceptor { route(it) }).build()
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
		if (!response.isSuccessful) throw NasError(response.code, parsed["error"].str)
		return parsed
	}

	suspend fun get(path: String, vararg query: Pair<String, Any?>): JsonElement = runInterruptible(Dispatchers.IO) {
		client.newCall(Request.Builder().url(url(path, *query)).build()).execute().use { answer(it) }
	}

	private suspend fun send(method: String, path: String, body: Map<String, Any?>): JsonElement = runInterruptible(Dispatchers.IO) {
		client.newCall(Request.Builder().url(url(path)).header("X-Pshell", "1").method(method, json(body).toString().toRequestBody(JSON)).build()).execute().use { answer(it) }
	}

	/** A folder's entries; an empty list when it is not there. */
	suspend fun ls(path: String): List<NasEntry> = try {
		val answer = get("/api/ls", "path" to path)
		(answer["entries"] as? kotlinx.serialization.json.JsonArray).orEmpty().map { e ->
			NasEntry(e["name"].str, e["path"].str, e["dir"].str == "true", e["size"].long, ((e["mtime"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0).toLong())
		}
	} catch (error: NasError) {
		if (error.status == 404) emptyList() else throw error
	}

	suspend fun mkdirs(path: String) {
		var current = ""
		for (part in path.split('/').filter { it.isNotEmpty() }) {
			current += "/$part"
			try {
				send("POST", "/api/mkdir", mapOf("path" to current))
			} catch (error: NasError) {
				if (error.status != 409 && error.status != 400) throw error
			}
		}
	}

	/** A local file to [path] on the NAS (resumable: a 409 says where the NAS is). */
	suspend fun upload(file: File, path: String, conflict: String = "overwrite") =
		upload({ file.inputStream() }, file.length(), file.lastModified(), path, conflict)

	/**
	 * What [open] reads ([size] bytes, e.g. a content URI's stream) to [path]
	 * on the NAS, resumable; [progress] hears the bytes the NAS has.
	 */
	suspend fun upload(
		open: () -> java.io.InputStream, size: Long, modified: Long, path: String, conflict: String = "overwrite", progress: (Long) -> Unit = {},
	) {
		mkdirs(path.substringBeforeLast('/'))
		val start = send("POST", "/api/upload", mapOf("path" to path, "size" to size, "mtime" to modified / 1000.0, "conflict" to conflict))
		val id = start["id"].str
		if (id.isEmpty()) throw IOException("The NAS started no upload")
		var offset = start["offset"].long
		progress(offset)
		val buffer = ByteArray(CHUNK)
		while (offset < size) {
			val read = runInterruptible(Dispatchers.IO) {
				open().use { input ->
					input.skip(offset)
					var total = 0
					while (total < buffer.size) {
						val n = input.read(buffer, total, buffer.size - total)
						if (n < 0) break
						total += n
					}
					total
				}
			}
			if (read <= 0) throw IOException("The file is shorter than it said")
			val request = Request.Builder().url(url("/api/upload/$id")).header("Upload-Offset", offset.toString()).header("X-Pshell", "1")
				.put(buffer.toRequestBody(OCTETS, 0, read)).build()
			offset = runInterruptible(Dispatchers.IO) {
				client.newCall(request).execute().use { response ->
					val parsed = parseJson(response.body.string())
					when {
						response.code == 409 -> parsed["offset"].long
						!response.isSuccessful -> throw NasError(response.code, parsed["error"].str)
						else -> parsed["offset"].long.takeIf { it > 0 } ?: (offset + read)
					}
				}
			}
			progress(offset)
		}
		send("POST", "/api/upload/$id/done", emptyMap())
	}

	/** A download link for [paths] (`POST /api/shares`), [hours] long (0: for ever): the public one when the NAS has public shares, else the home one. */
	suspend fun share(paths: List<String>, hours: Int, note: String = ""): String {
		val answer = send("POST", "/api/shares", mapOf("paths" to paths, "kind" to "download", "expires" to hours, "note" to note))
		return answer["url_public"].str.ifEmpty { answer["url"].str }.ifEmpty { throw IOException("The NAS made no link") }
	}

	/** A NAS file (or any http://nas.pshell/… URL, e.g. a thumb) to a local one, through a temporary file beside it. */
	suspend fun download(path: String, target: File): File = fetch(fileUrl(path), target)

	suspend fun fetch(url: String, target: File): File = runInterruptible(Dispatchers.IO) {
		target.parentFile?.mkdirs()
		val partial = File(target.parentFile, ".${target.name}.part")
		client.newCall(Request.Builder().url(url).build()).execute().use { response ->
			if (!response.isSuccessful) answer(response)
			response.body.byteStream().use { input -> partial.outputStream().use { input.copyTo(it, 256 * 1024) } }
		}
		if (!partial.renameTo(target)) throw IOException("Could not keep ${target.name}")
		target
	}

	companion object {
		const val HOST = "nas.pshell"
		const val PORT = 8096
		const val HOME = "http://192.168.178.22:8096"
		const val VPN = "http://10.8.0.1:8096"
		private const val CHUNK = 4 * 1024 * 1024
		private val JSON = "application/json".toMediaType()
		private val OCTETS = "application/offset+octet-stream".toMediaType()

		private fun json(value: Any?): JsonElement = when (value) {
			null -> JsonNull
			is JsonElement -> value
			is String -> JsonPrimitive(value)
			is Number -> JsonPrimitive(value)
			is Boolean -> JsonPrimitive(value)
			is Map<*, *> -> JsonObject(value.entries.associate { (k, v) -> k.toString() to json(v) })
			is List<*> -> kotlinx.serialization.json.JsonArray(value.map { json(it) })
			else -> JsonPrimitive(value.toString())
		}
	}
}
