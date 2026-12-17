package dev.pshell.messages.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.core.content.FileProvider
import dev.pshell.lib.nas.NasEntry
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.tr
import dev.pshell.messages.App
import dev.pshell.messages.data.Pick
import dev.pshell.messages.data.Sending
import dev.pshell.messages.data.Sizes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

// The attach sheet, the chips before sending and the bubble while it goes
// (docs/mockups/messages-attachments.html).

/** a picked file of the phone as a chip: its name, size and type */
fun pickOf(context: Context, uri: Uri): Pick? = runCatching {
	var name = uri.lastPathSegment?.substringAfterLast('/').orEmpty()
	var size = -1L
	context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
		if (cursor.moveToFirst()) {
			cursor.getString(0)?.let { name = it }
			if (!cursor.isNull(1)) size = cursor.getLong(1)
		}
	}
	if (size < 0) size = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
	Pick(name.ifEmpty { "file" }, size.coerceAtLeast(0), context.contentResolver.getType(uri).orEmpty(), uri.toString())
}.getOrNull()

/** the newest photos of the phone (empty without the right to see them) */
fun recentPhotos(context: Context, count: Int = 12): List<Pick> {
	if (!canSeePhotos(context)) return emptyList()
	val args = Bundle().apply {
		putStringArray(android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.Images.Media.DATE_ADDED))
		putInt(android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION, android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
		putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, count)
	}
	val projection = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.SIZE, MediaStore.Images.Media.MIME_TYPE)
	return runCatching {
		context.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, args, null)?.use { cursor ->
			buildList {
				while (cursor.moveToNext()) {
					val uri = android.content.ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cursor.getLong(0))
					add(Pick(cursor.getString(1) ?: "photo.jpg", cursor.getLong(2), cursor.getString(3) ?: "image/jpeg", uri.toString()))
				}
			}
		}.orEmpty()
	}.getOrDefault(emptyList())
}

private fun canSeePhotos(context: Context): Boolean {
	fun has(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
	return when {
		Build.VERSION.SDK_INT >= 34 -> has(Manifest.permission.READ_MEDIA_IMAGES) || has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
		Build.VERSION.SDK_INT >= 33 -> has(Manifest.permission.READ_MEDIA_IMAGES)
		else -> has(Manifest.permission.READ_EXTERNAL_STORAGE)
	}
}

private fun photoPermissions(): Array<String> = when {
	Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
	Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
	else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

/** a small picture of a phone's image (content:// or file://), null when it has none */
fun thumbnail(context: Context, uri: String, px: Int = 240): ImageBitmap? = runCatching {
	val parsed = Uri.parse(uri)
	val bitmap = if (parsed.scheme == "file") {
		val path = parsed.path ?: return null
		val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
		BitmapFactory.decodeFile(path, bounds)
		var sample = 1
		while (bounds.outWidth / (sample * 2) >= px && bounds.outHeight / (sample * 2) >= px) sample *= 2
		BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
	} else context.contentResolver.loadThumbnail(parsed, Size(px, px), null)
	bitmap?.asImageBitmap()
}.getOrNull()

@Composable
private fun rememberThumb(pick: Pick, px: Int = 240): ImageBitmap? {
	val context = LocalContext.current
	val thumb by produceState<ImageBitmap?>(null, pick.uri) {
		if (pick.image && pick.uri.isNotEmpty()) value = withContext(Dispatchers.IO) { thumbnail(context, pick.uri, px) }
	}
	return thumb
}

/** Mockup screen 1: Photos, Camera, Files, NAS and the last photos to tick. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachSheet(app: App, picks: List<Pick>, onPicks: (List<Pick>) -> Unit, onDismiss: () -> Unit) {
	val context = LocalContext.current
	val repo = app.repo
	var recent by remember { mutableStateOf<List<Pick>>(emptyList()) }
	var asked by remember { mutableStateOf(false) }
	var browsing by remember { mutableStateOf<String?>(null) }
	fun keep(uri: Uri) = runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
	fun add(more: List<Pick>) {
		if (more.isNotEmpty()) onPicks(dev.pshell.messages.data.Picks.add(picks, more))
	}

	val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
		recent = recentPhotos(context)
	}
	LaunchedEffect(Unit) {
		recent = withContext(Dispatchers.IO) { recentPhotos(context) }
		if (recent.isEmpty() && !canSeePhotos(context) && !repo.prefs.getBoolean("asked-photos", false) && !asked) {
			asked = true
			repo.prefs.edit().putBoolean("asked-photos", true).apply()
			permissions.launch(photoPermissions())
		}
	}
	val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
		uris.forEach(::keep)
		add(uris.mapNotNull { pickOf(context, it) })
		if (uris.isNotEmpty()) onDismiss()
	}
	var shot by remember { mutableStateOf<File?>(null) }
	val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
		val file = shot ?: return@rememberLauncherForActivityResult
		if (ok && file.length() > 0) {
			add(listOf(Pick(file.name, file.length(), "image/jpeg", Uri.fromFile(file).toString())))
			onDismiss()
		} else file.delete()
	}
	val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
		uris.forEach(::keep)
		add(uris.mapNotNull { pickOf(context, it) })
		if (uris.isNotEmpty()) onDismiss()
	}

	ModalBottomSheet(
		onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Theme.colors.surface,
		shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
	) {
		Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 26.dp).navigationBarsPadding()) {
			val path = browsing
			if (path != null) {
				NasBrowser(app, path, picks, { browsing = it }, { onPicks(dev.pshell.messages.data.Picks.toggle(picks, it)) }, onDismiss)
				return@Column
			}
			// `.srcs`
			Row(Modifier.fillMaxWidth()) {
				@Composable
				fun source(icon: String, label: String, run: () -> Unit) = Column(
					Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).clickable(onClick = run).padding(vertical = 4.dp),
					horizontalAlignment = Alignment.CenterHorizontally,
				) {
					Box(Modifier.size(54.dp).clip(RoundedCornerShape(18.dp)).background(Theme.colors.primarySoft), contentAlignment = Alignment.Center) {
						Glyph(icon, 24f, Theme.colors.primary)
					}
					Text(label, Modifier.padding(top = 6.dp), color = Theme.colors.muted, style = Theme.text(11.5f))
				}
				source("image_multiple_outline", tr("Photos")) {
					photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
				}
				source("camera_outline", tr("Camera")) {
					val dir = repo.outbox.camera.apply { mkdirs() }
					val file = File(dir, "IMG_${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))}.jpg")
					shot = file
					runCatching { camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", file)) }
						.onFailure { repo.say(tr("No camera app")) }
				}
				source("folder_outline", tr("Files")) { runCatching { files.launch(arrayOf("*/*")) } }
				source("nas", "NAS") { browsing = "/" }
			}
			// `.recent`: the last photos, a tick adds or takes away
			if (recent.isNotEmpty()) LazyRow(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				items(recent, key = { it.id }) { pick ->
					val on = dev.pshell.messages.data.Picks.has(picks, pick.id)
					Box(Modifier.size(78.dp).clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface3)
						.clickable { onPicks(dev.pshell.messages.data.Picks.toggle(picks, pick)) }) {
						val thumb = rememberThumb(pick, 200)
						if (thumb != null) Image(thumb, pick.name, Modifier.size(78.dp), contentScale = ContentScale.Crop)
						if (on) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(18.dp).clip(CircleShape).background(Theme.colors.primary),
							contentAlignment = Alignment.Center) { Glyph("check", 12f, Theme.colors.onPrimary) }
					}
				}
			}
		}
	}
}

/** The NAS in the sheet: folders open, files tick. */
@Composable
private fun NasBrowser(app: App, path: String, picks: List<Pick>, onPath: (String?) -> Unit, onToggle: (Pick) -> Unit, onDone: () -> Unit) {
	val entries = remember(path) { mutableStateListOf<NasEntry>() }
	var state by remember(path) { mutableStateOf("…") }
	LaunchedEffect(path) {
		state = try {
			val nas = app.repo.outbox.nas
			if (nas.resolve() == null) tr("The NAS is not reachable")
			else {
				entries.clear()
				entries.addAll(nas.ls(path).filterNot { it.name.startsWith(".") }.sortedWith(compareBy({ !it.dir }, { it.name.lowercase() })))
				if (entries.isEmpty()) tr("Empty") else ""
			}
		} catch (error: Exception) {
			error.message ?: tr("Failed")
		}
	}
	val ticked = picks.count { it.fromNas }
	Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		Box(Modifier.size(38.dp).clip(CircleShape).background(Theme.colors.surface2).clickable {
			onPath(if (path == "/") null else path.substringBeforeLast('/').ifEmpty { "/" })
		}, contentAlignment = Alignment.Center) { Glyph("chevron_left", 19f) }
		Text(if (path == "/") "NAS" else path.substringAfterLast('/'), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(17f, 700),
			maxLines = 1, overflow = TextOverflow.Ellipsis)
		if (ticked > 0) Btn(tr("Add %d", ticked), onDone, height = 38.dp, padding = 16.dp)
	}
	if (state.isNotEmpty()) Empty(state)
	LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
		items(entries, key = { it.path }) { entry ->
			val pick = Pick(entry.name, entry.size, "", nas = entry.path)
			val on = !entry.dir && dev.pshell.messages.data.Picks.has(picks, pick.id)
			Row(
				Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { if (entry.dir) onPath(entry.path) else onToggle(pick) }
					.padding(horizontal = 6.dp, vertical = 10.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
			) {
				Glyph(if (entry.dir) "folder_outline" else pick.icon, 20f, if (on) Theme.colors.primary else Theme.colors.muted)
				Text(entry.name, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
				if (!entry.dir) Text(Sizes.size(entry.size), color = Theme.colors.muted, style = Theme.text(12f))
				if (on) Glyph("check_circle", 18f, Theme.colors.primary)
			}
		}
	}
}

/** Mockup screen 2: `.chips-att`, a big one marked, and the line saying what goes as a link. */
@Composable
fun AttachChips(picks: List<Pick>, linked: List<Pick>, line: String, onRemove: (Pick) -> Unit) {
	LazyRow(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		items(picks, key = { it.id }) { pick ->
			val big = linked.any { it.id == pick.id }
			Box(
				Modifier.widthIn(max = 170.dp).clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface)
					.then(if (big) Modifier.border(1.5.dp, Theme.colors.amber, RoundedCornerShape(14.dp)) else Modifier),
			) {
				Row(Modifier.padding(start = 6.dp, top = 6.dp, bottom = 6.dp, end = 28.dp), verticalAlignment = Alignment.CenterVertically,
					horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					val thumb = rememberThumb(pick, 120)
					Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
						if (thumb != null) Image(thumb, pick.name, Modifier.size(40.dp), contentScale = ContentScale.Crop)
						else Glyph(pick.icon, 20f, Theme.colors.primary)
					}
					Column {
						Text(pick.name, Modifier.widthIn(max = 96.dp), color = Theme.colors.fg, style = Theme.text(12f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
						Text(Sizes.size(pick.size) + if (pick.fromNas) " · NAS" else "", color = Theme.colors.muted, style = Theme.text(11f), maxLines = 1)
					}
				}
				Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(18.dp).clip(CircleShape).background(Theme.colors.surface3).clickable { onRemove(pick) },
					contentAlignment = Alignment.Center) { Glyph("close", 12f, Theme.colors.muted) }
			}
		}
	}
	if (line.isNotEmpty()) Row(Modifier.padding(start = 6.dp, end = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Glyph("link_variant", 15f, Theme.colors.muted)
		val name = linked.singleOrNull()?.name
		if (name != null) {
			Text(name, Modifier.widthIn(max = 150.dp), color = Theme.colors.amber, style = Theme.text(12f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Text(line.removePrefix(name).trim(), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		} else Text(line, color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
	}
}

/** Mockup screen 3: the mail on its way, its files, the upload and what it waits for. */
@Composable
fun SendingBubble(entry: Sending, done: Long?, onRetry: () -> Unit, onRemove: () -> Unit) {
	var menu by remember { mutableStateOf(false) }
	Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
		Box {
			Column(
				Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp))
					.background(Theme.colors.primarySoft).clickable(enabled = entry.state == Sending.FAILED || entry.state == Sending.WAITING) { menu = true }
					.padding(horizontal = 13.dp, vertical = 10.dp),
			) {
				if (entry.text.isNotBlank()) Text(entry.text.trim(), color = Theme.colors.fg, style = Theme.text(13.5f).copy(lineHeight = 1.45.em))
				for (pick in entry.picks.filter { it.image && !it.fromNas && it.id !in entry.linked }) {
					val thumb = rememberThumb(pick, 480)
					Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(110.dp).clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface3)) {
						if (thumb != null) Image(thumb, pick.name, Modifier.fillMaxWidth().height(110.dp), contentScale = ContentScale.Crop)
					}
				}
				val rows = entry.picks.filter { !(it.image && !it.fromNas && it.id !in entry.linked) }
				if (rows.isNotEmpty()) Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
					for (pick in rows) {
						val link = pick.id in entry.linked
						Row(
							Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Theme.colors.fg.copy(alpha = 0.07f)).padding(horizontal = 8.dp, vertical = 6.dp),
							verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
						) {
							Glyph(if (link) "link_variant" else pick.icon, 18f, Theme.colors.primary)
							Text(pick.name, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
							Text(if (link) tr("NAS link") else Sizes.size(pick.size), color = Theme.colors.muted, style = Theme.text(11f))
						}
					}
				}
				if (entry.state == Sending.SENDING && entry.total > 0) {
					val share = ((done ?: entry.doneBefore).toFloat() / entry.total).coerceIn(0f, 1f)
					Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp)).background(Theme.colors.surface3)) {
						Box(Modifier.fillMaxWidth(share).height(4.dp).background(Theme.colors.primary))
					}
				}
			}
			androidx.compose.material3.DropdownMenu(menu, { menu = false }, containerColor = Theme.colors.surface2) {
				if (entry.state == Sending.FAILED) androidx.compose.material3.DropdownMenuItem({ Text(tr("Try again"), color = Theme.colors.fg, style = Theme.text(14f)) },
					{ menu = false; onRetry() }, leadingIcon = { Glyph("refresh", 18f, Theme.colors.muted) })
				androidx.compose.material3.DropdownMenuItem({ Text(tr("Don't send"), color = Theme.colors.fg, style = Theme.text(14f)) },
					{ menu = false; onRemove() }, leadingIcon = { Glyph("delete_outline", 18f, Theme.colors.muted) })
			}
		}
		val said = when (entry.state) {
			Sending.SENDING -> Sizes.progress(done ?: entry.doneBefore, entry.total)
			Sending.WAITING -> tr("Waiting for a PC")
			Sending.FAILED -> tr("Not sent · %s", entry.error)
			else -> tr("Sent")
		}
		Text(said, Modifier.padding(top = 4.dp, end = 4.dp), color = if (entry.state == Sending.FAILED) Theme.colors.red else Theme.colors.muted,
			style = Theme.text(11f), maxLines = 2, overflow = TextOverflow.Ellipsis)
	}
}
