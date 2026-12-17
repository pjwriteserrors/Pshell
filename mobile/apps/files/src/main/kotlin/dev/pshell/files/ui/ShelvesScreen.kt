package dev.pshell.files.ui

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.pshell.files.App
import dev.pshell.files.data.Entry
import dev.pshell.files.data.Kind
import dev.pshell.files.data.Repo
import dev.pshell.files.data.Shelf
import dev.pshell.files.data.ShelfItem
import dev.pshell.files.data.idArg
import dev.pshell.files.data.obj
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Sub
import dev.pshell.lib.ui.Theme

/** Mockup screen 6: the shelves (one tray for every device, through sync), what lies on them, the closed ones. */
@Composable
fun ShelvesScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val pcs by app.core.pcs.collectAsState()
	val selected by repo.selected.collectAsState()
	val shelves by repo.shelves.collectAsState()
	val pc = Repo.choose(if (selected == Repo.PHONE || selected == Repo.NAS) "" else selected, pcs)
	Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
		dev.pshell.lib.ui.PageHeader(tr("Shelves"), actions = if (pc != null && shelves.closed.isNotEmpty()) listOf(dev.pshell.lib.ui.HeaderAction("history") {
			nav.choose(tr("Closed"), shelves.closed.map { closed ->
				Choice("tray", closed.name, trn(closed.count, "%d item", "%d items")) { repo.act(pc.id, "shelves", "reopen", obj("id" to idArg(closed.id))) }
			})
		}) else emptyList())
		when {
			pc == null -> Muted(tr("No PC yet"), Modifier.padding(8.dp))
			!pc.linked -> Muted("${pc.name} · ${Repo.offline(pc)}", Modifier.padding(8.dp))
		}
		val id = pc?.id.orEmpty()
		shelves.open.forEachIndexed { index, shelf -> ShelfCard(app, shell, nav, id, shelf, first = index == 0) }
		if (pc != null && pc.linked && shelves.open.isEmpty()) ShelfCard(app, shell, nav, id, Shelf("", tr("Shelf"), emptyList()), first = true)
		if (shelves.closed.isNotEmpty()) {
			Label(tr("Closed"))
			Card(tight = true) {
				for (closed in shelves.closed.take(3)) ListRow("tray", closed.name, subtitle = { Sub(trn(closed.count, "%d item", "%d items")) }) {
					Pill(tr("Reopen")) { repo.act(id, "shelves", "reopen", obj("id" to idArg(closed.id))) }
				}
			}
		}
		Gap(120)
	}
}

/** `.shelf`: its head (to the phone, more) and its items as tiles. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShelfCard(app: App, shell: Shell, nav: Nav, pc: String, shelf: Shelf, first: Boolean) {
	val repo = app.repo
	var expanded by remember(shelf.id) { mutableStateOf(first) }
	val files = shelf.items.filter { it.kind == "file" }
	Column(Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(14.dp)) {
		Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Glyph("tray_full", 18f, if (first) Theme.colors.primary else Theme.colors.muted)
			Text(shelf.name, color = Theme.colors.fg, style = Theme.text(15f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Text(trn(shelf.items.size, "%d item", "%d items"), Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(12.5f))
			if (files.isNotEmpty()) Ctl("cellphone_arrow_down") { Actions.toPhone(app, pc, files.map { Entry(it.label, it.path, false, it.size) }) }
			if (shelf.id.isNotEmpty()) Ctl("dots_vertical") {
				nav.choose(shelf.name, listOf(
					Choice("upload", tr("Add from phone")) { add(app, shell, pc, shelf) },
					Choice("content_paste", tr("PC clipboard")) { repo.act(pc, "shelves", "clipboard") },
					Choice("monitor_screenshot", tr("Show on PC")) { repo.act(pc, "shelves", "locate", obj("id" to idArg(shelf.id))) },
					Choice("close", tr("Close")) { repo.act(pc, "shelves", "close", obj("id" to idArg(shelf.id))) },
				))
			}
		}
		BoxWithConstraints {
			val tile = (maxWidth - 16.dp) / 3
			val shown = if (expanded) shelf.items else shelf.items.take(3)
			FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
				for (item in shown) ItemTile(app, shell, nav, pc, shelf, item, tile)
				if (!expanded && shelf.items.size > 3) Tile(tile, onClick = { expanded = true }) {
					Text("+${shelf.items.size - 3}", color = Theme.colors.muted, style = Theme.text(16f, 700))
				}
				if (expanded) Tile(tile, dashed = true, onClick = { add(app, shell, pc, shelf) }) {
					Glyph("plus", 20f, Theme.colors.muted)
					Text(tr("Add"), color = Theme.colors.muted, style = Theme.text(11.5f))
				}
			}
		}
	}
}

/** Files of the phone onto this shelf (uploaded into the PC's downloads, then laid on it). */
private fun add(app: App, shell: Shell, pc: String, shelf: Shelf) {
	val target = app.core.pcs.value.firstOrNull { it.id == pc } ?: return app.repo.say(tr("No PC is connected"))
	shell.pickFiles { files -> app.repo.upload(target, files, shelf = shelf.id.ifEmpty { "new" }, to = shelf.name) }
}

/** `.it`: a picture, a file, a text or a link. */
@Composable
private fun ItemTile(app: App, shell: Shell, nav: Nav, pc: String, shelf: Shelf, item: ShelfItem, size: Dp) {
	val repo = app.repo
	var picture by remember(item.image) { mutableStateOf<ImageBitmap?>(null) }
	if (item.image.startsWith("/blob/")) LaunchedEffect(item.image) { picture = app.thumbs.blob(pc, item.image, "${shelf.id}/${item.id}/${item.path}") }
	val entry = Entry(item.label, item.path, false, item.size)
	fun menu() = nav.choose(item.label, listOfNotNull(
		if (item.kind == "file") Choice("eye_outline", tr("View")) { nav.push(Page.View(pc, entry, emptyList())) } else null,
		if (item.kind == "file") Choice("cellphone_arrow_down", tr("To phone")) { Actions.toPhone(app, pc, listOf(entry)) } else null,
		if (item.kind == "file") Choice("monitor_screenshot", tr("Open on PC")) { Actions.openOnPc(app, pc, entry) } else null,
		if (item.kind == "link") Choice("open_in_new", tr("Open")) { shell.openUrl(item.url) } else null,
		if (item.kind != "file") Choice("content_copy", tr("Copy")) { shell.copy(item.url.ifEmpty { item.text }); repo.say(tr("Copied")) } else null,
		Choice("close", tr("Take off the shelf")) { repo.act(pc, "shelves", "remove", obj("id" to idArg(shelf.id), "item" to idArg(item.id))) },
	))
	Tile(size, onClick = {
		when (item.kind) {
			"file" -> if (Kind.of(item.label, "") in setOf(Kind.Image, Kind.Video, Kind.Audio, Kind.Pdf)) nav.push(Page.View(pc, entry, emptyList())) else menu()
			"link" -> shell.openUrl(item.url)
			else -> menu()
		}
	}, onLongClick = { menu() }) {
		val image = picture
		when {
			image != null -> Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
			item.kind == "text" -> Text(item.text, Modifier.padding(8.dp), color = Theme.colors.fg, style = Theme.text(11.5f), maxLines = 4, overflow = TextOverflow.Ellipsis)
			else -> {
				val kind = if (item.kind == "link") null else Kind.of(item.label, "")
				Glyph(kind?.icon ?: "link_variant", 22f, if (kind == null) Theme.colors.blue else kindColor(kind))
				Text(item.label, Modifier.padding(horizontal = 6.dp), color = Theme.colors.fg, style = Theme.text(11f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			}
		}
	}
}

@Composable
private fun Tile(size: Dp, dashed: Boolean = false, onClick: () -> Unit, onLongClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
	Column(
		Modifier.width(size).height(size * 0.8f).clip(RoundedCornerShape(16.dp))
			.then(if (dashed) Modifier.border(1.5.dp, Theme.colors.line, RoundedCornerShape(16.dp)) else Modifier.background(Theme.colors.surface2))
			.combinedClickable(onClick = onClick, onLongClick = onLongClick),
		horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
	) { content() }
}
