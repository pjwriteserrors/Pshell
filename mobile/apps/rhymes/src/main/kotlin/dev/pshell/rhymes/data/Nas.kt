package dev.pshell.rhymes.data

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

/**
 * The NAS for the songs' sound files (docs/nas.md › HTTP API), as the NAS app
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
			runBlocking { core.call("", "nas", "token", JsonObject(mapOf("fresh" to json(fresh))), timeoutSeconds = 20) }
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

	private fun answer(response: Response): JsonElement {
		val text = response.body.string()
		val parsed = if (text.isBlank()) JsonNull else parseJson(text)
		if (!response.isSuccessful) throw NasError(response.code, parsed["error"].str)
		return parsed
	}

	private suspend fun send(method: String, path: String, body: JsonObject): JsonElement = runInterruptible(Dispatchers.IO) {
		client.newCall(Request.Builder().url(url(path)).header("X-Pshell", "1").method(method, body.toString().toRequestBody(JSON)).build()).execute().use { answer(it) }
	}

	suspend fun mkdirs(path: String) {
		var current = ""
		for (part in path.split('/').filter { it.isNotEmpty() }) {
			current += "/$part"
			try {
				send("POST", "/api/mkdir", json(mapOf("path" to current)) as JsonObject)
			} catch (error: NasError) {
				if (error.status != 409 && error.status != 400) throw error
			}
		}
	}

	/** A local file to [path] on the NAS (resumable: a 409 says where the NAS is). */
	suspend fun upload(file: File, path: String) {
		mkdirs(path.substringBeforeLast('/'))
		val size = file.length()
		val start = send("POST", "/api/upload", json(mapOf("path" to path, "size" to size, "mtime" to file.lastModified() / 1000.0, "conflict" to "overwrite")) as JsonObject)
		val id = start["id"].str
		if (id.isEmpty()) throw IOException("The NAS started no upload")
		var offset = start["offset"].long
		val buffer = ByteArray(CHUNK)
		while (offset < size) {
			val read = runInterruptible(Dispatchers.IO) {
				file.inputStream().use { input ->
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
		}
		send("POST", "/api/upload/$id/done", JsonObject(emptyMap()))
	}

	/** A NAS file to a local one, through a temporary file beside it. */
	suspend fun download(path: String, target: File): File = runInterruptible(Dispatchers.IO) {
		target.parentFile?.mkdirs()
		val partial = File(target.parentFile, ".${target.name}.part")
		client.newCall(Request.Builder().url(fileUrl(path)).build()).execute().use { response ->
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
	}
}
