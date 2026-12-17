package dev.pshell.smarthome.ui

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
import androidx.compose.foundation.Canvas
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Chevron
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Gap
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Sub
import dev.pshell.lib.ui.Theme
import dev.pshell.smarthome.App
import dev.pshell.smarthome.data.Home
import dev.pshell.smarthome.data.Node
import dev.pshell.smarthome.data.Plug
import dev.pshell.smarthome.data.jsonOf
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import dev.pshell.lib.ui.BackHeader
import dev.pshell.lib.ui.ConfirmSheet
import dev.pshell.lib.ui.EmptyState
import dev.pshell.lib.ui.HeaderAction
import dev.pshell.lib.ui.PageHeader
import kotlin.math.roundToInt

// ── Energy ────────────────────────────────────────────────────────────────

/** Mockup screen 7: the month, 30 days, each plug with what hangs on it. */
@Composable
fun EnergyScreen(app: App, nav: Nav) {
	val repo = app.repo
	val home by repo.home.collectAsState()
	val strips by repo.strips.collectAsState()
	val p = home.provider
	Body(onRefresh = { repo.refresh() }) {
		PageHeader(tr("Energy"))
		Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			val month = LocalDate.now().month.getDisplayName(java.time.format.TextStyle.FULL, Lang.locale)
			if (p.price != null) Figure(eurosShort(p.cost), tr("%1\$s · forecast %2\$s", month, eurosShort(p.forecastCost)), Modifier.weight(1f))
			else Figure(kwh(p.month), tr("%1\$s · forecast %2\$s", month, p.forecast?.let(::kwh) ?: "–"), Modifier.weight(1f))
			Figure(eurosShort(p.monthly), tr("monthly payment"), Modifier.weight(1f))
		}
		Card {
			Chart30(p.days.map { it.second })
			Row(Modifier.fillMaxWidth()) {
				val first = p.days.firstOrNull()?.first?.let { runCatching { LocalDate.parse(it).format(DateTimeFormatter.ofPattern(tr("MMM d"), Lang.locale)) }.getOrNull() } ?: ""
				Text(first, Modifier.weight(1f), color = Theme.colors.faint, style = Theme.text(10.5f))
				Text(tr("Today · %.1f kWh", p.today), color = Theme.colors.faint, style = Theme.text(10.5f))
			}
		}
		if (home.plugs.isNotEmpty()) Label(tr("This month by plug"))
		for (plug in home.plugs.sortedByDescending { p.plugs[it.id] ?: 0.0 }) {
			val used = p.plugs[plug.id] ?: 0.0
			Socket(app, home, plug, listOfNotNull(kwh(used), p.costOf(used)?.let { "%.2f €".format(it) }).joinToString(" · "), strips, onClick = { nav.push(Page.Plug(plug.id)) }) {
				Text(watts(plug.watts), color = Theme.colors.fg, style = Theme.text(14f, 700))
			}
		}
	}
}

/** `.chart30`: the last 30 days as bars, today in amber */
@Composable
private fun Chart30(days: List<Double>) {
	val bar = Theme.colors.primary
	val today = Theme.colors.amber
	val top = (days.maxOrNull() ?: 0.0).coerceAtLeast(0.1)
	Canvas(Modifier.fillMaxWidth().height(110.dp).padding(top = 4.dp, bottom = 6.dp)) {
		if (days.isEmpty()) return@Canvas
		val gap = 3.dp.toPx()
		val width = (size.width - gap * (days.size - 1)) / days.size
		days.forEachIndexed { index, value ->
			val height = (value / top * size.height).toFloat().coerceAtLeast(2f)
			val last = index == days.lastIndex
			drawRoundRect(if (last) today else bar.copy(alpha = 0.8f), Offset(index * (width + gap), size.height - height), Size(width, height), roundRect(3.dp.toPx()))
		}
	}
}

@Composable
internal fun ProviderDialog(app: App, home: Home, onDismiss: () -> Unit) {
	val p = home.provider
	var monthly by remember { mutableStateOf(p.monthly?.let { "%.2f".format(Locale.ROOT, it) } ?: "") }
	var price by remember { mutableStateOf(p.price?.let { "%.2f".format(Locale.ROOT, it) } ?: "") }
	var base by remember { mutableStateOf(p.base?.let { "%.2f".format(Locale.ROOT, it) } ?: "") }
	dev.pshell.lib.ui.ConfirmSheet(tr("Electricity"), tr("Save"), {
		onDismiss()
		fun number(text: String): Any? = text.replace(',', '.').trim().toDoubleOrNull()
		app.repo.launch { app.repo.act { app.repo.call("PATCH", "/api/smarthome/provider", jsonOf("monthly" to number(monthly), "price" to number(price), "base" to number(base))) }; app.repo.refresh() }
	}, onDismiss) {
		Field(monthly, { monthly = it }, tr("Monthly payment (€)"), keyboard = KeyboardType.Decimal)
		Field(price, { price = it }, tr("Price (ct/kWh)"), keyboard = KeyboardType.Decimal)
		Field(base, { base = it }, tr("Base fee (€/month)"), keyboard = KeyboardType.Decimal)
	}
}

/** `.sock`: a plug and, below it, what hangs on it (`.kids`) */
@Composable
private fun Socket(
	app: App, home: Home, plug: Plug, line: String, strips: Map<String, dev.pshell.smarthome.data.StripState>,
	onKid: ((Node) -> Unit)? = null, onClick: () -> Unit, end: @Composable () -> Unit,
) {
	val on = plug.online && plug.on != false
	Column(Modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface).padding(horizontal = 12.dp, vertical = 10.dp)) {
		Row(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(if (on) Theme.colors.amber.copy(alpha = 0.15f) else Theme.colors.surface2), contentAlignment = Alignment.Center) {
				Glyph("power_socket_eu", 19f, if (on) Theme.colors.amber else Theme.colors.fg)
			}
			Column(Modifier.weight(1f)) {
				Text(plug.name, color = Theme.colors.fg, style = Theme.text(14.5f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
				Text(line, color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1)
			}
			end()
		}
		val kids = home.on(plug.id)
		if (kids.isNotEmpty()) Row(Modifier.padding(start = 18.dp, top = 8.dp, bottom = 2.dp)) {
			Box(Modifier.width(2.dp).height((26 * kids.size).dp).background(Theme.colors.line))
			Column(Modifier.padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
				for (node in kids) Kid(deviceIcon(node), node.name, nodeState(node, strips[node.id]), onKid?.let { { it(node) } })
			}
		}
		// the plug's schedule right on the card; a tap edits it on the plug's page
		val rules = scheduleChips(plug.schedule)
		if (rules.isNotEmpty()) Row(Modifier.padding(top = 10.dp).clickable(onClick = onClick), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			for ((icon, text) in rules) dev.pshell.lib.ui.KitPill(text, dev.pshell.lib.ui.Tone.Neutral, icon)
		}
	}
}

/** "Off after 2 h", "Off at 23:00", "Above 2000 W" */
internal fun scheduleChips(schedule: dev.pshell.smarthome.data.Schedule): List<Pair<String, String>> = buildList {
	schedule.offAfter?.takeIf { it > 0 }?.let { minutes ->
		add("timer_outline" to tr("Off after %s", if (minutes >= 60 && minutes % 60 == 0) "${minutes / 60} h" else "$minutes min"))
	}
	schedule.offAt?.takeIf { it.isNotBlank() }?.let { add("clock_outline" to tr("Off at %s", it)) }
	schedule.alertAbove?.takeIf { it > 0 }?.let { add("alert_outline" to tr("Above %d W", it.toInt())) }
}

@Composable
private fun Kid(icon: String, name: String, state: String?, onClick: (() -> Unit)?) {
	Row(
		Modifier.fillMaxWidth().height(20.dp).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		Glyph(icon, 17f, Theme.colors.muted)
		Text(name, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(13f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		if (state != null) Text(state, color = Theme.colors.muted, style = Theme.text(12f))
	}
}

internal fun openNode(nav: Nav, node: Node) {
	when {
		node.strip -> nav.push(Page.Strip(node.id))
		node.ui == "washer" -> nav.push(Page.Washer(node.id))
		node.ui == "vacuum" -> nav.push(Page.Vacuum(node.id))
	}
}

// ── Sockets ───────────────────────────────────────────────────────────────

/** Mockup screen 8: by plug, then what hangs on none; search the network, add. */
@Composable
fun DevicesScreen(app: App, nav: Nav) {
	val repo = app.repo
	val home by repo.home.collectAsState()
	val strips by repo.strips.collectAsState()
	var askOff by remember { mutableStateOf<Plug?>(null) }
	var scanning by remember { mutableStateOf(false) }
	var adding by remember { mutableStateOf(false) }
	Body(onRefresh = { repo.refresh() }) {
		PageHeader(tr("Sockets"), actions = listOf(HeaderAction("radar") { scanning = true }, HeaderAction("plus") { adding = true }))
		for (plug in home.plugs) {
			val on = plug.online && plug.on != false
			Socket(app, home, plug, if (!plug.online) tr("Offline") else if (on) watts(plug.reading?.power) else tr("Off"), strips, onKid = { openNode(nav, it) }, onClick = { nav.push(Page.Plug(plug.id)) }) {
				// cutting a plug with something on it asks first (PCs, network, printer)
				if (plug.online) Switch(on, 0.85f) { if (on && home.on(plug.id).isNotEmpty()) askOff = plug else repo.togglePlug(plug.id) }
			}
		}
		val loose = home.loose
		if (loose.isNotEmpty()) {
			Label(tr("Not on a plug"))
			Card(tight = true) {
				for (node in loose) ListRow(deviceIcon(node), node.name, subtitle = { nodeState(node, strips[node.id])?.let { Sub(it) } }, onClick = { openNode(nav, node) }) { Chevron() }
			}
		}
		if (home.loaded && home.plugs.isEmpty() && loose.isEmpty()) EmptyState("power_socket_eu", tr("No devices"))
	}
	askOff?.let { plug ->
		ConfirmSheet(tr("Turn off %s?", plug.name), tr("Turn off"), onConfirm = { askOff = null; repo.togglePlug(plug.id) }, onDismiss = { askOff = null }) {
			androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
				for (node in home.on(plug.id)) dev.pshell.lib.ui.KitPill(node.name, dev.pshell.lib.ui.Tone.Warn, "power")
			}
		}
	}
	if (scanning) ScanSheet(app) { scanning = false }
	if (adding) AddDeviceSheet(app, null) { adding = false }
}

@Composable
private fun ScanSheet(app: App, onDismiss: () -> Unit) {
	val repo = app.repo
	var found by remember { mutableStateOf<List<JsonElement>?>(null) }
	var naming by remember { mutableStateOf<JsonElement?>(null) }
	val scope = rememberCoroutineScope()
	androidx.compose.runtime.LaunchedEffect(Unit) { found = repo.scan()?.get("found").list }
	dev.pshell.lib.ui.KitSheet(onDismiss, tr("Search the network")) {
		val list = found
		when {
			list == null -> Quiet(tr("Searching"))
			list.isEmpty() -> Quiet(tr("Nothing found"))
			else -> for (item in list) {
				val wled = item["kind"].str == "wled"
				val known = item["known"].str.isNotEmpty()
				ListRow(if (wled) "led_strip_variant" else "power_socket_eu", item["name"].str.ifEmpty { item["host"].str },
					subtitle = { Sub(listOf(if (wled) tr("LED strip") else tr("Plug"), item["host"].str).joinToString(" · ")) },
					onClick = if (known || item["locked"].bool) null else ({ naming = item })) {
					if (known) Glyph("check", 20f, Theme.colors.green)
					else if (item["locked"].bool) Glyph("lock_outline", 20f, Theme.colors.muted)
					else Glyph("plus", 20f, Theme.colors.primary)
				}
			}
		}
	}
	naming?.let { item ->
		var name by remember(item) { mutableStateOf(item["name"].str) }
		dev.pshell.lib.ui.ConfirmSheet(tr("Add"), tr("Add"), {
			naming = null
			scope.launch { if (repo.addFound(item, name.trim())) found = repo.scan()?.get("found").list }
		}, { naming = null }) { Field(name, { name = it }, tr("Name")) }
	}
}

/** a device onto a plug ([plug] null: onto none): of Home Assistant, or an own one by name */
@Composable
internal fun AddDeviceSheet(app: App, plug: String?, onDismiss: () -> Unit) {
	val repo = app.repo
	val home by repo.home.collectAsState()
	var devices by remember { mutableStateOf<List<JsonElement>?>(null) }
	var own by remember { mutableStateOf("") }
	val scope = rememberCoroutineScope()
	androidx.compose.runtime.LaunchedEffect(Unit) { devices = if (home.haConnected) repo.haDevices() else emptyList() }
	dev.pshell.lib.ui.KitSheet(onDismiss, tr("Add device")) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Field(own, { own = it }, tr("Own device"), Modifier.weight(1f))
			Btn(tr("Add"), { scope.launch { if (repo.hang(plug, name = own.trim())) onDismiss() } }, enabled = own.isNotBlank(), height = 44.dp)
		}
		Gap(8.dp)
		// devices already on the board move onto this plug
		if (plug != null) for (node in home.nodes.filter { it.socket != plug }) {
			ListRow(deviceIcon(node), node.name, subtitle = { Sub(home.plug(node.socket)?.name ?: tr("Not on a plug")) }, onClick = { scope.launch { if (repo.hang(plug, node = node.id)) onDismiss() } })
		}
		for (device in devices.orEmpty().filter { !it["added"].bool }) {
			ListRow(device["icon"].str.ifEmpty { "devices" }, device["name"].str, subtitle = { Sub(listOf(device["manufacturer"].str, device["model"].str).filter { it.isNotEmpty() }.joinToString(" · ")) },
				onClick = { scope.launch { if (repo.hang(plug, haDevice = device["id"].str)) onDismiss() } })
		}
	}
}

// ── a plug ────────────────────────────────────────────────────────────────

/** Mockup screen 9: live, the days, what hangs on it, its schedule, calibrating. */
@Composable
fun PlugScreen(app: App, nav: Nav, id: String) {
	val repo = app.repo
	val home by repo.home.collectAsState()
	val strips by repo.strips.collectAsState()
	val plug = home.plug(id) ?: run { Body { BackHeader(tr("Plug"), nav::pop); EmptyState("power_socket_eu", tr("Gone")) }; return }
	val reading = plug.reading
	var askOff by remember { mutableStateOf(false) }
	if (askOff) ConfirmSheet(tr("Turn off %s?", plug.name), tr("Turn off"), onConfirm = { askOff = false; repo.togglePlug(id) }, onDismiss = { askOff = false }) {
		androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
			for (node in home.on(id)) dev.pshell.lib.ui.KitPill(node.name, dev.pshell.lib.ui.Tone.Warn, "power")
		}
	}
	var adding by remember { mutableStateOf(false) }
	var edit by remember { mutableStateOf<String?>(null) }
	val scope = rememberCoroutineScope()
	val s = plug.schedule
	Body(onRefresh = { repo.refresh() }) {
		PageHead(plug.name, nav::pop) { if (plug.online) Switch(plug.on == true) { if (plug.on == true && home.on(id).isNotEmpty()) askOff = true else repo.togglePlug(id) } }
		Column(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
			Row(verticalAlignment = Alignment.Bottom) {
				Text("${(reading?.power ?: 0.0).roundToInt()}", color = Theme.colors.fg, style = Theme.text(54f, 700, (-2).sp()))
				Text(" W", Modifier.padding(bottom = 10.dp), color = Theme.colors.muted, style = Theme.text(18f, 600))
			}
			Text(if (!plug.online) tr("Offline") else "${(reading?.voltage ?: 0.0).roundToInt()} V · ${"%.2f".format(reading?.current ?: 0.0)} A", color = Theme.colors.muted, style = Theme.text(12.5f))
		}
		Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			for ((value, caption) in listOf(reading?.today to "today", reading?.yesterday to "yesterday", home.provider.plugs[id] to "month")) {
				Figure(value?.let(::kwh) ?: "–", caption, Modifier.weight(1f), size = 16f, radius = 16.dp, padding = 10.dp)
			}
		}
		Label(tr("On this plug"))
		Mini {
			val kids = home.on(id)
			kids.forEachIndexed { index, node ->
				MiniRow(node.name, nodeState(node, strips[node.id]), icon = deviceIcon(node), first = index == 0, onClick = { openNode(nav, node) })
			}
			MiniRow(tr("Add device"), icon = "plus", first = kids.isEmpty(), muted = true, onClick = { adding = true })
		}
		Label(tr("Schedule"))
		Mini {
			MiniRow(tr("Off after"), s.offAfter?.let(::minutes), icon = "timer_outline", first = true, onClick = { edit = "off_after" }) {
				Switch(s.offAfter != null, 0.75f) { on -> scope.launch { repo.setSchedule(id, jsonOf("off_after" to if (on) 120 else null)) } }
			}
			MiniRow(tr("Off at"), s.offAt, icon = "clock_outline", onClick = { edit = "off_at" }) {
				Switch(s.offAt != null, 0.75f) { on -> scope.launch { repo.setSchedule(id, jsonOf("off_at" to if (on) "01:00" else null)) } }
			}
			MiniRow(tr("Tell me above"), s.alertAbove?.let { watts(it) }, icon = "alert_outline", onClick = { edit = "alert_above" }) {
				Switch(s.alertAbove != null, 0.75f) { on -> scope.launch { repo.setSchedule(id, jsonOf("alert_above" to if (on) ((reading?.power ?: 200.0) * 1.5).roundToInt().coerceIn(50, 4000) else null)) } }
			}
		}
		Grp(tr("Plug"))
		Mini {
			MiniRow(tr("Calibrate"), plug.calibrated?.let { Instant.ofEpochSecond(it.toLong()).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern(tr("MMM d"), Lang.locale)) } ?: "–", first = true, onClick = { edit = "calibrate" })
			MiniRow(tr("Name"), plug.name, onClick = { edit = "name" })
			MiniRow(tr("Address"), plug.host, onClick = { edit = "host" })
		}
	}
	if (adding) AddDeviceSheet(app, id) { adding = false }
	edit?.let { key ->
		val title = mapOf("off_after" to tr("Off after (minutes)"), "off_at" to tr("Off at (HH:MM)"), "alert_above" to tr("Tell me above (W)"), "calibrate" to tr("Calibrate"), "name" to tr("Name"), "host" to tr("Address"))[key] ?: key
		val current = when (key) {
			"off_after" -> s.offAfter?.toString() ?: "120"
			"off_at" -> s.offAt ?: "01:00"
			"alert_above" -> s.alertAbove?.roundToInt()?.toString() ?: ""
			"name" -> plug.name
			"host" -> plug.host
			else -> ""
		}
		var text by remember(key) { mutableStateOf(current) }
		var power by remember(key) { mutableStateOf("") }
		dev.pshell.lib.ui.Ask(title, tr("Save"), {
			edit = null
			scope.launch {
				when (key) {
					"off_after" -> text.trim().toIntOrNull()?.let { repo.setSchedule(id, jsonOf(key to it)) }
					"alert_above" -> text.trim().toIntOrNull()?.let { repo.setSchedule(id, jsonOf(key to it)) }
					"off_at" -> repo.setSchedule(id, jsonOf(key to text.trim()))
					"name", "host" -> repo.changePlug(id, jsonOf(key to text.trim()))
					"calibrate" -> {
						val volts = text.replace(',', '.').toDoubleOrNull()
						val watts = power.replace(',', '.').toDoubleOrNull()
						if (volts != null || watts != null) repo.calibrate(id, jsonOf("voltage" to volts, "power" to watts))
					}
				}
			}
		}, { edit = null }, dismiss = if (key == "calibrate" && plug.calibrated != null) tr("Undo") else tr("Cancel"),
			onDismissButton = if (key == "calibrate" && plug.calibrated != null) ({ edit = null; scope.launch { repo.calibrate(id, jsonOf("reset" to true)) } }) else null) {
			if (key == "calibrate") {
				Field(text, { text = it }, tr("Voltage now (V)"), keyboard = KeyboardType.Decimal)
				Field(power, { power = it }, tr("Load (W)"), keyboard = KeyboardType.Decimal)
			} else Field(text, { text = it }, title, keyboard = if (key in setOf("name", "host", "off_at")) KeyboardType.Text else KeyboardType.Number)
		}
	}
}

private fun Int.sp() = androidx.compose.ui.unit.TextUnit(this.toFloat(), androidx.compose.ui.unit.TextUnitType.Sp)

fun minutes(value: Int): String = when {
	value % 60 == 0 -> "${value / 60} h"
	value > 60 -> "${value / 60} h ${value % 60} min"
	else -> "$value min"
}
