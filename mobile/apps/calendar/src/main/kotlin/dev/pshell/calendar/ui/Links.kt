package dev.pshell.calendar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.calendar.data.Reminder
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme

/** the app a reminder came from */
data class FromApp(val pkg: String, val label: String, val icon: String, val tab: String)

/** Reminders other apps send through pcore (their `source`): a tag on Today and a link back. */
object Reminders {
	val sources = listOf("work", "mind", "skin")

	fun app(source: String): FromApp? = when (source) {
		"work" -> FromApp("dev.pshell.work", "Work", "briefcase_outline", "")
		"mind" -> FromApp("dev.pshell.mind", "Mind", "head_heart_outline", "today")
		"skin" -> FromApp("dev.pshell.skin", "Skin", "lotion_outline", "routine")
		else -> null
	}

	fun key(source: String) = "rem:$source"

	fun shown(reminder: Reminder, hidden: Set<String>) = reminder.source !in sources || key(reminder.source) !in hidden
}

/** `.src`: the app a row comes from */
@Composable
fun SourceTag(app: FromApp) {
	Row(
		Modifier.clip(CircleShape).background(Theme.colors.surface2).padding(horizontal = 9.dp, vertical = 4.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
	) {
		Glyph(app.icon, 13f, Theme.colors.muted)
		Text(app.label, color = Theme.colors.muted, style = Theme.text(11.5f, 600), maxLines = 1)
	}
}

/** `.lk`: the one row into the app that owns a feature */
@Composable
fun LinkRow(icon: String, text: String, app: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
	Row(
		modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface2).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 13.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Glyph(icon, 19f, Theme.colors.primary)
		Text(text, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
		Text(app, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
		Glyph("chevron_right", 18f, Theme.colors.faint)
	}
}

/** The app's dialogs as the one sheet: [title], [content], then [dismiss] | [confirm]. */
@Composable
fun Ask(
	title: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, dismiss: String? = dev.pshell.lib.ui.tr("Cancel"),
	enabled: Boolean = true, onDismissButton: (() -> Unit)? = null, content: (@Composable () -> Unit)? = null,
) {
	dev.pshell.lib.ui.KitSheet(onDismiss, title) {
		if (content != null) androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
		Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			if (dismiss != null) dev.pshell.lib.ui.Btn(dismiss, onDismissButton ?: onDismiss, Modifier.weight(1f), primary = false)
			dev.pshell.lib.ui.Btn(confirm, onConfirm, Modifier.weight(1f), enabled = enabled)
		}
	}
}
