package dev.pshell.files.ui

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.files.App
import dev.pshell.files.data.Entry
import dev.pshell.files.data.Format
import dev.pshell.files.data.Move
import dev.pshell.files.data.Repo
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Sub
import dev.pshell.lib.ui.Theme

/** Mockup screen 1: the PC chooser, places, favorites, tags, collections, recent. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FilesScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val pcs by app.core.pcs.collectAsState()
	val selected by repo.selected.collectAsState()
	val library by repo.library.collectAsState()
	val pc = Repo.choose(selected, pcs)
	var searching by remember { mutableStateOf(false) }
	var query by remember { mutableStateOf("") }
	val nas = selected == Repo.NAS
	Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
		val actions = buildList {
			if (selected != Repo.PHONE && (pc != null || nas)) add(dev.pshell.lib.ui.HeaderAction(if (searching) "close" else "magnify") { searching = !searching })
			add(dev.pshell.lib.ui.HeaderAction("cog_outline") { nav.push(Page.Settings) })
		}
		dev.pshell.lib.ui.PageHeader(tr("Files"), actions = actions)
		if (searching && selected != Repo.PHONE && (pc != null || nas)) {
			Field(query, { query = it }, tr("Search %s", if (nas) "NAS" else pc!!.name), Modifier.padding(bottom = 14.dp), icon = "magnify", onDone = {
				if (query.isNotBlank()) nav.push(if (nas) Page.Found(Repo.NAS, "/", query.trim()) else Page.Found(pc!!.id, library?.home.orEmpty(), query.trim()))
			})
		}
		PcChips(pcs, selected, phone = true, nas = true) { searching = false; repo.select(it) }
		when {
			selected == Repo.PHONE -> PhoneFiles(app, shell, nav)
			nas -> NasFiles(app, shell, nav)
			pc == null -> Muted(tr("No PC yet"), Modifier.padding(8.dp))
			!pc.linked -> Muted("${pc.name} · ${Repo.offline(pc)}", Modifier.padding(8.dp))
			library == null -> Unit
			else -> Home(app, nav, pc.id, library!!)
		}
		Gap(120)
	}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Home(app: App, nav: Nav, pc: String, library: dev.pshell.files.data.Library) {
	// `.places`: two a row
	// places as a bento: Downloads (the most used) solid in the accent
	library.places.chunked(2).forEach { row ->
		Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			for (place in row) {
				val main = place.name.equals("Downloads", ignoreCase = true)
				Column(
					Modifier.weight(1f).height(96.dp).clip(RoundedCornerShape(24.dp)).background(if (main) Theme.colors.primary else Theme.colors.surface).clickable { nav.push(Page.Folder(pc, place.path)) }
						.padding(14.dp),
					verticalArrangement = Arrangement.SpaceBetween,
				) {
					Glyph(place.icon, 24f, if (main) Theme.colors.onPrimary else Theme.colors.primary)
					Text(place.name, color = if (main) Theme.colors.onPrimary else Theme.colors.fg, style = Theme.text(15f, 650), maxLines = 1, overflow = TextOverflow.Ellipsis)
				}
			}
			if (row.size == 1) Row(Modifier.weight(1f)) {}
		}
	}
	if (library.favorites.isNotEmpty()) {
		Label(tr("Favorites"))
		Card(tight = true) {
			for (entry in library.favorites) EntryRow(app, pc, entry, Format.short(entry.parent, library.home), star = true) { open(nav, pc, entry) }
		}
	}
	if (library.tags.isNotEmpty()) {
		Label(tr("Tags"))
		FlowRow(Modifier.padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
			for (tag in library.tags) Pill(tag.name, dot = tagColor(tag.color), count = tag.count.toString()) { nav.push(Page.Tagged(pc, tag)) }
		}
	}
	if (library.collections.isNotEmpty()) {
		Label(tr("Collections"))
		FlowRow(Modifier.padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
			for (collection in library.collections) Pill(collection.name, icon = "folder_multiple_outline") { nav.push(Page.Collected(pc, collection)) }
		}
	}
	if (library.recent.isNotEmpty()) {
		Label(tr("Recent"))
		Card(tight = true) {
			for (entry in library.recent.take(8)) {
				val sub = listOf(if (entry.at > 0) tr("Opened %s", Format.time(entry.at)) else "", if (entry.size > 0) Format.size(entry.size) else "").filter { it.isNotEmpty() }.joinToString(" · ")
				EntryRow(app, pc, entry, sub) { open(nav, pc, entry) }
			}
		}
	}
}

/** A folder opens, a file shows its sheet. */
fun open(nav: Nav, pc: String, entry: Entry) {
	if (entry.dir) nav.push(Page.Folder(pc, entry.path)) else nav.sheet = Sheet.File(pc, entry)
}

/** `.li.fi`: a file or folder with its icon (or thumbnail), a second line, a star for a favorite. */
@Composable
fun EntryRow(app: App, pc: String, entry: Entry, sub: String, star: Boolean = false, selected: Boolean = false, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
	ListRow(
		entry.kind.icon, entry.name, iconColor = kindColor(entry.kind),
		modifier = if (selected) Modifier.clip(RoundedCornerShape(18.dp)).background(Theme.colors.primarySoft) else Modifier,
		subtitle = if (sub.isNotEmpty()) ({ Sub(sub) }) else null, onClick = onClick, onLongClick = onLongClick,
		end = {
			if (star) Glyph("star", 18f, Theme.colors.amber)
			if (selected) Glyph("check_circle", 20f, Theme.colors.primary)
		},
	)
}

/** The Phone chip: what came to the phone from the PCs, and files of the phone to send. */
@Composable
private fun PhoneFiles(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val recent by repo.transfers.recent.collectAsState()
	val came = recent.filter { it.to == "Phone" && it.state == Move.DONE && it.uri.isNotEmpty() }
	OfflineRow(app, nav)
	Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Btn(tr("Send files"), { shell.pickFiles { files -> sendTarget(app, files, nav) } }, icon = "upload", primary = false)
	}
	if (came.isNotEmpty()) {
		Label(tr("From the PCs"))
		Card(tight = true) {
			for (move in came) ListRow(move.kind.icon, labelName(move.label), iconColor = kindColor(move.kind), subtitle = { Sub("${placeName(move.from)} · ${Format.time(move.at)}") },
				onClick = { shell.openUri(move.uri, move.label) })
		}
	}
}

/** NAS files kept on the phone. */
@Composable
private fun OfflineRow(app: App, nav: Nav) {
	val pinned by app.repo.offline.pinned.collectAsState()
	Card(tight = true) {
		ListRow("arrow_collapse_down", tr("Offline on this phone"), subtitle = { Sub(listOf(trn(pinned.size, "%d file", "%d files"), if (pinned.isEmpty()) "" else Format.size(pinned.values.sumOf { it.size })).filter { it.isNotEmpty() }.joinToString(" · ")) },
			onClick = { nav.push(Page.Offline) }, end = { dev.pshell.lib.ui.Chevron() })
	}
}

/** The NAS chip: its top folders, what is kept offline, a link to the NAS app for photos and backups. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NasFiles(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	var top by remember { mutableStateOf<List<Entry>?>(null) }
	var failed by remember { mutableStateOf("") }
	val changed by repo.nas.changed.collectAsState()
	androidx.compose.runtime.LaunchedEffect(changed) {
		try {
			top = repo.nas.ls("/")
			failed = ""
		} catch (error: Exception) {
			failed = repo.describe(error)
		}
	}
	val folders = top.orEmpty().filter { it.dir }
	val files = top.orEmpty().filter { !it.dir }
	folders.chunked(2).forEach { row ->
		Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			for (folder in row) {
				Column(
					Modifier.weight(1f).height(96.dp).clip(RoundedCornerShape(24.dp)).background(Theme.colors.surface).clickable { nav.push(Page.Folder(Repo.NAS, folder.path)) }.padding(14.dp),
					verticalArrangement = Arrangement.SpaceBetween,
				) {
					Glyph("folder_outline", 24f, Theme.colors.primary)
					Text(folder.name, color = Theme.colors.fg, style = Theme.text(15f, 650), maxLines = 1, overflow = TextOverflow.Ellipsis)
				}
			}
			if (row.size == 1) Row(Modifier.weight(1f)) {}
		}
	}
	if (files.isNotEmpty()) Card(tight = true) {
		for (entry in files) EntryRow(app, Repo.NAS, entry, Format.size(entry.size)) { open(nav, Repo.NAS, entry) }
	}
	if (top == null && failed.isNotEmpty()) Muted(failed, Modifier.padding(8.dp))
	OfflineRow(app, nav)
	Card(tight = true) {
		ListRow("image_multiple_outline", tr("Photos & backups"), onClick = { shell.openApp("dev.pshell.nas") }, end = {
			Text("NAS", color = Theme.colors.muted, style = Theme.text(13f))
			dev.pshell.lib.ui.Chevron()
		})
	}
}

/** Files of the phone: where to on which PC – its downloads, a shelf. */
fun sendTarget(app: App, files: List<dev.pshell.files.data.Outgoing>, nav: Nav? = null) {
	if (files.isEmpty()) return
	val repo = app.repo
	val pcs = repo.core.pcs.value.filter { it.linked }
	if (pcs.isEmpty()) {
		files.forEach { runCatching { it.input.close() } }
		return repo.say(tr("No PC is connected"))
	}
	val choices = pcs.flatMap { pc ->
		listOf(
			Choice(pcIcon(pc), tr("%s · Downloads", pc.name)) { repo.upload(pc, files) },
			Choice("tray_arrow_down", tr("%s · Shelf", pc.name)) {
				repo.upload(pc, files, shelf = repo.shelves.value.open.firstOrNull()?.id ?: "new", to = "Shelf")
			},
		)
	}
	if (nav == null || choices.size == 1) return choices.first().run()
	nav.choose(tr("Send to"), choices)
}
