package dev.pshell.skin.notify

import dev.pshell.lib.ui.tr
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.pshell.skin.App
import dev.pshell.skin.MainActivity
import dev.pshell.skin.R
import dev.pshell.skin.data.Slot
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.launch

/**
 * Inexact alarms (10 min window) for the morning and evening routine, the
 * shower question and each own reminder; the notifications are answered in
 * place (Done / Not all / Skip, Yes / No, Done / In 1 h / Tomorrow).
 */
object Alarms {
	private const val CH_ROUTINE = "routine"
	private const val CH_REMIND = "reminders"
	const val ID_AM = 10
	const val ID_PM = 11
	const val ID_SHOWER = 12

	fun remId(id: String) = 1000 + (id.hashCode() and 0xFFFF)

	private fun channels(context: Context): NotificationManager? {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return null
		manager.createNotificationChannel(NotificationChannel(CH_ROUTINE, tr("Routine"), NotificationManager.IMPORTANCE_DEFAULT))
		manager.createNotificationChannel(NotificationChannel(CH_REMIND, tr("Reminders"), NotificationManager.IMPORTANCE_DEFAULT))
		return manager
	}

	private fun alarm(context: Context, code: Int, extras: Intent.() -> Unit): PendingIntent =
		PendingIntent.getBroadcast(context, code, Intent(context, Alarm::class.java).apply(extras), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

	private fun act(context: Context, code: Int, what: String, extras: Intent.() -> Unit = {}): PendingIntent =
		PendingIntent.getBroadcast(context, code, Intent(context, Act::class.java).putExtra("act", what).apply(extras), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

	fun open(context: Context, code: Int, target: String): PendingIntent = PendingIntent.getActivity(
		context, code, Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
		PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
	)

	private fun at(date: LocalDate, time: String): Long? {
		val t = runCatching { LocalTime.parse(time) }.getOrNull() ?: return null
		return ZonedDateTime.of(date, t, ZoneId.systemDefault()).toInstant().toEpochMilli()
	}

	private fun nextDaily(time: String): Long? {
		val today = LocalDate.now()
		val first = at(today, time) ?: return null
		return if (first > System.currentTimeMillis()) first else at(today.plusDays(1), time)
	}

	fun schedule(context: Context) {
		val app = context.applicationContext as App
		val repo = app.repo
		val alarms = context.getSystemService(AlarmManager::class.java) ?: return
		val s = repo.settings.value
		val window = 10 * 60_000L
		for ((code, slot) in listOf(ID_AM to Slot.Am, ID_PM to Slot.Pm)) {
			val pending = alarm(context, code) { putExtra("kind", "slot"); putExtra("slot", slot.key) }
			alarms.cancel(pending)
			if (s.remind) nextDaily(s.time(slot))?.let { alarms.setWindow(AlarmManager.RTC_WAKEUP, it, window, pending) }
		}
		val shower = alarm(context, ID_SHOWER) { putExtra("kind", "shower") }
		alarms.cancel(shower)
		if (s.askShower) nextDaily(s.time(Slot.Sh))?.let { alarms.setWindow(AlarmManager.RTC_WAKEUP, it, window, shower) }
		// own reminders: the next time each is due; the codes of the ones gone are cancelled too
		val known = repo.prefs.getStringSet("alarm-ids", emptySet()).orEmpty()
		val now = repo.reminders.value
		for (id in known - now.map { it.id }.toSet()) alarms.cancel(alarm(context, remId(id)) { putExtra("kind", "rem"); putExtra("id", id) })
		for (r in now) {
			val pending = alarm(context, remId(r.id)) { putExtra("kind", "rem"); putExtra("id", r.id) }
			alarms.cancel(pending)
			val time = at(r.date, r.time) ?: continue
			if (time > System.currentTimeMillis()) alarms.setWindow(AlarmManager.RTC_WAKEUP, time, 5 * 60_000L, pending)
		}
		repo.prefs.edit().putStringSet("alarm-ids", now.map { it.id }.toSet()).apply()
	}

	fun cancel(context: Context, id: Int) {
		context.getSystemService(NotificationManager::class.java)?.cancel(id)
	}

	fun fire(context: Context, intent: Intent) {
		val app = context.applicationContext as App
		val repo = app.repo
		val manager = channels(context) ?: return
		val today = repo.today()
		fun base(channel: String) = Notification.Builder(context, channel).setSmallIcon(R.drawable.ic_notification).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PUBLIC)
		when (intent.getStringExtra("kind")) {
			"slot" -> {
				val slot = Slot.of(intent.getStringExtra("slot").orEmpty()) ?: return
				val state = repo.slot(slot)
				if (state.total == 0 || state.full) return
				val id = if (slot == Slot.Am) ID_AM else ID_PM
				val names = state.ids.filter { state.marks[it] == null }.mapNotNull { repo.products.value[it]?.name }
				val n = base(CH_ROUTINE).setContentTitle(tr("%s routine", slot.label)).setContentText(names.joinToString(" · "))
					.setStyle(Notification.BigTextStyle().bigText(names.joinToString(" · ")))
					.setContentIntent(open(context, id, "today"))
					.addAction(Notification.Action.Builder(null, tr("Done"), act(context, id * 10 + 1, "done") { putExtra("slot", slot.key); putExtra("nid", id) }).build())
					.addAction(Notification.Action.Builder(null, tr("Not all"), open(context, id * 10 + 2, "notall:${slot.key}")).build())
					.addAction(Notification.Action.Builder(null, tr("Skip"), act(context, id * 10 + 3, "skip") { putExtra("slot", slot.key); putExtra("nid", id) }).build())
					.build()
				runCatching { manager.notify(id, n) }
			}
			"shower" -> {
				val log = repo.day(today)
				if (log.shower) return
				val plan = repo.showerPlan()
				if (plan != null && today !in plan.days) return
				val before = repo.routine.value[Slot.Sh].filter { today.dayOfWeek.value - 1 in it.days }.mapNotNull { repo.products.value[it.p]?.name }
				val n = base(CH_ROUTINE).setContentTitle(if (plan != null) tr("Shower day today") else tr("Shower today?"))
					.apply { if (before.isNotEmpty()) setContentText(before.joinToString(" · ")) }
					.setContentIntent(open(context, ID_SHOWER, "today"))
					.addAction(Notification.Action.Builder(null, tr("Yes"), act(context, ID_SHOWER * 10 + 1, "shyes") { putExtra("nid", ID_SHOWER) }).build())
					.addAction(Notification.Action.Builder(null, tr("No"), act(context, ID_SHOWER * 10 + 2, "shno") { putExtra("nid", ID_SHOWER) }).build())
					.build()
				runCatching { manager.notify(ID_SHOWER, n) }
			}
			"rem" -> {
				val rid = intent.getStringExtra("id") ?: return
				val r = repo.reminders.value.firstOrNull { it.id == rid } ?: return
				if (r.date.isAfter(today)) return
				val id = remId(rid)
				val n = base(CH_REMIND).setContentTitle(r.name).setContentText(r.time)
					.setContentIntent(open(context, id, "today"))
					.addAction(Notification.Action.Builder(null, tr("Done"), act(context, id * 4 + 1, "rdone") { putExtra("id", rid); putExtra("nid", id) }).build())
					.addAction(Notification.Action.Builder(null, tr("In 1 h"), act(context, id * 4 + 2, "rhour") { putExtra("id", rid); putExtra("nid", id) }).build())
					.addAction(Notification.Action.Builder(null, tr("Tomorrow"), act(context, id * 4 + 3, "rtmr") { putExtra("id", rid); putExtra("nid", id) }).build())
					.build()
				runCatching { manager.notify(id, n) }
			}
		}
	}

	fun answer(context: Context, intent: Intent) {
		val repo = (context.applicationContext as App).repo
		val today = repo.today()
		cancel(context, intent.getIntExtra("nid", 0))
		val slot = Slot.of(intent.getStringExtra("slot").orEmpty())
		when (intent.getStringExtra("act")) {
			"done" -> slot?.let { repo.markAll(it, "d") }
			"skip" -> slot?.let { repo.markAll(it, "s") }
			"shyes" -> repo.setShower(true)
			"shno" -> repo.setShower(false)
			"rdone" -> intent.getStringExtra("id")?.let(repo::reminderDone)
			"rhour" -> intent.getStringExtra("id")?.let { id ->
				repo.reminders.value.firstOrNull { it.id == id }?.let { r ->
					val t = java.time.LocalDateTime.now().plusHours(1)
					repo.saveReminder(r.copy(date = t.toLocalDate(), time = "%02d:%02d".format(t.hour, t.minute)))
				}
			}
			"rtmr" -> intent.getStringExtra("id")?.let { id -> repo.reminders.value.firstOrNull { it.id == id }?.let { repo.saveReminder(it.copy(date = today.plusDays(1))) } }
		}
	}
}

class Alarm : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		Alarms.fire(context, intent)
		Alarms.schedule(context)
	}
}

/** a notification's button */
class Act : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		val pending = goAsync()
		Alarms.answer(context, intent)
		val app = context.applicationContext as App
		app.scope.launch {
			runCatching { app.repo.records.flush() }
			pending.finish()
		}
	}
}

/** After a restart or an update the alarms are gone: set again. */
class Boot : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) = Alarms.schedule(context)
}
