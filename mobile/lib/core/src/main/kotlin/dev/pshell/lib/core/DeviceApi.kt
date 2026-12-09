package dev.pshell.lib.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * core for a feature app: the base app says where core is and lends its
 * device token (`:lib:link` CoreConnection), the calls go out as that
 * device – one sign-in for all apps. Throws [ApiError] like [Core.call]
 * (status 0: core not reachable, 401: the token is gone).
 */
class DeviceApi(
	private val base: () -> String?,
	private val token: () -> String?,
	agent: String = "pshell-app",
	client: OkHttpClient? = null,
) {
	val http: OkHttpClient = client ?: OkHttpClient.Builder()
		.connectTimeout(4, TimeUnit.SECONDS)
		.readTimeout(20, TimeUnit.SECONDS)
		.addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("User-Agent", agent).build()) }
		.build()

	suspend fun call(method: String, path: String, body: JsonElement? = null): JsonElement = withContext(Dispatchers.IO) {
		val address = base() ?: throw ApiError(0, "offline", "Server not reachable")
		val bearer = token() ?: throw ApiError(401, "no_device", "This device has no token")
		val payload = when {
			body != null -> body.toString().toRequestBody(Core.JSON)
			method == "GET" || method == "DELETE" -> null
			else -> "{}".toRequestBody(Core.JSON)
		}
		val request = Request.Builder().url(address + path).header("X-Pshell", "1").header("Authorization", "Bearer $bearer")
			.method(method, payload).build()
		val (status, json) = try {
			http.newCall(request).execute().use { response ->
				val text = response.body.string()
				response.code to (if (text.isBlank()) JsonNull else parseJson(text))
			}
		} catch (error: IOException) {
			throw ApiError(0, "offline", error.message ?: "Server not reachable")
		}
		if (status in 200..299) json else throw ApiError.of(status, json)
	}
}
