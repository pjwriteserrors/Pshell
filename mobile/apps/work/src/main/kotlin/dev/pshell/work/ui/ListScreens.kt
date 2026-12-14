package dev.pshell.work.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import dev.pshell.work.App
import dev.pshell.work.data.Agent
import dev.pshell.work.data.NoteGrid
import dev.pshell.work.data.TodoText

// ── 5. Todos ──────────────────────────────────────────────────────────────
@Composable
fun TodosScreen(app: App, nav: Nav) {
	val repo = app.repo
	val state by repo.todos.collectAsState()
	val notesState by repo.notes.collectAsState()
	var chosen by remember { mutableStateOf(repo.prefs.getString("todo-group", "") ?: "") }
	LaunchedEffect(nav.todosView) {
		if (nav.todosView.isEmpty()) return@LaunchedEffect
		chosen = nav.todosView
		nav.todosView = ""
	}
	var searching by remember { mutableStateOf(false) }
	var filter by remember { mutableStateOf("") }
	var adding by remember { mutableStateOf("") }
	var menu by remember { mutableStateOf<TodoText.Task?>(null) }
	val groups = state.board.groups.filter { it.tasks.isNotEmpty() || it.name != TodoText.INBOX }
	val group = groups.firstOrNull { it.name == chosen } ?: groups.firstOrNull { it.open > 0 } ?: groups.firstOrNull()
	val notes = chosen == NOTES
	val reading = chosen == READING
	val other = notes || reading

	fun edit(task: TodoText.Task, change: (String, Int) -> String) = repo.launch {
		repo.editTodo { text ->
			val now = TodoText.board(text).tasks.firstOrNull { it.key == task.key && it.raw == task.raw } ?: return@editTodo text
			change(text, now.line)
		}
	}

	if (notes) NotesPull(app)
	Box(Modifier.fillMaxSize()) {
		LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(top = 6.dp, bottom = if (notes) 96.dp else 24.dp)) {
			item { Title("Todos") { IconBtn(if (searching) "close" else "magnify") { searching = !searching; filter = "" } } }
			if (searching) item { Field(filter, { filter = it }, "Search", Modifier.padding(bottom = 10.dp), icon = "magnify") }
			item {
				Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 0.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
					for (each in groups) ActionChip("${each.name} · ${each.open}", on = !other && each.name == group?.name) {
						chosen = each.name
						repo.prefs.edit().putString("todo-group", each.name).apply()
					}
					ActionChip("Notes · ${notesState.notes.size}", on = notes) { chosen = NOTES }
					ActionChip("Reading", on = reading) { chosen = READING }
				}
			}
			if (notes) {
				val shown = notesState.notes.filter { filter.isBlank() || it.title.contains(filter, true) || it.body.contains(filter, true) }
				if (shown.isEmpty() && notesState.loaded) item { Text("No notes", Modifier.padding(10.dp), color = Theme.colors.muted, style = Theme.text(13f)) }
				for (row in NoteGrid.rows(shown)) item(key = row.notes.joinToString { it.id }) { NoteRow(row) { nav.push(Page.Note(it.id)) } }
				return@LazyColumn
			}
			if (reading) {
				item { ReadingList(app, nav, filter) }
				return@LazyColumn
			}
			val tasks = group?.ordered.orEmpty().filter { filter.isBlank() || it.text.contains(filter, true) || it.note.contains(filter, true) }
			val sections = listOf("") + group?.categories.orEmpty()
			for (section in sections) {
				val inSection = tasks.filter { it.section == section }
				if (inSection.isEmpty()) continue
				item { GroupHead(section.ifEmpty { group?.name.orEmpty() }, inSection.count { !it.closed }) }
				item {
					Card(tight = true) {
						for (task in inSection) {
							val state = TodoText.state(task.mark)
							val color = when (task.mark) {
								"/" -> Theme.colors.amber
								"!" -> Theme.colors.red
								"?" -> Theme.colors.blue
								">" -> Theme.colors.pink
								"r" -> Theme.colors.green
								"x", "X" -> Theme.colors.green
								else -> Theme.colors.faint
							}
							val sub = listOfNotNull(state.name.takeIf { task.mark != " " && !task.done }, task.note.lineSequence().firstOrNull()?.takeIf { it.isNotBlank() }?.let { "note: $it" })
								.joinToString(" · ")
							TaskLine(state.icon, color, task.text, sub, task.done || task.mark == "-", task.priority,
								onClick = { edit(task, TodoText::cycled) }, onLongClick = { menu = task }, onIcon = { edit(task, TodoText::toggled) })
						}
					}
				}
			}
			item {
				Field(adding, { adding = it }, "New todo", Modifier.padding(top = 12.dp), icon = "plus", onDone = {
					val text = adding.trim()
					adding = ""
					if (text.isNotEmpty()) repo.launch { repo.addTodo(group?.name ?: TodoText.INBOX, text) }
				})
			}
		}
		if (notes) Fab("plus", "Note", Modifier.align(Alignment.BottomEnd).padding(16.dp)) { nav.push(Page.Note(repo.newNoteId())) }
	}
	menu?.let { task ->
		var title by remember(task.key) { mutableStateOf(task.text) }
		var note by remember(task.key) { mutableStateOf(task.note) }
		Ask(task.text, "Save", {
			menu = null
			if (title.isNotBlank() && (title != task.text || note != task.note)) edit(task) { text, line -> TodoText.withContent(text, line, title, note) }
		}, { menu = null }, dismiss = "Delete", onDismissButton = {
			menu = null
			edit(task) { text, line -> TodoText.withoutBlock(text, line) }
		}) {
			Field(title, { title = it }, "Task")
			Field(note, { note = it }, "Description")
			Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				for (state in TodoText.states) ActionChip(state.name, state.icon, on = TodoText.state(task.mark).mark == state.mark) {
					menu = null
					edit(task) { text, line -> TodoText.withMark(text, line, state.mark) }
				}
			}
			Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				for ((level, label) in listOf(3 to "High", 2 to "Medium", 1 to "Low", 0 to "None")) ActionChip(label, on = task.priority == level) {
					menu = null
					edit(task) { text, line -> TodoText.withPriority(text, line, level) }
				}
			}
		}
	}
}

private const val NOTES = "\u0000notes"
const val READING = "\u0000reading"

// ── 6. Agents ─────────────────────────────────────────────────────────────
@Composable
fun AgentsScreen(app: App, nav: Nav) {
	val repo = app.repo
	val agents by repo.agents.collectAsState()
	val now = nowSeconds(true) * 1000
	LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp)) {
		item { Title("Agents") }
		if (agents.isEmpty()) item { Text("No agents", Modifier.padding(10.dp), color = Theme.colors.muted, style = Theme.text(13f)) }
		for (agent in agents) item(key = "${agent.pc}:${agent.window}") { AgentCard(app, agent, now) { nav.push(Page.Agent(agent)) } }
	}
}

private fun ago(ms: Long, now: Long): String {
	val minutes = ((now - ms) / 60_000).coerceAtLeast(0)
	return if (minutes < 60) "$minutes min" else "${minutes / 60} h"
}

/** "iseeu · waiting 4 min" */
fun agentLine(agent: Agent, now: Long): String {
	val what = when (agent.state) {
		"waiting" -> "waiting ${ago(agent.waitingSince.takeIf { it > 0 } ?: agent.since, now)}"
		"busy" -> "working ${ago(agent.since, now)}"
		else -> "done ${ago(agent.since, now)} ago"
	}
	return "${agent.pcName} · $what"
}

@Composable
private fun AgentCard(app: App, agent: Agent, now: Long, onOpen: () -> Unit) {
	val repo = app.repo
	var reply by remember(agent.pc, agent.window) { mutableStateOf("") }
	val waiting = agent.state == "waiting"
	val busy = agent.state == "busy"
	Column(Modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface).clickable(onClick = onOpen).padding(horizontal = 14.dp, vertical = 12.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			val (tile, ink) = when {
				waiting -> Theme.colors.amber.copy(alpha = 0.16f) to Theme.colors.amber
				busy -> Theme.colors.primarySoft to Theme.colors.primary
				else -> Theme.colors.surface2 to Theme.colors.fg
			}
			Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(tile), contentAlignment = Alignment.Center) { Glyph("console", 19f, ink) }
			Column(Modifier.weight(1f)) {
				Text(agent.topic.ifEmpty { agent.agent }, color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
				Text(agentLine(agent, now), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1)
			}
			if (!waiting && !busy) Glyph("check_circle_outline", 20f, Theme.colors.green)
		}
		if (waiting) {
			if (agent.question.isNotEmpty()) Text(
				agent.question, Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2).padding(horizontal = 11.dp, vertical = 9.dp),
				color = Theme.colors.muted, style = Theme.text(13f), maxLines = 8, overflow = TextOverflow.Ellipsis,
			)
			Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				for (quick in listOf("Yes", "No", "Show diff")) ActionChip(quick) { repo.launch { repo.reply(agent, quick) } }
			}
			Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Field(reply, { reply = it }, "Reply", Modifier.weight(1f).height(40.dp), onDone = {
					val text = reply.trim()
					if (text.isNotEmpty()) repo.launch { if (repo.reply(agent, text)) reply = "" }
				})
				Box(
					Modifier.size(40.dp).clip(CircleShape).background(Theme.colors.primary).clickable {
						val text = reply.trim()
						if (text.isNotEmpty()) repo.launch { if (repo.reply(agent, text)) reply = "" }
					},
					contentAlignment = Alignment.Center,
				) { Glyph("send", 18f, Theme.colors.onPrimary) }
			}
		}
	}
}
