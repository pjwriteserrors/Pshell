package dev.pshell.games.ui

import dev.pshell.lib.ui.BackHeader
import dev.pshell.lib.ui.EmptyState

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.games.App
import dev.pshell.games.data.Live
import dev.pshell.games.data.Lobby
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch

/** The players' colours, P1 to P8 (`.pad.p1` …). */
@Composable
private fun playerColor(number: Int): Color = when ((number - 1) % 4) {
	0 -> Theme.colors.blue
	1 -> Theme.colors.pink
	2 -> Theme.colors.green
	else -> Theme.colors.amber
}

/**
 * Screen 7: the party lobby on the PC (PartyDeck, split-screen): the
 * controllers that are on, live – one joins with its A at the PC or a tap
 * here –, how the screen is split (a tap turns the layout), start.
 */
@Composable
fun PartyScreen(app: App, nav: Nav, key: String) {
	val repo = app.repo
	val library by repo.library.collectAsState()
	val game = library.game(key)
	val pcs by repo.pcs.collectAsState()
	val pc = pcs.firstOrNull { it.name.equals(game?.pc, ignoreCase = true) }
	val live by remember(pc?.link?.id) { repo.live(pc) }.collectAsState(Live.Empty)
	val scope = rememberCoroutineScope()
	var opened by remember { mutableStateOf(false) }

	fun act(action: String, args: Map<String, String> = emptyMap(), timeout: Int = 30) {
		val target = pc ?: return
		scope.launch { runCatching { repo.party(target, action, args, timeout) }.onFailure { repo.say(repo.describe(it)) } }
	}

	LaunchedEffect(pc?.linked, game?.id) {
		if (pc?.linked == true && game != null && !opened) {
			opened = true
			runCatching { repo.party(pc, "party", mapOf("id" to game.id), 90) }.onFailure { repo.say(repo.describe(it)) }
		}
	}
	val current by rememberUpdatedState(pc)
	DisposableEffect(Unit) {
		onDispose {
			val target = current
			if (target != null && opened) app.scope.launch { runCatching { repo.party(target, "party-close") } }
		}
	}

	val lobby = live.lobby?.takeIf { it.gameId == game?.id }
	Body({ repo.refresh() }) {
		BackHeader(tr("Party · %s", game?.name.orEmpty()), nav::pop)
		if (pc?.linked != true) {
			EmptyState("lan_disconnect", game?.pc?.let { tr("%s is not connected", it) } ?: tr("The PC is not connected"))
			return@Body
		}
		Split(lobby) { act("party-layout") }
		val pads = lobby?.pads.orEmpty().sortedWith(compareBy<Lobby.Pad> { if (it.player > 0) it.player else 99 }.thenBy { it.name })
		val cells = pads.map { it as Lobby.Pad? } + if (pads.none { it.player == 0 }) listOf(null) else emptyList()
		for (row in cells.chunked(2)) {
			Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				for (pad in row) PadCard(pad, lobby, Modifier.weight(1f)) {
					if (pad == null) return@PadCard
					if (pad.player > 0) act("party-leave", mapOf("pad" to pad.id)) else act("party-join", mapOf("pad" to pad.id))
				}
				if (row.size == 1) Spacer(Modifier.weight(1f))
			}
		}
		if (lobby != null && lobby.missing.isNotEmpty()) Text(tr("Missing: %s", lobby.missing.joinToString()), Modifier.padding(bottom = 10.dp), color = Theme.colors.amber, style = Theme.text(12.5f))
		if (lobby != null && lobby.error.isNotEmpty()) Text(lobby.error, Modifier.padding(bottom = 10.dp), color = Theme.colors.red, style = Theme.text(12.5f))
		Btn(
			if (lobby?.starting == true) tr("Starting") else tr("Start on %s", pc.name), { act("party-start", timeout = 150) }, Modifier.fillMaxWidth(),
			icon = "rocket_launch_outline", height = 54.dp, size = 15f, enabled = lobby?.ready == true,
		)
	}
}

/** `.split`: the screen as the layout splits it, a tile a player. */
@Composable
private fun Split(lobby: Lobby?, onClick: () -> Unit) {
	BoxWithConstraints(
		Modifier.fillMaxWidth().height(130.dp).padding(bottom = 0.dp).clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface2)
			.clickable(enabled = (lobby?.layouts?.size ?: 0) > 1, onClick = onClick),
	) {
		val players = lobby?.players.orEmpty()
		if (players.isEmpty()) Text("—", Modifier.align(Alignment.Center), color = Theme.colors.faint, style = Theme.text(11f, 700))
		players.forEachIndexed { index, player ->
			val rect = lobby?.rects?.getOrNull(index) ?: return@forEachIndexed
			if (rect.size < 4) return@forEachIndexed
			val color = playerColor(index + 1)
			Box(
				Modifier.offset(maxWidth * rect[0].toFloat(), maxHeight * rect[1].toFloat()).size(maxWidth * rect[2].toFloat(), maxHeight * rect[3].toFloat())
					.padding(1.5.dp).background(Brush.linearGradient(listOf(color.copy(alpha = 0.75f), color.copy(alpha = 0.25f)))),
				contentAlignment = Alignment.Center,
			) {
				Text("P${index + 1}", color = Color.White, style = Theme.text(11f, 700), maxLines = 1)
			}
		}
	}
	Spacer(Modifier.height(14.dp))
}

/** `.pad`: a controller that is on (its player and name), or the empty place to switch one on. */
@Composable
private fun PadCard(pad: Lobby.Pad?, lobby: Lobby?, modifier: Modifier, onClick: () -> Unit) {
	val shape = RoundedCornerShape(22.dp)
	val base = if (pad == null) modifier.clip(shape).border(2.dp, Theme.colors.line, shape) else modifier.clip(shape).background(Theme.colors.surface).clickable(onClick = onClick)
	Column(base.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
		when {
			pad == null -> {
				Glyph("gamepad_variant_outline", 34f, Theme.colors.faint)
				Text(tr("Press a button"), Modifier.padding(top = 6.dp), color = Theme.colors.muted, style = Theme.text(12f), textAlign = TextAlign.Center)
			}
			pad.player > 0 -> {
				Glyph("gamepad_variant", 34f, playerColor(pad.player))
				Text(pad.name, Modifier.padding(top = 6.dp), color = Theme.colors.fg, style = Theme.text(14f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
				val profile = lobby?.players?.getOrNull(pad.player - 1)?.profile.orEmpty()
				Text(if (profile.isNotEmpty() && !profile.startsWith("Player ")) tr("Player %1\$d · %2\$s", pad.player, profile) else tr("Player %d", pad.player),
					color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1)
			}
			else -> {
				Glyph("gamepad_variant_outline", 34f, Theme.colors.muted)
				Text(pad.name, Modifier.padding(top = 6.dp), color = Theme.colors.fg, style = Theme.text(14f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
				Text(tr("A to join"), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1)
			}
		}
	}
}
