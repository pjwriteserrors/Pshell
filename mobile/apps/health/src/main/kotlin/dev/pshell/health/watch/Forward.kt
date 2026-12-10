package dev.pshell.health.watch

import android.app.Notification
import android.app.NotificationManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.pshell.health.App
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.long
import dev.pshell.lib.core.str
import dev.pshell.zepp.Away
import dev.pshell.zepp.Forwarded
import dev.pshell.zepp.Presence
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Notifications to the watch while the user is at neither the phone nor a PC
 * (docs/health-app.md › Notifications): the phone's own from the listener,
 * the PCs' as they mirror them to the phone (topic `notifications`, sent only
 * while nobody sits at that PC). One path for each: the PC's amazfit plugin
 * phone`), and the copies of PC notifications the base app (or the old app)
 * shows on the phone are left out here.
 */
object Forward {
	private lateinit var app: App
	val forwarded = Forwarded()

	/** the phone: in use (screen on and unlocked) and since when */
	val phone = MutableStateFlow(Away.Phone(inUse = true, since = System.currentTimeMillis()))

	/** each linked PC: away or not (its notifications topic, its lock) */
	val pcs = MutableStateFlow<Map<String, Away.Pc>>(emptyMap())
	private val presence = Presence()

	/** what each watch id stands for: phone key, or pc id + notification id */
	private val pcIds = HashMap<String, Pair<String, Long>>()

	fun install(app: App) {
		this.app = app
	}

	private val owner: Boolean get() = Link.zepp != null

	fun phoneUse(inUse: Boolean) {
		if (phone.value.inUse == inUse) return
		phone.value = Away.Phone(inUse, System.currentTimeMillis())
	}

	// ── the phone's own ──────────────────────────────────────────────────────
	/** The rules the PC link used too, plus the importance: silent ones stay on the phone. */
	fun wanted(sbn: StatusBarNotification, ranking: NotificationListenerService.Ranking?): Boolean {
		val n = sbn.notification
		if (sbn.packageName == app.packageName) return false
		// the base app's copies of PC notifications: those come straight from the PC here
		if (Away.pcCopy(sbn.packageName, sbn.tag)) return false
		if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
		if (n.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE) != 0) return false
		if (n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return false
		if (n.category == Notification.CATEGORY_CALL) return false
		if (ranking != null && ranking.importance in 0 until NotificationManager.IMPORTANCE_DEFAULT) return false
		return sbn.packageName !in app.prefs.mutedSet()
	}

	fun posted(sbn: StatusBarNotification, ranking: NotificationListenerService.Ranking?) {
		if (!wanted(sbn, ranking)) return
		val extras = sbn.notification.extras
		val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
		val text = (lastMessage(extras) ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
		if (title.isEmpty() && text.isEmpty()) return
		val label = runCatching { app.packageManager.getApplicationLabel(app.packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }.getOrDefault(sbn.packageName)
		app.prefs.saw(sbn.packageName, label)
		val z = Link.zepp ?: return
		if (!app.prefs.notifyPhone.value) return
		val now = System.currentTimeMillis()
		if (!Away.phoneNotification(owner, phone.value, pcs.value.values, now)) return
		val id = forwarded.post(sbn.key, label, title, text, now) ?: return
		val reply = sbn.notification.actions.orEmpty().any { !it.remoteInputs.isNullOrEmpty() }
		z.notify(id, title.ifEmpty { label }, text, sbn.packageName, label, reply, sms = sbn.notification.category == Notification.CATEGORY_MESSAGE && sbn.packageName.contains("messag"))
	}

	fun removed(sbn: StatusBarNotification) {
		forwarded.removed(sbn.key)?.let { Link.zepp?.unnotify(it) }
	}

	private fun lastMessage(extras: android.os.Bundle): CharSequence? {
		val last = extras.getParcelableArray(Notification.EXTRA_MESSAGES)?.lastOrNull() as? android.os.Bundle ?: return null
		val text = last.getCharSequence("text") ?: return null
		val sender = last.getCharSequence("sender")
		return if (sender.isNullOrEmpty() || !extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)) text else "$sender: $text"
	}

	// ── the PCs' ─────────────────────────────────────────────────────────────
	/** The PC's session lock, as the base app knows it. */
	@Synchronized
	fun pcLocked(pc: String, locked: Boolean?) {
		presence.locked(pc, locked)
		pcs.value = presence.pcs()
	}

	/** What the PC's notifications topic says: its user away (locked, or idle) or not. */
	@Synchronized
	fun pcSaid(pc: String, away: Boolean) {
		presence.said(pc, away)
		pcs.value = presence.pcs()
	}

	@Synchronized
	fun pcGone(pc: String) {
		presence.gone(pc)
		pcs.value = presence.pcs()
	}

	fun pcPosted(pc: String, data: JsonElement?) {
		val z = Link.zepp ?: return
		if (!app.prefs.notifyPc.value) return
		val now = System.currentTimeMillis()
		if (!Away.pcNotification(owner, phone.value, pcs.value[pc], now)) return
		val number = data["id"].long
		val appName = data["app"].str.ifEmpty { "PC" }
		val key = "pc:$pc:$number"
		val id = forwarded.post(key, appName, data["title"].str, data["body"].str, now) ?: return
		pcIds[key] = pc to number
		z.notify(id, data["title"].str.ifEmpty { appName }, data["body"].str, "dev.pshell.pc", appName, data["reply"].bool)
	}

	fun pcClosed(pc: String, data: JsonElement?) {
		val key = "pc:$pc:${data["id"].long}"
		pcIds.remove(key)
		forwarded.removed(key)?.let { Link.zepp?.unnotify(it) }
	}

	// ── from the watch ───────────────────────────────────────────────────────
	fun dismissedOnWatch(id: Int) {
		val key = forwarded.dismissed(id) ?: return
		val pc = pcIds.remove(key)
		if (pc != null) app.scope.launch { runCatching { app.core.call(pc.first, "notifications", "dismiss", JsonObject(mapOf("id" to JsonPrimitive(pc.second)))) } }
		else runCatching { Listener.instance?.cancelNotification(key) }
	}

	fun replyFromWatch(id: Int, text: String) {
		val key = forwarded.keyOf(id) ?: return
		val pc = pcIds[key]
		if (pc != null) app.scope.launch { runCatching { app.core.call(pc.first, "notifications", "reply", JsonObject(mapOf("id" to JsonPrimitive(pc.second), "text" to JsonPrimitive(text)))) } }
		else runCatching { Listener.instance?.reply(key, text) }
	}
}
