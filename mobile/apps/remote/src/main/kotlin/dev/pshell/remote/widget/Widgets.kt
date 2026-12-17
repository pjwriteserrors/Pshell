package dev.pshell.remote.widget

import dev.pshell.lib.ui.tr
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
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

/** the cover darkened all over and more towards the bottom, so text on it reads */
private fun scrimmed(art: Bitmap): Bitmap {
	val out = art.copy(Bitmap.Config.ARGB_8888, true)
	val canvas = android.graphics.Canvas(out)
	canvas.drawColor(0x66000000)
	val paint = android.graphics.Paint().apply {
		shader = android.graphics.LinearGradient(0f, out.height * 0.3f, 0f, out.height.toFloat(), 0x00000000, 0xB3000000.toInt(), android.graphics.Shader.TileMode.CLAMP)
	}
	canvas.drawRect(0f, 0f, out.width.toFloat(), out.height.toFloat(), paint)
	return out
}

private val ACTION = ActionParameters.Key<String>("action")
private val TARGET = ActionParameters.Key<String>("target")

/** a command key that fills its cell, filled in its colour when on */
@Composable
private fun CmdKey(icon: String, color: Color, on: Boolean, glyph: Dp, colors: WColors, modifier: GlanceModifier, label: String? = null) {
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
/** docs/mockups/redesign/remote-widgets.html › Media: 1×1 · 2×1 · 3×1 · 5×1 · 2×2 · 3×2 · 5×2 · 5×4 */
class MediaWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42, WSize.S44)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		val palette = app.palette.value
		val playing = app.cache.playing()
		val art = runCatching { artBitmap(app.cache.artFile.path) }.getOrNull()
		provideContent { MediaContent(WColors(palette, AppAccent.Remote), playing, art, actionStartActivity(Widgets.open(context, "media"))) }
	}
}

private fun control(action: String) = actionRunCallback<MediaAction>(actionParametersOf(ACTION to action))

private val LIGHT = Color(0xFFFFF4EE)
private val DARK = Color(0xFF2A120A)

@Composable
private fun PlayKey(playing: Boolean, size: Dp = 44.dp) = Key(if (playing) "pause" else "play", LIGHT, DARK, control("playPause"), size)

@Composable
private fun ControlIcon(icon: String, action: String, size: Dp, color: Color) {
	Box(GlanceModifier.size(size + 12.dp).clickable(control(action)), contentAlignment = Alignment.Center) { WGlyph(icon, size, color) }
}

@Composable
private fun Cover(art: Bitmap?, size: Dp, colors: WColors) {
	val context = LocalContext.current
	if (art != null) Image(ImageProvider(roundArt(context, art, size)), null, GlanceModifier.size(size))
	else Tile("music", colors.accent, size)
}

@Composable
private fun MediaContent(colors: WColors, playing: WidgetCache.Playing?, art: Bitmap?, open: Action) {
	val look = if (art != null) WLook.Art else WLook.Ink
	val fg = colors.content(look)
	val muted = colors.secondary(look)
	val title = playing?.title ?: tr("Nothing plays")
	val artist = playing?.artist.orEmpty()
	val pc = playing?.pc?.ifEmpty { null } ?: tr("PC")
	val sub = listOf(artist, pc).filter { it.isNotEmpty() }.joinToString(" · ")
	val isPlaying = playing?.playing == true
	when (WSize.current) {
		WSize.S11, WSize.S12 -> Single(colors.palette.surface, WShape.Round, control("playPause"), art) {
			Key(if (isPlaying) "pause" else "play", LIGHT, DARK, null, 34.dp, round = true)
		}
		WSize.S21 -> WSurface(colors, look, WShape.Rounded, art, open, 10.dp) {
			Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
				PlayKey(isPlaying, 36.dp)
				HGap(10.dp)
				Column(GlanceModifier.defaultWeight()) {
					WText(title, fg, 14f, bold = true)
					WText(artist.ifEmpty { pc }, muted, 11.5f)
				}
			}
		}
		WSize.S31 -> Line(colors, WLook.Ink, open, title, sub, lead = { Cover(art, 48.dp, colors) }, end = { PlayKey(isPlaying, 36.dp) })
		WSize.S41 -> Line(colors, WLook.Ink, open, title, sub, lead = { Cover(art, 52.dp, colors) }, end = {
			ControlIcon("skip_previous", "previous", 24.dp, colors.secondary(WLook.Ink))
			PlayKey(isPlaying)
			ControlIcon("skip_next", "next", 24.dp, colors.secondary(WLook.Ink))
		})
		WSize.S22, WSize.S32, WSize.S42, WSize.S43 -> {
			val width = LocalSize.current.width
			// a cover beside the text only where both have room; otherwise the cover is the background
			val thumb = art != null && width >= 300.dp
			val back = if (thumb) null else art?.let(::scrimmed)
			val surface = if (thumb || art == null) WLook.Ink else WLook.Art
			val ink = colors.content(surface)
			val inkMuted = colors.secondary(surface)
			val big = width >= 175.dp
			WSurface(colors, surface, WShape.Rounded, back, open, 14.dp) {
				Tapped(open) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						if (thumb) {
							Cover(art, 128.dp, colors)
							HGap(14.dp)
						}
						Column(GlanceModifier.defaultWeight().fillMaxHeight()) {
							Head("monitor", pc, inkMuted)
							Fill()
							WText(title, ink, if (big) 18f else 15f, bold = true, maxLines = 2)
							if (sub.isNotEmpty()) WText(if (big) sub else artist.ifEmpty { pc }, inkMuted, 12f)
							Gap(8.dp)
							Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
								ControlIcon("skip_previous", "previous", if (big) 26.dp else 22.dp, ink)
								Spacer(GlanceModifier.defaultWeight())
								PlayKey(isPlaying, if (big) 48.dp else 40.dp)
								Spacer(GlanceModifier.defaultWeight())
								ControlIcon("skip_next", "next", if (big) 26.dp else 22.dp, ink)
							}
						}
					}
				}
			}
		}
		else -> WSurface(colors, WLook.Ink, WShape.Rounded, null, open, 18.dp) {
			val ink = colors.content(WLook.Ink)
			val inkMuted = colors.secondary(WLook.Ink)
			Head("monitor", pc, inkMuted)
			Fill()
			Row(GlanceModifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { Cover(art, 150.dp, colors) }
			Gap(12.dp)
			Row(GlanceModifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { WText(title, ink, 20f, bold = true) }
			Row(GlanceModifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { WText(artist, inkMuted, 13f) }
			Fill()
			Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
				ControlIcon("skip_previous", "previous", 30.dp, ink)
				HGap(18.dp)
				PlayKey(isPlaying, 58.dp)
				HGap(18.dp)
				ControlIcon("skip_next", "next", 30.dp, ink)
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
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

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
	val open = actionStartActivity(Widgets.open(context, "commands"))
	@Composable
	fun androidx.glance.layout.ColumnScope.Keys(tiles: List<Tile>, columns: Int, labels: Boolean, glyph: Dp) {
		for ((index, row) in tiles.chunked(columns).withIndex()) {
			if (index > 0) Spacer(GlanceModifier.height(8.dp))
			Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
				row.forEachIndexed { i, tile ->
					if (i > 0) Spacer(GlanceModifier.width(8.dp))
					CmdKey(tile.icon, tileColor(colors, tile.id), tile.id in lit, glyph, colors, GlanceModifier.defaultWeight().fillMaxHeight().clickable(tileAction(context, tile)), if (labels) tile.label.substringBefore(' ') else null)
				}
				repeat(columns - row.size) {
					Spacer(GlanceModifier.width(8.dp))
					Spacer(GlanceModifier.defaultWeight())
				}
			}
		}
	}
	val all = more
	when (WSize.current) {
		WSize.S11, WSize.S12 -> {
			val tile = picked.firstOrNull() ?: Tiles.LOCK
			val color = tileColor(colors, tile.id)
			Single(color.copy(alpha = 0.24f).compositeOver(colors.palette.surface), WShape.Cookie, tileAction(context, tile)) { WGlyph(tile.icon, 26.dp, color) }
		}
		WSize.S21 -> WSurface(colors, WLook.Card, WShape.Rounded, padding = 8.dp) { Keys(all.take(2), 2, false, 22.dp) }
		WSize.S31 -> WSurface(colors, WLook.Card, WShape.Rounded, padding = 8.dp) { Keys(all.take(3), 3, false, 22.dp) }
		WSize.S41 -> WSurface(colors, WLook.Card, WShape.Rounded, padding = 8.dp) { Keys(all.take(5), 5, false, 22.dp) }
		WSize.S22 -> WSurface(colors, WLook.Card, WShape.Rounded, padding = 10.dp) { Keys(all.take(4), 2, false, 24.dp) }
		WSize.S32 -> WSurface(colors, WLook.Card, WShape.Rounded, padding = 10.dp) { Keys(all.take(6), 3, false, 24.dp) }
		else -> WSurface(colors, WLook.Card, WShape.Rounded, padding = 12.dp) {
			Box(GlanceModifier.clickable(open)) { Head("view_dashboard_outline", pc ?: tr("Commands"), colors.muted) }
			Gap(8.dp)
			Keys(all.take(10), 5, true, 20.dp)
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
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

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
	val open = actionStartActivity(Widgets.open(context, "pc", pc?.id.orEmpty()))
	val awake = pc?.awake == true
	@Composable
	fun PowerKey(one: WidgetCache.PcLook, size: Dp = 44.dp) {
		if (!one.steer) return
		if (one.awake) Key("lock_outline", colors.accent, colors.onAccent, power(one), size)
		else Key("power", colors.green.copy(alpha = 0.2f), colors.green, power(one), size)
	}
	fun icon(one: WidgetCache.PcLook?) = if (one?.kind == "laptop") "laptop" else "monitor"
	@Composable
	fun Row1(one: WidgetCache.PcLook) {
		Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
			Tile(icon(one), if (one.awake) colors.accent else colors.faint, 34.dp)
			HGap(10.dp)
			Column(GlanceModifier.defaultWeight()) {
				WText(one.name, colors.fg, 14.5f, bold = true)
				WText(if (one.awake) tr("Awake") else tr("Asleep"), if (one.awake) colors.green else colors.muted, 12f, bold = one.awake)
			}
			PowerKey(one, 36.dp)
		}
	}
	if (pc == null) {
		Line(colors, WLook.Card, open, tr("No PC"), lead = { Tile("monitor", colors.faint) })
		return
	}
	val state = if (awake) tr("Awake") else tr("Asleep")
	val stateColor = if (awake) colors.green else null
	when (WSize.current) {
		WSize.S11, WSize.S12 -> Single(if (awake) colors.accent else colors.green.copy(alpha = 0.22f).compositeOver(colors.palette.surface), WShape.Round, if (pc.steer) power(pc) else open) {
			WGlyph(if (awake) "lock_outline" else "power", 26.dp, if (awake) colors.onAccent else colors.green)
		}
		WSize.S21 -> Line(colors, WLook.Card, open, pc.name, state, stateColor, end = { PowerKey(pc, 36.dp) })
		WSize.S31 -> Line(colors, WLook.Card, open, pc.name, state, stateColor, lead = { Tile(icon(pc), if (awake) colors.accent else colors.faint) }, end = { PowerKey(pc) })
		WSize.S41 -> WSurface(colors, WLook.Card, WShape.Rounded, null, open, 10.dp) {
			Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
				for ((index, one) in all.take(2).withIndex()) {
					if (index > 0) HGap(12.dp)
					Row(GlanceModifier.defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
						Tile(icon(one), if (one.awake) colors.accent else colors.faint, 34.dp)
						HGap(8.dp)
						Column(GlanceModifier.defaultWeight()) {
							WText(one.name, colors.fg, 14f, bold = true)
							WText(if (one.awake) tr("Awake") else tr("Asleep"), if (one.awake) colors.green else colors.muted, 11.5f, bold = one.awake)
						}
						PowerKey(one, 36.dp)
					}
				}
			}
		}
		WSize.S22, WSize.S32 -> {
			val look = if (awake) WLook.Tone else WLook.Card
			val wide = WSize.current == WSize.S32
			val others = all.filter { it.id != pc.id }
			WSurface(colors, look, WShape.Rounded, null, open, 14.dp) {
				Head(icon(pc), pc.name, colors.secondary(look))
				Fill()
				Hero(state, if (wide) 32f else 24f, if (awake) colors.green else colors.content(look))
				Fill()
				Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
					if (wide && pc.steer) {
						if (awake) WideKey("lock_outline", tr("Lock"), colors.accent, colors.onAccent, power(pc))
						else WideKey("power", tr("Wake"), colors.green, colors.palette.bg, power(pc))
					} else PowerKey(pc)
					Spacer(GlanceModifier.defaultWeight())
					if (others.isNotEmpty()) WText(if (wide) others.joinToString(" · ") { "${it.name} ${if (it.awake) tr("awake") else tr("asleep")}" } else "+${others.size}", colors.secondary(look), 12f)
				}
			}
		}
		else -> WSurface(colors, WLook.Card, WShape.Rounded, null, open, 14.dp) {
			Head("devices", "PCs", colors.muted)
			Fill()
			for ((index, one) in all.take(if (WSize.current == WSize.S42) 2 else 4).withIndex()) {
				if (index > 0) Gap(8.dp)
				Row1(one)
			}
			Fill()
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
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32)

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
	val keyboard = actionStartActivity(Widgets.open(context, "keyboard"))
	val on = colors.onAccent
	val soft = on.copy(alpha = 0.14f).compositeOver(colors.accent)
	when (WSize.current) {
		WSize.S11, WSize.S12 -> Single(colors.accent, WShape.Cookie, pad) { WGlyph("gesture_tap", 26.dp, on) }
		WSize.S21 -> WSurface(colors, WLook.Solid, WShape.Rounded, null, pad, 10.dp) {
			Tapped(pad) {
				Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
					WGlyph("gesture_tap", 22.dp, on)
					HGap(8.dp)
					WText(tr("Trackpad"), on, 15f, bold = true)
				}
			}
		}
		WSize.S31 -> Line(colors, WLook.Solid, pad, tr("Trackpad"), pc, lead = { Tile("gesture_tap", on) }, end = { Key("keyboard_outline", on, colors.accent, keyboard) })
		WSize.S41 -> WSurface(colors, WLook.Card, WShape.Rounded, padding = 8.dp) {
			Row(GlanceModifier.fillMaxSize()) {
				for ((index, entry) in listOf(Triple("gesture_tap", "touchpad", true), Triple("keyboard_outline", "keyboard", false), Triple("play_pause", "media", false), Triple("music", "media", false)).withIndex()) {
					if (index > 0) Spacer(GlanceModifier.width(8.dp))
					val (icon, what, lit) = entry
					CmdKey(icon, if (lit) colors.accent else colors.muted, lit, 22.dp, colors, GlanceModifier.defaultWeight().fillMaxHeight().clickable(actionStartActivity(Widgets.open(context, what))))
				}
			}
		}
		WSize.S22 -> WSurface(colors, WLook.Solid, WShape.Rounded, null, pad, 14.dp) {
			Tapped(pad) {
				Head("monitor", pc ?: "PC", on.copy(alpha = 0.75f)) { Key("keyboard_outline", soft, on, keyboard, 30.dp) }
				Fill()
				Row(GlanceModifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { WGlyph("gesture_tap", 44.dp, on) }
				Fill()
				Row(GlanceModifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { WText(tr("Trackpad"), on, 15f, bold = true) }
			}
		}
		else -> WSurface(colors, WLook.Solid, WShape.Rounded, null, pad, 14.dp) {
			Tapped(pad) {
				Head("monitor", pc ?: "PC", on.copy(alpha = 0.75f))
				Fill()
				Row(verticalAlignment = Alignment.CenterVertically) {
					WGlyph("gesture_tap", 40.dp, on)
					HGap(10.dp)
					WText(tr("Trackpad"), on, 18f, bold = true)
				}
				Fill()
				Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
					Key("keyboard_outline", on, colors.accent, keyboard, 36.dp)
					Spacer(GlanceModifier.defaultWeight())
					Key("play_pause", soft, on, control("playPause"), 36.dp)
				}
			}
		}
	}
}

class TrackpadWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = TrackpadWidget()
}
