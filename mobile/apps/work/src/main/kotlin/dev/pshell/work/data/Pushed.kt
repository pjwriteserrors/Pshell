package dev.pshell.work.data

import dev.pshell.lib.core.get
import dev.pshell.lib.core.long
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonObject

/**
 * What a PC pushed about one of its agents (lib/link AgentPush, the daemon's
 * `agents.waiting` / `agents.resolved`): the agent that now waits, or the
 * window of one that no longer does.
 */
object Pushed {
	/** `waiting`'s data as an [Agent], null for anything without a window */
	fun waiting(pc: String, pcName: String, data: String): Agent? {
		val json = parseJson(data) as? JsonObject ?: return null
		val window = json["window"].long.toInt().takeIf { it != 0 } ?: return null
		return Agent(pc, json["host"].str.ifEmpty { pcName }, window, json["agent"].str.ifEmpty { "Agent" }, "waiting",
			json["topic"].str, json["question"].str, 0, json["waitingSince"].long)
	}

	/** `resolved`'s window, null without one */
	fun window(data: String): Int? = (parseJson(data) as? JsonObject)?.get("window")?.long?.toInt()?.takeIf { it != 0 }

	/** [list] with [agent] in it, waiting (in place of its window's entry, first among the waiting) */
	fun take(list: List<Agent>, agent: Agent): List<Agent> {
		val before = list.firstOrNull { it.pc == agent.pc && it.window == agent.window }
		val merged = agent.copy(since = before?.since ?: 0)
		return listOf(merged) + list.filter { it !== before }
	}

	/** [list] without the waiting of [pc]'s [window]: it works again (the next snapshot says more) */
	fun resolve(list: List<Agent>, pc: String, window: Int): List<Agent> =
		list.map { if (it.pc == pc && it.window == window && it.state == "waiting") it.copy(state = "busy", question = "", waitingSince = 0) else it }
}
