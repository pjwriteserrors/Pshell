package dev.pshell.lib.link

/**
 * Events of the PCs that the base app hands to a feature app while that is
 * closed: it hears them on the PC's link, which stays open, and sends the
 * events [names] of [topic] to [pkg] as the broadcast [action], sent and
 * received only with [CoreConnection.PERMISSION]. The extras are the same for
 * every app.
 */
data class AppPush(val topic: String, val names: Set<String>, val pkg: String, val action: String) {
	fun wants(topic: String, name: String) = topic == this.topic && name in names

	companion object {
		/** the PC's core device id */
		const val PC = "pc"
		const val PC_NAME = "pcName"

		/** the event's name */
		const val EVENT = "event"

		/** the event's data as JSON */
		const val DATA = "data"

		// a getter: the routes are made with this class
		val ALL: List<AppPush> get() = listOf(AgentPush.ROUTE, AlarmPush.ROUTE)
	}
}

/**
 * An agent on a PC that starts or stops waiting for an answer (the phone
 * daemon's `agents` events `waiting` and `resolved`, scripts/phone/
 * pshell_phone/features/agents.py), for the Work app, which posts or cancels
 * its notification. [DATA]: {window, agent, topic, question, waitingSince, host} or {window}.
 */
object AgentPush {
	const val PACKAGE = "dev.pshell.work"
	const val ACTION = "dev.pshell.work.AGENT"
	const val PC = AppPush.PC
	const val PC_NAME = AppPush.PC_NAME
	const val EVENT = AppPush.EVENT
	const val DATA = AppPush.DATA
	val ROUTE = AppPush("agents", setOf("waiting", "resolved"), PACKAGE, ACTION)
}

/**
 * A task manager alarm of a PC (the phone daemon's `system` event `alert`,
 * scripts/phone/pshell_phone/features/alarms.py), for the System app, which
 * posts it as its notification. [DATA]: {id, pc, kind, key, name, text, detail, at}.
 */
object AlarmPush {
	const val PACKAGE = "dev.pshell.system"
	const val ACTION = "dev.pshell.system.ALARM"
	val ROUTE = AppPush("system", setOf("alert"), PACKAGE, ACTION)
}
