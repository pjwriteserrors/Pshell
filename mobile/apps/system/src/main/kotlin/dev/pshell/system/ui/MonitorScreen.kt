package dev.pshell.system.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.Bar
import dev.pshell.lib.ui.HeaderAction
import dev.pshell.lib.ui.PageHeader
import androidx.compose.foundation.layout.Box
import dev.pshell.lib.ui.BigNumber
import dev.pshell.lib.ui.Hero
import dev.pshell.lib.ui.KitPill
import dev.pshell.lib.ui.Tone
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Chevron
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Sub
import dev.pshell.lib.ui.Theme
import dev.pshell.system.App
import dev.pshell.system.data.Alert
import dev.pshell.system.data.Format
import dev.pshell.system.data.Repo
import dev.pshell.system.data.Server
import dev.pshell.system.data.Stats
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** One PC live, its alarm on top; its updates and the server (netcore's) as rows below. */
@Composable
fun MonitorScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val pcs by app.core.pcs.collectAsState()
	val selected by repo.selected.collectAsState()
	val stats by repo.stats.collectAsState()
	val updates by repo.updates.collectAsState()
	Screen {
		PageHeader(tr("Monitor"), actions = listOf(HeaderAction("cog_outline") { nav.push(Page.Settings) }))
		PcChips(pcs, selected, onSelect = repo::select)
		val pc = repo.pc(pcs)
		when {
			pc == null -> Empty("monitor", tr("No PC"))
			!pc.linked -> Empty(pcIcon(pc), "${pc.name} · ${Repo.offline(pc)}")
			stats[pc.id] == null -> Empty("chart_line", tr("Waiting for %s", pc.name))
			else -> PcView(stats.getValue(pc.id), nav, pc.on("connections"))
		}
		if (pc != null) {
			val mine = updates[pc.id]
			Label(tr("Updates"))
			Card(tight = true) {
				ListRow(
					"update", mine?.let { if (it.count == 1) tr("1 update") else tr("%d updates", it.count) } ?: tr("Updates"),
					subtitle = { Sub(listOfNotNull(pc.name, mine?.lastCheck?.takeIf { it > 0 }?.let { tr("checked %s", Format.clock(it)) }).joinToString(" · ")) },
					onClick = { nav.push(Page.Updates) },
				) { Chevron() }
			}
		}
		Box(Modifier.height(12.dp))
		ServerRow(app, shell)
	}
}

/** The server in one line; its numbers live in netcore. */
@Composable
private fun ServerRow(app: App, shell: Shell) {
	var server by remember { mutableStateOf<Server?>(null) }
	LaunchedEffect(Unit) { server = runCatching { app.repo.server() }.getOrNull() }
	val now = server
	val line = listOfNotNull(now?.cpu?.let { "${it.roundToInt()} %" }, now?.temp?.let { "${it.roundToInt()} °C" }).joinToString(" · ")
	Card(tight = true) {
		ListRow("server_network", tr("Server"), subtitle = if (line.isNotEmpty()) ({ Sub(line) }) else null, onClick = shell::openCore) {
			Text("netcore", color = Theme.colors.primary, style = Theme.text(13f, 650))
			Chevron()
		}
	}
}

fun alertIcon(kind: String) = when (kind) {
	"heat" -> "thermometer_alert"
	"memory", "leak" -> "memory"
	"busy" -> "speedometer"
	"oom" -> "skull_outline"
	else -> "alert_outline"
}

/** The newest alert, while it is recent. */
fun current(alerts: List<Alert>, now: Long = System.currentTimeMillis()): Alert? = alerts.maxByOrNull { it.at }?.takeIf { now - it.at < 10 * 60_000 }

@Composable
private fun PcView(stats: Stats, nav: Nav, connections: Boolean) {
	current(stats.alerts)?.let { alert ->
		AlertBox(alertIcon(alert.kind), alert.text.ifEmpty { alert.name }, listOf(Format.ago(alert.at / 1000), alert.detail).filter { it.isNotEmpty() }.joinToString(" · ")) {
			Pill(tr("Tasks")) { nav.go(TabId.Tasks) }
		}
	}
	CpuHero(Format.percent(stats.cpu), if (stats.cores > 0) tr("%d cores", stats.cores) else "", stats.cpuHistory, stats.cpu >= 0.9f)
	Row(Modifier.padding(bottom = 10.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		val memory = if (stats.memoryTotal > 0) stats.memoryUsed.toFloat() / stats.memoryTotal else 0f
		Meter(Modifier.weight(1f), "memory", tr("Memory"), Format.kib(stats.memoryUsed), tr("of %s", Format.kib(stats.memoryTotal)), stats.memoryHistory, if (memory > 0.9f) Theme.colors.amber else Theme.colors.primary)
		stats.gpu?.let { gpu ->
			Meter(Modifier.weight(1f), "expansion_card", "GPU", Format.percent(gpu), stats.gpuTemp?.let { "${it.roundToInt()} °C" } ?: "", emptyList(), Theme.colors.primary)
		}
	}
	val facts = ArrayList<Triple<String, String, Color?>>()
	stats.temp?.let { facts += Triple("${it.roundToInt()} °C", "CPU", if (it >= 85) Theme.colors.amber else null) }
	if (stats.tasks) {
		val (down, unit) = Format.rate(stats.down)
		facts += Triple("↓ $down", "$unit · ↑ ${Format.rate(stats.up).first}", null)
	}
	if (facts.isNotEmpty()) Facts(*facts.toTypedArray())
	if (stats.disks.isNotEmpty() || stats.battery != null) Card {
		Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
			for (disk in stats.disks) DiskRow(disk.name, disk.usage, tr("%s of %s", disk.used, disk.total))
			stats.battery?.let { DiskRow(if (stats.charging) tr("Battery ⚡") else tr("Battery"), it / 100f, "$it %", battery = true) }
		}
	}
	if (connections) Card(tight = true) {
		ListRow("lan_connect", tr("Connections"), onClick = { nav.push(Page.Connections) }) { Chevron() }
	}
}

/** One big live chart (the last minute of CPU), the number leading; amber only when it matters. */
@Composable
private fun CpuHero(value: String, cores: String, history: List<Float>, busy: Boolean) {
	val color = if (busy) Theme.colors.amber else Theme.colors.primary
	Hero(Modifier.padding(bottom = 10.dp), accent = color) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Text("CPU", Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(13f, 600))
			if (busy) KitPill(tr("Busy"), Tone.Warn, "speedometer") else if (cores.isNotEmpty()) Text(cores, color = Theme.colors.muted, style = Theme.text(12.5f))
		}
		BigNumber(value.removeSuffix(" %").removeSuffix("%"), Modifier.padding(top = 6.dp), unit = "%", size = 56f)
		Sparkline(history, color, Modifier.padding(top = 12.dp).fillMaxWidth().height(110.dp), fill = true)
	}
}

@Composable
private fun DiskRow(name: String, fill: Float, text: String, battery: Boolean = false) {
	Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		Text(name, Modifier.width(64.dp), color = Theme.colors.fg, style = Theme.text(13f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
		val color = when {
			battery -> if (fill < 0.2f) Theme.colors.red else Theme.colors.green
			fill > 0.92f -> Theme.colors.red
			fill > 0.8f -> Theme.colors.amber
			else -> Theme.colors.primary
		}
		Bar(fill, Modifier.weight(1f), color)
		Text(text, color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1)
	}
}

/** The PC's connections by app and by place (topic `connections`, sampled while shown). */
@Composable
fun ConnectionsPage(app: App, nav: Nav) {
	val repo = app.repo
	val pc = repo.pc()
	var data by remember { mutableStateOf<kotlinx.serialization.json.JsonElement?>(null) }
	var places by remember { mutableStateOf(false) }
	if (pc != null && pc.linked) LaunchedEffect(pc.id) { app.core.topic(pc.id, "connections").collect { data = it } }
	val apps = data["apps"].list
	val all = data["places"].list
	val placeOf = all.associateBy { it["key"].str }
	fun town(place: kotlinx.serialization.json.JsonElement?) = place["city"].str.ifEmpty { place["country"].str.ifEmpty { tr("Unknown") } }
	fun few(names: List<String>) = if (names.size > 2) "${names.take(2).joinToString(", ")} +${names.size - 2}" else names.joinToString(", ")
	fun rate(entry: kotlinx.serialization.json.JsonElement?): String {
		val down = entry["down"].long
		val up = entry["up"].long
		return if (down >= 1024 || up >= 1024) (if (down >= up) "↓ " else "↑ ") + Format.bytes(maxOf(down, up)) + "/s" else "${entry["conns"].num?.toInt() ?: 0}"
	}
	Screen {
		dev.pshell.lib.ui.BackHeader(tr("Connections"), nav::pop)
		ChipRow {
			Pill(tr("Apps · %d", apps.size), on = !places) { places = false }
			Pill(tr("Places · %d", all.size), on = places) { places = true }
		}
		when {
			data == null -> Empty("lan_connect", tr("Loading"))
			apps.isEmpty() && all.isEmpty() -> Empty("lan_connect", tr("No connections"))
			!places -> Card(tight = true) {
				for (each in apps) ListRow(
					if (each["id"].str == "System") "server" else "application_outline", each["title"].str,
					subtitle = { Sub(few(each["places"].list.mapNotNull { placeOf[it.str] }.map(::town).distinct())) },
				) { Text(rate(each), color = Theme.colors.muted, style = Theme.text(12.5f)) }
			}
			else -> Card(tight = true) {
				for (each in all) ListRow(
					"map_marker", town(each),
					subtitle = { Sub(listOf(if (each["city"].str.isNotEmpty()) each["country"].str else "", few(each["apps"].list.map { it["title"].str })).filter { it.isNotEmpty() }.joinToString(" · ")) },
				) { Text(rate(each), color = Theme.colors.muted, style = Theme.text(12.5f)) }
			}
		}
		if (data != null && data["geo"].str == "failed") Label(tr("No location data"))
	}
}
