package dev.pshell.expenses.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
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
import dev.pshell.expenses.App
import dev.pshell.expenses.MainActivity
import dev.pshell.expenses.data.Calc
import dev.pshell.expenses.data.Say
import dev.pshell.expenses.data.Segment
import dev.pshell.expenses.ui.groupColor
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** The home screen widgets (mockup screen 7): this month, the next due. */
object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var pending: Job? = null

	fun update(context: Context) {
		val app = context.applicationContext as App
		pending?.cancel()
		pending = scope.launch {
			delay(500)
			for (widget in listOf(MonthWidget(), NextWidget())) runCatching { widget.updateAll(app) }
		}
	}

	fun open(context: Context, tab: String, group: String? = null, item: String? = null): Intent =
		Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
			.putExtra(MainActivity.EXTRA_TAB, tab).apply {
				if (group != null) putExtra(MainActivity.EXTRA_GROUP, group)
				if (item != null) putExtra(MainActivity.EXTRA_ITEM, item)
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

/** the mockup's `.stack` as a picture: the groups' parts in their colours, gaps of 2, the rest empty */
private fun stack(segments: List<Segment>, palette: Palette, width: Int = 600, height: Int = 24): ImageProvider {
	val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
	val canvas = Canvas(bitmap)
	val round = height / 2f
	val path = android.graphics.Path().apply { addRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), round, round, android.graphics.Path.Direction.CW) }
	canvas.clipPath(path)
	val paint = Paint(Paint.ANTI_ALIAS_FLAG)
	paint.color = palette.surface3.toArgb()
	canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
	var x = 0f
	val gap = 3f
	for ((index, segment) in segments.withIndex()) {
		val w = segment.fraction * width
		paint.color = groupColor(segment.color, palette, index).toArgb()
		canvas.drawRect(x, 0f, (x + w - gap).coerceAtLeast(x + 1f), height.toFloat(), paint)
		x += w
	}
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

// ── this month, 2×2 ────────────────────────────────────────────────────────
class MonthWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val overview = app.repo.overview.collectAsState().value
			Surface(palette, GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "overview")))) {
				Column(GlanceModifier.fillMaxSize()) {
					Title(context, palette, "wallet_outline", Say.monthName(YearMonth.now().toString()))
					Text(Say.euro(overview.part), GlanceModifier.padding(top = 4.dp), style = style(palette.fg, 26f, bold = true), maxLines = 1)
					Spacer(GlanceModifier.defaultWeight())
					Image(stack(Calc.stack(overview), palette), null, GlanceModifier.fillMaxWidth().height(12.dp), contentScale = ContentScale.FillBounds)
					Spacer(GlanceModifier.height(8.dp))
					val left = overview.left
					val line = when {
						left == null -> "${Say.euro(overview.yearly)} a year"
						left < 0 -> "${Say.euro(-left)} short"
						else -> "${Say.euro(left)} left"
					}
					Text(line, style = style(palette.muted, 12f), maxLines = 1)
				}
			}
		}
	}
}

// ── the next due, 2×2 ──────────────────────────────────────────────────────
class NextWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val overview = app.repo.overview.collectAsState().value
			val today = LocalDate.now()
			val next = overview.upcoming.filter { !it.date.isBefore(today) }.take(2)
			Surface(palette, GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "due")))) {
				Column(GlanceModifier.fillMaxSize()) {
					Title(context, palette, "calendar_clock", "Next")
					if (next.isEmpty()) Text("Nothing due", GlanceModifier.padding(top = 6.dp), style = style(palette.muted, 13f))
					for ((index, due) in next.withIndex()) {
						Column(GlanceModifier.fillMaxWidth().padding(top = if (index == 0) 6.dp else 8.dp).clickable(actionStartActivity(Widgets.open(context, "due", due.group, due.item)))) {
							Text(due.name, style = style(palette.fg, 16f, bold = true), maxLines = 1)
							val days = ChronoUnit.DAYS.between(today, due.date)
							val whenText = when (days) {
								0L -> "Today"
								1L -> "Tomorrow"
								in 2..6 -> Say.dayName(due.date)
								else -> Say.short(due.date)
							}
							Text("$whenText · ${Say.euro(due.part)}", style = style(palette.muted, 12.5f), maxLines = 1)
						}
					}
				}
			}
		}
	}
}

class MonthWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = MonthWidget()
}

class NextWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = NextWidget()
}
