package dev.pshell.rhymes.widget

import dev.pshell.lib.ui.AppAccent
import dev.pshell.lib.widget.Pics
import dev.pshell.lib.widget.WColors
import dev.pshell.lib.widget.WGlyph
import dev.pshell.lib.widget.WLabel
import dev.pshell.lib.widget.WLook
import dev.pshell.lib.widget.WNumber
import dev.pshell.lib.widget.WShape
import dev.pshell.lib.widget.WSize
import dev.pshell.lib.widget.WSurface
import dev.pshell.lib.widget.WText
import dev.pshell.lib.widget.responsive
import dev.pshell.rhymes.ui.sectionStrip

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

/** the cookie/round button with an icon, as one picture */
@Composable
private fun Shaped(shape: WShape, size: Dp, fill: Color, icon: String, iconColor: Color, action: androidx.glance.action.Action? = null) {
	val context = androidx.glance.LocalContext.current
	Box(GlanceModifier.size(size).then(if (action != null) GlanceModifier.clickable(action) else GlanceModifier), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(context, shape, size, fill)), null, GlanceModifier.size(size))
		WGlyph(icon, size * 0.46f, iconColor)
	}
}

// ── today's word and beat: 1×1 play, 2×1 word pill, 2×2 word + play, 4×1 strip, 4×2 with the beat ──
class TodayWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Rhymes)
			val library = app.repo.library.collectAsState().value
			val day = library.today
			val info = day?.day
			val word = info?.word?.ifEmpty { "–" } ?: "–"
			val kind = info?.category?.let { if (it.isNotEmpty()) "$it type" else "" }.orEmpty()
			val open = actionStartActivity(Widgets.open(context, "daily") { putExtra(MainActivity.EXTRA_TAB, "daily") })
			val play = actionStartActivity(Widgets.open(context, "daily/play") { putExtra(MainActivity.EXTRA_PLAY, true) })
			val streak = library.streak()
			when (WSize.current) {
				WSize.S11 -> WSurface(colors, WLook.Solid, WShape.Cookie, onClick = play, padding = 0.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph("play", 32.dp, colors.onAccent) }
				}
				WSize.S21 -> WSurface(colors, WLook.Ink, WShape.Pill, onClick = open, padding = 8.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText("Today", colors.secondary(WLook.Ink), 11.5f, bold = true)
							WText(word, colors.content(WLook.Ink), 17f, bold = true)
						}
						Shaped(WShape.Round, 46.dp, colors.accent, "play", colors.onAccent, play)
					}
				}
				WSize.S22 -> WSurface(colors, WLook.Ink, onClick = open, padding = 16.dp) {
					WLabel("Today", colors.secondary(WLook.Ink), "fire")
					Spacer(GlanceModifier.height(10.dp))
					WNumber(word, 30f, colors.content(WLook.Ink), weight = 700)
					WText(kind, colors.secondary(WLook.Ink), 12f)
					Spacer(GlanceModifier.defaultWeight())
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						if (streak > 0) WText("$streak days", colors.amber, 12.5f, bold = true, modifier = GlanceModifier.defaultWeight()) else Spacer(GlanceModifier.defaultWeight())
						Shaped(WShape.Cookie, 52.dp, colors.accent, "play", colors.onAccent, play)
					}
				}
				WSize.S41 -> WSurface(colors, WLook.Card, onClick = open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Shaped(WShape.Cookie, 52.dp, colors.accent, "play", colors.onAccent, play)
						Spacer(GlanceModifier.width(14.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(word, colors.fg, 18f, bold = true)
							WText(listOf(kind, info?.credit.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · "), colors.muted, 12f)
						}
						if (streak > 0) Column(horizontalAlignment = Alignment.CenterHorizontally) {
							WNumber("$streak", 20f, colors.amber)
							WText("days", colors.muted, 11f)
						}
					}
				}
				else -> WSurface(colors, WLook.Ink, onClick = open, padding = 18.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel("Today's beat", colors.secondary(WLook.Ink), "fire")
						Spacer(GlanceModifier.defaultWeight())
						if (streak > 0) WText("$streak days", colors.amber, 12f, bold = true)
					}
					Spacer(GlanceModifier.defaultWeight())
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
						Column(GlanceModifier.defaultWeight()) {
							WNumber(word, 36f, colors.content(WLook.Ink), weight = 700)
							WText(listOf(kind, info?.credit.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · "), colors.secondary(WLook.Ink), 12.5f)
						}
						Shaped(WShape.Cookie, 64.dp, colors.accent, "play", colors.onAccent, play)
					}
				}
			}
		}
	}
}

// ── the last song: 2×1 its name, 2×2 last lines, 4×1 strip, 4×2 with its sections ──
class SongWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S21, WSize.S22, WSize.S41, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Rhymes)
			val library = app.repo.library.collectAsState().value
			val last = app.repo.prefs.getString("last", null)?.let { library.byId[it] } ?: library.songs.firstOrNull()
			val open = actionStartActivity(Widgets.open(context, "song/${last?.id}") { putExtra(MainActivity.EXTRA_SONG, last?.id ?: "") })
			val lines = last?.written?.lines.orEmpty()
			val title = last?.title ?: "Songs"
			when (WSize.current) {
				WSize.S21 -> WSurface(colors, WLook.Tone, WShape.Pill, onClick = open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						WGlyph("feather", 24.dp, colors.accent)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(title, colors.fg, 14f, bold = true)
							WText(lines.lastOrNull().orEmpty(), colors.muted, 12f)
						}
					}
				}
				WSize.S22 -> WSurface(colors, WLook.Card, onClick = open, padding = 14.dp) {
					WLabel(title, colors.muted, "feather")
					Spacer(GlanceModifier.defaultWeight())
					val shown = lines.takeLast(3)
					shown.forEachIndexed { index, line -> WText(line, if (index == shown.lastIndex) colors.fg else colors.muted, if (index == shown.lastIndex) 14f else 12.5f, bold = index == shown.lastIndex, maxLines = 2) }
				}
				WSize.S41 -> WSurface(colors, WLook.Card, onClick = open, padding = 12.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Shaped(WShape.Rounded, 48.dp, colors.accentSoft, "feather", colors.accent)
						Spacer(GlanceModifier.width(12.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(title, colors.fg, 14.5f, bold = true)
							WText(lines.lastOrNull() ?: "No lines yet", colors.muted, 12.5f)
						}
					}
				}
				else -> WSurface(colors, WLook.Ink, onClick = open, padding = 16.dp) {
					val fg = colors.content(WLook.Ink)
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel(title, colors.secondary(WLook.Ink), "feather")
						Spacer(GlanceModifier.defaultWeight())
						WText("${lines.size} lines", colors.secondary(WLook.Ink), 11.5f)
					}
					val strip = sectionStrip(last?.text)
					if (strip.isNotEmpty()) Image(
						ImageProvider(Pics.bars(context, strip.take(12).map { 1f }, 260.dp, 5.dp, colors.accent)), null,
						GlanceModifier.fillMaxWidth().height(5.dp).padding(top = 0.dp),
					)
					Spacer(GlanceModifier.defaultWeight())
					val shown = lines.takeLast(3)
					shown.forEachIndexed { index, line -> WText(line, if (index == shown.lastIndex) fg else fg.copy(alpha = 0.45f), if (index == shown.lastIndex) 16f else 13.5f, bold = true, maxLines = 1) }
				}
			}
		}
	}
}

// ── a quick idea: 1×1 cookie mic, 2×1 pill, 4×1 line with type and voice ──
class IdeaWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S41)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Rhymes)
			val type = actionStartActivity(Intent(context, IdeaActivity::class.java).setData(Uri.parse("pshell-rhymes://idea")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
			val say = actionStartActivity(Intent(context, IdeaActivity::class.java).setData(Uri.parse("pshell-rhymes://idea/voice")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(IdeaActivity.EXTRA_VOICE, true))
			when (WSize.current) {
				WSize.S11 -> WSurface(colors, WLook.Solid, WShape.Cookie, onClick = say, padding = 0.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph("microphone", 32.dp, colors.onAccent) }
				}
				WSize.S21 -> WSurface(colors, WLook.Solid, WShape.Pill, onClick = type, padding = 8.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Spacer(GlanceModifier.width(10.dp))
						WGlyph("lightbulb_outline", 24.dp, colors.onAccent)
						Spacer(GlanceModifier.width(8.dp))
						WText("Idea", colors.onAccent, 16f, bold = true, modifier = GlanceModifier.defaultWeight())
						Shaped(WShape.Round, 44.dp, colors.onAccent.copy(alpha = 0.16f), "microphone", colors.onAccent, say)
					}
				}
				else -> WSurface(colors, WLook.Card, WShape.Pill, onClick = type, padding = 8.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Spacer(GlanceModifier.width(12.dp))
						WGlyph("lightbulb_outline", 22.dp, colors.accent)
						Spacer(GlanceModifier.width(10.dp))
						WText("Idea…", colors.muted, 14f, modifier = GlanceModifier.defaultWeight())
						Shaped(WShape.Round, 46.dp, colors.accent, "microphone", colors.onAccent, say)
					}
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
