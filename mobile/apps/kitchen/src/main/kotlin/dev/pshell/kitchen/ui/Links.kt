package dev.pshell.kitchen.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme

/** `.lk`: the one row into the app that owns a feature */
@Composable
fun LinkRow(icon: String, text: String, app: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
	Row(
		modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 13.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Glyph(icon, 19f, Theme.colors.primary)
		Text(text, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
		Text(app, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
		Glyph("chevron_right", 18f, Theme.colors.faint)
	}
}

const val HEALTH = "dev.pshell.health"
const val EXPENSES = "dev.pshell.expenses"
