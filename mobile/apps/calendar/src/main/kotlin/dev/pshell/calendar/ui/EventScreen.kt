package dev.pshell.calendar.ui

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.calendar.App
import dev.pshell.calendar.data.Birthdays
import dev.pshell.calendar.data.Event
import dev.pshell.calendar.data.Guest
import dev.pshell.calendar.data.Meetings
import dev.pshell.calendar.data.Source
import dev.pshell.calendar.data.Text as Say
import dev.pshell.calendar.data.Times
import dev.pshell.calendar.data.Weather
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.isNull
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Mockup screen 3: an event with its place, the way there, the weather then, notes and reminder. */
@Composable
fun EventScreen(app: App, shell: Shell, nav: Nav, event: Event) {
	val repo = app.repo
	val scope = rememberCoroutineScope()
	var menu by remember { mutableStateOf(false) }
	var deleting by remember { mutableStateOf(false) }
	var guests by remember { mutableStateOf(false) }
	val place by produceState<dev.pshell.calendar.data.Place?>(null, event.location) {
		value = if (event.location.isNotBlank() && event.join.isEmpty()) repo.geocode(event.location) else null
	}
	val drive by produceState<Int?>(null, place) { value = place?.let { repo.drive(it) } }
	val weather by produceState<Weather?>(null, place) {
		value = place?.let { repo.weatherAt(it) } ?: repo.weather.value?.takeIf { event.location.isBlank() && !event.allDay }
	}
	val editable = event.source == Source.Baikal && !event.readOnly

	Body(onRefresh = { repo.refreshAll() }) {
		BackHead({ nav.pop() }) {
			if (editable) Box {
				IconBtn("dots_vertical") { menu = true }
				DropdownMenu(menu, { menu = false }, containerColor = Theme.colors.surface2) {
					DropdownMenuItem({ Text(tr("Edit"), color = Theme.colors.fg) }, {
						menu = false
						nav.push(Page.Edit(event, event.firstDay))
					})
					DropdownMenuItem({ Text(tr("Delete"), color = Theme.colors.red) }, {
						menu = false
						deleting = true
					})
				}
			}
		}
		Hero(Look.tone(Theme.colors, event), Look.sourceName(event), event.title, Say.span(event))

		val hour = weather?.takeIf { !event.allDay }?.at(event.start)
		if (event.location.isNotBlank() || event.join.isNotEmpty() || hour != null) {
			Card {
				place?.let { MapView(it.lat, it.lon, 15, Modifier.fillMaxWidth().height(96.dp).padding(bottom = 2.dp)) }
				if (event.join.isNotEmpty()) Kv("video_outline", Meetings.kindOf(event.join), Say.time(event.start))
				if (event.location.isNotBlank() && event.join.isEmpty()) {
					val name = place?.name?.takeIf { it.isNotBlank() && !event.location.startsWith(it) }
					Kv("map_marker_outline", name ?: event.location, if (name != null) event.location else "")
				}
				drive?.let { Kv("car_outline", tr("%s by car", Say.minutes(it)), tr("Leave at %s", Say.time(event.start.minusMinutes(it.toLong())))) }
				hour?.let {
					val dry = if (it.wet) "" else weather?.dryUntil(event.start)?.let { rain -> tr("Dry until %s", Say.time(rain.at)) }.orEmpty()
					Kv(it.icon, Weather.deg(it.temp) + ", " + Weather.describe(it.code).let { text -> if (Lang.de) text else text.lowercase() }, dry)
				}
			}
		}

		val gifts = if (event.source == Source.Birthday) {
			val all = repo.watches.value.filter { it.gift }
			Birthdays.people(repo.contacts.value, all).firstOrNull { it.key == event.ref }?.let { Birthdays.giftsFor(it, all) }.orEmpty()
		} else emptyList()
		if (event.notes.isNotBlank() || event.reminder >= 0 || gifts.isNotEmpty() || event.guests.isNotEmpty()) {
			Card {
				if (event.guests.isNotEmpty()) Kv("account_multiple_outline", Say.guests(event.guests.size), onClick = { guests = true }) { Faces(event.guests) }
				if (event.notes.isNotBlank()) Kv("note_text_outline", if (event.source == Source.Birthday) event.notes else tr("Notes"), if (event.source == Source.Birthday) "" else event.notes)
				if (event.reminder >= 0) Kv("alarm", Say.reminder(event.reminder))
				for (gift in gifts) Kv("gift_outline", gift.name, gift.price?.let { Say.money(it, gift.currency) }.orEmpty(), onClick = { if (gift.url.isNotEmpty()) shell.open(gift.url) })
			}
		}

		Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			if (event.join.isNotEmpty()) Btn(tr("Join"), { shell.open(event.join) }, Modifier.weight(1f), icon = "video_outline", height = 42.dp, size = 13.5f)
			if (event.location.isNotBlank() && event.join.isEmpty()) Btn(tr("Route"), { shell.route(event.location) }, Modifier.weight(1f), primary = false, icon = "navigation_variant_outline", height = 42.dp, size = 13.5f)
			val onPc = event.join.ifEmpty { event.link }.ifEmpty { app.core.where.value.base?.let { "$it/calendar" }.orEmpty() }
			if (event.source == Source.Birthday && event.ref.startsWith("c:") && repo.contacts.value.any { it.uid == event.ref.removePrefix("c:") }) {
				Btn(tr("Contact"), { nav.push(Page.Contact(event.ref.removePrefix("c:"))) }, Modifier.weight(1f), primary = false, icon = "account_outline", height = 42.dp, size = 13.5f)
			}
			if (onPc.isNotEmpty() && event.source != Source.Birthday) {
				Btn(tr("On PC"), { scope.launch { if (repo.openOnPc(onPc)) repo.message.value = tr("Opened on the PC") } }, Modifier.weight(1f), primary = false, icon = "monitor", height = 42.dp, size = 13.5f)
			}
		}
	}
	if (guests) Ask(Say.guests(event.guests.size), tr("Done"), { guests = false }, { guests = false }, dismiss = null) {
		Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
			for ((i, guest) in event.guests.withIndex()) {
				Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
					Face(guest, i)
					Column(Modifier.weight(1f)) {
						Text(guest.label, color = Theme.colors.fg, style = Theme.text(14.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
						val sub = listOfNotNull(guest.email.takeIf { guest.name.isNotBlank() && it.isNotBlank() }, tr("Organizer").takeIf { event.organizer?.email?.equals(guest.email, true) == true && guest.email.isNotEmpty() })
						if (sub.isNotEmpty()) Text(sub.joinToString(" · "), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
					}
					Text(Say.guestStatus(guest.status), color = if (guest.status == "accepted") Theme.colors.green else if (guest.status == "declined") Theme.colors.red else Theme.colors.muted, style = Theme.text(12.5f, 600))
				}
			}
		}
	}
	if (deleting) Ask(tr("Delete event?"), tr("Delete"), {
		deleting = false
		scope.launch { if (repo.deleteEvent(event)) nav.pop() }
	}, { deleting = false }) {
		if (event.recurring) Text(tr("Every repetition"), color = Theme.colors.muted, style = Theme.text(13.5f))
	}
}

/** `.people`: the guests' initials, overlapping */
@Composable
private fun Faces(guests: List<Guest>) {
	Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
		for ((i, guest) in guests.take(6).withIndex()) Face(guest, i)
		if (guests.size > 6) Face(Guest("+" + (guests.size - 6), ""), -1)
	}
}

@Composable
private fun Face(guest: Guest, index: Int) {
	val colors = listOf(Theme.colors.blue, Theme.colors.pink, Theme.colors.green, Theme.colors.amber, Theme.colors.primary)
	val text = if (index < 0) guest.name else guest.initials
	Box(
		Modifier.size(28.dp).clip(CircleShape).background(Theme.colors.surface).padding(2.dp).clip(CircleShape)
			.background(if (index < 0) Theme.colors.surface2 else colors[index % colors.size]),
		contentAlignment = Alignment.Center,
	) {
		Text(text, color = if (index < 0) Theme.colors.fg else Theme.colors.onPrimary, style = Theme.text(11.5f, 600), maxLines = 1)
	}
}

private val repeats get() = listOf("" to tr("Once"), "daily" to tr("Daily"), "weekly" to tr("Weekly"), "monthly" to tr("Monthly"), "yearly" to tr("Yearly"))
private val alarms get() = listOf(-1 to tr("None"), 0 to tr("At start"), 10 to tr("10 min"), 30 to tr("30 min"), 60 to tr("1 h"), 1440 to tr("1 day"))

/** A new event, or one of Baikal's edited (its series, as core's editor). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditScreen(app: App, nav: Nav, event: Event?, day: LocalDate) {
	val repo = app.repo
	val scope = rememberCoroutineScope()
	val context = LocalContext.current
	val defaultStart = remember(day) {
		val now = LocalDateTime.now()
		if (day == now.toLocalDate()) now.plusHours(1).withMinute(0).withSecond(0).withNano(0) else day.atTime(9, 0)
	}
	var title by remember { mutableStateOf(event?.title.orEmpty()) }
	var calendar by remember { mutableStateOf(event?.calendar?.ifEmpty { null } ?: repo.defaultCalendar()) }
	var allDay by remember { mutableStateOf(event?.allDay ?: false) }
	var start by remember { mutableStateOf(event?.start ?: defaultStart) }
	var end by remember { mutableStateOf(event?.let { if (it.allDay) it.lastDay.atStartOfDay() else it.end } ?: defaultStart.plusHours(1)) }
	var location by remember { mutableStateOf(event?.location.orEmpty()) }
	var notes by remember { mutableStateOf(event?.notes.orEmpty()) }
	var repeat by remember { mutableStateOf("") }
	var reminder by remember { mutableStateOf<Int?>(event?.reminder ?: 10) }
	var etag by remember { mutableStateOf(event?.etag.orEmpty()) }
	var busy by remember { mutableStateOf(false) }

	// an existing one: its series from core (the first start, repeat, reminder)
	LaunchedEffect(event?.href) {
		val href = event?.href?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
		val (fields, tag) = repo.series(href) ?: return@LaunchedEffect
		if (fields.isNull) return@LaunchedEffect
		etag = tag
		title = fields["title"].str
		location = fields["location"].str
		notes = fields["notes"].str
		allDay = fields["allDay"].bool
		Times.parse(fields["start"].str)?.let { start = it }
		Times.parse(fields["end"].str)?.let { end = if (allDay) it.minusDays(1).let { e -> if (e.isBefore(start)) start else e } else it }
		repeat = fields["repeat"].str
		reminder = if (fields["reminder"].isNull) null else fields["reminder"].num?.toInt()
	}

	fun pickDate(of: LocalDateTime, set: (LocalDate) -> Unit) {
		DatePickerDialog(context, { _, y, m, d -> set(LocalDate.of(y, m + 1, d)) }, of.year, of.monthValue - 1, of.dayOfMonth).show()
	}

	fun pickTime(of: LocalDateTime, set: (LocalTime) -> Unit) {
		TimePickerDialog(context, { _, h, m -> set(LocalTime.of(h, m)) }, of.hour, of.minute, true).show()
	}

	val save = save@{
		if (title.isBlank() || busy) return@save
		busy = true
		val endSent = if (allDay) end.toLocalDate().plusDays(1).atStartOfDay() else end
		val fields = buildMap<String, JsonElement> {
			if (event != null) {
				put("href", JsonPrimitive(event.href))
				put("etag", JsonPrimitive(etag))
			} else put("calendar", JsonPrimitive(calendar))
			put("title", JsonPrimitive(title.trim()))
			put("allDay", JsonPrimitive(allDay))
			put("start", JsonPrimitive(Times.wall(start, allDay)))
			put("end", JsonPrimitive(Times.wall(endSent, allDay)))
			put("location", JsonPrimitive(location.trim()))
			put("notes", JsonPrimitive(notes))
			put("repeat", JsonPrimitive(repeat))
			put("reminder", reminder?.let { JsonPrimitive(it) } ?: JsonNull)
		}
		scope.launch {
			if (repo.saveEvent(fields, start.toLocalDate())) {
				nav.day = start.toLocalDate()
				nav.pop()
				if (event != null) nav.pop()
			}
			busy = false
		}
	}

	Column(Modifier.fillMaxSize()) {
		Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp)) {
			BackHead({ nav.pop() }) {
				Btn(tr("Save"), { save() }, height = 38.dp, size = 14f, padding = 18.dp, enabled = title.isNotBlank() && !busy)
			}
		}
		Box(Modifier.weight(1f)) {
			Body(onRefresh = {}) {
				Field(title, { title = it }, tr("Title"), Modifier.padding(bottom = 12.dp))
		
				val writable = repo.calendars.value.filter { !it.readOnly }
				if (event == null && writable.size > 1) {
					FlowRow(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
						for (c in writable) ToggleChip(c.name, c.href == calendar) { calendar = c.href }
					}
				}
		
				Card {
					Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
						Text(tr("All day"), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f))
						Switch(allDay, { allDay = it }, colors = SwitchDefaults.colors(checkedTrackColor = Theme.colors.primary, checkedThumbColor = Theme.colors.onPrimary))
					}
					WhenRow(tr("Starts"), start, allDay, { pickDate(start) { d ->
						val length = java.time.Duration.between(start, end)
						start = d.atTime(start.toLocalTime())
						end = start.plus(length)
					} }) { pickTime(start) { t ->
						val length = java.time.Duration.between(start, end)
						start = start.toLocalDate().atTime(t)
						end = start.plus(length)
					} }
					WhenRow(tr("Ends"), end, allDay, { pickDate(end) { d -> end = d.atTime(end.toLocalTime()).let { if (it.isBefore(start)) start else it } } }) {
						pickTime(end) { t -> end = end.toLocalDate().atTime(t).let { if (it.isBefore(start)) start else it } }
					}
				}
				Field(location, { location = it }, tr("Place"), Modifier.padding(bottom = 12.dp), icon = "map_marker_outline")
				Box(Modifier.fillMaxWidth().heightIn(min = 96.dp).padding(bottom = 12.dp).clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface2).padding(16.dp)) {
					if (notes.isEmpty()) Text(tr("Notes"), color = Theme.colors.muted, style = Theme.text(15f))
					BasicTextField(notes, { notes = it }, Modifier.fillMaxWidth(), textStyle = Theme.text(15f).copy(color = Theme.colors.fg), cursorBrush = SolidColor(Theme.colors.primary))
				}
				Label(tr("Repeat"))
				FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
					for ((value, label) in repeats) ToggleChip(label, repeat == value) { repeat = value }
					if (repeat == "custom") ToggleChip(tr("Custom"), true) {}
				}
				Label(tr("Reminder"))
				FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
					for ((value, label) in alarms) ToggleChip(label, reminder == value) { reminder = value }
					if (reminder == null) ToggleChip(tr("Several"), true) {}
				}
			}
		}
	}
}

@Composable
private fun WhenRow(label: String, at: LocalDateTime, allDay: Boolean, onDate: () -> Unit, onTime: () -> Unit) {
	Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Text(label, Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(14f))
		Pill(Say.day(at.toLocalDate()), onDate)
		if (!allDay) Pill(Say.time(at), onTime)
	}
}

@Composable
private fun Pill(text: String, onClick: () -> Unit) {
	Box(Modifier.clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface2).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp)) {
		Text(text, color = Theme.colors.fg, style = Theme.text(14f, 600))
	}
}
