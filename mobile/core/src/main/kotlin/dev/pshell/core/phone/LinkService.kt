package dev.pshell.core.phone

import dev.pshell.lib.ui.tr
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.IBinder
import dev.pshell.core.App
import dev.pshell.core.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Keeps the links to the PCs open for good – the PCs reach the phone at any
 * time (unlock, questions, find, files) and hear its notifications and
 * calls – and runs what works without the app open: the media controls,
 * the phone's status, the PCs' notifications and clipboard, "PC locked".
 * Runs while the app knows PCs or has its device token; a notification of
 * the lowest importance says where it is linked.
 */
class LinkService : Service() {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	private lateinit var media: MediaControls
	private lateinit var status: PhoneStatus
	private lateinit var quiet: Quiet
	private lateinit var presence: Presence
	private var network: ConnectivityManager.NetworkCallback? = null
	private var started = false

	override fun onBind(intent: Intent?): IBinder? = null

	override fun onCreate() {
		super.onCreate()
		val app = application as App
		val manager = getSystemService(NotificationManager::class.java)
		try {
			startForeground(Channels.ID_LINK, notification(null), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
		} catch (error: Exception) {
			// started where Android does not allow it after all: the next start in front tries again
			stopSelf()
			return
		}
		started = true
		app.links.hold()
		scope.launch {
			// with PCs: which one is linked; without (a member who has none, e.g. EV): only the server
			combine(app.links.views, app.links.peers, app.core.base, dev.pshell.lib.ui.Lang.changes) { views, peers, base, _ ->
				when {
					peers.isEmpty() -> if (base != null) tr("Connected to the server") else tr("Server not reached")
					else -> peers.firstOrNull { views[it.device]?.linked == true }?.name?.let { tr("Connected to %s", it) } ?: tr("Looking for the PC")
				}
			}.distinctUntilChanged().collect { title -> manager.notify(Channels.ID_LINK, notification(title)) }
		}
		scope.launch {
			app.links.peers.collect { if (it.isEmpty() && app.core.deviceToken == null) stopSelf() }
		}
		media = MediaControls(app, scope).also { it.start() }
		status = PhoneStatus(app, scope).also { it.start() }
		ClipboardSync.watch(app, scope)
		PcNotifications.watch(app, scope)
		EventsToApps.watch(app, scope)
		Unlocks.watch(app, scope)
		// core counts the phone online while this socket is open
		presence = Presence(app, scope).also { it.start() }
		quiet = Quiet(app, scope, status.use, presence.where, presence.open).also { it.start() }
		// a network that comes back: the PCs and core at once, not at the next retry
		val connectivity = getSystemService(ConnectivityManager::class.java)
		network = object : ConnectivityManager.NetworkCallback() {
			override fun onAvailable(network: Network) {
				app.links.retryNow()
				presence.kick()
			}
		}.also { callback -> runCatching { connectivity.registerDefaultNetworkCallback(callback) } }
		scope.launch { app.links.refresh() }
		running = true
	}

	override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

	override fun onDestroy() {
		running = false
		if (!started) return super.onDestroy()
		network?.let { callback -> runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(callback) } }
		media.stop()
		quiet.stop()
		status.stop()
		presence.stop()
		scope.cancel()
		(application as App).links.release()
		super.onDestroy()
	}

	private fun notification(title: String?): Notification {
		val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
		return Notification.Builder(this, Channels.LINK)
			.setSmallIcon(dev.pshell.core.R.drawable.ic_stat)
			.setContentTitle(title ?: "netcore")
			.setContentIntent(open)
			.setOngoing(true)
			.setShowWhen(false)
			.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
			.build()
	}

	companion object {
		@Volatile var running = false
			private set

		/** Starts it where Android allows (the app in front, a boot, an update); quietly not elsewhere. */
		fun start(context: Context) {
			val app = context.applicationContext as App
			if (running || (app.links.peers.value.isEmpty() && app.core.deviceToken == null)) return
			runCatching { context.startForegroundService(Intent(context, LinkService::class.java)) }
		}
	}
}

/** After a restart of the phone or an update of the app, the link comes back by itself. */
class BootReceiver : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) LinkService.start(context)
	}
}
