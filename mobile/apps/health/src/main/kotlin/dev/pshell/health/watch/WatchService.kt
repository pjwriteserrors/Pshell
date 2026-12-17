package dev.pshell.health.watch

import dev.pshell.lib.ui.tr
import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import dev.pshell.health.App
import dev.pshell.health.MainActivity
import dev.pshell.health.R
import dev.pshell.lib.core.get
import dev.pshell.lib.core.bool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Holds the watch while "Keep connected" is on: the link, the phone's use
 * (screen and lock, for the away rule), the PCs' presence and their
 * notifications, and tells the PCs that this phone owns the watch.
 */
class WatchService : Service() {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
	private val pcJobs = HashMap<String, Job>()

	private val screen = object : BroadcastReceiver() {
		override fun onReceive(context: Context, intent: Intent) = Forward.phoneUse(inUse(context))
	}

	override fun onBind(intent: Intent?): IBinder? = null

	override fun onCreate() {
		super.onCreate()
		val app = application as App
		val manager = getSystemService(NotificationManager::class.java)
		manager.createNotificationChannel(NotificationChannel(CHANNEL, tr("Watch connection"), NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
		startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
		Forward.phoneUse(inUse(this))
		registerReceiver(screen, IntentFilter().apply {
			addAction(Intent.ACTION_SCREEN_ON)
			addAction(Intent.ACTION_SCREEN_OFF)
			addAction(Intent.ACTION_USER_PRESENT)
		})
		scope.launch {
			app.prefs.keep.flow.collect { on ->
				if (!on) {
					Link.keep(this@WatchService, false, "", null)
					stopSelf()
					return@collect
				}
				if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED)
					Link.keep(this@WatchService, true, app.prefs.address.value, app.prefs.keyBytes())
			}
		}
		// the PCs: away or not, and their notifications while their user is away
		scope.launch {
			app.core.pcs.collect { pcs ->
				val linked = pcs.filter { it.linked }.map { it.id }.toSet()
				for (gone in pcJobs.keys - linked) {
					pcJobs.remove(gone)?.cancel()
					Forward.pcGone(gone)
				}
				for (pc in pcs) {
					if (!pc.linked) continue
					Forward.pcLocked(pc.id, pc.locked)
					if (pc.id in pcJobs) continue
					pcJobs[pc.id] = scope.launch {
						launch { app.core.topic(pc.id, "notifications").collect { data -> if (data != null) Forward.pcSaid(pc.id, data["away"].bool) } }
						launch {
							app.core.events(pc.id, "notifications").collect { event ->
								when (event.name) {
									"posted" -> Forward.pcPosted(pc.id, event.data)
									"closed" -> Forward.pcClosed(pc.id, event.data)
								}
							}
						}
					}
				}
			}
		}
		// the PCs learn who owns the watch and whether the phone is in use (their amazfit plugin stands back)
		scope.launch {
			combine(Link.flow, Forward.phone, app.core.pcs) { state, phone, _ -> (state.link == "ready") to phone.inUse }
				.distinctUntilChanged().collect { (owner, inUse) -> app.repo.tellPcs(owner, inUse) }
		}
		scope.launch {
			while (true) {
				delay(5 * 60_000L)
				app.repo.tellPcs(Link.flow.value.link == "ready", Forward.phone.value.inUse)
			}
		}
		// pshell-core hears that the watch gets the phone's notifications (docs/core.md "Presence"):
		// then a phone nobody holds keeps quiet, also where no PC is in reach; again every minute while so
		scope.launch {
			combine(Link.flow, app.prefs.notifyPhone.flow) { state, on -> state.link == "ready" && on }
				.distinctUntilChanged().collectLatest { watch ->
					while (true) {
						runCatching { app.core.api.call("PUT", "/api/presence/self", JsonObject(mapOf("watch" to JsonPrimitive(watch)))) }
						if (!watch) break
						delay(60_000L)
					}
				}
		}
	}

	override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

	override fun onDestroy() {
		runCatching { unregisterReceiver(screen) }
		scope.cancel()
		(application as App).repo.tellPcsAsync(false, Forward.phone.value.inUse)
		super.onDestroy()
	}

	private fun notification(): Notification {
		val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
		return Notification.Builder(this, CHANNEL)
			.setSmallIcon(R.drawable.ic_notification)
			.setContentTitle(tr("Watch"))
			.setContentIntent(open)
			.setOngoing(true)
			.setShowWhen(false)
			.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
			.build()
	}

	companion object {
		private const val CHANNEL = "watch"
		private const val ID = 1

		fun inUse(context: Context): Boolean {
			val interactive = context.getSystemService(PowerManager::class.java)?.isInteractive ?: true
			val locked = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked ?: false
			return interactive && !locked
		}

		fun start(context: Context) {
			val app = context.applicationContext as App
			if (!app.prefs.keep.value || app.prefs.address.value.isEmpty()) return
			runCatching { context.startForegroundService(Intent(context, WatchService::class.java)) }
		}
	}
}
