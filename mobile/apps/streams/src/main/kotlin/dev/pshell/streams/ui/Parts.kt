package dev.pshell.streams.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import coil3.ImageLoader
import coil3.compose.AsyncImage
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Two colours for a picture that is not there (yet), from a name: `.th`'s gradients. */
fun shades(key: String): List<Color> {
	val hue = (abs(key.hashCode()) % 360).toFloat()
	return listOf(Color.hsv(hue, 0.35f, 0.42f), Color.hsv(hue, 0.45f, 0.12f))
}

/** `.th`: a picture with its length and how far it was watched. */
@Composable
fun Thumb(
	url: String, key: String, images: ImageLoader, modifier: Modifier, radius: Dp = 12.dp, duration: String = "", durationRed: Boolean = false,
	progress: Double = 0.0, overlay: @Composable BoxScope.() -> Unit = {},
) {
	Box(modifier.clip(RoundedCornerShape(radius)).background(Brush.linearGradient(shades(key)))) {
		if (url.isNotEmpty()) AsyncImage(url, null, imageLoader = images, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
		if (duration.isNotEmpty()) {
			Text(
				duration, Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 5.dp).clip(RoundedCornerShape(5.dp))
					.background(if (durationRed) Theme.colors.red else Color.Black.copy(alpha = 0.6f)).padding(horizontal = 5.dp, vertical = 1.dp),
				color = Color.White, style = Theme.text(10f, 600),
			)
		}
		if (progress > 0.0) {
			Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.2f))) {
				Box(Modifier.fillMaxHeight().fillMaxWidth(progress.toFloat().coerceIn(0f, 1f)).background(Theme.colors.red))
			}
		}
		overlay()
	}
}

/** `.vr`: a row with a picture, two lines and what is at the end. */
@Composable
fun VideoRow(
	title: String, picture: String, key: String, images: ImageLoader, duration: String = "", progress: Double = 0.0,
	number: String? = null, muted: Boolean = false, durationRed: Boolean = false,
	onClick: (() -> Unit)? = null, onLongClick: (() -> Unit)? = null,
	sub: @Composable RowScope.() -> Unit = {}, end: @Composable RowScope.() -> Unit = {},
) {
	val click = if (onClick != null || onLongClick != null) Modifier.combinedClickable(onClick = onClick ?: {}, onLongClick = onLongClick) else Modifier
	Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).then(click).padding(horizontal = 6.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
		if (number != null) Text(number, Modifier.width(16.dp), color = Theme.colors.muted, style = Theme.text(12f, 700), maxLines = 1)
		Thumb(picture, key, images, Modifier.size(104.dp, 58.dp), duration = duration, durationRed = durationRed, progress = progress)
		Column(Modifier.weight(1f)) {
			Text(title, color = if (muted) Theme.colors.muted else Theme.colors.fg, style = Theme.text(13.5f, 600), maxLines = 2, overflow = TextOverflow.Ellipsis)
			Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), content = sub)
		}
		end()
	}
}

@Composable
fun Small(text: String, color: Color = Theme.colors.muted) {
	Text(text, color = color, style = Theme.text(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** `.live-dot` */
@Composable
fun LiveDot(size: Dp = 7.dp) = Box(Modifier.size(size).clip(CircleShape).background(Theme.colors.red))

/** `.tag-live` */
@Composable
fun LiveTag() {
	Text("LIVE", Modifier.clip(RoundedCornerShape(5.dp)).background(Theme.colors.red).padding(horizontal = 6.dp, vertical = 1.dp), color = Color.White, style = Theme.text(10f, 700))
}

/** `.pill-s` (`.miss`: amber) */
@Composable
fun SmallPill(text: String, amber: Boolean = false) {
	Text(
		text, Modifier.clip(CircleShape).background(if (amber) Theme.colors.amber.copy(alpha = 0.15f) else Theme.colors.surface3).padding(horizontal = 7.dp, vertical = 2.dp),
		color = if (amber) Theme.colors.amber else Theme.colors.muted, style = Theme.text(10.5f),
	)
}

/** A channel's round picture, its first letter while there is none. */
@Composable
fun Avatar(url: String, name: String, images: ImageLoader, size: Dp, modifier: Modifier = Modifier) {
	Box(modifier.size(size).clip(CircleShape).background(Brush.linearGradient(listOf(Theme.colors.primary, Theme.colors.pink))), contentAlignment = Alignment.Center) {
		Text(name.take(1).uppercase(), color = Theme.colors.onPrimary, style = Theme.text(size.value * 0.4f, 700))
		if (url.isNotEmpty()) AsyncImage(url, name, imageLoader = images, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
	}
}

/** `.lv`: a live channel with its platform and viewers. */
@Composable
fun LiveFace(name: String, avatar: String, twitch: Boolean, viewers: String, images: ImageLoader, onClick: () -> Unit) {
	Column(Modifier.width(66.dp).clickable(remember { MutableInteractionSource() }, null, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
		Box(Modifier.padding(bottom = 6.dp)) {
			Box(Modifier.size(62.dp).border(2.5.dp, Theme.colors.red, CircleShape).padding(4.dp)) {
				Avatar(avatar, name, images, 54.dp)
			}
			Box(
				Modifier.align(Alignment.BottomEnd).offset(2.dp, 2.dp).size(22.dp).clip(CircleShape).background(Theme.colors.bg).padding(2.dp).clip(CircleShape)
					.background(if (twitch) Color(0xFF9146FF) else Color(0xFFE62117)),
				contentAlignment = Alignment.Center,
			) { Glyph(if (twitch) "twitch" else "youtube", 12f, Color.White) }
		}
		Text(name, color = Theme.colors.fg, style = Theme.text(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		if (viewers.isNotEmpty()) Text(viewers, color = Theme.colors.muted, style = Theme.text(10.5f), maxLines = 1)
	}
}

/** `.chip` that can be on (`.tabs3 .chip.on`) */
@Composable
fun Tab(text: String, on: Boolean, leading: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
	Row(
		Modifier.height(28.dp).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2).clickable(onClick = onClick).padding(horizontal = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		leading?.invoke()
		Text(text, color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(12.5f, if (on) 600 else 400), maxLines = 1)
	}
}

/** `.body`: a scrolling column with the mockup's padding, pulled down to refresh. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Body(onRefresh: suspend () -> Unit, bottom: Int = 16, content: @Composable ColumnScope.() -> Unit) {
	var refreshing by remember { mutableStateOf(false) }
	val scope = rememberCoroutineScope()
	PullToRefreshBox(refreshing, onRefresh = {
		refreshing = true
		scope.launch {
			runCatching { onRefresh() }
			refreshing = false
		}
	}, Modifier.fillMaxSize()) {
		Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = bottom.dp)), content = content)
	}
}

/** A page's head: back, a title, what is at the end. */
@Composable
fun PageHead(title: String, onBack: () -> Unit, trailing: @Composable RowScope.() -> Unit = {}) {
	Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		IconBtn("chevron_left", onBack)
		Text(title, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(20f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
		trailing()
	}
}

/** Empty space with one quiet word. */
@Composable
fun Quiet(text: String) {
	Text(text, Modifier.fillMaxWidth().padding(vertical = 24.dp), color = Theme.colors.faint, style = Theme.text(13f))
}

/** `.nav` */
@Composable
fun NavBar(selected: TabId, onSelect: (TabId) -> Unit) {
	Box(Modifier.fillMaxWidth().background(Theme.colors.surface).navigationBarsPadding()) {
		Row(Modifier.fillMaxWidth().height(74.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically) {
			for (tab in TabId.entries) {
				val on = tab == selected
				Column(
					Modifier.width(68.dp).clickable(remember { MutableInteractionSource() }, null) { onSelect(tab) },
					horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
				) {
					Box(Modifier.size(56.dp, 30.dp).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface), contentAlignment = Alignment.Center) {
						Glyph(tab.icon, 21f, if (on) Theme.colors.primary else Theme.colors.muted)
					}
					Text(tab.label, color = if (on) Theme.colors.fg else Theme.colors.muted, style = Theme.text(11.5f, if (on) 600 else 400))
				}
			}
		}
	}
}
