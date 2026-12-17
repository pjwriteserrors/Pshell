package dev.pshell.work.ui

import dev.pshell.lib.ui.Lang
import java.time.LocalDate
import java.time.format.TextStyle

/** "Monday, 14 December" */
fun todayKicker(): String {
	val d = LocalDate.now()
	return d.dayOfWeek.getDisplayName(TextStyle.FULL, Lang.locale) + ", " + d.dayOfMonth + (if (Lang.de) ". " else " ") + d.month.getDisplayName(TextStyle.FULL, Lang.locale)
}
