package dev.pshell.nas.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.unit.dp
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Theme
import dev.pshell.nas.App
import dev.pshell.nas.data.Entry
import dev.pshell.nas.data.Format
import dev.pshell.nas.data.Incoming
import dev.pshell.nas.data.Paths
import dev.pshell.nas.data.Plan
import dev.pshell.nas.data.json
import dev.pshell.nas.work.Uploads
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/** Screen 1 of docs/mockups/nas-app.html: recent files, the folder, Upload. */
@Composable
fun FilesScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val scope = rememberCoroutineScope()
	val path = nav.folder
	var entries by remember(path) { mutableStateOf(repo.cachedList(path)) }
	var failed by remember(path) { mutableStateOf(false) }
	val changed by app.nas.changed.collectAsState()
	val recent by repo.recent.collectAsState()
	val shares by repo.shares.collectAsState()
	val pinned by app.offline.pinned.collectAsState()
	var searching by remember { mutableStateOf(false) }
	var query by remember { mutableStateOf("") }
	var results by remember { mutableStateOf<List<Entry>?>(null) }
	var menu by remember { mutableStateOf(false) }
	var naming by remember { mutableStateOf(false) }
	var sheet by remember { mutableStateOf<Entry?>(null) }
	val shared = remember(shares) { shares.flatMap { it.paths }.toSet() }

	suspend fun load() {
		try {
			entries = repo.list(path)
			failed = false
		} catch (error: Exception) {
			failed = true
		}
	}
	LaunchedEffect(path, changed) { load() }
	LaunchedEffect(query) {
		if (query.isBlank()) {
			results = null
			return@LaunchedEffect
		}
		delay(300)
		results = runCatching { app.nas.search(query.trim(), limit = 100) }.getOrNull()
	}

	fun open(entry: Entry, among: List<Entry>) {
		if (entry.dir) nav.folder = entry.path else nav.push(Page.View(entry, among))
	}

	Box(Modifier.fillMaxSize()) {
		Body(onRefresh = { repo.refreshFiles(); load() }, bottom = 190) {
			if (searching) {
				Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					Field(query, { query = it }, "Search", Modifier.weight(1f), icon = "magnify")
					IconBtn("close") { searching = false; query = "" }
				}
				results?.let { list ->
					if (list.isNotEmpty()) Card(tight = true) {
						for (entry in list) EntryRow(entry, Paths.display(entry.parent), { open(entry, list) }, { sheet = entry })
					}
				}
				return@Body
			}
			TabHead("Files") {
				IconBtn("magnify") { searching = true }
				Box {
					IconBtn("dots_vertical") { menu = true }
					DropdownMenu(menu, { menu = false }, containerColor = Theme.colors.surface2) {
						DropdownMenuItem({ Text("New folder", color = Theme.colors.fg, style = Theme.text(14f)) }, { menu = false; naming = true })
					}
				}
			}
			if (recent.isNotEmpty()) {
				Text("Recent", Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp), color = Theme.colors.muted, style = Theme.text(12f, 600))
				Row(Modifier.fillMaxWidth().padding(bottom = 12.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					for (entry in recent.take(10)) {
						val seen = repo.seen(entry)
						val line = when {
							entry.type == "video" && seen != null && seen.fraction in 0.01..0.97 -> "${Format.percent(seen.fraction)} watched"
							else -> Format.day(entry.mtime)
						}
						RecentCard(entry, line) { open(entry, recent) }
					}
				}
			}
			Crumbs(path) { nav.folder = it }
			val list = entries
			when {
				list == null && failed -> Unreachable(app)
				list == null -> {}
				list.isEmpty() -> Text("Empty", Modifier.fillMaxWidth().padding(24.dp), color = Theme.colors.muted, style = Theme.text(14f))
				else -> Card(tight = true) {
					for (entry in list) {
						EntryRow(entry, Format.fileLine(entry), { open(entry, list) }, { sheet = entry }) {
							if (entry.path in pinned) Glyph("arrow_collapse_down", 15f, Theme.colors.green)
							if (entry.path in shared) Glyph("link_variant", 16f, Theme.colors.blue)
						}
					}
				}
			}
		}
		Fab("upload", "Upload", Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 16.dp)) {
			shell.pickFiles { uris ->
				if (uris.isEmpty()) return@pickFiles
				scope.launch {
					val files = Incoming.keep(app, Incoming.describe(app, uris), File(app.filesDir, "share"))
					app.uploads.add(Plan.job(path, files, byDate = false, rename = "", deleteOriginals = false))
					Uploads.kick(app)
				}
			}
		}
	}

	if (naming) NameDialog("New folder", "", "Create", { naming = false }) { name ->
		naming = false
		scope.launch { runCatching { app.nas.mkdir(Paths.join(path, name)) }.onFailure { repo.say(it.message ?: "Failed") } }
	}
	sheet?.let { entry -> EntrySheet(app, shell, entry, onOpen = { sheet = null; open(entry, entries.orEmpty()) }) { sheet = null } }
}

/** The NAS does not answer. */
@Composable
fun Unreachable(app: App) {
	val problem by app.nas.problem.collectAsState()
	Card {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			Glyph("nas", 22f, Theme.colors.muted)
			Text(problem.ifEmpty { "NAS not reachable" }, color = Theme.colors.fg, style = Theme.text(14f))
		}
	}
}

/** A name asked for: a new folder, a rename. */
@Composable
fun NameDialog(title: String, start: String, confirm: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
	var name by remember { mutableStateOf(start) }
	Ask(title, confirm, enabled = name.isNotBlank() && '/' !in name, onConfirm = { onDone(name.trim()) }, onDismiss = onDismiss) {
		Field(name, { name = it }, "Name", onDone = { if (name.isNotBlank() && '/' !in name) onDone(name.trim()) })
	}
}

/** What to do with a file or folder (a long press). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntrySheet(app: App, shell: Shell, entry: Entry, onOpen: () -> Unit, onDismiss: () -> Unit) {
	val scope = rememberCoroutineScope()
	val repo = app.repo
	val pinned by app.offline.pinned.collectAsState()
	var renaming by remember { mutableStateOf(false) }
	var deleting by remember { mutableStateOf(false) }
	// the sheet closes before the work is done: it runs in the app's scope
	fun later(block: suspend () -> Unit) {
		app.scope.launch {
			try {
				block()
			} catch (error: LinkError) {
				repo.say(error.message ?: "PC not reachable")
			} catch (error: Exception) {
				repo.say(error.message ?: "Failed")
			}
		}
	}
	ModalBottomSheet(onDismiss, containerColor = Theme.colors.surface) {
		Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp).navigationBarsPadding()) {
			EntryRow(entry, if (entry.dir) Paths.display(entry.path) else Format.fileLine(entry), onOpen)
			if (!entry.dir) {
				ListRow("download_outline", "Download", onClick = {
					onDismiss()
					later {
						dev.pshell.nas.work.Downloads.save(app, entry.path)
						repo.say("${entry.name} in Download/NAS")
					}
				})
				val kept = entry.path in pinned
				ListRow("arrow_collapse_down", if (kept) "Remove offline" else "Keep offline", iconColor = if (kept) Theme.colors.green else Theme.colors.fg, onClick = {
					onDismiss()
					if (kept) app.offline.unpin(entry.path) else later { app.offline.pin(entry.path, entry.size, entry.mtime.toLong()) }
				})
			}
			ListRow(if (entry.favorite) "star" else "star_outline", if (entry.favorite) "Unfavourite" else "Favourite", onClick = {
				onDismiss()
				later { app.nas.favorite(entry.path, !entry.favorite); repo.refreshFiles() }
			})
			ListRow("link_variant", "Share link", iconColor = Theme.colors.blue, onClick = {
				onDismiss()
				later {
					val url = app.nas.share(listOf(entry.path))
					repo.refreshShares()
					shell.shareText(url)
				}
			})
			if (!entry.dir) ListRow("share_variant_outline", "Open with", onClick = {
				onDismiss()
				later { shell.openWith(app.nas.local(entry.path, app.offline)) }
			})
			ListRow("monitor", "On PC", onClick = {
				onDismiss()
				later { app.core.call("", "nas", "open", json("path" to entry.path), timeoutSeconds = 20) }
			})
			ListRow("pencil_outline", "Rename", onClick = { renaming = true })
			ListRow("delete_outline", "Delete", iconColor = Theme.colors.red, onClick = { deleting = true })
		}
	}
	if (renaming) NameDialog("Rename", entry.name, "Rename", { renaming = false }) { name ->
		renaming = false
		onDismiss()
		later { app.nas.rename(entry.path, name) }
	}
	if (deleting) Ask("Delete ${entry.name}?", "Delete", onConfirm = {
		deleting = false
		onDismiss()
		later { app.nas.delete(listOf(entry.path)) }
	}, onDismiss = { deleting = false })
}
