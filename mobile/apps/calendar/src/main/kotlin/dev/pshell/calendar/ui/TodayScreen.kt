package dev.pshell.calendar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.calendar.App
import dev.pshell.calendar.data.Birthdays
import dev.pshell.calendar.data.Event
import dev.pshell.calendar.data.Meetings
import dev.pshell.calendar.data.MonthGrid
import dev.pshell.calendar.data.Parcels
import dev.pshell.calendar.data.Levels
import dev.pshell.calendar.data.Parsed
import dev.pshell.calendar.data.Reminder
import dev.pshell.calendar.data.Repo
import dev.pshell.calendar.data.Source
import dev.pshell.calendar.data.Text as Say
import dev.pshell.calendar.data.Watch
import dev.pshell.calendar.data.Weather
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Sub
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime

/** Mockup screen 1: the day's weather, events, parcels and reminders, and a line that becomes an event. */
@Composable
fun TodayScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val changes by repo.changes.collectAsState()
	val weather by repo.weather.collectAsState()
	val needPassword by repo.needPassword.collectAsState()
	val minute = rememberMinute()
	val today = remember(minute) { LocalDate.now() }
	val now = remember(minute) { LocalDateTime.now() }
	// today's payments are in "Debited this week" below
	val events = remember(changes, today) { MonthGrid.dayList(today, repo.eventsIn(today, today).filter { !it.id.startsWith("expense:due:") }) }
	val watches by repo.watches.collectAsState()
	val contacts by repo.contacts.collectAsState()
	val reminders by repo.reminders.collectAsState()
	val active by repo.active.collectAsState()
	val expenses by repo.expenses.collectAsState()
	val hidden by repo.hidden.collectAsState()
	var picked by remember { mutableStateOf<Reminder?>(null) }

	Body(onRefresh = { repo.refreshAll() }) {
		Title("Today", todayKicker()) {
			IconBtn("magnify") {
				nav.go(Tab.Calendar)
				nav.view = View.Agenda
				nav.searching = true
			}
		}
		QuickAdd(repo)
		if (needPassword) PasswordCard(repo)

		val next = events.firstOrNull { !it.allDay && it.end.isAfter(now) && it.source != Source.Reminder }
		if (next != null) UpNext(next, now, shell) { nav.push(Page.Details(next)) }

		weather?.let { WeatherCard(it, now) }

		if (events.isNotEmpty()) {
			dev.pshell.lib.ui.Section("Timeline")
			Card(tight = true) {
				val gifts = watches.filter { it.gift }
				var lined = false
				for (event in events) {
					// the now line sits before the first entry that has not begun yet
					if (!lined && !event.allDay && event.start.isAfter(now)) {
						NowLine(now)
						lined = true
					}
					TodayEvent(app, shell, nav, event, now, gifts, contacts)
				}
				if (!lined && events.any { !it.allDay }) NowLine(now)
			}
		}

		val arriving = watches.filter { it.parcel && !it.done && (it.state == "out" || it.state == "pickup" || it.expectedDay?.let { day -> !day.isAfter(today.plusDays(1)) } == true) }
		if (arriving.isNotEmpty()) {
			Label("Arriving")
			Card(tight = true) {
				for (parcel in arriving) ParcelRow(parcel, today, short = true) { nav.push(Page.Parcel(parcel.id)) }
			}
		}

		val debited = remember(expenses, hidden, today) { if ("src:Expense" in hidden) emptyList() else dev.pshell.calendar.data.Expenses.thisWeek(expenses, today) }
		if (debited.isNotEmpty()) {
			Label("Debited this week")
			Card(tight = true) {
				for (day in debited) {
					ListRow(
						day.icon.ifEmpty { "currency_eur" }, day.name, iconColor = Theme.colors.cyan,
						subtitle = { Sub(Say.relative(day.date, today).replaceFirstChar { it.uppercase() } + " · " + day.groupName) },
						onClick = { nav.openExpense("${day.group}/${day.item}") },
					) {
						Text(dev.pshell.calendar.data.Expenses.euro(day.part), color = Theme.colors.fg, style = Theme.text(15f, 700))
					}
				}
			}
		}

		val due = reminders.filter { r ->
			r.open && (r.id in active || r.trigger != "time" || r.next?.let { dev.pshell.calendar.data.Times.ofEpoch(it).toLocalDate() <= today } == true)
		}.sortedWith(compareByDescending<Reminder> { it.id in active }.thenBy { it.next ?: Double.MAX_VALUE })
		if (due.isNotEmpty()) {
			Label("Reminders")
			Card(tight = true) {
				for (reminder in due) {
					ListRow(
						if (reminder.trigger == "arrive_home" || reminder.trigger == "leave_home") "home_outline" else "bell_ring_outline", reminder.title,
						iconColor = if (reminder.id in active) Theme.colors.amber else Theme.colors.green,
						subtitle = {
							Sub(listOf(Look.reminderWhen(reminder, today), if (reminder.level.isEmpty() || reminder.level == "normal") "" else Levels.name(reminder.level))
								.filter { it.isNotEmpty() }.joinToString(" · "))
						}, onClick = { picked = reminder },
					)
				}
			}
		}
	}
	picked?.let { reminder -> ReminderActions(repo, reminder) { picked = null } }
}

/** `.quickadd`: a sentence → an event, or a reminder (a trigger, "remind me …") with its level */
@Composable
private fun QuickAdd(repo: Repo) {
	var text by rememberSaveable { mutableStateOf("") }
	var busy by remember { mutableStateOf(false) }
	var picked by rememberSaveable { mutableStateOf<String?>(null) }
	val scope = rememberCoroutineScope()
	val parsed by produceState<Parsed?>(null, text) {
		if (text.isBlank()) {
			value = null
			return@produceState
		}
		delay(350)
		value = repo.parse(text.trim())
	}
	val reminder = parsed?.takeIf { it.reminder && text.isNotBlank() }
	val level = picked ?: reminder?.level?.ifEmpty { null } ?: "normal"
	val send = {
		if (text.isNotBlank() && !busy) {
			busy = true
			scope.launch {
				val added = repo.quickAdd(text.trim(), picked)
				if (added != null) {
					text = ""
					picked = null
					repo.message.value = added
				}
				busy = false
			}
		}
	}
	Row(
		Modifier.padding(bottom = if (reminder != null) 8.dp else 14.dp).fillMaxWidth().height(48.dp).clip(CircleShape).background(Theme.colors.surface2).padding(start = 16.dp, end = 8.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Glyph("plus", 20f, Theme.colors.muted)
		Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
			val style = Theme.text(14.5f)
			if (text.isEmpty()) Text("Dentist Friday 3 pm", color = Theme.colors.muted, style = style)
			BasicTextField(
				text, { text = it }, Modifier.fillMaxWidth(), singleLine = true, textStyle = style.copy(color = Theme.colors.fg),
				cursorBrush = SolidColor(Theme.colors.primary),
				keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { send() }),
			)
		}
		Box(
			Modifier.size(34.dp).clip(CircleShape).background(Theme.colors.primary).clickable { send() },
			contentAlignment = Alignment.Center,
		) { Glyph("check", 19f, Theme.colors.onPrimary) }
	}
	if (reminder != null) {
		val shown = if (reminder.trigger.isNotEmpty() && reminder.trigger != "time") Reminder.triggerText(reminder.trigger)
			else reminder.at?.let { Say.dayTime(dev.pshell.calendar.data.Times.ofEpoch(it), reminder.allDay) }.orEmpty()
		Row(Modifier.padding(start = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			Glyph("bell_outline", 15f, Theme.colors.primary)
			Text(listOf("Reminder", reminder.title, shown).filter { it.isNotEmpty() }.joinToString(" · "), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1,
				overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
		}
		LevelRow(level, Modifier.padding(bottom = 14.dp)) { picked = it }
	}
}

/** `.lv`: quiet, normal, important, fullscreen */
@Composable
fun LevelRow(level: String, modifier: Modifier = Modifier, onPick: (String) -> Unit) {
	Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		for (each in Levels.all) {
			val on = each == level
			val hot = on && (each == "important" || each == "fullscreen")
			val color = when {
				hot -> Theme.colors.amber
				on -> Theme.colors.primary
				else -> Theme.colors.muted
			}
			Row(
				Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(14.dp))
					.background(if (hot) Theme.colors.amber.copy(alpha = 0.16f) else if (on) Theme.colors.primarySoft else Theme.colors.surface2)
					.clickable { onPick(each) },
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
			) {
				Glyph(Levels.glyph(each), 16f, color)
				Text(Levels.name(each), Modifier.padding(start = 4.dp), color = color, style = Theme.text(11.5f, if (on) 600 else 400), maxLines = 1, softWrap = false)
			}
		}
	}
}

/** core asks once for the Baikal password it keeps for the member's devices */
@Composable
private fun PasswordCard(repo: Repo) {
	var password by remember { mutableStateOf("") }
	val scope = rememberCoroutineScope()
	Card {
		Text("Baikal password", Modifier.padding(start = 4.dp, bottom = 10.dp), color = Theme.colors.fg, style = Theme.text(15f, 600))
		Field(password, { password = it }, "Password", password = true, keyboard = KeyboardType.Password, onDone = { scope.launch { repo.givePassword(password) } })
		Btn("Save", { scope.launch { repo.givePassword(password) } }, Modifier.padding(top = 10.dp), enabled = password.isNotEmpty())
	}
}

/** `.wx` and `.hours`: now, the day's high and low, when the rain comes, every second hour */
@Composable
fun WeatherCard(weather: Weather, now: LocalDateTime) {
	Card {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
			Glyph(weather.icon, 46f, Theme.colors.amber)
			Text(Weather.deg(weather.temp), color = Theme.colors.fg, style = Theme.text(44f, 750, (-1.6).sp))
			Column(Modifier.weight(1f)) {
				Text(weather.text, color = Theme.colors.fg, style = Theme.text(14f, 600))
				val today = weather.today
				val rain = weather.rainFrom(now, 18)
				val parts = listOfNotNull(
					today?.let { "${Weather.deg(it.max)} / ${Weather.deg(it.min)}" },
					rain?.let { if (!it.at.isAfter(now)) "rain now" else "rain from ${Say.time(it.at)}" },
				)
				Text(parts.joinToString(" · "), color = Theme.colors.muted, style = Theme.text(12.5f))
			}
		}
		val start = now.plusHours(1).withMinute(0).let { if (it.hour % 2 == 1) it.plusHours(1) else it }
		val hours = weather.hours.filter { !it.at.isBefore(start) && (it.at.hour % 2 == 0) }.take(6)
		Hours(hours.map { Triple(it.at.hour.toString(), it.icon, Weather.deg(it.temp)) }, Modifier.padding(top = 14.dp))
	}
}

/** One entry of the day with what belongs to it: the meeting, the way there, the weather, the gifts. */
@Composable
private fun TodayEvent(app: App, shell: Shell, nav: Nav, event: Event, now: LocalDateTime, gifts: List<Watch>, contacts: List<dev.pshell.calendar.data.Contact>) {
	val repo = app.repo
	val running = !event.allDay && !event.start.isAfter(now) && event.end.isAfter(now)
	val place by produceState<dev.pshell.calendar.data.Place?>(null, event.location) {
		value = if (event.location.isNotBlank() && event.join.isEmpty()) repo.geocode(event.location) else null
	}
	val drive by produceState<Int?>(null, place) { value = place?.let { repo.drive(it) } }
	val there by produceState<dev.pshell.calendar.data.Hour?>(null, place) { value = place?.let { repo.weatherAt(it)?.at(event.start) } }
	val giftCount = remember(event, gifts, contacts) {
		if (event.source != Source.Birthday) 0
		else Birthdays.people(contacts, gifts).firstOrNull { it.key == event.ref }?.let { Birthdays.giftsFor(it, gifts).size } ?: 0
	}
	EventRow(
		time = if (event.allDay) "" else Say.time(event.start),
		until = if (event.allDay) "all day" else if (event.end != event.start && event.end.toLocalDate() == event.start.toLocalDate()) Say.time(event.end) else "",
		color = Look.tone(Theme.colors, event), title = event.title, now = running,
		onClick = {
			when (event.source) {
				Source.Parcel -> nav.push(Page.Parcel(event.ref))
				Source.Reminder -> Unit
				Source.Expense -> nav.openExpense(event.ref)
				else -> nav.push(Page.Details(event))
			}
		},
		details = {
			if (event.join.isNotEmpty()) Detail("video_outline", Meetings.kindOf(event.join))
			if (event.location.isNotBlank() && event.join.isEmpty()) Detail("map_marker_outline", event.location.substringBefore(',').take(28))
			drive?.let { Detail("car_outline", "leave " + Say.time(event.start.minusMinutes(it.toLong()))) }
			there?.let { Detail(it.icon, Weather.deg(it.temp)) }
			if (giftCount > 0) Detail("gift_outline", "$giftCount gift idea${if (giftCount == 1) "" else "s"}")
		},
	) {
		if (event.join.isNotEmpty() && event.end.isAfter(now)) {
			Btn("Join", { shell.open(event.join) }, height = 32.dp, size = 12.5f, padding = 12.dp)
		}
	}
}

/** `.li.pk`: a parcel with its state and the four parts */
@Composable
fun ParcelRow(parcel: Watch, today: LocalDate, short: Boolean = false, onClick: () -> Unit) {
	val color = when {
		parcel.done -> Theme.colors.green
		parcel.state == "out" || parcel.state == "pickup" -> Theme.colors.amber
		parcel.state == "problem" -> Theme.colors.red
		else -> Theme.colors.fg
	}
	ListRow(
		Parcels.icon(parcel.state, parcel.done), parcel.name, iconColor = color, onClick = onClick,
		subtitle = {
			Column {
				val line = buildString {
					append(parcel.carrierName)
					if (parcel.done) {
						parcel.delivered?.let { append(" · " + Say.short(dev.pshell.calendar.data.Times.ofEpoch(it).toLocalDate())) }
					} else {
						append(" · ")
						append(Parcels.stateText(parcel.state, parcel.stage))
						if (!short) parcel.expectedDay?.let { append(" · " + Say.relative(it, today)) }
						else if (parcel.state == "out") Unit
					}
				}
				Text(line, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
				if (!parcel.done) Stage(parcel)
			}
		},
	)
}

/** A reminder's actions: done, later, at the PC */
@Composable
fun ReminderActions(repo: Repo, reminder: Reminder, onDismiss: () -> Unit) {
	val scope = rememberCoroutineScope()
	Ask(reminder.title, "Done", {
		scope.launch { repo.ackReminder(reminder.id) }
		onDismiss()
	}, onDismiss, dismiss = null) {
		var level by remember(reminder.id) { mutableStateOf(reminder.level.ifEmpty { "normal" }) }
		LevelRow(level, Modifier.padding(bottom = 14.dp)) { chosen ->
			level = chosen
			scope.launch { repo.setReminderLevel(reminder.id, chosen) }
		}
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Btn("1 h", {
				scope.launch { repo.snoozeReminder(reminder.id, 60) }
				onDismiss()
			}, primary = false, height = 40.dp, size = 14f, padding = 16.dp)
			Btn("Tomorrow", {
				scope.launch { repo.snoozeReminder(reminder.id, minutesToTomorrow()) }
				onDismiss()
			}, primary = false, height = 40.dp, size = 14f, padding = 16.dp)
			Btn("At PC", {
				scope.launch { repo.reminderToPc(reminder.id) }
				onDismiss()
			}, primary = false, height = 40.dp, size = 14f, padding = 16.dp, icon = "monitor")
		}
	}
}

/** minutes until tomorrow 9:00 */
private fun minutesToTomorrow(): Int {
	val now = LocalDateTime.now()
	return java.time.Duration.between(now, now.toLocalDate().plusDays(1).atTime(9, 0)).toMinutes().toInt()
}

/** the redesign's "Up next" hero: the next entry, how long until it, its place and Join */
@Composable
private fun UpNext(event: Event, now: LocalDateTime, shell: Shell, onClick: () -> Unit) {
	val minutes = java.time.Duration.between(now, event.start).toMinutes()
	val running = !event.start.isAfter(now)
	dev.pshell.lib.ui.Hero(Modifier.padding(bottom = 12.dp), onClick = onClick) {
		dev.pshell.lib.ui.Label(if (running) "Now" else "Up next", icon = if (event.join.isNotEmpty()) "video_outline" else "clock_outline", color = Theme.colors.primary)
		Text(event.title, Modifier.padding(top = 8.dp), color = Theme.colors.fg, style = Theme.text(20f, 750, (-0.5).sp), maxLines = 2)
		Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.Bottom) {
			if (running) dev.pshell.lib.ui.BigNumber(Say.time(event.end), Modifier.weight(1f), unit = "until", size = 34f)
			else if (minutes < 120) dev.pshell.lib.ui.BigNumber("$minutes", Modifier.weight(1f), unit = "min", size = 40f)
			else dev.pshell.lib.ui.BigNumber(Say.time(event.start), Modifier.weight(1f), size = 34f)
			if (event.join.isNotEmpty()) Btn("Join", { shell.open(event.join) }, icon = "video_outline", height = 42.dp)
		}
		val place = event.location.substringBefore(',').take(40)
		if (place.isNotBlank() && event.join.isEmpty()) Text(place, Modifier.padding(top = 6.dp), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
	}
}

/** the now line of the timeline */
@Composable
private fun NowLine(now: LocalDateTime) {
	Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Text(Say.time(now), Modifier.width(44.dp), color = Theme.colors.red, style = Theme.text(11.5f, 700), maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.End)
		Box(Modifier.size(8.dp).clip(CircleShape).background(Theme.colors.red))
		Box(Modifier.weight(1f).height(2.dp).background(Theme.colors.red))
	}
}
