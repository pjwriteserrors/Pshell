package dev.pshell.streams.widget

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
import androidx.glance.LocalContext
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
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import dev.pshell.streams.App
import dev.pshell.streams.MainActivity
import dev.pshell.streams.data.Format
import dev.pshell.streams.data.Ordering
import dev.pshell.streams.data.Week
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The home screen widgets (mockup screen 8): who is live, the next episode, this week. */
object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var pending: Job? = null

	fun update(context: Context) {
		val app = context.applicationContext
		pending?.cancel()
		pending = scope.launch {
			delay(500)
			for (widget in listOf(LiveWidget(), NextWidget(), WeekWidget())) runCatching { widget.updateAll(app) }
		}
	}

	fun open(context: Context, key: String, configure: Intent.() -> Unit = {}): Intent =
		Intent(context, MainActivity::class.java).setData(Uri.parse("pshell-streams://$key"))
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).apply(configure)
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

/** A round picture with the first letter: avatars from the net are not drawn in widgets. */
private fun initial(context: Context, name: String, size: Dp, background: Color, foreground: Color): ImageProvider {
	val pixels = (size.value * context.resources.displayMetrics.density).toInt().coerceAtLeast(8)
	val bitmap = Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888)
	val canvas = Canvas(bitmap)
	canvas.drawCircle(pixels / 2f, pixels / 2f, pixels / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = background.toArgb() })
	val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		color = foreground.toArgb()
		textSize = pixels * 0.45f
		textAlign = Paint.Align.CENTER
		isFakeBoldText = true
	}
	val metrics = paint.fontMetrics
	canvas.drawText(name.take(1).uppercase(), pixels / 2f, pixels / 2f - (metrics.ascent + metrics.descent) / 2f, paint)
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

// ── who is live, 4×2 ───────────────────────────────────────────────────────
class LiveWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val live = app.repo.snapshot.collectAsState().value.live
			val open = actionStartActivity(Widgets.open(context, "tonight") { putExtra(MainActivity.EXTRA_TAB, "tonight") })
			Surface(palette, GlanceModifier.clickable(open)) {
				Column(GlanceModifier.fillMaxSize()) {
					Row(verticalAlignment = Alignment.CenterVertically) {
						Image(initial(context, " ", 8.dp, palette.red, palette.red), null, GlanceModifier.size(8.dp))
						Spacer(GlanceModifier.width(6.dp))
						Text("Live", style = style(palette.muted, 12f), maxLines = 1)
					}
					Spacer(GlanceModifier.height(10.dp))
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						for (item in live.take(5)) {
							val play = actionStartActivity(Widgets.open(context, "live/${item.source}") { putExtra(MainActivity.EXTRA_LIVE, item.source) })
							Column(GlanceModifier.padding(end = 12.dp).clickable(play), horizontalAlignment = Alignment.CenterHorizontally) {
								Image(initial(context, item.name, 40.dp, palette.surface3, palette.fg), item.name, GlanceModifier.size(40.dp))
								Text(item.name, style = style(palette.fg, 11f), maxLines = 1)
							}
						}
					}
				}
			}
		}
	}
}

// ── the next episode, 2×2 ──────────────────────────────────────────────────
class NextWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val snapshot = app.repo.snapshot.collectAsState().value
			val next = snapshot.series.filter { it.status == "active" }.sortedByDescending { it.lastWatched }
				.firstNotNullOfOrNull { series -> Ordering.nextUp(series, snapshot.progress)?.let { series to it } }
			val open = actionStartActivity(Widgets.open(context, "play/${next?.second?.id}") { putExtra(MainActivity.EXTRA_PLAY, next?.second?.id ?: "") })
			Surface(palette, GlanceModifier.clickable(open)) {
				Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.Bottom) {
					Image(glyph(context, "play", 26.dp, palette.primary), null, GlanceModifier.size(26.dp))
					Spacer(GlanceModifier.defaultWeight())
					Text("Next episode", style = style(palette.muted, 11.5f), maxLines = 1)
					Text(next?.let { "${it.first.name} · ${Format.episode(it.second)}" } ?: "–", style = style(palette.fg, 13.5f, bold = true), maxLines = 2)
				}
			}
		}
	}
}

// ── this week, 2×2 ─────────────────────────────────────────────────────────
class WeekWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val snapshot = app.repo.snapshot.collectAsState().value
			val now = System.currentTimeMillis() / 1000.0
			val coming = Week.upcoming(snapshot.plan, now)
			val open = actionStartActivity(Widgets.open(context, "plan") { putExtra(MainActivity.EXTRA_TAB, "plan") })
			Surface(palette, GlanceModifier.clickable(open)) {
				Column(GlanceModifier.fillMaxSize()) {
					Row(verticalAlignment = Alignment.CenterVertically) {
						Image(glyph(context, "calendar_week", 14.dp, palette.muted), null, GlanceModifier.size(14.dp))
						Spacer(GlanceModifier.width(6.dp))
						Text("This week", style = style(palette.muted, 12f), maxLines = 1)
					}
					Spacer(GlanceModifier.height(8.dp))
					for (slot in coming) {
						Row(GlanceModifier.padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
							val today = Format.day(slot.starts) == "today"
							val day = java.time.Instant.ofEpochSecond(slot.starts.toLong()).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
							Text(if (today || slot.live) Format.time(slot.starts) else Format.weekday(day), GlanceModifier.width(42.dp), style = style(palette.primary, 12.5f, bold = true), maxLines = 1)
							Text(slot.name, style = style(palette.fg, 12.5f), maxLines = 1)
							if (slot.live) {
								Spacer(GlanceModifier.width(6.dp))
								Text("LIVE", style = style(palette.red, 10f, bold = true), maxLines = 1)
							}
						}
					}
				}
			}
		}
	}
}

class LiveWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = LiveWidget()
}

class NextWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = NextWidget()
}

class WeekWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = WeekWidget()
}
