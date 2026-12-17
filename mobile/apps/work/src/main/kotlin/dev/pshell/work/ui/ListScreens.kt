package dev.pshell.work.ui

import dev.pshell.lib.ui.tr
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
import dev.pshell.lib.ui.ChipRow
import dev.pshell.lib.ui.DockSpace
import dev.pshell.lib.ui.HeaderAction
import dev.pshell.lib.ui.KitChip
import dev.pshell.lib.ui.PageHeader
import androidx.compose.ui.platform.LocalContext
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import dev.pshell.work.App
import dev.pshell.work.Links
import dev.pshell.work.data.TodoText

// ── 5. Todos ──────────────────────────────────────────────────────────────
@Composable
fun TodosScreen(app: App, nav: Nav) {
	val repo = app.repo
	val state by repo.todos.collectAsState()
	val context = LocalContext.current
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
	val reading = chosen == READING

	fun edit(task: TodoText.Task, change: (String, Int) -> String) = repo.launch {
		repo.editTodo { text ->
			val now = TodoText.board(text).tasks.firstOrNull { it.key == task.key && it.raw == task.raw } ?: return@editTodo text
			change(text, now.line)
		}
	}

	Box(Modifier.fillMaxSize()) {
		LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(top = 6.dp, bottom = DockSpace)) {
			item { PageHeader(tr("Todos"), Modifier.padding(bottom = 8.dp), listOf(HeaderAction(if (searching) "close" else "magnify") { searching = !searching; filter = "" })) }
			if (searching) item { Field(filter, { filter = it }, tr("Search"), Modifier.padding(bottom = 10.dp), icon = "magnify") }
			item {
				ChipRow {
					for (each in groups) KitChip("${each.name} · ${each.open}", on = !reading && each.name == group?.name) {
						chosen = each.name
						repo.prefs.edit().putString("todo-group", each.name).apply()
					}
					KitChip(tr("Reading"), on = reading, icon = "book_open_variant") { chosen = READING }
				}
			}
			if (reading) {
				item { ReadingList(app, nav, filter) }
				item { NotesLink(app, context) }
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
							val sub = listOfNotNull(tr(state.name).takeIf { task.mark != " " && !task.done }, task.note.lineSequence().firstOrNull()?.takeIf { it.isNotBlank() }?.let { tr("note: %s", it) })
								.joinToString(" · ")
							TaskLine(state.icon, color, task.text, sub, task.done || task.mark == "-", task.priority,
								onClick = { edit(task, TodoText::cycled) }, onLongClick = { menu = task }, onIcon = { edit(task, TodoText::toggled) })
						}
					}
				}
			}
			item {
				Field(adding, { adding = it }, tr("New todo"), Modifier.padding(top = 12.dp), icon = "plus", onDone = {
					val text = adding.trim()
					adding = ""
					if (text.isNotEmpty()) repo.launch { repo.addTodo(group?.name ?: TodoText.INBOX, text) }
				})
			}
			item { NotesLink(app, context) }
		}
	}
	menu?.let { task ->
		var title by remember(task.key) { mutableStateOf(task.text) }
		var note by remember(task.key) { mutableStateOf(task.note) }
		Ask(task.text, tr("Save"), {
			menu = null
			if (title.isNotBlank() && (title != task.text || note != task.note)) edit(task) { text, line -> TodoText.withContent(text, line, title, note) }
		}, { menu = null }, dismiss = tr("Delete"), onDismissButton = {
			menu = null
			edit(task) { text, line -> TodoText.withoutBlock(text, line) }
		}) {
			Field(title, { title = it }, tr("Task"))
			Field(note, { note = it }, tr("Description"))
			Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				for (state in TodoText.states) ActionChip(tr(state.name), state.icon, on = TodoText.state(task.mark).mark == state.mark) {
					menu = null
					edit(task) { text, line -> TodoText.withMark(text, line, state.mark) }
				}
			}
			Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				for ((level, label) in listOf(3 to "High", 2 to "Medium", 1 to "Low", 0 to "None")) ActionChip(tr(label), on = task.priority == level) {
					menu = null
					edit(task) { text, line -> TodoText.withPriority(text, line, level) }
				}
			}
		}
	}
}

const val READING = "\u0000reading"

/** notes live in Mind (Journal, Notes chip) */
@Composable
private fun NotesLink(app: App, context: android.content.Context) =
	LinkRow("notebook_outline", tr("Notes"), "Mind") { openOther(context, Links.notes(context), app.repo::say) }
