package dev.pshell.games.data

import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.long
import kotlinx.serialization.json.JsonElement

/**
 * Ending a game on its PC (the phone daemon's `games stop`, `games sunshine`):
 * the game and Sunshine, only the game, or only Sunshine. Pure: the words and
 * what each choice does.
 */
object Stop {
	enum class Choice(val game: Boolean, val sunshine: Boolean) {
		Both(true, true), Game(true, false), Sunshine(false, true)
	}

	/** What `games stop` said. */
	data class Report(val running: Boolean, val ended: Boolean, val terminated: Long, val killed: Long, val left: Long) {
		companion object {
			fun of(json: JsonElement?) = Report(json["running"].bool, json["ended"].bool, json["terminated"].long, json["killed"].long, json["left"].long)
		}
	}

	/** The choices the sheet offers: with Sunshine only while it runs. */
	fun choices(sunshine: Boolean): List<Choice> = if (sunshine) Choice.entries else listOf(Choice.Game)

	fun label(choice: Choice, game: String, sunshine: Boolean): String = when (choice) {
		Choice.Both -> tr("Close %s and Sunshine", game)
		Choice.Game -> if (sunshine) tr("Close only %s", game) else tr("Close %s", game)
		Choice.Sunshine -> tr("Stop only Sunshine")
	}

	/** "Running on iseeu for 1 h 28 · Sunshine on" */
	fun runLine(pc: String, since: Long, now: Long, sunshine: Boolean): String {
		val running = if (since > 0) tr("Running on %1\$s for %2\$s", pc, Format.duration((now - since).coerceAtLeast(60))) else tr("Running on %s", pc)
		return if (sunshine) tr("%s · Sunshine on", running) else running
	}

	/** What is said once it is done; [report] null when the game was not asked, [sunshineOff] null when Sunshine was not. */
	fun said(game: String, report: Report?, sunshineOff: Boolean?): String {
		val parts = mutableListOf<String>()
		if (report != null) parts += when {
			!report.running -> tr("%s was not running", game)
			report.left > 0 -> tr("%s did not close", game)
			report.ended || report.terminated == 0L -> tr("%s closed", game)
			else -> tr("%s force-closed", game)
		}
		if (sunshineOff != null) parts += if (sunshineOff) tr("Sunshine stopped") else tr("Sunshine still runs")
		return parts.joinToString(" · ")
	}
}
