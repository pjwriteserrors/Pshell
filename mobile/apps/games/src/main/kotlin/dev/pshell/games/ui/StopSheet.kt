package dev.pshell.games.ui

import dev.pshell.lib.ui.KitSheet

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.pshell.games.App
import dev.pshell.games.data.Live
import dev.pshell.games.data.Stop
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch

/** `.btn.stop`: red on the surface. */
@Composable
fun StopBtn(
	text: String, icon: String, onClick: () -> Unit, modifier: Modifier = Modifier, height: Dp = 52.dp, danger: Boolean = true,
	start: Boolean = false, enabled: Boolean = true, busy: Boolean = false,
) {
	val dim = if (enabled) 1f else 0.5f
	val background = if (danger) lerp(Theme.colors.surface, Theme.colors.red, 0.22f) else Theme.colors.surface3
	val foreground = (if (danger) Theme.colors.red else Theme.colors.fg).let { it.copy(alpha = it.alpha * dim) }
	Row(
		modifier.height(height).clip(CircleShape).background(background.copy(alpha = background.alpha * dim)).clickable(enabled = enabled, onClick = onClick)
			.padding(horizontal = if (start) 16.dp else 20.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = if (start) Arrangement.spacedBy(10.dp) else Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
	) {
		if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = foreground, strokeWidth = 2.dp)
		else Glyph(icon, 18f, foreground)
		Text(text, color = foreground, style = Theme.text(if (start) 14.5f else 15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
	}
}

/** `.runline`: "Running on iseeu for 1 h 28 · Sunshine on" */
@Composable
fun RunLine(text: String) {
	Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Box(Modifier.size(8.dp).clip(CircleShape).background(Theme.colors.green))
		Text(text, color = Theme.colors.green, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
	}
}

/** Stop on a PC: the game and Sunshine, only the game, only Sunshine. */
@Composable
fun StopSheet(app: App, key: String, onDismiss: () -> Unit) {
	val repo = app.repo
	val library by repo.library.collectAsState()
	val game = library.game(key)
	if (game == null) {
		LaunchedEffect(Unit) { onDismiss() }
		return
	}
	val pcs by repo.pcs.collectAsState()
	val pc = pcs.firstOrNull { it.name.equals(game.pc, ignoreCase = true) }
	val live by remember(pc?.link?.id) { repo.live(pc) }.collectAsState(Live.Empty)
	val scope = rememberCoroutineScope()
	var busy by remember { mutableStateOf<Stop.Choice?>(null) }
	val sunshine = live.sunshine

	fun go(choice: Stop.Choice) {
		busy = choice
		scope.launch {
			val said = runCatching {
				val report = if (choice.game) repo.stop(game) else null
				val off = if (choice.sunshine) !repo.sunshine(game.pc, false) else null
				Stop.said(game.name, report, off)
			}.getOrElse { repo.describe(it) }
			repo.say(said)
			busy = null
			onDismiss()
		}
	}

	KitSheet({ if (busy == null) onDismiss() }, tr("Stop on %s", game.pc)) {
		Column(Modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
			for (choice in Stop.choices(sunshine)) {
				val icon = when (choice) {
					Stop.Choice.Both -> "stop"
					Stop.Choice.Game -> if (sunshine) "close_circle_outline" else "stop"
					Stop.Choice.Sunshine -> "cast_off"
				}
				val danger = choice == Stop.Choice.Both || !sunshine
				StopBtn(Stop.label(choice, game.name, sunshine), icon, { go(choice) }, Modifier.fillMaxWidth(), height = 48.dp, danger = danger,
					start = true, enabled = busy == null, busy = busy == choice)
			}
		}
		Btn(tr("Cancel"), onDismiss, Modifier.fillMaxWidth().padding(top = 12.dp), primary = false, height = 52.dp, size = 15f, enabled = busy == null)
	}
}
