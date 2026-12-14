package dev.pshell.health.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.unit.sp
import dev.pshell.health.App
import dev.pshell.health.data.Format
import dev.pshell.health.data.Headache
import dev.pshell.health.watch.Link
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch

/** Watch › Today (redesign): nested rings with the numbers beside them, heart, stress, oxygen */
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
		val pai = day?.pai ?: 0
		Panel {
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
				dev.pshell.lib.ui.Ring(
					listOf(steps / STEPS_GOAL.toFloat() to Metric.steps, (night?.total ?: 0) / 480f to Metric.sleep, pai / 100f to Metric.heart),
					size = 136.dp, stroke = 13.dp, gap = 4.dp,
				)
				Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
					MetricLine(Metric.steps, Format.count(steps), "steps") { nav.go(WatchTab.Body) }
					MetricLine(Metric.sleep, night?.let { Format.hm(it.total) } ?: "–", night?.let { if (it.score > 0) "sleep · ${it.score}" else "sleep" } ?: "sleep") { nav.go(WatchTab.Sleep) }
					MetricLine(Metric.heart, if (pai > 0) "PAI $pai" else "–", "7 days") { nav.go(WatchTab.Insights) }
				}
			}
		}
		val heart = day?.let { if (it.last > 0) it.last else it.resting }
		Row(Modifier.padding(bottom = 10.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			MetricTile(Modifier.weight(1f), "heart_pulse", "Heart", heart?.takeIf { it > 0 }?.toString() ?: "–", "bpm", Metric.heart)
			MetricTile(Modifier.weight(1f), "weather_lightning", "Stress", day?.stressNow?.takeIf { it > 0 }?.toString() ?: "–", null, Metric.stress)
			MetricTile(Modifier.weight(1f), "water_percent", "Oxygen", day?.oxygenNow?.takeIf { it > 0 }?.toString() ?: "–", "%", Metric.sleep)
		}
	}
}

/** a colour swatch, a big value and its small line (`.metric`) */
@Composable
fun MetricLine(color: Color, value: String, line: String, onClick: (() -> Unit)? = null) {
	Row(
		Modifier.clip(RoundedCornerShape(10.dp)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Box(Modifier.size(10.dp, 26.dp).clip(RoundedCornerShape(5.dp)).background(color))
		Column {
			Text(value, color = Theme.colors.fg, style = Theme.text(19f, 750, (-0.4).sp), maxLines = 1)
			Text(line, color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1)
		}
	}
}

/** a small card: a coloured icon and label, one big number */
@Composable
fun MetricTile(modifier: Modifier, icon: String, label: String, value: String, unit: String?, color: Color, onClick: (() -> Unit)? = null) {
	Column(
		modifier.clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
			.padding(horizontal = 12.dp, vertical = 12.dp),
		verticalArrangement = Arrangement.spacedBy(8.dp),
	) {
		dev.pshell.lib.ui.Label(label, icon = icon, color = color)
		dev.pshell.lib.ui.BigNumber(value, unit = unit, size = 26f)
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
	val clear = remember(version) { dev.pshell.health.data.daysClear(repo.headaches(), java.time.LocalDate.now()) }
	Row(Modifier.padding(bottom = 10.dp).fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		Column(
			Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).clickable { nav.push(Page.Water) }.padding(14.dp),
		) {
			dev.pshell.lib.ui.Label("Water", icon = "cup_water", color = Metric.water)
			Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Bottom) {
				Text(Format.litres(water), color = Theme.colors.fg, style = Theme.text(26f, 750, (-0.8).sp), maxLines = 1)
				Text(" / ${Format.litres(goal)}", Modifier.padding(bottom = 3.dp), color = Theme.colors.muted, style = Theme.text(12f, 600), maxLines = 1)
			}
			dev.pshell.lib.ui.KitBar(water / goal.toFloat(), Modifier.padding(top = 8.dp).fillMaxWidth(), Metric.water)
			Box(Modifier.weight(1f))
			Row(
				Modifier.padding(top = 12.dp).fillMaxWidth().height(38.dp).clip(CircleShape).background(Metric.water.copy(alpha = 0.16f)).clickable { repo.glass() },
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
			) {
				Glyph("plus", 18f, Metric.water)
				Text(" Glass", color = Metric.water, style = Theme.text(13.5f, 650))
			}
		}
		Column(
			Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).clickable { nav.push(Page.Headaches) }.padding(14.dp),
		) {
			dev.pshell.lib.ui.Label("Headache", icon = "head_flash_outline", color = Metric.headache)
			Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Bottom) {
				Text(clear?.toString() ?: "–", color = Theme.colors.fg, style = Theme.text(26f, 750, (-0.8).sp), maxLines = 1)
				Text(" days clear", Modifier.padding(bottom = 3.dp), color = Theme.colors.muted, style = Theme.text(12f, 600), maxLines = 1)
			}
			Box(Modifier.weight(1f))
			Row(
				Modifier.padding(top = 12.dp).fillMaxWidth().height(38.dp).clip(CircleShape).background(Metric.headache.copy(alpha = 0.16f)).clickable { nav.headache() },
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
			) {
				Glyph("plus", 18f, Metric.headache)
				Text(" Log", color = Metric.headache, style = Theme.text(13.5f, 650))
			}
		}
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

/** The Watch tab's head: "Watch", [trailing], and its tabs as a light text row (redesign). */
@Composable
fun WatchHead(nav: Nav, trailing: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {}) {
	Head("Watch", trailing = trailing)
	Row(Modifier.padding(bottom = 14.dp).fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
		for (t in WatchTab.entries) {
			val on = t == nav.watch
			Column(Modifier.clickable { nav.go(t) }, horizontalAlignment = Alignment.CenterHorizontally) {
				Text(t.label, color = if (on) Theme.colors.fg else Theme.colors.muted, style = Theme.text(15f, if (on) 700 else 500), maxLines = 1)
				Box(Modifier.padding(top = 5.dp).size(18.dp, 3.dp).clip(CircleShape).background(if (on) Theme.colors.primary else Color.Transparent))
			}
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
				Modifier.weight(1f).height(48.dp).clip(if (on) dev.pshell.lib.ui.SquircleShape else RoundedCornerShape(16.dp)).background(if (on) Theme.colors.pink else Theme.colors.surface2).clickable { strength = n },
				contentAlignment = Alignment.Center,
			) { Text("$n", color = if (on) Color(0xFF2A0A22) else Theme.colors.fg, style = Theme.text(17f, if (on) 750 else 500)) }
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
	// the day's context, filled in by itself and shown before saving
	val sleep = remember { repo.night(snap.date)?.total?.takeIf { it > 0 } }
	Row(Modifier.padding(top = 4.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		Snap(Modifier.weight(1f), sleep?.let { Format.hm(it) } ?: "–", "Sleep", Metric.sleep)
		Snap(Modifier.weight(1f), snap.ml?.let { Format.litres(it) } ?: "–", "Water", Metric.water)
		Snap(Modifier.weight(1f), snap.screen?.takeIf { it > 0 }?.let { Format.duration(it) } ?: "–", "Screen", Theme.colors.muted)
	}
	Row(Modifier.padding(top = 6.dp, bottom = 14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		Snap(Modifier.weight(1f), snap.sinceMove?.let { "$it min" } ?: "–", "No break", Theme.colors.muted)
		Snap(Modifier.weight(1f), snap.change3h?.let { "${Format.signed(it)} hPa" } ?: "–", "Pressure 3 h", Metric.stress)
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
private fun Snap(modifier: Modifier, value: String, label: String, color: Color) {
	Column(modifier.clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface2).padding(horizontal = 10.dp, vertical = 9.dp)) {
		Text(value, color = Theme.colors.fg, style = Theme.text(16f, 750), maxLines = 1)
		Text(label, color = color, style = Theme.text(11.5f, 600), maxLines = 1)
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
			Bars(week.zip(values).map { (d, ml) -> BarValue(ml / most, mark = d in hurt, low = ml < goal / 2) }, week.map(Format::letter), height = 60, color = Metric.water)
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
