package dev.pshell.calendar.widget

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.tr
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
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
import androidx.glance.layout.ColumnScope
import androidx.glance.layout.RowScope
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

// ── the redesign v2 (docs/mockups/redesign/calendar-widgets.html) ──────────
// One UI 5×6: every size its own layout, opaque, filling its height.

private fun colors(palette: Palette) = WColors(palette, AppAccent.Calendar)

/** parcels speak amber: the Files accent is the palette's amber */
private fun amber(palette: Palette) = WColors(palette, AppAccent.Files)

private fun palette(context: Context) = (context.applicationContext as App).palette.value

@Composable
private fun ColumnScope.Fill() = Spacer(GlanceModifier.defaultWeight())

@Composable
private fun RowScope.Fill() = Spacer(GlanceModifier.defaultWeight())

@Composable
private fun Gap(size: Dp) = Spacer(GlanceModifier.size(size))

/** a squircle with an icon */
@Composable
private fun Tile(icon: String, size: Dp, fill: Color, ink: Color) {
	Box(GlanceModifier.size(size), contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(LocalContext.current, WShape.Rounded, size, fill)), null, GlanceModifier.size(size))
		WGlyph(icon, size * 0.55f, ink)
	}
}

/** a round (or squircle) button */
@Composable
private fun Btn(icon: String, size: Dp, fill: Color, ink: Color, action: androidx.glance.action.Action? = null, round: Boolean = true) {
	Box(GlanceModifier.size(size).let { if (action != null) it.clickable(action) else it }, contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.shape(LocalContext.current, if (round) WShape.Round else WShape.Rounded, size, fill)), null, GlanceModifier.size(size))
		WGlyph(icon, size * 0.5f, ink)
	}
}

/** a pill with text (Join), drawn as a picture so it is round on every Android */
@Composable
private fun PillButton(icon: String, text: String, width: Dp, fill: Color, ink: Color, action: androidx.glance.action.Action?) {
	val context = LocalContext.current
	Box(GlanceModifier.size(width, 36.dp).let { if (action != null) it.clickable(action) else it }, contentAlignment = Alignment.Center) {
		Image(ImageProvider(Pics.surface(context, androidx.compose.ui.unit.DpSize(width, 36.dp), fill, WShape.Pill, null, false, fill)), null, GlanceModifier.size(width, 36.dp))
		Row(verticalAlignment = Alignment.CenterVertically) {
			WGlyph(icon, 18.dp, ink)
			Gap(6.dp)
			WText(text, ink, 13.5f, bold = true)
		}
	}
}

/** the hero number, as big as fits in [room] */
@Composable
private fun Hero(text: String, size: Float, color: Color, room: Dp, weight: Int = 760) {
	WNumber(text, Pics.fit(LocalContext.current, text, size, room, weight), color, weight = weight)
}

/** `.bar4`: an event's colour */
@Composable
private fun Bar4(color: Color, height: Dp) {
	Box(GlanceModifier.width(4.dp).height(height).background(provider(color)).cornerRadius(2.dp)) {}
}

/** `.evr`: one event, its colour bar, title and time */
@Composable
private fun EventRow(palette: Palette, event: Event, ink: Color, sub: Color) {
	Row(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
		Bar4(Look.tone(palette, event), 30.dp)
		Gap(9.dp)
		Column(GlanceModifier.defaultWeight()) {
			WText(event.title, ink, 13f, bold = true)
			WText(Look.agendaLine(event), sub, 11.5f)
		}
	}
}

/** `.nowl`: the red now line between what was and what comes */
@Composable
private fun NowLine(palette: Palette) {
	Row(GlanceModifier.fillMaxWidth().padding(start = 9.dp, top = 3.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
		Image(ImageProvider(Pics.shape(LocalContext.current, WShape.Round, 8.dp, palette.red)), null, GlanceModifier.size(8.dp))
		Box(GlanceModifier.defaultWeight().height(2.dp).background(provider(palette.red)).cornerRadius(1.dp)) {}
	}
}

/** a parcel the carrier said nothing about yet: no steps to show */
private fun silent(parcel: Watch) = parcel.state == "manual" || Parcels.lit(parcel.stage, parcel.state) == 0

/** a parcel's name to read: its own, else the carrier and the end of the number ("DHL ·1951") */
private fun shown(parcel: Watch): String {
	val name = parcel.name.trim()
	if (name.isNotEmpty() && !Regex("^(Parcel|Paket)?\\s*[0-9 ]+$", RegexOption.IGNORE_CASE).matches(name)) return name
	val tail = parcel.number.filter { it.isLetterOrDigit() }.takeLast(4).ifEmpty { name.filter { it.isDigit() }.takeLast(4) }
	return listOf(parcel.carrierName.ifEmpty { tr("Parcel") }, if (tail.isNotEmpty()) "·$tail" else "").filter { it.isNotEmpty() }.joinToString(" ")
}

/** `.stg`: the parcel's four steps; a muted "No update" pill when there are none */
@Composable
private fun Stage(palette: Palette, parcel: Watch, track: Color) {
	if (silent(parcel)) {
		Row(GlanceModifier.fillMaxWidth()) {
			Text(tr("No update"), GlanceModifier.background(provider(track)).cornerRadius(9.dp).padding(horizontal = 8.dp, vertical = 2.dp), style = style(palette.muted, 10.5f, bold = true), maxLines = 1)
		}
		return
	}
	val lit = Parcels.lit(parcel.stage, parcel.state)
	val on = if (parcel.done) palette.green else palette.amber
	Row(GlanceModifier.fillMaxWidth()) {
		for (i in 0 until Parcels.SEGMENTS) {
			if (i > 0) Spacer(GlanceModifier.width(3.dp))
			Box(GlanceModifier.defaultWeight().height(6.dp).background(provider(if (i < lit) on else track)).cornerRadius(3.dp)) {}
		}
	}
}

/** the size class of the widget as drawn */
private val size: WSize @Composable get() = WSize.current

/** the room for text inside a widget with [padding] on both sides, less [minus] */
@Composable
private fun room(padding: Dp, minus: Dp = 0.dp): Dp = (LocalSize.current.width - padding * 2 - minus).coerceAtLeast(24.dp)

/** the week as seven columns, today in the accent, a dot under days with something */
@Composable
private fun WeekStrip(c: WColors, palette: Palette, repo: dev.pshell.calendar.data.Repo, ink: Color) {
	val today = LocalDate.now()
	val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
	val days = (0..6).map { monday.plusDays(it.toLong()) }
	val busy = repo.eventsIn(days.first(), days.last()).flatMap { e -> days.filter { d -> !e.start.toLocalDate().isAfter(d) && !e.end.toLocalDate().isBefore(d) } }.toSet()
	Row(GlanceModifier.fillMaxWidth()) {
		for (day in days) Column(GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.CenterHorizontally) {
			WText(Say.weekdayShort(day).take(1), ink.copy(alpha = 0.55f), 10f, bold = true)
			Gap(3.dp)
			Box(GlanceModifier.size(26.dp), contentAlignment = Alignment.Center) {
				if (day == today) Image(ImageProvider(Pics.shape(LocalContext.current, WShape.Round, 26.dp, c.accent)), null, GlanceModifier.size(26.dp))
				WText("${day.dayOfMonth}", if (day == today) c.onAccent else ink, 13f, bold = true)
			}
			Gap(3.dp)
			Image(ImageProvider(Pics.shape(LocalContext.current, WShape.Round, 4.dp, if (day in busy) c.accent else Color.Transparent)), null, GlanceModifier.size(4.dp))
		}
	}
}

// ── month: 1×1 date · 2×1/3×1 date + next · 5×1 week · 2×2/3×2 month · 5×2 week + next · 5×3+ the month ──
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
				WSize.S41 -> Week(context, palette, app.repo, false)
				WSize.S22, WSize.S32 -> MiniMonth(context, palette, YearMonth.now(), app.repo)
				WSize.S42 -> Week(context, palette, app.repo, true)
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
		val cell = ((size.width.value - 24f) / 7f).coerceAtLeast(20f)
		val weekHeight = ((size.height.value - 24f - 34f - 16f) / weeks.size).coerceAtLeast(30f)
		// the day's number takes 24, every bar 15, "+n" 13
		val rows = ((weekHeight - 24f - 13f) / 15f).toInt().coerceIn(0, 8)
		val layout = MonthGrid.layout(month, events, rows)
		val c = colors(palette)
		WSurface(c, WLook.Card, padding = 12.dp) {
			Row(GlanceModifier.fillMaxWidth().height(34.dp).padding(start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
				Text(Say.monthYear(month), GlanceModifier.defaultWeight().clickable(actionStartActivity(Widgets.open(context, "month/$month") { putExtra(MainActivity.EXTRA_DAY, month.atDay(1).toString()) })),
					style = style(palette.fg, 17f, bold = true), maxLines = 1)
				HeadButton(context, "chevron_left", palette.muted, actionRunCallback<MonthStep>(actionParametersOf(MonthStep.delta to -1)))
				HeadButton(context, "chevron_right", palette.muted, actionRunCallback<MonthStep>(actionParametersOf(MonthStep.delta to 1)))
				val day = if (YearMonth.from(today) == month) today else month.atDay(1)
				Gap(4.dp)
				Btn("plus", 32.dp, c.accent, c.onAccent, actionStartActivity(Widgets.open(context, "new/$day") { putExtra(MainActivity.EXTRA_NEW, day.toString()) }), round = false)
			}
			Row(GlanceModifier.fillMaxWidth().height(16.dp)) {
				for ((i, name) in (if (Lang.de) listOf("M", "D", "M", "D", "F", "S", "S") else listOf("M", "T", "W", "T", "F", "S", "S")).withIndex()) {
					Text(name, GlanceModifier.width(cell.dp), style = style(if (i == 6) palette.red else palette.muted, 10f, bold = true, align = TextAlign.Center))
				}
			}
			for (week in layout) WeekRow(context, palette, month, week, today, cell, weekHeight, rows)
		}
	}

	/** 1×1: the weekday and the day's number; 2×1/3×1: and the next entry */
	@Composable
	private fun DateTile(context: Context, palette: Palette, repo: dev.pshell.calendar.data.Repo, wide: Boolean) {
		val c = colors(palette)
		val today = LocalDate.now()
		val open = actionStartActivity(Widgets.open(context, "today") { putExtra(MainActivity.EXTRA_TAB, "today") })
		val now = LocalDateTime.now()
		val next = repo.eventsIn(today, today).filter { !it.allDay && it.end.isAfter(now) }.minByOrNull { it.start }
		val ink = c.onAccent
		WSurface(c, WLook.Solid, onClick = open, padding = if (wide) 12.dp else 6.dp) {
			if (!wide) {
				Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
					WText(Say.weekdayShort(today).uppercase(), ink.copy(alpha = 0.8f), 10.5f, bold = true)
					Hero("${today.dayOfMonth}", 28f, ink, LocalSize.current.width - 10.dp)
				}
				return@WSurface
			}
			Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
				Column(horizontalAlignment = Alignment.CenterHorizontally) {
					WText(Say.weekdayShort(today).uppercase(), ink.copy(alpha = 0.8f), 10f, bold = true)
					WNumber("${today.dayOfMonth}", if (size == WSize.S31) 28f else 22f, ink)
				}
				Gap(12.dp)
				Column(GlanceModifier.defaultWeight()) {
					WText(next?.title ?: tr("Nothing left"), ink, 14f, bold = true)
					val time = next?.let { if (size == WSize.S31) Say.time(it.start) + " · " + Say.until(it.start, now) else Say.time(it.start) }
					if (time != null) WText(time, ink.copy(alpha = 0.7f), 11.5f)
				}
			}
		}
	}

	/** 5×1: the week; 5×2: the week and the next two */
	@Composable
	private fun Week(context: Context, palette: Palette, repo: dev.pshell.calendar.data.Repo, tall: Boolean) {
		val c = colors(palette)
		val today = LocalDate.now()
		val open = actionStartActivity(Widgets.open(context, "today") { putExtra(MainActivity.EXTRA_TAB, "today") })
		if (!tall) {
			WSurface(c, WLook.Card, onClick = open, padding = 8.dp) {
				Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) { WeekStrip(c, palette, repo, c.fg) }
			}
			return
		}
		val now = LocalDateTime.now()
		val next = repo.eventsIn(today, today.plusDays(6)).filter { !it.allDay && it.end.isAfter(now) }.sortedBy { it.start }.take(2)
		WSurface(c, WLook.Card, onClick = open, padding = 14.dp) {
			Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
				val week = today.get(java.time.temporal.WeekFields.ISO.weekOfWeekBasedYear())
				WText(tr("%s · week %d", Say.monthYear(YearMonth.from(today)).substringBefore(' '), week), c.accent, 11.5f, bold = true, modifier = GlanceModifier.defaultWeight())
				Btn("plus", 28.dp, c.accentSoft, c.accent, actionStartActivity(Widgets.open(context, "new/$today") { putExtra(MainActivity.EXTRA_NEW, today.toString()) }))
			}
			Gap(6.dp)
			WeekStrip(c, palette, repo, c.fg)
			Fill()
			if (next.isEmpty()) WText(tr("Nothing this week"), c.muted, 13f)
			for (event in next) EventRow(palette, event, c.fg, c.muted)
		}
	}

	/** 2×2/3×2: the month as numbers, today marked, a dot under days with something */
	@Composable
	private fun MiniMonth(context: Context, palette: Palette, month: YearMonth, repo: dev.pshell.calendar.data.Repo) {
		val c = colors(palette)
		val today = LocalDate.now()
		val weeks = MonthGrid.weeks(month)
		val events = repo.eventsIn(weeks.first().first(), weeks.last().last())
		val busy = events.flatMap { e -> generateSequence(e.start.toLocalDate()) { it.plusDays(1) }.takeWhile { !it.isAfter(e.end.toLocalDate()) }.take(40).toList() }.toSet()
		val open = actionStartActivity(Widgets.open(context, "month/$month") { putExtra(MainActivity.EXTRA_DAY, month.atDay(1).toString()) })
		val wide = size == WSize.S32
		val mark = if (wide) 20.dp else 17.dp
		WSurface(c, WLook.Card, onClick = open, padding = 10.dp) {
			Row(GlanceModifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
				WText(Say.monthYear(month).substringBefore(' '), c.accent, 12f, bold = true, modifier = GlanceModifier.defaultWeight())
				if (wide) WText(trn(events.count { YearMonth.from(it.start) == month }, "%d event", "%d events"), c.muted, 11f)
			}
			for (week in weeks) Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
				for ((i, day) in week.withIndex()) Box(GlanceModifier.defaultWeight(), contentAlignment = Alignment.Center) {
					val isToday = day == today
					if (isToday) Image(ImageProvider(Pics.shape(context, WShape.Round, mark, c.accent)), null, GlanceModifier.size(mark))
					else if (day in busy && YearMonth.from(day) == month && wide) Image(ImageProvider(Pics.shape(context, WShape.Round, mark, c.accentSoft)), null, GlanceModifier.size(mark))
					Text(day.dayOfMonth.toString(), style = style(
						when {
							isToday -> c.onAccent
							YearMonth.from(day) != month -> palette.faint
							i == 6 -> palette.red
							else -> palette.fg
						}, if (wide) 11f else 10f, bold = isToday || (day in busy && YearMonth.from(day) == month), align = TextAlign.Center))
				}
			}
		}
	}

	@Composable
	private fun HeadButton(context: Context, icon: String, color: Color, action: androidx.glance.action.Action) {
		Box(GlanceModifier.size(30.dp).clickable(action), contentAlignment = Alignment.Center) {
			Image(glyph(context, icon, 20.dp, color), null, GlanceModifier.size(20.dp))
		}
	}

	@Composable
	private fun WeekRow(context: Context, palette: Palette, month: YearMonth, week: MonthGrid.Week, today: LocalDate, cell: Float, height: Float, rows: Int) {
		Box(GlanceModifier.fillMaxWidth().height(height.dp)) {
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
							GlanceModifier.padding(top = 2.dp).size(22.dp).let { if (isToday) it.background(provider(colors(palette).accent)).cornerRadius(11.dp) else it },
							contentAlignment = Alignment.Center,
						) {
							Text(day.dayOfMonth.toString(), style = style(if (isToday) colors(palette).onAccent else color, 12f, bold = isToday, align = TextAlign.Center))
						}
					}
				}
			}
			Column(GlanceModifier.fillMaxWidth().padding(top = 25.dp)) {
				for (row in 0 until minOf(rows, week.used)) {
					Row(GlanceModifier.fillMaxWidth().height(15.dp)) {
						var column = 0
						for (bar in week.bars.filter { it.row == row }.sortedBy { it.from }) {
							if (bar.from > column) Spacer(GlanceModifier.width((cell * (bar.from - column)).dp))
							BarView(palette, bar, cell)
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
	private fun BarView(palette: Palette, bar: MonthGrid.Bar, cell: Float) {
		val color = Look.tone(palette, bar.event)
		val width = (cell * bar.span - 3f).coerceAtLeast(4f)
		Box(GlanceModifier.width((cell * bar.span).dp).height(14.dp).padding(horizontal = 1.5.dp)) {
			if (bar.event.solid) {
				// calm: a tint of the event's colour, its colour as the left edge, the text in the foreground
				Row(GlanceModifier.width(width.dp).height(14.dp).background(provider(color.copy(alpha = 0.22f).compositeOver(palette.surface))).cornerRadius(4.dp), verticalAlignment = Alignment.CenterVertically) {
					Box(GlanceModifier.width(3.dp).fillMaxHeight().background(provider(color))) {}
					Spacer(GlanceModifier.width(3.dp))
					Text(bar.event.title, style = style(palette.fg, 8.5f, bold = true), maxLines = 1)
				}
			} else {
				Row(GlanceModifier.width(width.dp).height(14.dp), verticalAlignment = Alignment.CenterVertically) {
					Box(GlanceModifier.width(3.dp).height(10.dp).background(provider(color)).cornerRadius(2.dp)) {}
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

// ── today: 1×1 count · 2×1/3×1/5×1 the next · 2×2 the next, big · 3×2 list · 5×2+ date, weather and timeline ──
class TodayWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			app.repo.changes.collectAsState().value
			val palette = app.palette.collectAsState().value
			val today = LocalDate.now()
			val now = LocalDateTime.now()
			val all = MonthGrid.dayList(today, app.repo.eventsIn(today, today))
			val events = all.filter { it.allDay || !it.end.isBefore(now) || it.end == it.start && !it.start.isBefore(now.minusHours(1)) }
			val c = colors(palette)
			val open = actionStartActivity(Widgets.open(context, "today") { putExtra(MainActivity.EXTRA_TAB, "today") })
			val timed = events.filter { !it.allDay }
			val next = timed.firstOrNull()
			val ink = c.content(WLook.Ink)
			val sub = c.secondary(WLook.Ink)
			when (size) {
				WSize.S11, WSize.S12 -> WSurface(c, WLook.Tone, onClick = open, padding = 4.dp) {
					Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
						WNumber("${events.size}", 28f, c.fg)
						WText(tr("left"), c.muted, 11f)
					}
				}
				WSize.S21 -> WSurface(c, WLook.Ink, onClick = open, padding = 12.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Bar4(next?.let { Look.tone(palette, it) } ?: c.accent, 40.dp)
						Gap(10.dp)
						Column(GlanceModifier.defaultWeight()) {
							WText(next?.let { Say.until(it.start, now) } ?: tr("Today"), c.accent, 11.5f, bold = true)
							WText(next?.title ?: tr("Nothing left"), ink, 14f, bold = true)
						}
					}
				}
				WSize.S31 -> WSurface(c, WLook.Ink, onClick = open, padding = 14.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						if (next != null) {
							WNumber(Say.time(next.start), 22f, ink)
							Gap(12.dp)
						}
						Column(GlanceModifier.defaultWeight()) {
							WText(next?.title ?: tr("Nothing left today"), ink, 14f, bold = true)
							if (next != null) WText(listOf(Look.agendaLine(next).substringAfter(" · ", ""), Say.until(next.start, now)).filter { it.isNotEmpty() }.joinToString(" · "), sub, 11.5f)
						}
					}
				}
				WSize.S41 -> WSurface(c, WLook.Card, onClick = open, padding = 14.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Bar4(next?.let { Look.tone(palette, it) } ?: c.accent, 40.dp)
						Gap(10.dp)
						Column(GlanceModifier.defaultWeight()) {
							WText(next?.title ?: tr("Nothing left today"), c.fg, 14f, bold = true)
							WText(next?.let { Look.agendaLine(it) } ?: tr("%d today", all.size), c.muted, 11.5f)
						}
						if (next != null) {
							Gap(8.dp)
							Box(GlanceModifier.background(provider(c.accentSoft)).cornerRadius(12.dp).padding(horizontal = 10.dp, vertical = 4.dp)) {
								WText(Say.until(next.start, now), c.accent, 12f, bold = true)
							}
						}
					}
				}
				WSize.S22 -> WSurface(c, WLook.Ink, onClick = open, padding = 14.dp) {
					WLabel(next?.let { Say.until(it.start, now) } ?: tr("Today"), c.accent, "calendar_today")
					Fill()
					WText(next?.title ?: tr("Nothing left today"), ink, 17f, bold = true, maxLines = 3)
					Gap(4.dp)
					WText(next?.let { Say.time(it.start) + if (timed.size > 1) tr(" · +%d more", timed.size - 1) else "" } ?: tr("%d today", all.size), sub, 11.5f)
				}
				WSize.S32 -> WSurface(c, WLook.Card, onClick = open, padding = 14.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WLabel(Say.weekdayShort(today) + " " + today.dayOfMonth, c.muted, "calendar_today")
						Fill()
						WText(tr("%d left", events.size), c.muted, 11.5f)
					}
					Fill()
					if (events.isEmpty()) WText(tr("Nothing left today"), c.muted, 13f)
					for (event in events.take(3)) EventRow(palette, event, c.fg, c.muted)
				}
				else -> {
					val weather = app.repo.weather.value
					val tall = size == WSize.S43 || size == WSize.S44
					val fits = if (tall) (if (size == WSize.S44) 6 else 4) else 3
					val shown = events.take(fits)
					// where "now" sits: after what already began
					val nowAt = shown.indexOfFirst { it.allDay.not() && it.start.isAfter(now) }.let { if (it < 0) shown.size else it }
					WSurface(c, WLook.Ink, onClick = open, padding = 16.dp) {
						if (!tall) Row(GlanceModifier.fillMaxSize()) {
							Column(GlanceModifier.width(84.dp).fillMaxHeight()) {
								WText(Say.head(today).substringBefore(',').uppercase(), c.accent, 11f, bold = true)
								Hero("${today.dayOfMonth}", 54f, ink, 84.dp)
								WText(Say.monthYear(YearMonth.from(today)).substringBefore(' '), sub, 11.5f)
								Fill()
								if (weather != null) Row(verticalAlignment = Alignment.CenterVertically) {
									WGlyph(weather.icon, 20.dp, palette.amber)
									Gap(6.dp)
									WText(Weather.deg(weather.temp), ink, 14f, bold = true)
								}
							}
							Gap(14.dp)
							Column(GlanceModifier.defaultWeight().fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
								if (shown.isEmpty()) WText(tr("Nothing left today"), sub, 13f)
								shown.forEachIndexed { index, event ->
									if (index == nowAt && index > 0) NowLine(palette)
									EventRow(palette, event, ink, sub)
								}
							}
						} else {
							Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
								WNumber("${today.dayOfMonth}", 30f, ink)
								Gap(10.dp)
								Column(GlanceModifier.defaultWeight()) {
									WText(Say.head(today).substringBefore(','), ink, 14f, bold = true)
									WText(Say.monthYear(YearMonth.from(today)).substringBefore(' '), sub, 11.5f)
								}
								if (weather != null) {
									WGlyph(weather.icon, 24.dp, palette.amber)
									Gap(6.dp)
									WText(Weather.deg(weather.temp), ink, 15f, bold = true)
								}
							}
							Fill()
							if (shown.isEmpty()) WText(tr("Nothing left today"), sub, 13f)
							shown.forEachIndexed { index, event ->
								if (index == nowAt && index > 0) NowLine(palette)
								EventRow(palette, event, ink, sub)
							}
						}
					}
				}
			}
		}
	}
}

// ── weather: its own sky behind white text ───────────────────────────────────
private val SKY_TEXT = Color(0xFFFFFFFF)
private val SKY_SUB = Color(0xC8FFFFFF)
private val SKY_SUN = Color(0xFFFFD77A)

/** the sky behind the weather: day, night or rain */
private fun sky(context: Context, size: androidx.compose.ui.unit.DpSize, weather: Weather?): Bitmap {
	val density = context.resources.displayMetrics.density
	val w = (size.width.value * density).toInt().coerceIn(8, 1400)
	val h = (size.height.value * density).toInt().coerceIn(8, 1400)
	val (top, bottom) = when {
		weather == null -> 0xFF3A6FB0.toInt() to 0xFF162A48.toInt()
		!weather.day -> 0xFF26305A.toInt() to 0xFF0E1226.toInt()
		weather.code >= 51 -> 0xFF4E6178.toInt() to 0xFF1C2634.toInt()
		else -> 0xFF3A6FB0.toInt() to 0xFF162A48.toInt()
	}
	val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
	val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = android.graphics.LinearGradient(0f, 0f, w * 0.35f, h.toFloat(), top, bottom, android.graphics.Shader.TileMode.CLAMP) }
	val radius = (if (size.width < 100.dp || size.height < 100.dp) 22f else 26f) * density
	Canvas(bitmap).drawRoundRect(android.graphics.RectF(0f, 0f, w.toFloat(), h.toFloat()), radius, radius, paint)
	return bitmap
}

@Composable
private fun Sky(weather: Weather?, open: androidx.glance.action.Action, padding: Dp, content: @Composable ColumnScope.() -> Unit) {
	val context = LocalContext.current
	Box(GlanceModifier.fillMaxSize().clickable(open)) {
		Image(ImageProvider(Pics.faded(sky(context, LocalSize.current, weather))), null, GlanceModifier.fillMaxSize(), contentScale = androidx.glance.layout.ContentScale.FillBounds)
		Column(GlanceModifier.fillMaxSize().padding(padding), content = content)
	}
}

class WeatherWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			app.repo.changes.collectAsState().value
			val palette = app.palette.collectAsState().value
			val weather = app.repo.weather.value
			val open = actionStartActivity(Widgets.open(context, "weather") { putExtra(MainActivity.EXTRA_TAB, "weather") })
			val track = SKY_TEXT.copy(alpha = 0.16f)
			if (weather == null) {
				Sky(null, open, 14.dp) {
					Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
						WGlyph("weather_cloudy", 24.dp, SKY_TEXT)
						if (size != WSize.S11 && size != WSize.S12) WText(tr("No weather yet"), SKY_SUB, 12f)
					}
				}
				return@provideContent
			}
			val hiLo = weather.today?.let { "${Weather.deg(it.max)} / ${Weather.deg(it.min)}" }.orEmpty()
			val now = LocalDateTime.now()
			when (size) {
				WSize.S11, WSize.S12 -> Sky(weather, open, 6.dp) {
					Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
						WGlyph(weather.icon, 22.dp, SKY_SUN)
						Gap(3.dp)
						WNumber(Weather.deg(weather.temp), 20f, SKY_TEXT)
					}
				}
				WSize.S21 -> Sky(weather, open, 12.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						WGlyph(weather.icon, 30.dp, SKY_SUN)
						Gap(10.dp)
						Column(GlanceModifier.defaultWeight()) {
							WNumber(Weather.deg(weather.temp), 22f, SKY_TEXT)
							WText(hiLo, SKY_SUB, 11.5f)
						}
					}
				}
				WSize.S31 -> Sky(weather, open, 14.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						WNumber(Weather.deg(weather.temp), 28f, SKY_TEXT)
						Gap(10.dp)
						Column(GlanceModifier.defaultWeight()) {
							WText(weather.text, SKY_TEXT, 13.5f, bold = true)
							WText(hiLo, SKY_SUB, 11.5f)
						}
						WGlyph(weather.icon, 30.dp, SKY_SUN)
					}
				}
				WSize.S41 -> Sky(weather, open, 14.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						WNumber(Weather.deg(weather.temp), 28f, SKY_TEXT)
						Gap(8.dp)
						Column(GlanceModifier.width(64.dp)) {
							WText(weather.text, SKY_TEXT, 12.5f, bold = true)
							WText(hiLo, SKY_SUB, 11f)
						}
						Hours(weather.from(now).drop(1).filterIndexed { i, _ -> i % 3 == 1 }.take(4))
					}
				}
				WSize.S22 -> Sky(weather, open, 14.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WText(weather.place.name, SKY_SUB, 11.5f, bold = true, modifier = GlanceModifier.defaultWeight())
						WGlyph(weather.icon, 26.dp, SKY_SUN)
					}
					Fill()
					Hero(Weather.deg(weather.temp), 54f, SKY_TEXT, room(14.dp))
					Gap(2.dp)
					WText(weather.text, SKY_TEXT, 13.5f, bold = true)
					WText(hiLo, SKY_SUB, 11.5f)
				}
				WSize.S32 -> Sky(weather, open, 14.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WNumber(Weather.deg(weather.temp), 50f, SKY_TEXT)
						Fill()
						WGlyph(weather.icon, 30.dp, SKY_SUN)
					}
					WText(listOf(weather.text, hiLo).filter { it.isNotEmpty() }.joinToString(" · "), SKY_SUB, 11.5f)
					Fill()
					Curve(weather, now, room(14.dp), labels = true)
				}
				else -> Sky(weather, open, 16.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WNumber(Weather.deg(weather.temp), 50f, SKY_TEXT)
						Gap(10.dp)
						Column(GlanceModifier.defaultWeight()) {
							WText(weather.text, SKY_TEXT, 14f, bold = true)
							WText(listOf(weather.place.name, hiLo).filter { it.isNotEmpty() }.joinToString(" · "), SKY_SUB, 11.5f)
						}
						WGlyph(weather.icon, 34.dp, SKY_SUN)
					}
					val tall = size == WSize.S43 || size == WSize.S44
					if (tall) Gap(10.dp) else Fill()
					Curve(weather, now, room(16.dp), labels = false)
					Hours(weather.from(now).drop(1).filterIndexed { i, _ -> i % 3 == 1 }.take(5))
					if (tall) {
						Fill()
						val days = weather.days.drop(1).take(if (size == WSize.S44) 6 else 3)
						val low = days.minOfOrNull { it.min } ?: 0.0
						val high = days.maxOfOrNull { it.max } ?: 1.0
						val span = (high - low).coerceAtLeast(1.0)
						val width = room(16.dp, 132.dp)
						for (day in days) Row(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
							WText(Say.weekdayShort(day.date), SKY_TEXT, 12f, bold = true, modifier = GlanceModifier.width(36.dp))
							WGlyph(day.icon, 16.dp, SKY_SUN)
							WText(Weather.deg(day.min), SKY_SUB, 11.5f, modifier = GlanceModifier.width(34.dp).padding(start = 6.dp))
							Image(ImageProvider(rangeBar(context, ((day.min - low) / span).toFloat(), ((day.max - low) / span).toFloat(), width, 6.dp, SKY_SUN, track)), null, GlanceModifier.defaultWeight().height(6.dp))
							WText(" " + Weather.deg(day.max), SKY_TEXT, 11.5f, bold = true)
						}
					}
				}
			}
		}
	}

	/** the next hours: time, icon, temperature */
	@Composable
	private fun RowScope.Hours(hours: List<dev.pshell.calendar.data.Hour>) {
		Row(GlanceModifier.defaultWeight()) {
			for (hour in hours) Column(GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.CenterHorizontally) {
				WText("${hour.at.hour}", SKY_SUB, 10.5f)
				WGlyph(hour.icon, 16.dp, SKY_TEXT)
				WText(Weather.deg(hour.temp), SKY_TEXT, 11f, bold = true)
			}
		}
	}

	@Composable
	private fun ColumnScope.Hours(hours: List<dev.pshell.calendar.data.Hour>) {
		Row(GlanceModifier.fillMaxWidth()) {
			for (hour in hours) Column(GlanceModifier.defaultWeight(), horizontalAlignment = Alignment.CenterHorizontally) {
				WText("${hour.at.hour}", SKY_SUB, 10.5f)
				WGlyph(hour.icon, 16.dp, SKY_TEXT)
				WText(Weather.deg(hour.temp), SKY_TEXT, 11f, bold = true)
			}
		}
	}

	/** the day's temperature as a curve */
	@Composable
	private fun Curve(weather: Weather, now: LocalDateTime, width: Dp, labels: Boolean) {
		val hours = weather.from(now).take(13)
		if (hours.size < 3) return
		Image(ImageProvider(Pics.line(LocalContext.current, hours.map { it.temp.toFloat() }, width, 32.dp, SKY_SUN)), null, GlanceModifier.fillMaxWidth().height(32.dp))
		if (labels) Row(GlanceModifier.fillMaxWidth()) {
			for (hour in hours.filterIndexed { i, _ -> i % 3 == 0 }) WText("${hour.at.hour}", SKY_SUB, 10.5f, modifier = GlanceModifier.defaultWeight())
		}
	}
}

// ── parcels: the next one and its four steps ───────────────────────────────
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
			val first = parcels.firstOrNull()
			val arriving = first?.let { it.state == "out" || it.expectedDay == today } == true
			val c = colors(palette)
			val a = amber(palette)
			val open = actionStartActivity(Widgets.open(context, "tracking") { putExtra(MainActivity.EXTRA_TAB, "tracking") })
			fun whenOf(p: Watch): String = when {
				p.state == "out" || p.expectedDay == today -> tr("Today")
				p.state == "pickup" -> tr("Pick up")
				p.expectedDay != null -> Say.weekdayShort(p.expectedDay!!)
				silent(p) -> ""
				else -> Parcels.stateText(p.state, p.stage)
			}
			fun line(p: Watch) = listOf(p.carrierName, if (silent(p)) "" else Parcels.stateText(p.state, p.stage)).filter { it.isNotEmpty() }.joinToString(" · ")
			val track = c.track
			when (size) {
				WSize.S11, WSize.S12 -> WSurface(a, if (arriving) WLook.Solid else WLook.Card, onClick = open, padding = 4.dp) {
					val look = if (arriving) WLook.Solid else WLook.Card
					Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
						WGlyph(if (arriving) "truck_delivery_outline" else "package_variant_closed", 22.dp, if (arriving) a.onAccent else a.accent)
						Gap(3.dp)
						WNumber("${parcels.size}", 20f, a.content(look))
					}
				}
				WSize.S21 -> WSurface(c, WLook.Card, onClick = open, padding = 12.dp) {
					Fill()
					WText(first?.let { shown(it) } ?: tr("No parcels"), c.fg, 13f, bold = true)
					if (first != null) {
						WText(whenOf(first), a.accent, 11.5f, bold = true)
						Gap(5.dp)
						Stage(palette, first, track)
					}
					Fill()
				}
				WSize.S31 -> WSurface(c, WLook.Card, onClick = open, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Tile(if (arriving) "truck_delivery_outline" else "package_variant_closed", 32.dp, a.accentSoft, a.accent)
						Gap(10.dp)
						Column(GlanceModifier.defaultWeight()) {
							Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
								WText(first?.let { shown(it) } ?: tr("No parcels"), c.fg, 13f, bold = true, modifier = GlanceModifier.defaultWeight())
								if (first != null) WText(whenOf(first), a.accent, 11.5f, bold = true)
							}
							if (first != null) {
								Gap(5.dp)
								Stage(palette, first, track)
								Gap(3.dp)
								WText(line(first), c.muted, 11f)
							}
						}
					}
				}
				WSize.S41 -> WSurface(c, WLook.Card, onClick = open, padding = 12.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Tile(if (arriving) "truck_delivery_outline" else "package_variant_closed", 40.dp, a.accentSoft, a.accent)
						Gap(12.dp)
						Column(GlanceModifier.defaultWeight()) {
							WText(first?.let { shown(it) } ?: tr("No parcels"), c.fg, 14f, bold = true)
							if (first != null) {
								WText(line(first), c.muted, 11.5f)
								Gap(4.dp)
								Stage(palette, first, track)
							}
						}
						if (first != null) {
							Gap(12.dp)
							Column(horizontalAlignment = Alignment.End) {
								WNumber(whenOf(first), 20f, a.accent)
								if (parcels.size > 1) WText(tr("+%d more", parcels.size - 1), c.muted, 11f)
							}
						}
					}
				}
				WSize.S22 -> WSurface(c, WLook.Ink, onClick = open, padding = 14.dp) {
					WLabel(tr("Parcels · %d", parcels.size), c.secondary(WLook.Ink), "package_variant_closed")
					Fill()
					WText(first?.let { shown(it) } ?: tr("Nothing on its way"), c.content(WLook.Ink), 16f, bold = true, maxLines = 2)
					if (first != null) {
						WText(whenOf(first), a.accent, 12f, bold = true)
						Gap(8.dp)
						Stage(palette, first, track)
					}
				}
				else -> {
					val rows = when (size) { WSize.S32 -> 2; WSize.S42 -> 3; else -> 5 }
					WSurface(c, WLook.Card, onClick = open, padding = 14.dp) {
						Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
							WLabel(tr("Parcels"), c.muted, "package_variant_closed")
							Fill()
							WText("${parcels.size}", c.muted, 11.5f, bold = true)
						}
						if (parcels.isEmpty()) {
							Fill()
							Column(GlanceModifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
								WGlyph("package_variant_closed", 30.dp, c.faint)
								Gap(6.dp)
								WText(tr("Nothing on its way"), c.muted, 13f)
							}
						}
						for ((index, parcel) in parcels.take(rows).withIndex()) {
							Fill()
							Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
								if (size != WSize.S32) {
									Tile(if (parcel.state == "out") "truck_delivery_outline" else if (parcel.state == "pickup") "store_outline" else "package_variant_closed", 32.dp, a.accentSoft, a.accent)
									Gap(10.dp)
								}
								Column(GlanceModifier.defaultWeight()) {
									Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
										WText(shown(parcel), c.fg, 13f, bold = true, modifier = GlanceModifier.defaultWeight())
										WText(whenOf(parcel), if (whenOf(parcel) == tr("Today")) a.accent else c.muted, 11.5f, bold = whenOf(parcel) == tr("Today"))
									}
									Gap(5.dp)
									Stage(palette, parcel, track)
								}
							}
						}
						Fill()
					}
				}
			}
		}
	}
}

// ── the next reminder; due ones turn solid ─────────────────────────────────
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
			val rest = open.filter { it != next }.sortedBy { it.next ?: Double.MAX_VALUE }
			val c = colors(palette)
			val openToday = actionStartActivity(Widgets.open(context, "today") { putExtra(MainActivity.EXTRA_TAB, "today") })
			val hot = next != null && next.id in active
			val title = next?.title ?: tr("Nothing to remember")
			val whenText = next?.let { Look.reminderWhen(it) }.orEmpty()
			when (size) {
				WSize.S11, WSize.S12 -> WSurface(c, WLook.Solid, onClick = openToday, padding = 4.dp) {
					Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
						WGlyph("bell_ring_outline", 22.dp, c.onAccent)
						Gap(3.dp)
						WNumber("${open.size}", 20f, c.onAccent)
					}
				}
				WSize.S21 -> WSurface(c, WLook.Solid, onClick = openToday, padding = 14.dp) {
					Fill()
					if (whenText.isNotEmpty()) WText(whenText, c.onAccent.copy(alpha = 0.75f), 11.5f, bold = true)
					WText(title, c.onAccent, 14f, bold = true)
					Fill()
				}
				WSize.S31 -> WSurface(c, WLook.Solid, onClick = openToday, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Tile("bell_ring_outline", 32.dp, c.onAccent.copy(alpha = 0.14f), c.onAccent)
						Gap(10.dp)
						Column(GlanceModifier.defaultWeight()) {
							WText(title, c.onAccent, 14f, bold = true)
							if (whenText.isNotEmpty()) WText(whenText, c.onAccent.copy(alpha = 0.75f), 11.5f)
						}
					}
				}
				WSize.S41 -> WSurface(c, if (hot) WLook.Solid else WLook.Card, onClick = openToday, padding = 12.dp) {
					val look = if (hot) WLook.Solid else WLook.Card
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Tile("bell_ring_outline", 40.dp, if (hot) c.onAccent.copy(alpha = 0.14f) else c.accentSoft, if (hot) c.onAccent else c.accent)
						Gap(12.dp)
						Column(GlanceModifier.defaultWeight()) {
							WText(title, c.content(look), 14f, bold = true)
							if (whenText.isNotEmpty()) WText(whenText, c.secondary(look), 11.5f)
						}
						if (rest.isNotEmpty()) {
							Gap(8.dp)
							WText(tr("+%d more", rest.size), c.secondary(look), 11.5f, bold = true)
						}
					}
				}
				WSize.S22 -> WSurface(c, if (hot || next != null) WLook.Solid else WLook.Card, onClick = openToday, padding = 14.dp) {
					val look = if (hot || next != null) WLook.Solid else WLook.Card
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WText(whenText.ifEmpty { tr("Reminders") }, c.secondary(look), 11.5f, bold = true, modifier = GlanceModifier.defaultWeight())
						WGlyph("bell_ring_outline", 18.dp, c.content(look))
					}
					Fill()
					WText(title, c.content(look), 17f, bold = true, maxLines = 3)
					if (rest.isNotEmpty()) {
						Gap(4.dp)
						WText(tr("+%d more", rest.size), c.secondary(look), 11.5f)
					}
				}
				WSize.S32 -> WSurface(c, if (hot) WLook.Solid else WLook.Ink, onClick = openToday, padding = 14.dp) {
					val look = if (hot) WLook.Solid else WLook.Ink
					WLabel(whenText.ifEmpty { tr("Reminders") }, if (hot) c.secondary(look) else c.accent, "bell_ring_outline")
					Fill()
					WText(title, c.content(look), 17f, bold = true, maxLines = 2)
					rest.firstOrNull()?.let {
						Gap(6.dp)
						WText(tr("then · %s · %s", it.title, Look.reminderWhen(it)), c.secondary(look), 11.5f)
					}
				}
				else -> WSurface(c, if (hot) WLook.Solid else WLook.Card, onClick = openToday, padding = 14.dp) {
					val look = if (hot) WLook.Solid else WLook.Card
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						Tile("bell_ring_outline", 40.dp, if (hot) c.onAccent.copy(alpha = 0.14f) else c.accentSoft, if (hot) c.onAccent else c.accent)
						Gap(12.dp)
						Column(GlanceModifier.defaultWeight()) {
							if (whenText.isNotEmpty()) WText(whenText, if (hot) c.secondary(look) else c.accent, 11.5f, bold = true)
							WText(title, c.content(look), 17f, bold = true)
						}
					}
					Fill()
					for (other in rest.take(if (size == WSize.S42) 2 else 5)) Row(GlanceModifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
						Image(ImageProvider(Pics.shape(context, WShape.Round, 8.dp, if (Quick.insists(other.level)) palette.amber else c.accent)), null, GlanceModifier.size(8.dp))
						Gap(8.dp)
						WText(other.title, c.content(look), 13f, bold = true, modifier = GlanceModifier.defaultWeight())
						WText(Look.reminderWhen(other), c.secondary(look), 11.5f)
					}
				}
			}
		}
	}
}

// ── quick add: type or speak a reminder ────────────────────────────────────
class QuickWidget : GlanceAppWidget() {
	override val sizeMode = SizeMode.Exact

	override suspend fun provideGlance(context: Context, id: GlanceId) {
		val app = context.applicationContext as App
		provideContent {
			app.repo.changes.collectAsState().value
			val palette = app.palette.collectAsState().value
			val c = colors(palette)
			val type = actionStartActivity(dev.pshell.calendar.quick.QuickActivity.intent(context, voice = false))
			val speak = actionStartActivity(dev.pshell.calendar.quick.QuickActivity.intent(context, voice = true))
			when (size) {
				WSize.S11, WSize.S12 -> WSurface(c, WLook.Solid, onClick = type, padding = 4.dp) {
					Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { WGlyph("bell_plus_outline", 28.dp, c.onAccent) }
				}
				// two halves: type · speak (a label would not fit)
				WSize.S21 -> WSurface(c, WLook.Solid, padding = 0.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Box(GlanceModifier.defaultWeight().fillMaxHeight().clickable(type), contentAlignment = Alignment.Center) { WGlyph("bell_plus_outline", 26.dp, c.onAccent) }
						Box(GlanceModifier.width(1.dp).height(32.dp).background(provider(c.onAccent.copy(alpha = 0.18f)))) {}
						Box(GlanceModifier.defaultWeight().fillMaxHeight().clickable(speak), contentAlignment = Alignment.Center) { WGlyph("microphone", 24.dp, c.onAccent) }
					}
				}
				WSize.S31 -> WSurface(c, WLook.Solid, WShape.Pill, onClick = type, padding = 8.dp) {
					Row(GlanceModifier.fillMaxSize().padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
						WGlyph("bell_plus_outline", 22.dp, c.onAccent)
						Gap(10.dp)
						WText(tr("Remind me"), c.onAccent, 14f, bold = true, modifier = GlanceModifier.defaultWeight())
						Btn("microphone", 36.dp, c.onAccent.copy(alpha = 0.14f), c.onAccent, speak)
					}
				}
				WSize.S41 -> WSurface(c, WLook.Card, WShape.Pill, onClick = type, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
						WGlyph("bell_plus_outline", 24.dp, c.accent)
						Gap(14.dp)
						WText(tr("Remind me"), c.fg, 16f, modifier = GlanceModifier.defaultWeight())
						Btn("microphone", 48.dp, c.accent, c.onAccent, speak)
					}
				}
				WSize.S22, WSize.S32 -> WSurface(c, WLook.Solid, onClick = type, padding = 14.dp) {
					Tile("bell_plus_outline", 40.dp, c.onAccent.copy(alpha = 0.14f), c.onAccent)
					Fill()
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WText(tr("Remind me"), c.onAccent, 17f, bold = true, modifier = GlanceModifier.defaultWeight())
						Btn("microphone", 34.dp, c.onAccent.copy(alpha = 0.14f), c.onAccent, speak)
					}
				}
				else -> {
					val rows = if (size == WSize.S42) 2 else 5
					val next = Quick.upcoming(app.repo.reminders.value, app.repo.active.value, rows)
					WSurface(c, WLook.Card, padding = 12.dp) {
						Field(c, palette, type, speak)
						Fill()
						for (reminder in next) Row(
							GlanceModifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 3.dp).clickable(actionStartActivity(Widgets.open(context, "today") { putExtra(MainActivity.EXTRA_TAB, "today") })),
							verticalAlignment = Alignment.CenterVertically,
						) {
							Image(ImageProvider(Pics.shape(context, WShape.Round, 8.dp, if (Quick.insists(reminder.level)) palette.amber else c.accent)), null, GlanceModifier.size(8.dp))
							Gap(8.dp)
							WText(reminder.title, c.fg, 13f, bold = true, modifier = GlanceModifier.defaultWeight())
							Gap(8.dp)
							WText(Quick.whenText(reminder), c.muted, 11.5f)
						}
					}
				}
			}
		}
	}

	/** `.field`: "Remind me…" and the mic */
	@Composable
	private fun Field(c: WColors, palette: Palette, type: androidx.glance.action.Action, speak: androidx.glance.action.Action) {
		Row(
			GlanceModifier.fillMaxWidth().height(46.dp).background(provider(palette.surface2.copy(alpha = palette.widgetAlpha))).cornerRadius(23.dp).padding(start = 16.dp, end = 6.dp).clickable(type),
			verticalAlignment = Alignment.CenterVertically,
		) {
			WGlyph("bell_plus_outline", 20.dp, palette.muted)
			Gap(10.dp)
			WText(tr("Remind me…"), palette.muted, 14f, modifier = GlanceModifier.defaultWeight())
			Btn("microphone", 34.dp, c.accent, c.onAccent, speak)
		}
	}
}

// ── the next meeting: countdown and Join ───────────────────────────────────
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
			val join = meeting?.let { actionStartActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it.join)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
			val openToday = actionStartActivity(Widgets.open(context, "today") { putExtra(MainActivity.EXTRA_TAB, "today") })
			val minutes = meeting?.let { java.time.Duration.between(now, it.start).toMinutes() } ?: 0
			val count = if (meeting == null) "–" else if (minutes <= 0) tr("now") else if (minutes < 100) "$minutes" else tr("%dh", (minutes + 30) / 60)
			val unit = if (meeting != null && minutes in 1..99) tr("min") else ""
			val fill = if (meeting == null) 0f else (1f - minutes.coerceIn(0, 60) / 60f)
			val ink = c.content(WLook.Ink)
			val sub = c.secondary(WLook.Ink)
			val title = meeting?.title ?: tr("No meeting")
			val time = meeting?.let { Say.time(it.start) + " · " + Meetings.kindOf(it.join) }.orEmpty()
			when (size) {
				WSize.S11, WSize.S12 -> WSurface(c, if (meeting != null && minutes <= 5) WLook.Solid else WLook.Card, onClick = join ?: openToday, padding = 4.dp) {
					val look = if (meeting != null && minutes <= 5) WLook.Solid else WLook.Card
					Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
						WGlyph("video_outline", 20.dp, if (look == WLook.Solid) c.onAccent else c.accent)
						Gap(3.dp)
						WText(if (unit.isNotEmpty()) tr("%sm", count) else count, c.content(look), 14f, bold = true)
					}
				}
				WSize.S21 -> WSurface(c, WLook.Ink, onClick = join ?: openToday, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Countdown(c, fill, count, unit, 46.dp, 5.dp, 15f, ink, sub)
						Gap(8.dp)
						WText(title, ink, 12.5f, bold = true, maxLines = 2, modifier = GlanceModifier.defaultWeight())
					}
				}
				WSize.S31, WSize.S41 -> WSurface(c, WLook.Ink, onClick = openToday, padding = 10.dp) {
					Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
						Countdown(c, fill, count, unit, if (size == WSize.S41) 50.dp else 48.dp, 5.dp, 15f, ink, sub)
						Gap(10.dp)
						Column(GlanceModifier.defaultWeight()) {
							WText(title, ink, 14f, bold = true)
							if (time.isNotEmpty()) WText(time, sub, 11.5f)
						}
						if (join != null) {
							Gap(8.dp)
							if (size == WSize.S41) PillButton("video_outline", tr("Join"), 84.dp, c.accent, c.onAccent, join)
							else Btn("video_outline", 34.dp, c.accent, c.onAccent, join)
						}
					}
				}
				WSize.S22 -> WSurface(c, WLook.Ink, onClick = join ?: openToday, padding = 14.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						Countdown(c, fill, count, unit, 54.dp, 6.dp, 18f, ink, sub)
						Fill()
						WGlyph("video_outline", 22.dp, c.accent)
					}
					Fill()
					WText(title, ink, 14.5f, bold = true, maxLines = 2)
					if (time.isNotEmpty()) WText(time, sub, 11.5f)
				}
				WSize.S32 -> WSurface(c, WLook.Ink, onClick = openToday, padding = 14.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						Countdown(c, fill, count, unit, 54.dp, 6.dp, 18f, ink, sub)
						Gap(10.dp)
						Column(GlanceModifier.defaultWeight()) {
							WText(title, ink, 14f, bold = true, maxLines = 2)
							if (time.isNotEmpty()) WText(time, sub, 11.5f)
						}
					}
					Fill()
					if (join != null) PillButton("video_outline", tr("Join"), room(14.dp), c.accent, c.onAccent, join)
				}
				else -> WSurface(c, WLook.Ink, onClick = openToday, padding = 16.dp) {
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						Countdown(c, fill, count, unit, 84.dp, 8.dp, 28f, ink, sub)
						Gap(14.dp)
						Column(GlanceModifier.defaultWeight()) {
							WText(tr("Next meeting"), c.accent, 11.5f, bold = true)
							WText(title, ink, 17f, bold = true)
							if (meeting != null) WText(Say.time(meeting.start) + " – " + Say.time(meeting.end) + " · " + Meetings.kindOf(meeting.join), sub, 11.5f)
						}
					}
					Fill()
					Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
						WText(meeting?.location?.takeIf { it.isNotEmpty() } ?: "", sub, 11.5f, modifier = GlanceModifier.defaultWeight())
						if (join != null) PillButton("video_outline", tr("Join"), 96.dp, c.accent, c.onAccent, join)
					}
				}
			}
		}
	}

	/** the minutes left in a ring that fills over the last hour */
	@Composable
	private fun Countdown(c: WColors, fill: Float, count: String, unit: String, size: Dp, stroke: Dp, text: Float, ink: Color, sub: Color) {
		Box(GlanceModifier.size(size), contentAlignment = Alignment.Center) {
			Image(ImageProvider(Pics.ring(LocalContext.current, listOf(fill to c.accent), size, stroke, c.track)), null, GlanceModifier.size(size))
			Column(horizontalAlignment = Alignment.CenterHorizontally) {
				WNumber(count, text, ink)
				if (unit.isNotEmpty()) WText(unit, sub, 9.5f)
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
