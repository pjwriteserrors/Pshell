package dev.pshell.core.phone

import dev.pshell.lib.ui.tr
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dev.pshell.core.App
import dev.pshell.core.MainActivity
import dev.pshell.core.link.PcLink
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.str
import dev.pshell.lib.link.AlarmPush
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Notifications of the PCs (their `notifications` events), shown here with
 * their buttons and their reply field; what is pressed or typed goes back to
 * the PC that sent it and acts on its notification.
 */
object PcNotifications {
	const val TAG = "pc"

	/** PC id → the place it took on the phone, to take it away when the PC closes it */
	private val places = ConcurrentHashMap<Int, Int>()

	fun watch(app: App, scope: CoroutineScope) {
		val manager = app.getSystemService(NotificationManager::class.java)
		scope.launch {
			app.links.events.collect { (link, event) ->
				if (event.topic != "notifications" || Legacy.active) return@collect
				when (event.name) {
					// a task manager alarm comes to the System app as its own (EventsToApps)
					"posted" -> if (event.data["alarm"].str.isEmpty() || !EventsToApps.installed(app, AlarmPush.PACKAGE)) launch { post(app, manager, link, event.data) }
					"closed" -> places.remove(event.data["id"].long.toInt())?.let { manager.cancel(TAG, it) }
				}
			}
		}
	}

	/** A picture the PC offers (`/blob/…`), small enough for a notification. */
	suspend fun image(link: PcLink, path: String): Bitmap? {
		if (!path.startsWith("/blob/")) return null
		return runCatching {
			val bytes = ByteArrayOutputStream()
			link.blob(path, bytes)
			BitmapFactory.decodeByteArray(bytes.toByteArray(), 0, bytes.size())
		}.getOrNull()
	}

	private suspend fun post(app: App, manager: NotificationManager, link: PcLink, data: JsonElement?) {
		val id = data["id"].long.toInt()
		// One place per program and title: a notification that is updated, or
		// sent again, replaces its predecessor instead of piling up below it.
		val place = "${data["app"].str}|${data["title"].str}".hashCode()
		places[id] = place
		val picture = image(link, data["image"].str)
		fun Intent.fill() {
			putExtra("id", id)
			putExtra("place", place)
			putExtra("pc", link.id)
		}
		val builder = Channels.builder(app, Channels.PC)
			.setContentTitle(data["title"].str)
			.setContentText(data["body"].str)
			.setSubText(data["app"].str)
			.setStyle(Notification.BigTextStyle().bigText(data["body"].str))
			.setLargeIcon(picture)
			.setAutoCancel(true)
			.setGroup("pc")
			.setContentIntent(PendingIntent.getActivity(app, 0, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
			.setDeleteIntent(Channels.action(app, Actions.PC_DISMISS, place * 16) { fill() })
		if (data["critical"].bool) builder.setCategory(Notification.CATEGORY_ALARM)
		data["actions"].list.take(3).forEachIndexed { index, action ->
			builder.addAction(Notification.Action.Builder(null, action["label"].str, Channels.action(app, Actions.PC_ACT, place * 16 + 1 + index) {
				fill()
				putExtra("action", action["id"].str)
			}).build())
		}
		if (data["reply"].bool) {
			val label = data["placeholder"].str.ifEmpty { tr("Reply") }
			builder.addAction(
				Notification.Action.Builder(null, label, Channels.action(app, Actions.PC_REPLY, place * 16 + 8) { fill() })
					.addRemoteInput(RemoteInput.Builder("text").setLabel(label).build())
					.build(),
			)
		}
		manager.notify(TAG, place, builder.build())
		// several of them fold into one line in the shade
		manager.notify(TAG, 0, Channels.builder(app, Channels.PC).setContentTitle("PC").setGroup("pc").setGroupSummary(true).setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN).setAutoCancel(true).build())
	}
}
