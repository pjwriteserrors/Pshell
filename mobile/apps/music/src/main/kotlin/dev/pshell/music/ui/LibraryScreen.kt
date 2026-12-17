package dev.pshell.music.ui

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.ChipRow
import dev.pshell.lib.ui.KitChip
import dev.pshell.lib.ui.PageHeader
import dev.pshell.lib.ui.HeaderAction
import dev.pshell.lib.ui.EmptyState
import dev.pshell.lib.ui.ConfirmSheet
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.music.App
import dev.pshell.music.data.Album
import dev.pshell.music.data.Grouping
import dev.pshell.music.data.Keep
import dev.pshell.music.data.Song

/** bottom room for the mini player */
val MINI = 180.dp

/** Screen 1: the library – albums, artists, playlists, songs and own songs. */
@Composable
fun LibraryScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val library by repo.library.collectAsState()
	val lists by repo.playlists.collectAsState()
	val keeps by repo.keeps.collectAsState()
	val kept by repo.offline.kept.collectAsState()
	val pending by repo.pending.collectAsState()
	val now by app.player.now.collectAsState()
	val other by repo.other.collectAsState()
	var showOther by rememberSaveable { mutableStateOf(false) }
	var letGo by remember { mutableStateOf<Keep?>(null) }
	LaunchedEffect(showOther) { if (showOther && repo.other.value == null) repo.fetchOther() }
	val head: @Composable () -> Unit = {
		Column {
			PageHeader(tr("Library"), actions = listOf(recognizeAction(shell, nav), HeaderAction("magnify") { nav.push(Page.Search) }))
			ChipRow(Modifier.padding(top = 8.dp, bottom = 10.dp)) {
				for (chip in Chip.entries) KitChip(tr(chip.label), chip == nav.chip, chip.icon) { nav.chip = chip }
			}
		}
	}
	val play: (List<Song>, Int) -> Unit = { songs, index -> app.player.play(songs.map { it.path }, index) }
	val menu: (Song) -> Unit = { nav.sheet = Sheet.Song(listOf(it.path), it.title) }
	val otherList = other.orEmpty()
	val OtherRow: @Composable (Song) -> Unit = { song ->
		SongRow(app, song, song.path == now.path, { play(otherList, otherList.indexOf(song)) }, { menu(song) })
	}
	when (nav.chip) {
		Chip.Albums -> LazyVerticalGrid(
			GridCells.Fixed(2), Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(top = 6.dp, bottom = MINI),
			horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
		) {
			item(span = { GridItemSpan(2) }) { head() }
			val albums = library.albums.filter { !it.own } + library.albums.filter { it.own }
			if (albums.isEmpty()) item(span = { GridItemSpan(2) }) { EmptyState(if (pending > 0) "progress_clock" else "music_note_off", if (pending > 0) tr("Reading %d songs", pending) else tr("No songs")) }
			items(albums, key = { it.id }) { album ->
				val complete = keeps.any { it.id == album.id } && album.songs.all { it.path in kept }
				AlbumTile(app, album, complete) { nav.push(Page.Album(album.id)) }
			}
			item(span = { GridItemSpan(2) }) { OtherHead(app, showOther) { showOther = !showOther } }
			if (showOther) item(span = { GridItemSpan(2) }) { Column { for (song in other.orEmpty()) OtherRow(song) } }
		}
		Chip.Artists -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(top = 6.dp, bottom = MINI)) {
			item { head() }
			items(library.artists, key = { it.name }) { artist ->
				CoverRow(app, artist.cover, artist.name, artist.name, trn(artist.albums.size, "%d album", "%d albums") + " · " + trn(artist.songs, "%d song", "%d songs"), round = true,
					onClick = { nav.push(Page.Artist(artist.name)) })
			}
		}
		Chip.Playlists -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(top = 6.dp, bottom = MINI)) {
			item { head() }
			item { MenuRow("plus", tr("New playlist")) { nav.sheet = Sheet.NewPlaylist(emptyList()) } }
			items(lists, key = { it.id }) { list ->
				val first = list.songs.firstNotNullOfOrNull(library::song)
				val offline = keeps.any { it.kind == Keep.Kind.Playlist && it.id == list.id }
				CoverRow(app, first?.let { library.albumOf(it)?.cover ?: it.path }.orEmpty(), list.id, list.name, trn(list.songs.size, "%d song", "%d songs") + if (offline) " · " + tr("on the phone") else "",
					onClick = { nav.push(Page.Playlist(list.id)) })
			}
		}
		Chip.Songs -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(top = 6.dp, bottom = MINI)) {
			item { head() }
			val songs = library.songs.sortedBy { it.title.lowercase() }
			items(songs, key = { it.path }) { song ->
				Swipe({ app.player.add(listOf(song.path), next = true) }, { nav.sheet = Sheet.AddTo(listOf(song.path)) }) {
					SongRow(app, song, song.path == now.path, { play(songs, songs.indexOf(song)) }, { menu(song) })
				}
			}
			item { OtherHead(app, showOther) { showOther = !showOther } }
			if (showOther) items(other.orEmpty(), key = { "other:" + it.path }) { OtherRow(it) }
		}
		Chip.Own -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(top = 6.dp, bottom = MINI)) {
			item { head() }
			if (library.own.isEmpty()) item { EmptyState("feather", tr("No own songs")) }
			val own = library.own.sortedByDescending { it.mtime }
			items(own, key = { it.path }) { song ->
				SongRow(app, song, song.path == now.path, { play(own, own.indexOf(song)) }, { menu(song) }) {
					if (song.lines.isNotEmpty()) Glyph("text_box_outline", 17f, Theme.colors.muted)
				}
			}
		}
		Chip.OnPhone -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(top = 6.dp, bottom = MINI)) {
			item { head() }
			onPhoneItems(app, nav, keeps) { letGo = it }
		}
	}
	letGo?.let { keep ->
		ConfirmSheet(tr("Remove %s from the phone?", keep.name), tr("Remove"), onConfirm = {
			app.repo.unkeep(keep.kind, keep.id)
			letGo = null
		}, onDismiss = { letGo = null })
	}
}

/** Below the library: the NAS's other audio files, folded until asked for. */
@Composable
private fun OtherHead(app: App, open: Boolean, onClick: () -> Unit) {
	val other by app.repo.other.collectAsState()
	MenuRow(if (open) "chevron_down" else "chevron_right", tr("Other audio files") + (other?.let { " · ${it.size}" } ?: ""), Theme.colors.muted, onClick)
}

/** `.agrid > div`: cover, title, artist · year (own: "Own · n songs"), a tick when it is on the phone */
@Composable
private fun AlbumTile(app: App, album: Album, offline: Boolean, onClick: () -> Unit) {
	Column(Modifier.clip(RoundedCornerShape(14.dp)).combinedClickableCompat(onClick)) {
		Box(Modifier.fillMaxWidth().aspectRatio(1f).padding(bottom = 6.dp)) {
			Cover(app, album.cover, Modifier.fillMaxSize(), 14.dp, seed = album.id)
			if (offline) Box(Modifier.align(Alignment.BottomEnd).padding(6.dp).size(22.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
				Glyph("check_circle", 14f, Theme.colors.green)
			}
		}
		Text(album.title, color = Theme.colors.fg, style = Theme.text(13.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
			if (album.own) {
				Glyph("feather", 13f, Theme.colors.muted)
				Text(tr("Own · %d songs", album.count), color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1)
			} else Text(listOf(album.artist, if (album.year > 0) "${album.year}" else "").filter { it.isNotEmpty() }.joinToString(" · "),
				color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
	}
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableCompat(onClick: () -> Unit) = this.combinedClickable(onClick = onClick)

/** Search over songs, albums and artists (the magnifier) */
@Composable
fun SearchScreen(app: App, nav: Nav) {
	var query by rememberSaveable { mutableStateOf("") }
	val library by app.repo.library.collectAsState()
	val now by app.player.now.collectAsState()
	val results = remember(query, library) { library.search(query) }
	val focus = remember { FocusRequester() }
	LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
	LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(top = 8.dp, bottom = MINI)) {
		item {
			Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				IconBtn("chevron_left") { nav.pop() }
				Field(query, { query = it }, tr("Songs, albums, artists"), Modifier.weight(1f).focusRequester(focus), icon = "magnify")
			}
		}
		if (query.isNotBlank() && results.empty) item { EmptyState("magnify", tr("Nothing found")) }
		if (results.artists.isNotEmpty()) item { Label(tr("Artists")) }
		items(results.artists, key = { "a" + it.name }) { artist ->
			CoverRow(app, artist.cover, artist.name, artist.name, trn(artist.songs, "%d song", "%d songs"), round = true, onClick = { nav.push(Page.Artist(artist.name)) })
		}
		if (results.albums.isNotEmpty()) item { Label(tr("Albums")) }
		items(results.albums, key = { "b" + it.id }) { album ->
			CoverRow(app, album.cover, album.id, album.title, if (album.own) tr("Own · %d songs", album.count) else album.artist, onClick = { nav.push(Page.Album(album.id)) })
		}
		if (results.songs.isNotEmpty()) item { Label(tr("Songs")) }
		items(results.songs, key = { "s" + it.path }) { song ->
			SongRow(app, song, song.path == now.path, {
				val album = library.albumOf(song)?.songs ?: listOf(song)
				app.player.play(album.map { it.path }, album.indexOf(song).coerceAtLeast(0))
			}, { nav.sheet = Sheet.Song(listOf(song.path), song.title) })
		}
	}
}

/** "2024 · 10 songs · 41 min" */
fun albumLine(album: Album) = listOfNotNull(
	album.year.takeIf { it > 0 }?.toString(), trn(album.count, "%d song", "%d songs"),
	album.duration.takeIf { it > 0 }?.let(Grouping::minutes),
).joinToString(" · ")
