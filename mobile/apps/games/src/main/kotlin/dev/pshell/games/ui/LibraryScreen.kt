package dev.pshell.games.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.games.App
import dev.pshell.games.data.Format
import dev.pshell.games.data.Game
import dev.pshell.games.data.Live
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Hero
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.ChipRow
import dev.pshell.lib.ui.EmptyState
import dev.pshell.lib.ui.HeaderAction
import dev.pshell.lib.ui.KitChip
import dev.pshell.lib.ui.PageHeader
import dev.pshell.lib.ui.Theme

enum class Filter(val label: String) {
	All("All"), Recent("Recent"), Coop("Co-op"), Steam("Steam"), Other("Other");

	fun keep(game: Game, now: Long): Boolean = when (this) {
		All -> true
		Recent -> game.last > now - 30 * 86400L
		Coop -> game.together
		Steam -> game.steam
		Other -> !game.steam
	}
}

/** Screen 1: the library of every PC – continue, filters, the covers; the PC is picked where a game is played. */
@Composable
fun LibraryScreen(app: App, nav: Nav) {
	val repo = app.repo
	val pc by repo.pc.collectAsState()
	val library by repo.library.collectAsState()
	val live by remember(pc?.link?.id) { repo.live(pc) }.collectAsState(Live.Empty)
	var filter by rememberSaveable { mutableStateOf(Filter.All) }
	var searching by rememberSaveable { mutableStateOf(false) }
	var query by rememberSaveable { mutableStateOf("") }
	val now = System.currentTimeMillis() / 1000
	val games = library.merged(pc?.name)
	val q = query.trim()
	// the search finds a game by its name and by its guides
	val shown = games.filter { game -> filter.keep(game, now) && (q.isEmpty() || game.name.contains(q, ignoreCase = true) || game.guides.any { it.title.contains(q, ignoreCase = true) }) }
		.let { list -> if (filter == Filter.Recent) list.sortedByDescending { it.last } else list }
	val last = games.filter { it.last > 0 }.maxByOrNull { it.last }
	fun running(game: Game) = game.pc.equals(pc?.name, ignoreCase = true) && game.id in live.running

	Body({ repo.refresh(fresh = true) }) {
		PageHeader(tr("Library"), actions = listOf(
			HeaderAction(if (searching) "close" else "magnify") { searching = !searching; if (!searching) query = "" },
			HeaderAction("cog_outline") { nav.push(Page.Settings) },
		))
		if (searching) Field(query, { query = it }, tr("Search"), Modifier.padding(top = 6.dp, bottom = 6.dp), icon = "magnify")
		ChipRow(Modifier.padding(bottom = 8.dp)) {
			for (each in Filter.entries) KitChip(if (each == Filter.All) tr("All · %d", games.size) else tr(each.label), filter == each) { filter = each }
		}
		if (last != null && query.isBlank()) Hero(Modifier.padding(bottom = 14.dp), onClick = { nav.push(Page.Game(last.key)) }) {
			Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
				Cover(app, last, Modifier.size(84.dp, 112.dp), radius = 18.dp, name = false) {
					if (running(last)) RunningTag(Modifier.align(Alignment.TopStart))
				}
				Column(Modifier.weight(1f)) {
					Label(tr("Continue · %s", Format.ago(last.last, now)), icon = "history")
					Text(last.name, Modifier.padding(top = 4.dp), color = Theme.colors.fg, style = Theme.text(20f, 750, (-0.4).sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
					Text(tr("%1\$s played · %2\$s", Format.playtime(last.playtime), last.pc), Modifier.padding(top = 2.dp), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
				}
			}
			Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				// on the game's page: back from Moonlight, Stop is there
				Btn(tr("Play here"), { nav.push(Page.Game(last.key)); nav.play = last.key }, Modifier.weight(1.3f), icon = "cast_connected", height = 44.dp)
				Btn(tr("On PC"), { nav.sheet = Play(last.key, stream = false) }, Modifier.weight(1f), primary = false, icon = "monitor", height = 44.dp)
			}
		}
		when {
			games.isEmpty() -> EmptyState("gamepad_variant_outline", tr("No games yet"))
			shown.isEmpty() -> EmptyState("magnify", tr("Nothing here"))
			else -> for (row in shown.chunked(3)) {
				Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					for (game in row) Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable { nav.push(Page.Game(game.key)) }) {
						Cover(app, game, Modifier.fillMaxWidth().aspectRatio(3f / 4f).padding(bottom = 0.dp)) {
							if (running(game)) RunningTag(Modifier.align(Alignment.TopStart))
						}
						Text(Format.playtime(game.playtime), Modifier.padding(top = 4.dp), color = Theme.colors.muted, style = Theme.text(11f), maxLines = 1)
					}
					repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
				}
			}
		}
	}
}
