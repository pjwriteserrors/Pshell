package dev.pshell.expenses.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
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
import dev.pshell.expenses.App
import dev.pshell.expenses.MainActivity
import dev.pshell.expenses.data.Calc
import dev.pshell.expenses.data.Due
import dev.pshell.expenses.data.Overview
import dev.pshell.expenses.data.Say
import dev.pshell.expenses.data.Segment
import dev.pshell.expenses.ui.groupColor
import dev.pshell.lib.ui.AppAccent
import dev.pshell.lib.ui.Palette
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** The home screen widgets (docs/mockups/redesign/expenses-widgets.html): this month, the next due – one layout per size. */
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
			.putExtra(MainActivity.EXTRA_TAB, tab).setIdentifier("$tab:$group:$item").apply {
				if (group != null) putExtra(MainActivity.EXTRA_GROUP, group)
				if (item != null) putExtra(MainActivity.EXTRA_ITEM, item)
			}
}

/** the groups' parts in their colours as one rounded bar */
private fun stack(segments: List<Segment>, palette: Palette, width: Int = 600, height: Int = 24): ImageProvider {
	val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
	val canvas = Canvas(bitmap)
	val round = height / 2f
	val path = android.graphics.Path().apply { addRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), round, round, android.graphics.Path.Direction.CW) }
	canvas.clipPath(path)
	val paint = Paint(Paint.ANTI_ALIAS_FLAG)
	paint.color = palette.fg.copy(alpha = 0.12f).toArgb()
	canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
	var x = 0f
	for ((index, segment) in segments.withIndex()) {
		val w = segment.fraction * width
		paint.color = groupColor(segment.color, palette, index).toArgb()
		canvas.drawRect(x, 0f, (x + w - 3f).coerceAtLeast(x + 1f), height.toFloat(), paint)
		x += w
	}
	return ImageProvider(bitmap)
}

private fun app(context: Context) = context.applicationContext as App

private fun leftLine(overview: Overview): String {
	val left = overview.left
	return when {
		left == null -> "${Say.euro(overview.yearly)} a year"
		left < 0 -> "${Say.euro(-left)} short"
		else -> "${Say.euro(left)} left"
	}
}

/** "€1.2k" for the smallest sizes */
private fun compact(value: Double): String = if (value >= 1000) "€%.1fk".format(value / 1000) else "€%.0f".format(value)

// ── this month ─────────────────────────────────────────────────────────────
class MonthWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41, WSize.S42, WSize.S44)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val colors = WColors(palette, AppAccent.Expenses)
			val overview = app.repo.overview.collectAsState().value
			val open = actionStartActivity(Widgets.open(context, "overview"))
			val month = Say.monthName(YearMonth.now().toString())
			when (val size = WSize.current) {
				WSize.S11 -> WSurface(colors, WLook.Solid, WShape.Round, onClick = open, padding = 6.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WNumber(compact(overview.part), 17f, colors.onAccent) }
				}
				WSize.S21 -> WSurface(colors, WLook.Tone, WShape.Pill, onClick = open, padding = 0.dp) {
					Row(GlanceModifier.fillMaxSize().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
						WGlyph("wallet_outline", 22.dp, colors.accent)
						Spacer(GlanceModifier.width(10.dp))
						Column {
							WNumber(Say.euro(overview.part), 20f, colors.fg)
							WText(month, colors.muted, 11.5f)
						}
					}
				}
				WSize.S41 -> WSurface(colors, WLook.Ink, onClick = open, padding = 14.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Column {
							WLabel(month, colors.secondary(WLook.Ink), "wallet_outline")
							WNumber(Say.euro(overview.part), 24f, colors.content(WLook.Ink))
						}
						Spacer(GlanceModifier.width(14.dp))
						Image(stack(Calc.stack(overview), palette), null, GlanceModifier.defaultWeight().height(12.dp), contentScale = ContentScale.FillBounds)
					}
				}
				else -> {
					val look = if (size == WSize.S22) WLook.Tone else WLook.Card
					WSurface(colors, look, onClick = open) {
						WLabel("Your part · $month", colors.secondary(look), "wallet_outline")
						Spacer(GlanceModifier.height(4.dp))
						WNumber(Say.euro(overview.part), if (size == WSize.S22) 30f else 36f, colors.content(look))
						overview.income?.let { WText("of ${Say.euro(it)}", colors.secondary(look), 12f) }
						Spacer(GlanceModifier.defaultWeight())
						Image(stack(Calc.stack(overview), palette), null, GlanceModifier.fillMaxWidth().height(12.dp), contentScale = ContentScale.FillBounds)
						Spacer(GlanceModifier.height(8.dp))
						if (size.tall) {
							for ((index, g) in overview.groups.take(5).withIndex()) Row(GlanceModifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
								WGlyph(g.icon.ifEmpty { "currency_eur" }, 16.dp, groupColor(g.color, palette, index))
								Spacer(GlanceModifier.width(8.dp))
								WText(g.name, colors.fg, 13f, modifier = GlanceModifier.defaultWeight())
								WText(Say.euro(g.part), colors.fg, 13f, bold = true)
							}
							Spacer(GlanceModifier.height(4.dp))
						}
						WText(leftLine(overview), colors.secondary(look), 12f)
					}
				}
			}
		}
	}
}

// ── the next due ───────────────────────────────────────────────────────────
private fun whenText(today: LocalDate, due: Due): String = when (val days = ChronoUnit.DAYS.between(today, due.date)) {
	0L -> "Today"
	1L -> "Tomorrow"
	in 2..6 -> Say.dayName(due.date)
	else -> Say.short(due.date)
}

class NextWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S22, WSize.S41, WSize.S42)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val colors = WColors(palette, AppAccent.Expenses)
			val overview = app.repo.overview.collectAsState().value
			val today = LocalDate.now()
			val upcoming = overview.upcoming.filter { !it.date.isBefore(today) }
			val next = upcoming.firstOrNull()
			// a notice period running out soon turns the widget amber: cancel before it renews
			val notice = Calc.notices(overview.groups, today).filter { !it.late && it.days <= 30 }.minByOrNull { it.days }
			val open = actionStartActivity(Widgets.open(context, "due"))
			val days = next?.let { ChronoUnit.DAYS.between(today, it.date) }
			when (val size = WSize.current) {
				WSize.S11 -> WSurface(colors, if (notice != null) WLook.Card else WLook.Solid, WShape.Cookie, onClick = open, padding = 4.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
						Column(horizontalAlignment = Alignment.CenterHorizontally) {
							WNumber(days?.toString() ?: "–", 22f, if (notice != null) colors.amber else colors.onAccent)
							WText("days", if (notice != null) colors.amber else colors.onAccent, 10f)
						}
					}
				}
				WSize.S21, WSize.S41 -> WSurface(colors, WLook.Glass, WShape.Pill, onClick = open, padding = 0.dp) {
					Row(GlanceModifier.fillMaxSize().padding(start = 16.dp, end = 18.dp), verticalAlignment = Alignment.CenterVertically) {
						WGlyph(next?.let { Calc.icon(it.name, it.icon) } ?: "calendar_check", 22.dp, colors.accent)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(next?.name ?: "Nothing due", colors.fg, 14f, bold = true)
							if (next != null) WText(whenText(today, next), colors.muted, 11.5f)
						}
						if (next != null && size == WSize.S41) WNumber(Say.euro(next.part), 18f, colors.fg)
					}
				}
				else -> {
					val look = if (notice != null) WLook.Card else WLook.Ink
					WSurface(colors, look, onClick = open) {
						if (notice != null) {
							WLabel("Cancel by ${Say.short(notice.cancelBy)}", colors.amber, "alert_outline")
							WText(notice.item.name, colors.fg, 15f, bold = true)
							Spacer(GlanceModifier.height(6.dp))
						} else WLabel("Next", colors.secondary(look), "calendar_clock")
						if (next == null) WText("Nothing due", colors.secondary(look), 13f)
						else if (size == WSize.S22 || notice != null) {
							Spacer(GlanceModifier.defaultWeight())
							Row(verticalAlignment = Alignment.Bottom) {
								WNumber(days.toString(), 36f, colors.content(look))
								Spacer(GlanceModifier.width(4.dp))
								WText(if (days == 1L) "day" else "days", colors.secondary(look), 13f)
							}
							WText(next.name, colors.content(look), 14f, bold = true)
							WText(Say.euro(next.part), colors.secondary(look), 12f)
						} else {
							Spacer(GlanceModifier.height(4.dp))
							for (due in upcoming.take(3)) Row(
								GlanceModifier.fillMaxWidth().padding(vertical = 4.dp).clickable(actionStartActivity(Widgets.open(context, "due", due.group, due.item))),
								verticalAlignment = Alignment.CenterVertically,
							) {
								Column(GlanceModifier.width(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
									WText(Say.dayName(due.date).uppercase(), colors.secondary(look), 9.5f, bold = true)
									WNumber(due.date.dayOfMonth.toString(), 17f, colors.content(look))
								}
								Spacer(GlanceModifier.width(8.dp))
								WText(due.name, colors.content(look), 13.5f, bold = true, modifier = GlanceModifier.defaultWeight())
								WText(Say.euro(due.part), colors.content(look), 13f)
							}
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
