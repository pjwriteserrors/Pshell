package dev.pshell.calendar.ui

import dev.pshell.lib.ui.Lang
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Kicker
import dev.pshell.lib.ui.LargeTitle
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** the redesign's screen head: actions on top, the large title below, an optional kicker above it */
@Composable
fun Title(title: String, kicker: String? = null, trailing: @Composable RowScope.() -> Unit = {}) {
	Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
		Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Spacer(Modifier.weight(1f))
			trailing()
		}
		if (kicker != null) Kicker(kicker)
		LargeTitle(title)
	}
}

/** "Monday, 14 December" */
fun todayKicker(): String {
	val d = LocalDate.now()
	val weekday = d.dayOfWeek.getDisplayName(TextStyle.FULL, Lang.locale)
	val month = d.month.getDisplayName(TextStyle.FULL, Lang.locale)
	return if (Lang.de) "$weekday, ${d.dayOfMonth}. $month" else weekday + ", " + d.dayOfMonth + " " + month
}
