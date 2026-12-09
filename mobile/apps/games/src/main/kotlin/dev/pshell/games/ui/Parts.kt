package dev.pshell.games.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.pshell.games.App
import dev.pshell.games.data.Game
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Two colours for a picture that is not there (yet), from a name: the mockup's `.cv` gradients. */
fun shades(key: String): List<Color> {
	val hue = (abs(key.hashCode()) % 360).toFloat()
	return listOf(Color.hsv(hue, 0.55f, 0.48f), Color.hsv(hue, 0.6f, 0.1f))
}

/**
 * `.cv`: a game's cover – Steam's, else the PC's own (fetched once through
 * the link), the record's small one, the header (Pictures.cover: the next
 * when one fails), else its name on colours of its own.
 */
@Composable
fun Cover(app: App, game: Game, modifier: Modifier, radius: Dp = 14.dp, name: Boolean = true, overlay: @Composable BoxScope.() -> Unit = {}) {
	val version by app.repo.art.collectAsState()
	val models = remember(game.key, game.cover, game.thumb, version) { app.repo.covers(game) }
	var index by remember(models) { mutableStateOf(0) }
	var shown by remember(models) { mutableStateOf(false) }
	// no public cover, or it failed: the PC's own one while it is linked
	LaunchedEffect(game.key, game.cover, index) { if (game.cover.isEmpty() || index > 0) app.repo.ensureArt(game, "cover") }
	val model = models.getOrNull(index)
	Box(modifier.clip(RoundedCornerShape(radius)).background(Brush.linearGradient(shades(game.name)))) {
		if (model != null) AsyncImage(
			model, game.name, imageLoader = app.images, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
			onSuccess = { shown = true }, onError = { shown = false; index += 1 },
		)
		if (name && !shown) Text(
			game.name, Modifier.align(Alignment.BottomStart).padding(start = 8.dp, end = 8.dp, bottom = 7.dp), color = Color.White,
			style = Theme.text(11f, 700).copy(shadow = Shadow(Color(0xB3000000), blurRadius = 8f), lineHeight = 13.sp), maxLines = 3, overflow = TextOverflow.Ellipsis,
		)
		overlay()
	}
}

/** A picture from the net (a free game, a wish) on colours of its own. */
@Composable
fun Picture(app: App, url: String, key: String, modifier: Modifier, radius: Dp = 12.dp) {
	Box(modifier.clip(RoundedCornerShape(radius)).background(Brush.linearGradient(shades(key)))) {
		if (url.isNotEmpty()) AsyncImage(url, null, imageLoader = app.images, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
	}
}

/** `.cv .run` */
@Composable
fun RunningTag(modifier: Modifier = Modifier) {
	Text(
		"RUNNING", modifier.padding(6.dp).clip(RoundedCornerShape(5.dp)).background(Theme.colors.green).padding(horizontal = 6.dp, vertical = 1.dp),
		color = Color.White, style = Theme.text(9.5f, 700),
	)
}

/** `.chip` that can be on (`.pcsw .chip.on`, `.flt .chip.on`) */
@Composable
fun Pill(text: String, on: Boolean, icon: String? = null, onClick: () -> Unit) {
	Row(
		Modifier.height(28.dp).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2).clickable(onClick = onClick).padding(horizontal = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		if (icon != null) Glyph(icon, 15f, if (on) Theme.colors.primary else Theme.colors.fg)
		Text(text, color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(12.5f, if (on) 600 else 400), maxLines = 1)
	}
}

/** `.body`: a scrolling column with the mockup's padding, pulled down to refresh. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Body(onRefresh: suspend () -> Unit, content: @Composable ColumnScope.() -> Unit) {
	var refreshing by remember { mutableStateOf(false) }
	val scope = rememberCoroutineScope()
	PullToRefreshBox(refreshing, onRefresh = {
		refreshing = true
		scope.launch {
			runCatching { onRefresh() }
			refreshing = false
		}
	}, Modifier.fillMaxSize()) {
		Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp)), content = content)
	}
}

/** A page's head: back, a title, what is at the end. */
@Composable
fun PageHead(title: String, onBack: () -> Unit, size: Float = 21f, trailing: @Composable RowScope.() -> Unit = {}) {
	Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		IconBtn("chevron_left", onBack)
		Text(title, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(size, 700, (-0.5).sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
		trailing()
	}
}

/** Empty space with one quiet word. */
@Composable
fun Quiet(text: String) {
	Text(text, Modifier.fillMaxWidth().padding(vertical = 24.dp), color = Theme.colors.faint, style = Theme.text(13f))
}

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
	Text(text, Modifier.padding(bottom = 6.dp), color = Theme.colors.fg, style = Theme.text(20f, 700, (-0.3).sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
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

fun pcIcon(kind: String) = if (kind == "laptop") "laptop" else "monitor"
