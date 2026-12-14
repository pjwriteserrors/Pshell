package dev.pshell.health.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.health.App
import dev.pshell.health.data.Format
import dev.pshell.health.watch.Link
import dev.pshell.health.watch.Listener
import dev.pshell.health.watch.WatchService
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import dev.pshell.zepp.Alarm
import dev.pshell.zepp.Catalog
import dev.pshell.zepp.Entry
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/** the link is wanted while a Watch screen is up: opened when the service does not hold it */
@Composable
private fun HoldLink(app: App) {
	val context = LocalContext.current
	DisposableEffect(Unit) {
		Link.hold()
		if (!Link.connected && app.prefs.address.value.isNotEmpty() && context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED)
			Link.open(context, app.prefs.address.value, app.prefs.keyBytes())
		onDispose { Link.release() }
	}
}

private fun linkText(link: String, detail: String) = when (link) {
	"connecting" -> "Connecting"
	"gatt", "handshake" -> "Authenticating"
	"ready" -> "Connected"
	"nokey" -> "No auth key"
	"wrongkey" -> "The watch refused the key"
	"failed" -> "Failed: $detail"
	"gone" -> "Away"
	else -> "Not connected"
}

/** mockup screen 7: the watch, its buttons, the alarms, keep connected */
@Composable
fun WatchScreen(app: App, shell: Shell, nav: Nav) {
	val context = LocalContext.current
	val state by Link.flow.collectAsState()
	val address by app.prefs.address.flow.collectAsState()
	val keep by app.prefs.keep.flow.collectAsState()
	val version by app.repo.version.collectAsState()
	if (address.isNotEmpty()) HoldLink(app)
	val ready = state.link == "ready"
	Box(Modifier.fillMaxSize()) {
		Screen {
			WatchHead(nav) { IconBtn("cog_outline") { nav.push(Page.Setup) } }
			if (address.isEmpty()) {
				Empty("watch", "No watch chosen") { Button("Choose the watch", "bluetooth_connect") { nav.push(Page.Setup) } }
				return@Screen
			}
			val synced = remember(version, state.fetchedAt) { app.repo.store.days.values.maxOfOrNull { it.optLong("at") } ?: 0L }
			Row(
				Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).clickable { nav.push(Page.Setup) }.padding(16.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
			) {
				Box(Modifier.size(62.dp).clip(CircleShape).background(Color(0xFF1B1B1B)).border(3.dp, Theme.colors.surface3, CircleShape), contentAlignment = Alignment.Center) {
					var now by remember { mutableStateOf(System.currentTimeMillis()) }
					LaunchedEffect(Unit) { while (true) { delay(20_000); now = System.currentTimeMillis() } }
					Text(Format.clock(now / 1000), color = Color.White, style = Theme.text(15f, 700))
				}
				Column(Modifier.weight(1f)) {
					Text(state.name.ifEmpty { "Watch" }, color = Theme.colors.fg, style = Theme.text(16f, 700))
					Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
						Dot(ready)
						Text(listOfNotNull(
							linkText(state.link, state.detail),
							state.battery?.takeIf { ready }?.let { "$it %" + if (state.charging) " charging" else "" },
							when {
								state.fetching -> "fetching"
								synced > 0 -> "synced ${Format.clock(synced)}"
								else -> null
							},
						).joinToString(" · "), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 2)
					}
				}
			}
			Row(Modifier.padding(bottom = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Quick(Modifier.weight(1f), if (state.fetching) "sync" else "refresh", "Fetch", ready) { Link.fetchNow() }
				Quick(Modifier.weight(1f), "map_marker_radius_outline", if (state.finding) "Stop" else "Find", ready) { Link.zepp?.find(!state.finding) }
				Quick(Modifier.weight(1f), "watch_variant", "Faces", ready) { nav.push(Page.Faces) }
				Quick(Modifier.weight(1f), "bell_outline", "Notify", true) { nav.push(Page.Notify) }
			}
			if (ready) {
				Label("Alarms")
				Panel(tight = true) {
					if (state.alarms.isEmpty()) Muted("No alarm", Modifier.padding(8.dp))
					for (a in state.alarms) Row(
						Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { nav.alarm(a) }.padding(horizontal = 6.dp, vertical = 9.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						Column(Modifier.weight(1f)) {
							Text("%02d:%02d".format(a.hour, a.minute), color = if (a.enabled) Theme.colors.fg else Theme.colors.muted, style = Theme.text(19f, 700, (-0.3).sp))
							Text(Format.days(a.repeat) + if (a.smart) " · smart wake ${a.window} min" else "", color = Theme.colors.muted, style = Theme.text(12f))
						}
						Switch(a.enabled) { Link.zepp?.setAlarm(a.copy(enabled = it)) }
					}
				}
			}
			Panel(tight = true) {
				Line("bluetooth_connect", "Keep connected") {
					Switch(keep) { on ->
						app.prefs.keep.value = on
						if (on) {
							shell.ask(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS, Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.ACCESS_COARSE_LOCATION)
							WatchService.start(context)
						}
					}
				}
				if (ready) Line("tune_variant", "Watch settings", onClick = { nav.push(Page.Settings) }) { Glyph("chevron_right", 20f, Theme.colors.faint) }
			}
		}
		if (ready && state.alarms.size < 10) Row(
			Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 18.dp).height(56.dp).clip(RoundedCornerShape(20.dp)).background(Theme.colors.primary)
				.clickable {
					val pos = (0..9).first { p -> state.alarms.none { it.position == p } }
					nav.alarm(Alarm(pos, true, false, 7, 0, 0x1f))
				}.padding(horizontal = 20.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			Glyph("plus", 22f, Theme.colors.onPrimary)
			Text("Alarm", color = Theme.colors.onPrimary, style = Theme.text(14.5f, 600))
		}
	}
}

/** `.wbtn` */
@Composable
private fun Quick(modifier: Modifier, icon: String, text: String, enabled: Boolean, onClick: () -> Unit) {
	Column(modifier.clickable(enabled = enabled, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
		Box(Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface3.copy(alpha = if (enabled) 1f else 0.5f)), contentAlignment = Alignment.Center) {
			Glyph(icon, 21f, if (enabled) Theme.colors.fg else Theme.colors.faint)
		}
		Text(text, color = Theme.colors.muted, style = Theme.text(11.5f))
	}
}

/** mockup screen 8: the time, the days, smart wake */
@Composable
fun AlarmSheet(app: App, nav: Nav, alarm: Alarm) {
	val context = LocalContext.current
	var hour by remember { mutableIntStateOf(alarm.hour) }
	var minute by remember { mutableIntStateOf(alarm.minute) }
	var days by remember { mutableIntStateOf(alarm.repeat) }
	var window by remember { mutableIntStateOf(if (alarm.smart) alarm.window else 0) }
	val exists = Link.flow.value.alarms.any { it.position == alarm.position }
	Text(
		"%02d:%02d".format(hour, minute),
		Modifier.fillMaxWidth().clickable {
			android.app.TimePickerDialog(context, { _, h, m -> hour = h; minute = m }, hour, minute, true).show()
		}.padding(vertical = 6.dp),
		color = Theme.colors.fg, style = Theme.text(54f, 300, (-2).sp), textAlign = TextAlign.Center,
	)
	Row(Modifier.padding(vertical = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		for ((i, d) in listOf("M", "T", "W", "T", "F", "S", "S").withIndex()) {
			val on = days and (1 shl i) != 0
			Box(
				Modifier.weight(1f).height(40.dp).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2).clickable { days = days xor (1 shl i) },
				contentAlignment = Alignment.Center,
			) { Text(d, color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(14f, if (on) 700 else 400)) }
		}
	}
	SheetLabel("Smart wake")
	Chips(bottom = 16) {
		for (w in listOf(0, 10, 20, 30, 40, 50)) Pill(if (w == 0) "Off" else "$w min", on = w == window) { window = w }
	}
	Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Button("Delete", modifier = Modifier.weight(1f), kind = "tonal") {
			if (exists) Link.zepp?.deleteAlarm(alarm.position)
			nav.sheet = null
		}
		Button("Save", modifier = Modifier.weight(2f)) {
			Link.zepp?.setAlarm(alarm.copy(enabled = true, hour = hour, minute = minute, repeat = days, smart = window > 0, window = window))
			nav.sheet = null
		}
	}
}

/** The watch: which one, its key, the link. */
@Composable
fun SetupPage(app: App, shell: Shell, nav: Nav) {
	val context = LocalContext.current
	val state by Link.flow.collectAsState()
	val address by app.prefs.address.flow.collectAsState()
	var key by remember { mutableStateOf(app.prefs.key.value) }
	var allowed by remember { mutableStateOf(context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) }
	LaunchedEffect(Unit) {
		while (!allowed) {
			delay(1000)
			allowed = context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
		}
	}
	Screen {
		Head("Watch", back = nav::pop)
		if (!allowed) {
			Empty("bluetooth", "Bluetooth is not allowed") { Button("Allow", "bluetooth") { shell.ask(Manifest.permission.BLUETOOTH_CONNECT) } }
			return@Screen
		}
		val watches = remember(allowed) { Link.bonded(context) }
		Label("Paired with this phone")
		Panel(tight = true) {
			if (watches.isEmpty()) Muted("No Amazfit watch is paired with this phone", Modifier.padding(8.dp))
			for (w in watches) Line("watch", w.name ?: w.address, w.address, onClick = {
				app.prefs.address.value = w.address
				Link.open(context, w.address, app.prefs.keyBytes())
			}) { if (w.address == address) Glyph("check", 20f, Theme.colors.primary) }
		}
		Label("Auth key")
		Field(key, { key = it }, "32 hex digits", icon = "key", mono = true, onDone = { app.prefs.key.value = key.trim() })
		Row(Modifier.padding(top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			val open = state.link !in listOf("idle", "gone", "failed", "wrongkey")
			Button(if (open) "Disconnect" else "Connect", if (open) "bluetooth_off" else "bluetooth_connect", height = 44) {
				if (open) Link.close()
				else {
					app.prefs.key.value = key.trim()
					Link.open(context, address, app.prefs.keyBytes())
				}
			}
			Muted(linkText(state.link, state.detail))
		}
		Panel(tight = true) {
			Line("database_import", "Import from Gadgetbridge", onClick = { shell.pickFile { app.repo.importGadgetbridge(it) } }) { Glyph("chevron_right", 20f, Theme.colors.faint) }
		}
		if (state.link == "ready") Panel(tight = true) {
			Line("battery", "${state.battery ?: "–"} %" + if (state.charging) " · charging" else "", listOfNotNull(state.info["firmware"]?.let { "Firmware $it" }, state.info["serial"]).joinToString(" · "))
		}
	}
}

/** The watch faces on the watch: a tap wears one. */
@Composable
fun FacesPage(app: App, nav: Nav) {
	HoldLink(app)
	val state by Link.flow.collectAsState()
	val context = LocalContext.current
	val catalog = remember { Link.catalog(context) }
	Screen {
		Head("Faces", back = nav::pop)
		if (state.faces.isEmpty()) Empty("watch_variant", if (state.link == "ready") "The watch lists no face" else linkText(state.link, state.detail))
		else Panel(tight = true) {
			for (f in state.faces) Line("watch_variant", catalog.faces[f] ?: f, onClick = { Link.zepp?.setFace(f) }) { if (f == state.face) Glyph("check", 20f, Theme.colors.primary) }
		}
	}
}

/** What goes to the watch: the phone's notifications, the PCs', calls, music, weather, find; apps kept off. */
@Composable
fun NotifyPage(app: App, shell: Shell, nav: Nav) {
	val context = LocalContext.current
	val prefs = app.prefs
	val muted by prefs.muted.flow.collectAsState()
	val seen by prefs.seen.flow.collectAsState()
	var listening by remember { mutableStateOf(Listener.enabled(context)) }
	LaunchedEffect(Unit) {
		while (true) {
			delay(1500)
			listening = Listener.enabled(context)
		}
	}
	Screen {
		Head("Notify", back = nav::pop)
		if (!listening) Panel(onClick = shell::listenerSettings) {
			Line("bell_alert_outline", "Allow reading notifications") { Glyph("chevron_right", 20f, Theme.colors.faint) }
		}
		Panel(tight = true) {
			for ((flag, icon, title) in listOf(
				Triple(prefs.notifyPhone, "cellphone", "Phone notifications"),
				Triple(prefs.notifyPc, "monitor", "PC notifications"),
				Triple(prefs.calls, "phone", "Calls"),
				Triple(prefs.music, "music", "Music"),
				Triple(prefs.weather, "weather_partly_cloudy", "Weather"),
				Triple(prefs.find, "cellphone_sound", "Find my phone"),
				Triple(prefs.fetch, "heart_pulse", "Health data"),
			)) {
				val on by flag.flow.collectAsState()
				Line(icon, title) { Switch(on) { flag.value = it } }
			}
		}
		val apps = remember(seen) { prefs.seenApps() }
		if (apps.isNotEmpty()) {
			Label("Apps")
			val off = remember(muted) { prefs.mutedSet() }
			Panel(tight = true) {
				for ((pkg, label) in apps.sortedBy { it.second.lowercase() }) Line(null, label) {
					Switch(pkg !in off) {
						// the base app's list, shared with the PCs; here at once either way
						prefs.setMuted(pkg, !it)
						app.core.setMuted(pkg, !it)
					}
				}
			}
		}
	}
}

/** The names given to hidden settings, "gg/cc" → name. */
private fun names(raw: String): Map<String, String> =
	runCatching { JSONObject(raw).let { o -> o.keys().asSequence().associateWith { o.getString(it) } } }.getOrDefault(emptyMap())

private fun settingId(catalog: Catalog, group: String, code: Int) = "%02x/%02x".format(catalog.groups[group]?.first ?: 0, code)

private fun isHidden(catalog: Catalog, group: String, code: Int) = catalog.arg(group, code)?.guess ?: true

/** Every setting the watch reports, group by group (the old Watch screen's). */
@Composable
fun SettingsPage(app: App, nav: Nav) {
	HoldLink(app)
	val state by Link.flow.collectAsState()
	val context = LocalContext.current
	val raw by app.prefs.names.flow.collectAsState()
	val names = remember(raw) { names(raw) }
	Screen {
		Head("Watch settings", back = nav::pop)
		val zepp = Link.zepp
		if (state.link != "ready" || zepp == null) {
			Empty("watch", linkText(state.link, state.detail))
			return@Screen
		}
		val catalog = Link.catalog(context)
		val hidden = state.config.values.sumOf { g -> g.entries.values.count { isHidden(catalog, g.name, it.code) } }
		Panel(tight = true) {
			Line("eye_off_outline", "Hidden settings", "$hidden", onClick = { nav.push(Page.Hidden) }) { Glyph("chevron_right", 20f, Theme.colors.faint) }
		}
		for (group in state.config.values.sortedBy { it.id }) {
			Label(catalog.groupLabels[group.name] ?: "Group ${group.name}")
			Panel(tight = true) {
				for (e in group.entries.values.sortedWith(compareBy({ catalog.arg(group.name, it.code) == null }, { it.code })))
					SettingLine(catalog, group.name, e, names) { value -> zepp.setSetting(group.name, e.code, value) }
			}
		}
	}
}

@Composable
private fun SettingLine(catalog: Catalog, group: String, e: Entry, names: Map<String, String>, set: (Any) -> Unit) {
	val arg = catalog.arg(group, e.code)
	val label = names[settingId(catalog, group, e.code)] ?: arg?.let { it.label + if (it.guess) " (likely)" else "" } ?: "Setting 0x%02x".format(e.code)
	val range = listOfNotNull(
		if (e.min != null && e.max != null) "${e.min}–${e.max}${arg?.unit?.let { " $it" } ?: ""}" else null,
		arg?.note,
	).joinToString(" · ")
	when (e.type) {
		"bool" -> Line(null, label, range) { Switch(e.value == true) { set(it) } }
		"byte" -> {
			val named = arg?.options ?: emptyMap()
			val allowed = e.allowed
			val values = allowed?.map { (it as Number).toInt() }?.takeIf { it.isNotEmpty() } ?: named.keys.toList()
			if (arg?.choices == "languages") {
				Line(null, label, catalog.languages.entries.firstOrNull { it.value == e.value }?.key ?: "${e.value}")
				Box(Modifier.padding(horizontal = 6.dp)) {
					Chips { for ((code, id) in catalog.languages) if (allowed == null || id in allowed) Pill(code.replace('_', '-'), on = id == e.value) { set(id) } }
				}
			} else if (values.isNotEmpty()) {
				Line(null, label, range)
				Box(Modifier.padding(horizontal = 6.dp)) { Chips { for (v in values) Pill(named[v] ?: "$v", on = v == e.value) { set(v) } } }
			} else NumberLine(label, range, (e.value as Number).toInt(), 0, 255, set)
		}
		"short", "int" -> NumberLine(label, range, (e.value as Number).toInt(), e.min?.toInt() ?: 0, e.max?.toInt() ?: Int.MAX_VALUE, set)
		"hhmm", "string" -> TextLine(label, e.value.toString(), set)
		"strings" -> {
			val allowed = e.allowed?.map { it.toString() } ?: emptyList()
			if (allowed.isEmpty()) TextLine(label, e.value.toString(), set)
			else {
				Line(null, label)
				Box(Modifier.padding(horizontal = 6.dp)) { Chips { for (v in allowed) Pill(catalog.menu[v]?.replace('_', ' ') ?: v, on = v == e.value) { set(v) } } }
			}
		}
		"bytes" -> {
			val named = arg?.options ?: emptyMap()
			val now = (e.value as List<*>).map { (it as Number).toInt() }
			Line(null, label)
			Box(Modifier.padding(horizontal = 6.dp)) {
				Chips { for (v in e.allowed?.map { (it as Number).toInt() } ?: named.keys.toList()) Pill(named[v] ?: "$v", on = v in now) { set(if (v in now) now - v else now + v) } }
			}
		}
		else -> Line(null, label, "${e.value}")
	}
}

@Composable
private fun NumberLine(label: String, range: String, value: Int, min: Int, max: Int, set: (Any) -> Unit) {
	val step = if (max - min > 2000) 100 else if (max - min > 200) 10 else 1
	Line(null, label, range) {
		IconBtn("minus") { set(maxOf(min, value - step)) }
		Text("$value", Modifier.padding(horizontal = 4.dp), color = Theme.colors.fg, style = Theme.text(14f, 600))
		IconBtn("plus") { set(minOf(max, value + step)) }
	}
}

@Composable
private fun TextLine(label: String, value: String, set: (Any) -> Unit) {
	var text by remember(value) { mutableStateOf(value) }
	Line(null, label)
	Box(Modifier.padding(start = 6.dp, end = 6.dp, bottom = 8.dp)) { Field(text, { text = it }, label, onDone = { set(text.trim()) }) }
}

/** The settings nobody named, and telling them apart: remember, change one on the watch, what changed. */
@Composable
fun HiddenPage(app: App, nav: Nav) {
	HoldLink(app)
	val state by Link.flow.collectAsState()
	val context = LocalContext.current
	val raw by app.prefs.names.flow.collectAsState()
	val names = remember(raw) { names(raw) }
	val scope = rememberCoroutineScope()
	var snapshot by remember { mutableStateOf<Map<String, Any?>?>(null) }
	var changes by remember { mutableStateOf<List<Triple<String, Any?, Any?>>?>(null) }
	var busy by remember { mutableStateOf(false) }
	Screen {
		Head("Hidden settings", back = nav::pop)
		val zepp = Link.zepp
		if (state.link != "ready" || zepp == null) {
			Empty("watch", linkText(state.link, state.detail))
			return@Screen
		}
		val catalog = Link.catalog(context)
		fun rename(id: String, text: String) {
			val o = JSONObject(app.prefs.names.value)
			if (text.isBlank()) o.remove(id) else o.put(id, text.trim())
			app.prefs.names.value = o.toString()
		}
		Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Button(if (busy) "Reading" else "Remember now", "camera_outline", height = 44) {
				if (busy) return@Button
				busy = true
				changes = null
				zepp.reread()
				scope.launch {
					delay(3000)
					snapshot = zepp.values()
					busy = false
				}
			}
			Button("What changed?", "compare_horizontal", kind = "tonal", height = 44) {
				val before = snapshot ?: return@Button
				busy = true
				zepp.reread()
				scope.launch {
					delay(3000)
					val now = zepp.values()
					changes = now.filter { before[it.key] != it.value }.map { Triple(it.key, before[it.key], it.value) }
					busy = false
				}
			}
		}
		changes?.let { found ->
			Panel(tight = true) {
				if (found.isEmpty()) Muted("Nothing changed", Modifier.padding(8.dp))
				for ((id, old, new) in found) {
					val (g, c) = id.split("/").map { it.toInt(16) }
					val group = catalog.groupName(g)
					val arg = catalog.arg(group, c)
					var text by remember(id) { mutableStateOf(names[id] ?: "") }
					Line("swap_horizontal", "${catalog.groupLabels[group] ?: group} · 0x%02x".format(c), "$old → $new" + (arg?.let { " · ${it.label}" } ?: ""))
					if (arg == null || arg.guess) Box(Modifier.padding(start = 6.dp, end = 6.dp, bottom = 8.dp)) { Field(text, { text = it }, "Name", icon = "pencil", onDone = { rename(id, text) }) }
				}
			}
		}
		for (group in state.config.values.sortedBy { it.id }) {
			val hidden = group.entries.values.filter { isHidden(catalog, group.name, it.code) }.sortedBy { it.code }
			if (hidden.isEmpty()) continue
			Label(catalog.groupLabels[group.name] ?: "Group ${group.name}")
			Panel(tight = true) {
				for (e in hidden) {
					val id = settingId(catalog, group.name, e.code)
					var text by remember(id) { mutableStateOf(names[id] ?: "") }
					SettingLine(catalog, group.name, e, names) { value -> zepp.setSetting(group.name, e.code, value) }
					Box(Modifier.padding(start = 6.dp, end = 6.dp, bottom = 10.dp)) { Field(text, { text = it }, "Name 0x%02x".format(e.code), icon = "pencil", onDone = { rename(id, text) }) }
				}
			}
		}
	}
}
