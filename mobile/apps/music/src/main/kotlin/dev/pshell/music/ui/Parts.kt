package dev.pshell.music.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.network.HttpException
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.music.App
import dev.pshell.music.data.Grouping
import dev.pshell.music.data.Song
import kotlinx.coroutines.delay

/** `.cv`: two colours of the name under the picture, so a song without one still has its own. */
fun coverBrush(seed: String): Brush {
	val hue = ((seed.hashCode().toLong() and 0xffffffff) % 360).toFloat()
	return Brush.linearGradient(listOf(Color.hsv(hue, 0.5f, 0.48f), Color.hsv(hue, 0.55f, 0.1f)))
}

/**
 * A song's or album's cover from the NAS (`/api/music/cover`): asked again
 * while it is being made (404), not when there is none (410).
 */
@Composable
fun Cover(app: App, path: String, modifier: Modifier = Modifier, radius: Dp = 14.dp, seed: String = path, big: Boolean = false, url: String? = null) {
	Box(modifier.clip(RoundedCornerShape(radius)).background(coverBrush(seed))) {
		val address = url ?: path.takeIf { it.isNotEmpty() }?.let { app.repo.nas.coverUrl(it, if (big) 1024 else 256) }
		if (address != null) {
			val context = LocalPlatformContext.current
			var attempt by remember(address) { mutableIntStateOf(0) }
			var waiting by remember(address) { mutableStateOf(false) }
			if (waiting) LaunchedEffect(address, attempt) {
				delay(longArrayOf(1500, 3000, 6000, 12000)[attempt.coerceAtMost(3)])
				waiting = false
				attempt++
			}
			val request = remember(address, attempt) {
				val data = if (attempt == 0) address else "$address&try=$attempt"
				ImageRequest.Builder(context).data(data).memoryCacheKey(address).diskCacheKey(address).build()
			}
			AsyncImage(request, null, imageLoader = app.images, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(), onError = { state ->
				val code = (state.result.throwable as? HttpException)?.response?.code
				if (code == 404 && attempt < 4) waiting = true
			})
		}
	}
}

/** `.chip` / `.chip.on` */
@Composable
fun Choice(text: String, on: Boolean, icon: String? = null, onClick: () -> Unit) {
	Row(
		Modifier.height(28.dp).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2).clickable(onClick = onClick).padding(horizontal = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		if (icon != null) Glyph(icon, 15f, if (on) Theme.colors.primary else Theme.colors.fg)
		Text(text, color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(12.5f, if (on) 600 else 400), maxLines = 1)
	}
}

/** `.iconbtn` without the disc: a plain icon to tap */
@Composable
fun Tap(icon: String, size: Float = 22f, color: Color = Theme.colors.muted, modifier: Modifier = Modifier, onClick: () -> Unit) {
	Box(modifier.size((size + 18).dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) { Glyph(icon, size, color) }
}

/** `.tr`: a track of an album (number, title, length); [now] when it plays */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackRow(number: String, song: Song, now: Boolean, sub: String? = null, onClick: () -> Unit, onLong: () -> Unit) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).combinedClickable(onClick = onClick, onLongClick = onLong).padding(horizontal = 6.dp, vertical = 9.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.width(20.dp), contentAlignment = Alignment.Center) {
			if (now) Glyph("volume_high", 15f, Theme.colors.primary)
			else Text(number, color = Theme.colors.muted, style = Theme.text(13f))
		}
		Column(Modifier.weight(1f)) {
			Text(song.title, color = if (now) Theme.colors.primary else Theme.colors.fg, style = Theme.text(14f, if (now) 700 else 400), maxLines = 1, overflow = TextOverflow.Ellipsis)
			if (sub != null) Text(sub, color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		if (song.duration > 0) Text(Grouping.clock(song.duration), color = Theme.colors.muted, style = Theme.text(12f))
	}
}

/** a song with its cover (search, Songs, a playlist) */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongRow(app: App, song: Song, now: Boolean, onClick: () -> Unit, onLong: () -> Unit, end: @Composable RowScope.() -> Unit = {}) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).combinedClickable(onClick = onClick, onLongClick = onLong).padding(horizontal = 6.dp, vertical = 7.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Cover(app, app.repo.library.value.albumOf(song)?.cover ?: song.path, Modifier.size(44.dp), 10.dp, seed = song.albumId)
		Column(Modifier.weight(1f)) {
			Text(song.title, color = if (now) Theme.colors.primary else Theme.colors.fg, style = Theme.text(14f, if (now) 700 else 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Text(listOf(song.artist, song.album).filter { it.isNotEmpty() }.joinToString(" · "), color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		end()
		if (song.duration > 0) Text(Grouping.clock(song.duration), color = Theme.colors.muted, style = Theme.text(12f))
	}
}

/** `.orow` / a list row with a cover */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CoverRow(app: App, cover: String, seed: String, title: String, sub: String, round: Boolean = false, onClick: () -> Unit, onLong: (() -> Unit)? = null, end: @Composable RowScope.() -> Unit = {}) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).combinedClickable(onClick = onClick, onLongClick = onLong).padding(horizontal = 6.dp, vertical = 8.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Cover(app, cover, Modifier.size(46.dp), if (round) 23.dp else 10.dp, seed = seed)
		Column(Modifier.weight(1f)) {
			Text(title, color = Theme.colors.fg, style = Theme.text(14f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			if (sub.isNotEmpty()) Text(sub, color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		end()
	}
}

/** a line of a sheet: an icon and what it does */
@Composable
fun MenuRow(icon: String, text: String, color: Color = Theme.colors.fg, onClick: () -> Unit) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 13.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
	) {
		Glyph(icon, 21f, if (color == Theme.colors.fg) Theme.colors.muted else color)
		Text(text, color = color, style = Theme.text(14.5f, 600))
	}
}

/** "Empty" in the middle of a screen */
@Composable
fun Quiet(text: String) {
	Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
		Text(text, color = Theme.colors.muted, style = Theme.text(14f))
	}
}

/**
 * The cover's own colour (vibrant, else dominant) for tinting a page, like
 * the shell's wallust; the seed's colour until the picture is there.
 */
@Composable
fun coverColor(app: App, path: String, seed: String): Color {
	val fallback = Color.hsv(((seed.hashCode().toLong() and 0xffffffff) % 360).toFloat(), 0.5f, 0.45f)
	val loaded by produceState<Color?>(null, path) {
		if (path.isEmpty()) return@produceState
		value = withContext(Dispatchers.IO) {
			runCatching {
				val bitmap = app.images.execute(
					ImageRequest.Builder(app).data(app.repo.nas.coverUrl(path, 128)).size(96).allowHardware(false).build(),
				).image?.toBitmap() ?: return@runCatching null
				val swatches = androidx.palette.graphics.Palette.from(bitmap).maximumColorCount(16).generate()
				val argb = (swatches.vibrantSwatch ?: swatches.dominantSwatch)?.rgb ?: return@runCatching null
				Color(argb)
			}.getOrNull()
		}
	}
	return loaded ?: fallback
}

/** a cover colour dark enough to carry light text, as the top of a page */
fun pageTint(color: Color): Color = androidx.compose.ui.graphics.lerp(color, Color.Black, 0.62f)

/**
 * A row that swipes: to the right (play next), to the left (add to a
 * playlist); it springs back, the swipe only triggers.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Swipe(onRight: (() -> Unit)?, onLeft: (() -> Unit)?, content: @Composable () -> Unit) {
	if (onRight == null && onLeft == null) return content()
	val state = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
		when (value) {
			SwipeToDismissBoxValue.StartToEnd -> onRight?.invoke()
			SwipeToDismissBoxValue.EndToStart -> onLeft?.invoke()
			else -> {}
		}
		false
	})
	SwipeToDismissBox(
		state, enableDismissFromStartToEnd = onRight != null, enableDismissFromEndToStart = onLeft != null,
		backgroundContent = {
			val right = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
			Row(
				Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)).background(Theme.colors.primary.copy(alpha = 0.18f)).padding(horizontal = 18.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (right) Arrangement.Start else Arrangement.End,
			) {
				Glyph(if (right) "playlist_play" else "playlist_plus", 22f, Theme.colors.primary)
				Text(if (right) "  Play next" else "  Add to playlist", color = Theme.colors.primary, style = Theme.text(13f, 600))
			}
		},
	) { Box(Modifier.background(Theme.colors.bg)) { content() } }
}
