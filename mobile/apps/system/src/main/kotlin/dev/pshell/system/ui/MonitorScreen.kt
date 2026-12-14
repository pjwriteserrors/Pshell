package dev.pshell.system.ui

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

/** Mockup screen 1: one PC (or the server) live, its alarm on top. */
@Composable
fun MonitorScreen(app: App, nav: Nav) {
	val repo = app.repo
	val pcs by app.core.pcs.collectAsState()
	val selected by repo.selected.collectAsState()
	val stats by repo.stats.collectAsState()
	Screen {
		Head("System") { IconBtn("puzzle") { nav.push(Page.Plugins) } }
		PcChips(pcs, selected, server = true, onSelect = repo::select)
		if (selected == Repo.SERVER) {
			ServerView(app)
			return@Screen
		}
		val pc = repo.pc(pcs)
		when {
			pc == null -> Empty("monitor", "No PC")
			!pc.linked -> Empty(pcIcon(pc), "${pc.name} · ${Repo.offline(pc)}")
			stats[pc.id] == null -> Empty("chart_line", "Waiting for ${pc.name}")
			else -> PcView(stats.getValue(pc.id), nav, pc.on("connections"))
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
			Pill("Tasks") { nav.go(TabId.Tasks) }
		}
	}
	CpuHero(Format.percent(stats.cpu), if (stats.cores > 0) "${stats.cores} cores" else "", stats.cpuHistory, stats.cpu >= 0.9f)
	Row(Modifier.padding(bottom = 10.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		val memory = if (stats.memoryTotal > 0) stats.memoryUsed.toFloat() / stats.memoryTotal else 0f
		Meter(Modifier.weight(1f), "memory", "Memory", Format.kib(stats.memoryUsed), "of ${Format.kib(stats.memoryTotal)}", stats.memoryHistory, if (memory > 0.9f) Theme.colors.amber else Theme.colors.primary)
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
			for (disk in stats.disks) DiskRow(disk.name, disk.usage, "${disk.used} of ${disk.total}")
			stats.battery?.let { DiskRow(if (stats.charging) "Battery ⚡" else "Battery", it / 100f, "$it %", battery = true) }
		}
	}
	if (connections) Card(tight = true) {
		ListRow("lan_connect", "Connections", onClick = { nav.push(Page.Connections) }) { Chevron() }
	}
}

/** One big live chart (the last minute of CPU), the number leading; amber only when it matters. */
@Composable
private fun CpuHero(value: String, cores: String, history: List<Float>, busy: Boolean) {
	val color = if (busy) Theme.colors.amber else Theme.colors.primary
	Hero(Modifier.padding(bottom = 10.dp), accent = color) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Text("CPU", Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(13f, 600))
			if (busy) KitPill("Busy", Tone.Warn, "speedometer") else if (cores.isNotEmpty()) Text(cores, color = Theme.colors.muted, style = Theme.text(12.5f))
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

/** pcore's own numbers (the Pi), every few seconds while shown. */
@Composable
private fun ServerView(app: App) {
	var server by remember { mutableStateOf<Server?>(null) }
	var error by remember { mutableStateOf("") }
	val cpu = remember { mutableStateListOf<Float>() }
	val memory = remember { mutableStateListOf<Float>() }
	LaunchedEffect(Unit) {
		while (true) {
			try {
				val next = app.repo.server()
				server = next
				error = ""
				next?.cpu?.let { cpu += (it / 100).toFloat(); if (cpu.size > 60) cpu.removeAt(0) }
				val total = next?.memTotalMb
				if (next?.memUsedMb != null && total != null && total > 0) {
					memory += (next.memUsedMb / total).toFloat()
					if (memory.size > 60) memory.removeAt(0)
				}
			} catch (failure: Exception) {
				error = app.repo.describe(failure)
			}
			delay(5_000)
		}
	}
	val now = server
	if (now == null) {
		Empty("server", error.ifEmpty { "Asking the server" })
		return
	}
	Row(Modifier.padding(bottom = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		Meter(Modifier.weight(1f), "cpu_64_bit", "CPU", now.cpu?.let { "${it.roundToInt()} %" } ?: "–", now.load?.let { "load %.2f".format(it) } ?: "", cpu, Theme.colors.primary)
		Meter(
			Modifier.weight(1f), "memory", "Memory", now.memUsedMb?.let { Format.bytes((it * 1048576).toLong()) } ?: "–",
			now.memTotalMb?.let { "of ${Format.bytes((it * 1048576).toLong())}" } ?: "", memory, Theme.colors.blue,
		)
	}
	now.temp?.let { Facts(Triple("${it.roundToInt()} °C", "CPU", if (it >= 75) Theme.colors.amber else null)) }
	val used = now.diskUsed
	val total = now.diskTotal
	if (used != null && total != null && total > 0) Card {
		DiskRow("Storage", (used / total).toFloat(), "${Format.bytes(used.toLong())} of ${Format.bytes(total.toLong())}")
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
	fun town(place: kotlinx.serialization.json.JsonElement?) = place["city"].str.ifEmpty { place["country"].str.ifEmpty { "Unknown" } }
	fun few(names: List<String>) = if (names.size > 2) "${names.take(2).joinToString(", ")} +${names.size - 2}" else names.joinToString(", ")
	fun rate(entry: kotlinx.serialization.json.JsonElement?): String {
		val down = entry["down"].long
		val up = entry["up"].long
		return if (down >= 1024 || up >= 1024) (if (down >= up) "↓ " else "↑ ") + Format.bytes(maxOf(down, up)) + "/s" else "${entry["conns"].num?.toInt() ?: 0}"
	}
	Screen {
		PageHead("Connections", nav::pop)
		ChipRow {
			Pill("Apps · ${apps.size}", on = !places) { places = false }
			Pill("Places · ${all.size}", on = places) { places = true }
		}
		when {
			data == null -> Empty("lan_connect", "Loading")
			apps.isEmpty() && all.isEmpty() -> Empty("lan_connect", "No connections")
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
		if (data != null && data["geo"].str == "failed") Label("No location data")
	}
}
