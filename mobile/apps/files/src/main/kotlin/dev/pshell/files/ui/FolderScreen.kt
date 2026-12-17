package dev.pshell.files.ui

import dev.pshell.lib.ui.tr
import dev.pshell.files.data.Layouts

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import dev.pshell.files.App
import dev.pshell.files.data.Entry
import dev.pshell.files.data.Format
import dev.pshell.files.data.Listing
import dev.pshell.files.data.Repo
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch

enum class Sort(val label: String) { Name("By name"), Date("Newest first"), Size("Largest first") }

/** Mockup screen 2: a folder (or a tag's files, a collection, a search) with thumbnails; a long press selects. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FolderScreen(app: App, shell: Shell, nav: Nav, page: Page) {
	val repo = app.repo
	val pcs by app.core.pcs.collectAsState()
	val library by repo.library.collectAsState()
	val pc = page.pc
	var listing by remember(page) { mutableStateOf<Listing?>(null) }
	var failed by remember(page) { mutableStateOf("") }
	var reload by remember(page) { mutableIntStateOf(0) }
	// grid or list per folder: pictures and videos as thumbnails, documents as a list, unless chosen
	val gridKey = "grid:" + when (page) { is Page.Folder -> page.path; else -> page::class.simpleName.orEmpty() }
	var chosenGrid by remember(page) { mutableStateOf(if (repo.prefs.contains(gridKey)) repo.prefs.getBoolean(gridKey, true) else null) }
	var sort by remember { mutableStateOf(Sort.entries.getOrElse(repo.prefs.getInt("sort", 0)) { Sort.Name }) }
	var selected by remember(page) { mutableStateOf(setOf<String>()) }
	LaunchedEffect(page, reload) {
		try {
			listing = when (page) {
				is Page.Folder -> repo.list(pc, page.path)
				is Page.Tagged -> repo.tagged(pc, page.tag)
				is Page.Collected -> repo.collection(pc, page.collection)
				is Page.Found -> repo.search(pc, page.path, page.query)
				is Page.View, Page.Settings, Page.Offline -> null
			}
			failed = ""
		} catch (error: Exception) {
			failed = repo.describe(error)
		}
	}
	// a change on the file sheet (rename, tag) shows at once
	val sheet = nav.sheet
	LaunchedEffect(sheet == null) { if (sheet == null && listing != null) reload++ }
	BackHandler(selected.isNotEmpty() && nav.sheet == null) { selected = emptySet() }
	val title = when (page) {
		is Page.Folder -> if (page.path == library?.home) tr("Home") else page.path.substringAfterLast('/').ifEmpty { "/" }
		is Page.Tagged -> page.tag.name
		is Page.Collected -> page.collection.name
		is Page.Found -> "“${page.query}”"
		is Page.View, Page.Settings, Page.Offline -> ""
	}
	val entries = listing?.entries.orEmpty()
	val folders = entries.filter { it.dir }
	val files = entries.filter { !it.dir }.let { list ->
		when (sort) {
			Sort.Name -> list
			Sort.Date -> list.sortedByDescending { it.mtime }
			Sort.Size -> list.sortedByDescending { it.size }
		}
	}
	val grid = chosenGrid ?: Layouts.media(files.map { it.kind })
	val chosen = entries.filter { it.path in selected }
	fun tap(entry: Entry) {
		if (selected.isNotEmpty()) selected = if (entry.path in selected) selected - entry.path else selected + entry.path
		else open(nav, pc, entry)
	}
	fun hold(entry: Entry) {
		selected = selected + entry.path
	}
	Column(Modifier.fillMaxSize()) {
		Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			IconBtn("chevron_left") { nav.pop() }
			Text(title, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(22f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
			IconBtn("sort") {
				sort = Sort.entries[(sort.ordinal + 1) % Sort.entries.size]
				repo.prefs.edit().putInt("sort", sort.ordinal).apply()
				repo.say(when (sort) { Sort.Name -> tr("By name"); Sort.Date -> tr("Newest first"); Sort.Size -> tr("Largest first") })
			}
			IconBtn(if (grid) "view_list" else "view_grid_outline") {
				chosenGrid = !grid
				repo.prefs.edit().putBoolean(gridKey, !grid).apply()
			}
		}
		if (page is Page.Folder) Crumb(if (pc == Repo.NAS) "nas" else pcs.firstOrNull { it.id == pc }?.let(::pcIcon) ?: "monitor", repo.name(pc), page.path, if (pc == Repo.NAS) "" else library?.home.orEmpty()) { nav.push(Page.Folder(pc, it)) }
		Box(Modifier.weight(1f)) {
			LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = if (selected.isEmpty()) 16.dp else 84.dp),
				horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
				if (failed.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Muted(failed, Modifier.padding(8.dp)) }
				else if (listing != null && entries.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Muted(tr("Empty"), Modifier.padding(8.dp)) }
				if (folders.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
					Card(tight = true, modifier = Modifier.padding(top = 0.dp)) {
						for (folder in folders) EntryRow(app, pc, folder, if (page is Page.Folder) "" else Format.short(folder.parent, library?.home.orEmpty()),
							star = folder.favorite, selected = folder.path in selected, onLongClick = { hold(folder) }) { tap(folder) }
					}
				}
				if (grid) items(files, key = { it.path }) { entry ->
					Thumb(app, pc, entry, entry.path in selected, Modifier.combinedClickable(onClick = { tap(entry) }, onLongClick = { hold(entry) }))
				} else if (files.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
					Card(tight = true) {
						for (entry in files) {
							val sub = listOf(Format.size(entry.size), Format.time(entry.mtime), if (page is Page.Folder) "" else Format.short(entry.parent, library?.home.orEmpty()))
								.filter { it.isNotEmpty() }.joinToString(" · ")
							EntryRow(app, pc, entry, sub, selected = entry.path in selected, onLongClick = { hold(entry) }) { tap(entry) }
						}
					}
				}
				if (listing?.more == true) item(span = { GridItemSpan(maxLineSpan) }) { Muted(tr("Only the first %d are shown", entries.size), Modifier.padding(8.dp)) }
			}
			if (selected.isNotEmpty()) SelBar(app, nav, pc, chosen, Modifier.align(Alignment.BottomCenter)) { selected = emptySet() }
		}
	}
}

/** `.crumb`: the PC, then the folders from the home (or the root) down. */
@Composable
private fun Crumb(icon: String, pcName: String, path: String, home: String, onGo: (String) -> Unit) {
	val below = home.isNotEmpty() && (path == home || path.startsWith("$home/"))
	val parts = (if (below) path.removePrefix(home) else path).split('/').filter { it.isNotEmpty() }
	Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 18.dp, end = 16.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		Glyph(icon, 15f, Theme.colors.muted)
		Text(pcName, color = Theme.colors.muted, style = Theme.text(13f))
		var at = if (below) home else ""
		if (below) {
			Glyph("chevron_right", 14f, Theme.colors.faint)
			val target = home
			Text(tr("Home"), Modifier.clip(RoundedCornerShape(6.dp)).combinedClickable(onClick = { if (target != path) onGo(target) }), color = if (parts.isEmpty()) Theme.colors.fg else Theme.colors.muted,
				style = Theme.text(13f, if (parts.isEmpty()) 700 else 400))
		}
		parts.forEachIndexed { index, part ->
			at = "$at/$part"
			val target = at
			Glyph("chevron_right", 14f, Theme.colors.faint)
			val last = index == parts.lastIndex
			Text(part, Modifier.clip(RoundedCornerShape(6.dp)).combinedClickable(onClick = { if (!last) onGo(target) }), color = if (last) Theme.colors.fg else Theme.colors.muted,
				style = Theme.text(13f, if (last) 700 else 400), maxLines = 1)
		}
	}
}

/** `.th3`: a square with the thumbnail (or the kind's icon), the name below on a shade. */
@Composable
private fun Thumb(app: App, pc: String, entry: Entry, selected: Boolean, modifier: Modifier) {
	val picture = if (entry.kind.thumbnailed) thumbOf(app, pc, entry) else null
	Box(
		Modifier.aspectRatio(1f).clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface)
			.then(if (selected) Modifier.border(2.5.dp, Theme.colors.primary, RoundedCornerShape(14.dp)) else Modifier).then(modifier),
		contentAlignment = Alignment.Center,
	) {
		if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
		else Glyph(entry.kind.icon, 30f, kindColor(entry.kind), Modifier.padding(bottom = 14.dp))
		Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)))).padding(horizontal = 7.dp, vertical = 5.dp)) {
			Text(entry.name, color = Color.White, style = Theme.text(10.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		if (selected) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp).clip(CircleShape).background(Theme.colors.primary), contentAlignment = Alignment.Center) {
			Glyph("check", 14f, Theme.colors.onPrimary)
		}
	}
}

/** `.selbar`: what is done with the selected files. */
@Composable
private fun SelBar(app: App, nav: Nav, pc: String, chosen: List<Entry>, modifier: Modifier, clear: () -> Unit) {
	Row(
		modifier.padding(horizontal = 12.dp, vertical = 10.dp).fillMaxWidth().height(58.dp).clip(RoundedCornerShape(29.dp)).background(Theme.colors.surface3).padding(start = 18.dp, end = 8.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		Text(tr("%d selected", chosen.size), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f, 700))
		IconBtn("cellphone_arrow_down") { Actions.toPhone(app, pc, chosen); clear() }
		if (pc == Repo.NAS) {
			IconBtn("delete_outline") {
				nav.confirm = Confirm(tr("Delete %d?", chosen.size), tr("Delete")) {
					app.scope.launch { runCatching { app.repo.nas.delete(chosen.map { it.path }) }.onFailure { app.repo.say(app.repo.describe(it)) } }
				}
				clear()
			}
			return@Row
		}
		IconBtn("tray_arrow_down") { Actions.shelf(app, nav, pc, chosen.map { it.path }); clear() }
		IconBtn("send_outline") { Actions.sendTo(app, nav, pc, chosen) }
		IconBtn("tag_outline") { Actions.tag(app, nav, pc, chosen) }
		IconBtn("dots_vertical") {
			nav.choose("", listOfNotNull(
				Choice("folder_multiple_outline", tr("Collection")) { Actions.collect(app, nav, pc, chosen) },
				chosen.singleOrNull()?.let { one -> Choice("monitor_screenshot", tr("Open on PC")) { Actions.openOnPc(app, pc, one) } },
				Choice("folder_eye_outline", tr("Show on PC")) { Actions.reveal(app, pc, chosen.first().path) },
				chosen.singleOrNull()?.let { one -> Choice("pencil_outline", tr("Rename")) { Actions.rename(app, nav, pc, one); clear() } },
				Choice("close", tr("Clear selection")) { clear() },
			))
		}
	}
}
