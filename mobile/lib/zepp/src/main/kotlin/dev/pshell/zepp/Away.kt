package dev.pshell.zepp

/**
 * Which notifications go to the watch: only while the user is at neither the
 * phone nor a PC, and through one path only (docs/health-app.md › Notifications).
 * The phone owns the watch link; the PCs mirror theirs to the phone while
 * nobody sits at them (core/phone/NotificationsTopic.qml), the phone hands them
 * on. Pure, so the tests can run it.
 */
object Away {
	/** the phone counts as away this long after it was last used */
	const val PHONE_GRACE_MS = 30_000L

	/** A PC as the phone sees it: linked or not, and whether somebody sits at it. */
	data class Pc(val linked: Boolean, val away: Boolean)

	/** [inUse]: screen on and unlocked; [since]: when that last changed (ms). */
	data class Phone(val inUse: Boolean, val since: Long)

	fun phoneAway(phone: Phone, now: Long): Boolean = !phone.inUse && now - phone.since >= PHONE_GRACE_MS

	/** Nobody at any PC: each is either not linked or says it is away. */
	fun pcsAway(pcs: Collection<Pc>): Boolean = pcs.all { !it.linked || it.away }

	/** A notification of the phone itself. */
	fun phoneNotification(owner: Boolean, phone: Phone, pcs: Collection<Pc>, now: Long): Boolean =
		owner && phoneAway(phone, now) && pcsAway(pcs)

	/**
	 * A PC counts as away when its notifications topic says so (locked, or a
	 * minute without input) or its session is locked; each as last heard, so
	 * an unlock clears what the lock set.
	 */
	fun pcAway(said: Boolean?, locked: Boolean?): Boolean = said == true || locked == true

	/** The packages that show the PCs' notifications on the phone (tag "pc"): the base app, and the old app. */
	val PC_COPIES = setOf("dev.pshell.core", "dev.pshell.app")

	/**
	 * A PC's notification as the base app shows it on the phone: it reaches the
	 * watch straight from the PC (pcNotification), never a second time as one
	 * of the phone's.
	 */
	fun pcCopy(packageName: String, tag: String?): Boolean = tag == "pc" && packageName in PC_COPIES

	/** A PC's notification, mirrored to the phone: that PC already found its user away. */
	fun pcNotification(owner: Boolean, phone: Phone, from: Pc?, now: Long): Boolean =
		owner && phoneAway(phone, now) && (from == null || from.away || !from.linked)
}

/**
 * The linked PCs as the phone hears of them: what each one's notifications
 * topic says (away or not) and its session lock, kept apart so that either
 * one changing back counts. → [pcs] for [Away].
 */
class Presence {
	private val said = HashMap<String, Boolean?>()
	private val locked = HashMap<String, Boolean?>()

	/** The PC's session lock (null: not known). */
	fun locked(pc: String, value: Boolean?) {
		locked[pc] = value
		said.putIfAbsent(pc, null)
	}

	/** What the PC's notifications topic says about its user. */
	fun said(pc: String, away: Boolean?) {
		said[pc] = away
		locked.putIfAbsent(pc, null)
	}

	fun gone(pc: String) {
		said.remove(pc); locked.remove(pc)
	}

	fun pcs(): Map<String, Away.Pc> = said.keys.associateWith { Away.Pc(linked = true, away = Away.pcAway(said[it], locked[it])) }
}

/**
 * What is on the watch, by where it came from: each source key gets one watch
 * id; the same text again (an app that re-posts, the same message on two
 * paths within a minute) is not sent twice; a removal at the source clears
 * it on the watch, a dismissal on the watch finds its source.
 */
class Forwarded(private val window: Long = 60_000L) {
	private class Entry(val id: Int, val text: String)

	private val byKey = LinkedHashMap<String, Entry>()
	private val byId = HashMap<Int, String>()
	private val recent = LinkedHashMap<String, Long>()

	/** A watch id for a source key: phone keys low, PC keys with the top bit set. */
	fun idOf(key: String): Int = if (key.startsWith("pc:")) 0x40000000 or (key.hashCode() and 0x3FFFFFFF) else key.hashCode() and 0x3FFFFFFF

	/**
	 * Whether [key] with this content should go to the watch now; → its id, or
	 * null when it is there already or the same text came lately.
	 */
	fun post(key: String, app: String, title: String, body: String, now: Long): Int? {
		val text = "$app\u0000$title\u0000$body"
		recent.entries.removeIf { now - it.value > window }
		val old = byKey[key]
		if (old != null && old.text == text) return null
		if (old == null && recent.containsKey(text)) return null
		recent[text] = now
		val id = old?.id ?: idOf(key)
		byKey[key] = Entry(id, text)
		byId[id] = key
		while (byKey.size > 200) byKey.keys.first().let { first -> byKey.remove(first)?.let { byId.remove(it.id) } }
		return id
	}

	/** Gone at the source; → the id to clear on the watch. */
	fun removed(key: String): Int? {
		val entry = byKey.remove(key) ?: return null
		byId.remove(entry.id)
		return entry.id
	}

	/** Dismissed on the watch; → the source key to clear there. */
	fun dismissed(id: Int): String? {
		val key = byId.remove(id) ?: return null
		byKey.remove(key)
		return key
	}

	fun keyOf(id: Int): String? = byId[id]

	fun clear() {
		byKey.clear(); byId.clear(); recent.clear()
	}
}
