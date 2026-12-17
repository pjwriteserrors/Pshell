package dev.pshell.calendar.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.pshell.calendar.data.Geo
import dev.pshell.calendar.data.Parcels
import dev.pshell.calendar.data.Watch
import dev.pshell.calendar.data.Web
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.floor

// The pieces of docs/mockups/calendar-app.html that :lib:ui does not have.

/** `.ev`: time, stripe, title and a line of details; [end] e.g. Join */
@Composable
fun EventRow(
	time: String, until: String, color: Color, title: String, now: Boolean = false, onClick: (() -> Unit)? = null,
	details: (@Composable RowScope.() -> Unit)? = null, end: @Composable RowScope.() -> Unit = {},
) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (now) Theme.colors.surface2 else Color.Transparent)
			.let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(horizontal = 8.dp, vertical = 10.dp)
			.height(androidx.compose.foundation.layout.IntrinsicSize.Min),
		horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Column(Modifier.width(44.dp).padding(top = 2.dp), horizontalAlignment = Alignment.End) {
			if (time.isNotEmpty()) Text(time, color = Theme.colors.fg, style = Theme.text(13.5f, 600), maxLines = 1)
			if (until.isNotEmpty()) Text(until, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
		}
		Box(Modifier.width(4.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(color))
		Column(Modifier.weight(1f)) {
			Text(title, color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 2, overflow = TextOverflow.Ellipsis)
			if (details != null) Row(Modifier.padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically, content = details)
		}
		Row(Modifier.align(Alignment.CenterVertically), content = end)
	}
}

/** `.ev .t2 span`: a small icon and text */
@Composable
fun Detail(icon: String, text: String) {
	Row(verticalAlignment = Alignment.CenterVertically) {
		Glyph(icon, 13f, Theme.colors.muted)
		Text(" $text", color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
	}
}

/** `.stage`: a parcel's four parts */
@Composable
fun Stage(parcel: Watch, modifier: Modifier = Modifier) {
	val lit = Parcels.lit(parcel.stage, parcel.state)
	val on = if (parcel.done) Theme.colors.green else Theme.colors.amber
	Row(modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
		repeat(Parcels.SEGMENTS) { i ->
			Box(Modifier.weight(1f).height(5.dp).clip(RoundedCornerShape(3.dp)).background(if (i < lit) on else Theme.colors.surface3))
		}
	}
}

/** `.fab` */
@Composable
fun BoxScope.Fab(icon: String, text: String? = null, onClick: () -> Unit) {
	Row(
		Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 14.dp).height(56.dp).clip(RoundedCornerShape(20.dp))
			.background(Theme.colors.primary).clickable(onClick = onClick).padding(horizontal = if (text == null) 17.dp else 20.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Glyph(icon, 22f, Theme.colors.onPrimary)
		if (text != null) Text(text, color = Theme.colors.onPrimary, style = Theme.text(14.5f, 600))
	}
}

/** `.tabs2 .chip` / `.chip.on` */
@Composable
fun ToggleChip(text: String, on: Boolean, onClick: () -> Unit) {
	Box(
		Modifier.height(28.dp).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2).clickable(onClick = onClick)
			.padding(horizontal = 11.dp),
		contentAlignment = Alignment.Center,
	) {
		Text(text, color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(12.5f, if (on) 600 else 400), maxLines = 1)
	}
}

/** `.views`: Day · Week · Month · Agenda */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
	Row(Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(CircleShape).background(Theme.colors.surface).padding(3.dp)) {
		for ((value, label) in options) {
			val on = value == selected
			Box(
				Modifier.weight(1f).clip(CircleShape).background(if (on) Theme.colors.surface3 else Color.Transparent).clickable { onSelect(value) }.padding(vertical = 6.dp),
				contentAlignment = Alignment.Center,
			) {
				Text(label, color = if (on) Theme.colors.fg else Theme.colors.muted, style = Theme.text(12.5f, if (on) 600 else 400))
			}
		}
	}
}

/** `.kv`: an icon, a line and a muted line under it */
@Composable
fun Kv(icon: String, text: String, sub: String = "", onClick: (() -> Unit)? = null, extra: (@Composable () -> Unit)? = null) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(horizontal = 6.dp, vertical = 10.dp),
		horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.width(24.dp).padding(top = 1.dp), contentAlignment = Alignment.TopCenter) { Glyph(icon, 20f, Theme.colors.muted) }
		Column(Modifier.weight(1f)) {
			Text(text, color = Theme.colors.fg, style = Theme.text(14f).copy(lineHeight = 19.6.sp))
			if (sub.isNotEmpty()) Text(sub, color = Theme.colors.muted, style = Theme.text(12.5f))
			extra?.invoke()
		}
	}
}

/** `.hero-ev`: the calendar's swatch and name, the title, when */
@Composable
fun Hero(swatch: Color, caption: String, title: String, sub: String) {
	Column(Modifier.padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 10.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(swatch))
			Text(caption, color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		Text(title, Modifier.padding(top = 8.dp, bottom = 4.dp), color = Theme.colors.fg, style = Theme.text(24f, 700, (-0.4).sp))
		if (sub.isNotEmpty()) Text(sub, color = Theme.colors.muted, style = Theme.text(14f))
	}
}

/** `.head` with a back button and a menu */
@Composable
fun BackHead(onBack: () -> Unit, trailing: @Composable RowScope.() -> Unit = {}) {
	Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 8.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		dev.pshell.lib.ui.HeaderIcon("arrow_left", onBack, ghost = true)
		Spacer(Modifier.weight(1f))
		trailing()
	}
}

/** `.hours`: a few hours with icon and temperature */
@Composable
fun Hours(items: List<Triple<String, String, String>>, modifier: Modifier = Modifier) {
	Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
		for ((label, icon, temp) in items) {
			Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
				Text(label, color = Theme.colors.muted, style = Theme.text(11.5f))
				Glyph(icon, 19f)
				if (temp.isNotEmpty()) Text(temp, color = Theme.colors.fg, style = Theme.text(12.5f, 600))
			}
		}
	}
}

// ── maps ────────────────────────────────────────────────────────────────────
/** The tiles seen lately, decoded. */
object Tiles {
	private val cache = LruCache<String, ImageBitmap>(64)

	fun get(url: String): ImageBitmap? = cache.get(url)

	suspend fun load(url: String): ImageBitmap? {
		cache.get(url)?.let { return it }
		val bytes = Web.bytes(url) ?: return null
		val image = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() } ?: return null
		cache.put(url, image)
		return image
	}
}

/**
 * A map around a point (CARTO's tiles in the palette's darkness), with
 * [overlay] tiles on top (the rain radar) and [pin] at the point.
 */
@Composable
fun MapView(
	lat: Double, lon: Double, zoom: Int, modifier: Modifier = Modifier, pin: String? = "map_marker_outline",
	overlay: ((Int, Int, Int) -> String)? = null, content: @Composable BoxScope.() -> Unit = {},
) {
	val dark = Theme.colors.dark
	val tiles = remember(lat, lon, zoom, dark, overlay != null) { mutableStateMapOf<String, ImageBitmap>() }
	var size by remember { mutableStateOf(IntSize.Zero) }
	val density = androidx.compose.ui.platform.LocalDensity.current
	val tilePx = with(density) { 256.dp.toPx() }
	val (fx, fy) = Geo.tile(lat, lon, zoom)
	val needed = remember(size, lat, lon, zoom, dark) {
		if (size == IntSize.Zero) emptyList() else {
			val left = fx - size.width / 2.0 / tilePx
			val top = fy - size.height / 2.0 / tilePx
			val right = fx + size.width / 2.0 / tilePx
			val bottom = fy + size.height / 2.0 / tilePx
			val max = (1 shl zoom) - 1
			(floor(top).toInt()..floor(bottom).toInt()).filter { it in 0..max }.flatMap { y ->
				(floor(left).toInt()..floor(right).toInt()).map { x -> x to y }
			}
		}
	}
	LaunchedEffect(needed, overlay) {
		val count = 1 shl zoom
		for ((x, y) in needed) {
			val wrapped = ((x % count) + count) % count
			launch { Tiles.load(Geo.baseTile(dark, zoom, wrapped, y).replace(".png", "@2x.png"))?.let { tiles["b:$x:$y"] = it } }
			if (overlay != null) launch { Tiles.load(overlay(zoom, wrapped, y))?.let { tiles["o:$x:$y"] = it } }
		}
	}
	val surface = Theme.colors.surface2
	Box(modifier.clip(RoundedCornerShape(18.dp)).background(surface).onSizeChanged { size = it }) {
		Canvas(Modifier.fillMaxSize()) {
			for ((x, y) in needed) {
				val left = ((x - fx) * tilePx + this.size.width / 2).toFloat()
				val top = ((y - fy) * tilePx + this.size.height / 2).toFloat()
				tiles["b:$x:$y"]?.let { drawTile(it, left, top, tilePx) }
				tiles["o:$x:$y"]?.let { drawTile(it, left, top, tilePx, 0.75f) }
			}
		}
		if (pin != null) {
			Box(Modifier.align(Alignment.Center).offset(y = (-12).dp)) { Glyph(pin, 26f, Theme.colors.primary) }
		}
		content()
	}
}

private fun DrawScope.drawTile(image: ImageBitmap, left: Float, top: Float, size: Float, alpha: Float = 1f) {
	drawImage(
		image, srcOffset = IntOffset.Zero, srcSize = IntSize(image.width, image.height),
		dstOffset = IntOffset(left.toInt(), top.toInt()), dstSize = IntSize(size.toInt() + 1, size.toInt() + 1), alpha = alpha,
	)
}

/** `.radar .me`: the own place on the radar */
@Composable
fun BoxScope.Me() {
	Box(Modifier.align(Alignment.Center).size(18.dp).clip(CircleShape).background(Theme.colors.fg.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
		Box(Modifier.size(10.dp).clip(CircleShape).background(Theme.colors.fg))
	}
}
