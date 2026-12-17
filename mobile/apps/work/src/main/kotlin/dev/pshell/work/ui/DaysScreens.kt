package dev.pshell.work.ui

import dev.pshell.lib.ui.BackHeader
import dev.pshell.lib.ui.DockSpace
import dev.pshell.lib.ui.EmptyState
import dev.pshell.lib.ui.PageHeader

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Bar
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.work.App
import dev.pshell.work.data.Day
import dev.pshell.work.data.Entry
import dev.pshell.work.data.Op
import dev.pshell.work.data.Ticket
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

// ── 3. Days ───────────────────────────────────────────────────────────────
@Composable
fun DaysScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val work by repo.work.collectAsState()
	LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(top = 6.dp, bottom = DockSpace)) {
		item { PageHeader(tr("Days"), Modifier.padding(bottom = 8.dp)) }
		item { WeekHero(work.trackedWeek, work.days.take(7).reversed().map { LocalDate.parse(it.day) to it.trackingMinutes }) }
		item {
			Card(tight = true) {
				if (work.days.isEmpty()) Text(tr("Nothing tracked"), Modifier.padding(10.dp), color = Theme.colors.muted, style = Theme.text(13f))
				for (day in work.days.take(21)) DayLine(day) { nav.push(Page.Day(day.day)) }
			}
		}
		item { Label(tr("This week")) }
		item {
			Mini {
				MiniRow("clock_outline", tr("Tracked"), first = true) { MiniValue(Say.hours(work.trackedWeek), strong = true) }
				MiniRow("monitor_screenshot", tr("Screen time · all devices"), onClick = if (repo.usageAllowed()) null else shell::askUsage) {
					MiniValue(Say.hours((work.screenWeek / 60).toInt()))
				}
				MiniRow("target", tr("Focus sessions")) { MiniValue("${work.focusWeek}") }
			}
		}
	}
}

@Composable
private fun DayLine(day: Day, onClick: () -> Unit) {
	val date = LocalDate.parse(day.day)
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Column(Modifier.width(44.dp), horizontalAlignment = Alignment.CenterHorizontally) {
			Text(date.dayOfWeek.getDisplayName(TextStyle.SHORT, Lang.locale), color = Theme.colors.muted, style = Theme.text(11f))
			Text("${date.dayOfMonth}", color = Theme.colors.fg, style = Theme.text(19f, 600))
		}
		Column(Modifier.weight(1f)) {
			Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
				Text(Say.hours(day.trackingMinutes), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(15f, 700))
				val open = day.entries.count { !it.checked }
				when {
					day.queued > 0 -> Tag(tr("%d to send", day.queued))
					open > 0 -> Tag(tr("%d open", open), "warn")
					day.entries.isNotEmpty() && day.sent == day.entries.size -> Tag(tr("sent"), "ok")
				}
			}
			Bar(day.trackingMinutes / 480f, Modifier.fillMaxWidth().padding(top = 6.dp))
		}
	}
}

// ── 4. Day ────────────────────────────────────────────────────────────────
@Composable
fun DayScreen(app: App, nav: Nav, dayKey: String) {
	val repo = app.repo
	val work by repo.work.collectAsState()
	val sending by repo.sending.collectAsState()
	val day = work.days.firstOrNull { it.day == dayKey }
	var selected by remember { mutableStateOf<Pair<String, String>?>(null) }
	var dialog by remember { mutableStateOf("") }
	var deleting by remember { mutableStateOf<Entry?>(null) }
	val entry = day?.entries?.firstOrNull { it.key == selected }
	val colors = listOf(Theme.colors.blue, Theme.colors.pink, Theme.colors.amber, Theme.colors.primary, Theme.colors.green, Theme.colors.cyan)
	LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp)) {
		item {
			val date = LocalDate.parse(dayKey)
			BackHeader(
				"${date.dayOfWeek.getDisplayName(TextStyle.FULL, Lang.locale)}, ${if (Lang.de) "${date.dayOfMonth}. ${date.month.getDisplayName(TextStyle.SHORT, Lang.locale)}" else "${date.month.getDisplayName(TextStyle.SHORT, Lang.locale)} ${date.dayOfMonth}"}",
				nav::pop,
			)
		}
		if (day == null || day.entries.isEmpty()) {
			item { EmptyState("calendar_week", tr("Nothing tracked")) }
			return@LazyColumn
		}
		item { Timeline(app, day, colors) }
		item {
			Card(tight = true) {
				for (item in day.entries) {
					val ranges = item.ranges.filter { it.end > it.start }
					EntryLine(
						item.description, selected = item.key == selected,
						lead = {
							Box(Modifier.clip(RoundedCornerShape(50)).clickable { repo.launch { repo.check(dayKey, item) } }) {
								Glyph(if (item.checked) "check_circle" else "circle_outline", 22f, if (item.checked) Theme.colors.primary else Theme.colors.faint)
							}
						},
						onClick = { selected = if (selected == item.key) null else item.key },
						onLongClick = { deleting = item },
						sub = {
							if (ranges.isNotEmpty()) Muted(ranges.joinToString(", ") { "${repo.tracker.clock(it.start)}–${repo.tracker.clock(it.end)}" })
							if (item.taskId == null) Tag(tr("pick a ticket"), "warn")
							else Muted("#${item.taskId}")
							if (item.billable) Glyph("currency_eur", 12f, Theme.colors.muted)
							if (item.running) Muted(tr("running"))
							else if (item.synced && item.trackingMinutes > 0) Tag(tr("sent"), "ok")
						},
						end = { Duration(Say.hm(item.trackingMinutes)) },
					)
				}
			}
		}
		item {
			Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				val on = entry != null
				ActionChip(tr("Description"), "pencil_outline", enabled = on) { dialog = "description" }
				ActionChip(tr("Ticket"), "tag_outline", enabled = on) { dialog = "ticket" }
				ActionChip(tr("Shift time"), "swap_horizontal", enabled = on) { dialog = "shift" }
				ActionChip(tr("Billable"), "currency_eur", on = entry?.billable == true, enabled = on) {
					entry?.let { e -> repo.launch { repo.billable(dayKey, e, !e.billable) } }
				}
			}
		}
		item {
			val summary = remember(day) {
				val now = System.currentTimeMillis() / 1000
				val book = repo.book(dayKey)
				val plan = repo.tracker.plan(repo.tracker.ready(day, book, now), book)
				val sends = plan.sends
				Triple(sends.map { it.entry.key }.distinct().size, sends.sumOf { it.minutes }, plan.errors.size)
			}
			val (count, minutes, _) = summary
			Btn(
				if (sending) tr("Sending…") else if (count == 0) tr("Nothing to send") else tr("Send %d to Teamwork · %s", count, Say.hours(minutes)),
				{ repo.launch { repo.send(dayKey) } }, Modifier.fillMaxWidth(), icon = "cloud_upload_outline", height = 50.dp,
				enabled = count > 0 && !sending,
			)
		}
	}
	val target = entry
	when (dialog) {
		"description" -> if (target != null) {
			var text by remember { mutableStateOf(target.description) }
			val done = { repo.launch { repo.describe(dayKey, target, text) }; dialog = "" }
			Ask(tr("Description"), tr("Save"), { done() }, { dialog = "" }) { Field(text, { text = it }, tr("Description"), onDone = { done() }) }
		}
		"ticket" -> if (target != null) TicketPicker(app, { dialog = "" }) { ticket ->
			dialog = ""
			repo.launch { repo.assign(dayKey, target, ticket) }
		}
		"shift" -> if (target != null) Ask(tr("Shift time"), tr("Done"), { dialog = "" }, { dialog = "" }, dismiss = null) {
			for ((edge, label) in listOf("start" to tr("Start"), "end" to tr("End"), "both" to tr("Both"))) {
				Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					Text(label, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14f))
					ActionChip("−15") { repo.launch { repo.shift(dayKey, target, -15, edge) } }
					ActionChip("+15") { repo.launch { repo.shift(dayKey, target, 15, edge) } }
				}
			}
		}
	}
	deleting?.let { gone ->
		Ask(tr("Delete “%s”?", gone.description), tr("Delete"), {
			deleting = null
			repo.launch { repo.delete(dayKey, gone) }
		}, { deleting = null })
	}
}

/** `.tl`: the day's rounded ranges on a bar, with its hours below */
@Composable
private fun Timeline(app: App, day: Day, colors: List<Color>) {
	val ranges = day.entries.mapIndexed { index, entry -> entry.ranges.filter { it.end > it.start }.map { it to colors[index % colors.size] } }.flatten()
	if (ranges.isEmpty()) return
	val tracker = app.repo.tracker
	val startHour = tracker.clock(ranges.minOf { it.first.start }).substring(0, 2).toInt()
	val endHour = (tracker.clock(ranges.maxOf { it.first.end } - 1).substring(0, 2).toInt() + 1).coerceAtMost(24)
	val dayStart = tracker.bounds(day.day).first
	val from = dayStart + startHour * 3600L
	val span = ((endHour - startHour).coerceAtLeast(1)) * 3600f
	BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp).height(34.dp).clip(RoundedCornerShape(10.dp)).background(Theme.colors.surface2)) {
		for ((range, color) in ranges) {
			val left = ((range.start - from) / span).coerceIn(0f, 1f)
			val width = ((range.end - range.start) / span).coerceIn(0.005f, 1f - left)
			Box(Modifier.offset(x = maxWidth * left).padding(vertical = 5.dp).width(maxWidth * width).fillMaxHeight().clip(RoundedCornerShape(6.dp)).background(color))
		}
	}
	Row(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
		val mid = (startHour + endHour) / 2
		for ((index, hour) in listOf(startHour, mid, endHour).withIndex()) {
			Text("%02d:00".format(hour % 24), Modifier.weight(1f), color = Theme.colors.faint, style = Theme.text(10f),
				textAlign = when (index) { 0 -> TextAlign.Start; 1 -> TextAlign.Center; else -> TextAlign.End })
		}
	}
}

@Composable
fun TicketPicker(app: App, onDismiss: () -> Unit, onPick: (Ticket) -> Unit) {
	var query by remember { mutableStateOf("") }
	var tickets by remember { mutableStateOf<List<Ticket>>(emptyList()) }
	var problem by remember { mutableStateOf("") }
	LaunchedEffect(query) {
		delay(if (query.isEmpty()) 0 else 350)
		try {
			tickets = app.repo.tickets(query)
			problem = ""
		} catch (error: Exception) {
			problem = error.message.orEmpty()
		}
	}
	Ask(tr("Ticket"), tr("Close"), onDismiss, onDismiss, dismiss = null) {
		Field(query, { query = it }, tr("Search tickets"), icon = "magnify")
		Column(Modifier.height(320.dp)) {
			LazyColumn {
				if (tickets.isEmpty()) item { Text(problem.ifEmpty { tr("No tickets") }, color = Theme.colors.muted, style = Theme.text(13f)) }
				for (ticket in tickets.filter { it.projectId != null }.take(40)) item {
					EntryLine(ticket.taskName, onClick = { onPick(ticket) }, sub = { Muted("${ticket.projectName} · #${ticket.taskId}") })
				}
			}
		}
	}
}

/** the week's hours as the hero number, a bar per day under it */
@Composable
private fun WeekHero(minutes: Int, days: List<Pair<LocalDate, Int>>) {
	dev.pshell.lib.ui.Hero(Modifier.padding(bottom = 12.dp)) {
		dev.pshell.lib.ui.Label(tr("Tracked"), icon = "clock_outline")
		dev.pshell.lib.ui.BigNumber("${minutes / 60}", Modifier.padding(top = 6.dp), unit = "h %02d".format(minutes % 60), size = 44f)
		if (days.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 16.dp).height(64.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
			val top = days.maxOf { it.second }.coerceAtLeast(60)
			val today = LocalDate.now()
			for ((date, value) in days) Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
				Box(
					Modifier.fillMaxWidth().height((44 * value / top.toFloat()).coerceAtLeast(4f).dp).clip(RoundedCornerShape(6.dp))
						.background(if (date == today) Theme.colors.primary else Theme.colors.primary.copy(alpha = 0.45f)),
				)
				Text(date.dayOfWeek.getDisplayName(TextStyle.NARROW, Lang.locale), Modifier.padding(top = 4.dp), color = Theme.colors.muted, style = Theme.text(11f))
			}
		}
	}
}
