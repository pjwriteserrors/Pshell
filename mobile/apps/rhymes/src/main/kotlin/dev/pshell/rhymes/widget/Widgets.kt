package dev.pshell.rhymes.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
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
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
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
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import dev.pshell.rhymes.App
import dev.pshell.rhymes.IdeaActivity
import dev.pshell.rhymes.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The home screen widgets (mockup screen 8): today's word and beat, the last song, a quick idea. */
object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var pending: Job? = null

	fun update(context: Context) {
		val app = context.applicationContext
		pending?.cancel()
		pending = scope.launch {
			delay(500)
			for (widget in listOf(TodayWidget(), SongWidget(), IdeaWidget())) runCatching { widget.updateAll(app) }
		}
	}

	fun open(context: Context, key: String, configure: Intent.() -> Unit = {}): Intent =
		Intent(context, MainActivity::class.java).setData(Uri.parse("pshell-rhymes://$key"))
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).apply(configure)
}

/** Pulls the library now and then, so the widgets show what was written elsewhere. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	override suspend fun doWork(): Result {
		val app = applicationContext as App
		app.repo.refresh()
		Widgets.update(app)
		return Result.success()
	}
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

/** A rounded square of a colour with an icon on it (the play button). */
private fun tile(context: Context, name: String, size: Dp, background: Color, foreground: Color): ImageProvider {
	val pixels = (size.value * context.resources.displayMetrics.density).toInt().coerceAtLeast(8)
	val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
	val canvas = Canvas(bitmap)
	canvas.drawRoundRect(0f, 0f, pixels.toFloat(), pixels.toFloat(), pixels * 0.36f, pixels * 0.36f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = background.toArgb() })
	val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		typeface = ResourcesCompat.getFont(context, dev.pshell.lib.ui.R.font.symbols)
		textSize = pixels * 0.56f
		color = foreground.toArgb()
		textAlign = Paint.Align.CENTER
	}
	val metrics = paint.fontMetrics
	canvas.drawText(Icons[name], pixels / 2f, pixels / 2f - (metrics.ascent + metrics.descent) / 2f, paint)
	return ImageProvider(bitmap)
}

private fun provider(color: Color) = ColorProvider(color)

private fun style(color: Color, size: Float, bold: Boolean = false) =
	TextStyle(color = provider(color), fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)

private fun app(context: Context) = context.applicationContext as App

@Composable
private fun Surface(palette: Palette, modifier: GlanceModifier = GlanceModifier, content: @Composable () -> Unit) {
	Box(modifier.fillMaxSize().background(provider(palette.widget)).cornerRadius(26.dp).padding(14.dp)) { content() }
}

@Composable
private fun Title(context: Context, palette: Palette, icon: String, text: String) {
	Row(verticalAlignment = Alignment.CenterVertically) {
		Image(glyph(context, icon, 14.dp, palette.muted), null, GlanceModifier.size(14.dp))
		Spacer(GlanceModifier.width(6.dp))
		Text(text, style = style(palette.muted, 12f), maxLines = 1)
	}
}

// ── today's word and beat, 2×2 ───────────────────────────────────────────────
class TodayWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val day = app.repo.library.collectAsState().value.today
			val info = day?.day
			val open = actionStartActivity(Widgets.open(context, "daily") { putExtra(MainActivity.EXTRA_TAB, "daily") })
			val play = actionStartActivity(Widgets.open(context, "daily/play") { putExtra(MainActivity.EXTRA_PLAY, true) })
			Surface(palette, GlanceModifier.clickable(open)) {
				Column(GlanceModifier.fillMaxSize()) {
					Title(context, palette, "fire", "Today")
					Spacer(GlanceModifier.height(8.dp))
					Text(info?.word?.ifEmpty { "–" } ?: "–", style = style(palette.fg, 26f, bold = true), maxLines = 1)
					Text(info?.category?.let { if (it.isNotEmpty()) "$it type" else "" }.orEmpty(), style = style(palette.muted, 11.5f), maxLines = 1)
					Spacer(GlanceModifier.defaultWeight())
					Row(GlanceModifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
						Image(tile(context, "play", 36.dp, palette.primary, palette.onPrimary), "Play", GlanceModifier.size(36.dp).clickable(play))
					}
				}
			}
		}
	}
}

// ── the last song, 2×2: go on writing ────────────────────────────────────────
class SongWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val library = app.repo.library.collectAsState().value
			val last = app.repo.prefs.getString("last", null)?.let { library.byId[it] } ?: library.songs.firstOrNull()
			val open = actionStartActivity(Widgets.open(context, "song/${last?.id}") { putExtra(MainActivity.EXTRA_SONG, last?.id ?: "") })
			Surface(palette, GlanceModifier.clickable(open)) {
				Column(GlanceModifier.fillMaxSize()) {
					Title(context, palette, "music_note", last?.title ?: "Songs")
					Spacer(GlanceModifier.height(10.dp))
					val lines = last?.written?.lines.orEmpty().takeLast(2)
					lines.forEachIndexed { index, line ->
						Text(line, GlanceModifier.padding(bottom = 4.dp), style = style(if (index == lines.lastIndex) palette.fg else palette.muted, 12.5f), maxLines = 2)
					}
				}
			}
		}
	}
}

// ── a quick idea, 4×1 ────────────────────────────────────────────────────────
class IdeaWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val type = actionStartActivity(Intent(context, IdeaActivity::class.java).setData(Uri.parse("pshell-rhymes://idea")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
			val say = actionStartActivity(Intent(context, IdeaActivity::class.java).setData(Uri.parse("pshell-rhymes://idea/voice")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(IdeaActivity.EXTRA_VOICE, true))
			Surface(palette, GlanceModifier.clickable(type)) {
				Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
					Image(glyph(context, "lightbulb_outline", 20.dp, palette.amber), null, GlanceModifier.size(20.dp))
					Spacer(GlanceModifier.width(10.dp))
					Text("Idea…", GlanceModifier.defaultWeight(), style = style(palette.muted, 13.5f), maxLines = 1)
					Image(glyph(context, "microphone_outline", 20.dp, palette.muted), "Say it", GlanceModifier.size(20.dp).clickable(say))
				}
			}
		}
	}
}

class TodayWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = TodayWidget()
}

class SongWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = SongWidget()
}

class IdeaWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = IdeaWidget()
}
