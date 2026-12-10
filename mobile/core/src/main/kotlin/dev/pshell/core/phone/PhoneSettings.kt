package dev.pshell.core.phone

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import dev.pshell.lib.core.get
import dev.pshell.lib.core.long
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonObject

/**
 * What this phone does with the PCs (Devices › this phone): each setting a
 * flow the phone's side of the link follows. The muted apps are the one list
 * the PCs and the Health app's watch share (phone.apps, ICore `muted`).
 */
object PhoneSettings {
	private lateinit var prefs: SharedPreferences

	class Flag internal constructor(private val key: String, default: Boolean) {
		private val state = MutableStateFlow(prefs.getBoolean(key, default))
		val flow: StateFlow<Boolean> = state
		var value: Boolean
			get() = state.value
			set(on) {
				state.value = on
				prefs.edit().putBoolean(key, on).apply()
			}
	}

	class Number internal constructor(private val key: String, default: Int) {
		private val state = MutableStateFlow(prefs.getInt(key, default))
		val flow: StateFlow<Int> = state
		var value: Int
			get() = state.value
			set(next) {
				state.value = next
				prefs.edit().putInt(key, next).apply()
			}
	}

	class Text internal constructor(private val key: String, default: String) {
		private val state = MutableStateFlow(prefs.getString(key, default) ?: default)
		val flow: StateFlow<String> = state
		var value: String
			get() = state.value
			set(next) {
				state.value = next
				prefs.edit().putString(key, next).apply()
			}
	}

	/** the phone's notifications go to the PCs */
	lateinit var notifications: Flag
		private set
	/** what is copied on a PC lands in the phone's clipboard */
	lateinit var clipboardToPhone: Flag
		private set
	/** the PC's player as a media session here */
	lateinit var mediaControls: Flag
		private set
	/** percent per press of a volume key */
	lateinit var volumeStep: Number
		private set
	/** a PC's link opens at once (needs "display over other apps" in the background) */
	lateinit var openLinks: Flag
		private set
	/** the app YouTube links open in; "" lets Android ask */
	lateinit var videoApp: Text
		private set

	/** apps whose notifications reach neither the PCs nor the watch */
	val muted = MutableStateFlow<Set<String>>(emptySet())

	/** apps that notified here: package → (label, count, last ms) */
	val apps = MutableStateFlow<Map<String, Seen>>(emptyMap())

	/** the PCs (device ids) that hold this phone's unlock key, as they said last */
	val unlockPcs = MutableStateFlow<Set<String>>(emptySet())

	data class Seen(val name: String, val count: Int, val last: Long)

	val steps = listOf(2, 5, 10)

	fun install(context: Context) {
		if (::prefs.isInitialized) return
		prefs = context.getSharedPreferences("phone-settings", Context.MODE_PRIVATE)
		notifications = Flag("notifications", true)
		clipboardToPhone = Flag("clipboardToPhone", true)
		mediaControls = Flag("mediaControls", true)
		volumeStep = Number("volumeStep", 5)
		openLinks = Flag("openLinks", true)
		videoApp = Text("videoApp", "")
		muted.value = prefs.getStringSet("muted", emptySet()).orEmpty().toSet()
		apps.value = decodeApps(prefs.getString("apps", null))
		unlockPcs.value = prefs.getStringSet("unlockPcs", emptySet()).orEmpty().toSet()
	}

	/** True when it changed. */
	@Synchronized
	fun setMuted(pkg: String, on: Boolean): Boolean {
		if (pkg.isEmpty() || (pkg in muted.value) == on) return false
		val next = if (on) muted.value + pkg else muted.value - pkg
		muted.value = next
		prefs.edit().putStringSet("muted", next).apply()
		return true
	}

	/** A PC's own list, from before the phone kept it: added to this one. */
	@Synchronized
	fun adoptMuted(packages: Collection<String>): Boolean {
		val next = muted.value + packages.filter { it.isNotEmpty() }
		if (next == muted.value) return false
		muted.value = next
		prefs.edit().putStringSet("muted", next).apply()
		return true
	}

	@Synchronized
	fun saw(pkg: String, name: String, now: Long = System.currentTimeMillis()) {
		apps.value = counted(apps.value, pkg, name, now)
		prefs.edit().putString("apps", encodeApps(apps.value)).apply()
	}

	@Synchronized
	fun setUnlock(pc: String, on: Boolean) {
		if ((pc in unlockPcs.value) == on) return
		val next = if (on) unlockPcs.value + pc else unlockPcs.value - pc
		unlockPcs.value = next
		prefs.edit().putStringSet("unlockPcs", next).apply()
	}

	// ── pure, for the tests ─────────────────────────────────────────────────
	/** One more notification of [pkg]; the list keeps the [limit] most recent apps. */
	fun counted(apps: Map<String, Seen>, pkg: String, name: String, now: Long, limit: Int = 200): Map<String, Seen> {
		val known = apps[pkg]
		val next = apps + (pkg to Seen(name.ifEmpty { known?.name ?: pkg }, (known?.count ?: 0) + 1, now))
		return if (next.size <= limit) next else next.entries.sortedByDescending { it.value.last }.take(limit).associate { it.key to it.value }
	}

	fun encodeApps(apps: Map<String, Seen>): String =
		JsonObject(apps.mapValues { (_, seen) -> json("name" to seen.name, "count" to seen.count, "last" to seen.last) }).toString()

	fun decodeApps(text: String?): Map<String, Seen> {
		val root = parseJson(text ?: return emptyMap()) as? JsonObject ?: return emptyMap()
		return root.mapValues { (key, item) -> Seen(item["name"].str.ifEmpty { key }, item["count"].long.toInt(), item["last"].long) }
	}
}
