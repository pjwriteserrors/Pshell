package dev.pshell.games.data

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
		Choice.Both -> "Close $game and Sunshine"
		Choice.Game -> if (sunshine) "Close only $game" else "Close $game"
		Choice.Sunshine -> "Stop only Sunshine"
	}

	/** "Running on iseeu for 1 h 28 · Sunshine on" */
	fun runLine(pc: String, since: Long, now: Long, sunshine: Boolean): String {
		val running = if (since > 0) "Running on $pc for ${Format.duration((now - since).coerceAtLeast(60))}" else "Running on $pc"
		return if (sunshine) "$running · Sunshine on" else running
	}

	/** What is said once it is done; [report] null when the game was not asked, [sunshineOff] null when Sunshine was not. */
	fun said(game: String, report: Report?, sunshineOff: Boolean?): String {
		val parts = mutableListOf<String>()
		if (report != null) parts += when {
			!report.running -> "$game was not running"
			report.left > 0 -> "$game did not close"
			report.ended || report.terminated == 0L -> "$game closed"
			else -> "$game force-closed"
		}
		if (sunshineOff != null) parts += if (sunshineOff) "Sunshine stopped" else "Sunshine still runs"
		return parts.joinToString(" · ")
	}
}
