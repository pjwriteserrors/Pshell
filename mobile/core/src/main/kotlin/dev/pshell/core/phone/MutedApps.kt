package dev.pshell.core.phone

import dev.pshell.core.App
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.str
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/**
 * The apps whose notifications stay on the phone: one list for the PCs and
 * the watch, kept here. The phone drops them before anything is sent, so they
 * reach no PC, and hands the list to the Health app (ICore `muted`). The PCs
 * see it as the topic `phone.apps {muted, names}` and change it with
 * `phone.apps mute {package, on}`; a PC's list from before (phone-apps.json)
 * is added once with `phone.apps adopt {muted}` (core/services/PhoneApps.qml).
 */
object MutedApps {
	const val TOPIC = "phone.apps"

	fun install(app: App) {
		Phone.serve(app, TOPIC, "mute") { _, args ->
			set(args["package"].str, args["on"].bool)
			state()
		}
		Phone.serve(app, TOPIC, "adopt") { _, args ->
			PhoneSettings.adoptMuted(args["muted"].list.map { it.str })
			state()
		}
		app.links.scope.launch {
			combine(PhoneSettings.muted, Legacy.installed) { _, legacy -> legacy }.collect { legacy ->
				if (!legacy) app.links.publish(TOPIC, state())
			}
		}
	}

	/** Mutes or unmutes [pkg] everywhere; what it already sent goes away from the PCs. */
	fun set(pkg: String, on: Boolean) {
		if (PhoneSettings.setMuted(pkg, on) && on) PhoneNotificationListener.instance?.withdraw { it == pkg }
	}

	private fun state(): JsonObject {
		val muted = PhoneSettings.muted.value.sorted()
		val seen = PhoneSettings.apps.value
		return json("muted" to muted, "names" to muted.associateWith { seen[it]?.name ?: it })
	}
}
