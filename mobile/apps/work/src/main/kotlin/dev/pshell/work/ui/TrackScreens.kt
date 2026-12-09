package dev.pshell.work.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.work.App
import dev.pshell.work.data.Guess
import dev.pshell.work.data.Session
import dev.pshell.work.data.Ticket
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** ticks once a second while [running] */
@Composable
fun nowSeconds(running: Boolean): Long {
	var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
	LaunchedEffect(running) {
		while (true) {
			now = System.currentTimeMillis() / 1000
			if (!running) break
			delay(1000)
		}
	}
	return now
}

// ── 1. Track ──────────────────────────────────────────────────────────────
@Composable
fun TrackScreen(app: App, nav: Nav) {
	val repo = app.repo
	val work by repo.work.collectAsState()
	val breaks by repo.breaks.collectAsState()
	val current = work.current
	val now = nowSeconds(current?.state == "active")
	Box(Modifier.fillMaxSize()) {
		LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(top = 6.dp, bottom = 96.dp)) {
			item {
				Head("Work") {
					IconBtn("target") {
						if (work.focus == null) repo.launch { repo.startFocus() }
						nav.push(Page.Focus)
					}
				}
			}
			if (current != null) item { TimerCard(app, current, now) }
			item {
				Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					Quick(Modifier.weight(1f), "clock_outline", Say.hours(work.today?.trackingMinutes ?: 0), "today")
					Quick(Modifier.weight(1f), "cup_water", if (breaks.known) Say.litres(breaks.waterMl) else "–", "water") { repo.launch { repo.drink() } }
					Quick(Modifier.weight(1f), "eye_outline", if (breaks.eyesLeft >= 0) "${breaks.eyesLeft} min" else "–", "to eye break")
				}
			}
			val entries = work.today?.entries.orEmpty()
			if (entries.isNotEmpty()) {
				item { Label("Today") }
				item {
					Card(tight = true) {
						for (entry in entries) {
							val running = current != null && current.project == entry.key.first && current.description == entry.key.second
							EntryLine(entry.description, sub = { TicketLine(entry) }, end = {
								Duration(Say.hm(entry.trackingMinutes))
								if (!(running && current.state == "active")) PlayButton { repo.launch { repo.switchTo(entry) } }
								else PlayButton(icon = "pause") { repo.launch { repo.pause() } }
							})
						}
					}
				}
			}
		}
		Row(
			Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 16.dp).height(56.dp).shadow(8.dp, RoundedCornerShape(20.dp))
				.clip(RoundedCornerShape(20.dp)).background(Theme.colors.primary).clickable { nav.push(Page.Start) }.padding(horizontal = 20.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			Glyph("timer_play_outline", 22f, Theme.colors.onPrimary)
			Text("Start", color = Theme.colors.onPrimary, style = Theme.text(14.5f, 600))
		}
	}
}

@Composable
private fun TimerCard(app: App, session: Session, now: Long) {
	val repo = app.repo
	Column(Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Theme.colors.primarySoft).padding(16.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			Glyph("briefcase_outline", 14f, Theme.colors.primary)
			val head = if (session.task != null) listOf(session.projectName.ifEmpty { session.project.substringBefore(" / ") }, "#${session.task}").joinToString(" · ") else session.project
			Text(head, color = Theme.colors.primary, style = Theme.text(12f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		Text(if (session.task != null) session.taskName.ifEmpty { session.project } else session.description, Modifier.padding(top = 4.dp, bottom = 2.dp),
			color = Theme.colors.fg, style = Theme.text(17f, 700), maxLines = 2, overflow = TextOverflow.Ellipsis)
		if (session.task != null) Muted(session.description, 12.5f)
		Text(Say.clock(Say.elapsed(session, now)), Modifier.padding(top = 8.dp, bottom = 10.dp), color = Theme.colors.fg, style = Theme.text(46f, 700, (-1.5).sp))
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			if (session.state == "active") Btn("Pause", { repo.launch { repo.pause() } }, Modifier.weight(1f), primary = false, icon = "pause", height = 46.dp)
			else Btn("Resume", { repo.launch { repo.resume() } }, Modifier.weight(1f), primary = false, icon = "play", height = 46.dp)
			Btn("Stop", { repo.launch { repo.stop() } }, Modifier.weight(1f), icon = "stop", height = 46.dp)
		}
		if (session.by.isNotEmpty()) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			Glyph("monitor", 13f, Theme.colors.muted)
			Text("Started on ${session.by} · runs on every device", color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1)
		}
	}
}

@Composable
private fun Quick(modifier: Modifier, icon: String, value: String, label: String, onClick: (() -> Unit)? = null) {
	Column(modifier.clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 12.dp, vertical = 10.dp)) {
		Glyph(icon, 18f, Theme.colors.primary)
		Text(value, Modifier.padding(top = 2.dp), color = Theme.colors.fg, style = Theme.text(16f, 700), maxLines = 1)
		Text(label, color = Theme.colors.muted, style = Theme.text(11f), maxLines = 1)
	}
}

// ── 2. Start ──────────────────────────────────────────────────────────────
@Composable
fun StartScreen(app: App, nav: Nav) {
	val repo = app.repo
	val work by repo.work.collectAsState()
	val pcGuess by repo.guess.collectAsState()
	var query by remember { mutableStateOf("") }
	var description by remember { mutableStateOf("") }
	var asking by remember { mutableStateOf(false) }
	var tickets by remember { mutableStateOf<List<Ticket>>(emptyList()) }
	var problem by remember { mutableStateOf("") }
	LaunchedEffect(query) {
		delay(if (query.isEmpty()) 0 else 350)
		try {
			tickets = repo.tickets(query)
			problem = ""
		} catch (error: Exception) {
			tickets = emptyList()
			problem = error.message.orEmpty()
		}
	}
	val guess: Guess? = remember(query, work, pcGuess) { repo.looksLike(query) }
	fun go(block: suspend () -> Unit) = repo.launch {
		block()
		nav.pop()
	}
	LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp)) {
		item {
			Row(Modifier.padding(start = 2.dp, top = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				IconBtn("close") { nav.pop() }
				Text("Start", color = Theme.colors.fg, style = Theme.text(22f, 700, (-0.5).sp))
			}
		}
		item { Field(query, { query = it }, "Search tickets", Modifier.padding(bottom = 14.dp), icon = "magnify") }
		if (guess != null) {
			item { Text("Looks like", Modifier.padding(start = 4.dp, bottom = 8.dp), color = Theme.colors.muted, style = Theme.text(12f, 600, 0.3.sp)) }
			item {
				Card(tight = true) {
					val today = work.today?.entries?.firstOrNull { it.key == guess.project to guess.description }
					EntryLine(guess.task?.taskName?.takeIf { it.isNotEmpty() } ?: guess.description, sub = {
						Muted(listOfNotNull(guess.task?.projectName?.ifEmpty { null } ?: guess.project.substringBefore(" / "),
							guess.task?.let { "#${it.taskId}" }, today?.let { "${Say.hm(it.trackingMinutes)} today" }).joinToString(" · "))
					}, end = {
						PlayButton(primary = true) { go { repo.start(guess.project, description.ifBlank { guess.description }, guess.task) } }
					})
				}
			}
		}
		item { Label("Teamwork") }
		item {
			Card(tight = true) {
				if (tickets.isEmpty()) Text(problem.ifEmpty { "No tickets" }, Modifier.padding(10.dp), color = Theme.colors.muted, style = Theme.text(13f))
				for (ticket in tickets.take(30)) {
					EntryLine(ticket.taskName, sub = {
						Muted(listOfNotNull(ticket.projectName, "#${ticket.taskId}", due(ticket.due)).joinToString(" · "))
					}, end = {
						PlayButton {
							if (ticket.projectId == null) repo.say("That ticket has no project") else
								go { repo.start(ticket.ref.label, description.ifBlank { ticket.taskName }, ticket.ref) }
						}
					})
				}
			}
		}
		item {
			Mini {
				MiniRow("note_text_outline", "Description", first = true, onClick = { asking = true }) { MiniValue(description.ifBlank { "optional" }) }
				MiniRow("plus", "Without ticket", onClick = {
					val name = query.trim()
					if (name.isEmpty()) repo.say("Type what you work on") else go { repo.start(name, description.ifBlank { name }, null) }
				}) { Glyph("chevron_right", 18f, Theme.colors.muted) }
			}
		}
	}
	if (asking) {
		var text by remember { mutableStateOf(description) }
		Ask("Description", "Done", { description = text.trim(); asking = false }, { asking = false }) {
			Field(text, { text = it }, "Description", onDone = { description = text.trim(); asking = false })
		}
	}
}

private fun due(text: String): String? {
	val date = runCatching { LocalDate.parse(text.take(10)) }.getOrNull() ?: return null
	val days = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(), date)
	return when {
		days < 0 -> "overdue"
		days == 0L -> "due today"
		days < 7 -> "due " + date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
		else -> "due " + date.dayOfMonth + " " + date.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
	}
}

// ── 7. Focus ──────────────────────────────────────────────────────────────
@Composable
fun FocusScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val work by repo.work.collectAsState()
	val focus = work.focus
	val nowMs = nowSeconds(focus != null) * 1000
	var dnd by remember { mutableStateOf(repo.prefs.getBoolean("focus-dnd", true)) }
	var rest by remember { mutableStateOf(repo.prefs.getInt("focus-break", 5)) }
	Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 6.dp)) {
		Row(Modifier.padding(start = 2.dp, top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			IconBtn("close") { nav.pop() }
			Text("Focus", color = Theme.colors.fg, style = Theme.text(22f, 700, (-0.5).sp))
		}
		val minutes = focus?.minutes ?: 25
		val left = if (focus != null) ((focus.until - nowMs) / 1000).coerceAtLeast(0) else minutes * 60L
		val done = if (focus != null) 1f - left.toFloat() / (minutes * 60f) else 0f
		Box(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 16.dp), contentAlignment = Alignment.Center) {
			val primary = Theme.colors.primary
			val track = Theme.colors.surface3
			Canvas(Modifier.size(200.dp)) {
				val stroke = 12.dp.toPx()
				val inset = stroke / 2
				val arc = Size(size.width - stroke, size.height - stroke)
				drawArc(track, 0f, 360f, false, Offset(inset, inset), arc, style = Stroke(stroke))
				drawArc(primary, -90f, 360f * done.coerceIn(0f, 1f), false, Offset(inset, inset), arc, style = Stroke(stroke))
			}
			Column(horizontalAlignment = Alignment.CenterHorizontally) {
				Text("%d:%02d".format(left / 60, left % 60), color = Theme.colors.fg, style = Theme.text(40f, 700, (-1).sp))
				Text("of $minutes min", color = Theme.colors.muted, style = Theme.text(12.5f))
			}
		}
		val current = work.current
		val title = focus?.description?.ifEmpty { null } ?: current?.let { if (it.task != null) it.taskName else it.description }
		if (title != null) Text(title, Modifier.fillMaxWidth(), color = Theme.colors.fg, style = Theme.text(15f, 700), textAlign = TextAlign.Center, maxLines = 2)
		if (current != null) Text(
			listOfNotNull(current.task?.let { "#$it" }, if (current.state == "active") "timer runs" else "timer paused").joinToString(" · "),
			Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 14.dp), color = Theme.colors.muted, style = Theme.text(12.5f), textAlign = TextAlign.Center,
		) else Box(Modifier.height(14.dp))
		Mini {
			MiniRow("bell_sleep_outline", "Do not disturb · PC and phone", first = true) {
				Switch(dnd) { on ->
					if (on && !repo.canQuiet()) shell.askQuiet()
					dnd = on
					repo.launch { repo.focusDnd(on) }
				}
			}
			MiniRow("eye_outline", "Break after", onClick = {
				rest = when (rest) { 5 -> 10; 10 -> 15; else -> 5 }
				repo.prefs.edit().putInt("focus-break", rest).apply()
			}) { MiniValue("$rest min") }
		}
		if (focus != null) Btn("End focus", { repo.launch { repo.endFocus() } }, Modifier.fillMaxWidth().padding(top = 4.dp), primary = false, icon = "stop")
		else Btn("Start focus", { repo.launch { repo.startFocus(dnd = dnd) } }, Modifier.fillMaxWidth().padding(top = 4.dp), icon = "target")
	}
}
