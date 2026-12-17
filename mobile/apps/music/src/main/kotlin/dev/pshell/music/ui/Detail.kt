package dev.pshell.music.ui

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.BackHeader
import dev.pshell.lib.ui.EmptyState
import dev.pshell.lib.ui.HeaderAction
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.music.App
import dev.pshell.music.data.Keep
import dev.pshell.music.data.Song

/** back, and a menu */
@Composable
private fun PageHead(nav: Nav, menu: (() -> Unit)?) {
	BackHeader("", { nav.pop() }, action = menu?.let { HeaderAction("dots_vertical", onClick = it) })
}

/** `.ahero`: the cover and three lines */
@Composable
private fun Hero(app: App, cover: String, seed: String, title: String, line1: String, line2: String) {
	Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
		Cover(app, cover, Modifier.size(130.dp), 18.dp, seed = seed, big = true)
		Column(Modifier.weight(1f)) {
			Text(title, color = Theme.colors.fg, style = Theme.text(20f, 700), maxLines = 3, overflow = TextOverflow.Ellipsis)
			if (line1.isNotEmpty()) Text(line1, Modifier.padding(top = 4.dp), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			if (line2.isNotEmpty()) Text(line2, Modifier.padding(top = 4.dp), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
		}
	}
}

/** `.prow`: Play, Shuffle and whether it is on the phone (tap: keep it there or let it go) */
@Composable
private fun PlayRow(app: App, songs: List<Song>, keep: Keep?) {
	val kept by app.repo.offline.kept.collectAsState()
	val keeps by app.repo.keeps.collectAsState()
	val busy by app.repo.offline.busy.collectAsState()
	Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
		Btn(tr("Play"), { app.player.play(songs.map { it.path }) }, Modifier.weight(1f), icon = "play", height = 46.dp, enabled = songs.isNotEmpty())
		Btn(tr("Shuffle"), { app.player.play(songs.map { it.path }, shuffle = true) }, Modifier.weight(1f), primary = false, icon = "shuffle_variant", height = 46.dp, enabled = songs.isNotEmpty())
		if (keep != null) {
			val on = keeps.any { it.kind == keep.kind && it.id == keep.id }
			val done = on && songs.all { it.path in kept }
			val loading = on && !done && songs.any { it.path in busy }
			Box(
				Modifier.size(46.dp).clip(CircleShape).background(Theme.colors.surface2).clickable {
					if (on) app.repo.unkeep(keep.kind, keep.id) else app.repo.keep(keep.kind, keep.id, keep.name)
				},
				contentAlignment = Alignment.Center,
			) {
				when {
					loading -> CircularProgressIndicator(Modifier.size(22.dp), color = Theme.colors.primary, strokeWidth = 2.5.dp)
					done -> Glyph("check_circle", 21f, Theme.colors.green)
					on -> Glyph("progress_download", 21f, Theme.colors.primary)
					else -> Glyph("download_circle_outline", 21f, Theme.colors.fg)
				}
			}
		}
	}
}

/** Screen 2: an album (own songs too) */
@Composable
fun AlbumScreen(app: App, nav: Nav, id: String) {
	val library by app.repo.library.collectAsState()
	val now by app.player.now.collectAsState()
	val album = library.albumById[id]
	val tint = pageTint(coverColor(app, album?.cover.orEmpty(), id))
	LazyColumn(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to tint, 0.45f to Theme.colors.bg)).padding(horizontal = 16.dp), contentPadding = PaddingValues(bottom = MINI)) {
		item { PageHead(nav, album?.let { { nav.sheet = Sheet.Song(it.songs.map { s -> s.path }, it.title) } }) }
		if (album == null) {
			item { EmptyState("album", tr("Album gone")) }
			return@LazyColumn
		}
		item {
			Hero(app, album.cover, album.id, album.title, if (album.own) tr("Own songs") else album.artist, albumLine(album))
			PlayRow(app, album.songs, Keep(if (album.own) Keep.Kind.Own else Keep.Kind.Album, album.id, album.title))
		}
		item {
			Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(6.dp)) {
				val multi = album.songs.map { it.disc }.distinct().size > 1
				album.songs.forEachIndexed { index, song ->
					val number = if (song.track > 0) (if (multi) "${song.disc}.${song.track}" else "${song.track}") else "${index + 1}"
					val sub = listOfNotNull(
						song.artist.takeIf { it.isNotEmpty() && it != album.artist && !album.own },
						tr("lyrics").takeIf { song.lrc || song.lines.isNotEmpty() },
					).joinToString(" · ").ifEmpty { null }
					Swipe({ app.player.add(listOf(song.path), next = true) }, { nav.sheet = Sheet.AddTo(listOf(song.path)) }) {
						TrackRow(number, song, song.path == now.path, sub, { app.player.play(album.songs.map { it.path }, index) }) {
							nav.sheet = Sheet.Song(listOf(song.path), song.title)
						}
					}
				}
			}
		}
	}
}

/** An artist: their albums, then every song of theirs */
@Composable
fun ArtistScreen(app: App, nav: Nav, name: String) {
	val library by app.repo.library.collectAsState()
	val now by app.player.now.collectAsState()
	val albums = library.albumsBy(name)
	val songs = library.byArtist(name)
	LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(bottom = MINI)) {
		item { PageHead(nav, null) }
		item {
			Hero(app, albums.firstOrNull()?.cover.orEmpty(), name, name, trn(albums.size, "%d album", "%d albums"), trn(songs.size, "%d song", "%d songs"))
			PlayRow(app, songs, null)
		}
		if (albums.isNotEmpty()) item { Label(tr("Albums")) }
		items(albums, key = { it.id }) { album ->
			CoverRow(app, album.cover, album.id, album.title, albumLine(album), onClick = { nav.push(Page.Album(album.id)) })
		}
		if (songs.isNotEmpty()) item { Label(tr("Songs")) }
		items(songs, key = { it.path }) { song ->
			SongRow(app, song, song.path == now.path, { app.player.play(songs.map { it.path }, songs.indexOf(song)) }, { nav.sheet = Sheet.Song(listOf(song.path), song.title) })
		}
	}
}

/** A playlist of the sync collection `music` (the PCs' ~/Music/Playlists) */
@Composable
fun PlaylistScreen(app: App, nav: Nav, id: String) {
	val library by app.repo.library.collectAsState()
	val lists by app.repo.playlists.collectAsState()
	val now by app.player.now.collectAsState()
	val list = lists.firstOrNull { it.id == id }
	LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(bottom = MINI)) {
		item { PageHead(nav, list?.let { { nav.sheet = Sheet.ListMenu(it.id) } }) }
		if (list == null) {
			item { EmptyState("playlist_remove", tr("Playlist gone")) }
			return@LazyColumn
		}
		val songs = list.songs.mapNotNull(library::song)
		item {
			val first = songs.firstOrNull()
			Hero(app, first?.let { library.albumOf(it)?.cover ?: it.path }.orEmpty(), list.id, list.name, tr("Playlist"),
				trn(list.songs.size, "%d song", "%d songs") + (songs.sumOf { it.duration }.takeIf { it > 0 }?.let { " · " + dev.pshell.music.data.Grouping.minutes(it) } ?: ""))
			PlayRow(app, songs, Keep(Keep.Kind.Playlist, list.id, list.name))
		}
		if (list.songs.isEmpty()) item { EmptyState("playlist_music", tr("No songs")) }
		itemsIndexed(list.songs, key = { index, path -> "$index$path" }) { index, path ->
			val song = library.song(path)
			if (song == null) CoverRow(app, "", path, dev.pshell.music.data.Grouping.titleOfName(path), tr("Not on the NAS"), onClick = {})
			else SongRow(app, song, song.path == now.path, { app.player.play(songs.map { it.path }, songs.indexOf(song).coerceAtLeast(0)) }, onLong = {
				nav.sheet = Sheet.Song(listOf(song.path), song.title, list.id, index)
			})
		}
	}
}
