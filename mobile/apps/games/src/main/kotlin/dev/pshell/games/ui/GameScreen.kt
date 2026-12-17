package dev.pshell.games.ui

import dev.pshell.lib.ui.BackHeader
import dev.pshell.lib.ui.EmptyState
import dev.pshell.lib.ui.HeaderIcon

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.pshell.games.App
import dev.pshell.games.data.Format
import dev.pshell.games.data.Game
import dev.pshell.games.data.Live
import dev.pshell.games.data.Stats
import dev.pshell.games.data.Stop
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Chevron
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Sub
import dev.pshell.lib.ui.Theme
import java.time.ZoneId

/** Screen 2: a game – play here or on its PC, what is known, party, guides, its sessions. */
@Composable
fun GameScreen(app: App, shell: Shell, nav: Nav, key: String) {
	val repo = app.repo
	val library by repo.library.collectAsState()
	val game = library.game(key)
	if (game == null) {
		Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
			BackHeader("", nav::pop)
			EmptyState("gamepad_variant_outline", tr("Not in the library"))
		}
		return
	}
	val pcs by repo.pcs.collectAsState()
	val pc = pcs.firstOrNull { it.name.equals(game.pc, ignoreCase = true) }
	val live by remember(pc?.link?.id) { repo.live(pc) }.collectAsState(Live.Empty)
	val version by repo.art.collectAsState()
	val now = System.currentTimeMillis() / 1000
	var menu by remember { mutableStateOf(false) }
	LaunchedEffect(key, nav.play) {
		if (nav.play == key) {
			nav.play = null
			nav.sheet = Play(key, stream = true)
		}
	}

	Body({ repo.refresh() }) {
		Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
			HeaderIcon("arrow_left", nav::pop, ghost = true)
			Spacer(Modifier.weight(1f))
			Box {
				IconBtn("dots_vertical") { menu = true }
				DropdownMenu(menu, { menu = false }, containerColor = Theme.colors.surface2) {
					if (game.storeUrl.isNotEmpty()) DropdownMenuItem({ Text(tr("Store page"), color = Theme.colors.fg) }, { menu = false; shell.open(game.storeUrl) })
					DropdownMenuItem({ Text(tr("Refresh"), color = Theme.colors.fg) }, { menu = false; repo.refreshSoon(fresh = true) })
				}
			}
		}
		Hero(app, game, version)
		val running = game.id in live.running
		Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Btn(tr("Play here"), { nav.sheet = Play(key, stream = true) }, Modifier.weight(1.4f), icon = "cast_connected", height = 52.dp)
			if (running) StopBtn(tr("Stop"), "stop", { nav.stop = key }, Modifier.weight(1f))
			else Btn(tr("On PC"), { nav.sheet = Play(key, stream = false) }, Modifier.weight(1f), primary = false, icon = "monitor", height = 52.dp)
		}
		if (running) RunLine(Stop.runLine(game.pc, live.since[game.id] ?: 0L, now, live.sunshine))
		Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Fact(Format.playtime(game.playtime), tr("played"), Modifier.weight(1f))
			Fact(Stats.thisWeek(game, now, ZoneId.systemDefault()).let { if (it > 0) Format.duration(it) else "–" }, tr("this week"), Modifier.weight(1f))
			Fact(if (game.id in live.running) tr("now") else Format.ago(game.last, now), tr("last"), Modifier.weight(1f))
		}
		val party = game.party && (pc?.info?.partydeck == true || live.partydeck)
		if (party || game.guides.isNotEmpty()) Card(tight = true) {
			if (party) ListRow("account_multiple_outline", tr("Party"), iconColor = Theme.colors.pink, subtitle = { Sub(tr("Split-screen · 2–4 players")) },
				onClick = { nav.push(Page.Party(key)) }) { Chevron() }
			if (game.guides.isNotEmpty()) ListRow("book_open_page_variant_outline", tr("Guides"), iconColor = Theme.colors.blue, subtitle = { Sub(guidesLine(game)) },
				onClick = { nav.push(Page.Guides(key)) }) { Chevron() }
		}
		if (game.sessions.isNotEmpty()) {
			Label(tr("Sessions"))
			Card(tight = true) {
				for (session in game.sessions.sortedByDescending { it.start }.take(12)) ListRow(
					"history", Format.span(session, now),
					subtitle = { Sub("${Format.duration(session.seconds)} · ${if (session.via.isNotEmpty()) tr("streamed to %s", session.via) else tr("on %s", game.pc)}") },
				)
			}
		}
	}
}

/** "Map · Fextralife wiki · 3 more" */
fun guidesLine(game: Game): String {
	val names = game.guides.map { it.title.ifEmpty { it.host }.substringBefore(" | ").substringBefore(" - ").trim().take(28) }
	return names.take(2).joinToString(" · ") + if (names.size > 2) " · " + tr("%d more", names.size - 2) else ""
}

/** `.ghero`: the game's hero with its name and where it is. */
@Composable
private fun Hero(app: App, game: Game, version: Int) {
	val models = remember(game.key, game.thumb, version) { app.repo.heroes(game) }
	var index by remember(models) { mutableStateOf(0) }
	LaunchedEffect(game.key, index) { if (game.hero.isEmpty() || index > 0) app.repo.ensureArt(game, "hero") }
	val model = models.getOrNull(index)
	Box(Modifier.fillMaxWidth().height(260.dp).padding(bottom = 0.dp).clip(RoundedCornerShape(30.dp)).background(Brush.linearGradient(shades(game.name)))) {
		if (model != null) AsyncImage(model, null, imageLoader = app.images, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(), onError = { index += 1 })
		Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to Color(0xCC000000))))
		Column(Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
			Text(game.name, color = Color.White, style = Theme.text(24f, 700, (-0.4).sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
			Text("${tr(game.store)} · ${game.pc}", color = Color.White.copy(alpha = 0.85f), style = Theme.text(12.5f), maxLines = 1)
		}
	}
	Spacer(Modifier.height(12.dp))
}

/** `.facts div` */
@Composable
private fun Fact(value: String, label: String, modifier: Modifier) {
	Column(modifier.clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface).padding(horizontal = 12.dp, vertical = 10.dp)) {
		Text(value, color = Theme.colors.fg, style = Theme.text(17f, 700), maxLines = 1)
		Text(label, color = Theme.colors.muted, style = Theme.text(11f), maxLines = 1)
	}
}

/** The guides kept for a game, opened in the browser. */
@Composable
fun GuidesScreen(app: App, shell: Shell, nav: Nav, key: String) {
	val library by app.repo.library.collectAsState()
	val game = library.game(key)
	Body({ app.repo.refresh() }) {
		BackHeader(tr("Guides · %s", game?.name.orEmpty()), nav::pop)
		if (game == null || game.guides.isEmpty()) EmptyState("book_open_page_variant_outline", tr("No guides"))
		else Card(tight = true) {
			for (guide in game.guides) ListRow("book_open_page_variant_outline", guide.title.ifEmpty { guide.url }, iconColor = Theme.colors.blue,
				subtitle = { Sub(guide.host.ifEmpty { guide.url.substringAfter("://").substringBefore('/') }) }, onClick = { shell.open(guide.url) }) {
				dev.pshell.lib.ui.Glyph("open_in_new", 18f, Theme.colors.faint)
			}
		}
	}
}
