package dev.pshell.smarthome.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.smarthome.App
import dev.pshell.smarthome.data.Plug
import dev.pshell.smarthome.data.Scene
import dev.pshell.smarthome.data.PrinterBrief
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Sub
import kotlin.math.roundToInt

/** Mockup screen 1: power now, the month, scenes, what runs, the devices (not their plugs). */
@Composable
fun HomeScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val home by repo.home.collectAsState()
	val scenes by repo.scenes.collectAsState()
	val provider = home.provider
	Body(onRefresh = { repo.refresh() }) {
		dev.pshell.lib.ui.PageHeader(tr("Home"), actions = listOf(
			dev.pshell.lib.ui.HeaderAction("lightbulb_off_outline") { repo.launch { repo.allLightsOff() } },
			dev.pshell.lib.ui.HeaderAction("cog_outline") { nav.push(Page.Settings) },
		))
		NowHero(app, scenes)
		Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			val now = provider.now
			Figure(if (now >= 1000) "%.1f".format(now / 1000) else "${now.roundToInt()}", tr("now"), Modifier.weight(1f), unit = if (now >= 1000) "kW" else "W")
			Figure(eurosShort(provider.cost), tr("this month"), Modifier.weight(1f), unit = provider.monthly?.let { "/ ${it.roundToInt()}" })
		}
		SceneBar(app, scenes.scenes, scenes.active)
		Running(app, nav)
		Devices(app, nav)
		PrinterRow(app, shell)
	}
}

/** one card of Home's devices: what it is, what it does, its plug and where a tap leads */
private class DeviceItem(
	val key: String, val name: String, val icon: String, val line: String, val active: Boolean,
	val plug: Plug?, val busy: Boolean, val warn: Boolean = false, val open: () -> Unit,
)

/**
 * Only the devices there is something to set or do with (the user): LED
 * strips, the washer, the vacuum, the printer. A tap opens the device's page.
 * Plugs are switched only on the Sockets tab and the Plug page, never here.
 */
@Composable
private fun Devices(app: App, nav: Nav) {
	val repo = app.repo
	val home by repo.home.collectAsState()
	val strips by repo.strips.collectAsState()
	val items = buildList {
		for (node in home.nodes) {
			if (!node.strip && node.ui != "washer" && node.ui != "vacuum") continue
			// a washer or vacuum at work is under Running, once
			if (!node.strip && node.busy) continue
			val strip = strips[node.id]
			val care = node.care
			val line = care.firstOrNull()?.let { if (care.size > 1) "$it · +${care.size - 1}" else it }
				?: nodeState(node, strip) ?: if (node.busy) tr("Running") else ""
			val active = if (node.strip) strip?.on == true else node.busy
			add(DeviceItem(node.id, node.name, deviceIcon(node), line, active, null, node.busy, care.isNotEmpty()) { openNode(nav, node) })
		}
	}
	if (items.isEmpty()) return
	Label(tr("Devices"))
	Grid(items) { item, modifier -> DeviceCard(item, modifier) }
}

@Composable
private fun DeviceCard(item: DeviceItem, modifier: Modifier) {
	val c = Theme.colors
	Column(
		modifier.fillMaxWidth().height(112.dp).clip(RoundedCornerShape(22.dp)).background(c.surface).clickable(onClick = item.open).padding(12.dp),
	) {
		Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
			Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(if (item.active) c.primary.copy(alpha = 0.15f) else c.surface2), contentAlignment = Alignment.Center) {
				Glyph(item.icon, 21f, if (item.active) c.primary else c.muted)
			}
		}
		Spacer(Modifier.weight(1f))
		Text(item.name, color = c.fg, style = Theme.text(14.5f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
		Text(item.line, color = if (item.warn) c.amber else if (item.active) c.muted else c.faint, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
	}
}

/** `.scenes`: the first four scenes, the active one lit; a tap starts one. */
@Composable
fun SceneBar(app: App, scenes: List<Scene>, active: Set<String>) {
	if (scenes.isEmpty()) return
	Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		for (scene in scenes.take(4)) SceneTile(scene.name, scene.icon, scene.id in active, Modifier.weight(1f)) { app.repo.launch { app.repo.applyScene(scene.id) } }
		repeat(4 - scenes.take(4).size) { androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) }
	}
}

/** `Running`: the washer, the vacuum while they work. */
@Composable
private fun Running(app: App, nav: Nav) {
	val repo = app.repo
	val home by repo.home.collectAsState()
	val washers = home.washers.filter { it.busy }
	val vacuums = home.vacuums.filter { it.busy }
	if (washers.isEmpty() && vacuums.isEmpty()) return
	Label(tr("Running"))
	for (washer in washers) {
		val head = washer.head
		RunRow("washing_machine", washer.name, head["state"].str.takeIf { head["unit"].str == "min" }?.let { "$it min" } ?: "",
			head["name"].str.ifEmpty { tr("Running") }, null) { nav.push(Page.Washer(washer.id)) }
	}
	for (vacuum in vacuums) RunRow("robot_vacuum", vacuum.name, "", vacuum.head["state"].str.replaceFirstChar(Char::uppercase).ifEmpty { tr("Cleaning") }, null) { nav.push(Page.Vacuum(vacuum.id)) }
}

/** The printer: one row, it lives in the Printer app. */
@Composable
private fun PrinterRow(app: App, shell: Shell) {
	val printer by app.repo.printer.collectAsState()
	val p = printer ?: return
	Card(tight = true) {
		ListRow("printer_3d", tr("Printer"), subtitle = { Sub(printerLine(p)) }, onClick = { shell.openPrinter() }) {
			Text(tr("Printer ›"), color = Theme.colors.primary, style = Theme.text(12.5f, 650))
		}
	}
}

/** `Printing · 63 %`, `Ready`, `Offline`, `Not set up` */
fun printerLine(p: PrinterBrief): String = when {
	p.printing -> tr("Printing · %d %%", (p.progress * 100).roundToInt())
	p.online -> tr("Ready")
	!p.configured -> tr("Not set up")
	else -> tr("Offline")
}

fun duration(seconds: Int): String {
	if (seconds <= 0) return ""
	val minutes = (seconds + 59) / 60
	return if (minutes >= 60) "${minutes / 60} h %02d".format(minutes % 60) else "$minutes min"
}

/**
 * "Now": which scene is on, why (the series, the game, sunset, the time)
 * and whether it goes back afterwards – why the light is like this.
 */
@Composable
private fun NowHero(app: App, scenes: dev.pshell.smarthome.data.Scenes) {
	val repo = app.repo
	val active = scenes.scenes.filter { it.id in scenes.active }
	if (active.isEmpty()) return
	val version by repo.series.version.collectAsState()
	val gamesVersion by repo.games.version.collectAsState()
	val names = remember(version, gamesVersion) {
		(dev.pshell.smarthome.data.Libraries.series(repo.series.all()) + dev.pshell.smarthome.data.Libraries.games(repo.games.all())).associate { it.key to it.name } + ("live" to tr("Live streams"))
	}
	val scene = active.first()
	val w = scene.whenever
	val why = when {
		w.series.isNotEmpty() -> w.series.mapNotNull(names::get).take(2).joinToString(", ").ifEmpty { tr("A series") }
		w.anySeries -> tr("A series")
		w.games.isNotEmpty() -> w.games.mapNotNull(names::get).take(2).joinToString(", ").ifEmpty { tr("A game") }
		w.anyGame -> tr("A game")
		w.sunset -> tr("Sunset")
		w.timed -> "${w.from} – ${w.to}"
		else -> tr("Started by hand")
	}
	val whyIcon = when {
		w.series.isNotEmpty() || w.anySeries -> "play_circle_outline"
		w.games.isNotEmpty() || w.anyGame -> "gamepad_variant"
		w.sunset -> "weather_sunset_down"
		w.timed -> "clock_outline"
		else -> "gesture_tap"
	}
	dev.pshell.lib.ui.Hero(Modifier.padding(bottom = 12.dp)) {
		dev.pshell.lib.ui.Kicker(tr("Now"))
		Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
			Box(Modifier.size(56.dp).clip(dev.pshell.lib.ui.CookieShape).background(Theme.colors.primary), contentAlignment = Alignment.Center) {
				Glyph(scene.icon, 26f, Theme.colors.onPrimary)
			}
			Column(Modifier.weight(1f)) {
				Text(scene.name + if (active.size > 1) " +${active.size - 1}" else "", color = Theme.colors.fg, style = Theme.text(22f, 750, (-0.5).sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
				Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
					Glyph(whyIcon, 15f, Theme.colors.muted)
					Text(why, color = Theme.colors.muted, style = Theme.text(13f), maxLines = 1, overflow = TextOverflow.Ellipsis)
				}
			}
		}
		if (scene.back) dev.pshell.lib.ui.KitPill(tr("Goes back afterwards"), dev.pshell.lib.ui.Tone.Accent, "restore", Modifier.padding(top = 12.dp))
	}
}
