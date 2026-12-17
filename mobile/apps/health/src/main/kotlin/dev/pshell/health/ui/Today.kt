package dev.pshell.health.ui

import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.tr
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
					MetricLine(Metric.steps, Format.count(steps), tr("steps")) { nav.go(WatchTab.Body) }
					MetricLine(Metric.sleep, night?.let { Format.hm(it.total) } ?: "–", night?.let { if (it.score > 0) tr("sleep · %d", it.score) else tr("sleep") } ?: tr("sleep")) { nav.go(WatchTab.Sleep) }
					MetricLine(Metric.heart, if (pai > 0) "PAI $pai" else "–", tr("7 days")) { nav.go(WatchTab.Insights) }
				}
			}
		}
		val heart = day?.let { if (it.last > 0) it.last else it.resting }
		Row(Modifier.padding(bottom = 10.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			MetricTile(Modifier.weight(1f), "heart_pulse", tr("Heart"), heart?.takeIf { it > 0 }?.toString() ?: "–", "bpm", Metric.heart)
			MetricTile(Modifier.weight(1f), "weather_lightning", tr("Stress"), day?.stressNow?.takeIf { it > 0 }?.toString() ?: "–", null, Metric.stress)
			MetricTile(Modifier.weight(1f), "water_percent", tr("Oxygen"), day?.oxygenNow?.takeIf { it > 0 }?.toString() ?: "–", "%", Metric.sleep)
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

/** Above the plan: water with a glass and a falling pressure (what was on the old Today and is not the watch's); headaches live in Mind. */
@Composable
fun DayBar(app: App, nav: Nav) {
	val repo = app.repo
	val version by repo.version.collectAsState()
	val live by repo.live.collectAsState()
	val water = remember(version, live) { repo.waterToday() }
	val goal = remember(version, live) { repo.goal() }
	Row(Modifier.padding(bottom = 10.dp).fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		Column(
			Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).clickable { nav.push(Page.Water) }.padding(14.dp),
		) {
			dev.pshell.lib.ui.Label(tr("Water"), icon = "cup_water", color = Metric.water)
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
				Text(" " + tr("Glass"), color = Metric.water, style = Theme.text(13.5f, 650))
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
				Text(tr("Pressure falling"), color = Theme.colors.fg, style = Theme.text(14f, 700))
				Text(tr("%s hPa in 3 h", Format.signed(change)), color = Theme.colors.fg, style = Theme.text(13f))
			}
		}
	}
}

/** The Watch tab's head: "Watch", [trailing], and its tabs as a light text row (redesign). */
@Composable
fun WatchHead(nav: Nav, trailing: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {}) {
	Head(tr("Watch"), trailing = trailing)
	Row(Modifier.padding(bottom = 14.dp).fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
		for (t in WatchTab.entries) {
			val on = t == nav.watch
			Column(Modifier.clickable { nav.go(t) }, horizontalAlignment = Alignment.CenterHorizontally) {
				Text(tr(t.label), color = if (on) Theme.colors.fg else Theme.colors.muted, style = Theme.text(15f, if (on) 700 else 500), maxLines = 1)
				Box(Modifier.padding(top = 5.dp).size(18.dp, 3.dp).clip(CircleShape).background(if (on) Theme.colors.primary else Color.Transparent))
			}
		}
	}
}

const val STEPS_GOAL = 10_000

/** mockup screen 6: the bottle, the week, the intervals */
@Composable
fun WaterPage(app: App, nav: Nav) {
	val repo = app.repo
	val version by repo.version.collectAsState()
	val live by repo.live.collectAsState()
	val pcs by app.core.pcs.collectAsState()
	val pc = live.values.maxByOrNull { it.at }
	Screen {
		Head(tr("Water & breaks"), back = nav::pop)
		val today = repo.today()
		val water = remember(version, live) { repo.waterToday() }
		val goal = remember(version, live) { repo.goal() }
		val glasses = remember(version, live) { repo.glassesToday() }
		Panel {
			CardTop(Format.litres(water), tr(if (glasses == 1) "of %1\$s · %2\$d glass" else "of %1\$s · %2\$d glasses", Format.litres(goal), glasses))
			val week = Format.lastDays(today, 7)
			val hurt = remember(version) { repo.headaches().map { it.date }.toSet() }
			val values = week.map { d -> repo.water(d) }
			val most = maxOf(goal, values.maxOrNull() ?: 0).toFloat()
			Bars(week.zip(values).map { (d, ml) -> BarValue(ml / most, mark = d in hurt, low = ml < goal / 2) }, week.map(Format::letter), height = 60, color = Metric.water)
			Row(Modifier.padding(top = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Button(tr("+ Glass"), modifier = Modifier.weight(1f), height = 40) { repo.glass() }
				if (pc != null) Button(tr("Refill"), kind = "tonal", height = 40) { repo.refill() }
				Button(tr("Undo"), kind = "tonal", height = 40) { repo.undoGlass() }
			}
		}
		// the breaks now (what the old Today showed)
		if (pc != null) Panel(tight = true) {
			if (pc.eyesEvery > 0) Line("eye_outline", tr("Eye rest"), (pc.eyesEvery - pc.eyesSince).let { if (it > 60) tr("in %d min", it / 60) else tr("now") }) { SmallChip(tr("Now")) { repo.eyeRest() } }
			if (pc.moveEvery > 0) Line("walk", tr("Move"), tr("%d min sitting", pc.moveSince / 60)) { SmallChip(tr("Took")) { repo.took() } }
			Line("coffee_outline", tr("Breaks today"), tr("%d taken", pc.taken))
		} else {
			val taken = remember(version) { repo.breaksToday() }
			if (taken > 0) Panel(tight = true) { Line("coffee_outline", tr("Breaks today"), tr("%d taken", taken)) }
		}
		if (pc != null) {
			val plugins = pcs.firstOrNull { it.id == pc.pc }?.plugins.orEmpty()
			var choosing by remember { mutableStateOf(false) }
			Panel(tight = true) {
				Line("bottle_tonic_outline", tr("Bottle"), Format.litres(pc.bottle), onClick = { choosing = !choosing }) { Glyph(if (choosing) "chevron_down" else "chevron_right", 20f, Theme.colors.faint) }
				if (choosing) Row(Modifier.padding(start = 36.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					for (size in pc.bottleSizes) Pill(Format.litres(size), on = size == pc.bottle) { repo.bottleSize(size); choosing = false }
				}
				for ((plugin, icon, title, every) in listOf(
					Quad("eye-rest", "eye_outline", tr("Eye rest"), pc.eyesEvery),
					Quad("stretch", "walk", tr("Move"), pc.moveEvery),
					Quad("water", "cup_water", tr("Drink"), pc.waterEvery),
				)) {
					val on = plugins[plugin] ?: (every > 0)
					Line(icon, title, if (every > 0) tr("Every %d min", every / 60) else tr("Off")) {
						Switch(on) { want -> app.scope.launch { runCatching { app.core.call(pc.pc, "plugins", "set", kotlinx.serialization.json.JsonObject(mapOf("id" to kotlinx.serialization.json.JsonPrimitive(plugin), "on" to kotlinx.serialization.json.JsonPrimitive(want)))) } } }
					}
				}
			}
		}
	}
}

private data class Quad(val plugin: String, val icon: String, val title: String, val every: Long)


@Composable
fun Dot(on: Boolean) {
	Box(Modifier.size(7.dp).clip(CircleShape).background(if (on) Theme.colors.green else Theme.colors.faint))
}
