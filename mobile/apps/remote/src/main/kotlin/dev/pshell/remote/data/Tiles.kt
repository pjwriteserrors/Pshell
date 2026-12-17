package dev.pshell.remote.data

import dev.pshell.lib.ui.tr

/**
 * The command tiles (mockup screen 5): the shell's own actions through its
 * topics, then the member's commands (topic `commands`, id `cmd:<id>`).
 * Which are shown, and which four the widget carries, is kept on the phone.
 */
data class Tile(val id: String, val label: String, val icon: String)

object Tiles {
	val LOCK get() = Tile("lock", tr("Lock"), "lock_outline")
	val SCREENSHOT get() = Tile("screenshot", tr("Screenshot"), "monitor_screenshot")
	val DND get() = Tile("dnd", tr("Do not disturb"), "bell_off_outline")
	val RECORD get() = Tile("record", tr("Record"), "record_rec")
	val BRIGHTNESS get() = Tile("brightness", tr("Brightness"), "brightness_6")
	val AWAKE get() = Tile("awake", tr("Keep awake"), "coffee_outline")
	val BLUETOOTH get() = Tile("bluetooth", tr("Bluetooth"), "bluetooth")
	val SLEEP get() = Tile("sleep", tr("Sleep"), "sleep")
	val STREAM get() = Tile("stream", tr("Stream"), "cast_connected")

	val BUILTIN get() = listOf(LOCK, SCREENSHOT, DND, RECORD, BRIGHTNESS, AWAKE, BLUETOOTH, SLEEP)

	/** the widget's four until others are picked (mockup screen 8) */
	val WIDGET_DEFAULT = listOf(LOCK.id, SCREENSHOT.id, DND.id, STREAM.id)

	fun of(command: UserCommand) = Tile("cmd:${command.id}", command.label, command.icon.ifEmpty { "console_line" })

	/** every tile there is: the shell's, then the member's commands */
	fun all(commands: List<UserCommand>): List<Tile> = BUILTIN + commands.map(::of)

	/** whether a tile is lit: what the PC says of it, null when it has no state */
	fun active(id: String, quick: Quick?, recording: Recording?, commands: List<UserCommand>): Boolean? = when (id) {
		DND.id -> quick?.dnd
		AWAKE.id -> quick?.keepAwake
		BLUETOOTH.id -> quick?.bluetooth
		RECORD.id -> recording?.active
		else -> if (id.startsWith("cmd:")) commands.firstOrNull { "cmd:${it.id}" == id }?.on else null
	}

	/** "a,b,c" as kept in the preferences, unknown ids kept (a command may come back) */
	fun decode(text: String?): List<String> = text.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

	fun encode(ids: List<String>): String = ids.distinct().joinToString(",")
}
