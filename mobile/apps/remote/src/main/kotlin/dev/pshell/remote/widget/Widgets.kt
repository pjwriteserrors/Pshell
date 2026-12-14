package dev.pshell.remote.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.size
import androidx.glance.layout.width
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.AppAccent
import dev.pshell.lib.ui.Palette
import dev.pshell.lib.widget.Pics
import dev.pshell.lib.widget.WColors
import dev.pshell.lib.widget.WGlyph
import dev.pshell.lib.widget.WLabel
import dev.pshell.lib.widget.WLook
import dev.pshell.lib.widget.WShape
import dev.pshell.lib.widget.WSize
import dev.pshell.lib.widget.WSurface
import dev.pshell.lib.widget.WText
import dev.pshell.lib.widget.responsive
import dev.pshell.remote.App
import dev.pshell.remote.MainActivity
import dev.pshell.remote.data.Media
import dev.pshell.remote.data.Quick
import dev.pshell.remote.data.Recording
import dev.pshell.remote.data.Tile
import dev.pshell.remote.data.Tiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The home screen widgets (docs/mockups/redesign/remote-widgets.html):
 * media, command tiles, the PC's power and the trackpad, one layout per
 * size. They draw [WidgetCache]; their buttons go through the base app like
 * the app's own and refresh what they show.
 */
object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var pending: Job? = null

	fun update(context: Context) {
		val app = context.applicationContext
		pending?.cancel()
		pending = scope.launch {
			delay(400)
			for (widget in listOf(MediaWidget(), CommandsWidget(), PcWidget(), TrackpadWidget())) runCatching { widget.updateAll(app) }
		}
	}

	fun open(context: Context, what: String, pc: String = ""): Intent =
		Intent(context, MainActivity::class.java).setData(Uri.parse("pshell-remote://$what/$pc"))
			.putExtra(MainActivity.EXTRA_OPEN, what).putExtra(MainActivity.EXTRA_PC, pc)
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

	/** The base app bound (a widget's button may come first after a long sleep); false when it is not there. */
	suspend fun ready(app: App): Boolean {
		app.core.connect()
		return withTimeoutOrNull(6_000) { app.core.status.first { it == CoreConnection.Status.Connected } } != null
	}

	/** the PC the app has in front, else the first the base app knows */
	fun pc(app: App): String = app.remote.prefs.getString("pc", null)?.takeIf { it.isNotEmpty() } ?: app.core.pcs.value.firstOrNull { it.linked }?.id
		?: app.core.pcs.value.firstOrNull()?.id.orEmpty()
}

/** The cover for the widget, small: a widget's pictures must fit its update. */
private fun artBitmap(path: String, max: Int = 384): Bitmap? {
	val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
	BitmapFactory.decodeFile(path, bounds)
	if (bounds.outWidth <= 0) return null
	var sample = 1
	while (bounds.outWidth / (sample * 2) >= max || bounds.outHeight / (sample * 2) >= max) sample *= 2
	return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
}

private fun app(context: Context) = context.applicationContext as App

/** the cover cut to a rounded square of [size] */
private fun roundArt(context: Context, art: Bitmap, size: Dp): Bitmap {
	val px = (size.value * context.resources.displayMetrics.density).toInt().coerceAtLeast(8)
	val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
	val canvas = android.graphics.Canvas(out)
	val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
	val scale = maxOf(px.toFloat() / art.width, px.toFloat() / art.height)
	paint.shader = android.graphics.BitmapShader(art, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP).apply {
		setLocalMatrix(android.graphics.Matrix().apply { setScale(scale, scale); postTranslate((px - art.width * scale) / 2, (px - art.height * scale) / 2) })
	}
	canvas.drawRoundRect(android.graphics.RectF(0f, 0f, px.toFloat(), px.toFloat()), px * 0.22f, px * 0.22f, paint)
	return out
}

private val ACTION = ActionParameters.Key<String>("action")
private val TARGET = ActionParameters.Key<String>("target")

/** a square key of a widget, filled in its colour when on */
@Composable
private fun Key(icon: String, color: Color, on: Boolean, glyph: Dp, colors: WColors, modifier: GlanceModifier, label: String? = null) {
	val context = LocalContext.current
	val fill = if (on) color else color.copy(alpha = 0.18f)
	Box(modifier, contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(context, WShape.Rounded, 64.dp, fill)), null, GlanceModifier.fillMaxSize())
		Column(horizontalAlignment = Alignment.CenterHorizontally) {
			WGlyph(icon, glyph, if (on) colors.palette.bg else color)
			if (label != null) WText(label, colors.fg, 10.5f)
		}
	}
}

/** the colour of a command tile (`.cmd` in the mockup) */
private fun tileColor(colors: WColors, id: String): Color = when (id) {
	Tiles.LOCK.id, Tiles.BLUETOOTH.id -> colors.blue
	Tiles.SCREENSHOT.id -> colors.cyan
	Tiles.DND.id -> colors.pink
	Tiles.RECORD.id -> colors.red
	Tiles.BRIGHTNESS.id, Tiles.AWAKE.id -> colors.amber
	Tiles.SLEEP.id -> colors.muted
	Tiles.STREAM.id -> colors.accent
	else -> colors.green
}

// ── media ───────────────────────────────────────────────────────────────────
/**
 * What plays on the PC: play/pause on the cover (1×1), a line (2×1), the
 * cover with title and controls (2×2), a strip (4×1), cover and controls
 * with volume (4×2), a big player (4×4).
 */
class MediaWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41, WSize.S42, WSize.S44)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		val palette = app.palette.value
		val playing = app.cache.playing()
		val art = runCatching { artBitmap(app.cache.artFile.path) }.getOrNull()
		provideContent { MediaContent(WColors(palette, AppAccent.Remote), playing, art, actionStartActivity(Widgets.open(context, "media"))) }
	}
}

private fun control(action: String) = actionRunCallback<MediaAction>(actionParametersOf(ACTION to action))

@Composable
private fun PlayButton(playing: Boolean, size: Dp, colors: WColors, light: Boolean) {
	val context = LocalContext.current
	Box(GlanceModifier.size(size).clickable(control("playPause")), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(context, WShape.Rounded, size, if (light) Color(0xFFF6EEE8) else colors.accent)), null, GlanceModifier.size(size))
		WGlyph(if (playing) "pause" else "play", size * 0.55f, if (light) Color(0xFF1A120E) else colors.onAccent)
	}
}

@Composable
private fun ControlIcon(icon: String, action: String, size: Dp, color: Color) {
	Box(GlanceModifier.size(size + 12.dp).clickable(control(action)), contentAlignment = Alignment.Center) { WGlyph(icon, size, color) }
}

@Composable
private fun MediaContent(colors: WColors, playing: WidgetCache.Playing?, art: Bitmap?, open: Action) {
	val context = LocalContext.current
	val size = WSize.current
	val look = if (art != null) WLook.Art else WLook.Ink
	val fg = colors.content(look)
	val muted = colors.secondary(look)
	val title = playing?.title ?: "Nothing plays"
	val sub = listOfNotNull(playing?.artist?.takeIf { it.isNotEmpty() }, playing?.pc?.takeIf { it.isNotEmpty() }).joinToString(" · ")
	val isPlaying = playing?.playing == true
	when (size) {
		WSize.S11 -> WSurface(colors, look, WShape.Round, art, open, 8.dp) {
			Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { PlayButton(isPlaying, 40.dp, colors, true) }
		}
		WSize.S21 -> WSurface(colors, WLook.Card, WShape.Pill, null, open, 8.dp) {
			Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
				if (art != null) Image(ImageProvider(roundArt(context, art, 52.dp)), null, GlanceModifier.size(52.dp))
				else WGlyph("music", 26.dp, colors.accent, GlanceModifier.size(52.dp))
				Spacer(GlanceModifier.width(10.dp))
				Column(GlanceModifier.defaultWeight()) {
					WText(title, colors.fg, 13.5f, bold = true)
					WText(sub, colors.muted, 11.5f)
				}
				ControlIcon(if (isPlaying) "pause" else "play", "playPause", 26.dp, colors.fg)
			}
		}
		WSize.S41 -> WSurface(colors, WLook.Ink, WShape.Rounded, null, open, 10.dp) {
			Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
				if (art != null) Image(ImageProvider(roundArt(context, art, 54.dp)), null, GlanceModifier.size(54.dp))
				Spacer(GlanceModifier.width(12.dp))
				Column(GlanceModifier.defaultWeight()) {
					WText(title, colors.content(WLook.Ink), 14f, bold = true)
					WText(sub, colors.secondary(WLook.Ink), 11.5f)
				}
				ControlIcon("skip_previous", "previous", 22.dp, colors.secondary(WLook.Ink))
				PlayButton(isPlaying, 42.dp, colors, true)
				ControlIcon("skip_next", "next", 22.dp, colors.secondary(WLook.Ink))
			}
		}
		WSize.S42 -> WSurface(colors, look, WShape.Rounded, art, open, 14.dp) {
			WLabel(playing?.pc?.ifEmpty { null } ?: "PC", muted, "monitor")
			Spacer(GlanceModifier.defaultWeight())
			WText(title, fg, 18f, bold = true)
			WText(sub, muted, 12.5f)
			Spacer(GlanceModifier.height(8.dp))
			Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
				ControlIcon("skip_previous", "previous", 26.dp, fg)
				Spacer(GlanceModifier.width(6.dp))
				PlayButton(isPlaying, 46.dp, colors, true)
				Spacer(GlanceModifier.width(6.dp))
				ControlIcon("skip_next", "next", 26.dp, fg)
				Spacer(GlanceModifier.defaultWeight())
				Box(GlanceModifier.size(40.dp).clickable(open), contentAlignment = Alignment.Center) { WGlyph("volume_medium", 22.dp, muted) }
			}
		}
		WSize.S44 -> WSurface(colors, WLook.Ink, WShape.Rounded, null, open, 18.dp) {
			val ink = colors.content(WLook.Ink)
			val inkMuted = colors.secondary(WLook.Ink)
			WLabel(playing?.pc?.ifEmpty { null } ?: "PC", inkMuted, "monitor")
			Spacer(GlanceModifier.height(10.dp))
			Box(GlanceModifier.fillMaxWidth().defaultWeight(), contentAlignment = Alignment.Center) {
				if (art != null) Image(ImageProvider(roundArt(context, art, 150.dp)), null, GlanceModifier.size(150.dp))
				else WGlyph("music", 64.dp, colors.accent)
			}
			Spacer(GlanceModifier.height(10.dp))
			WText(title, ink, 19f, bold = true)
			WText(sub, inkMuted, 13f)
			Spacer(GlanceModifier.height(10.dp))
			Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
				ControlIcon("skip_previous", "previous", 30.dp, ink)
				Spacer(GlanceModifier.width(14.dp))
				PlayButton(isPlaying, 58.dp, colors, false)
				Spacer(GlanceModifier.width(14.dp))
				ControlIcon("skip_next", "next", 30.dp, ink)
			}
		}
		else -> WSurface(colors, look, WShape.Rounded, art, open, 14.dp) {
			Spacer(GlanceModifier.defaultWeight())
			WText(title, fg, 15f, bold = true)
			WText(sub, muted, 11.5f)
			Spacer(GlanceModifier.height(8.dp))
			Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
				ControlIcon("skip_previous", "previous", 22.dp, fg)
				Spacer(GlanceModifier.defaultWeight())
				PlayButton(isPlaying, 42.dp, colors, true)
				Spacer(GlanceModifier.defaultWeight())
				ControlIcon("skip_next", "next", 22.dp, fg)
			}
		}
	}
}

class MediaAction : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val app = app(context)
		if (!Widgets.ready(app)) return
		val pc = Widgets.pc(app)
		runCatching { app.core.call(pc, "media", parameters[ACTION] ?: return) }
		delay(500)
		withTimeoutOrNull(5_000) { app.core.topic(pc, "media").first { it != null } }?.let { json ->
			Media.of(json)?.let { app.cache.media(it, app) }
		}
		Widgets.update(app)
	}
}

class MediaWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = MediaWidget()
}

// ── command tiles ───────────────────────────────────────────────────────────
/** The picked commands as coloured keys: one (1×1), two (2×1), four (2×2), four in a row (4×1), eight with names (4×2). */
class CommandsWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		val palette = app.palette.value
		val known = (Tiles.BUILTIN + Tiles.STREAM + app.cache.commands()).associateBy { it.id }
		val picked = app.remote.widgetTiles.value.mapNotNull { known[it] }
		// the wide size shows more than the four picked: the rest of the built-in ones
		val more = (picked + Tiles.BUILTIN + Tiles.STREAM).distinctBy { it.id }
		val lit = app.cache.lit()
		val pc = app.cache.pcs().firstOrNull { it.id == Widgets.pc(app) }
		provideContent { CommandsContent(WColors(palette, AppAccent.Remote), picked, more, lit, pc?.name, context) }
	}
}

private fun tileAction(context: Context, tile: Tile): Action =
	if (tile.id == Tiles.STREAM.id) actionStartActivity(Widgets.open(context, "stream"))
	else if (tile.id == Tiles.BRIGHTNESS.id) actionStartActivity(Widgets.open(context, "commands"))
	else actionRunCallback<TileAction>(actionParametersOf(TARGET to tile.id))

@Composable
private fun CommandsContent(colors: WColors, picked: List<Tile>, more: List<Tile>, lit: Set<String>, pc: String?, context: Context) {
	val size = WSize.current
	val open = actionStartActivity(Widgets.open(context, "commands"))
	@Composable
	fun androidx.glance.layout.ColumnScope.Keys(tiles: List<Tile>, columns: Int, labels: Boolean, glyph: Dp) {
		for ((index, row) in tiles.chunked(columns).withIndex()) {
			if (index > 0) Spacer(GlanceModifier.height(8.dp))
			Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
				row.forEachIndexed { i, tile ->
					if (i > 0) Spacer(GlanceModifier.width(8.dp))
					Key(tile.icon, tileColor(colors, tile.id), tile.id in lit, glyph, colors, GlanceModifier.defaultWeight().fillMaxHeight().clickable(tileAction(context, tile)), if (labels) tile.label.substringBefore(' ') else null)
				}
				repeat(columns - row.size) {
					Spacer(GlanceModifier.width(8.dp))
					Spacer(GlanceModifier.defaultWeight())
				}
			}
		}
	}
	when (size) {
		WSize.S11 -> {
			val tile = picked.firstOrNull() ?: Tiles.LOCK
			val color = tileColor(colors, tile.id)
			WSurface(colors, WLook.Card, WShape.Cookie, onClick = tileAction(context, tile), padding = 6.dp) {
				Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph(tile.icon, 30.dp, color) }
			}
		}
		WSize.S21 -> WSurface(colors, WLook.Card, WShape.Pill, padding = 8.dp) {
			Keys(picked.take(2), 2, false, 22.dp)
		}
		WSize.S41 -> WSurface(colors, WLook.Card, padding = 10.dp) {
			Keys(picked.take(4), 4, false, 22.dp)
		}
		WSize.S42 -> WSurface(colors, WLook.Card, padding = 12.dp) {
			Box(GlanceModifier.clickable(open)) { WLabel(pc ?: "Commands", colors.muted, "view_dashboard_outline") }
			Spacer(GlanceModifier.height(8.dp))
			Keys(more.take(8), 4, true, 20.dp)
		}
		else -> WSurface(colors, WLook.Card, padding = 12.dp) {
			Box(GlanceModifier.clickable(open)) { WLabel(pc ?: "Commands", colors.muted, "view_dashboard_outline") }
			Spacer(GlanceModifier.height(8.dp))
			Keys(picked.take(4), 2, false, 22.dp)
		}
	}
}

class TileAction : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val app = app(context)
		val id = parameters[TARGET] ?: return
		if (!Widgets.ready(app)) return
		val pc = Widgets.pc(app)
		// the state the tile toggles from
		val quick = withTimeoutOrNull(3_000) { app.core.topic(pc, "quick").first { it != null } }?.let(Quick::of)
		val recording = if (id == Tiles.RECORD.id) withTimeoutOrNull(3_000) { app.core.topic(pc, "recording").first { it != null } }?.let(Recording::of) else null
		app.remote.runTile(id, quick, recording)
		delay(600)
		val after = withTimeoutOrNull(3_000) { app.core.topic(pc, "quick").first { it != null } }?.let(Quick::of)
		val lit = app.cache.lit().toMutableSet()
		for (each in listOf(Tiles.DND.id, Tiles.AWAKE.id, Tiles.BLUETOOTH.id)) {
			when (Tiles.active(each, after, null, emptyList())) {
				true -> lit += each
				false -> lit -= each
				null -> Unit
			}
		}
		if (id == Tiles.RECORD.id) if (recording?.active == true) lit -= id else lit += id
		app.cache.lit(lit)
		Widgets.update(app)
	}
}

class CommandsWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = CommandsWidget()
}

// ── the PC: wake or lock ────────────────────────────────────────────────────
/** One power key (1×1), name and key (2×1), state large (2×2), every PC with its key (4×1, 4×2). */
class PcWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		val palette = app.palette.value
		val all = app.cache.pcs()
		val pc = all.firstOrNull { it.id == Widgets.pc(app) } ?: all.firstOrNull()
		provideContent { PcContent(WColors(palette, AppAccent.Remote), pc, all, context) }
	}
}

private fun power(pc: WidgetCache.PcLook) = actionRunCallback<PcAction>(actionParametersOf(TARGET to pc.id, ACTION to if (pc.awake) "lock" else "wake"))

@Composable
private fun PcContent(colors: WColors, pc: WidgetCache.PcLook?, all: List<WidgetCache.PcLook>, context: Context) {
	val size = WSize.current
	val open = actionStartActivity(Widgets.open(context, "pc", pc?.id.orEmpty()))
	val awake = pc?.awake == true
	val state = if (awake) colors.green else colors.faint
	@Composable
	fun PowerKey(one: WidgetCache.PcLook, size: Dp) {
		if (!one.steer) return
		Key(if (one.awake) "lock_outline" else "power", if (one.awake) colors.accent else colors.green, false, size * 0.5f, colors, GlanceModifier.size(size).clickable(power(one)))
	}
	when (size) {
		WSize.S11 -> WSurface(colors, if (awake) WLook.Tone else WLook.Card, WShape.Round, onClick = pc?.let { power(it) } ?: open, padding = 8.dp) {
			Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph(if (awake) "lock_outline" else "power", 28.dp, if (awake) colors.accent else colors.green) }
		}
		WSize.S21 -> WSurface(colors, WLook.Card, WShape.Pill, onClick = open, padding = 10.dp) {
			Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
				Spacer(GlanceModifier.width(6.dp))
				Column(GlanceModifier.defaultWeight()) {
					WText(pc?.name ?: "PC", colors.fg, 14f, bold = true)
					WText(if (awake) "Awake" else "Asleep", state, 12f)
				}
				if (pc != null) PowerKey(pc, 40.dp)
			}
		}
		WSize.S41, WSize.S42 -> WSurface(colors, WLook.Card, onClick = open, padding = 12.dp) {
			val shown = if (size == WSize.S41) all.take(2) else all.take(4)
			for ((index, one) in shown.withIndex()) {
				if (index > 0) Spacer(GlanceModifier.height(6.dp))
				Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
					WGlyph(if (one.kind == "laptop") "laptop" else "monitor", 20.dp, if (one.awake) colors.accent else colors.faint)
					Spacer(GlanceModifier.width(10.dp))
					WText(one.name, colors.fg, 14f, bold = true, modifier = GlanceModifier.defaultWeight())
					WText(if (one.awake) "Awake" else "Asleep", if (one.awake) colors.green else colors.muted, 12f)
					Spacer(GlanceModifier.width(10.dp))
					PowerKey(one, 34.dp)
				}
			}
		}
		else -> WSurface(colors, if (awake) WLook.Tone else WLook.Card, onClick = open, padding = 14.dp) {
			WLabel(pc?.name ?: "PC", colors.muted, if (pc?.kind == "laptop") "laptop" else "monitor")
			Spacer(GlanceModifier.defaultWeight())
			WText(if (awake) "Awake" else "Asleep", if (awake) colors.green else colors.fg, 20f, bold = true)
			Spacer(GlanceModifier.height(8.dp))
			if (pc != null) PowerKey(pc, 44.dp)
		}
	}
}

class PcAction : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val app = app(context)
		val pc = parameters[TARGET] ?: return
		if (!Widgets.ready(app)) return
		when (parameters[ACTION]) {
			"wake" -> app.remote.wake(pc)
			"lock" -> if (runCatching { app.core.call(pc, "session", "lock") }.isFailure) app.remote.powerCommand(pc, "lock")
		}
		app.remote.refreshPower()
		delay(300)
		app.cache.pcs(app.remote.pcs.value)
		Widgets.update(app)
	}
}

class PcWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = PcWidget()
}

// ── the trackpad ────────────────────────────────────────────────────────────
/** Straight into the trackpad: a cookie (1×1), a pill (2×1), the pad with its name (2×2), trackpad · keyboard · media (4×1). */
class TrackpadWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		val palette = app.palette.value
		val pc = app.cache.pcs().let { list -> list.firstOrNull { it.id == Widgets.pc(app) } ?: list.firstOrNull() }
		provideContent { TrackpadContent(WColors(palette, AppAccent.Remote), pc?.name, context) }
	}
}

@Composable
private fun TrackpadContent(colors: WColors, pc: String?, context: Context) {
	val pad = actionStartActivity(Widgets.open(context, "touchpad"))
	when (WSize.current) {
		WSize.S11 -> WSurface(colors, WLook.Solid, WShape.Cookie, onClick = pad, padding = 6.dp) {
			Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph("gesture_tap", 30.dp, colors.onAccent) }
		}
		WSize.S21 -> WSurface(colors, WLook.Solid, WShape.Pill, onClick = pad, padding = 10.dp) {
			Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
				Spacer(GlanceModifier.width(8.dp))
				WGlyph("gesture_tap", 26.dp, colors.onAccent)
				Spacer(GlanceModifier.width(10.dp))
				WText("Trackpad", colors.onAccent, 15f, bold = true)
			}
		}
		WSize.S41 -> WSurface(colors, WLook.Card, padding = 10.dp) {
			Row(GlanceModifier.fillMaxSize()) {
				for ((index, entry) in listOf(Triple("gesture_tap", "Trackpad", "touchpad"), Triple("keyboard_outline", "Keyboard", "keyboard"), Triple("music", "Media", "media")).withIndex()) {
					if (index > 0) Spacer(GlanceModifier.width(8.dp))
					val (icon, label, what) = entry
					Key(icon, if (index == 0) colors.accent else colors.muted, index == 0, 20.dp, colors, GlanceModifier.defaultWeight().fillMaxHeight().clickable(actionStartActivity(Widgets.open(context, what))), label)
				}
			}
		}
		else -> WSurface(colors, WLook.Ink, onClick = pad, padding = 14.dp) {
			WLabel(pc ?: "Trackpad", colors.secondary(WLook.Ink), "monitor")
			Spacer(GlanceModifier.defaultWeight())
			WGlyph("gesture_tap", 40.dp, colors.accent)
			Spacer(GlanceModifier.height(6.dp))
			WText("Trackpad", colors.content(WLook.Ink), 16f, bold = true)
		}
	}
}

class TrackpadWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = TrackpadWidget()
}
