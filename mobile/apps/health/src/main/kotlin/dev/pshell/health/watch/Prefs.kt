package dev.pshell.health.watch

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The app's settings, each a flow the screens and the service follow. */
class Prefs(context: Context) {
	val raw: SharedPreferences = context.getSharedPreferences("health", Context.MODE_PRIVATE)

	inner class Flag(private val name: String, default: Boolean) {
		private val state = MutableStateFlow(raw.getBoolean(name, default))
		val flow: StateFlow<Boolean> = state
		var value: Boolean
			get() = state.value
			set(on) {
				state.value = on
				raw.edit().putBoolean(name, on).apply()
			}
	}

	inner class Text(private val name: String, default: String) {
		private val state = MutableStateFlow(raw.getString(name, default) ?: default)
		val flow: StateFlow<String> = state
		var value: String
			get() = state.value
			set(text) {
				state.value = text
				raw.edit().putString(name, text).apply()
			}
	}

	/** the watch: its Bluetooth address and the Zepp OS auth key (32 hex digits) */
	val address = Text("address", "")
	val key = Text("key", "")
	/** the app keeps the watch connected in the background (its service) */
	val keep = Flag("keep", false)
	val fetch = Flag("fetch", true)
	val notifyPhone = Flag("notifyPhone", true)
	val notifyPc = Flag("notifyPc", true)
	val calls = Flag("calls", true)
	val music = Flag("music", true)
	val weather = Flag("weather", true)
	val find = Flag("find", true)
	/**
	 * apps whose notifications stay off the watch, one package a line: the
	 * base app's list (netcore Devices › this phone › Muted apps, the PCs'
	 * too) as it was last heard, so it holds while netcore is not bound
	 */
	val muted = Text("muted", "")
	/** this app's own list from before went into the base app's */
	val mutedMoved = Flag("mutedMoved", false)
	/** apps seen lately, for the list to mute them: package → label, one "pkg\tlabel" a line */
	val seen = Text("seen", "")
	/** names given to the watch's hidden settings, JSON {"gg/cc": name} */
	val names = Text("names", "{}")
	/** the water goal when no PC says one, ml */
	val goal = Text("goal", "1500")

	fun keyBytes(): ByteArray? {
		val hex = key.value.trim().removePrefix("0x").removePrefix("0X")
		if (hex.length != 32) return null
		return runCatching { hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray() }.getOrNull()
	}

	fun mutedSet(): Set<String> = muted.value.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

	fun setMuted(pkg: String, on: Boolean) {
		val now = mutedSet()
		muted.value = (if (on) now + pkg else now - pkg).sorted().joinToString("\n")
	}

	fun seenApps(): List<Pair<String, String>> = seen.value.split('\n').mapNotNull { line -> line.split('\t').takeIf { it.size == 2 }?.let { it[0] to it[1] } }

	fun saw(pkg: String, label: String) {
		val list = seenApps()
		if (list.any { it.first == pkg }) return
		seen.value = (listOf(pkg to label) + list).take(60).joinToString("\n") { "${it.first}\t${it.second}" }
	}
}
