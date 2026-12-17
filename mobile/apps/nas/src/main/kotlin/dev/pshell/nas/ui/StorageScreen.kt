package dev.pshell.nas.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Chevron
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Palette
import dev.pshell.lib.ui.Theme
import dev.pshell.nas.App
import dev.pshell.nas.data.Du
import dev.pshell.nas.data.DupeGroup
import dev.pshell.nas.data.Entry
import dev.pshell.nas.data.Format
import dev.pshell.nas.data.Kinds
import dev.pshell.nas.data.Paths
import kotlinx.coroutines.launch

private fun legendColor(palette: Palette, label: String) = when (label) {
	"Videos" -> palette.blue
	"Photos" -> palette.pink
	"Backups" -> palette.amber
	"Music" -> palette.green
	else -> palette.muted
}

/** Screen 7: how full the disk is and with what; duplicates, links, offline, trash; the largest folders. */
@Composable
fun StorageScreen(app: App, nav: Nav) {
	val repo = app.repo
	val status by repo.status.collectAsState()
	val du by repo.storage.collectAsState()
	val dupes by repo.dupes.collectAsState()
	val shares by repo.shares.collectAsState()
	val trash by repo.trash.collectAsState()
	val context = androidx.compose.ui.platform.LocalContext.current
	LaunchedEffect(Unit) { repo.refreshStorage() }

	Body(onRefresh = { repo.refreshStorage() }) {
		TabHead(tr("Storage"))
		status?.disk?.let { disk ->
			Card {
				Text(buildAnnotatedString {
					append(Format.size(disk.used))
					withStyle(SpanStyle(color = Theme.colors.muted, fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Normal, letterSpacing = 0.sp)) { append(" " + tr("of %s", Format.size(disk.total))) }
				}, color = Theme.colors.fg, style = Theme.text(30f, 700, (-0.8).sp))
				val legend = Du.legend(du?.kinds.orEmpty())
				// .disk: the kinds as parts of the whole disk
				Row(Modifier.padding(top = 14.dp, bottom = 10.dp).fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
					val total = disk.total.coerceAtLeast(1).toFloat()
					for ((label, size) in legend) {
						val part = size / total
						if (part > 0.002f) Box(Modifier.fillMaxHeight().weight(part).background(legendColor(Theme.colors, label)))
					}
					val rest = 1f - legend.sumOf { it.second } / total
					if (rest > 0.002f) Spacer(Modifier.fillMaxHeight().weight(rest).background(Theme.colors.surface3))
				}
				legend.chunked(2).forEach { pair ->
					Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
						for ((label, size) in pair) {
							Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
								Box(Modifier.size(9.dp).clip(RoundedCornerShape(3.dp)).background(legendColor(Theme.colors, label)))
								Text(tr(label), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(12.5f))
								Text(Format.size(size), color = Theme.colors.fg, style = Theme.text(12.5f, 600))
							}
						}
						if (pair.size == 1) Spacer(Modifier.weight(1f))
					}
				}
			}
		} ?: Unreachable(app)
		val (extra, wasted) = DupeGroup.total(dupes.orEmpty())
		// two bento tiles, one action each
		Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			dev.pshell.lib.ui.KitCard(Modifier.weight(1f), onClick = { nav.push(Page.Dupes) }) {
				dev.pshell.lib.ui.Label(tr("Duplicates"), icon = "content_copy", color = Theme.colors.amber)
				dev.pshell.lib.ui.BigNumber(if (dupes == null) "–" else Format.size(wasted).substringBefore(' '), Modifier.padding(top = 10.dp), unit = if (dupes == null) null else Format.size(wasted).substringAfter(' ', ""), size = 28f)
				Text(if (dupes == null) "" else if (extra == 0) tr("None") else Format.count(extra, "file"), color = Theme.colors.muted, style = Theme.text(12.5f))
			}
			dev.pshell.lib.ui.KitCard(Modifier.weight(1f), onClick = { nav.push(Page.Trash) }) {
				dev.pshell.lib.ui.Label(tr("Trash"), icon = "delete_outline")
				val bytes = trash?.sumOf { it.size } ?: 0L
				dev.pshell.lib.ui.BigNumber(if (trash == null) "–" else Format.size(bytes).substringBefore(' '), Modifier.padding(top = 10.dp), unit = if (trash == null) null else Format.size(bytes).substringAfter(' ', ""), size = 28f)
				Text(trash?.let { Format.count(it.size, "file") }.orEmpty(), color = Theme.colors.muted, style = Theme.text(12.5f))
			}
		}
		Card(tight = true) {
			val now = System.currentTimeMillis() / 1000.0
			val active = shares.filter { it.active(now) }
			val uploads = active.count { it.kind == "upload" }
			Row2("link_variant", Theme.colors.blue, tr("Shared links"), onClick = { nav.push(Page.Shares) },
				lines = { Line2(listOf(tr("%d active", active.size - uploads), if (uploads > 0) Format.count(uploads, "upload link") else "").filter { it.isNotEmpty() }.joinToString(" · ")) }, end = { Chevron() })
		}
		du?.let { root ->
			val largest = Du.largest(root)
			if (largest.isNotEmpty()) {
				Label(tr("Largest folders"))
				Card(tight = true) {
					for ((folder, fraction) in largest) {
						Row2("folder_outline", Theme.colors.primary, Paths.display(folder.path), folder = true, onClick = { openInFiles(context, folder.path) },
							lines = { Prog(fraction, Format.size(folder.size)) })
					}
				}
			}
		}
		Card(tight = true, modifier = Modifier.padding(top = 12.dp)) {
			Row2("folder_outline", Theme.colors.primary, tr("Browse files"), onClick = { openInFiles(context) }, end = {
				Text(tr("Files"), color = Theme.colors.muted, style = Theme.text(13f))
				Chevron()
			})
		}
	}
}

/** Duplicates: each group, its copies; a copy goes to the trash. */
@Composable
fun DupesPage(app: App, nav: Nav) {
	val repo = app.repo
	val scope = rememberCoroutineScope()
	val dupes by repo.dupes.collectAsState()
	var deleting by remember { mutableStateOf<String?>(null) }
	Body(onRefresh = { repo.refreshStorage() }) {
		PageHead(tr("Duplicates"), nav::pop)
		for (group in dupes.orEmpty().take(200)) {
			Card(tight = true) {
				Text("${Format.count(group.paths.size, "copy", "copies")} · ${Format.size(group.each.takeIf { it > 0 } ?: group.size)}",
					Modifier.padding(start = 10.dp, top = 8.dp, bottom = 2.dp), color = Theme.colors.muted, style = Theme.text(12f, 600))
				for (path in group.paths) {
					val entry = Entry(path.substringAfterLast('/'), path, false, group.each, 0.0, "", Kinds.of(path), true, false)
					EntryRow(entry, Paths.display(Paths.parent(path)), { nav.push(Page.View(entry)) }) {
						EndIcon("delete_outline") { deleting = path }
					}
				}
			}
		}
	}
	deleting?.let { path ->
		Ask(tr("Delete %s?", path.substringAfterLast('/')), tr("Delete"), onConfirm = {
			deleting = null
			scope.launch {
				runCatching { app.nas.delete(listOf(path)) }.onFailure { repo.say(it.message ?: tr("Failed")) }
				repo.dupes.value = repo.dupes.value?.map { g -> g.copy(paths = g.paths - path, size = (g.size - g.each).coerceAtLeast(0)) }?.filter { it.paths.size > 1 }
			}
		}, onDismiss = { deleting = null })
	}
}

/** Shared links: what, where; a tap shares the link again, × ends it. */
@Composable
fun SharesPage(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val scope = rememberCoroutineScope()
	val shares by repo.shares.collectAsState()
	LaunchedEffect(Unit) { repo.refreshShares() }
	val now = System.currentTimeMillis() / 1000.0
	Body(onRefresh = { repo.refreshShares() }) {
		PageHead(tr("Shared links"), nav::pop)
		if (shares.isNotEmpty()) Card(tight = true) {
			for (share in shares) {
				val upload = share.kind == "upload"
				val title = if (upload) share.note.ifEmpty { tr("Upload link") } else share.paths.map { it.substringAfterLast('/') }.joinToString(", ")
				Row2(if (upload) "upload" else "link_variant", if (share.active(now)) Theme.colors.blue else Theme.colors.faint, title, onClick = { shell.shareText(share.url) }, lines = {
					Line2(listOf(
						if (share.downloads > 0) Format.count(share.downloads, "download") else "",
						when {
							!share.active(now) -> tr("Expired")
							share.expires != null && share.expires > 0 -> tr("until %s", Format.day(share.expires))
							else -> ""
						},
					).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { share.url })
				}, end = {
					EndIcon("close") { scope.launch { runCatching { app.nas.unshare(share.id) }; repo.refreshShares() } }
				})
			}
		}
	}
}

/** The NAS's trash: restore one, empty it. */
@Composable
fun TrashPage(app: App, nav: Nav) {
	val repo = app.repo
	val scope = rememberCoroutineScope()
	val trash by repo.trash.collectAsState()
	var emptying by remember { mutableStateOf(false) }
	LaunchedEffect(Unit) { repo.refreshStorage() }
	Body(onRefresh = { repo.refreshStorage() }) {
		PageHead(tr("Trash"), nav::pop, if (!trash.isNullOrEmpty()) dev.pshell.lib.ui.HeaderAction("delete_sweep_outline") { emptying = true } else null)
		trash?.takeIf { it.isNotEmpty() }?.let { list ->
			Card(tight = true) {
				for (item in list) {
					Row2(Kinds.icon(if (item.dir) "folder" else Kinds.of(item.name)), Theme.colors.muted, item.name, lines = {
						Line2(listOf(Paths.display(Paths.parent(item.path)), if (item.dir) "" else Format.size(item.size), Format.day(item.deleted)).filter { it.isNotEmpty() }.joinToString(" · "))
					}, end = {
						EndIcon("backup_restore", Theme.colors.primary) {
							scope.launch {
								runCatching { app.nas.restore(listOf(item.id)) }.onFailure { repo.say(it.message ?: tr("Failed")) }
								repo.trash.value = repo.trash.value?.filter { it.id != item.id }
							}
						}
					})
				}
			}
		}
	}
	if (emptying) Ask(tr("Empty the trash?"), tr("Empty"), onConfirm = {
		emptying = false
		scope.launch {
			runCatching { app.nas.emptyTrash() }.onFailure { repo.say(it.message ?: tr("Failed")) }
			repo.trash.value = emptyList()
		}
	}, onDismiss = { emptying = false })
}
