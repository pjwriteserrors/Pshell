package dev.pshell.remote.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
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
import kotlinx.serialization.json.JsonPrimitive

/**
 * The home screen widgets (mockup screen 8): media 4×2, command tiles 2×2,
 * scenes 2×1, the PC 2×1. They draw [WidgetCache]; their buttons go through
 * the base app like the app's own and refresh what they show.
 */
object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var pending: Job? = null

	fun update(context: Context) {
		val app = context.applicationContext
		pending?.cancel()
		pending = scope.launch {
			delay(400)
			for (widget in listOf(MediaWidget(), CommandsWidget(), ScenesWidget(), PcWidget())) runCatching { widget.updateAll(app) }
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
private fun artBitmap(path: String, max: Int = 256): Bitmap? {
	val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
	BitmapFactory.decodeFile(path, bounds)
	if (bounds.outWidth <= 0) return null
	var sample = 1
	while (bounds.outWidth / (sample * 2) >= max || bounds.outHeight / (sample * 2) >= max) sample *= 2
	return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
}

/** An icon of the shell as a picture: widgets cannot use the app's icon font. */
fun glyph(context: Context, name: String, size: Dp, color: Color): ImageProvider {
	val pixels = (size.value * context.resources.displayMetrics.density).toInt().coerceAtLeast(8)
	val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
	val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		typeface = ResourcesCompat.getFont(context, dev.pshell.lib.ui.R.font.symbols)
		textSize = pixels * 0.92f
		this.color = color.toArgb()
		textAlign = Paint.Align.CENTER
	}
	val metrics = paint.fontMetrics
	Canvas(bitmap).drawText(Icons[name], pixels / 2f, pixels / 2f - (metrics.ascent + metrics.descent) / 2f, paint)
	return ImageProvider(bitmap)
}

private fun provider(color: Color) = ColorProvider(color)

private fun style(color: Color, size: Float, bold: Boolean = false) =
	TextStyle(color = provider(color), fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)

private fun app(context: Context) = context.applicationContext as App

/** `.w` */
@Composable
private fun Surface(palette: Palette, modifier: GlanceModifier = GlanceModifier, content: @Composable () -> Unit) {
	Box(modifier.fillMaxSize().background(provider(palette.widget)).cornerRadius(26.dp).padding(14.dp)) { content() }
}

/** `.w .wt` */
@Composable
private fun Title(context: Context, palette: Palette, icon: String, text: String) {
	Row(verticalAlignment = Alignment.CenterVertically) {
		Image(glyph(context, icon, 14.dp, palette.muted), null, GlanceModifier.size(14.dp))
		Spacer(GlanceModifier.width(6.dp))
		Text(text, style = style(palette.muted, 12f), maxLines = 1)
	}
}

/** a square button of a widget (`.lk`) */
@Composable
private fun Key(context: Context, palette: Palette, icon: String, on: Boolean, size: Dp, modifier: GlanceModifier) {
	Box(modifier.background(provider(if (on) palette.primarySoft else palette.surface3)).cornerRadius(14.dp), contentAlignment = Alignment.Center) {
		Image(glyph(context, icon, size, if (on) palette.primary else palette.fg), null, GlanceModifier.size(size))
	}
}

private val ACTION = ActionParameters.Key<String>("action")
private val TARGET = ActionParameters.Key<String>("target")

// ── media 4×2 ───────────────────────────────────────────────────────────────
class MediaWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		val palette = app.palette.value
		val playing = app.cache.playing()
		val art = runCatching { artBitmap(app.cache.artFile.path) }.getOrNull()
		provideContent {
			Surface(palette, GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "media")))) {
				Column(GlanceModifier.fillMaxSize()) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						if (art != null) Image(ImageProvider(art), null, GlanceModifier.size(62.dp).cornerRadius(18.dp), contentScale = ContentScale.Crop)
						else Box(GlanceModifier.size(62.dp).background(provider(palette.surface3)).cornerRadius(18.dp), contentAlignment = Alignment.Center) {
							Image(glyph(context, "music", 26.dp, palette.muted), null, GlanceModifier.size(26.dp))
						}
						Spacer(GlanceModifier.width(12.dp))
						Column(GlanceModifier.defaultWeight()) {
							Text(playing?.title ?: "Nothing plays", style = style(palette.fg, 14.5f, true), maxLines = 1)
							Text(listOfNotNull(playing?.artist?.takeIf { it.isNotEmpty() }, playing?.pc?.takeIf { it.isNotEmpty() }).joinToString(" · "), style = style(palette.muted, 12f), maxLines = 1)
						}
					}
					Spacer(GlanceModifier.defaultWeight())
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
						Control(context, palette, "skip_previous", "previous")
						Spacer(GlanceModifier.width(18.dp))
						Box(
							GlanceModifier.size(48.dp).background(provider(palette.primary)).cornerRadius(18.dp)
								.clickable(actionRunCallback<MediaAction>(actionParametersOf(ACTION to "playPause"))),
							contentAlignment = Alignment.Center,
						) { Image(glyph(context, if (playing?.playing == true) "pause" else "play", 26.dp, palette.onPrimary), null, GlanceModifier.size(26.dp)) }
						Spacer(GlanceModifier.width(18.dp))
						Control(context, palette, "skip_next", "next")
						Spacer(GlanceModifier.width(18.dp))
						Box(GlanceModifier.size(40.dp).clickable(actionStartActivity(Widgets.open(context, "media"))), contentAlignment = Alignment.Center) {
							Image(glyph(context, "volume_medium", 24.dp, palette.muted), null, GlanceModifier.size(24.dp))
						}
					}
				}
			}
		}
	}

	@Composable
	private fun Control(context: Context, palette: Palette, icon: String, action: String) {
		Box(GlanceModifier.size(40.dp).clickable(actionRunCallback<MediaAction>(actionParametersOf(ACTION to action))), contentAlignment = Alignment.Center) {
			Image(glyph(context, icon, 26.dp, palette.fg), null, GlanceModifier.size(26.dp))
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

// ── command tiles 2×2 ───────────────────────────────────────────────────────
class CommandsWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		val palette = app.palette.value
		val known = (Tiles.BUILTIN + Tiles.STREAM + app.cache.commands()).associateBy { it.id }
		val tiles = app.remote.widgetTiles.value.mapNotNull { known[it] }.take(4)
		val lit = app.cache.lit()
		val pc = app.cache.pcs().firstOrNull { it.id == Widgets.pc(app) }
		provideContent {
			Surface(palette) {
				Column(GlanceModifier.fillMaxSize()) {
					Box(GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "commands")))) {
						Title(context, palette, "view_dashboard_outline", pc?.name ?: "Commands")
					}
					Spacer(GlanceModifier.height(10.dp))
					for (row in tiles.chunked(2)) {
						Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
							row.forEachIndexed { index, tile ->
								if (index > 0) Spacer(GlanceModifier.width(8.dp))
								Key(context, palette, tile.icon, tile.id in lit, 19.dp, GlanceModifier.defaultWeight().fillMaxSize().clickable(action(context, tile)))
							}
							if (row.size == 1) {
								Spacer(GlanceModifier.width(8.dp))
								Spacer(GlanceModifier.defaultWeight())
							}
						}
						Spacer(GlanceModifier.height(8.dp))
					}
				}
			}
		}
	}

	private fun action(context: Context, tile: Tile) =
		if (tile.id == Tiles.STREAM.id) actionStartActivity(Widgets.open(context, "stream"))
		else if (tile.id == Tiles.BRIGHTNESS.id) actionStartActivity(Widgets.open(context, "commands"))
		else actionRunCallback<TileAction>(actionParametersOf(TARGET to tile.id))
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

// ── scenes 2×1 ──────────────────────────────────────────────────────────────
class ScenesWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		val palette = app.palette.value
		val scenes = app.cache.scenes()
		val current = app.remote.prefs.getString("scene:${Widgets.pc(app)}", null)
		provideContent {
			Surface(palette, GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "canvas")))) {
				Column(GlanceModifier.fillMaxSize()) {
					Title(context, palette, "monitor_multiple", "Scenes")
					Spacer(GlanceModifier.height(8.dp))
					Row {
						scenes.take(3).forEachIndexed { index, scene ->
							if (index > 0) Spacer(GlanceModifier.width(6.dp))
							val on = scene.id == current
							Box(
								GlanceModifier.height(26.dp).background(provider(if (on) palette.primarySoft else palette.surface2)).cornerRadius(13.dp).padding(horizontal = 10.dp)
									.clickable(actionRunCallback<SceneAction>(actionParametersOf(TARGET to scene.id))),
								contentAlignment = Alignment.Center,
							) { Text(scene.name, style = style(if (on) palette.primary else palette.fg, 12f, on), maxLines = 1) }
						}
					}
				}
			}
		}
	}
}

class SceneAction : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val app = app(context)
		val scene = parameters[TARGET] ?: return
		if (!Widgets.ready(app)) return
		val pc = Widgets.pc(app)
		if (app.remote.canvasCommand(pc, mapOf("action" to JsonPrimitive("scene"), "scene" to JsonPrimitive(scene)))) {
			app.remote.prefs.edit().putString("scene:$pc", scene).apply()
		}
		Widgets.update(app)
	}
}

class ScenesWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = ScenesWidget()
}

// ── the PC 2×1: wake or lock ────────────────────────────────────────────────
class PcWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		val palette = app.palette.value
		val pc = app.cache.pcs().let { list -> list.firstOrNull { it.id == Widgets.pc(app) } ?: list.firstOrNull() }
		provideContent {
			Surface(palette, GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "pc", pc?.id.orEmpty())))) {
				Column(GlanceModifier.fillMaxSize()) {
					Title(context, palette, if (pc?.kind == "laptop") "laptop" else "monitor", pc?.name ?: "PC")
					Spacer(GlanceModifier.defaultWeight())
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						Box(GlanceModifier.size(8.dp).background(provider(if (pc?.awake == true) palette.green else palette.faint)).cornerRadius(4.dp)) {}
						Spacer(GlanceModifier.width(8.dp))
						Text(if (pc?.awake == true) "Awake" else "Asleep", GlanceModifier.defaultWeight(), style = style(palette.fg, 13f), maxLines = 1)
						if (pc != null && pc.steer) Key(
							context, palette, if (pc.awake) "lock_outline" else "power_plug", false, 15.dp,
							GlanceModifier.size(30.dp).clickable(actionRunCallback<PcAction>(actionParametersOf(TARGET to pc.id, ACTION to if (pc.awake) "lock" else "wake"))),
						)
					}
				}
			}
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
