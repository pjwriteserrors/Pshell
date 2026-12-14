package dev.pshell.calendar.widget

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
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.pshell.calendar.App
import dev.pshell.calendar.MainActivity
import dev.pshell.calendar.data.Event
import dev.pshell.calendar.data.MonthGrid
import dev.pshell.calendar.data.Parcels
import dev.pshell.calendar.data.Quick
import dev.pshell.calendar.data.Reminder
import dev.pshell.calendar.data.Meetings
import dev.pshell.calendar.data.Text as Say
import dev.pshell.calendar.data.Times
import dev.pshell.calendar.data.Tone
import dev.pshell.calendar.data.Watch
import dev.pshell.calendar.data.Weather
import dev.pshell.calendar.ui.Look
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/**
 * The home screen widgets (mockup screens 7 and 8). They draw what the app
 * has in its cache (Repo) and are drawn again when it changes; the
 * background job refreshes the cache every half hour.
 */
object Widgets {
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private var pending: Job? = null

	/** All widgets again, half a second after the last change. */
	fun update(context: Context) {
		val app = context.applicationContext
		pending?.cancel()
		pending = scope.launch {
			delay(500)
			for (widget in listOf(MonthWidget(), TodayWidget(), WeatherWidget(), ParcelsWidget(), ReminderWidget(), MeetingWidget(), QuickWidget())) {
				runCatching { widget.updateAll(app) }
			}
		}
	}

	fun open(context: Context, key: String, configure: Intent.() -> Unit = {}): Intent =
		Intent(context, MainActivity::class.java).setData(Uri.parse("pshell-calendar://$key"))
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).apply(configure)
}

/** Every half hour: core's calendar, reminders, parcels and contacts, and the weather. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	override suspend fun doWork(): Result {
		val app = applicationContext as App
		app.core.connect()
		withTimeoutOrNull(10_000) { app.core.status.first { it == CoreConnection.Status.Connected || it == CoreConnection.Status.Missing } }
		withTimeoutOrNull(60_000) { app.repo.refreshQuietly() }
		// a missed leave or arrival (the network receiver only hears networks that come)
		dev.pshell.calendar.alarm.Alarms.networks()
		dev.pshell.calendar.sync.PhoneCalendar.sync(app)
		Widgets.update(app)
		return Result.success()
	}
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

private fun style(color: Color, size: Float, bold: Boolean = false, align: TextAlign = TextAlign.Start) =
	TextStyle(color = provider(color), fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, textAlign = align)

/** the redesign's widget surface (docs/mockups/redesign/calendar-widgets.html) */
@Composable
private fun Surface(palette: Palette, padding: Dp = 14.dp, modifier: GlanceModifier = GlanceModifier, look: WLook = WLook.Card, shape: WShape = WShape.Rounded, content: @Composable () -> Unit) {
	Box(modifier.fillMaxSize()) {
		WSurface(colors(palette), look, shape, padding = padding) { content() }
	}
}

private fun colors(palette: Palette) = WColors(palette, AppAccent.Calendar)

/** the size class of an exact-size widget */
private val size: WSize @Composable get() = WSize.of(LocalSize.current)

/** `.w .wt` */
@Composable
private fun Title(palette: Palette, icon: String, text: String) {
	Row(verticalAlignment = Alignment.CenterVertically) {
		Image(glyph(LocalContext.current, icon, 14.dp, colors(palette).accent), null, GlanceModifier.size(14.dp))
		Spacer(GlanceModifier.width(6.dp))
		Text(text, style = style(palette.muted, 12f, bold = true), maxLines = 1)
	}
}

/** `.stage`: the parcel's four parts */
@Composable
private fun Stage(palette: Palette, parcel: Watch) {
	val lit = Parcels.lit(parcel.stage, parcel.state)
	val on = if (parcel.done) palette.green else palette.amber
	Row(GlanceModifier.fillMaxWidth().padding(top = 6.dp)) {
		for (i in 0 until Parcels.SEGMENTS) {
			if (i > 0) Spacer(GlanceModifier.width(3.dp))
			Box(GlanceModifier.defaultWeight().height(5.dp).background(provider(if (i < lit) on else palette.surface3)).cornerRadius(3.dp)) {}
		}
	}
}

private fun palette(context: Context) = (context.applicationContext as App).palette.value

// ── the full calendar, 4×5, as big as the home screen ──────────────────────
class MonthWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			app.repo.changes.collectAsState().value
			val palette = app.palette.collectAsState().value
			val offset = currentState<Preferences>()[OFFSET] ?: 0
			val month = YearMonth.now().plusMonths(offset.toLong())
			if (!app.repo.hasMonth(month)) app.repo.ensureMonth(month)
			when (size) {
				WSize.S11, WSize.S12 -> DateTile(context, palette, app.repo, false)
				WSize.S21, WSize.S31 -> DateTile(context, palette, app.repo, true)
				WSize.S22, WSize.S32 -> MiniMonth(context, palette, YearMonth.now())
				else -> Month(context, palette, month, app.repo)
			}
		}
	}

	@Composable
	private fun Month(context: Context, palette: Palette, month: YearMonth, repo: dev.pshell.calendar.data.Repo) {
		val size = LocalSize.current
		val today = LocalDate.now()
		val weeks = MonthGrid.weeks(month)
		val (first, last) = weeks.first().first() to weeks.last().last()
		val events = repo.eventsIn(first, last)
		val cell = ((size.width.value - 20f) / 7f).coerceAtLeast(20f)
		val weekHeight = ((size.height.value - 16f - 30f - 16f) / weeks.size).coerceAtLeast(30f)
		// the day's number takes 24, every bar 15, "+n" 13
		val rows = ((weekHeight - 24f - 13f) / 15f).toInt().coerceIn(0, 8)
		val layout = MonthGrid.layout(month, events, rows)
		Surface(palette, padding = 10.dp) {
			Column(GlanceModifier.fillMaxSize()) {
				// .wcal .hd
				Row(GlanceModifier.fillMaxWidth().height(30.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
					Text(Say.monthYear(month), GlanceModifier.defaultWeight().clickable(actionStartActivity(Widgets.open(context, "month/$month") { putExtra(MainActivity.EXTRA_DAY, month.atDay(1).toString()) })),
						style = style(palette.fg, 15f, bold = true), maxLines = 1)
					HeadButton(context, palette, "chevron_left", palette.muted, actionRunCallback<MonthStep>(actionParametersOf(MonthStep.delta to -1)))
					HeadButton(context, palette, "chevron_right", palette.muted, actionRunCallback<MonthStep>(actionParametersOf(MonthStep.delta to 1)))
					val day = if (YearMonth.from(today) == month) today else month.atDay(1)
					HeadButton(context, palette, "plus", palette.primary, actionStartActivity(Widgets.open(context, "new/$day") { putExtra(MainActivity.EXTRA_NEW, day.toString()) }))
				}
				// .dow
				Row(GlanceModifier.fillMaxWidth().height(16.dp)) {
					for ((i, name) in listOf("M", "T", "W", "T", "F", "S", "S").withIndex()) {
						Text(name, GlanceModifier.width(cell.dp), style = style(if (i == 6) palette.red else palette.muted, 10f, align = TextAlign.Center))
					}
				}
				for (week in layout) WeekRow(context, palette, month, week, today, cell, weekHeight, rows)
			}
		}
	}

	/** 1×1: the weekday and the day's number; 2×1: and the next entry */
	@Composable
	private fun DateTile(context: Context, palette: Palette, repo: dev.pshell.calendar.data.Repo, wide: Boolean) {
		val c = colors(palette)
		val today = LocalDate.now()
		val open = actionStartActivity(Widgets.open(context, "today") { putExtra(MainActivity.EXTRA_TAB, "today") })
		val now = LocalDateTime.now()
		val next = repo.eventsIn(today, today).filter { !it.allDay && it.end.isAfter(now) }.minByOrNull { it.start }
		Box(GlanceModifier.fillMaxSize().clickable(open)) {
			WSurface(c, WLook.Solid, if (wide) WShape.Rounded else WShape.Rounded, padding = 10.dp) {
				Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
					Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = if (wide) GlanceModifier.padding(start = 6.dp) else GlanceModifier.fillMaxWidth()) {
						WText(Say.weekdayShort(today).uppercase(), c.onAccent, 11f, bold = true)
						WNumber("${today.dayOfMonth}", 30f, c.onAccent)
					}
					if (wide) {
						Spacer(GlanceModifier.width(12.dp))
						Column(GlanceModifier.defaultWeight()) {
							WText(next?.title ?: "Nothing left", c.onAccent, 13.5f, bold = true, maxLines = 2)
							if (next != null) WText(Say.time(next.start), c.onAccent.copy(alpha = 0.7f), 12f)
						}
					}
				}
			}
		}
	}

	/** 2×2: the month as numbers, today marked */
	@Composable
	private fun MiniMonth(context: Context, palette: Palette, month: YearMonth) {
		val c = colors(palette)
		val today = LocalDate.now()
		val weeks = MonthGrid.weeks(month)
		val open = actionStartActivity(Widgets.open(context, "month/$month") { putExtra(MainActivity.EXTRA_DAY, month.atDay(1).toString()) })
		Box(GlanceModifier.fillMaxSize().clickable(open)) {
			WSurface(c, WLook.Card, padding = 10.dp) {
				WText(Say.monthYear(month).substringBefore(' '), c.accent, 12.5f, bold = true, modifier = GlanceModifier.padding(start = 4.dp, bottom = 2.dp))
				for (week in weeks) Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
					for ((i, day) in week.withIndex()) Box(GlanceModifier.defaultWeight(), contentAlignment = Alignment.Center) {
						val isToday = day == today
						if (isToday) Image(ImageProvider(Pics.shape(context, WShape.Round, 18.dp, c.accent)), null, GlanceModifier.size(18.dp))
						Text(day.dayOfMonth.toString(), style = style(
							when {
								isToday -> c.onAccent
								YearMonth.from(day) != month -> palette.faint
								i == 6 -> palette.red
								else -> palette.fg
							}, 9.5f, bold = isToday, align = TextAlign.Center))
					}
				}
			}
		}
	}

	@Composable
	private fun HeadButton(context: Context, palette: Palette, icon: String, color: Color, action: androidx.glance.action.Action) {
		Box(GlanceModifier.size(30.dp).clickable(action), contentAlignment = Alignment.Center) {
			Image(glyph(context, icon, 18.dp, color), null, GlanceModifier.size(18.dp))
		}
	}

	@Composable
	private fun WeekRow(context: Context, palette: Palette, month: YearMonth, week: MonthGrid.Week, today: LocalDate, cell: Float, height: Float, rows: Int) {
		Box(GlanceModifier.fillMaxWidth().height(height.dp)) {
			// the days: tap opens the app on that day
			Row(GlanceModifier.fillMaxSize()) {
				for ((i, day) in week.days.withIndex()) {
					val open = actionStartActivity(Widgets.open(context, "day/$day") { putExtra(MainActivity.EXTRA_DAY, day.toString()) })
					Box(GlanceModifier.width(cell.dp).fillMaxHeight().clickable(open), contentAlignment = Alignment.TopCenter) {
						val isToday = day == today
						val color = when {
							isToday -> palette.onPrimary
							YearMonth.from(day) != month -> palette.faint
							i == 6 -> palette.red
							else -> palette.fg
						}
						Box(
							GlanceModifier.padding(top = 2.dp).size(20.dp).let { if (isToday) it.background(provider(palette.primary)).cornerRadius(10.dp) else it },
							contentAlignment = Alignment.Center,
						) {
							Text(day.dayOfMonth.toString(), style = style(color, 11f, bold = isToday, align = TextAlign.Center))
						}
					}
				}
			}
			// the bars, row by row
			Column(GlanceModifier.fillMaxWidth().padding(top = 24.dp)) {
				for (row in 0 until minOf(rows, week.used)) {
					Row(GlanceModifier.fillMaxWidth().height(15.dp)) {
						var column = 0
						for (bar in week.bars.filter { it.row == row }.sortedBy { it.from }) {
							if (bar.from > column) Spacer(GlanceModifier.width((cell * (bar.from - column)).dp))
							BarView(context, palette, bar, cell)
							column = bar.to + 1
						}
					}
				}
				if (week.more.any { it > 0 }) {
					Row(GlanceModifier.fillMaxWidth().height(13.dp)) {
						for (count in week.more) {
							Text(if (count > 0) "+$count" else "", GlanceModifier.width(cell.dp), style = style(palette.muted, 8.5f, align = TextAlign.Center), maxLines = 1)
						}
					}
				}
			}
		}
	}

	@Composable
	private fun BarView(context: Context, palette: Palette, bar: MonthGrid.Bar, cell: Float) {
		val color = Look.tone(palette, bar.event)
		val width = (cell * bar.span - 3f).coerceAtLeast(4f)
		Box(GlanceModifier.width((cell * bar.span).dp).height(13.dp).padding(horizontal = 1.5.dp)) {
			if (bar.event.solid) {
				Text(
					bar.event.title, GlanceModifier.width(width.dp).height(13.dp).background(provider(color)).cornerRadius(4.dp).padding(horizontal = 3.dp),
					style = style(palette.bg, 8.5f, bold = true), maxLines = 1,
				)
			} else {
				Row(GlanceModifier.width(width.dp).height(13.dp), verticalAlignment = Alignment.CenterVertically) {
					Box(GlanceModifier.width(3.dp).height(9.dp).background(provider(color)).cornerRadius(2.dp)) {}
					Spacer(GlanceModifier.width(2.dp))
					Text(bar.event.title, style = style(palette.fg, 8.5f), maxLines = 1)
				}
			}
		}
	}

	companion object {
		val OFFSET = intPreferencesKey("offset")
	}
}

class MonthStep : ActionCallback {
	override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
		val step = parameters[delta] ?: return
		updateAppWidgetState(context, glanceId) { prefs -> prefs[MonthWidget.OFFSET] = (prefs[MonthWidget.OFFSET] ?: 0) + step }
		MonthWidget().update(context, glanceId)
	}

	companion object {
		val delta = ActionParameters.Key<Int>("delta")
	}
}

// ── today, 4×2 ─────────────────────────────────────────────────────────────
class TodayWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			app.repo.changes.collectAsState().value
			val palette = app.palette.collectAsState().value
			val today = LocalDate.now()
			val now = LocalDateTime.now()
			val events = MonthGrid.dayList(today, app.repo.eventsIn(today, today)).filter { it.allDay || !it.end.isBefore(now) || it.end == it.start && !it.start.isBefore(now.minusHours(1)) }
			val fits = ((LocalSize.current.height.value - 28 - 20) / 33).toInt().coerceAtLeast(1)
			val c = colors(palette)
			val openToday = actionStartActivity(Widgets.open(context, "today") { putExtra(MainActivity.EXTRA_TAB, "today") })
			val timed = events.filter { !it.allDay }
			val next = timed.firstOrNull()
			when (size) {
				WSize.S11 -> {
					Box(GlanceModifier.fillMaxSize().clickable(openToday)) {
						WSurface(c, WLook.Tone, WShape.Round, padding = 2.dp) {
							Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
								WNumber("${events.size}", 26f, c.fg)
								WText("left", c.muted, 10f)
							}
						}
					}
					return@provideContent
				}
				WSize.S21, WSize.S22, WSize.S12 -> {
					Box(GlanceModifier.fillMaxSize().clickable(openToday)) {
						WSurface(c, WLook.Ink, padding = 14.dp) {
							val ink = c.content(WLook.Ink)
							WLabel(if (next != null) Say.until(next.start, now) else "Today", c.secondary(WLook.Ink), "calendar_today")
							Spacer(GlanceModifier.defaultWeight())
							WText(next?.title ?: "Nothing left today", ink, if (size == WSize.S22) 16f else 14f, bold = true, maxLines = 2)
							if (next != null) WText(Look.agendaLine(next), c.secondary(WLook.Ink), 12f)
							if (size == WSize.S22 && timed.size > 1) WText("+${timed.size - 1} more", c.accent, 12f, bold = true)
						}
					}
					return@provideContent
				}
				else -> Unit
			}
			Surface(palette, modifier = GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "today") { putExtra(MainActivity.EXTRA_TAB, "today") }))) {
				Column(GlanceModifier.fillMaxSize()) {
					val count = MonthGrid.dayList(today, app.repo.eventsIn(today, today)).size
					Title(palette, "calendar_today", "Today · $count event${if (count == 1) "" else "s"}")
					for (event in events.take(fits)) {
						Spacer(GlanceModifier.height(7.dp))
						// .agenda-w .row2
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							Box(GlanceModifier.width(3.dp).height(26.dp).background(provider(Look.tone(palette, event))).cornerRadius(2.dp)) {}
							Spacer(GlanceModifier.width(8.dp))
							Column {
								Text(event.title, style = style(palette.fg, 12.5f), maxLines = 1)
								Text(Look.agendaLine(event), style = style(palette.muted, 11.5f), maxLines = 1)
							}
						}
					}
				}
			}
		}
	}
}

// ── weather, 2×1 to 4×2 ────────────────────────────────────────────────────
class WeatherWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			app.repo.changes.collectAsState().value
			val palette = app.palette.collectAsState().value
			val weather = app.repo.weather.value
			val tall = LocalSize.current.height.value >= 120
			val open = actionStartActivity(Widgets.open(context, "weather") { putExtra(MainActivity.EXTRA_TAB, "weather") })
			val c = colors(palette)
			val sky = WColors(palette, AppAccent.Calendar)
			if (weather != null) when (size) {
				WSize.S11 -> {
					Box(GlanceModifier.fillMaxSize().clickable(open)) {
						WSurface(sky, WLook.Ink, WShape.Round, padding = 2.dp) {
							Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
								WGlyph(weather.icon, 20.dp, palette.amber)
								WNumber(Weather.deg(weather.temp), 20f, sky.content(WLook.Ink))
							}
						}
					}
					return@provideContent
				}
				WSize.S22, WSize.S12 -> {
					Box(GlanceModifier.fillMaxSize().clickable(open)) {
						WSurface(sky, WLook.Ink, padding = 16.dp) {
							val ink = sky.content(WLook.Ink)
							Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
								WText(weather.place?.name ?: "Weather", sky.secondary(WLook.Ink), 12f, bold = true, modifier = GlanceModifier.defaultWeight())
								WGlyph(weather.icon, 26.dp, palette.amber)
							}
							Spacer(GlanceModifier.defaultWeight())
							WNumber(Weather.deg(weather.temp), 46f, ink)
							WText(weather.text, ink, 12.5f, bold = true)
							weather.today?.let { WText("${Weather.deg(it.max)} / ${Weather.deg(it.min)}", sky.secondary(WLook.Ink), 12f) }
						}
					}
					return@provideContent
				}
				WSize.S42, WSize.S43, WSize.S44, WSize.S32 -> {
					Box(GlanceModifier.fillMaxSize().clickable(open)) {
						WSurface(sky, WLook.Ink, padding = 16.dp) {
							val ink = sky.content(WLook.Ink)
							val now = LocalDateTime.now()
							Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
								WNumber(Weather.deg(weather.temp), 40f, ink)
								Spacer(GlanceModifier.width(10.dp))
								Column(GlanceModifier.defaultWeight()) {
									WText(weather.text, ink, 13.5f, bold = true)
									WText(listOfNotNull(weather.place?.name, weather.today?.let { "${Weather.deg(it.max)} / ${Weather.deg(it.min)}" }).joinToString(" · "), sky.secondary(WLook.Ink), 12f)
								}
								WGlyph(weather.icon, 34.dp, palette.amber)
							}
							val hours = weather.from(now).take(13)
							val width = LocalSize.current.width - 32.dp
							if (hours.size > 2) {
								Spacer(GlanceModifier.height(8.dp))
								Image(ImageProvider(Pics.line(context, hours.map { it.temp.toFloat() }, width, 34.dp, palette.amber)), null, GlanceModifier.fillMaxWidth().height(34.dp))
								Row(GlanceModifier.fillMaxWidth()) {
									for (hour in hours.filterIndexed { i, _ -> i % 3 == 0 }) Column(GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.CenterHorizontally) {
										WText("${hour.at.hour}", sky.secondary(WLook.Ink), 10.5f)
										WGlyph(hour.icon, 16.dp, ink)
									}
								}
							}
							if (size == WSize.S43 || size == WSize.S44) {
								Spacer(GlanceModifier.height(8.dp))
								val days = weather.days.take(if (size == WSize.S44) 6 else 3)
								val low = days.minOfOrNull { it.min } ?: 0.0
								val high = days.maxOfOrNull { it.max } ?: 1.0
								val span = (high - low).coerceAtLeast(1.0)
								for (day in days) Row(GlanceModifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
									WText(Say.weekdayShort(day.date), ink, 12f, bold = true, modifier = GlanceModifier.width(36.dp))
									WGlyph(day.icon, 16.dp, palette.amber)
									Spacer(GlanceModifier.width(6.dp))
									WText(Weather.deg(day.min), sky.secondary(WLook.Ink), 11.5f, modifier = GlanceModifier.width(32.dp))
									Image(ImageProvider(rangeBar(context, ((day.min - low) / span).toFloat(), ((day.max - low) / span).toFloat(), width - 140.dp, 6.dp, palette.amber, sky.track)), null, GlanceModifier.defaultWeight().height(6.dp))
									WText(" " + Weather.deg(day.max), ink, 11.5f, bold = true)
								}
							}
						}
					}
					return@provideContent
				}
				else -> Unit
			}
			Surface(palette, modifier = GlanceModifier.clickable(open)) {
				Column(GlanceModifier.fillMaxSize()) {
					Title(palette, weather?.icon ?: "weather_cloudy", weather?.place?.name ?: "Weather")
					if (weather == null) return@Column
					val today = weather.today
					if (!tall) {
						Row(GlanceModifier.padding(top = 4.dp), verticalAlignment = Alignment.Bottom) {
							Text(Weather.deg(weather.temp), style = style(palette.fg, 26f, bold = true))
							if (today != null) {
								Spacer(GlanceModifier.width(6.dp))
								Text("${Weather.deg(today.max)} / ${Weather.deg(today.min)}", GlanceModifier.padding(bottom = 4.dp), style = style(palette.muted, 13f))
							}
						}
					} else {
						Text(Weather.deg(weather.temp), GlanceModifier.padding(top = 4.dp), style = style(palette.fg, 34f, bold = true))
						Spacer(GlanceModifier.defaultWeight())
						val now = LocalDateTime.now()
						val hours = weather.from(now).drop(1).filterIndexed { i, _ -> i % 3 == 2 }.take(if (LocalSize.current.width.value >= 240) 6 else 3)
						Row(GlanceModifier.fillMaxWidth()) {
							for (hour in hours) {
								Column(GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.CenterHorizontally) {
									Text(hour.at.hour.toString(), style = style(palette.muted, 11.5f, align = TextAlign.Center))
									Image(glyph(context, hour.icon, 19.dp, palette.fg), null, GlanceModifier.size(19.dp).padding(top = 3.dp))
								}
							}
						}
					}
				}
			}
		}
	}
}

// ── parcels, 2×1 to 2×2 ────────────────────────────────────────────────────
class ParcelsWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			app.repo.changes.collectAsState().value
			val palette = app.palette.collectAsState().value
			val today = LocalDate.now()
			val parcels = app.repo.watches.value.filter { it.parcel && !it.done }
				.sortedWith(compareByDescending<Watch> { it.state == "out" }.thenByDescending { it.state == "pickup" }.thenBy { it.expectedDay ?: LocalDate.MAX })
			val arriving = parcels.firstOrNull()?.let { it.state == "out" || it.expectedDay == today } == true
			val fits = ((LocalSize.current.height.value - 28 - 18) / 34).toInt().coerceAtLeast(1)
			if (size == WSize.S11) {
				val c = colors(palette)
				Box(GlanceModifier.fillMaxSize().clickable(actionStartActivity(Widgets.open(context, "tracking") { putExtra(MainActivity.EXTRA_TAB, "tracking") }))) {
					WSurface(c, if (arriving) WLook.Solid else WLook.Card, WShape.Round, padding = 2.dp) {
						Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
							WGlyph(if (arriving) "truck_delivery_outline" else "package_variant_closed", 20.dp, c.content(if (arriving) WLook.Solid else WLook.Card))
							WNumber("${parcels.size}", 22f, c.content(if (arriving) WLook.Solid else WLook.Card))
						}
					}
				}
				return@provideContent
			}
			Surface(palette, modifier = GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "tracking") { putExtra(MainActivity.EXTRA_TAB, "tracking") }))) {
				Column(GlanceModifier.fillMaxSize()) {
					if (fits == 1 && arriving) Title(palette, "truck_delivery_outline", "Today") else Title(palette, "package_variant_closed", "Parcels")
					for ((i, parcel) in parcels.take(fits).withIndex()) {
						Text(parcel.name, GlanceModifier.padding(top = if (i == 0) 8.dp else 10.dp), style = style(palette.fg, 13f, bold = true), maxLines = 1)
						Stage(palette, parcel)
					}
				}
			}
		}
	}
}

// ── the next reminder, 2×1 ─────────────────────────────────────────────────
class ReminderWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			app.repo.changes.collectAsState().value
			val palette = app.palette.collectAsState().value
			val active = app.repo.active.value
			val open = app.repo.reminders.value.filter { it.open }
			val next = open.firstOrNull { it.id in active } ?: open.filter { it.next != null }.minByOrNull { it.next!! } ?: open.firstOrNull { it.trigger != "time" }
			val c = colors(palette)
			val openToday = actionStartActivity(Widgets.open(context, "today") { putExtra(MainActivity.EXTRA_TAB, "today") })
			if (size == WSize.S11) {
				Box(GlanceModifier.fillMaxSize().clickable(openToday)) {
					WSurface(c, WLook.Solid, WShape.Cookie, padding = 2.dp) {
						Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
							WGlyph("bell_ring_outline", 22.dp, c.onAccent)
							WNumber("${open.size}", 18f, c.onAccent)
						}
					}
				}
				return@provideContent
			}
			if (size == WSize.S22 || size == WSize.S42) {
				val hot = next != null && next.id in active
				Box(GlanceModifier.fillMaxSize().clickable(openToday)) {
					WSurface(c, if (hot) WLook.Solid else WLook.Ink, padding = 16.dp) {
						val look = if (hot) WLook.Solid else WLook.Ink
						WLabel(next?.let { Look.reminderWhen(it) } ?: "Reminders", c.secondary(look), "bell_ring_outline")
						Spacer(GlanceModifier.defaultWeight())
						WText(next?.title ?: "Nothing to remember", c.content(look), 17f, bold = true, maxLines = 3)
						if (open.size > 1) WText("+${open.size - 1} more", c.secondary(look), 12f)
					}
				}
				return@provideContent
			}
			Surface(palette, modifier = GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "today") { putExtra(MainActivity.EXTRA_TAB, "today") }))) {
				Column(GlanceModifier.fillMaxSize()) {
					Title(palette, "bell_ring_outline", next?.let { Look.reminderWhen(it) } ?: "Reminders")
					Text(next?.title ?: "–", GlanceModifier.padding(top = 6.dp), style = style(palette.fg, 14f, bold = true), maxLines = 2)
				}
			}
		}
	}
}

// ── the quick reminder, 4×1 (4×2: the next two under it) ───────────────────
class QuickWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			app.repo.changes.collectAsState().value
			val palette = app.palette.collectAsState().value
			val size = LocalSize.current
			// .wq: 10 around the 46 high line, then 6 + 20 a row
			val rows = ((size.height.value - 66f - 10f) / 24f).toInt().coerceIn(0, 2)
			val next = if (rows > 0) Quick.upcoming(app.repo.reminders.value, app.repo.active.value, rows) else emptyList()
			val type = actionStartActivity(dev.pshell.calendar.quick.QuickActivity.intent(context, voice = false))
			val speak = actionStartActivity(dev.pshell.calendar.quick.QuickActivity.intent(context, voice = true))
			if (WSize.of(size) == WSize.S11 || WSize.of(size) == WSize.S21) {
				val c = colors(palette)
				Box(GlanceModifier.fillMaxSize().clickable(type)) {
					if (WSize.of(size) == WSize.S11) WSurface(c, WLook.Solid, WShape.Cookie, padding = 2.dp) {
						Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph("bell_plus_outline", 30.dp, c.onAccent) }
					} else WSurface(c, WLook.Solid, WShape.Pill, padding = 8.dp) {
						Row(GlanceModifier.fillMaxSize().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
							WGlyph("bell_plus_outline", 22.dp, c.onAccent)
							Spacer(GlanceModifier.width(8.dp))
							WText("Remind me", c.onAccent, 14f, bold = true, modifier = GlanceModifier.defaultWeight())
							Box(GlanceModifier.size(40.dp).clickable(speak), contentAlignment = Alignment.Center) {
								Image(ImageProvider(Pics.shape(context, WShape.Round, 40.dp, c.onAccent.copy(alpha = 0.16f))), null, GlanceModifier.size(40.dp))
								WGlyph("microphone", 20.dp, c.onAccent)
							}
						}
					}
				}
				return@provideContent
			}
			Surface(palette, padding = 10.dp) {
				Column(GlanceModifier.fillMaxSize(), verticalAlignment = if (next.isEmpty()) Alignment.CenterVertically else Alignment.Top) {
					// .fld
					Row(
						GlanceModifier.fillMaxWidth().height(46.dp).background(provider(palette.surface2)).cornerRadius(23.dp).padding(start = 16.dp, end = 6.dp).clickable(type),
						verticalAlignment = Alignment.CenterVertically,
					) {
						Image(glyph(context, "bell_plus_outline", 20.dp, palette.muted), null, GlanceModifier.size(20.dp))
						Spacer(GlanceModifier.width(10.dp))
						Text("Remind me…", GlanceModifier.defaultWeight(), style = style(palette.muted, 14.5f), maxLines = 1)
						Box(GlanceModifier.size(34.dp).background(provider(palette.primarySoft)).cornerRadius(17.dp).clickable(speak), contentAlignment = Alignment.Center) {
							Image(glyph(context, "microphone", 18.dp, palette.primary), null, GlanceModifier.size(18.dp))
						}
					}
					// .nxt
					if (next.isNotEmpty()) Spacer(GlanceModifier.height(6.dp))
					for (reminder in next) {
						Row(
							GlanceModifier.fillMaxWidth().height(24.dp).padding(horizontal = 6.dp).clickable(actionStartActivity(Widgets.open(context, "today") { putExtra(MainActivity.EXTRA_TAB, "today") })),
							verticalAlignment = Alignment.CenterVertically,
						) {
							Box(GlanceModifier.size(8.dp).background(provider(if (Quick.insists(reminder.level)) palette.amber else palette.primary)).cornerRadius(4.dp)) {}
							Spacer(GlanceModifier.width(8.dp))
							Text(reminder.title, GlanceModifier.defaultWeight(), style = style(palette.fg, 13f, bold = true), maxLines = 1)
							Spacer(GlanceModifier.width(8.dp))
							Text(Quick.whenText(reminder), style = style(palette.muted, 12f), maxLines = 1)
						}
					}
				}
			}
		}
	}
}

// ── the next meeting with join, 2×1 ────────────────────────────────────────
class MeetingWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			app.repo.changes.collectAsState().value
			val palette = app.palette.collectAsState().value
			val now = LocalDateTime.now()
			val meeting = app.repo.eventsIn(now.toLocalDate(), now.toLocalDate().plusDays(1))
				.filter { it.join.isNotEmpty() && !it.allDay && it.end.isAfter(now) }.minByOrNull { it.start }
			val c = colors(palette)
			val joinAction = meeting?.let { actionStartActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it.join)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
			val minutes = meeting?.let { java.time.Duration.between(now, it.start).toMinutes() } ?: 0
			if (size == WSize.S11 || size == WSize.S22 || size == WSize.S42) {
				val openToday = actionStartActivity(Widgets.open(context, "today") { putExtra(MainActivity.EXTRA_TAB, "today") })
				Box(GlanceModifier.fillMaxSize().clickable(joinAction ?: openToday)) {
					if (size == WSize.S11) WSurface(c, if (meeting != null && minutes <= 5) WLook.Solid else WLook.Card, WShape.Round, padding = 2.dp) {
						val look = if (meeting != null && minutes <= 5) WLook.Solid else WLook.Card
						Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
							WGlyph("video_outline", 20.dp, c.content(look))
							WText(if (meeting == null) "–" else if (minutes <= 0) "now" else "${minutes}m", c.content(look), 12f, bold = true)
						}
					} else WSurface(c, WLook.Ink, padding = 16.dp) {
						val ink = c.content(WLook.Ink)
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							Box(GlanceModifier.size(58.dp), contentAlignment = Alignment.Center) {
								val fill = if (meeting == null) 0f else (1f - minutes.coerceIn(0, 60) / 60f)
								Image(ImageProvider(Pics.ring(context, listOf(fill to c.accent), 58.dp, 6.dp, c.track)), null, GlanceModifier.size(58.dp))
								Column(horizontalAlignment = Alignment.CenterHorizontally) {
									WNumber(if (meeting == null) "–" else if (minutes <= 0) "now" else "$minutes", 17f, ink)
									if (meeting != null && minutes > 0) WText("min", c.secondary(WLook.Ink), 9.5f)
								}
							}
							Spacer(GlanceModifier.defaultWeight())
							if (meeting != null) WGlyph("video_outline", 22.dp, c.accent)
						}
						Spacer(GlanceModifier.defaultWeight())
						WText(meeting?.title ?: "No meeting", ink, 14.5f, bold = true, maxLines = 2)
						if (meeting != null) WText(Say.time(meeting.start) + " · " + Meetings.kindOf(meeting.join), c.secondary(WLook.Ink), 12f)
					}
				}
				return@provideContent
			}
			Surface(palette, modifier = GlanceModifier.clickable(actionStartActivity(Widgets.open(context, "today") { putExtra(MainActivity.EXTRA_TAB, "today") }))) {
				Column(GlanceModifier.fillMaxSize()) {
					Title(palette, "video_outline", meeting?.let { Say.until(it.start, now) } ?: "Meetings")
					Row(GlanceModifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
						Text(meeting?.title ?: "–", GlanceModifier.defaultWeight(), style = style(palette.fg, 14f, bold = true), maxLines = 1)
						if (meeting != null) {
							val join = Intent(Intent.ACTION_VIEW, Uri.parse(meeting.join)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
							Box(GlanceModifier.size(30.dp).background(provider(palette.primary)).cornerRadius(11.dp).clickable(actionStartActivity(join)), contentAlignment = Alignment.Center) {
								Image(glyph(context, "video_outline", 16.dp, palette.onPrimary), null, GlanceModifier.size(16.dp))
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

class TodayWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = TodayWidget()
}

class WeatherWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = WeatherWidget()
}

class ParcelsWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = ParcelsWidget()
}

class ReminderWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = ReminderWidget()
}

class QuickWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = QuickWidget()
}

class MeetingWidgetReceiver : GlanceAppWidgetReceiver() {
	override val glanceAppWidget: GlanceAppWidget = MeetingWidget()
}

/** a day's range between the week's low and high */
private fun rangeBar(context: Context, from: Float, to: Float, width: Dp, height: Dp, color: Color, track: Color): Bitmap {
	val density = context.resources.displayMetrics.density
	val w = (width.value * density).toInt().coerceAtLeast(8)
	val h = (height.value * density).toInt().coerceAtLeast(2)
	val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
	val canvas = Canvas(bitmap)
	val paint = Paint(Paint.ANTI_ALIAS_FLAG)
	paint.color = track.toArgb()
	canvas.drawRoundRect(android.graphics.RectF(0f, 0f, w.toFloat(), h.toFloat()), h / 2f, h / 2f, paint)
	paint.color = color.toArgb()
	val left = w * from.coerceIn(0f, 1f)
	val right = (w * to.coerceIn(0f, 1f)).coerceAtLeast(left + h)
	canvas.drawRoundRect(android.graphics.RectF(left, 0f, right, h.toFloat()), h / 2f, h / 2f, paint)
	return bitmap
}
