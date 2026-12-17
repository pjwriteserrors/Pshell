package dev.pshell.music.ui

import dev.pshell.lib.ui.tr
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import dev.pshell.lib.ui.trn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Hero
import dev.pshell.lib.ui.KitBar
import dev.pshell.lib.ui.HeaderAction
import dev.pshell.lib.ui.PageHeader
import dev.pshell.lib.ui.RoundIcon
import dev.pshell.lib.ui.Section
import dev.pshell.lib.ui.Theme
import dev.pshell.music.App
import dev.pshell.music.Shown

/** the ear in a tab's header: the recognize page, listening at once */
fun recognizeAction(shell: Shell, nav: Nav) = HeaderAction("ear_hearing") {
	nav.push(Page.Recognize)
	shell.recognize()
}

/** a song of Rhymes opened in Rhymes */
fun openInRhymes(context: android.content.Context, app: App, id: String) {
	val intent = android.content.Intent().setClassName("dev.pshell.rhymes", "dev.pshell.rhymes.MainActivity").putExtra("song", id)
		.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
	runCatching { context.startActivity(intent) }.onFailure { app.repo.message.value = tr("Rhymes is not installed") }
}

/** Listen now: continue (wherever it played), new on the NAS, own songs from Rhymes */
@Composable
fun ListenScreen(app: App, shell: Shell, nav: Nav) {
	val context = androidx.compose.ui.platform.LocalContext.current
	val library by app.repo.library.collectAsState()
	val lists by app.repo.playlists.collectAsState()
	val shown by app.shown.collectAsState()
	val now by app.player.now.collectAsState()
	LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp), contentPadding = PaddingValues(bottom = MINI)) {
		item {
			PageHeader(tr("Listen"), actions = listOf(recognizeAction(shell, nav), HeaderAction("cog_outline") { nav.push(Page.Settings) }))
		}
		if (shown != Shown.Nothing) item { Continue(app, nav, shown) }
		val fresh = library.albums.filter { !it.own }.sortedByDescending { album -> album.songs.maxOfOrNull { it.mtime } ?: 0.0 }.take(12)
		if (fresh.isNotEmpty()) {
			item { Section(tr("New on the NAS"), action = tr("All")) { nav.go(Tab.Library); nav.chip = Chip.Albums } }
			item {
				Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
					for (album in fresh) Column(Modifier.width(138.dp).clip(RoundedCornerShape(22.dp)).clickable { nav.push(Page.Album(album.id)) }) {
						Cover(app, album.cover, Modifier.size(138.dp), 22.dp, seed = album.id)
						Text(album.title, Modifier.padding(top = 8.dp), color = Theme.colors.fg, style = Theme.text(14f, 620), maxLines = 1, overflow = TextOverflow.Ellipsis)
						Text(album.artist, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
					}
				}
			}
		}
		val own = library.own.maxByOrNull { it.mtime }
		if (own != null) {
			item { Section(tr("My songs"), action = tr("All")) { nav.go(Tab.Library); nav.chip = Chip.Own } }
			item {
				Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(6.dp)) {
					SongRow(app, own, own.path == now.path, { openInRhymes(context, app, own.own) }, { nav.sheet = Sheet.Song(listOf(own.path), own.title) }) {
						Text(tr("Rhymes") + " ›", color = Theme.colors.primary, style = Theme.text(13f, 700))
					}
				}
			}
		}
		if (lists.isNotEmpty()) {
			item { Section(tr("Playlists"), action = tr("All")) { nav.go(Tab.Library); nav.chip = Chip.Playlists } }
			item {
				Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(6.dp)) {
					for (list in lists.take(4)) {
						val first = list.songs.firstNotNullOfOrNull(library::song)
						CoverRow(app, first?.let { library.albumOf(it)?.cover ?: it.path }.orEmpty(), list.id, list.name, trn(list.songs.size, "%d song", "%d songs"), onClick = { nav.push(Page.Playlist(list.id)) })
					}
				}
			}
		}
	}
}

/** the "Continue" hero: what plays or played last, in its cover's colour, with the hand-over */
@Composable
private fun Continue(app: App, nav: Nav, shown: Shown) {
	val song = app.songOf(shown)
	val cover = song?.let { app.repo.library.value.albumOf(it)?.cover ?: it.path }.orEmpty()
	val color = coverColor(app, cover, song?.albumId ?: app.title(shown))
	val playing = app.playing(shown)
	val tick = ticking(playing, 1000)
	val (where, fraction) = when (shown) {
		is Shown.Pc -> tr("on %s", shown.play.name) to if (shown.play.length > 0) (shown.play.positionNow(tick) / shown.play.length).toFloat() else 0f
		is Shown.Phone -> tr("on this phone") to if (shown.now.durationMs > 0) app.player.positionMs().toFloat() / shown.now.durationMs else 0f
		Shown.Nothing -> "" to 0f
	}
	Hero(Modifier.padding(top = 12.dp), accent = color, onClick = { nav.push(Page.Now) }) {
		Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
			Cover(app, cover, Modifier.size(92.dp), 20.dp, seed = song?.albumId ?: app.title(shown))
			Column(Modifier.weight(1f)) {
				Text(if (playing) tr("Playing %s", where) else tr("Continue · %s", where), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
				Text(app.title(shown), Modifier.padding(top = 4.dp), color = Theme.colors.fg, style = Theme.text(19f, 750), maxLines = 2, overflow = TextOverflow.Ellipsis)
				Text(song?.let { listOf(it.artist, it.album).filter { s -> s.isNotEmpty() }.joinToString(" · ") }.orEmpty(), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
				KitBar(fraction, Modifier.padding(top = 12.dp).fillMaxWidth(), color = Color.White, height = 5.dp)
			}
		}
		Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			when (shown) {
				is Shown.Pc -> {
					Btn(tr("Resume here"), { app.fromPc(shown.play.pc) }, icon = "play", height = 38.dp, size = 13.5f, padding = 16.dp)
					Btn(tr("On %s", shown.play.name), { nav.push(Page.Now) }, primary = false, icon = "monitor", height = 38.dp, size = 13.5f, padding = 16.dp)
				}
				else -> {
					Btn(if (playing) tr("Pause") else tr("Play"), { app.toggle() }, icon = if (playing) "pause" else "play", height = 38.dp, size = 13.5f, padding = 16.dp)
					Btn(tr("Play on…"), { nav.sheet = Sheet.PlayOn }, primary = false, icon = "cast", height = 38.dp, size = 13.5f, padding = 16.dp)
				}
			}
			Spacer(Modifier.height(1.dp))
		}
	}
}
