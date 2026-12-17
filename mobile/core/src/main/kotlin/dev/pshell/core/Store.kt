package dev.pshell.core

import dev.pshell.lib.ui.tr
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.core.graphics.drawable.toBitmap
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.Device
import dev.pshell.lib.core.LogEntry
import dev.pshell.lib.core.Pc
import dev.pshell.lib.core.Sample
import dev.pshell.lib.core.Service
import dev.pshell.lib.core.Session
import dev.pshell.lib.core.VaultState
import dev.pshell.lib.core.get
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.core.Core
import dev.pshell.core.vault.VaultOps
import dev.pshell.core.widget.Widgets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

data class LauncherApp(val pkg: String, val label: String, val icon: Bitmap)

/** What the screens show, refreshed on demand and by core's events. */
class Store(private val context: Context, val core: Core) {
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	val vaultOps = VaultOps(core)

	val pcs = MutableStateFlow<List<Pc>>(emptyList())
	val devices = MutableStateFlow<List<Device>>(emptyList())
	val sessions = MutableStateFlow<List<Session>>(emptyList())
	val vault = MutableStateFlow<VaultState?>(null)
	val entries = MutableStateFlow<Int?>(null)
	val services = MutableStateFlow<List<Service>>(emptyList())
	val sample = MutableStateFlow<Sample?>(null)
	val history = MutableStateFlow<List<Sample>>(emptyList())
	val guard = MutableStateFlow<String?>(null)
	val lastLogin = MutableStateFlow<LogEntry?>(null)
	val log = MutableStateFlow<List<LogEntry>>(emptyList())
	val apps = MutableStateFlow<List<LauncherApp>>(emptyList())

	/** the event socket is open */
	val live = MutableStateFlow(false)

	/** a message for the snackbar */
	val message = MutableStateFlow<String?>(null)

	/** the app's screens are visible (not only a share or widget activity) */
	@Volatile var watching = false

	private suspend fun <T> quiet(block: suspend () -> T): T? = try {
		block()
	} catch (error: ApiError) {
		if (error.status != 0 && error.status != 401) message.value = error.message
		null
	} catch (error: Exception) {
		null
	}

	fun refreshAll() {
		refreshStart()
		refreshDevices()
		refreshVault()
		refreshServer()
	}

	fun refreshStart() {
		scope.launch { quiet { refreshPcs() } }
		scope.launch { App.instance.links.refresh() }
		scope.launch { quiet { vault.value = vaultOps.state() } }
		loadApps()
	}

	suspend fun refreshPcs() {
		pcs.value = Pc.list(core.call("GET", "/api/power"))
		Widgets.savePcs(context, pcs.value)
	}

	fun refreshDevices() {
		scope.launch { quiet { devices.value = Device.list(core.call("GET", "/api/devices")) } }
		scope.launch { quiet { sessions.value = Session.list(core.call("GET", "/api/sessions")) } }
		scope.launch { quiet { refreshPcs() } }
		scope.launch { quiet { vault.value = vaultOps.state() } }
	}

	fun refreshVault() {
		scope.launch {
			quiet { vault.value = vaultOps.state() }
			quiet { devices.value = Device.list(core.call("GET", "/api/devices")) }
			quiet { entries.value = vaultOps.entries() }
		}
	}

	fun refreshServer() {
		scope.launch { quiet { services.value = Service.list(core.call("GET", "/api/services")) } }
		scope.launch { quiet { guard.value = core.call("GET", "/api/guard")["level"].str } }
		scope.launch {
			quiet {
				sample.value = Sample.of(core.call("GET", "/api/health/now")["sample"])
				Widgets.saveSample(context, sample.value)
			}
		}
		scope.launch { quiet { history.value = Sample.history(core.call("GET", "/api/health/history?hours=24&step=600")) } }
		scope.launch { quiet { lastLogin.value = LogEntry.list(core.call("GET", "/api/log?kind=login&limit=1")).firstOrNull() } }
	}

	fun refreshLog() {
		scope.launch { quiet { log.value = LogEntry.list(core.call("GET", "/api/log?limit=100")) } }
	}

	/** The pshell apps on this phone that have a launcher entry. */
	fun loadApps() {
		scope.launch {
			apps.value = withContext(Dispatchers.IO) {
				val pm = context.packageManager
				val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
				pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
					.filter { it.activityInfo.packageName.startsWith("dev.pshell.") && it.activityInfo.packageName != context.packageName }
					.distinctBy { it.activityInfo.packageName }
					.map { LauncherApp(it.activityInfo.packageName, it.loadLabel(pm).toString(), it.loadIcon(pm).toBitmap(144, 144)) }
					.sortedBy { it.label.lowercase() }
			}
		}
	}

	/** Runs an action; its error goes to the snackbar. True when it went through. */
	suspend fun act(block: suspend () -> Unit): Boolean = try {
		block()
		true
	} catch (error: ApiError) {
		message.value = if (error.status == 0) tr("Server not reachable") else error.message
		false
	}

	fun wake(pc: Pc) = scope.launch {
		act { core.call("POST", "/api/power/${pc.id}/wake", JsonObject(mapOf("login" to JsonPrimitive(true), "stream" to JsonPrimitive(false)))) }
		quiet { refreshPcs() }
	}

	/** Over the PC link when it can, else through core's remote power. */
	fun lock(pc: Pc) = scope.launch {
		val links = App.instance.links
		val link = links.forPc(pc)
		if (link != null && links.view(pc)?.canLock == true) {
			links.lock(link)
			return@launch
		}
		if (act { core.call("POST", "/api/power/${pc.id}/command", JsonObject(mapOf("action" to JsonPrimitive("lock")))) }) message.value = tr("%s locked", pc.name)
	}

	// ── events while the app is in front ───────────────────────────────────
	private var socket: WebSocket? = null
	private var watcher: Job? = null

	fun startEvents() {
		if (watcher?.isActive == true) return
		watcher = scope.launch {
			var wait = 1000L
			while (true) {
				if (!core.signedIn.value) {
					delay(1000)
					continue
				}
				val address = core.base.value ?: core.find()
				if (address != null) {
					val closed = kotlinx.coroutines.CompletableDeferred<Unit>()
					val request = Request.Builder().url(core.websocketUrl(address)).build()
					socket = core.http.newWebSocket(request, object : WebSocketListener() {
						override fun onOpen(webSocket: WebSocket, response: Response) {
							live.value = true
						}

						override fun onMessage(webSocket: WebSocket, text: String) {
							scope.launch { event(text) }
						}

						override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
							webSocket.close(1000, null)
						}

						override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
							closed.complete(Unit)
						}

						override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
							closed.complete(Unit)
						}
					})
					closed.await()
					if (live.value) wait = 1000L
					live.value = false
				}
				delay(wait)
				wait = (wait * 2).coerceAtMost(30_000L)
			}
		}
	}

	fun stopEvents() {
		watcher?.cancel()
		watcher = null
		socket?.close(1000, null)
		socket = null
		live.value = false
	}

	private fun event(text: String) {
		val json = parseJson(text)
		when (json["type"].str) {
			"hello" -> {
				Sample.of(json["health"])?.let { sample.value = it }
				json["guard"]["level"].str.takeIf { it.isNotEmpty() }?.let { guard.value = it }
				if (json["services"] != null) services.value = Service.list(json)
			}
			"power" -> {
				pcs.value = Pc.list(json)
				Widgets.savePcs(context, pcs.value)
			}
			"vault" -> refreshVault()
			"apps" -> {
				dev.pshell.core.apps.AppStore.soon(context)
				scope.launch { App.instance.appStore.refresh() }
			}
			"peers" -> scope.launch { App.instance.links.refresh() }
			"device", "grants" -> refreshDevices()
			"health" -> Sample.of(json["sample"])?.let {
				sample.value = it
				history.value = (history.value + it).takeLast(200)
				Widgets.saveSample(context, it)
			}
			"service", "services" -> scope.launch { quiet { services.value = Service.list(core.call("GET", "/api/services")) } }
			"pressure" -> guard.value = json["level"].str
			"sync" -> if (json["col"].str == "ideas") App.instance.ideas.sync()
			"login" -> scope.launch { quiet { lastLogin.value = LogEntry.list(core.call("GET", "/api/log?kind=login&limit=1")).firstOrNull() } }
		}
	}
}
