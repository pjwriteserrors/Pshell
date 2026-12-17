package dev.pshell.files.work

import dev.pshell.lib.ui.tr
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.pshell.files.App
import dev.pshell.files.MainActivity
import dev.pshell.files.R
import dev.pshell.files.data.Download
import dev.pshell.files.data.Downloads
import dev.pshell.files.data.Format
import dev.pshell.files.data.obj
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.PcState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The download watcher (mockup screen 8): while a linked PC downloads, an
 * ongoing notification with the first download's progress, speed and time
 * left, Pause and Cancel; a finished one tells with Open on PC, Show and To
 * phone. Started by the app while it is in front and something runs, and by
 * the 15-minute check; stops itself once nothing has run for a while.
 */
class Watcher : Service() {
	private val app get() = application as App
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var job: Job? = null

	/** what each PC's downloads were at the last snapshot: pc → key → state */
	private val before = HashMap<String, Map<String, String>>()

	override fun onBind(intent: Intent?): IBinder? = null

	override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
		val first = NotificationCompat.Builder(this, Notes.WATCH).setSmallIcon(R.drawable.ic_notification)
			.setContentTitle(tr("Downloads")).setOngoing(true).setSilent(true).build()
		try {
			startForeground(ONGOING, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
		} catch (error: Exception) {
			stopSelf()
			return START_NOT_STICKY
		}
		if (job?.isActive != true) job = scope.launch { watch() }
		return START_NOT_STICKY
	}

	@OptIn(ExperimentalCoroutinesApi::class)
	private suspend fun watch() {
		val core = app.core
		core.connect()
		var idle = 0L
		val pcs = core.pcs.map { list -> list.filter { it.linked && it.on("downloads") } }.distinctUntilChanged { a, b -> a.map { it.id } == b.map { it.id } }
		val snapshots = pcs.flatMapLatest { list ->
			if (list.isEmpty()) flowOf(emptyList())
			else combine(list.map { pc -> core.topic(pc.id, "downloads").map { pc to (Downloads.of(it) ?: Downloads.Empty) } }) { it.toList() }
		}
		val ticker = scope.launch {
			while (true) {
				delay(5_000)
				idle += 5_000
				if (idle >= IDLE) {
					stopSelf()
					break
				}
			}
		}
		try {
			snapshots.collect { all ->
				val running = all.flatMap { (pc, downloads) -> downloads.running.map { pc to it } }
				if (running.isNotEmpty()) idle = 0
				for ((pc, downloads) in all) finished(pc, downloads)
				show(running, all.sumOf { it.second.speed })
				app.repo.widgetDownloads(all.firstOrNull { it.second.running.isNotEmpty() }?.second ?: all.firstOrNull()?.second)
			}
		} finally {
			ticker.cancel()
		}
	}

	private fun show(running: List<Pair<PcState, Download>>, speed: Double) {
		val manager = getSystemService(NotificationManager::class.java) ?: return
		val (pc, item) = running.firstOrNull() ?: run {
			manager.notify(ONGOING, NotificationCompat.Builder(this, Notes.WATCH).setSmallIcon(R.drawable.ic_notification)
				.setContentTitle(tr("Downloads")).setContentText(tr("Nothing running")).setOngoing(true).setSilent(true).build())
			return
		}
		val more = if (running.size > 1) " · " + tr("+%d more", running.size - 1) else ""
		val text = listOf(Format.of(item.received, item.total), Format.speed(item.speed)).filter { it.isNotEmpty() }.joinToString(" · ") + more
		val builder = NotificationCompat.Builder(this, Notes.WATCH).setSmallIcon(R.drawable.ic_notification)
			.setSubText(listOf(pc.name, Format.eta(item.eta)).filter { it.isNotEmpty() }.joinToString(" · "))
			.setContentTitle(item.name).setContentText(text).setOngoing(true).setSilent(true).setOnlyAlertOnce(true)
			.setProgress(1000, (item.fraction * 1000).toInt(), item.total <= 0)
			.setContentIntent(openApp(this, MainActivity.TAB_DOWNLOADS))
			.addAction(0, tr("Pause"), action(this, WatchActions.PAUSE, pc.id, item))
			.addAction(0, tr("Cancel"), action(this, WatchActions.CANCEL, pc.id, item))
		if (speed > 0 && running.size > 1) builder.setStyle(NotificationCompat.BigTextStyle().bigText(text + "\n" + tr("%s in all", Format.speed(speed))))
		runCatching { manager.notify(ONGOING, builder.build()) }
	}

	/** A download that was running and is done now tells so. */
	private fun finished(pc: PcState, downloads: Downloads) {
		val was = before[pc.id]
		before[pc.id] = downloads.items.associate { it.key to it.state }
		if (was == null || !Notes.allowed(this)) return
		val manager = getSystemService(NotificationManager::class.java) ?: return
		for (item in downloads.items) {
			if (!item.done || was[item.key] == null || was[item.key] == "done") continue
			val id = DONE_BASE + (pc.id + item.key).hashCode().and(0xffff)
			val note = NotificationCompat.Builder(this, Notes.DONE).setSmallIcon(R.drawable.ic_notification)
				.setSubText(pc.name).setContentTitle(tr("%s finished", item.name))
				.setContentText(listOf(Format.size(item.total.coerceAtLeast(item.received)), Notes.short(item.path.substringBeforeLast('/'))).filter { it.isNotEmpty() }.joinToString(" · "))
				.setContentIntent(openApp(this, MainActivity.TAB_DOWNLOADS)).setAutoCancel(true)
				.addAction(0, tr("Open on PC"), action(this, WatchActions.OPEN, pc.id, item, id))
				.addAction(0, tr("Show"), action(this, WatchActions.REVEAL, pc.id, item, id))
				.addAction(0, tr("To phone"), action(this, WatchActions.TO_PHONE, pc.id, item, id))
				.build()
			runCatching { manager.notify(id, note) }
		}
	}

	override fun onDestroy() {
		scope.cancel()
		running = false
		super.onDestroy()
	}

	companion object {
		const val ONGOING = 7001
		private const val DONE_BASE = 0x20000
		private const val IDLE = 30_000L
		@Volatile private var running = false

		/** Starts the watcher; from the background Android may refuse, then it waits for the next chance. */
		fun start(context: Context) {
			if (running) return
			try {
				context.startForegroundService(Intent(context, Watcher::class.java))
				running = true
			} catch (error: Exception) {
				// ForegroundServiceStartNotAllowedException: not now
			}
		}

		fun openApp(context: Context, tab: String): PendingIntent = PendingIntent.getActivity(
			context, tab.hashCode(), Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, tab)
				.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
			PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
		)

		fun action(context: Context, what: String, pc: String, item: Download, note: Int = 0): PendingIntent = PendingIntent.getBroadcast(
			context, (what + pc + item.key).hashCode(),
			Intent(context, WatchActions::class.java).setAction(what).putExtra("pc", pc).putExtra("key", item.key)
				.putExtra("path", item.path).putExtra("name", item.name).putExtra("size", item.total).putExtra("note", note),
			PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
		)
	}
}

/** The watcher's buttons: through the PC's `downloads`, To phone as a fetch. */
class WatchActions : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		val app = context.applicationContext as App
		val pc = intent.getStringExtra("pc").orEmpty()
		val key = intent.getStringExtra("key").orEmpty()
		val action = intent.action ?: return
		val note = intent.getIntExtra("note", 0)
		if (note != 0) context.getSystemService(NotificationManager::class.java)?.cancel(note)
		if (action == TO_PHONE) {
			FetchWorker.start(context, pc, app.repo.name(pc), intent.getStringExtra("name").orEmpty(), intent.getLongExtra("size", -1), path = intent.getStringExtra("path").orEmpty())
			return
		}
		val pending = goAsync()
		CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
			try {
				app.core.connect()
				withTimeoutOrNull(10_000) { app.core.status.first { it == CoreConnection.Status.Connected } }
				withTimeoutOrNull(20_000) { runCatching { app.repo.call(pc, "downloads", action, obj("key" to key)) } }
			} finally {
				pending.finish()
			}
		}
	}

	companion object {
		const val PAUSE = "pause"
		const val CANCEL = "cancel"
		const val OPEN = "open"
		const val REVEAL = "reveal"
		const val TO_PHONE = "to-phone"
	}
}

/** Every 15 minutes: the widgets' data, and the watcher when a PC downloads. */
class CheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	override suspend fun doWork(): Result {
		val app = applicationContext as App
		app.core.connect()
		withTimeoutOrNull(10_000) { app.core.status.first { it == CoreConnection.Status.Connected || it == CoreConnection.Status.Missing } }
		withTimeoutOrNull(6_000) { app.core.pcs.first { list -> list.any { it.linked } } }
		val pc = app.repo.pc() ?: return Result.success()
		if (pc.linked) {
			withTimeoutOrNull(12_000) { app.core.topic(pc.id, "shelves").first { it != null } }?.let(app.repo::takeShelves)
			val downloads = withTimeoutOrNull(12_000) { app.core.topic(pc.id, "downloads").first { it != null } }?.let(Downloads::of)
			app.repo.widgetDownloads(downloads)
			if (downloads?.running?.isNotEmpty() == true) Watcher.start(app)
			withTimeoutOrNull(12_000) { app.core.topic(pc.id, "pcs").first { it != null } }?.let { app.repo.takePcs(pc.id, it) }
		}
		app.widgets()
		return Result.success()
	}
}
