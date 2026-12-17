package dev.pshell.files.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.files.App
import dev.pshell.files.data.Entry
import dev.pshell.files.data.Format
import dev.pshell.files.data.Repo
import kotlinx.coroutines.launch
import dev.pshell.lib.core.get
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme

/** Mockup screen 3: a file – view, to the phone, open or show on the PC, shelf, send, share, rename, tags. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColumnScope.FileSheet(app: App, shell: Shell, nav: Nav, pc: String, start: Entry) {
	val library by app.repo.library.collectAsState()
	var entry by remember(start) { mutableStateOf(start) }
	var size by remember(start) { mutableStateOf("") }
	LaunchedEffect(start.path) {
		val info = app.repo.info(pc, start.path)
		val width = info["width"].long
		val height = info["height"].long
		val duration = info["duration"].num ?: 0.0
		size = when {
			width > 0 && height > 0 -> "$width × $height"
			duration > 0 -> Format.eta(duration)
			else -> ""
		}
	}
	// `.prev`: the picture, its size in the corner
	val picture = if (entry.kind.thumbnailed) thumbOf(app, pc, entry) else null
	Box(Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface2).clickable { view(nav, pc, entry) }, contentAlignment = Alignment.Center) {
		if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
		else Glyph(entry.kind.icon, 54f, kindColor(entry.kind))
		if (size.isNotEmpty()) Text(size, Modifier.align(Alignment.BottomEnd).padding(10.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 9.dp, vertical = 3.dp),
			color = Color.White, style = Theme.text(11.5f))
	}
	Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
		Text(entry.name, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(17f, 700), maxLines = 2, overflow = TextOverflow.Ellipsis)
	}
	Text(
		listOf(Format.size(entry.size), Format.time(entry.mtime), Format.short(entry.parent, library?.home.orEmpty())).filter { it.isNotEmpty() }.joinToString(" · "),
		Modifier.padding(top = 3.dp, bottom = 12.dp), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis,
	)
	val pinned by app.repo.offline.pinned.collectAsState()
	val actions = if (pc == Repo.NAS) nasActions(app, shell, nav, entry, entry.path in pinned) else listOf<Triple<String, String, () -> Unit>>(
		Triple("eye_outline", tr("View")) { view(nav, pc, entry) },
		Triple("cellphone_arrow_down", tr("To phone")) { nav.sheet = null; Actions.toPhone(app, pc, listOf(entry)) },
		Triple("monitor_screenshot", tr("Open on PC")) { Actions.openOnPc(app, pc, entry) },
		Triple("folder_eye_outline", tr("Show")) { Actions.reveal(app, pc, entry.path) },
		Triple("tray_arrow_down", tr("Shelf")) { nav.sheet = null; Actions.shelf(app, nav, pc, listOf(entry.path)) },
		Triple("send_outline", tr("Send to")) { Actions.sendTo(app, nav, pc, listOf(entry)) },
		Triple("share_variant_outline", tr("Share")) { nav.sheet = null; Actions.share(app, shell, pc, entry) },
		Triple("pencil_outline", tr("Rename")) {
			nav.sheet = null
			Actions.rename(app, nav, pc, entry) { path -> entry = entry.copy(path = path, name = path.substringAfterLast('/')) }
		},
	)
	// `.grid4`
	for (row in actions.chunked(4)) {
		Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			for ((icon, label, run) in row) {
				val primary = icon == "eye_outline"
				Column(
					Modifier.weight(1f).height(70.dp).clip(RoundedCornerShape(18.dp)).background(if (primary) Theme.colors.primary else Theme.colors.surface2).clickable(onClick = run),
					horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
				) {
					Glyph(icon, 21f, if (primary) Theme.colors.onPrimary else Theme.colors.fg)
					Text(label, color = if (primary) Theme.colors.onPrimary else Theme.colors.fg, style = Theme.text(11.5f, if (primary) 600 else 400), maxLines = 1)
				}
			}
		}
	}
	if (pc == Repo.NAS) return
	val tags = library?.tags.orEmpty()
	val collections = library?.collections.orEmpty()
	FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
		for (id in entry.tags) tags.firstOrNull { it.id == id }?.let { tag -> Pill(tag.name, dot = tagColor(tag.color)) { Actions.tag(app, nav, pc, listOf(entry)) } }
		for (id in entry.collections) collections.firstOrNull { it.id == id }?.let { collection -> Pill(collection.name, icon = "folder_multiple_outline") { Actions.collect(app, nav, pc, listOf(entry)) } }
		Pill(tr("Tag"), icon = "plus") { Actions.tag(app, nav, pc, listOf(entry)) }
		Pill(tr("Collection"), icon = "plus") { Actions.collect(app, nav, pc, listOf(entry)) }
	}
}

/** A NAS file: view, to the phone, offline, a share link, share, on the PC, rename, delete. */
private fun nasActions(app: App, shell: Shell, nav: Nav, entry: Entry, kept: Boolean): List<Triple<String, String, () -> Unit>> {
	val repo = app.repo
	fun later(block: suspend () -> Unit) {
		nav.sheet = null
		app.scope.launch {
			try {
				block()
			} catch (error: Exception) {
				repo.say(repo.describe(error))
			}
		}
	}
	return listOf(
		Triple("eye_outline", tr("View")) { view(nav, Repo.NAS, entry) },
		Triple("cellphone_arrow_down", tr("To phone")) { nav.sheet = null; Actions.toPhone(app, Repo.NAS, listOf(entry)) },
		Triple("arrow_collapse_down", if (kept) tr("Remove offline") else tr("Keep offline")) {
			if (kept) { nav.sheet = null; repo.offline.unpin(entry.path) } else later { repo.offline.pin(entry.path, entry.size, entry.mtime / 1000) }
		},
		Triple("link_variant", tr("Share link")) { later { shell.shareText(repo.nas.share(listOf(entry.path))) } },
		Triple("share_variant_outline", tr("Share")) { later { shell.share(repo.cached(Repo.NAS, entry), entry.name) } },
		Triple("monitor", tr("On PC")) { later { repo.core.call("", "nas", "open", dev.pshell.files.nas.json("path" to entry.path), timeoutSeconds = 20) } },
		Triple("pencil_outline", tr("Rename")) {
			nav.sheet = null
			nav.ask = Asking(tr("Rename"), entry.name, tr("Rename"), tr("Name")) { name ->
				if (name.isNotBlank() && '/' !in name) app.scope.launch { runCatching { repo.nas.rename(entry.path, name.trim()) }.onFailure { repo.say(repo.describe(it)) } }
			}
		},
		Triple("delete_outline", tr("Delete")) { nav.sheet = null; nav.confirm = Confirm(tr("Delete %s?", entry.name), tr("Delete")) { later { repo.nas.delete(listOf(entry.path)) } } },
	)
}

/** The file in its viewer; the pictures of the folder around it when the screen has them. */
private fun view(nav: Nav, pc: String, entry: Entry) {
	nav.sheet = null
	nav.push(Page.View(pc, entry, emptyList()))
}
