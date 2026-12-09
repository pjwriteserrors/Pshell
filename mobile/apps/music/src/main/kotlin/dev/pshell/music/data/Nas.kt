package dev.pshell.music.data

import android.content.Context
import dev.pshell.lib.core.Secrets
import dev.pshell.lib.core.get
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.LinkError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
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
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

class NasError(val status: Int, val code: String, message: String) : IOException(message.ifEmpty { code.ifEmpty { "HTTP $status" } })

/**
 * pshell-nas for the music (docs/nas.md › Music), as the NAS app reaches it:
 * the base app's device token, else a NAS token from a linked PC (`nas
 * token`), kept. Requests go to http://nas.pshell/… and reach the address
 * that answers: beside core (port 8096), the last one, home, VPN. Media3,
 * Coil and the downloads all use [client].
 */
class Nas(context: Context, private val core: CoreConnection) {
	private val prefs = context.getSharedPreferences("nas", Context.MODE_PRIVATE)
	private val secrets = Secrets(prefs)
	val base = MutableStateFlow<String?>(null)
	private val resolving = Mutex()
	private val asking = Any()
	@Volatile private var lastAsk = 0L

	private val probe = OkHttpClient.Builder().connectTimeout(2500, TimeUnit.MILLISECONDS).readTimeout(3, TimeUnit.SECONDS).callTimeout(4, TimeUnit.SECONDS).build()

	suspend fun resolve(): String? = resolving.withLock {
		base.value?.let { return@withLock it }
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
			base.value = address
			return@withLock address
		}
		null
	}

	fun forgetAddress() {
		base.value = null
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
		val address = base.value ?: runBlocking { resolve() } ?: throw IOException("NAS not reachable")
		val target = address.toHttpUrl()
		val url = request.url.newBuilder().scheme(target.scheme).host(target.host).port(target.port).build()
		fun send(bearer: String?): Response = try {
			chain.proceed(request.newBuilder().url(url).apply { if (bearer != null) header("Authorization", "Bearer $bearer") }.build())
		} catch (error: IOException) {
			if (error is ConnectException || error is NoRouteToHostException || error is UnknownHostException || error is SocketTimeoutException && error.message.orEmpty().contains("connect")) base.compareAndSet(address, null)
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
	fun coverUrl(path: String, size: Int = 256) = url("/api/music/cover", "path" to path, "size" to size)

	private fun answer(response: Response): JsonElement {
		val text = response.body.string()
		val parsed = if (text.isBlank()) JsonNull else parseJson(text)
		if (!response.isSuccessful) throw NasError(response.code, parsed["code"].str, parsed["error"].str.ifEmpty { if (response.code == 401) "No NAS access" else "HTTP ${response.code}" })
		return parsed
	}

	suspend fun get(path: String, vararg query: Pair<String, Any?>): JsonElement = runInterruptible(Dispatchers.IO) {
		client.newCall(Request.Builder().url(url(path, *query)).build()).execute().use { answer(it) }
	}

	/** Raw bytes to the NAS (the recognizer's clip). */
	suspend fun post(path: String, bytes: ByteArray, type: String, vararg query: Pair<String, Any?>): JsonElement = runInterruptible(Dispatchers.IO) {
		val request = Request.Builder().url(url(path, *query)).header("X-Pshell", "1").post(bytes.toRequestBody(type.toMediaType())).build()
		client.newBuilder().readTimeout(90, TimeUnit.SECONDS).build().newCall(request).execute().use { answer(it) }
	}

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
		if (!partial.renameTo(target)) throw IOException("Could not keep ${target.name}")
		target
	}

	/** A small text file of the NAS (an `.lrc`), null when it is not there. */
	suspend fun text(path: String): String? = runInterruptible(Dispatchers.IO) {
		client.newCall(Request.Builder().url(fileUrl(path)).build()).execute().use { response ->
			if (response.code == 404) null else if (!response.isSuccessful) answer(response).let { null } else response.body.string()
		}
	}

	companion object {
		const val HOST = "nas.pshell"
		const val PORT = 8096
		const val HOME = "http://192.168.178.22:8096"
		const val VPN = "http://10.8.0.1:8096"
	}
}
