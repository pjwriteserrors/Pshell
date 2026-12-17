package dev.pshell.work.ui

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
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
import androidx.compose.foundation.layout.navigationBarsPadding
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
import dev.pshell.lib.ui.BackHeader
import dev.pshell.lib.ui.DockSpace
import dev.pshell.lib.ui.HeaderAction
import dev.pshell.lib.ui.Kicker
import dev.pshell.lib.ui.PageHeader
import androidx.compose.ui.platform.LocalContext
import dev.pshell.work.Links
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.BigNumber
import dev.pshell.lib.ui.Fab
import dev.pshell.lib.ui.Hero
import dev.pshell.lib.ui.KitCard
import dev.pshell.lib.ui.KitPill
import dev.pshell.lib.ui.Ring
import dev.pshell.lib.ui.Section
import dev.pshell.lib.ui.Tone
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
	val agents by repo.agents.collectAsState()
	val context = LocalContext.current
	val teamworkProblem by repo.teamworkProblem.collectAsState()
	LaunchedEffect(Unit) { repo.checkTeamwork() }
	Box(Modifier.fillMaxSize()) {
		LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(top = 6.dp, bottom = DockSpace + 72.dp)) {
			item {
				Kicker(todayKicker(), Modifier.padding(top = 10.dp))
				PageHeader(tr("Work"), Modifier.padding(bottom = 8.dp), listOf(
					HeaderAction("target") {
						if (work.focus == null) repo.launch { repo.startFocus() }
						nav.push(Page.Focus)
					},
					HeaderAction("cog_outline", warn = teamworkProblem != null) { nav.push(Page.Settings) },
				))
			}
			if (current != null) item { TimerCard(app, current, now) }
			item {
				Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					val today = work.today?.trackingMinutes ?: 0
					Quick(Modifier.weight(1f), "clock_outline", "${today / 60}", "h %02d".format(today % 60), tr("Today"))
					Quick(Modifier.weight(1f), "eye_outline", if (breaks.eyesLeft >= 0) "${breaks.eyesLeft}" else "–", "min", tr("Eye break"))
				}
			}
			val entries = work.today?.entries.orEmpty()
			if (entries.isNotEmpty()) {
				item { Section(tr("Today")) }
				item { ProjectStrip(entries.map { it.projectName.ifEmpty { it.project.substringBefore(" / ") } to it.trackingMinutes }) }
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
			item {
				val waiting = agents.count { it.state == "waiting" }
				LinkRow("robot_outline", if (waiting > 0) tr("Agents · %d waiting", waiting) else tr("Agents"), "System") {
					openOther(context, Links.agents(context), repo::say)
				}
			}
		}
		Fab("timer_play_outline", if (current == null) tr("Start") else tr("Switch"), { nav.push(Page.Start) }, Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 18.dp, bottom = 92.dp))
	}
}

@Composable
private fun TimerCard(app: App, session: Session, now: Long) {
	val repo = app.repo
	val running = session.state == "active"
	Hero(Modifier.padding(bottom = 12.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			KitPill(if (running) tr("Running") else tr("Paused"), if (running) Tone.Ok else Tone.Warn, if (running) "record_circle_outline" else "pause")
			val head = if (session.task != null) listOf(session.projectName.ifEmpty { session.project.substringBefore(" / ") }, "#${session.task}").joinToString(" · ") else session.project
			Text(head, Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(12.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		Text(if (session.task != null) session.taskName.ifEmpty { session.project } else session.description, Modifier.padding(top = 12.dp, bottom = 2.dp),
			color = Theme.colors.fg, style = Theme.text(19f, 750, (-0.4).sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
		if (session.task != null) Muted(session.description, 12.5f)
		Text(Say.clock(Say.elapsed(session, now)), Modifier.padding(top = 10.dp, bottom = 14.dp), color = Theme.colors.fg, style = Theme.text(60f, 750, (-2.4).sp))
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
			if (running) Btn(tr("Pause"), { repo.launch { repo.pause() } }, Modifier.weight(1f), primary = false, icon = "pause", height = 48.dp)
			else Btn(tr("Resume"), { repo.launch { repo.resume() } }, Modifier.weight(1f), primary = false, icon = "play", height = 48.dp)
			Btn(tr("Stop"), { repo.launch { repo.stop() } }, Modifier.weight(1f), icon = "stop", height = 48.dp)
		}
		if (session.by.isNotEmpty()) Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			Glyph("monitor", 13f, Theme.colors.muted)
			Text(tr("Started on %s", session.by), color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1)
		}
	}
}

/** `.quick` as a bento tile: the number leads, the unit small, the label under it */
@Composable
private fun Quick(modifier: Modifier, icon: String, value: String, unit: String, label: String, onClick: (() -> Unit)? = null) {
	KitCard(modifier, padding = 14.dp, onClick = onClick) {
		Glyph(icon, 20f, Theme.colors.primary)
		BigNumber(value, Modifier.padding(top = 8.dp), unit = unit, size = 26f)
		Text(label, Modifier.padding(top = 2.dp), color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1)
	}
}

/** the day as one colour strip per project (the mockup's Track screen) */
@Composable
fun ProjectStrip(parts: List<Pair<String, Int>>) {
	val byProject = parts.groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }.filterValues { it > 0 }.toList().sortedByDescending { it.second }
	val total = byProject.sumOf { it.second }
	if (total <= 0) return
	val colors = listOf(Theme.colors.primary, Theme.colors.blue, Theme.colors.pink, Theme.colors.amber, Theme.colors.cyan, Theme.colors.green)
	Column(Modifier.padding(bottom = 12.dp)) {
		Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
			byProject.forEachIndexed { index, (_, minutes) ->
				Box(Modifier.weight(minutes.toFloat()).height(14.dp).background(colors[index % colors.size]))
			}
		}
		Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			byProject.take(3).forEachIndexed { index, (name, minutes) ->
				Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
					Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(colors[index % colors.size]))
					Text("${name.ifEmpty { tr("Other") }} ${Say.hm(minutes)}", color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
				}
			}
		}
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
		item { BackHeader(if (work.current == null) tr("Start") else tr("Switch"), nav::pop) }
		item { Field(query, { query = it }, tr("Search tickets"), Modifier.padding(bottom = 14.dp), icon = "magnify") }
		if (guess != null) {
			item { Text(tr("Looks like"), Modifier.padding(start = 4.dp, bottom = 8.dp), color = Theme.colors.muted, style = Theme.text(12f, 600, 0.3.sp)) }
			item {
				Card(tight = true) {
					val today = work.today?.entries?.firstOrNull { it.key == guess.project to guess.description }
					EntryLine(guess.task?.taskName?.takeIf { it.isNotEmpty() } ?: guess.description, sub = {
						Muted(listOfNotNull(guess.task?.projectName?.ifEmpty { null } ?: guess.project.substringBefore(" / "),
							guess.task?.let { "#${it.taskId}" }, today?.let { tr("%s today", Say.hm(it.trackingMinutes)) }).joinToString(" · "))
					}, end = {
						PlayButton(primary = true) { go { repo.start(guess.project, description.ifBlank { guess.description }, guess.task) } }
					})
				}
			}
		}
		item { Label(tr("Teamwork")) }
		item {
			Card(tight = true) {
				if (tickets.isEmpty()) Text(problem.ifEmpty { tr("No tickets") }, Modifier.padding(10.dp), color = Theme.colors.muted, style = Theme.text(13f))
				for (ticket in tickets.take(30)) {
					EntryLine(ticket.taskName, sub = {
						Muted(listOfNotNull(ticket.projectName, "#${ticket.taskId}", due(ticket.due)).joinToString(" · "))
					}, end = {
						PlayButton {
							if (ticket.projectId == null) repo.say(tr("That ticket has no project")) else
								go { repo.start(ticket.ref.label, description.ifBlank { ticket.taskName }, ticket.ref) }
						}
					})
				}
			}
		}
		item {
			Mini {
				MiniRow("note_text_outline", tr("Description"), first = true, onClick = { asking = true }) { MiniValue(description.ifBlank { tr("optional") }) }
				MiniRow("plus", tr("Without ticket"), onClick = {
					val name = query.trim()
					if (name.isEmpty()) repo.say(tr("Type what you work on")) else go { repo.start(name, description.ifBlank { name }, null) }
				}) { Glyph("chevron_right", 18f, Theme.colors.muted) }
			}
		}
	}
	if (asking) {
		var text by remember { mutableStateOf(description) }
		Ask(tr("Description"), tr("Done"), { description = text.trim(); asking = false }, { asking = false }) {
			Field(text, { text = it }, tr("Description"), onDone = { description = text.trim(); asking = false })
		}
	}
}

private fun due(text: String): String? {
	val date = runCatching { LocalDate.parse(text.take(10)) }.getOrNull() ?: return null
	val days = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(), date)
	return when {
		days < 0 -> tr("overdue")
		days == 0L -> tr("due today")
		days < 7 -> tr("due %s", date.dayOfWeek.getDisplayName(TextStyle.SHORT, Lang.locale))
		else -> tr("due %s", date.dayOfMonth.toString() + (if (Lang.de) ". " else " ") + date.month.getDisplayName(TextStyle.SHORT, Lang.locale))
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
		BackHeader(tr("Focus"), nav::pop)
		val minutes = focus?.minutes ?: 25
		val left = if (focus != null) ((focus.until - nowMs) / 1000).coerceAtLeast(0) else minutes * 60L
		val done = if (focus != null) 1f - left.toFloat() / (minutes * 60f) else 0f
		Box(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 16.dp), contentAlignment = Alignment.Center) {
			Ring(listOf(done to Theme.colors.primary), size = 230.dp, stroke = 16.dp) {
				Column(horizontalAlignment = Alignment.CenterHorizontally) {
					Text("%d:%02d".format(left / 60, left % 60), color = Theme.colors.fg, style = Theme.text(50f, 750, (-1.8).sp))
					Text(tr("of %d min", minutes), color = Theme.colors.muted, style = Theme.text(12.5f))
				}
			}
		}
		val current = work.current
		val title = focus?.description?.ifEmpty { null } ?: current?.let { if (it.task != null) it.taskName else it.description }
		if (title != null) Text(title, Modifier.fillMaxWidth(), color = Theme.colors.fg, style = Theme.text(15f, 700), textAlign = TextAlign.Center, maxLines = 2)
		if (current != null) Text(
			listOfNotNull(current.task?.let { "#$it" }, if (current.state == "active") tr("timer runs") else tr("timer paused")).joinToString(" · "),
			Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 14.dp), color = Theme.colors.muted, style = Theme.text(12.5f), textAlign = TextAlign.Center,
		) else Box(Modifier.height(14.dp))
		Mini {
			MiniRow("bell_sleep_outline", tr("Do not disturb · PC and phone"), first = true) {
				Switch(dnd) { on ->
					if (on && !repo.canQuiet()) shell.askQuiet()
					dnd = on
					repo.launch { repo.focusDnd(on) }
				}
			}
			MiniRow("eye_outline", tr("Break after"), onClick = {
				rest = when (rest) { 5 -> 10; 10 -> 15; else -> 5 }
				repo.prefs.edit().putInt("focus-break", rest).apply()
			}) { MiniValue(tr("%d min", rest)) }
		}
		if (focus != null) Btn(tr("End focus"), { repo.launch { repo.endFocus() } }, Modifier.fillMaxWidth().padding(top = 4.dp), primary = false, icon = "stop")
		else Btn(tr("Start focus"), { repo.launch { repo.startFocus(dnd = dnd) } }, Modifier.fillMaxWidth().padding(top = 4.dp), icon = "target")
	}
}
