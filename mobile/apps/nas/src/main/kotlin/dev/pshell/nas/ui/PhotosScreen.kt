package dev.pshell.nas.ui

import dev.pshell.lib.ui.tr
import androidx.compose.ui.unit.sp

import androidx.compose.foundation.layout.width

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.pshell.lib.viewer.PendingImage
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.nas.App
import dev.pshell.nas.data.Format
import dev.pshell.nas.data.Paths
import dev.pshell.nas.data.Person
import dev.pshell.nas.data.Photo
import dev.pshell.nas.data.Place
import dev.pshell.nas.data.Timeline
import dev.pshell.nas.data.YearAgo
import dev.pshell.nas.work.CameraBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.YearMonth

internal enum class Mode(val label: String, val icon: String?) {
	All("All", null), People("People", "face_man_outline"), Places("Places", "map_outline"), Albums("Albums", null), Videos("Videos", null)
}

/** Screen 3: search by meaning, people, places, albums, videos; "A year ago"; the months. */
/**
 * What the Photos tab shows, kept in [Nav]: a photo, a person or a place
 * opened over it and closed again finds the tab as it was – the same chip,
 * the photos loaded so far and the place scrolled to.
 */
internal class PhotosState {
	var mode by mutableStateOf(Mode.All)
	var query by mutableStateOf("")
	var photos by mutableStateOf<List<Photo>>(emptyList())
	var end by mutableStateOf(false)
	var loading by mutableStateOf(false)
	var found by mutableStateOf<List<Photo>?>(null)
	/** the query [found] answers */
	var foundFor = ""
	var people by mutableStateOf<List<Person>>(emptyList())
	var places by mutableStateOf<List<Place>>(emptyList())
	var videos by mutableStateOf<List<Photo>?>(null)
	var waiting by mutableStateOf<Map<YearMonth, Int>>(emptyMap())
	var started = false
	/** one scroll position per chip */
	val grids = Mode.entries.associateWith { LazyGridState() }
}

@Composable
fun PhotosScreen(app: App, nav: Nav) {
	val repo = app.repo
	val scope = rememberCoroutineScope()
	val state = nav.photos
	var mode by state::mode
	var query by state::query
	var photos by state::photos
	var end by state::end
	var loading by state::loading
	var found by state::found
	var people by state::people
	var places by state::places
	var videos by state::videos
	var waiting by state::waiting
	val memory by repo.yearAgo.collectAsState()
	val grid = state.grids.getValue(mode)

	suspend fun more() {
		if (loading || end) return
		loading = true
		val before = photos.lastOrNull()?.taken
		val next = runCatching { app.nas.photos(before = before, limit = 400) }.getOrNull()
		if (next != null) {
			photos = photos + next
			end = next.size < 400
		}
		loading = false
	}
	LaunchedEffect(Unit) {
		if (state.started) return@LaunchedEffect
		state.started = true
		more()
		if (memory?.day != java.time.LocalDate.now().minusYears(1)) repo.refreshYearAgo()
		waiting = withContext(Dispatchers.IO) { CameraBackup.waitingByMonth(app) }
		// the faces and places row above the timeline
		if (people.isEmpty()) runCatching { app.nas.people() }.getOrNull()?.let { people = it }
		if (places.isEmpty()) runCatching { app.nas.places() }.getOrNull()?.let { places = it }
	}
	LaunchedEffect(mode) {
		when (mode) {
			Mode.People -> if (people.isEmpty()) runCatching { app.nas.people() }.getOrNull()?.let { people = it }
			Mode.Places -> if (places.isEmpty()) runCatching { app.nas.places() }.getOrNull()?.let { places = it }
			Mode.Videos -> if (videos == null) videos = runCatching { app.nas.search(".", kind = "video", limit = 500).sortedByDescending { it.mtime } }.getOrNull()
				?.map { Photo(it.path, it.mtime.toLong(), "", "", emptyList(), 0, 0) }
			else -> {}
		}
	}
	LaunchedEffect(query) {
		val text = query.trim()
		if (text.isEmpty()) {
			found = null
			state.foundFor = ""
			return@LaunchedEffect
		}
		if (text == state.foundFor && found != null) return@LaunchedEffect      // back from a photo of the results
		delay(450)
		if (people.isEmpty()) runCatching { app.nas.people() }.getOrNull()?.let { people = it }
		if (places.isEmpty()) runCatching { app.nas.places() }.getOrNull()?.let { places = it }
		val person = people.firstOrNull { it.name.isNotEmpty() && it.name.equals(text, ignoreCase = true) }
		val place = places.firstOrNull { it.place.equals(text, ignoreCase = true) }
		found = runCatching {
			when {
				person != null -> app.nas.photos(person = person.id, limit = 1000)
				place != null -> app.nas.photos(place = place.place, limit = 1000)
				else -> app.nas.search(text, kind = "image", semantic = true, limit = 200).map { Photo(it.path, it.mtime.toLong(), "", "", emptyList(), 0, 0) }
			}
		}.getOrDefault(emptyList())
		state.foundFor = text
	}
	val nearEnd by remember(grid) { derivedStateOf { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it > grid.layoutInfo.totalItemsCount - 30 } == true } }
	LaunchedEffect(nearEnd) { if (nearEnd && mode == Mode.All && found == null) more() }

	fun show(list: List<Photo>, photo: Photo) {
		val entries = list.map(Timeline::entry)
		nav.push(Page.View(Timeline.entry(photo), entries.filter { it.type == "image" }))
	}

	LazyVerticalGrid(
		GridCells.Fixed(4), Modifier.fillMaxSize(), grid, PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 120.dp),
		verticalArrangement = Arrangement.spacedBy(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp),
	) {
		full {
			Column {
				TabHead(tr("Photos"), listOf(dev.pshell.lib.ui.HeaderAction("cog_outline") { nav.push(Page.Settings) }))
				Field(query, { query = it }, tr("Dog on the beach, Anna, Hamburg…"), Modifier.padding(top = 8.dp, bottom = 14.dp), icon = "image_search_outline")
				Row(Modifier.fillMaxWidth().padding(bottom = 12.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					for (each in Mode.entries) ToggleChip(tr(each.label), each.icon, each == mode) { mode = each; query = "" }
				}
			}
		}
		val results = found
		when {
			results != null -> photoCells(results) { show(results, it) }
			mode == Mode.All -> {
				memory?.let { m ->
					full { Memory(app, m) { nav.push(Page.Photos(tr("A year ago"), m.photos)) } }
				}
				if (people.any { it.cover.isNotEmpty() } || places.isNotEmpty()) full {
					PeopleRow(app, people.filter { it.cover.isNotEmpty() }.take(12), places.size, onPlaces = { mode = Mode.Places }) { person ->
						scope.launch { runCatching { app.nas.photos(person = person.id, limit = 2000) }.getOrNull()?.let { nav.push(Page.Photos(person.name.ifEmpty { Format.count(person.count, "photo") }, it)) } }
					}
				}
				for ((month, list) in Timeline.months(photos)) {
					full { MonthLabel(month, list.size, waiting[month], CameraBackup.on(app)) }
					photoCells(list) { show(photos, it) }
				}
			}
			mode == Mode.People -> people.forEach { person ->
				item {
					PersonCell(app, person) {
						scope.launch { runCatching { app.nas.photos(person = person.id, limit = 2000) }.getOrNull()?.let { nav.push(Page.Photos(person.name.ifEmpty { Format.count(person.count, "photo") }, it)) } }
					}
				}
			}
			mode == Mode.Places -> places.forEach { place ->
				full {
					Row2("map_marker_outline", Theme.colors.fg, place.place, onClick = {
						scope.launch { runCatching { app.nas.photos(place = place.place, limit = 2000) }.getOrNull()?.let { nav.push(Page.Photos(place.place, it)) } }
					}, lines = { Line2(listOf(Format.count(place.count, "photo"), place.country).filter { it.isNotEmpty() }.joinToString(" · ")) })
				}
			}
			mode == Mode.Albums -> Timeline.albums(photos).forEach { (folder, list) ->
				full {
					Row2("folder_outline", Theme.colors.primary, folder.substringAfterLast('/'), folder = true, onClick = { nav.push(Page.Photos(folder.substringAfterLast('/'), list)) },
						lines = { Line2("${Paths.display(Paths.parent(folder))} · ${Format.count(list.size, "photo")}") })
				}
			}
			mode == Mode.Videos -> videos?.let { list ->
				photoCells(list) { video -> nav.push(Page.View(Timeline.entry(video).copy(kind = "video"))) }
			}
		}
	}
}

private fun LazyGridScope.full(content: @Composable () -> Unit) = item(span = { GridItemSpan(maxLineSpan) }) { content() }

private fun LazyGridScope.photoCells(list: List<Photo>, onClick: (Photo) -> Unit) = items(list, key = { "p" + it.path }) { photo ->
	PhotoTile(photo.path, photo.video) { onClick(photo) }
}

/** `.mem`: a year ago */
@Composable
private fun Memory(app: App, memory: YearAgo, onClick: () -> Unit) {
	Box(Modifier.fillMaxWidth().padding(bottom = 14.dp).height(230.dp).clip(RoundedCornerShape(30.dp)).background(Brush.linearGradient(listOf(Color(0xFFC98A4A), Color(0xFF3B2614)))).clickable(onClick = onClick)) {
		memory.photos.firstOrNull()?.let { PendingImage(app.nas.thumbUrl(it.path, 1024), app.images, Modifier.fillMaxSize()) }
		Column(Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 14.dp)) {
			val shadow = Shadow(Color.Black.copy(alpha = 0.6f), blurRadius = 12f)
			Text(tr("A year ago"), color = Color.White, style = Theme.text(26f, 750, (-0.6).sp).copy(shadow = shadow))
			Text(YearAgo.line(memory), color = Color.White.copy(alpha = 0.9f), style = Theme.text(12.5f).copy(shadow = shadow), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
	}
}

/** `.month-l`: the month, and whether the phone's pictures of it are all on the NAS */
@Composable
private fun MonthLabel(month: YearMonth, count: Int, waiting: Int?, camera: Boolean) {
	Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
		Text(Format.month(month), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(13f, 600))
		when {
			camera && waiting == 0 -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
				Glyph("cloud_upload_outline", 13f, Theme.colors.green)
				Text(tr("all saved"), color = Theme.colors.muted, style = Theme.text(12f))
			}
			camera && waiting != null -> Text(tr("%d to save", waiting), color = Theme.colors.muted, style = Theme.text(12f))
			else -> Text(count.toString(), color = Theme.colors.muted, style = Theme.text(12f))
		}
	}
}

/** People as round faces above the timeline, Places as a tile at the end */
@Composable
private fun PeopleRow(app: App, people: List<Person>, places: Int, onPlaces: () -> Unit, onPerson: (Person) -> Unit) {
	Row(Modifier.fillMaxWidth().padding(bottom = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
		for (person in people) Column(Modifier.width(64.dp).clickable { onPerson(person) }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
			Box(Modifier.size(60.dp).clip(dev.pshell.lib.ui.CookieShape).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
				PendingImage(app.nas.thumbUrl(person.cover), app.images, Modifier.fillMaxSize())
			}
			Text(person.name.ifEmpty { person.count.toString() }, color = if (person.name.isEmpty()) Theme.colors.muted else Theme.colors.fg, style = Theme.text(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		if (places > 0) Column(Modifier.width(64.dp).clickable(onClick = onPlaces), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
			Box(Modifier.size(60.dp).clip(dev.pshell.lib.ui.SquircleShape).background(Theme.colors.primary.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
				Glyph("map_outline", 26f, Theme.colors.primary)
			}
			Text(tr("Places"), color = Theme.colors.fg, style = Theme.text(11.5f), maxLines = 1)
		}
	}
}

@Composable
private fun PersonCell(app: App, person: Person, onClick: () -> Unit) {
	Column(Modifier.padding(vertical = 6.dp).clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
		Box(Modifier.size(64.dp).clip(CircleShape).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
			Glyph("face_man_outline", 26f, Theme.colors.muted)
			if (person.cover.isNotEmpty()) PendingImage(app.nas.thumbUrl(person.cover), app.images, Modifier.fillMaxSize())
		}
		Text(person.name.ifEmpty { person.count.toString() }, color = if (person.name.isEmpty()) Theme.colors.muted else Theme.colors.fg, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
	}
}

/** Pictures of a person, a place, an album or a year ago. */
@Composable
fun PhotoGridPage(app: App, nav: Nav, page: Page.Photos) {
	LazyVerticalGrid(
		GridCells.Fixed(4), Modifier.fillMaxSize(), nav.gridOf(page), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
		verticalArrangement = Arrangement.spacedBy(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp),
	) {
		full { PageHead(page.title, nav::pop) }
		for ((month, list) in Timeline.months(page.photos)) {
			full { MonthLabel(month, list.size, null, false) }
			photoCells(list) { photo ->
				val entries = page.photos.map(Timeline::entry)
				nav.push(Page.View(Timeline.entry(photo), entries.filter { it.type == "image" }))
			}
		}
	}
}
