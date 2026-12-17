package dev.pshell.nas.ui

import dev.pshell.lib.ui.tr
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Chevron
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.nas.App
import dev.pshell.nas.data.Entry
import dev.pshell.nas.data.Format
import dev.pshell.nas.data.Incoming
import dev.pshell.nas.data.Kinds
import dev.pshell.nas.data.Paths
import dev.pshell.nas.data.Plan
import dev.pshell.nas.data.Shared
import dev.pshell.nas.work.Uploads
import kotlinx.coroutines.launch
import java.io.File

/**
 * Screen 2: "Save 14 photos" – where to (last used, favourites, browse),
 * by date, rename, delete the originals, a new folder – then the upload
 * runs in the background (Activity, the upload widget).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShareSheet(app: App, uris: List<Uri>, onClose: (saved: Boolean) -> Unit) {
	val scope = rememberCoroutineScope()
	val prefs = app.repo.prefs
	var files by remember { mutableStateOf<List<Shared>?>(null) }
	LaunchedEffect(uris) { files = Incoming.describe(app, uris) }
	val list = files.orEmpty()
	val media = list.isNotEmpty() && list.all { Kinds.of(it.name) in setOf("image", "video") }
	val last = prefs.getString("share-last", null)
	var chosen by remember { mutableStateOf<String?>(null) }
	var folder by remember(files) { mutableStateOf(last ?: if (media) "/Phone photos" else "/Shelf") }
	var byDate by remember(files) { mutableStateOf(prefs.getBoolean("share-bydate", media)) }
	var rename by remember { mutableStateOf("") }
	var renaming by remember { mutableStateOf(false) }
	var deleting by remember { mutableStateOf(false) }
	var naming by remember { mutableStateOf(false) }
	var browsing by remember { mutableStateOf(false) }
	var saving by remember { mutableStateOf(false) }
	val favorites by app.repo.favorites.collectAsState()
	LaunchedEffect(Unit) { app.repo.refreshFiles() }
	val newest = list.maxOfOrNull { it.taken } ?: System.currentTimeMillis()
	val deletable = list.isNotEmpty() && list.all { it.media }

	Box(Modifier.fillMaxSize()) {
		// .scrim
		Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(remember { MutableInteractionSource() }, null) { if (!saving) onClose(false) })
		// .sheet
		Column(
			Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = 720.dp).clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
				.background(Theme.colors.surface).clickable(remember { MutableInteractionSource() }, null) {}.navigationBarsPadding()
				.padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 22.dp),
		) {
			Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 18.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Theme.colors.line))
			if (browsing) {
				FolderPicker(app, folder, onPick = { picked -> chosen = picked; folder = picked; browsing = false }, onBack = { browsing = false })
				return@Column
			}
			Text(tr("Save %s", Format.things(list.map { Kinds.of(it.name) })), color = Theme.colors.fg, style = Theme.text(20f, 700))
			// .thumbs
			Row(Modifier.padding(top = 12.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				val shown = if (list.size > 5) list.take(4) else list.take(5)
				for (file in shown) {
					Box(Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
						Glyph(Kinds.icon(Kinds.of(file.name)), 20f, Theme.colors.muted)
						if (Kinds.of(file.name) in setOf("image", "video")) AsyncImage(file.uri, null, imageLoader = app.images, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
					}
				}
				if (list.size > 5) Box(Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
					Text("+${list.size - 4}", color = Theme.colors.muted, style = Theme.text(13f, 600))
				}
			}
			// .dest
			Column(Modifier.padding(top = 4.dp, bottom = 12.dp).verticalScroll(rememberScrollState()).heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
				val seen = mutableSetOf<String>()
				chosen?.let { picked ->
					seen += picked
					Dest("folder_outline", Plan.shown(picked, byDate, newest), null, folder == picked) { folder = picked }
				}
				if (last != null && last !in seen) {
					seen += last
					Dest("history", Plan.shown(last, byDate, newest), tr("Last used"), folder == last) { folder = last }
				}
				for (favorite in favorites.filter { it.dir && it.path !in seen }.take(3)) {
					seen += favorite.path
					Dest("folder_star_outline", Paths.display(favorite.path), null, folder == favorite.path) { folder = favorite.path }
				}
				if (folder !in seen) Dest("folder_outline", Plan.shown(folder, byDate, newest), null, true) {}
				Dest("file_tree_outline", tr("Browse…"), null, false, chevron = true) { browsing = true }
			}
			// .opts
			FlowRow(Modifier.padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
				ToggleChip(tr("By date"), "calendar_month", byDate) { byDate = !byDate }
				ToggleChip(if (rename.isEmpty()) tr("Rename") else rename, "pencil_outline", rename.isNotEmpty()) { renaming = true }
				if (deletable) ToggleChip(tr("Delete originals"), "delete_outline", deleting) { deleting = !deleting }
				ToggleChip(tr("New folder"), "folder_plus_outline") { naming = true }
			}
			val size = list.sumOf { it.size.coerceAtLeast(0) }
			Btn(if (size > 0) tr("Save · %s", Format.size(size)) else tr("Save"), {
				val chosenFiles = files ?: return@Btn
				saving = true
				scope.launch {
					val kept = runCatching { Incoming.keep(app, chosenFiles, File(app.filesDir, "share")) }.getOrNull()
					if (kept == null) {
						saving = false
						return@launch
					}
					app.uploads.add(Plan.job(folder, kept, byDate, rename, deleting))
					Uploads.kick(app)
					prefs.edit().putString("share-last", folder).putBoolean("share-bydate", byDate).apply()
					onClose(true)
				}
			}, Modifier.fillMaxWidth(), icon = "cloud_upload_outline", height = 52.dp, size = 15f, enabled = files != null && !saving)
		}
	}

	if (renaming) NameDialog(tr("Rename"), rename, tr("Rename"), { renaming = false }) { name -> rename = name; renaming = false }
	if (naming) NameDialog(tr("New folder"), "", tr("Create"), { naming = false }) { name ->
		naming = false
		val path = Paths.join(folder, name)
		scope.launch {
			runCatching { app.nas.mkdir(path) }
			chosen = path
			folder = path
		}
	}
}

/** `.dest .li` */
@Composable
private fun Dest(icon: String, title: String, subtitle: String?, on: Boolean, chevron: Boolean = false, onClick: () -> Unit) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 9.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface3), contentAlignment = Alignment.Center) { Glyph(icon, 19f) }
		Column(Modifier.weight(1f)) {
			Text(title, color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			if (subtitle != null) Text(subtitle, color = Theme.colors.muted, style = Theme.text(12.5f))
		}
		if (on) Glyph("check", 20f, Theme.colors.primary)
		if (chevron) Chevron()
	}
}

/** Browse…: the NAS's folders; Choose takes the one shown. */
@Composable
private fun FolderPicker(app: App, start: String, onPick: (String) -> Unit, onBack: () -> Unit) {
	var path by remember { mutableStateOf(start) }
	var folders by remember(path) { mutableStateOf<List<Entry>?>(null) }
	LaunchedEffect(path) { folders = runCatching { app.nas.ls(path).filter { it.dir } }.getOrElse { if (path != "/") { path = "/"; null } else emptyList() } }
	Column {
		PageHead(Paths.display(path), onBack = { if (path == "/") onBack() else path = Paths.parent(path) })
		Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
			for (folder in folders.orEmpty()) {
				EntryRow(folder, Format.items(folder.items, folder.folders), { path = folder.path })
			}
		}
		Btn(tr("Choose"), { onPick(path) }, Modifier.fillMaxWidth().padding(top = 12.dp), height = 52.dp, size = 15f)
	}
}
