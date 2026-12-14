package dev.pshell.health.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.pshell.health.App
import dev.pshell.health.data.Format
import dev.pshell.health.data.Headache
import dev.pshell.health.watch.Link
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch

/** mockup screen 1: rings, the two buttons, the pressure, the numbers, the breaks */
@Composable
fun TodayScreen(app: App, nav: Nav) {
	val repo = app.repo
	val version by repo.version.collectAsState()
	val watch by Link.flow.collectAsState()
	Screen {
		WatchHead(nav) { IconBtn("refresh") { repo.refreshSoon(); Link.fetchNow() } }
		val today = remember(version) { repo.today() }
		val day = remember(version) { repo.day(today) }
		val night = remember(version) { repo.night(today) }
		val steps = if (watch.link == "ready" && watch.steps != null) watch.steps!! else day?.steps ?: 0
		Row(Modifier.padding(bottom = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			RingTile(Modifier.weight(1f), steps / STEPS_GOAL.toFloat(), Theme.colors.primary, Format.count(steps), "of ${Format.count(STEPS_GOAL)} steps") { nav.go(WatchTab.Body) }
			RingTile(Modifier.weight(1f), (night?.total ?: 0) / 480f, sleepRing, night?.let { Format.hm(it.total) } ?: "–",
				night?.let { if (it.score > 0) "Sleep · ${it.score}" else "Sleep" } ?: "Sleep") { nav.go(WatchTab.Sleep) }
		}
		val heart = day?.let { if (it.last > 0) it.last else it.resting }
		Facts(
			(heart?.takeIf { it > 0 }?.toString() ?: "–") to "Heart now",
			(day?.stressNow?.takeIf { it > 0 }?.toString() ?: "–") to "Stress",
			(day?.oxygenNow?.takeIf { it > 0 }?.let { "$it %" } ?: "–") to "Oxygen",
		)
	}
}

/** Above the plan: water, a glass, a headache and a falling pressure (what was on the old Today and is not the watch's). */
@Composable
fun DayBar(app: App, nav: Nav) {
	val repo = app.repo
	val version by repo.version.collectAsState()
	val live by repo.live.collectAsState()
	val water = remember(version, live) { repo.waterToday() }
	val goal = remember(version, live) { repo.goal() }
	Row(Modifier.padding(bottom = 12.dp).fillMaxWidth().height(50.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
		Row(
			Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface).clickable { nav.push(Page.Water) }.padding(horizontal = 10.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
		) {
			RingArc(water / goal.toFloat(), Theme.colors.blue, Modifier.size(32.dp), 5f)
			Column {
				Text(Format.litres(water), color = Theme.colors.fg, style = Theme.text(14f, 700), maxLines = 1)
				Text("of ${Format.litres(goal)}", color = Theme.colors.muted, style = Theme.text(11f), maxLines = 1)
			}
		}
		Button("Glass", "cup_water", kind = "tonal", height = 50) { repo.glass() }
		Button("Headache", "head_flash_outline", kind = "pink", height = 50) { nav.headache() }
	}
	val change = live.values.maxByOrNull { it.at }?.change3h
	if (change != null && change <= -3) {
		Row(
			Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Theme.colors.blue.copy(alpha = 0.12f)).padding(horizontal = 14.dp, vertical = 12.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
		) {
			Glyph("weather_cloudy_arrow_right", 22f, Theme.colors.blue)
			Column {
				Text("Pressure falling", color = Theme.colors.fg, style = Theme.text(14f, 700))
				Text("${Format.signed(change)} hPa in 3 h", color = Theme.colors.fg, style = Theme.text(13f))
			}
		}
	}
}

/** The Watch tab's head: "Watch", [trailing], and its tabs under it. */
@Composable
fun WatchHead(nav: Nav, trailing: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {}) {
	Head("Watch", trailing = trailing)
	Row(Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(androidx.compose.foundation.shape.CircleShape).background(Theme.colors.surface).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
		for (t in WatchTab.entries) {
			val on = t == nav.watch
			Box(
				Modifier.weight(1f).clip(androidx.compose.foundation.shape.CircleShape).background(if (on) Theme.colors.primarySoft else Color.Transparent).clickable { nav.go(t) }.padding(vertical = 8.dp),
				contentAlignment = Alignment.Center,
			) { Text(t.label, color = if (on) Theme.colors.primary else Theme.colors.muted, style = Theme.text(12.5f, if (on) 700 else 400), maxLines = 1) }
		}
	}
}

const val STEPS_GOAL = 10_000

/** mockup screen 2: strength, where, what was taken, and the moment's numbers */
@Composable
fun HeadacheSheet(app: App, nav: Nav, entry: Headache?) {
	val repo = app.repo
	val snap = remember { entry ?: repo.snapshot() }
	var strength by remember { mutableIntStateOf(entry?.strength ?: 3) }
	var where by remember { mutableStateOf(entry?.where?.toSet() ?: emptySet()) }
	var taken by remember { mutableStateOf(entry?.taken?.toSet() ?: emptySet()) }
	var adding by remember { mutableStateOf(false) }
	var extra by remember { mutableStateOf("") }
	val extraTaken = remember { mutableStateOf(entry?.taken?.filter { it !in TAKEN } ?: emptyList()) }
	Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		Text("Headache", Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(19f, 700))
		Pill(if (entry == null) "Now" else Format.clock(snap.at / 1000), on = true, icon = "clock_outline")
	}
	Box(Modifier.height(14.dp))
	SheetLabel("Strength")
	Row(Modifier.padding(bottom = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		for (n in 1..5) {
			val on = n == strength
			Box(
				Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(14.dp)).background(if (on) Theme.colors.pink.copy(alpha = 0.22f) else Theme.colors.surface2).clickable { strength = n },
				contentAlignment = Alignment.Center,
			) { Text("$n", color = if (on) Theme.colors.pink else Theme.colors.fg, style = Theme.text(16f, if (on) 700 else 500)) }
		}
	}
	SheetLabel("Where")
	Chips {
		for (w in WHERE) Pill(w, on = w in where, pink = true) { where = if (w in where) where - w else where + w }
	}
	SheetLabel("Taken")
	Chips {
		for (t in TAKEN + extraTaken.value) Pill(t, on = t in taken, pink = true) { taken = if (t in taken) taken - t else taken + t }
		Pill("", icon = "plus") { adding = !adding }
	}
	if (adding) Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		dev.pshell.lib.ui.Field(extra, { extra = it }, "Taken", Modifier.weight(1f))
		IconBtn("check") {
			val t = extra.trim()
			if (t.isNotEmpty()) {
				extraTaken.value = extraTaken.value + t
				taken = taken + t
			}
			extra = ""
			adding = false
		}
	}
	Row(Modifier.padding(top = 4.dp, bottom = 14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		Snap(Modifier.weight(1f), snap.ml?.let { Format.litres(it) } ?: "–", "Water")
		Snap(Modifier.weight(1f), snap.screen?.takeIf { it > 0 }?.let { Format.duration(it) } ?: "–", "Screen")
		Snap(Modifier.weight(1f), snap.sinceMove?.let { "$it min" } ?: "–", "No break")
		Snap(Modifier.weight(1f), snap.change3h?.let { "${Format.signed(it)} hPa" } ?: "–", "3 h")
	}
	Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		if (entry != null) Button("Delete", modifier = Modifier.weight(1f), kind = "tonal") {
			repo.deleteHeadache(entry)
			nav.sheet = null
		}
		Button("Save", modifier = Modifier.weight(2f)) {
			if (entry == null) repo.logHeadache(strength, WHERE.filter { it in where }, taken.toList(), snap)
			else repo.editHeadache(entry, strength, WHERE.filter { it in where }, taken.toList())
			nav.sheet = null
			repo.say(if (entry == null) "Headache logged" else "Saved")
		}
	}
}

@Composable
private fun Snap(modifier: Modifier, value: String, label: String) {
	Column(modifier.clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2).padding(horizontal = 8.dp, vertical = 8.dp)) {
		Text(value, color = Theme.colors.fg, style = Theme.text(14f, 700), maxLines = 1)
		Text(label, color = Theme.colors.muted, style = Theme.text(11f), maxLines = 1)
	}
}

val WHERE = listOf("Forehead", "Temples", "Back", "One side", "Eyes")
val TAKEN = listOf("Ibuprofen 400", "Paracetamol", "Water", "Nap")

/** mockup screen 6: the bottle, the week, the intervals */
@Composable
fun WaterPage(app: App, nav: Nav) {
	val repo = app.repo
	val version by repo.version.collectAsState()
	val live by repo.live.collectAsState()
	val pcs by app.core.pcs.collectAsState()
	val pc = live.values.maxByOrNull { it.at }
	Screen {
		Head("Water & breaks", back = nav::pop)
		val today = repo.today()
		val water = remember(version, live) { repo.waterToday() }
		val goal = remember(version, live) { repo.goal() }
		val glasses = remember(version, live) { repo.glassesToday() }
		Panel {
			CardTop(Format.litres(water), "of ${Format.litres(goal)} · $glasses glasses")
			val week = Format.lastDays(today, 7)
			val hurt = remember(version) { repo.headaches().map { it.date }.toSet() }
			val values = week.map { d -> repo.water(d) }
			val most = maxOf(goal, values.maxOrNull() ?: 0).toFloat()
			Bars(week.zip(values).map { (d, ml) -> BarValue(ml / most, mark = d in hurt, low = ml < goal / 2) }, week.map(Format::letter), height = 60, color = Theme.colors.blue)
			Row(Modifier.padding(top = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Button("+ Glass", modifier = Modifier.weight(1f), height = 40) { repo.glass() }
				if (pc != null) Button("Refill", kind = "tonal", height = 40) { repo.refill() }
				Button("Undo", kind = "tonal", height = 40) { repo.undoGlass() }
			}
		}
		// the breaks now (what the old Today showed)
		if (pc != null) Panel(tight = true) {
			if (pc.eyesEvery > 0) Line("eye_outline", "Eye rest", (pc.eyesEvery - pc.eyesSince).let { if (it > 60) "in ${it / 60} min" else "now" }) { SmallChip("Now") { repo.eyeRest() } }
			if (pc.moveEvery > 0) Line("walk", "Move", "${pc.moveSince / 60} min sitting") { SmallChip("Took") { repo.took() } }
			Line("coffee_outline", "Breaks today", "${pc.taken} taken")
		} else {
			val taken = remember(version) { repo.breaksToday() }
			if (taken > 0) Panel(tight = true) { Line("coffee_outline", "Breaks today", "$taken taken") }
		}
		if (pc != null) {
			val plugins = pcs.firstOrNull { it.id == pc.pc }?.plugins.orEmpty()
			var choosing by remember { mutableStateOf(false) }
			Panel(tight = true) {
				Line("bottle_tonic_outline", "Bottle", Format.litres(pc.bottle), onClick = { choosing = !choosing }) { Glyph(if (choosing) "chevron_down" else "chevron_right", 20f, Theme.colors.faint) }
				if (choosing) Row(Modifier.padding(start = 36.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					for (size in pc.bottleSizes) Pill(Format.litres(size), on = size == pc.bottle) { repo.bottleSize(size); choosing = false }
				}
				for ((plugin, icon, title, every) in listOf(
					Quad("eye-rest", "eye_outline", "Eye rest", pc.eyesEvery),
					Quad("stretch", "walk", "Move", pc.moveEvery),
					Quad("water", "cup_water", "Drink", pc.waterEvery),
				)) {
					val on = plugins[plugin] ?: (every > 0)
					Line(icon, title, if (every > 0) "Every ${every / 60} min" else "Off") {
						Switch(on) { want -> app.scope.launch { runCatching { app.core.call(pc.pc, "plugins", "set", kotlinx.serialization.json.JsonObject(mapOf("id" to kotlinx.serialization.json.JsonPrimitive(plugin), "on" to kotlinx.serialization.json.JsonPrimitive(want)))) } } }
					}
				}
			}
		}
	}
}

private data class Quad(val plugin: String, val icon: String, val title: String, val every: Long)


/** Every headache, newest first: open one to change it. */
@Composable
fun HeadachesPage(app: App, nav: Nav) {
	val version by app.repo.version.collectAsState()
	val list = remember(version) { app.repo.headaches().reversed() }
	Screen {
		Head("Headaches", back = nav::pop)
		if (list.isEmpty()) Empty("head_flash_outline", "No headache logged")
		else Panel(tight = true) {
			for (h in list) Line(
				"head_flash_outline", "${Format.weekday(h.date)}, ${h.date} · ${Format.clock(h.at / 1000)}",
				listOfNotNull(h.strength.takeIf { it > 0 }?.let { "Strength $it" }, h.where.takeIf { it.isNotEmpty() }?.joinToString(), h.taken.takeIf { it.isNotEmpty() }?.joinToString()).joinToString(" · "),
				onClick = { nav.headache(h) },
			) { Glyph("chevron_right", 20f, Theme.colors.faint) }
		}
	}
}

@Composable
fun Dot(on: Boolean) {
	Box(Modifier.size(7.dp).clip(CircleShape).background(if (on) Theme.colors.green else Theme.colors.faint))
}
