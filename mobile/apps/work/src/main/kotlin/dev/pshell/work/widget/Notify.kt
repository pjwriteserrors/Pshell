package dev.pshell.work.widget

import dev.pshell.lib.ui.tr
import dev.pshell.work.data.TodoText

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.pshell.lib.link.AgentPush
import dev.pshell.lib.link.CoreConnection
import dev.pshell.work.App
import dev.pshell.work.Links
import dev.pshell.work.MainActivity
import dev.pshell.work.R
import dev.pshell.work.data.Agent
import dev.pshell.work.data.Pushed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * An agent waiting for an answer on a PC: a notification with its question,
 * a reply typed right there (RemoteInput) and Yes / No, all typed into its
 * terminal by the shell (topic `agents`, action `reply`). Pushed by the PC
 * through the base app ([AgentReceiver]); the 15-minute check stays behind
 * it for a link that was down. The end of a focus
 * session: the phone's quiet goes off and the break is due.
 */
object Notify {
	const val AGENTS = "agents"
	const val FOCUS = "focus"
	const val KEY_REPLY = "reply"

	fun channels(context: Context) {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		manager.createNotificationChannel(NotificationChannel(AGENTS, tr("Waiting agents"), NotificationManager.IMPORTANCE_HIGH))
		manager.createNotificationChannel(NotificationChannel(FOCUS, tr("Focus"), NotificationManager.IMPORTANCE_DEFAULT))
	}

	private fun allowed(context: Context) = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

	fun id(agent: Agent) = "${agent.pc}|${agent.window}".hashCode()

	/** [post] false: the waiting ones were seen in the app, only those coming later are told */
	@Synchronized
	fun agents(context: Context, list: List<Agent>, post: Boolean = true) {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		val prefs = context.getSharedPreferences("work-notify", Context.MODE_PRIVATE)
		val told = prefs.getStringSet("told", emptySet()).orEmpty().toMutableSet()
		val waiting = list.filter { it.state == "waiting" }
		// answered or gone: its notification goes
		for (key in told.toList()) if (waiting.none { told(it) == key }) {
			manager.cancel(key.substringBeforeLast('|').hashCode())
			told -= key
		}
		if (!allowed(context)) return prefs.edit().putStringSet("told", told).apply()
		for (agent in waiting) {
			val key = told(agent)
			if (key in told) continue
			told += key
			if (post) manager.notify(id(agent), build(context, agent))
		}
		prefs.edit().putStringSet("told", told).apply()
	}

	private fun told(agent: Agent) = "${agent.pc}|${agent.window}|${agent.waitingSince}"

	/** Pushed by the PC (it started waiting, or asks something new): shown now, in place of what its window showed. */
	@Synchronized
	fun pushed(context: Context, agent: Agent) {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		val prefs = context.getSharedPreferences("work-notify", Context.MODE_PRIVATE)
		val window = "${agent.pc}|${agent.window}|"
		val told = prefs.getStringSet("told", emptySet()).orEmpty().filterNot { it.startsWith(window) }.toMutableSet()
		told += told(agent)
		prefs.edit().putStringSet("told", told).apply()
		if (allowed(context)) manager.notify(id(agent), build(context, agent))
	}

	/** Pushed by the PC: [window] no longer waits, its notification goes. */
	@Synchronized
	fun resolved(context: Context, pc: String, window: Int) {
		context.getSystemService(NotificationManager::class.java)?.cancel("$pc|$window".hashCode())
		val prefs = context.getSharedPreferences("work-notify", Context.MODE_PRIVATE)
		val told = prefs.getStringSet("told", emptySet()).orEmpty().filterNot { it.startsWith("$pc|$window|") }.toSet()
		prefs.edit().putStringSet("told", told).apply()
	}

	private fun build(context: Context, agent: Agent): Notification {
		val open = Links.agents(context) ?: Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
			.putExtra(MainActivity.EXTRA_TAB, "track")
		fun answer(text: String?, code: Int): PendingIntent {
			val intent = Intent(context, ReplyReceiver::class.java).putExtra("pc", agent.pc).putExtra("window", agent.window)
				.putExtra("topic", agent.topic).putExtra("host", agent.pcName).putExtra("agent", agent.agent)
			if (text != null) intent.putExtra("text", text)
			return PendingIntent.getBroadcast(context, id(agent) * 4 + code, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
		}
		val input = RemoteInput.Builder(KEY_REPLY).setLabel(tr("Reply")).build()
		val reply = Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_notification), tr("Reply"), answer(null, 0))
			.addRemoteInput(input).setAllowGeneratedReplies(false).build()
		return Notification.Builder(context, AGENTS)
			.setSmallIcon(R.drawable.ic_notification)
			.setContentTitle("${agent.topic.ifEmpty { agent.agent }} · ${agent.pcName}")
			.setContentText(agent.question.ifEmpty { tr("Waiting for an answer") })
			.setStyle(Notification.BigTextStyle().bigText(agent.question.ifEmpty { tr("Waiting for an answer") }))
			.setContentIntent(PendingIntent.getActivity(context, id(agent), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
			.addAction(reply)
			.addAction(Notification.Action.Builder(null, tr("Yes"), answer("Yes", 1)).build())
			.addAction(Notification.Action.Builder(null, tr("No"), answer("No", 2)).build())
			.setAutoCancel(true)
			.setOnlyAlertOnce(true)
			.build()
	}

	// ── focus ──────────────────────────────────────────────────────────────
	fun focusEnd(context: Context, until: Long?) {
		val alarms = context.getSystemService(AlarmManager::class.java) ?: return
		val intent = PendingIntent.getBroadcast(context, 7, Intent(context, FocusReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
		if (until == null) alarms.cancel(intent) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, until, intent)
	}

	fun breakDue(context: Context, minutes: Int) {
		if (!allowed(context)) return
		val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
		context.getSystemService(NotificationManager::class.java)?.notify(
			FOCUS_ID,
			Notification.Builder(context, FOCUS).setSmallIcon(R.drawable.ic_notification).setContentTitle(tr("Focus done")).setContentText(tr("Break · %d min", minutes))
				.setTimeoutAfter(minutes * 60_000L).setAutoCancel(true)
				.setContentIntent(PendingIntent.getActivity(context, FOCUS_ID, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build(),
		)
	}

	private const val FOCUS_ID = 0x7f0c05
}

/** A reply from the notification: typed into the agent's terminal on its PC. */
class ReplyReceiver : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		val app = context.applicationContext as App
		val text = intent.getStringExtra("text") ?: RemoteInput.getResultsFromIntent(intent)?.getCharSequence(Notify.KEY_REPLY)?.toString() ?: return
		val agent = Agent(intent.getStringExtra("pc").orEmpty(), intent.getStringExtra("host").orEmpty(), intent.getIntExtra("window", 0),
			intent.getStringExtra("agent").orEmpty(), "waiting", intent.getStringExtra("topic").orEmpty(), "", 0, 0)
		val pending = goAsync()
		CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
			try {
				app.core.connect()
				withTimeoutOrNull(10_000) { app.core.status.first { it == CoreConnection.Status.Connected } }
				val ok = withTimeoutOrNull(25_000) { app.repo.reply(agent, text.trim()) } == true
				val manager = context.getSystemService(NotificationManager::class.java)
				if (ok) manager?.cancel(Notify.id(agent))
				else manager?.notify(Notify.id(agent), Notification.Builder(context, Notify.AGENTS).setSmallIcon(R.drawable.ic_notification)
					.setContentTitle(agent.topic.ifEmpty { agent.agent }).setContentText(tr("Not sent: the PC is not reachable")).setAutoCancel(true).build())
			} finally {
				pending.finish()
			}
		}
	}
}

/**
 * An agent of a PC that starts or stops waiting, from the base app the moment
 * the PC says so (lib/link AgentPush; only apps signed alike may send it).
 */
class AgentReceiver : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		if (intent.action != AgentPush.ACTION) return
		val app = context.applicationContext as App
		val pc = intent.getStringExtra(AgentPush.PC).orEmpty().ifEmpty { return }
		val data = intent.getStringExtra(AgentPush.DATA).orEmpty()
		when (intent.getStringExtra(AgentPush.EVENT)) {
			"waiting" -> {
				val agent = Pushed.waiting(pc, intent.getStringExtra(AgentPush.PC_NAME).orEmpty(), data) ?: return
				Notify.pushed(context, agent)
				app.repo.pushed(agent)
			}
			"resolved" -> {
				val window = Pushed.window(data) ?: return
				Notify.resolved(context, pc, window)
				app.repo.resolved(pc, window)
			}
		}
		Widgets.update(context)
	}
}

/** The focus session's end: the phone's quiet off, the break due. */
class FocusReceiver : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		val app = context.applicationContext as App
		app.repo.phoneQuiet(false)
		Notify.breakDue(context, app.repo.prefs.getInt("focus-break", 5))
		Widgets.update(context)
	}
}

/** The timer from a widget: stop, pause, resume without opening the app. */
class TimerReceiver : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		val app = context.applicationContext as App
		val pending = goAsync()
		CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
			try {
				app.core.connect()
				withTimeoutOrNull(5_000) { app.core.where.first { it.base != null } }
				when (intent.getStringExtra("do")) {
					"stop" -> app.repo.stop()
					"pause" -> app.repo.pause()
					"resume" -> app.repo.resume()
					"todo" -> {
						val key = intent.getStringExtra("key").orEmpty()
						val raw = intent.getStringExtra("raw").orEmpty()
						app.repo.editTodo { text ->
							val task = TodoText.board(text).tasks.firstOrNull { it.key == key && it.raw == raw } ?: return@editTodo text
							TodoText.toggled(text, task.line)
						}
					}
				}
				Widgets.update(context)
			} finally {
				pending.finish()
			}
		}
	}
}

/** Every 15 minutes: pcore's records, the PCs' agents and breaks, notifications and widgets. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	override suspend fun doWork(): Result {
		val app = applicationContext as App
		app.core.connect()
		withTimeoutOrNull(10_000) { app.core.status.first { it == CoreConnection.Status.Connected || it == CoreConnection.Status.Missing } }
		withTimeoutOrNull(40_000) { app.repo.refresh() }
		val linked = app.core.pcs.value.filter { it.linked || it.lastSeen > 0 }
		for (pc in linked) {
			withTimeoutOrNull(12_000) { app.core.topic(pc.id, "agents").first { it != null } }?.let { app.repo.takeAgents(pc.id, pc.name, it) }
		}
		linked.firstOrNull()?.let { pc -> withTimeoutOrNull(8_000) { app.core.topic(pc.id, "breaks").first { it != null } }?.let(app.repo::takeBreaks) }
		Notify.agents(app, app.repo.agents.value)
		Widgets.update(app)
		return Result.success()
	}
}
