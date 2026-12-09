package dev.pshell.lib.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** How a call identifies itself: the signed-in user's session or this app's own device token. */
enum class As { Session, Device }

/**
 * pshell-core over HTTP: finds it (home, then VPN), keeps the session
 * cookie and the device token, and calls the API. The base app's own;
 * feature apps reach core through it ([DeviceApi] with its token).
 * [version] is the app's version name for the User-Agent.
 */
class Core(context: Context, version: String) {
	private val appContext = context.applicationContext
	val prefs = context.getSharedPreferences("core", Context.MODE_PRIVATE)
	val secrets = Secrets(prefs)
	private val cookies = SessionCookie(prefs)
	private val agent = "pshell-core-app/$version (Android ${Build.VERSION.RELEASE})"

	val http: OkHttpClient = OkHttpClient.Builder()
		.cookieJar(cookies)
		.connectTimeout(4, TimeUnit.SECONDS)
		.readTimeout(20, TimeUnit.SECONDS)
		.pingInterval(30, TimeUnit.SECONDS)
		.addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("User-Agent", agent).build()) }
		.build()
	private val bare = http.newBuilder().cookieJar(CookieJar.NO_COOKIES).build()
	private val probe = bare.newBuilder().connectTimeout(1500, TimeUnit.MILLISECONDS).readTimeout(2500, TimeUnit.MILLISECONDS).followRedirects(false).build()

	/** the address that answered, null while none does */
	val base = MutableStateFlow<String?>(null)

	/** the phone's own traffic goes through a VPN (WireGuard routes the home LAN too, so the address alone does not tell) */
	val vpn = MutableStateFlow(false)

	init {
		val connectivity = context.getSystemService(ConnectivityManager::class.java)
		connectivity?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
			override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
				vpn.value = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
			}

			override fun onLost(network: Network) {
				vpn.value = false
			}
		})
	}

	/**
	 * the signed-in user; null when signed out. Starts from the last answer
	 * kept in the preferences, so a cold start (a feature app binding the
	 * service, a widget) knows the account before core has answered.
	 */
	val account = MutableStateFlow(if (cookies.has()) kept() else null)
	val signedIn = MutableStateFlow(cookies.has())

	private fun kept(): Account? = prefs.getString("account", null)?.split('\u0000')?.takeIf { it.size == 3 && it[0].isNotEmpty() }
		?.let { Account(it[0], it[1], it[2] == "1") }

	private fun keep(who: Account?) {
		account.value = who
		val edit = prefs.edit()
		if (who == null) edit.remove("account") else edit.putString("account", listOf(who.name, who.role, if (who.totp) "1" else "0").joinToString("\u0000"))
		edit.apply()
	}
	val searching = MutableStateFlow(false)
	private val finding = Mutex()

	val emulator: Boolean = Build.FINGERPRINT.startsWith("generic") || Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish")

	val fixedAddress: String? get() = prefs.getString("address", "")?.takeIf { it.isNotBlank() }

	/** An address typed in; null (or one of the defaults) goes back to searching. */
	fun useAddress(value: String?) {
		val edit = prefs.edit()
		when {
			value == null -> edit.remove("address")
			Addresses.isDefault(value) -> edit.remove("address").putString("last", value)
			else -> edit.putString("address", value)
		}
		edit.apply()
	}

	// ── where core is ───────────────────────────────────────────────────────
	suspend fun find(): String? = finding.withLock {
		searching.value = true
		try {
			val list = Addresses.candidates(fixedAddress, prefs.getString("last", null), emulator)
			val found = withContext(Dispatchers.IO) { list.firstOrNull { reachable(it) } }
			if (found != null) prefs.edit().putString("last", found).apply()
			base.value = found
			found
		} finally {
			searching.value = false
		}
	}

	private fun reachable(address: String): Boolean = try {
		probe.newCall(Request.Builder().url("$address/api/health").build()).execute().use { it.code in 200..499 }
	} catch (error: Exception) {
		false
	}

	// ── calls ───────────────────────────────────────────────────────────────
	val deviceToken: String? get() = secrets.text("device_token")
	val deviceId: String? get() = prefs.getString("device_id", null)

	/** A call to core; throws [ApiError] (status 0: core not reachable). */
	suspend fun call(method: String, path: String, body: JsonElement? = null, auth: As = As.Session): JsonElement = withContext(Dispatchers.IO) {
		var address = base.value ?: find() ?: throw ApiError(0, "offline", "Server not reachable")
		val response = try {
			send(address, method, path, body, auth)
		} catch (error: IOException) {
			// another network: look again once
			address = find() ?: throw ApiError(0, "offline", "Server not reachable")
			try {
				send(address, method, path, body, auth)
			} catch (again: IOException) {
				throw ApiError(0, "offline", again.message ?: "Server not reachable")
			}
		}
		val (status, json) = response
		if (status in 200..299) return@withContext json
		val error = ApiError.of(status, json)
		if (status == 401 && error.code == "auth" && auth == As.Session) signedOut()
		throw error
	}

	private fun send(address: String, method: String, path: String, body: JsonElement?, auth: As): Pair<Int, JsonElement> {
		val builder = Request.Builder().url(address + path).header("X-Pshell", "1")
		val payload = when {
			body != null -> body.toString().toRequestBody(JSON)
			method == "GET" || method == "DELETE" -> null
			else -> "{}".toRequestBody(JSON)
		}
		builder.method(method, payload)
		val client = if (auth == As.Device) {
			val token = deviceToken ?: throw ApiError(401, "no_device", "This device has no token")
			builder.header("Authorization", "Bearer $token")
			bare
		} else http
		client.newCall(builder.build()).execute().use { response ->
			val text = response.body.string()
			return response.code to (if (text.isBlank()) JsonNull else parseJson(text))
		}
	}

	// ── the account ─────────────────────────────────────────────────────────
	/** Signs in; an [ApiError] with code `totp` asks for the code from the app. */
	suspend fun login(name: String, password: String, code: String?): Account {
		val body = buildMap<String, JsonElement> {
			put("name", JsonPrimitive(name))
			put("password", JsonPrimitive(password))
			if (!code.isNullOrBlank()) put("code", JsonPrimitive(code.trim()))
		}
		val answer = call("POST", "/api/auth/login", JsonObject(body))
		signedIn.value = cookies.has()
		val who = Account.of(answer) ?: throw ApiError(500, "error", "No user in the answer")
		keep(who)
		ensureDevice()
		return who
	}

	/**
	 * This app as a device of its own (core `read`, owner: the user): minted
	 * right after the password, when the session is confirmed; kept while
	 * its token still works.
	 */
	suspend fun ensureDevice() {
		if (deviceToken != null) {
			val ok = runCatching { call("GET", "/api/auth/me", auth = As.Device) }
			if (ok.isSuccess) {
				// the token may belong to another device now (two of the same phone joined in core)
				ok.getOrNull()["device"]["id"].str.takeIf { it.isNotEmpty() && it != deviceId }
					?.let { prefs.edit().putString("device_id", it).apply() }
				return
			}
			val error = ok.exceptionOrNull()
			if (error is ApiError && error.status == 0) return
		}
		val name = deviceName()
		// this phone may be in core already, made by an older app (the same name): take that one over
		val me = account.value?.name ?: me()?.name
		val same = runCatching { call("GET", "/api/devices")["devices"].list }.getOrDefault(emptyList()).firstOrNull {
			it["kind"].str == "phone" && it["owner"].str == me && it["name"].str.equals(name, ignoreCase = true)
		}
		val body = buildMap<String, JsonElement> {
			put("name", JsonPrimitive(name))
			put("kind", JsonPrimitive("phone"))
			if (same != null) put("adopt", JsonPrimitive(same["id"].str))
		}
		val answer = call("POST", "/api/devices/self", JsonObject(body))
		secrets.putText("device_token", answer["token"].str)
		prefs.edit().putString("device_id", answer["device"]["id"].str).apply()
	}

	/** the name the phone has in its settings ("PJ's A55"), else the model */
	fun deviceName(): String =
		Settings.Global.getString(appContext.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL

	suspend fun me(): Account? {
		val who = Account.of(call("GET", "/api/auth/me"))
		keep(who)
		return who
	}

	suspend fun confirm(password: String, code: String?) {
		val body = buildMap<String, JsonElement> {
			put("password", JsonPrimitive(password))
			if (!code.isNullOrBlank()) put("code", JsonPrimitive(code.trim()))
		}
		call("POST", "/api/auth/confirm", JsonObject(body))
	}

	suspend fun logout() {
		runCatching { call("POST", "/api/auth/logout") }
		signedOut()
	}

	private fun signedOut() {
		cookies.clear()
		keep(null)
		signedIn.value = false
	}

	fun websocketUrl(address: String) = address.replaceFirst("http", "ws") + "/api/events"

	companion object {
		val JSON = "application/json".toMediaType()
	}
}

/**
 * core's session cookie, kept in the preferences and sent to whichever
 * address core answers at (home or VPN: it is the same server).
 */
private class SessionCookie(private val prefs: android.content.SharedPreferences) : CookieJar {
	fun has() = !prefs.getString(KEY, null).isNullOrEmpty()

	fun clear() = prefs.edit().remove(KEY).apply()

	override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
		for (cookie in cookies) {
			if (cookie.name != NAME) continue
			if (cookie.value.isEmpty() || cookie.expiresAt < System.currentTimeMillis()) clear()
			else prefs.edit().putString(KEY, cookie.value).apply()
		}
	}

	override fun loadForRequest(url: HttpUrl): List<Cookie> {
		val value = prefs.getString(KEY, null) ?: return emptyList()
		return listOf(Cookie.Builder().name(NAME).value(value).hostOnlyDomain(url.host).path("/").httpOnly().build())
	}

	companion object {
		const val NAME = "pshell_session"
		const val KEY = "session"
	}
}
