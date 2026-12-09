package dev.pshell.music.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.glance.action.ActionParameters.Key
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import dev.pshell.music.App
import dev.pshell.music.MainActivity
import dev.pshell.music.Shown
import dev.pshell.music.data.Lrc
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the widgets show (screen 8): the player, the sung line, the recognize button. */
data class Look(val title: String = "", val sub: String = "", val playing: Boolean = false, val cover: Bitmap? = null, val line: String = "")

object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var pending: Job? = null
	private var coverOf = ""
	val look = MutableStateFlow(Look())

	/** the player widget again (what plays, the palette); the cover is fetched when the song changed */
	fun update(app: App) {
		pending?.cancel()
		pending = scope.launch {
			delay(400)
			val shown = withContext(Dispatchers.Main) { app.shown.value }
			val song = app.songOf(shown)
			val title = app.title(shown)
			val sub = when (shown) {
				is Shown.Phone -> listOf(shown.now.artist.ifEmpty { song?.artist.orEmpty() }, "This phone").filter { it.isNotEmpty() }.joinToString(" · ")
				is Shown.Pc -> listOf(shown.play.artist, shown.play.name).filter { it.isNotEmpty() }.joinToString(" · ")
				Shown.Nothing -> ""
			}
			val coverPath = song?.let { app.repo.library.value.albumOf(it)?.cover ?: it.path }.orEmpty()
			var cover = look.value.cover
			if (coverPath != coverOf) {
				coverOf = coverPath
				cover = if (coverPath.isEmpty()) null else runCatching {
					app.images.execute(ImageRequest.Builder(app).data(app.repo.nas.coverUrl(coverPath)).size(192).allowHardware(false).build()).image?.toBitmap()
				}.getOrNull()
			}
			look.value = look.value.copy(title = title, sub = sub, playing = app.playing(shown), cover = cover)
			runCatching { PlayerWidget().updateAll(app) }
			runCatching { RecognizeWidget().updateAll(app) }
			updateLine(app)
		}
	}

	/** the lyrics widget's line */
	fun updateLine(app: App) {
		scope.launch {
			val shown = withContext(Dispatchers.Main) { app.shown.value }
			val words = app.words.value
			val line = if (words.synced) withContext(Dispatchers.Main) { Lrc.current(words.lines, app.positionOf(shown)) } else ""
			look.value = look.value.copy(line = line.ifEmpty { app.title(shown) })
			runCatching { LyricsWidget().updateAll(app) }
		}
	}

	fun open(context: Context, what: String): Intent =
		Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra(MainActivity.EXTRA_OPEN, what)
}

/** An icon of the shell as a picture: widgets cannot use the app's icon font. */
private fun glyph(context: Context, name: String, size: Dp, color: Color): ImageProvider {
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

private fun style(color: Color, size: Float, bold: Boolean = false) =
	TextStyle(color = ColorProvider(color), fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)

private val COMMAND = Key<String>("command")

/** prev / play-pause / next of what is shown (the phone or a PC) */
class Control : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val app = context.applicationContext as App
		withContext(Dispatchers.Main) {
			when (parameters[COMMAND]) {
				"previous" -> app.previous()
				"next" -> app.next()
				else -> app.toggle()
			}
		}
	}
}

@Composable
private fun Button(context: Context, palette: Palette, icon: String, size: Dp, command: String) {
	Image(glyph(context, icon, size, palette.fg), icon, GlanceModifier.size(size + 12.dp).padding(6.dp).clickable(actionRunCallback<Control>(actionParametersOf(COMMAND to command))))
}

/** `.w.s41`: cover, title, artist · device, prev / pause / next */
class PlayerWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val palette = app.palette.collectAsStateCompat()
			val look = Widgets.look.collectAsStateCompat()
			Row(
				GlanceModifier.fillMaxSize().background(ColorProvider(palette.widget)).cornerRadius(26.dp).padding(10.dp)
					.clickable(actionStartActivity(Widgets.open(context, "now"))),
				verticalAlignment = Alignment.CenterVertically,
			) {
				val cover = look.cover
				if (cover != null) Image(ImageProvider(cover), null, GlanceModifier.size(56.dp).cornerRadius(14.dp))
				else Box(GlanceModifier.size(56.dp).background(ColorProvider(palette.surface2)).cornerRadius(14.dp), contentAlignment = Alignment.Center) {
					Image(glyph(context, "music", 26.dp, palette.muted), null, GlanceModifier.size(26.dp))
				}
				Spacer(GlanceModifier.width(12.dp))
				Column(GlanceModifier.defaultWeight()) {
					Text(look.title.ifEmpty { "Music" }, style = style(palette.fg, 14.5f, bold = true), maxLines = 1)
					if (look.sub.isNotEmpty()) Text(look.sub, style = style(palette.muted, 12f), maxLines = 1)
				}
				Button(context, palette, "skip_previous", 24.dp, "previous")
				Button(context, palette, if (look.playing) "pause" else "play", 28.dp, "toggle")
				Button(context, palette, "skip_next", 24.dp, "next")
			}
		}
	}
}

/** `.w.s41`: the line that is sung */
class LyricsWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val palette = app.palette.collectAsStateCompat()
			val look = Widgets.look.collectAsStateCompat()
			Row(
				GlanceModifier.fillMaxSize().background(ColorProvider(palette.widget)).cornerRadius(26.dp).padding(horizontal = 14.dp)
					.clickable(actionStartActivity(Widgets.open(context, "lyrics"))),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Image(glyph(context, "text_box_outline", 20.dp, palette.primary), null, GlanceModifier.size(20.dp))
				Spacer(GlanceModifier.width(10.dp))
				Text(look.line.ifEmpty { "Music" }, style = style(palette.fg, 14f, bold = true), maxLines = 2)
			}
		}
	}
}

/** `.w.s11`: listen and name the song */
class RecognizeWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			val palette = app.palette.collectAsStateCompat()
			Column(
				GlanceModifier.fillMaxSize().background(ColorProvider(palette.widget)).cornerRadius(26.dp).clickable(actionStartActivity(Widgets.open(context, "recognize"))),
				verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally,
			) {
				Image(glyph(context, "ear_hearing", 28.dp, palette.primary), null, GlanceModifier.size(28.dp))
				Text("Recognize", GlanceModifier.padding(top = 4.dp), style = style(palette.fg, 12f), maxLines = 1)
			}
		}
	}
}

@Composable
private fun <T> MutableStateFlow<T>.collectAsStateCompat(): T = collectAsState().value

class PlayerWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = PlayerWidget()
}

class LyricsWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = LyricsWidget()
}

class RecognizeWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = RecognizeWidget()
}
