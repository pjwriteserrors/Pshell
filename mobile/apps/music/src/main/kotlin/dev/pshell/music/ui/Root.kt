package dev.pshell.music.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.AppAccent
import dev.pshell.lib.ui.Dock
import dev.pshell.lib.ui.DockItem
import dev.pshell.lib.ui.PshellTheme
import dev.pshell.lib.ui.SquircleShape
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.pointerInput
import dev.pshell.lib.ui.Theme
import dev.pshell.music.App
import dev.pshell.music.Shown
import dev.pshell.music.data.Found
import kotlinx.coroutines.delay

/** What the screens ask of the activity. */
interface Shell {
	fun openCore()
	fun recognize()
}

enum class Tab(val label: String, val icon: String) {
	Listen("Listen", "home_variant"),
	Library("Library", "bookshelf"),
	Recognize("Recognize", "ear_hearing"),
	Offline("Offline", "download_circle_outline"),
}

enum class Chip(val label: String, val icon: String? = null) { Albums("Albums"), Artists("Artists"), Playlists("Playlists"), Songs("Songs"), Own("Own", "feather") }

/** A screen over the tabs. */
sealed interface Page {
	data class Album(val id: String) : Page
	data class Artist(val name: String) : Page
	data class Playlist(val id: String) : Page
	data object Search : Page
	data object Now : Page
	data object Lyrics : Page
	data object Queue : Page
	data class FoundWords(val found: Found) : Page
}

/** A sheet over everything. */
sealed interface Sheet {
	data object PlayOn : Sheet
	data class Song(val paths: List<String>, val title: String, val playlist: String = "", val index: Int = -1, val now: Boolean = false) : Sheet
	data class AddTo(val paths: List<String>) : Sheet
	data class NewPlaylist(val paths: List<String>) : Sheet
	data class Rename(val id: String, val name: String) : Sheet
	data class ListMenu(val id: String) : Sheet
}

class Nav {
	var tab by mutableStateOf(Tab.Listen)
	var chip by mutableStateOf(Chip.Albums)
	val pages = mutableStateListOf<Page>()
	var sheet by mutableStateOf<Sheet?>(null)

	fun push(page: Page) {
		if (pages.lastOrNull() != page) pages += page
	}

	fun pop() {
		if (pages.isNotEmpty()) pages.removeAt(pages.lastIndex)
	}

	fun go(tab: Tab) {
		this.tab = tab
		pages.clear()
	}
}

@Composable
fun Root(app: App, shell: Shell, nav: Nav) {
	val palette by app.palette.collectAsState()
	PshellTheme(palette, AppAccent.Music) {
		Box(Modifier.fillMaxSize().background(Theme.colors.bg)) { Main(app, shell, nav) }
	}
}

@Composable
private fun Main(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val snackbar = remember { SnackbarHostState() }
	val message by repo.message.collectAsState()
	LaunchedEffect(message) {
		val text = message ?: return@LaunchedEffect
		repo.message.value = null
		snackbar.showSnackbar(text)
	}
	BackHandler(nav.sheet != null) { nav.sheet = null }
	BackHandler(nav.sheet == null && nav.pages.isNotEmpty()) { nav.pop() }
	BackHandler(nav.sheet == null && nav.pages.isEmpty() && nav.tab != Tab.Listen) { nav.go(Tab.Listen) }
	val page = nav.pages.lastOrNull()
	val full = page == Page.Now || page == Page.Lyrics || page is Page.FoundWords
	Box(Modifier.fillMaxSize()) {
		Column(Modifier.fillMaxSize()) {
			Box(Modifier.weight(1f).fillMaxWidth()) {
				Box(Modifier.fillMaxSize().then(if (full) Modifier else Modifier.statusBarsPadding()).then(if (page != null && !full) Modifier.navigationBarsPadding().imePadding() else Modifier)) {
					when (page) {
						is Page.Album -> AlbumScreen(app, nav, page.id)
						is Page.Artist -> ArtistScreen(app, nav, page.name)
						is Page.Playlist -> PlaylistScreen(app, nav, page.id)
						Page.Search -> SearchScreen(app, nav)
						Page.Now -> NowScreen(app, nav)
						Page.Lyrics -> LyricsScreen(app, nav)
						Page.Queue -> QueueScreen(app, nav)
						is Page.FoundWords -> FoundWordsScreen(app, nav, page.found)
						null -> when (nav.tab) {
							Tab.Listen -> ListenScreen(app, nav)
							Tab.Library -> LibraryScreen(app, nav)
							Tab.Recognize -> RecognizeScreen(app, shell, nav)
							Tab.Offline -> OfflineScreen(app, nav)
						}
					}
				}
				if (!full) MiniPlayer(app, nav, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (page == null) 92.dp else 14.dp))
				SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (full) 24.dp else 170.dp)) {
					Snackbar(it, containerColor = Theme.colors.surface3, contentColor = Theme.colors.fg, shape = RoundedCornerShape(16.dp))
				}
				if (page == null) Dock(Tab.entries.map { DockItem(it.icon, it.label) }, nav.tab.ordinal, { nav.go(Tab.entries[it]) }, Modifier.align(Alignment.BottomCenter))
			}
		}
		Sheets(app, nav)
	}
}

/** a clock that ticks while [on]: for positions that move */
@Composable
fun ticking(on: Boolean, every: Long = 250): Long {
	var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
	LaunchedEffect(on) {
		while (on) {
			now = System.currentTimeMillis()
			delay(every)
		}
		now = System.currentTimeMillis()
	}
	return now
}

/** `.mini`: what the phone or a PC plays, over the screen */
@Composable
private fun MiniPlayer(app: App, nav: Nav, modifier: Modifier) {
	val shown by app.shown.collectAsState()
	if (shown == Shown.Nothing) return
	val playing = app.playing(shown)
	ticking(playing, 500)
	val song = app.songOf(shown)
	val (title, sub, fraction) = when (val s = shown) {
		is Shown.Phone -> Triple(s.now.title.ifEmpty { song?.title.orEmpty() }, s.now.artist.ifEmpty { song?.artist.orEmpty() },
			if (s.now.durationMs > 0) app.player.positionMs().toFloat() / s.now.durationMs else 0f)
		is Shown.Pc -> Triple(s.play.title, listOf(s.play.artist, "on ${s.play.name}").filter { it.isNotEmpty() }.joinToString(" · "),
			if (s.play.length > 0) (s.play.positionNow() / s.play.length).toFloat() else 0f)
		Shown.Nothing -> Triple("", "", 0f)
	}
	val c = Theme.colors
	Box(
		modifier.padding(horizontal = 14.dp).fillMaxWidth().height(62.dp).shadow(12.dp, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp))
			.background(c.surface2.copy(alpha = 0.96f).compositeOver(c.bg)).clickable { nav.push(Page.Now) }
			.pointerInput(Unit) {
				// up: now playing; sideways: the next or the previous song
				var dx = 0f
				var dy = 0f
				detectDragGestures(onDragStart = { dx = 0f; dy = 0f }, onDragEnd = {
					when {
						dy < -60f && -dy > kotlin.math.abs(dx) -> nav.push(Page.Now)
						dx < -80f -> app.next()
						dx > 80f -> app.previous()
					}
				}) { change, drag -> change.consume(); dx += drag.x; dy += drag.y }
			},
	) {
		Row(Modifier.fillMaxSize().padding(start = 10.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			val cover = song?.let { app.repo.library.value.albumOf(it)?.cover ?: it.path }.orEmpty()
			Cover(app, cover, Modifier.size(42.dp), 12.dp, seed = song?.albumId ?: title)
			Column(Modifier.weight(1f)) {
				Text(title, color = c.fg, style = Theme.text(14f, 650), maxLines = 1, overflow = TextOverflow.Ellipsis)
				if (sub.isNotEmpty()) Text(sub, color = c.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			}
			Tap(if (playing) "pause" else "play", 26f, c.fg) { app.toggle() }
			Tap("skip_next", 26f, c.fg) { app.next() }
		}
		Box(Modifier.align(Alignment.BottomStart).padding(horizontal = 16.dp).fillMaxWidth(fraction.coerceIn(0f, 1f)).height(2.dp).clip(CircleShape).background(c.primary))
	}
}

/** `.sheet2` over a dimmed screen */
@Composable
fun SheetFrame(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
	Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss)) {
		Column(
			Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)).background(Theme.colors.surface)
				.clickable(remember { MutableInteractionSource() }, null) {}.navigationBarsPadding().padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 24.dp),
		) {
			Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Theme.colors.surface3))
			content()
		}
	}
}

@Composable
private fun Sheets(app: App, nav: Nav) {
	val sheet = nav.sheet
	AnimatedVisibility(sheet != null && sheet !is Sheet.NewPlaylist && sheet !is Sheet.Rename, enter = fadeIn() + slideInVertically { it / 3 }, exit = fadeOut() + slideOutVertically { it / 3 }) {
		val shown = remember { mutableStateOf(sheet) }
		if (sheet != null) shown.value = sheet
		when (val current = shown.value) {
			Sheet.PlayOn -> PlayOnSheet(app, nav)
			is Sheet.Song -> SongSheet(app, nav, current)
			is Sheet.AddTo -> AddToSheet(app, nav, current.paths)
			is Sheet.ListMenu -> ListMenuSheet(app, nav, current.id)
			else -> {}
		}
	}
	when (sheet) {
		is Sheet.NewPlaylist -> NameDialog("New playlist", "", { nav.sheet = null }) { name ->
			val id = app.repo.newPlaylist(name, sheet.paths)
			nav.sheet = null
			if (sheet.paths.isEmpty()) nav.push(Page.Playlist(id))
		}
		is Sheet.Rename -> NameDialog("Rename", sheet.name, { nav.sheet = null }) { name ->
			app.repo.rename(sheet.id, name)
			nav.sheet = null
		}
		else -> {}
	}
}

@Composable
private fun NameDialog(title: String, start: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
	var name by remember { mutableStateOf(start) }
	Ask(title, "Save", { onDone(name) }, onDismiss, enabled = name.isNotBlank()) {
		Field(name, { name = it }, "Name", onDone = { if (name.isNotBlank()) onDone(name) })
	}
}

@Composable
private fun SongSheet(app: App, nav: Nav, sheet: Sheet.Song) {
	val library = app.repo.library.value
	SheetFrame({ nav.sheet = null }) {
		Text(sheet.title, Modifier.padding(start = 6.dp, end = 6.dp, bottom = 8.dp), color = Theme.colors.fg, style = Theme.text(16f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
		Column(Modifier.verticalScroll(rememberScrollState())) {
			if (sheet.paths.isNotEmpty() && !sheet.now) {
				MenuRow("playlist_play", "Play next") {
					app.player.add(sheet.paths, next = true)
					nav.sheet = null
				}
				MenuRow("playlist_plus", "Add to queue") {
					app.player.add(sheet.paths, next = false)
					nav.sheet = null
				}
			}
			if (sheet.paths.isNotEmpty()) MenuRow("playlist_music", "Add to playlist") { nav.sheet = Sheet.AddTo(sheet.paths) }
			if (sheet.playlist.isNotEmpty() && sheet.index >= 0) MenuRow("playlist_remove", "Remove from playlist") {
				val list = app.repo.playlists.value.firstOrNull { it.id == sheet.playlist }
				if (list != null) app.repo.setSongs(list.id, list.songs.filterIndexed { i, _ -> i != sheet.index })
				nav.sheet = null
			}
			if (sheet.now && app.shown.value is dev.pshell.music.Shown.Phone) {
				val sleep = app.sleep.value
				if (sleep != null) MenuRow("sleep_off", "Sleep timer off") { app.sleepIn(null); nav.sheet = null }
				for (minutes in listOf(15, 30, 60)) MenuRow("sleep", "Sleep in $minutes min") { app.sleepIn(minutes); nav.sheet = null }
				MenuRow("timer_sand_complete", "Sleep at the end of the song") { app.sleepIn(0); nav.sheet = null }
			}
			val song = sheet.paths.singleOrNull()?.let(library::song)
			if (song != null && nav.pages.lastOrNull() !is Page.Album) MenuRow("album", "Go to album") {
				nav.sheet = null
				nav.push(Page.Album(song.albumId))
			}
			if (song != null && song.artist.isNotEmpty() && !song.isOwn) MenuRow("account_music_outline", "Go to artist") {
				nav.sheet = null
				nav.push(Page.Artist(dev.pshell.music.data.Grouping.artistOf(song)))
			}
		}
	}
}

@Composable
private fun AddToSheet(app: App, nav: Nav, paths: List<String>) {
	val lists by app.repo.playlists.collectAsState()
	SheetFrame({ nav.sheet = null }) {
		Text("Add to playlist", Modifier.padding(start = 6.dp, bottom = 8.dp), color = Theme.colors.fg, style = Theme.text(16f, 700))
		Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
			MenuRow("plus", "New playlist") { nav.sheet = Sheet.NewPlaylist(paths) }
			for (list in lists) MenuRow("playlist_music", list.name) {
				app.repo.addTo(list.id, paths)
				nav.sheet = null
			}
		}
	}
}

@Composable
private fun ListMenuSheet(app: App, nav: Nav, id: String) {
	val list = app.repo.playlists.collectAsState().value.firstOrNull { it.id == id }
	SheetFrame({ nav.sheet = null }) {
		Text(list?.name.orEmpty(), Modifier.padding(start = 6.dp, end = 6.dp, bottom = 8.dp), color = Theme.colors.fg, style = Theme.text(16f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
		if (list == null) return@SheetFrame
		MenuRow("playlist_play", "Play next") {
			app.player.add(list.songs, next = true)
			nav.sheet = null
		}
		MenuRow("pencil_outline", "Rename") { nav.sheet = Sheet.Rename(list.id, list.name) }
		MenuRow("delete_outline", "Delete", Theme.colors.red) {
			app.repo.deletePlaylist(list.id)
			nav.sheet = null
			if (nav.pages.lastOrNull() == Page.Playlist(list.id)) nav.pop()
		}
	}
}
