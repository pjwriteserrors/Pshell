package dev.pshell.calendar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.calendar.App
import dev.pshell.calendar.data.Event
import dev.pshell.calendar.data.MonthGrid
import dev.pshell.calendar.data.Repo
import dev.pshell.calendar.data.Source
import dev.pshell.calendar.data.Text as Say
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

private const val PAGES = 1200
private const val MIDDLE = PAGES / 2
private const val ROWS = 3
private val WEEK = 88.dp

/** Mockup screen 2: month (swipe between months), day, week and agenda; a tap on a day lists it. */
@Composable
fun CalendarScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val changes by repo.changes.collectAsState()
	val today = LocalDate.now()
	var menu by remember { mutableStateOf(false) }
	val pager = rememberPagerState(initialPage = MIDDLE + monthsBetween(YearMonth.from(today), YearMonth.from(nav.day))) { PAGES }
	val shown = YearMonth.from(today).plusMonths((pager.currentPage - MIDDLE).toLong())
	val scope = rememberCoroutineScope()

	// the day picked from outside (a widget) moves the pager
	LaunchedEffect(nav.day) {
		val wanted = MIDDLE + monthsBetween(YearMonth.from(today), YearMonth.from(nav.day))
		if (nav.view == View.Month && wanted != pager.currentPage) pager.scrollToPage(wanted)
	}
	LaunchedEffect(pager) {
		snapshotFlow { pager.currentPage }.collect { page ->
			val month = YearMonth.from(today).plusMonths((page - MIDDLE).toLong())
			if (!repo.hasMonth(month)) repo.ensureMonth(month)
			if (YearMonth.from(nav.day) != month) nav.day = if (month == YearMonth.from(today)) today else month.atDay(1)
		}
	}

	Box(Modifier.fillMaxSize()) {
		Body(onRefresh = {
			repo.ensureMonth(YearMonth.from(nav.day))
			repo.refreshAll()
		}, bottom = 90) {
			// .mhead
			Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				HeadIcon("menu") { menu = true }
				val title = when (nav.view) {
					View.Month -> Say.month(shown, today)
					View.Day -> Say.day(nav.day)
					View.Week -> Say.month(YearMonth.from(nav.day), today)
					View.Agenda -> "Agenda"
				}
				Text(title, color = Theme.colors.fg, style = Theme.text(24f, 700, (-0.4).sp), maxLines = 1)
				Spacer(Modifier.weight(1f))
				if (nav.view == View.Day || nav.view == View.Week) {
					val step = if (nav.view == View.Day) 1L else 7L
					HeadIcon("chevron_left") { nav.day = nav.day.minusDays(step) }
					HeadIcon("chevron_right") { nav.day = nav.day.plusDays(step) }
				}
				HeadIcon("calendar_today") {
					nav.day = today
					scope.launch { pager.animateScrollToPage(MIDDLE) }
				}
				HeadIcon("magnify") {
					nav.searching = !nav.searching
					if (nav.searching) nav.view = View.Agenda
				}
			}
			Segmented(View.entries.map { it to it.label }, nav.view) {
				nav.view = it
				if (it != View.Agenda) nav.searching = false
			}

			when (nav.view) {
				View.Month -> {
					val weeks = MonthGrid.weeks(shown).size
					HorizontalPager(pager, Modifier.fillMaxWidth().height(18.dp + WEEK * weeks), verticalAlignment = Alignment.Top, beyondViewportPageCount = 1) { page ->
						val month = YearMonth.from(today).plusMonths((page - MIDDLE).toLong())
						val events = remember(changes, month) { MonthGrid.span(month).let { (a, b) -> repo.eventsIn(a, b) } }
						MonthView(month, events, today, nav.day) { nav.day = it }
					}
					val list = remember(changes, nav.day) { MonthGrid.dayList(nav.day, repo.eventsIn(nav.day, nav.day)) }
					DayLine(nav.day, list, nav)
				}
				View.Day -> {
					LaunchedEffect(nav.day) { if (!repo.hasMonth(YearMonth.from(nav.day))) repo.ensureMonth(YearMonth.from(nav.day)) }
					val list = remember(changes, nav.day) { MonthGrid.dayList(nav.day, repo.eventsIn(nav.day, nav.day)) }
					for (event in list) CalendarRow(event, nav, showEnd = true)
				}
				View.Week -> {
					val monday = nav.day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
					LaunchedEffect(monday) {
						for (month in setOf(YearMonth.from(monday), YearMonth.from(monday.plusDays(6)))) if (!repo.hasMonth(month)) repo.ensureMonth(month)
					}
					val all = remember(changes, monday) { repo.eventsIn(monday, monday.plusDays(6)) }
					for (i in 0L until 7L) {
						val day = monday.plusDays(i)
						val list = MonthGrid.dayList(day, all)
						DayLabel(day, list.size, today) { nav.day = day; nav.view = View.Day }
						for (event in list) CalendarRow(event, nav)
					}
				}
				View.Agenda -> Agenda(repo, nav, today, changes)
			}
		}
		if (nav.view != View.Agenda || !nav.searching) Fab("plus") { nav.push(Page.Edit(null, nav.day)) }
	}
	if (menu) Calendars(repo, shell) { menu = false }
}

private fun monthsBetween(a: YearMonth, b: YearMonth) = ((b.year - a.year) * 12 + (b.monthValue - a.monthValue))

/** `.mhead .iconbtn`: no background */
@Composable
private fun HeadIcon(icon: String, onClick: () -> Unit) {
	Box(Modifier.size(34.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) { Glyph(icon, 18f) }
}

/** `.month`: the days of the week, then the weeks with the entries as bars */
@Composable
fun MonthView(month: YearMonth, events: List<Event>, today: LocalDate, selected: LocalDate?, height: Dp = WEEK, rows: Int = ROWS, onDay: (LocalDate) -> Unit) {
	val weeks = remember(month, events, rows) { MonthGrid.layout(month, events, rows) }
	Column(Modifier.fillMaxWidth()) {
		Row(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
			for ((i, name) in listOf("M", "T", "W", "T", "F", "S", "S").withIndex()) {
				Text(name, Modifier.weight(1f), color = if (i == 6) Theme.colors.red else Theme.colors.muted, style = Theme.text(11f), textAlign = TextAlign.Center)
			}
		}
		for (week in weeks) WeekView(week, month, today, selected, height, rows, onDay)
	}
}

@Composable
private fun WeekView(week: MonthGrid.Week, month: YearMonth, today: LocalDate, selected: LocalDate?, height: Dp, rows: Int, onDay: (LocalDate) -> Unit) {
	BoxWithConstraints(Modifier.fillMaxWidth().height(height)) {
		val cell = maxWidth / 7
		Box(Modifier.fillMaxWidth().height(1.dp).background(Theme.colors.line))
		Row(Modifier.fillMaxSize()) {
			for ((i, day) in week.days.withIndex()) {
				val isToday = day == today
				Box(
					Modifier.weight(1f).height(height).background(if (day == selected) Theme.colors.surface else Color.Transparent).clickable { onDay(day) }.padding(top = 3.dp),
					contentAlignment = Alignment.TopCenter,
				) {
					Box(Modifier.size(22.dp).clip(CircleShape).background(if (isToday) Theme.colors.primary else Color.Transparent), contentAlignment = Alignment.Center) {
						Text(
							day.dayOfMonth.toString(),
							color = when {
								isToday -> Theme.colors.onPrimary
								YearMonth.from(day) != month -> Theme.colors.faint
								i == 6 -> Theme.colors.red
								else -> Theme.colors.fg
							},
							style = Theme.text(12f, if (isToday) 700 else 400),
						)
					}
				}
			}
		}
		for (bar in week.bars) {
			val color = Look.tone(Theme.colors, bar.event)
			Box(
				Modifier.offset(x = cell * bar.from, y = 27.dp + 17.dp * bar.row).width(cell * bar.span).height(15.dp).padding(horizontal = 1.5.dp)
					.clip(RoundedCornerShape(4.dp)).background(if (bar.event.solid) color else Color.Transparent).padding(horizontal = if (bar.event.solid) 4.dp else 2.dp),
				contentAlignment = Alignment.CenterStart,
			) {
				if (bar.event.solid) {
					Text(bar.event.title, color = Theme.colors.bg, style = Theme.text(9.5f, 600).copy(lineHeight = 15.sp), maxLines = 1, overflow = TextOverflow.Clip, softWrap = false)
				} else Row(verticalAlignment = Alignment.CenterVertically) {
					Box(Modifier.width(3.dp).height(9.dp).clip(RoundedCornerShape(2.dp)).background(color))
					Text(bar.event.title, Modifier.padding(start = 3.dp), color = Theme.colors.fg, style = Theme.text(9.5f, 500).copy(lineHeight = 15.sp), maxLines = 1, overflow = TextOverflow.Clip, softWrap = false)
				}
			}
		}
		for ((i, count) in week.more.withIndex()) {
			if (count == 0) continue
			Text(
				"+$count", Modifier.offset(x = cell * i, y = 27.dp + 17.dp * rows).width(cell), color = Theme.colors.muted,
				style = Theme.text(9.5f), textAlign = TextAlign.Center,
			)
		}
	}
}

/** `.dayline`: the picked day under the month */
@Composable
private fun DayLine(day: LocalDate, events: List<Event>, nav: Nav) {
	Column(Modifier.padding(top = 8.dp)) {
		Row(Modifier.padding(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Text(Say.dayNumber(day), color = Theme.colors.fg, style = Theme.text(13f, 600))
			Text("${events.size} event${if (events.size == 1) "" else "s"}", color = Theme.colors.muted, style = Theme.text(12f))
		}
		for (event in events) CalendarRow(event, nav)
	}
}

@Composable
private fun DayLabel(day: LocalDate, count: Int, today: LocalDate, onClick: () -> Unit) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(start = 6.dp, end = 6.dp, top = 12.dp, bottom = 6.dp),
		verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		Text(Say.dayNumber(day), color = if (day == today) Theme.colors.primary else Theme.colors.fg, style = Theme.text(13f, 600))
		if (count > 0) Text("$count event${if (count == 1) "" else "s"}", color = Theme.colors.muted, style = Theme.text(12f))
	}
}

@Composable
private fun CalendarRow(event: Event, nav: Nav, showEnd: Boolean = false) {
	EventRow(
		time = if (event.allDay) "" else Say.time(event.start),
		until = if (event.allDay) "all day" else if (showEnd && event.end != event.start) Say.time(event.end) else "",
		color = Look.tone(Theme.colors, event), title = event.title,
		onClick = {
			when (event.source) {
				Source.Parcel -> nav.push(Page.Parcel(event.ref))
				Source.Reminder -> Unit
				Source.Expense -> nav.openExpense(event.ref)
				else -> nav.push(Page.Details(event))
			}
		},
		details = if (showEnd && event.location.isNotBlank()) ({ Detail("map_marker_outline", event.location) }) else null,
	)
}

/** The next 60 days by day; with the search, everything loaded that matches. */
@Composable
private fun Agenda(repo: Repo, nav: Nav, today: LocalDate, changes: Int) {
	var query by rememberSaveable { mutableStateOf("") }
	LaunchedEffect(Unit) {
		for (i in 0L..2L) YearMonth.from(today).plusMonths(i).let { if (!repo.hasMonth(it)) repo.ensureMonth(it) }
	}
	if (nav.searching) Field(query, { query = it }, "Search", Modifier.padding(bottom = 14.dp), icon = "magnify")
	val words = query.trim().lowercase()
	val events = remember(changes, words) {
		if (words.isEmpty()) repo.eventsIn(today, today.plusDays(60))
		else repo.eventsIn(today.minusDays(120), today.plusDays(240)).filter { e ->
			listOf(e.title, e.location, e.notes, e.calendarName).any { it.lowercase().contains(words) }
		}
	}
	val days = remember(events, words) {
		val from = if (words.isEmpty()) today else events.minOfOrNull { it.firstDay } ?: today
		events.flatMap { e -> generateSequence(maxOf(e.firstDay, from)) { it.plusDays(1) }.takeWhile { !it.isAfter(e.lastDay) && !it.isAfter(today.plusDays(240)) }.map { it to e } }
			.groupBy({ it.first }, { it.second }).toSortedMap()
	}
	for ((day, list) in days) {
		DayLabel(day, list.size, today) {
			nav.day = day
			nav.view = View.Day
		}
		for (event in MonthGrid.dayList(day, list)) CalendarRow(event, nav)
	}
}

/** `menu`: which calendars and sources show */
@Composable
private fun Calendars(repo: Repo, shell: Shell, onDismiss: () -> Unit) {
	val hidden by repo.hidden.collectAsState()
	val calendars by repo.calendars.collectAsState()
	val phone by repo.phoneCalendar.collectAsState()
	val phoneContacts by repo.phoneContacts.collectAsState()
	val scope = androidx.compose.runtime.rememberCoroutineScope()
	var moving by remember { mutableStateOf<List<dev.pshell.calendar.data.ContactForm>?>(null) }
	moving?.let { forms ->
		if (forms.isEmpty()) Ask("Move phone contacts to Baikal", "Done", { moving = null }, { moving = null }, dismiss = null) {
			Text("Nothing to move", color = Theme.colors.muted, style = Theme.text(13.5f))
		} else Ask("Move ${forms.size} phone contact${if (forms.size == 1) "" else "s"} to Baikal?", "Move", {
			moving = null
			scope.launch {
				val done = repo.moveToBaikal(forms)
				if (done > 0) repo.message.value = "$done moved to Baikal"
			}
		}, { moving = null })
		return
	}
	Ask("Calendars", "Done", onDismiss, onDismiss, dismiss = null) {
		Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
			for (calendar in calendars) {
				val main = calendar.href == dev.pshell.calendar.data.CalendarInfo.main(calendars)?.href
				Toggle(calendar.name, Look.tone(Theme.colors, if (main) dev.pshell.calendar.data.Tone.Main else dev.pshell.calendar.data.Tone.Other, calendar.color), "cal:" + calendar.href !in hidden) { repo.toggle("cal:" + calendar.href) }
			}
			Toggle("Microsoft 365", Theme.colors.blue, "src:Microsoft" !in hidden) { repo.toggle("src:Microsoft") }
			Toggle("Birthdays", Theme.colors.pink, "src:Birthday" !in hidden) { repo.toggle("src:Birthday") }
			Toggle("Parcels", Theme.colors.amber, "src:Parcel" !in hidden) { repo.toggle("src:Parcel") }
			Toggle("Reminders", Theme.colors.green, "src:Reminder" !in hidden) { repo.toggle("src:Reminder") }
			Toggle("Expenses", Theme.colors.cyan, "src:Expense" !in hidden) { repo.toggle("src:Expense") }
			Toggle("Show in phone calendar", null, phone) {
				if (phone) repo.setPhoneCalendar(false) else shell.calendarAccess { granted -> if (granted) repo.setPhoneCalendar(true) }
			}
			Toggle("Sync contacts to phone", null, phoneContacts) {
				if (phoneContacts) repo.setPhoneContacts(false) else shell.contactsAccess { granted -> if (granted) repo.setPhoneContacts(true) }
			}
			Row(
				Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
					shell.contactsAccess { granted -> if (granted) scope.launch { moving = repo.phoneOnly() } }
				}.padding(vertical = 12.dp),
			) { Text("Move phone contacts to Baikal", color = Theme.colors.fg, style = Theme.text(14.5f)) }
		}
	}
}

@Composable
private fun Toggle(text: String, color: Color?, on: Boolean, onClick: () -> Unit) {
	Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		if (color != null) Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(color))
		Text(text, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		Switch(on, { onClick() }, colors = SwitchDefaults.colors(checkedTrackColor = Theme.colors.primary, checkedThumbColor = Theme.colors.onPrimary))
	}
}
