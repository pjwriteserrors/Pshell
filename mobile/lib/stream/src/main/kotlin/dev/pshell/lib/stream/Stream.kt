package dev.pshell.lib.stream

import dev.pshell.lib.ui.tr
import android.content.SharedPreferences
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Getting one PC ready for Moonlight (docs/remote-app.md "Stream",
 * docs/games-app.md "Play here"): woken when it sleeps (pcore `wake {login,
 * stream}`: it signs in and starts Sunshine by itself), else Sunshine
 * started through pcore (`command sunshine`); pairing by the PIN Moonlight
 * shows (pcore `pair`, the shell hands it to Sunshine); then the trampoline
 * with the host Sunshine names. [linkAwake]: whether the base app's link says
 * the PC is up (null: no link to it known); [pcName]: its name there.
 */
class Stream(
	private val power: Power,
	private val pc: String,
	private val prefs: SharedPreferences,
	private val linkAwake: () -> Boolean? = { null },
	private val pcName: () -> String = { "" },
	private val say: (String) -> Unit = {},
) {
	enum class Phase { Todo, Current, Done, Failed }

	var waking by mutableStateOf(false)
		private set
	var sunshine by mutableStateOf(Phase.Todo)
		private set
	var paired by mutableStateOf(prefs.getBoolean("paired:$pc", false))
		private set
	var opening by mutableStateOf(false)
		private set

	private fun look() = power.look(pc)

	/** Whether the PC is up as far as anybody knows (pcore's look, else the link). */
	fun awake(): Boolean = look()?.let { it.online || it.session } ?: (linkAwake() == true)

	/** Remote's way: wakes the PC or starts Sunshine, and waits until Sunshine answers. */
	suspend fun prepare() {
		power.refresh()
		if (look()?.stream == true) {
			sunshine = Phase.Done
			return
		}
		sunshine = Phase.Current
		val asleep = look()?.let { !it.online && !it.session } ?: (linkAwake() == false)
		if (asleep) {
			waking = true
			if (!power.wake(pc, stream = true)) {
				waking = false
				sunshine = Phase.Failed
				return
			}
		} else if (!power.command(pc, "sunshine")) {
			sunshine = Phase.Failed
			return
		}
		val up = withTimeoutOrNull(if (asleep) WAKE_MS else SUNSHINE_MS) {
			while (look()?.stream != true) {
				delay(2_000)
				power.refresh()
				if (look()?.online == true) waking = false
			}
			true
		} ?: false
		waking = false
		sunshine = if (up) Phase.Done else Phase.Failed
	}

	/**
	 * Wakes the PC when it sleeps ([stream]: Sunshine starts with it) and
	 * waits until it is up; true when it is. [ready] may say more is needed
	 * than pcore's look (the link to it).
	 */
	suspend fun wake(stream: Boolean, ready: () -> Boolean = { true }): Boolean {
		power.refresh()
		if (awake() && ready()) return true
		if (!awake()) {
			waking = true
			if (!power.wake(pc, stream = stream)) {
				waking = false
				return false
			}
		}
		val up = withTimeoutOrNull(WAKE_MS) {
			while (!(awake() && ready())) {
				delay(2_000)
				power.refresh()
			}
			true
		} ?: false
		waking = false
		return up
	}

	/** Sunshine on the PC (started through pcore unless it runs), waited for. */
	suspend fun startSunshine(): Boolean {
		power.refresh()
		if (look()?.stream == true) {
			sunshine = Phase.Done
			return true
		}
		sunshine = Phase.Current
		// a PC woken with `stream` starts it by itself: a moment for that first
		val asked = withTimeoutOrNull(6_000) {
			while (look()?.stream != true) {
				delay(2_000)
				power.refresh()
			}
			true
		} ?: power.command(pc, "sunshine")
		if (!asked) {
			sunshine = Phase.Failed
			return false
		}
		val up = withTimeoutOrNull(SUNSHINE_MS) {
			while (look()?.stream != true) {
				delay(2_000)
				power.refresh()
			}
			true
		} ?: false
		sunshine = if (up) Phase.Done else Phase.Failed
		return up
	}

	/** The PIN Moonlight shows for this PC, handed to its Sunshine through pcore. */
	suspend fun pair(pin: String): Boolean {
		if (!power.pair(pc, pin, Build.MODEL ?: "Phone")) return false
		remember(true)
		return true
	}

	/** Paired already (in another app or Moonlight itself). */
	fun markPaired() = remember(true)

	fun forgetPairing() = remember(false)

	private fun remember(value: Boolean) {
		paired = value
		prefs.edit().putBoolean("paired:$pc", value).apply()
	}

	/** What to open: the host as Sunshine names it (its uniqueid when it says so), [appName] or the app list. */
	suspend fun connect(appName: String?): Moonlight.Launch? {
		opening = true
		try {
			val look = look()
			val host = look?.ip?.takeIf { it.isNotEmpty() }?.let { serverInfo(it) }
				?: Moonlight.Host("", look?.host?.ifEmpty { null } ?: pcName())
			if (host.name.isEmpty()) {
				say(tr("The PC's name is not known"))
				return null
			}
			return Moonlight.launch(host, appName)
		} finally {
			opening = false
		}
	}

	companion object {
		const val WAKE_MS = 240_000L
		const val SUNSHINE_MS = 90_000L

		private val http by lazy { OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS).build() }

		/** Sunshine's `/serverinfo` on its plain port, which answers without pairing. */
		suspend fun serverInfo(ip: String): Moonlight.Host? = withContext(Dispatchers.IO) {
			val address = if (ip.contains(':')) "[$ip]" else ip
			runCatching {
				http.newCall(Request.Builder().url("http://$address:47989/serverinfo").build()).execute().use { response ->
					if (response.isSuccessful) Moonlight.serverInfo(response.body.string()) else null
				}
			}.getOrNull()
		}
	}
}
