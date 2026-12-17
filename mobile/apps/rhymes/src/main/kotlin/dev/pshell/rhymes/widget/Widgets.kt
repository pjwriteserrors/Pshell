package dev.pshell.rhymes.widget

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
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
import android.graphics.Typeface
import androidx.glance.layout.ContentScale
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.compose.ui.unit.DpSize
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
	Box(modifier.fillMaxSize().background(provider(palette.surface.copy(alpha = palette.widgetAlpha))).cornerRadius(26.dp).padding(14.dp)) { content() }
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

@Composable
private fun room(pad: Dp): DpSize = LocalSize.current.let { DpSize((it.width - pad * 2).coerceAtLeast(8.dp), (it.height - pad * 2).coerceAtLeast(8.dp)) }

/** the daily word in serif italic, as large as fits [width] (a picture: widgets have no fonts of their own) */
@Composable
private fun Serif(text: String, size: Float, width: Dp, color: Color) {
	val context = LocalContext.current
	val density = context.resources.displayMetrics.scaledDensity
	val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC); this.color = color.toArgb() }
	val room = width.value * context.resources.displayMetrics.density
	var s = size
	while (s > 12f) {
		paint.textSize = s * density
		if (paint.measureText(text) <= room) break
		s -= 1f
	}
	paint.textSize = s * density
	val metrics = paint.fontMetrics
	val w = (paint.measureText(text) + 4).toInt().coerceAtLeast(1)
	val h = (metrics.descent - metrics.ascent).toInt().coerceAtLeast(1)
	val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
	Canvas(bitmap).drawText(text, 2f, -metrics.ascent, paint)
	val d = context.resources.displayMetrics.density
	Image(ImageProvider(bitmap), text, GlanceModifier.size((w / d).dp, (h / d).dp))
}

/** the song's sections as a strip: verse in the accent, hook blue, bridge violet */
private fun strip(context: Context, sections: List<String>, width: Dp, accent: Color, track: Color): Bitmap {
	val d = context.resources.displayMetrics.density
	val w = (width.value * d).toInt().coerceAtLeast(8)
	val h = (6 * d).toInt()
	val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
	val canvas = Canvas(bitmap)
	val parts = sections.ifEmpty { listOf("") }.take(16)
	val gap = 3 * d
	val each = (w - gap * (parts.size - 1)) / parts.size
	val paint = Paint(Paint.ANTI_ALIAS_FLAG)
	parts.forEachIndexed { index, name ->
		paint.color = when {
			name.startsWith("hook") || name.startsWith("chorus") || name.startsWith("refrain") -> 0xFF86B1FF.toInt()
			name.startsWith("bridge") -> 0xFFB69CFF.toInt()
			name.isEmpty() -> track.toArgb()
			else -> accent.toArgb()
		}
		val x = index * (each + gap)
		canvas.drawRoundRect(x, 0f, x + each, h.toFloat(), h / 2f, h / 2f, paint)
	}
	return bitmap
}

// ── today's word and beat (rhymes-widgets.html): one layout per size ──
class TodayWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Rhymes)
			val library = app.repo.library.collectAsState().value
			val day = library.today
			val info = day?.day
			val word = info?.word?.ifEmpty { "–" } ?: "–"
			val kind = info?.category?.let { if (it.isNotEmpty()) tr("%s type", it) else "" }.orEmpty()
			val line = listOf(kind, info?.credit.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")
			val open = actionStartActivity(Widgets.open(context, "daily") { putExtra(MainActivity.EXTRA_TAB, "daily") })
			val play = actionStartActivity(Widgets.open(context, "daily/play") { putExtra(MainActivity.EXTRA_PLAY, true) })
			val streak = library.streak()
			val days = if (streak > 0) trn(streak, "%d day", "%d days") else ""
			when (val size = WSize.current) {
				WSize.S11, WSize.S12 -> WSurface(colors, WLook.Solid, WShape.Cookie, onClick = play, padding = 0.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph("play", 28.dp, colors.onAccent) }
				}
				WSize.S21 -> WSurface(colors, WLook.Card, onClick = open, padding = 8.dp) {
					val inner = room(8.dp)
					Row(GlanceModifier.fillMaxSize().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight()) {
							WText(tr("Today"), colors.muted, 11f, bold = true)
							Serif(word, 22f, inner.width - 56.dp, colors.fg)
						}
						Shaped(WShape.Round, 42.dp, colors.accent, "play", colors.onAccent, play)
					}
				}
				WSize.S31, WSize.S41 -> WSurface(colors, WLook.Card, onClick = open, padding = 8.dp) {
					val inner = room(8.dp)
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Shaped(WShape.Cookie, 50.dp, colors.accent, "play", colors.onAccent, play)
						Spacer(GlanceModifier.width(12.dp))
						Column(GlanceModifier.defaultWeight()) {
							Serif(word, 24f, inner.width - (if (size == WSize.S41 && days.isNotEmpty()) 120.dp else 66.dp), colors.fg)
							if (line.isNotEmpty()) WText(line, colors.muted, 11.5f)
						}
						if (size == WSize.S41 && streak > 0) Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = GlanceModifier.padding(end = 8.dp)) {
							WNumber("$streak", 20f, colors.amber)
							WText(trn(streak, "day", "days"), colors.muted, 11f)
						}
					}
				}
				WSize.S22 -> WSurface(colors, WLook.Ink, onClick = open, padding = 12.dp) {
					val inner = room(12.dp)
					WLabel(tr("Today"), colors.secondary(WLook.Ink), "fire")
					Column(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
						Serif(word, 32f, inner.width, colors.content(WLook.Ink))
					}
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WText(days, colors.amber, 12f, bold = true, modifier = GlanceModifier.defaultWeight())
						Shaped(WShape.Round, 42.dp, colors.accent, "play", colors.onAccent, play)
					}
				}
				else -> WSurface(colors, WLook.Ink, onClick = open, padding = if (size == WSize.S32) 12.dp else 14.dp) {
					val wide = size != WSize.S32
					val inner = room(if (wide) 14.dp else 12.dp)
					val fg = colors.content(WLook.Ink)
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel(if (wide) tr("Today's beat") else tr("Today"), colors.secondary(WLook.Ink), "fire")
						Spacer(GlanceModifier.defaultWeight())
						if (days.isNotEmpty()) WText(days, colors.amber, 12f, bold = true)
					}
					// the word fills its band (up to the widget's room), the waveform the bottom one
					val wave = (inner.height / 4).coerceIn(24.dp, 44.dp)
					Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
						Column(GlanceModifier.defaultWeight()) {
							Serif(word, if (wide) 56f else 46f, inner.width - (if (wide) 82.dp else 0.dp), fg)
							if (line.isNotEmpty()) WText(line, colors.secondary(WLook.Ink), 12.5f)
						}
						if (wide) Shaped(WShape.Cookie, 66.dp, colors.accent, "play", colors.onAccent, play)
					}
					Spacer(GlanceModifier.height(8.dp))
					if (!wide) Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						Image(ImageProvider(Pics.bars(context, WAVE, inner.width - 52.dp, wave, colors.accent)), null, GlanceModifier.defaultWeight().height(wave))
						Spacer(GlanceModifier.width(10.dp))
						Shaped(WShape.Round, 42.dp, colors.accent, "play", colors.onAccent, play)
					} else Image(ImageProvider(Pics.bars(context, WAVE + WAVE, inner.width, wave, colors.accent)), null, GlanceModifier.fillMaxWidth().height(wave))
				}
			}
		}
	}
}

/** a fixed waveform shape for the daily beat (the widget has no audio to read) */
private val WAVE = List(32) { i -> 0.2f + kotlin.math.abs(kotlin.math.sin(i * 0.8f) * 0.6f + kotlin.math.sin(i * 2.1f) * 0.2f) }

// ── the last song: name, last lines, the section strip ──
class SongWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Rhymes)
			val library = app.repo.library.collectAsState().value
			val last = app.repo.prefs.getString("last", null)?.let { library.byId[it] } ?: library.songs.firstOrNull()
			val open = actionStartActivity(Widgets.open(context, "song/${last?.id}") { putExtra(MainActivity.EXTRA_SONG, last?.id ?: "") })
			val lines = last?.written?.lines.orEmpty()
			val title = last?.title ?: tr("Songs")
			val sections = sectionStrip(last?.text)
			val count = trn(lines.size, "%d line", "%d lines")
			when (val size = WSize.current) {
				WSize.S21, WSize.S31, WSize.S41, WSize.S11 -> WSurface(colors, WLook.Card, onClick = open, padding = 8.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Shaped(WShape.Rounded, if (size == WSize.S41) 48.dp else 44.dp, colors.accentSoft, "feather", colors.accent)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(title, colors.fg, 14.5f, bold = true)
							WText(
								when (size) {
									WSize.S41 -> lines.lastOrNull() ?: tr("No lines yet")
									WSize.S31 -> listOfNotNull(sections.lastOrNull()?.replaceFirstChar { it.uppercase() }, count).joinToString(" · ")
									else -> count
								},
								colors.muted, 11.5f,
							)
						}
					}
				}
				WSize.S22, WSize.S32 -> WSurface(colors, WLook.Card, onClick = open, padding = 12.dp) {
					val inner = room(12.dp)
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel(title, colors.muted, "feather")
						if (size == WSize.S32) {
							Spacer(GlanceModifier.defaultWeight())
							WText(count, colors.muted, 11f)
						}
					}
					Column(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
						val shown = lines.takeLast(if (size == WSize.S32) 3 else 2)
						shown.forEachIndexed { index, line ->
							val now = index == shown.lastIndex
							WText(line, if (now) colors.fg else colors.muted, if (now) 13f else 12f, bold = now)
						}
					}
					Image(ImageProvider(strip(context, sections, inner.width, colors.accent, colors.track)), null, GlanceModifier.fillMaxWidth().height(6.dp))
				}
				else -> WSurface(colors, WLook.Ink, onClick = open, padding = 14.dp) {
					val inner = room(14.dp)
					val fg = colors.content(WLook.Ink)
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel(title, colors.secondary(WLook.Ink), "feather")
						Spacer(GlanceModifier.defaultWeight())
						WText(listOfNotNull(sections.lastOrNull()?.replaceFirstChar { it.uppercase() }, count).joinToString(" · "), colors.secondary(WLook.Ink), 11.5f)
					}
					Column(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
						val shown = lines.takeLast(3)
						shown.forEachIndexed { index, line ->
							val now = index == shown.lastIndex
							WText(line, if (now) fg else fg.copy(alpha = 0.5f), if (now) 15f else 12.5f, bold = now)
						}
					}
					Image(ImageProvider(strip(context, sections, inner.width, colors.accent, colors.track)), null, GlanceModifier.fillMaxWidth().height(6.dp))
				}
			}
		}
	}
}

// ── a quick idea: cookie mic, pills, a 2×2 with mic and Type ──
class IdeaWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val colors = WColors(app.palette.collectAsState().value, AppAccent.Rhymes)
			val type = actionStartActivity(Intent(context, IdeaActivity::class.java).setData(Uri.parse("pshell-rhymes://idea")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
			val say = actionStartActivity(Intent(context, IdeaActivity::class.java).setData(Uri.parse("pshell-rhymes://idea/voice")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(IdeaActivity.EXTRA_VOICE, true))
			when (val size = WSize.current) {
				WSize.S11, WSize.S12 -> WSurface(colors, WLook.Solid, WShape.Cookie, onClick = say, padding = 0.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph("microphone", 28.dp, colors.onAccent) }
				}
				WSize.S21, WSize.S31 -> WSurface(colors, WLook.Solid, WShape.Pill, onClick = type, padding = 6.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Spacer(GlanceModifier.width(10.dp))
						WGlyph("lightbulb_outline", 22.dp, colors.onAccent)
						Spacer(GlanceModifier.width(8.dp))
						WText(tr("Idea"), colors.onAccent, if (size == WSize.S31) 16f else 14.5f, bold = true, modifier = GlanceModifier.defaultWeight())
						Shaped(WShape.Round, if (size == WSize.S31) 46.dp else 40.dp, colors.onAccent.copy(alpha = 0.16f), "microphone", colors.onAccent, say)
					}
				}
				WSize.S41 -> WSurface(colors, WLook.Card, WShape.Pill, onClick = type, padding = 8.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Spacer(GlanceModifier.width(12.dp))
						WGlyph("lightbulb_outline", 22.dp, colors.accent)
						Spacer(GlanceModifier.width(12.dp))
						WText(tr("Idea…"), colors.muted, 15f, modifier = GlanceModifier.defaultWeight())
						Shaped(WShape.Round, 50.dp, colors.accent, "microphone", colors.onAccent, say)
					}
				}
				else -> WSurface(colors, WLook.Solid, onClick = type, padding = 12.dp) {
					val inner = room(12.dp)
					WLabel(tr("Idea"), colors.onAccent, "lightbulb_outline")
					Box(GlanceModifier.fillMaxWidth().defaultWeight(), contentAlignment = Alignment.Center) {
						Shaped(WShape.Cookie, 66.dp, colors.onAccent, "microphone", colors.accent, say)
					}
					Box(GlanceModifier.fillMaxWidth().height(36.dp).clickable(type), contentAlignment = Alignment.Center) {
						Image(ImageProvider(Pics.surface(context, DpSize(inner.width, 36.dp), colors.onAccent.copy(alpha = 0.14f), WShape.Pill, null, false, colors.accent)), null, GlanceModifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
						Row(verticalAlignment = Alignment.CenterVertically) {
							WGlyph("keyboard_outline", 18.dp, colors.onAccent)
							Spacer(GlanceModifier.width(6.dp))
							WText(tr("Type"), colors.onAccent, 13.5f, bold = true)
						}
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
