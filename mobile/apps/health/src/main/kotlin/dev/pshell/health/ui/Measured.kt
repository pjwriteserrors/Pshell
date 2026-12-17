package dev.pshell.health.ui

import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.tr
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.health.App
import dev.pshell.health.data.Format
import dev.pshell.health.data.Insights
import dev.pshell.health.data.Night
import dev.pshell.health.data.WatchDay
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import java.time.Instant

/** mockup screen 3: last night with its stages, 14 nights with the headache days */
@Composable
fun SleepScreen(app: App, nav: Nav) {
	val repo = app.repo
	val version by repo.version.collectAsState()
	val nights = remember(version) { repo.nights() }
	val hurt = remember(version) { repo.headaches().map { it.date }.toSet() }
	Screen {
		WatchHead(nav)
		val night = nights.lastOrNull()
		if (night == null) {
			Empty("sleep", tr("No night from the watch yet"))
			return@Screen
		}
		Panel {
			Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				if (night.score > 0) Text("${night.score}", color = Theme.colors.fg, style = Theme.text(34f, 700, (-1).sp))
				Text(
					"${Format.hm(night.total)} · ${Format.clock(night.bed)} – ${Format.clock(night.wake)}" +
						(if (night.date != repo.today()) " · ${Format.weekday(night.date)}" else "") + (if (night.estimated) " · " + tr("estimated") else ""),
					Modifier.padding(bottom = 6.dp), color = Theme.colors.muted, style = Theme.text(12.5f),
				)
			}
			Hypnogram(night)
			Row(Modifier.padding(top = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				for ((kind, name, minutes) in listOf(Triple("deep", tr("Deep"), night.deep), Triple("light", tr("Light"), night.light), Triple("rem", "REM", night.rem), Triple("wake", tr("Awake"), night.awake))) {
					Column(Modifier.weight(1f)) {
						Row(verticalAlignment = Alignment.CenterVertically) {
							Box(Modifier.size(8.dp).clip(RoundedCornerShape(3.dp)).background(stageColor(kind)))
							Text(name, Modifier.padding(start = 4.dp), color = Theme.colors.muted, style = Theme.text(11f))
						}
						Text(Format.hm(minutes), color = Theme.colors.fg, style = Theme.text(15f, 700))
					}
				}
			}
		}
		val dates = Format.lastDays(repo.today(), 14)
		val byDate = nights.associateBy { it.date }
		val shown = dates.mapNotNull { byDate[it] }
		Panel {
			CardTop(if (shown.isEmpty()) "–" else Format.hm(shown.map { it.total }.average().toInt()), trn(shown.size, "average · %d night", "average · %d nights")) {
				Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
					Glyph("head_flash_outline", 14f, Theme.colors.pink)
					Text(tr("Headache"), color = Theme.colors.muted, style = Theme.text(11f))
				}
			}
			val most = maxOf(540, shown.maxOfOrNull { it.total } ?: 0).toFloat()
			Bars(dates.map { d -> BarValue((byDate[d]?.total ?: 0) / most, mark = d in hurt) }, dates.map(Format::letter), color = sleepRing)
		}
		Facts(
			(night.avgHr.takeIf { it > 0 }?.toString() ?: "–") to tr("Heart avg"),
			(if (night.breathing > 0) Math.round(night.breathing).toString() else "–") to tr("Breaths/min"),
			"${night.naps.size}" to (if (night.naps.isEmpty()) tr("Naps") else tr(if (night.naps.size > 1) "Naps · %s" else "Nap · %s", Format.hm(night.napMinutes))),
		)
	}
}

/** the stages as rows: awake on top, deep at the bottom; hours along */
@Composable
private fun Hypnogram(night: Night) {
	val length = maxOf(1, ((night.wake - night.bed) / 60).toInt(), night.stages.maxOfOrNull { it.to } ?: 0)
	val colors = mapOf("wake" to stageColor("wake"), "rem" to stageColor("rem"), "light" to stageColor("light").copy(alpha = 0.7f), "deep" to stageColor("deep"))
	val rows = mapOf("wake" to 0, "rem" to 1, "light" to 2, "deep" to 3)
	Canvas(Modifier.padding(top = 10.dp, bottom = 6.dp).fillMaxWidth().height(92.dp)) {
		val bar = 16.dp.toPx()
		val step = 24.dp.toPx()
		for (s in night.stages) {
			val x0 = s.from / length.toFloat() * size.width
			val x1 = s.to / length.toFloat() * size.width
			val row = rows[s.kind] ?: 2
			drawRoundRect(colors[s.kind] ?: colors["light"]!!, Offset(x0, row * step), Size(maxOf(2f, x1 - x0), bar), CornerRadius(5.dp.toPx(), 5.dp.toPx()))
		}
	}
	// the hours on the clock, at the full hours of the night
	val start = Instant.ofEpochSecond(night.bed).atZone(Format.zone)
	val hours = (night.wake - night.bed) / 3600
	val every = if (hours > 8) 3 else 2
	Box(Modifier.fillMaxWidth().height(16.dp)) {
		var h = (start.hour + 1) % 24
		var at = 60 - start.minute
		while (at < length) {
			if (h % every == 0) {
				val f = at / length.toFloat()
				Text("$h:00", Modifier.fillMaxWidth(f.coerceIn(0f, 0.92f) + 0.08f), color = Theme.colors.faint, style = Theme.text(10.5f), textAlign = TextAlign.End)
			}
			h = (h + 1) % 24
			at += 60
		}
	}
}

/** mockup screen 4: heart, stress, SpO2, HRV, skin, steps and PAI; a day, a week or a month */
@Composable
fun BodyScreen(app: App, nav: Nav) {
	val repo = app.repo
	val version by repo.version.collectAsState()
	var span by remember { mutableStateOf(1) }
	val days = remember(version) { repo.days().associateBy { it.date } }
	Screen {
		WatchHead(nav)
		ChipRow {
			Pill(tr("Day"), on = span == 1) { span = 1 }
			Pill(tr("Week"), on = span == 7) { span = 7 }
			Pill(tr("Month"), on = span == 30) { span = 30 }
		}
		val dates = Format.lastDays(repo.today(), span)
		val list = dates.mapNotNull { days[it] }
		val today = days[repo.today()] ?: days.values.maxByOrNull { it.date }
		if (today == null) {
			Empty("heart_pulse", tr("Nothing from the watch yet"))
			return@Screen
		}
		if (span == 1) DayBody(today) else SpanBody(list, dates)
		val stepDates = Format.lastDays(repo.today(), if (span == 30) 30 else 7)
		Panel {
			CardTop(Format.count(if (span == 1) today.steps else list.map { it.steps }.average().toInt()), (if (span == 1) tr("steps") else tr("steps a day")) + (if (today.pai > 0) " · PAI ${today.pai}" else ""))
			val values = stepDates.map { days[it]?.steps ?: 0 }
			val most = maxOf(STEPS_GOAL, values.maxOrNull() ?: 0).toFloat()
			Bars(values.map { BarValue(it / most, low = it < STEPS_GOAL / 3) }, if (span == 30) stepDates.map { "" } else stepDates.map(Format::letter), height = 54)
		}
		val extra = listOfNotNull(
			today.calories.takeIf { it > 0 }?.let { "$it kcal" to tr("Calories") },
			today.distance.takeIf { it > 0 }?.let { "%.1f km".format(java.util.Locale.ROOT, it / 1000.0) to tr("Distance") },
			today.paiToday.takeIf { it > 0 }?.let { "$it" to tr("PAI today") },
		)
		if (extra.isNotEmpty()) Facts(*extra.toTypedArray())
	}
}

@Composable
private fun DayBody(d: WatchDay) {
	Panel {
		val now = if (d.last > 0) d.last else d.heartMean
		CardTop(if (now > 0) "$now" else "–", listOfNotNull(
			"bpm",
			d.resting.takeIf { it > 0 }?.let { tr("resting %d", it) },
			d.max.takeIf { it > 0 }?.let { if (d.maxAt > 0) tr("max %1\$d at %2\$s", it, Format.clock(d.maxAt)) else tr("max %d", it) },
		).joinToString(" · "))
		Chart(d.heart, Metric.heart)
	}
	if (d.stress.any { it > 0 }) Panel {
		CardTop(if (d.stressNow > 0) "${d.stressNow}" else "–", tr("stress · day %d", d.stressDay))
		Chart(d.stress, Metric.stress, low = 0.0)
	}
	Facts(
		(if (d.oxygenNow > 0) "${d.oxygenNow} %" else "–") to "SpO₂",
		(if (d.hrv > 0) "${d.hrv} ms" else "–") to "HRV",
		(if (d.temperatureDay > 0) "%.1f°".format(java.util.Locale.ROOT, d.temperatureDay) else "–") to tr("Skin"),
	)
}

@Composable
private fun SpanBody(list: List<WatchDay>, dates: List<String>) {
	val byDate = list.associateBy { it.date }
	fun series(value: (WatchDay) -> Number) = dates.map { d -> byDate[d]?.let { value(it).toDouble() } ?: 0.0 }
	Panel {
		val resting = list.mapNotNull { it.resting.takeIf { r -> r > 0 } }
		CardTop(if (resting.isEmpty()) "–" else "${resting.average().toInt()}", tr("bpm resting · max %d", list.maxOfOrNull { it.max } ?: 0))
		Chart(series { it.resting }, Metric.heart)
	}
	val stress = list.mapNotNull { it.stressDay.takeIf { s -> s > 0 } }
	if (stress.isNotEmpty()) Panel {
		CardTop("${stress.average().toInt()}", tr("stress a day"))
		Chart(series { it.stressDay }, Metric.stress, low = 0.0)
	}
	fun avg(values: List<Double>) = values.filter { it > 0 }.let { if (it.isEmpty()) 0.0 else it.average() }
	val oxygen = avg(list.map { it.oxygenDay.toDouble() })
	val hrv = avg(list.map { it.hrv.toDouble() })
	val skin = avg(list.map { it.temperatureDay })
	Facts(
		(if (oxygen > 0) "${oxygen.toInt()} %" else "–") to "SpO₂",
		(if (hrv > 0) "${hrv.toInt()} ms" else "–") to "HRV",
		(if (skin > 0) "%.1f°".format(java.util.Locale.ROOT, skin) else "–") to tr("Skin"),
	)
}

/** mockup screen 5: findings, then the headache days next to the others */
@Composable
fun InsightsScreen(app: App, nav: Nav) {
	val repo = app.repo
	val version by repo.version.collectAsState()
	var period by remember { mutableStateOf(90) }
	val result = remember(version, period, dev.pshell.lib.ui.Lang.code) { Insights.compute(repo.facts(), repo.today(), period) }
	Screen {
		WatchHead(nav)
		ChipRow {
			Pill(tr("30 days"), on = period == 30) { period = 30 }
			Pill(tr("90 days"), on = period == 90) { period = 90 }
			Pill(tr("Year"), on = period == 365) { period = 365 }
		}
		if (result.headaches == 0) {
			Empty("head_flash_outline", tr("No headache in this time"))
			return@Screen
		}
		for (f in result.findings) Row(
			Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface).padding(14.dp),
			horizontalArrangement = Arrangement.spacedBy(12.dp),
		) {
			Glyph(f.icon, 22f, Theme.colors.primary, Modifier.padding(top = 2.dp))
			Column(Modifier.weight(1f)) {
				Text(tr(f.title), Modifier.padding(bottom = 3.dp), color = Theme.colors.fg, style = Theme.text(14.5f, 700))
				Text(f.text, color = Theme.colors.muted, style = Theme.text(13f))
				val share = Regex("^(\\d+) (?:of|von) (\\d+)").find(f.text)?.groupValues?.let { it[1].toFloat() / it[2].toFloat() }
				if (share != null) Meter(share, Theme.colors.pink)
			}
		}
		Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 18.dp, bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
			Text(tr("Headache"), Modifier.width(64.dp), color = Theme.colors.pink, style = Theme.text(11f), textAlign = TextAlign.End)
			Text(tr("Other"), Modifier.width(64.dp), color = Theme.colors.muted, style = Theme.text(11f), textAlign = TextAlign.End)
		}
		Panel(tight = true) {
			for (row in result.rows) {
				if (row.headache == null && row.other == null) continue
				Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					Text(tr(row.label), Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(13f))
					Text(show(row.key, row.headache), Modifier.width(64.dp), color = Theme.colors.pink, style = Theme.text(13f, 700), textAlign = TextAlign.End)
					Text(show(row.key, row.other), Modifier.width(64.dp), color = Theme.colors.fg, style = Theme.text(13f), textAlign = TextAlign.End)
				}
			}
		}
		Muted(tr("%1\$d headache days of %2\$d", result.headaches, result.days), Modifier.padding(start = 6.dp))
	}
}

private fun show(key: String, value: Double?): String = when {
	value == null -> "–"
	key == "sleep" -> Format.hm(value.toInt())
	key == "water" -> Format.litres((value / 50).toInt() * 50)
	key == "screen" -> Format.duration(value.toLong())
	key == "swing" -> "%.1f hPa".format(java.util.Locale.ROOT, value)
	else -> Math.round(value).toString()
}
