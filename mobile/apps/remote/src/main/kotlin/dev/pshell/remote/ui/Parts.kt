package dev.pshell.remote.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.remote.App
import dev.pshell.remote.data.Pc

/** `.body`: a scrolling column with the mockup's padding. */
@Composable
fun Body(content: @Composable ColumnScope.() -> Unit) {
	Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 16.dp)), content = content)
}

/** `.chip`, lit when [on] (`.chip.on`) */
@Composable
fun Pill(text: String, on: Boolean = false, icon: String? = null, height: Int = 28, onClick: (() -> Unit)? = null) {
	val click = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
	val fg = if (on) Theme.colors.onPrimary else Theme.colors.fg
	Row(
		Modifier.height((height + 4).dp).clip(RoundedCornerShape(12.dp)).background(if (on) Theme.colors.primary else Theme.colors.surface2).then(click).padding(horizontal = 13.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		if (icon != null) Glyph(icon, 16f, fg)
		Text(text, color = fg, style = Theme.text(if (height > 30) 13.5f else 12.5f, if (on) 650 else 550), maxLines = 1)
	}
}

/** `.pcsw`: the PCs to pick from, and what sits at the end. */
@Composable
fun PcSwitch(app: App, end: @Composable RowScope.() -> Unit = {}) {
	val pcs by app.remote.pcs.collectAsState()
	val pc by app.remote.pc.collectAsState()
	Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			for (each in pcs) Pill(each.name, each.id == pc?.id, pcIcon(each), 34) { app.remote.choose(each.id) }
		}
		end()
	}
}

fun pcIcon(pc: Pc?) = if (pc?.kind == "laptop") "laptop" else "monitor"

/** A sheet from below in the app's colours (`.sheet`). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
	ModalBottomSheet(
		onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Theme.colors.surface,
		shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
	) {
		Column(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, bottom = 30.dp).navigationBarsPadding(), content = content)
	}
}

/** `.sheet h3` */
@Composable
fun SheetTitle(text: String) {
	Text(text, Modifier.padding(bottom = 14.dp), color = Theme.colors.fg, style = Theme.text(20f, 700, (-0.3).sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** A page over the tabs: back, the title, what is at the end. */
@Composable
fun PageHead(title: String, onBack: () -> Unit, back: String = "chevron_left", trailing: @Composable RowScope.() -> Unit = {}) {
	Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		dev.pshell.lib.ui.IconBtn(back, onBack)
		Text(title, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(22f, 700, (-0.5).sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
		trailing()
	}
}

/** A slider in the app's colours (volume, brightness), set when let go and while dragging at most every so often. */
@Composable
fun Level(value: Float, modifier: Modifier = Modifier, seek: Boolean = false, onChange: (Float) -> Unit) {
	var shown by remember { mutableStateOf(value) }
	var dragging by remember { mutableStateOf(false) }
	LaunchedEffect(value) { if (!dragging) shown = value }
	if (seek) {
		Slider(
			shown, { shown = it; dragging = true; onChange(it) }, modifier.height(28.dp),
			onValueChangeFinished = { dragging = false; onChange(shown) },
			colors = SliderDefaults.colors(thumbColor = Theme.colors.primary, activeTrackColor = Theme.colors.primary, inactiveTrackColor = Theme.colors.surface3),
		)
		return
	}
	// a big fill bar: drag (or tap) anywhere on it
	androidx.compose.foundation.layout.BoxWithConstraints(
		modifier.height(44.dp).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface3)
			.pointerInput(Unit) {
				detectTapGestures { offset -> shown = (offset.x / size.width).coerceIn(0f, 1f); onChange(shown) }
			}
			.pointerInput(Unit) {
				detectHorizontalDragGestures(
					onDragStart = { offset -> dragging = true; shown = (offset.x / size.width).coerceIn(0f, 1f) },
					onDragEnd = { dragging = false; onChange(shown) },
					onDragCancel = { dragging = false },
				) { change, _ -> shown = (change.position.x / size.width).coerceIn(0f, 1f); onChange(shown) }
			},
	) {
		Box(Modifier.fillMaxSize().fillMaxWidth(shown.coerceIn(0f, 1f)).background(Theme.colors.primary))
		Text("${(shown * 100).toInt()}", Modifier.align(Alignment.CenterEnd).padding(end = 14.dp), color = Theme.colors.fg, style = Theme.text(13f, 650))
	}
}

/** A picture a PC offers (`/blob/…`), fetched through the base app. */
@Composable
fun BlobImage(app: App, path: String?, modifier: Modifier, placeholder: @Composable () -> Unit = {}) {
	// no path (nothing plays, no art): a ConcurrentHashMap cannot even be asked for null
	var image by remember(path) { mutableStateOf<ImageBitmap?>(path?.let { app.images[it] }) }
	LaunchedEffect(path) {
		if (path == null || image != null) return@LaunchedEffect
		image = app.image(path)
	}
	Box(modifier, contentAlignment = Alignment.Center) {
		val shown = image
		if (shown != null) Image(shown, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else placeholder()
	}
}

/** The icon of an app by its id, as far as the symbols font has one. */
fun appGlyph(app: String): String {
	val id = app.lowercase()
	return when {
		"firefox" in id -> "firefox"
		"chrom" in id -> "google_chrome"
		"spotify" in id || "music" in id -> "music"
		"kitty" in id || "term" in id || "foot" in id || "alacritty" in id || "ghostty" in id -> "console_line"
		"code" in id -> "microsoft_visual_studio_code"
		"mpv" in id || "vlc" in id || "video" in id -> "play_box_outline"
		"nautilus" in id || "files" in id || "dolphin" in id || "thunar" in id -> "folder_outline"
		"steam" in id -> "steam"
		"discord" in id -> "discord"
		"thunderbird" in id || "mail" in id -> "email_outline"
		"obsidian" in id || "notes" in id -> "notebook_outline"
		"pdf" in id || "okular" in id || "zathura" in id -> "file_pdf_box"
		else -> "application_outline"
	}
}

/** the colour of an app's icon tile in the windows list (`.li .ic`) */
@Composable
fun appColor(app: String): Color {
	val id = app.lowercase()
	return when {
		"firefox" in id -> Theme.colors.amber
		"spotify" in id || "music" in id -> Theme.colors.pink
		"term" in id || "kitty" in id || "foot" in id || "ghostty" in id -> Theme.colors.green
		"code" in id -> Theme.colors.blue
		else -> Theme.colors.fg
	}
}

/** A picture, scaled down while decoded to at most about [max] px a side (album art can be huge). */
fun decodeImage(bytes: ByteArray, max: Int = 1024): ImageBitmap? = runCatching {
	val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
	BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
	var sample = 1
	while (bounds.outWidth / (sample * 2) >= max || bounds.outHeight / (sample * 2) >= max) sample *= 2
	BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}.getOrNull()

fun time(seconds: Double): String {
	val total = seconds.toLong().coerceAtLeast(0)
	val hours = total / 3600
	return if (hours > 0) "%d:%02d:%02d".format(hours, total / 60 % 60, total % 60) else "%d:%02d".format(total / 60, total % 60)
}

/** `.tile` / `.cmd`: an icon and a word, lit when [on] */
@Composable
fun SquareTile(label: String, icon: String, on: Boolean, modifier: Modifier = Modifier, dim: Boolean = false, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
	Column(
		modifier.clip(RoundedCornerShape(22.dp)).background(if (on) Theme.colors.primary else Theme.colors.surface)
			.combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(6.dp),
		horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
	) {
		Glyph(icon, 24f, if (on) Theme.colors.onPrimary else if (dim) Theme.colors.faint else Theme.colors.fg)
		Text(label, color = if (on) Theme.colors.onPrimary else if (dim) Theme.colors.faint else Theme.colors.muted, style = Theme.text(11f), maxLines = 2, overflow = TextOverflow.Ellipsis,
			textAlign = androidx.compose.ui.text.style.TextAlign.Center)
	}
}

/** a round button of the media controls */
@Composable
fun Round(icon: String, size: Int, glyph: Float, color: Color = Theme.colors.fg, background: Color = Color.Transparent, corner: Int = size / 2, enabled: Boolean = true, onClick: () -> Unit) {
	Box(
		Modifier.size(size.dp).clip(RoundedCornerShape(corner.dp)).background(background).clickable(enabled = enabled, onClick = onClick),
		contentAlignment = Alignment.Center,
	) { Glyph(icon, glyph, if (enabled) color else Theme.colors.faint) }
}
