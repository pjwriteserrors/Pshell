package dev.pshell.system.ui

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.system.App
import dev.pshell.system.data.Alarms
import dev.pshell.system.data.Format
import dev.pshell.system.data.Repo
import dev.pshell.system.data.Task
import dev.pshell.system.data.TaskDetail
import dev.pshell.system.data.TaskList
import dev.pshell.system.data.obj
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Mockup screen 2: every task of the PC, by CPU or RAM; a tap opens its sheet. */
@Composable
fun TasksScreen(app: App, nav: Nav) {
	val repo = app.repo
	val pcs by app.core.pcs.collectAsState()
	val selected by repo.selected.collectAsState()
	val pc = repo.pc(pcs)
	var view by remember { mutableStateOf("apps") }
	var sort by remember { mutableStateOf("cpu") }
	var searching by remember { mutableStateOf(false) }
	var query by remember { mutableStateOf("") }
	var list by remember(pc?.id) { mutableStateOf<TaskList?>(null) }
	var off by remember(pc?.id) { mutableStateOf(false) }
	var error by remember(pc?.id) { mutableStateOf("") }
	var again by remember { mutableIntStateOf(0) }
	if (pc != null && pc.linked) LaunchedEffect(pc.id, view, sort, again) {
		while (true) {
			try {
				list = TaskList.of(repo.call(pc.id, "system", "tasks", obj("view" to view, "sort" to sort, "limit" to 300), 10))
				off = false
				error = ""
			} catch (failure: LinkError) {
				off = failure.code == "plugin-off"
				error = repo.describe(failure)
			}
			delay(2_000)
		}
	}
	Screen {
		Head("Tasks") {
			IconBtn(if (searching) "close" else "magnify") { searching = !searching; query = "" }
			IconBtn("bell_alert_outline") { nav.push(Page.Alarms) }
		}
		PcChips(pcs, if (selected == Repo.SERVER) "" else selected, onSelect = repo::select)
		if (searching) Field(query, { query = it }, "Name or pid", Modifier.padding(bottom = 12.dp), icon = "magnify")
		val shown = list
		when {
			pc == null -> Empty("monitor", "No PC")
			!pc.linked -> Empty(pcIcon(pc), "${pc.name} · ${Repo.offline(pc)}")
			off -> Empty("format_list_bulleted", "Task manager is off on ${pc.name}") {
				Btn("Switch on", { switchPlugin(app, pc.id, "task-manager", true) { again++ } }, primary = false)
			}
			shown == null -> Empty("format_list_bulleted", error.ifEmpty { "Asking ${pc.name}" })
			else -> {
				ChipRow(bottom = 8) {
					Pill("Apps · ${shown.apps}", on = view == "apps") { view = "apps" }
					Pill("All · ${shown.all}", on = view == "all") { view = "all" }
					Pill("Paused · ${shown.paused}", on = view == "paused", icon = "pause") { view = "paused" }
				}
				Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 14.dp, bottom = 8.dp), horizontalArrangement = Arrangement.End) {
					SortHead("CPU", sort == "cpu", Modifier.width(64.dp)) { sort = "cpu" }
					SortHead("RAM", sort == "mem", Modifier.width(64.dp)) { sort = "mem" }
				}
				val items = shown.items.filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) || it.key.removePrefix("p:") == query.trim() }
				if (items.isEmpty()) Empty("format_list_bulleted", if (view == "paused") "Nothing paused" else "Nothing")
				else Card(tight = true) {
					for (task in items) TaskRow(task) { nav.task(pc.id, task) }
				}
			}
		}
	}
}

@Composable
private fun SortHead(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
	Text(
		if (on) "$text ↓" else text, modifier.clickable(onClick = onClick), color = if (on) Theme.colors.primary else Theme.colors.muted,
		style = Theme.text(12f, if (on) 700 else 500), textAlign = TextAlign.End,
	)
}

/** `.proc` */
@Composable
private fun TaskRow(task: Task, onClick: () -> Unit) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 9.dp).alpha(if (task.paused) 0.6f else 1f),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) { Glyph(taskIcon(task), 20f) }
		Column(Modifier.weight(1f)) {
			Text(task.name, color = Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Text(taskLine(task), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		Text(Format.cores(task.cpu), Modifier.width(56.dp), color = Theme.colors.fg, style = Theme.text(13f, 600), textAlign = TextAlign.End, maxLines = 1)
		Text(Format.short(task.mem), Modifier.width(56.dp), color = Theme.colors.muted, style = Theme.text(13f), textAlign = TextAlign.End, maxLines = 1)
	}
}

fun taskLine(task: Task): String = when {
	task.paused -> "Paused"
	task.count > 1 -> "${task.count} processes · ${task.threads} threads"
	task.threads > 1 -> "${task.threads} threads"
	else -> task.kind.replaceFirstChar { it.uppercase() }
}

/** A plugin of a PC on or off (`plugins set`), then [done]. */
fun switchPlugin(app: App, pc: String, id: String, on: Boolean, done: () -> Unit = {}) {
	app.repo.act(pc, "plugins", "set", obj("id" to id, "on" to on), then = { done() })
}

/** Mockup screen 3: pause, end, kill, show; the numbers while it is open. */
@Composable
fun TaskSheet(app: App, nav: Nav, pc: String, task: Task) {
	val repo = app.repo
	var detail by remember(pc, task.key) { mutableStateOf<TaskDetail?>(null) }
	var gone by remember(pc, task.key) { mutableStateOf(false) }
	// its own load while the sheet is open
	val cpuLine = remember(pc, task.key) { androidx.compose.runtime.mutableStateListOf<Float>() }
	val memLine = remember(pc, task.key) { androidx.compose.runtime.mutableStateListOf<Float>() }
	LaunchedEffect(pc, task.key) {
		while (true) {
			try {
				detail = TaskDetail.of(repo.call(pc, "system", "task", obj("key" to task.key), 10))
				detail?.let { d ->
					cpuLine += d.cpu.toFloat()
					memLine += d.mem.toFloat()
					if (cpuLine.size > 40) cpuLine.removeAt(0)
					if (memLine.size > 40) memLine.removeAt(0)
				}
			} catch (failure: LinkError) {
				if (failure.code != "timeout" && failure.code != "offline") gone = true
			}
			delay(2_000)
		}
	}
	val now = detail
	val paused = now?.paused ?: task.paused
	Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
		Box(Modifier.size(46.dp).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) { Glyph(taskIcon(task.copy(paused = paused)), 23f) }
		Column(Modifier.weight(1f)) {
			Text(task.name, color = Theme.colors.fg, style = Theme.text(17f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Muted(
				listOfNotNull(
					repo.name(pc), now?.pid?.takeIf { it > 0 }?.let { "pid $it" }, now?.uptime?.takeIf { it > 0 }?.let(Format::duration),
					if (gone) "ended" else null,
				).joinToString(" · "),
			)
		}
	}
	Box(Modifier.padding(top = 14.dp)) {
		Facts(
			Triple(Format.cores(now?.cpu ?: task.cpu), "CPU", null),
			Triple(Format.bytes(now?.mem ?: task.mem), "RAM", null),
			Triple("${now?.threads ?: task.threads}", "Threads", null),
		)
	}
	if (cpuLine.size >= 2) Row(Modifier.padding(bottom = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		val cpuTop = (cpuLine.max()).coerceAtLeast(1f)
		val memTop = memLine.max().coerceAtLeast(1f)
		Column(Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface2).padding(12.dp)) {
			Text("CPU", color = Theme.colors.muted, style = Theme.text(12f, 600))
			Sparkline(cpuLine.map { it / cpuTop }, Theme.colors.primary, Modifier.padding(top = 6.dp).fillMaxWidth().height(40.dp), fill = true)
		}
		Column(Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface2).padding(12.dp)) {
			Text("RAM", color = Theme.colors.muted, style = Theme.text(12f, 600))
			val growing = memLine.size >= 10 && memLine.last() > memLine.first() * 1.2f
			Sparkline(memLine.map { 0.15f + 0.85f * it / memTop }, if (growing) Theme.colors.amber else Theme.colors.blue, Modifier.padding(top = 6.dp).fillMaxWidth().height(40.dp), fill = true)
		}
	}
	if (now != null && now.command.isNotEmpty()) Text(now.command, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 12.dp), color = Theme.colors.faint, style = Theme.text(11.5f).copy(fontFamily = Theme.mono), maxLines = 2, overflow = TextOverflow.Ellipsis)
	fun act(action: String, said: String) {
		repo.act(pc, "system", action, obj("key" to task.key), said)
		if (action == "end" || action == "kill") nav.sheet = null
	}
	Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Act(Modifier.weight(1f), if (paused) "play" else "pause", if (paused) "Resume" else "Pause") { act(if (paused) "resume" else "pause", if (paused) "Resumed" else "Paused") }
		Act(Modifier.weight(1f), "close", "End") { act("end", "${task.name} ends") }
		Act(Modifier.weight(1f), "skull_outline", "Kill", danger = true) { act("kill", "${task.name} killed") }
		Act(Modifier.weight(1f), "monitor_screenshot", "Show", enabled = (now?.windows ?: if (task.window) 1 else 0) > 0) {
			app.scope.launch {
				try {
					repo.call(pc, "system", "show", obj("key" to task.key))
					repo.say("Shown on ${repo.name(pc)}")
				} catch (failure: LinkError) {
					repo.say(if (failure.code == "no-window") "No window" else repo.describe(failure))
				}
			}
		}
	}
}

/** `.acts3 div` */
@Composable
private fun Act(modifier: Modifier, icon: String, label: String, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
	val color = if (danger) Theme.colors.red else Theme.colors.fg
	Column(
		modifier.clip(RoundedCornerShape(18.dp)).background(if (danger) Theme.colors.red.copy(alpha = 0.12f) else Theme.colors.surface2)
			.clickable(enabled = enabled, onClick = onClick).padding(vertical = 12.dp).alpha(if (enabled) 1f else 0.4f),
		horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
	) {
		Glyph(icon, 20f, color)
		Text(label, color = color, style = Theme.text(12.5f, 600))
	}
}

/** Mockup screen 3 under the sheet: which alerts the PC's task manager gives, and so sends to the phone. */
@Composable
fun AlarmsPage(app: App, nav: Nav) {
	val repo = app.repo
	val pc = repo.pc()
	val stats by repo.stats.collectAsState()
	val alarms = pc?.let { stats[it.id]?.alarms }
	Screen {
		PageHead("Alarms", nav::pop)
		when {
			pc == null || !pc.linked -> Empty("bell_alert_outline", pc?.let { "${it.name} · ${Repo.offline(it)}" } ?: "No PC")
			alarms == null -> Empty("bell_alert_outline", if (stats[pc.id]?.tasks == false) "Task manager is off on ${pc.name}" else "Asking ${pc.name}")
			else -> {
				if (!alarms.plugin) Card(tight = true) {
					SwitchRow("Alerts on ${pc.name}", false, icon = "bell_off_outline") { switchPlugin(app, pc.id, "task-manager-alerts", it) }
				}
				Card(tight = true) {
					val lines = mapOf(
						"heat" to Triple("thermometer", "Heat", "Near the CPU's limit for 20 s"),
						"memory" to Triple("memory", "Memory low", "Under 6 % free"),
						"leak" to Triple("water_outline", "Leak", "A task keeps growing"),
						"busy" to Triple("speedometer", "Busy", "A background task on a full core for 3 min"),
					)
					for (kind in Alarms.KINDS) {
						val (icon, title, line) = lines.getValue(kind)
						SwitchRow(title, alarms.on(kind), icon = icon, line = line, enabled = alarms.plugin) { on ->
							repo.act(pc.id, "system", "alarms", obj("kind" to kind, "on" to on))
						}
					}
				}
				val recent = stats[pc.id]?.alerts.orEmpty()
				if (recent.isNotEmpty()) {
					Label("Recent")
					Card(tight = true) {
						for (alert in recent.take(10)) dev.pshell.lib.ui.ListRow(alertIcon(alert.kind), alert.text.ifEmpty { alert.name }, subtitle = {
							dev.pshell.lib.ui.Sub(listOf(Format.ago(alert.at / 1000), alert.detail).filter { it.isNotEmpty() }.joinToString(" · "))
						})
					}
				}
			}
		}
	}
}
