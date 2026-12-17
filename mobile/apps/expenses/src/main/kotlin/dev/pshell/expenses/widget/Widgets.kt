package dev.pshell.expenses.widget

import dev.pshell.lib.ui.tr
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
import androidx.glance.layout.fillMaxHeight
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

/** the groups' parts in their colours as one rounded bar, [width] × [height] */
@Composable
private fun StackBar(segments: List<Segment>, palette: Palette, width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp = 10.dp) {
	val context = androidx.glance.LocalContext.current
	val d = context.resources.displayMetrics.density
	val w = (width.value * d).toInt().coerceAtLeast(8)
	val h = (height.value * d).toInt().coerceAtLeast(4)
	val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
	val canvas = Canvas(bitmap)
	val path = android.graphics.Path().apply { addRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), h / 2f, h / 2f, android.graphics.Path.Direction.CW) }
	canvas.clipPath(path)
	val paint = Paint(Paint.ANTI_ALIAS_FLAG)
	paint.color = palette.fg.copy(alpha = 0.12f).toArgb()
	canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
	var x = 0f
	for ((index, segment) in segments.withIndex()) {
		val sw = segment.fraction * w
		paint.color = groupColor(segment.color, palette, index).toArgb()
		canvas.drawRect(x, 0f, (x + sw - 2 * d).coerceAtLeast(x + 1f), h.toFloat(), paint)
		x += sw
	}
	Image(ImageProvider(bitmap), null, GlanceModifier.size(width, height))
}

private fun app(context: Context) = context.applicationContext as App

private fun leftLine(overview: Overview): String {
	val left = overview.left
	return when {
		left == null -> tr("%s a year", Say.euro(overview.yearly))
		left < 0 -> tr("%s short", Say.euro(-left))
		else -> tr("%s left", Say.euro(left))
	}
}

/** "€1.2k" for the smallest sizes */
private fun compact(value: Double): String = if (value >= 1000) "€%.1fk".format(value / 1000) else "€%.0f".format(value)

// ── this month ─────────────────────────────────────────────────────────────
class MonthWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42, WSize.S43, WSize.S44)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = WColors(palette, AppAccent.Expenses)
			val overview = app.repo.overview.collectAsState().value
			val open = actionStartActivity(Widgets.open(context, "overview"))
			val month = Say.monthName(YearMonth.now().toString())
			val segments = Calc.stack(overview)
			when (val size = WSize.current) {
				WSize.S11 -> Panel(c.accent, open, shape = WShape.Round, padding = 6.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { Hero(compact(overview.part), 18f, c.onAccent, 46.dp) }
				}
				WSize.S21 -> InfoLine(palette.surface, month, c.muted, "wallet_outline", c.accent, open) {
					Hero(Say.euro(overview.part), 24f, c.fg, inner(12.dp))
				}
				WSize.S31 -> Panel(palette.surface, open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						RoundButton("wallet_outline", c.accent, c.onAccent, 44.dp)
						Spacer(GlanceModifier.width(10.dp))
						// one clear number: your share this month (what is left belongs to the 5×1 and up)
						Column(GlanceModifier.defaultWeight()) {
							WText(tr("Your share · %s", month.take(3)), c.muted, 11.5f, bold = true)
							Hero(Say.euro(overview.part), 22f, c.fg, inner(10.dp) - 54.dp)
						}
					}
				}
				WSize.S41 -> Panel(palette.surface, open, padding = 12.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						RoundButton("wallet_outline", c.accent, c.onAccent, 46.dp)
						Spacer(GlanceModifier.width(12.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(tr("Your share · %s", month), c.muted, 12f, bold = true)
							Hero(Say.euro(overview.part), 24f, c.fg, inner(12.dp) - 170.dp)
						}
						Spacer(GlanceModifier.width(10.dp))
						// the rest of the month, as words: no tiny bar that reads as a second amount
						Column(horizontalAlignment = Alignment.End) {
							WText(leftLine(overview), if ((overview.left ?: 0.0) < 0) c.red else c.fg, 13f, bold = true)
							WText(if (overview.left == null) tr("all groups") else tr("of your income"), c.muted, 11f)
						}
					}
				}
				WSize.S42 -> Panel(c.fill(WLook.Ink), open) {
					val fg = c.content(WLook.Ink)
					val soft = c.secondary(WLook.Ink)
					Row(GlanceModifier.fillMaxSize()) {
						Column(GlanceModifier.defaultWeight().fillMaxHeight()) {
							Head(tr("Your part · %s", month), soft, "wallet_outline", c.accent)
							Fill()
							Hero(Say.euro(overview.part), 40f, fg, 150.dp)
							Fill()
							WText(leftLine(overview), soft, 12f)
						}
						Spacer(GlanceModifier.width(14.dp))
						Column(GlanceModifier.width(130.dp).fillMaxHeight()) {
							Fill()
							for ((index, g) in overview.groups.take(3).withIndex()) {
								Row(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
									WGlyph(g.icon.ifEmpty { "currency_eur" }, 15.dp, groupColor(g.color, palette, index))
									Spacer(GlanceModifier.width(6.dp))
									WText(g.name, fg, 12.5f, modifier = GlanceModifier.defaultWeight())
									WText(compact(g.part), fg, 12.5f, bold = true)
								}
							}
							Fill()
							StackBar(segments, palette, 130.dp)
						}
					}
				}
				else -> {
					val ink = size == WSize.S22
					val fill = if (ink) c.fill(WLook.Ink) else palette.surface
					val fg = if (ink) c.content(WLook.Ink) else c.fg
					val soft = if (ink) c.secondary(WLook.Ink) else c.muted
					Panel(fill, open) {
						Head(if (size == WSize.S22) month else tr("Your part · %s", month), soft, "wallet_outline", c.accent)
						Fill()
						Hero(Say.euro(overview.part), if (size.wide) 44f else 34f, fg, inner(14.dp))
						overview.income?.let { if (size != WSize.S22) WText(tr("of %s", Say.euro(it)), soft, 12f) }
						Fill()
						if (size.tall) {
							for ((index, g) in overview.groups.take(if (size == WSize.S44) 5 else 3).withIndex()) Row(GlanceModifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
								WGlyph(g.icon.ifEmpty { "currency_eur" }, 16.dp, groupColor(g.color, palette, index))
								Spacer(GlanceModifier.width(8.dp))
								WText(g.name, fg, 13f, modifier = GlanceModifier.defaultWeight())
								WText(Say.euro(g.part), fg, 13f, bold = true)
							}
							Fill()
						}
						StackBar(segments, palette, inner(14.dp))
						Spacer(GlanceModifier.height(6.dp))
						WText(leftLine(overview), soft, 12f)
					}
				}
			}
		}
	}
}

// ── the next due ───────────────────────────────────────────────────────────
private fun whenText(today: LocalDate, due: Due): String = when (val days = ChronoUnit.DAYS.between(today, due.date)) {
	0L -> tr("Today")
	1L -> tr("Tomorrow")
	in 2..6 -> Say.dayName(due.date)
	else -> Say.short(due.date)
}

class NextWidget : GlanceAppWidget() {
	override val sizeMode = responsive(WSize.S11, WSize.S21, WSize.S31, WSize.S41, WSize.S22, WSize.S32, WSize.S42, WSize.S43)

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = app(context)
		provideContent {
			val palette = app.palette.collectAsState().value
			val c = WColors(palette, AppAccent.Expenses)
			val overview = app.repo.overview.collectAsState().value
			val today = LocalDate.now()
			val upcoming = overview.upcoming.filter { !it.date.isBefore(today) }
			val next = upcoming.firstOrNull()
			// a notice period running out soon turns the widget amber: cancel before it renews
			val notice = Calc.notices(overview.groups, today).filter { !it.late && it.days <= 30 }.minByOrNull { it.days }
			val open = actionStartActivity(Widgets.open(context, "due"))
			val days = next?.let { ChronoUnit.DAYS.between(today, it.date) }
			val tone = if (notice != null) c.amber else c.accent
			val onTone = if (notice != null) onFill(c.amber) else c.onAccent
			val icon = next?.let { Calc.icon(it.name, it.icon) } ?: "calendar_check"
			when (val size = WSize.current) {
				WSize.S11 -> Panel(tone, open, shape = WShape.Cookie, padding = 4.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
						Column(horizontalAlignment = Alignment.CenterHorizontally) {
							val shown = notice?.days ?: days
							Hero(shown?.toString() ?: "–", 22f, onTone, 40.dp)
							WText(if (shown == 1L) tr("day") else tr("days"), onTone, 10f, bold = true)
						}
					}
				}
				WSize.S21 -> InfoLine(palette.surface, if (notice != null) tr("Cancel by") else next?.name ?: tr("Next"), if (notice != null) c.amber else c.muted, if (notice != null) "alert_outline" else icon, tone, open) {
					when {
						notice != null -> Hero(Say.short(notice.cancelBy), 20f, c.amber, inner(12.dp))
						days == null -> WText(tr("Nothing due"), c.fg, 14f, bold = true)
						days == 0L -> Hero(tr("Today"), 22f, c.fg, inner(12.dp))
						else -> Row(verticalAlignment = Alignment.Bottom) {
							Hero(days.toString(), 24f, c.fg, 50.dp)
							Spacer(GlanceModifier.width(3.dp))
							WText(if (days == 1L) tr("day") else tr("days"), c.muted, 12f, bold = true)
						}
					}
				}
				WSize.S31, WSize.S41 -> Panel(palette.surface, open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						RoundButton(if (notice != null) "alert_outline" else icon, tone, onTone, 44.dp)
						Spacer(GlanceModifier.width(10.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(if (notice != null) tr("Cancel %s", notice.item.name) else next?.name ?: tr("Nothing due"), c.fg, 14.5f, bold = true)
							WText(
								if (notice != null) tr("by %s", Say.short(notice.cancelBy))
								// 3×1: the day only, so nothing is cut ("Tomorrow · 5…"); 5×1 has the amount on the right
								else next?.let { whenText(today, it) } ?: "",
								if (notice != null) c.amber else c.muted, 12f,
							)
						}
						if (next != null && size == WSize.S41) Hero(Say.euro(next.part), 18f, c.fg, 90.dp)
						if (days != null && size == WSize.S41 && notice == null) {
							Spacer(GlanceModifier.width(10.dp))
							Chip(if (days == 0L) tr("today") else tr("in %d d", days), c.accentSoft, c.accent)
						}
					}
				}
				WSize.S42, WSize.S43 -> Panel(palette.surface, open) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						Head(if (notice != null) tr("Cancel by %s · %s", Say.short(notice.cancelBy), notice.item.name) else tr("Next due"), if (notice != null) c.amber else c.muted, if (notice != null) "alert_outline" else "calendar_clock", tone)
					}
					Fill()
					if (upcoming.isEmpty()) WText(tr("Nothing due"), c.fg, 16f, bold = true)
					for (due in upcoming.take(if (size == WSize.S43) 4 else 2)) {
						Row(
							GlanceModifier.fillMaxWidth().padding(vertical = 4.dp).clickable(actionStartActivity(Widgets.open(context, "due", due.group, due.item))),
							verticalAlignment = Alignment.CenterVertically,
						) {
							Column(GlanceModifier.width(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
								WText(Say.dayName(due.date).uppercase().take(3), c.muted, 10f, bold = true)
								WNumber(due.date.dayOfMonth.toString(), 19f, c.fg)
							}
							Spacer(GlanceModifier.width(10.dp))
							WText(due.name, c.fg, 14f, bold = true, modifier = GlanceModifier.defaultWeight())
							WText(Say.euro(due.part), c.fg, 14f)
						}
					}
					Fill()
				}
				else -> {
					val warn = notice != null
					Panel(if (warn) palette.surface else c.fill(WLook.Ink), open) {
						val fg = if (warn) c.fg else c.content(WLook.Ink)
						val soft = if (warn) c.muted else c.secondary(WLook.Ink)
						if (warn) Head(tr("Cancel by"), c.amber, "alert_outline") else Head(tr("Next"), soft, "calendar_clock", c.accent)
						Fill()
						// amber: the days until the notice period ends, else until the next payment
						val shown = if (warn) notice!!.days.toLong() else days
						if (shown == null) WText(tr("Nothing due"), fg, 16f, bold = true)
						else Row(verticalAlignment = Alignment.Bottom) {
							Hero(shown.toString(), if (size.wide) 52f else 44f, if (warn) c.amber else fg, 70.dp)
							Spacer(GlanceModifier.width(4.dp))
							WText(if (shown == 1L) tr("day") else tr("days"), soft, 13f, bold = true)
						}
						Fill()
						if (warn) {
							WText(notice!!.item.name, fg, 14f, bold = true)
							WText(tr("by %s", Say.short(notice.cancelBy)), c.amber, 12.5f)
						}
						else if (next != null) {
							WText(next.name, fg, 14f, bold = true)
							WText(Say.euro(next.part), soft, 12.5f)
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
