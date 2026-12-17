package dev.pshell.core.phone

import dev.pshell.lib.ui.tr
import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Base64
import dev.pshell.core.App
import dev.pshell.lib.core.str
import dev.pshell.lib.link.LinkError
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

/**
 * The phone's notifications for the PCs (`phone.notifications`): each one
 * with its text, its app's icon and its actions. A click, a reply or a
 * dismissal on the PC comes back here and is carried out on the real
 * notification. Needs the notification access (Settings › Notifications ›
 * Device & app notifications); quiet while the old app is installed ([Legacy]).
 */
class PhoneNotificationListener : NotificationListenerService() {
	private val app get() = application as App
	private val icons = HashMap<String, String>()
	// key → what was last sent for it, so that a re-post with the same text
	// counts as an update (no toast) and a new message in the same chat does not
	private val sent = HashMap<String, String>()
	// the same for counting what each app sent (PhoneSettings.apps), linked or not
	private val seen = HashMap<String, String>()
	private val labels = HashMap<String, String>()
	private var watcher: Job? = null

	override fun onListenerConnected() {
		instance = this
		// after every (re)connection the PC learns what is there, quietly; so does
		// every PC once the old app is gone
		watcher = app.links.scope.launch {
			launch { Legacy.installed.filter { !it }.collect { resend() } }
			// switched off: what was sent goes away from the PCs; on again: what is there now
			launch { PhoneSettings.notifications.flow.drop(1).collect { on -> if (on) resend() else withdraw { true } } }
			app.links.connects.collect { resend() }
		}
	}

	override fun onListenerDisconnected() {
		watcher?.cancel()
		if (instance === this) instance = null
	}

	override fun onNotificationPosted(sbn: StatusBarNotification) = send(sbn, quiet = false)

	override fun onNotificationRemoved(sbn: StatusBarNotification) {
		synchronized(this) { seen.remove(sbn.key) }
		if (sent.remove(sbn.key) != null && !Legacy.active) app.links.emit("phone.notifications", "removed", json("key" to sbn.key), PLUGIN)
	}

	/** Everything that is there, quietly: for a PC that (re)connected or whose shell started again. */
	fun resend() {
		runCatching { activeNotifications }.getOrNull()?.forEach { send(it, quiet = true) }
	}

	private fun wanted(sbn: StatusBarNotification): Boolean {
		val notification = sbn.notification
		if (sbn.packageName == packageName || sbn.packageName == Legacy.PACKAGE) return false
		if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
		if (notification.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE) != 0) return false
		if (notification.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return false
		if (notification.category == Notification.CATEGORY_CALL) return false
		return true
	}

	/** Takes back from the PCs what was sent of the apps [which] names (muted now, or all when switched off). */
	@Synchronized
	fun withdraw(which: (String) -> Boolean) {
		val gone = sent.keys.filter { which(packageOf(it)) }
		gone.forEach { sent.remove(it) }
		if (!Legacy.active) gone.forEach { app.links.emit("phone.notifications", "removed", json("key" to it), PLUGIN) }
	}

	@Synchronized
	private fun send(sbn: StatusBarNotification, quiet: Boolean) {
		if (!wanted(sbn)) return
		val extras = sbn.notification.extras
		val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
		val text = (messages(extras) ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
		if (title.isEmpty() && text.isEmpty()) return
		val signature = "$title\u0000$text"
		if (!quiet && seen[sbn.key] != signature) PhoneSettings.saw(sbn.packageName, label(sbn.packageName))
		seen[sbn.key] = signature
		if (Legacy.active || !PhoneSettings.notifications.value || sbn.packageName in PhoneSettings.muted.value) return
		if (app.links.views.value.values.none { it.linked }) return
		val ranking = Ranking().also { currentRanking.getRanking(sbn.key, it) }
		val update = quiet || sent[sbn.key] == signature
		sent[sbn.key] = signature
		val actions = sbn.notification.actions.orEmpty().mapIndexed { index, action ->
			json("id" to index.toString(), "label" to action.title?.toString().orEmpty(), "reply" to !action.remoteInputs.isNullOrEmpty())
		}
		app.links.emit("phone.notifications", "posted", json(
			"key" to sbn.key,
			"package" to sbn.packageName,
			"app" to label(sbn.packageName),
			"title" to title,
			"text" to text,
			"icon" to icon(sbn.packageName),
			"actions" to actions,
			"canOpen" to (sbn.notification.contentIntent != null),
			"silent" to (ranking.importance < android.app.NotificationManager.IMPORTANCE_DEFAULT),
			"update" to update,
			"time" to sbn.postTime,
		), PLUGIN)
	}

	/** The newest line of a conversation, with who said it. */
	private fun messages(extras: Bundle): CharSequence? {
		@Suppress("DEPRECATION")
		val last = extras.getParcelableArray(Notification.EXTRA_MESSAGES)?.lastOrNull() as? Bundle ?: return null
		val text = last.getCharSequence("text") ?: return null
		val sender = last.getCharSequence("sender")
		return if (sender.isNullOrEmpty() || extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION).not()) text else "$sender: $text"
	}

	private fun label(name: String): String = labels.getOrPut(name) {
		runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(name, 0)).toString() }.getOrDefault(name)
	}

	/** The app's icon as a small PNG in a data: URL, which the shell's views can show as they are. */
	private fun icon(name: String): String = icons.getOrPut(name) {
		runCatching {
			val drawable = packageManager.getApplicationIcon(name)
			val bitmap = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
			drawable.setBounds(0, 0, 72, 72)
			drawable.draw(Canvas(bitmap))
			val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
			"data:image/png;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
		}.getOrDefault("")
	}

	private fun find(key: String): StatusBarNotification = runCatching { activeNotifications }.getOrNull()?.firstOrNull { it.key == key } ?: throw LinkError("gone", tr("That notification is gone"))

	fun act(key: String, index: Int, text: String?) {
		val action = find(key).notification.actions?.getOrNull(index) ?: throw LinkError("gone", tr("That action is gone"))
		val inputs = action.remoteInputs
		if (text != null && !inputs.isNullOrEmpty()) {
			val intent = Intent()
			RemoteInput.addResultsToIntent(inputs, intent, Bundle().apply { inputs.forEach { putCharSequence(it.resultKey, text) } })
			action.actionIntent.send(this, 0, intent)
		} else {
			action.actionIntent.send()
		}
	}

	companion object {
		const val PLUGIN = "phone-notifications"
		@Volatile var instance: PhoneNotificationListener? = null

		/** The package in a notification key ("0|<package>|<id>|<tag>|<uid>"). */
		fun packageOf(key: String): String = key.split('|').getOrNull(1).orEmpty()

		/** Whether netcore may read notifications. */
		fun allowed(context: android.content.Context): Boolean =
			android.provider.Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
				.split(':').any { android.content.ComponentName.unflattenFromString(it)?.packageName == context.packageName }

		fun install(app: App) {
			fun listener() = instance ?: throw LinkError("no-access", tr("netcore may not read notifications"))
			Phone.serve(app, "phone.notifications", "act") { _, args ->
				listener().act(args["key"].str, args["action"].str.toIntOrNull() ?: -1, null)
				json()
			}
			Phone.serve(app, "phone.notifications", "reply") { _, args ->
				listener().act(args["key"].str, args["action"].str.toIntOrNull() ?: -1, args["text"].str)
				json()
			}
			Phone.serve(app, "phone.notifications", "dismiss") { _, args ->
				listener().cancelNotification(args["key"].str)
				json()
			}
			Phone.serve(app, "phone.notifications", "sync") { _, _ ->
				listener().resend()
				json()
			}
		}
	}
}
