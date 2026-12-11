package dev.pshell.lib.link

/**
 * An agent on a PC that starts or stops waiting for an answer (the phone
 * daemon's `agents` events `waiting` and `resolved`, scripts/phone/
 * pshell_phone/features/agents.py): the base app hears them on the PC's link,
 * which stays open while the feature apps are closed, and hands them to the
 * Work app (dev.pshell.work) as this broadcast, sent and received only with
 * [CoreConnection.PERMISSION]. Work posts or cancels its notification.
 */
object AgentPush {
	const val PACKAGE = "dev.pshell.work"
	const val ACTION = "dev.pshell.work.AGENT"

	/** the PC's core device id */
	const val PC = "pc"
	const val PC_NAME = "pcName"

	/** "waiting" or "resolved" */
	const val EVENT = "event"

	/** the event's data as JSON: {window, agent, topic, question, waitingSince, host} or {window} */
	const val DATA = "data"
}
