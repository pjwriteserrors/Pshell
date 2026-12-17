package dev.pshell.mind.ui

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Chip
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.mind.App
import dev.pshell.mind.data.CheckIn
import dev.pshell.mind.data.DayFacts
import dev.pshell.mind.data.MOODS
import dev.pshell.mind.data.Pattern
import dev.pshell.mind.data.Patterns
import dev.pshell.mind.data.dailyMood
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.roundToInt

private val PERIODS = listOf(30, 90, 365)

private fun periodLabel(days: Int) = when (days) {
	30 -> tr("30 days")
	90 -> tr("90 days")
	365 -> tr("Year")
	else -> tr("%d days", days)
}

@Composable
private fun SubNav(year: Boolean, onYear: (Boolean) -> Unit) {
	Row(Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(CircleShape).background(Theme.colors.surface).padding(4.dp)) {
		for ((isYear, label) in listOf(true to tr("Year"), false to tr("Patterns"))) {
			val on = isYear == year
			Text(
				label, Modifier.weight(1f).clip(CircleShape).background(if (on) Theme.colors.surface3 else Theme.colors.surface).clickable { onYear(isYear) }.padding(vertical = 8.dp),
				color = if (on) Theme.colors.fg else Theme.colors.muted, style = Theme.text(13.5f, if (on) 600 else 400), textAlign = TextAlign.Center,
			)
		}
	}
}

@Composable
fun InsightsScreen(app: App, nav: Nav) {
	val entries by app.repo.entries.collectAsState()
	val facts by app.repo.facts.collectAsState()
	var yearView by rememberSaveable { mutableStateOf(true) }
	var year by rememberSaveable { mutableIntStateOf(LocalDate.now().year) }
	var period by rememberSaveable { mutableIntStateOf(90) }
	val moods = remember(entries) { dailyMood(entries) }
	val years = remember(moods) { (moods.keys.map { it.year } + LocalDate.now().year).distinct().sortedDescending() }
	Body {
		Head(tr("Insights")) {
			if (yearView && years.size > 1) Box(Modifier.clip(CircleShape).clickable { year = years[(years.indexOf(year) + 1) % years.size] }) { Chip("$year", "chevron_left") }
		}
		SubNav(yearView) { yearView = it }
		if (yearView) YearCard(year, moods) { nav.push(Page.Day(it)) }
		else {
			@OptIn(ExperimentalLayoutApi::class)
			FlowRow(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				for (days in PERIODS) Pick(periodLabel(days), days == period) { period = days }
			}
			val patterns = remember(moods, facts, period) { Patterns.compute(moods, facts, tagsByDay(entries), LocalDate.now().minusDays(period.toLong())) }
			if (patterns.isNotEmpty()) Card(tight = true) {
				for ((i, p) in patterns.withIndex()) {
					if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 8.dp), color = Theme.colors.line, thickness = 1.dp)
					PatternRow(p) { nav.push(Page.Pattern(p.key, period)) }
				}
			}
		}
	}
}

@Composable
private fun YearCard(year: Int, moods: Map<LocalDate, Double>, onDay: (LocalDate) -> Unit) {
	val today = LocalDate.now()
	Card(modifier = Modifier) {
		Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
			Box(Modifier.width(16.dp))
			for (m in "JFMAMJJASOND") Text("$m", Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(10f), textAlign = TextAlign.Center)
		}
		for (d in 1..31) {
			Row(Modifier.padding(top = 2.5.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
				Text(if (d == 1 || d % 5 == 0) "$d" else "", Modifier.width(16.dp), color = Theme.colors.faint, style = Theme.text(8.5f).copy(lineHeight = 11.sp))
				for (month in 1..12) {
					val ym = YearMonth.of(year, month)
					val day = if (d <= ym.lengthOfMonth()) ym.atDay(d) else null
					val mood = day?.let { moods[it] }
					val color = when {
						day == null || day.isAfter(today) && mood == null -> if (day == null) Theme.colors.surface else Theme.colors.surface3.copy(alpha = 0.4f)
						mood != null -> moodColor(mood.roundToInt())
						else -> Theme.colors.surface3
					}
					Box(
						Modifier.weight(1f).height(11.dp).clip(RoundedCornerShape(3.dp)).background(color)
							.then(if (mood != null) Modifier.clickable { onDay(day!!) } else Modifier),
					)
				}
			}
		}
		Row(Modifier.padding(top = 12.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			for (m in 1..5) Face(m, 18.dp)
			Box(Modifier.weight(1f))
			val values = moods.filterKeys { it.year == year }.values
			if (values.isNotEmpty()) {
				Text("%.1f".format(values.average()), color = Theme.colors.fg, style = Theme.text(16f, 700))
				Text(tr("avg"), color = Theme.colors.muted, style = Theme.text(12f))
			}
		}
	}
}

@Composable
private fun PatternRow(p: Pattern, onClick: () -> Unit) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 9.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) { Glyph(p.factor.icon, 18f) }
		Column(Modifier.weight(1f)) {
			Text(tr(p.factor.title), color = Theme.colors.fg, style = Theme.text(14f, 600), maxLines = 1)
			Text("${tr(p.factor.source)} · ${p.days} ${tr(p.factor.unit)}", color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1)
		}
		val neg = p.effect < 0
		val color = moodColor(if (neg) 1 else 4)
		Box(Modifier.size(64.dp, 12.dp), contentAlignment = Alignment.Center) {
			Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Theme.colors.surface3))
			Row(Modifier.fillMaxWidth().height(6.dp)) {
				val half = (abs(p.effect) / 1.5).coerceAtMost(1.0).toFloat()
				if (neg) {
					Box(Modifier.weight(1f - half + 0.0001f))
					Box(Modifier.weight(half + 0.0001f).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(color))
					Box(Modifier.weight(1f))
				} else {
					Box(Modifier.weight(1f))
					Box(Modifier.weight(half + 0.0001f).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(color))
					Box(Modifier.weight(1f - half + 0.0001f))
				}
			}
			Box(Modifier.width(1.dp).height(12.dp).background(Theme.colors.faint))
		}
		Text(Patterns.signed(p.effect), Modifier.width(34.dp), color = color, style = Theme.text(13f, 600), textAlign = TextAlign.End)
	}
}

@Composable
fun PatternScreen(app: App, nav: Nav, page: Page.Pattern) {
	val entries by app.repo.entries.collectAsState()
	val facts by app.repo.facts.collectAsState()
	val moods = remember(entries) { dailyMood(entries) }
	val from = LocalDate.now().minusDays(page.days.toLong())
	val pattern = remember(moods, facts) { Patterns.compute(moods, facts, tagsByDay(entries), from).firstOrNull { it.key == page.key } }
	Body {
		dev.pshell.lib.ui.BackHeader(pattern?.factor?.title?.let { tr(it) } ?: "", nav::pop)
		if (pattern == null) return@Body
		val color = moodColor(if (pattern.effect < 0) 1 else 4)
		Column(Modifier.padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 14.dp)) {
			Text(Patterns.signed(pattern.effect), color = color, style = Theme.text(42f, 700, (-1).sp))
			Text(tr("%d %s · %.1f against %.1f", pattern.days, tr(pattern.factor.unit), pattern.with, pattern.without), color = Theme.colors.muted, style = Theme.text(13f))
		}
		val buckets = remember(pattern, moods, facts) { Patterns.buckets(pattern.factor, moods, facts, from) }
		val bars = if (buckets.any { it.second != null }) buckets.map { it.first.label to it.second }
		else listOf(tr("With") to pattern.with, tr("Without") to pattern.without)
		Card {
			Row(Modifier.fillMaxWidth().height(168.dp), horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.Bottom) {
				for ((label, value) in bars) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
					Text(value?.let { "%.1f".format(it) } ?: "–", color = Theme.colors.fg, style = Theme.text(12.5f, 600))
					Box(
						Modifier.size(34.dp, ((value ?: 0.0) / 5 * 120).dp).clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp, bottomStart = 4.dp, bottomEnd = 4.dp))
							.background(value?.let { moodColor(it.roundToInt()) } ?: Theme.colors.surface3),
					)
					Text(label, color = Theme.colors.muted, style = Theme.text(11.5f))
				}
			}
		}
		pattern.factor.metric?.let { metric -> Lines(moods, facts, metric, pattern.factor.title.substringBefore(' ').let { if (pattern.factor.key == "sleep") tr("Sleep") else tr(pattern.factor.title) }) }
		Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			Chip(tr(pattern.factor.source), pattern.factor.icon)
			Chip(periodLabel(page.days))
		}
	}
}

/** The factor's number and the mood over the last 30 days, each on its own scale. */
@Composable
private fun Lines(moods: Map<LocalDate, Double>, facts: Map<LocalDate, DayFacts>, metric: (DayFacts) -> Double?, name: String) {
	val today = LocalDate.now()
	val days = (29 downTo 0).map { today.minusDays(it.toLong()) }
	val values = days.map { d -> facts[d]?.let(metric) }
	val mood = days.map { moods[it] }
	if (values.count { it != null } < 3) return
	val blue = Theme.colors.blue
	val green = moodColor(4)
	Card {
		Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
			Legend(name, blue)
			Legend(tr("Mood"), green)
			Box(Modifier.weight(1f))
			Text(tr("30 days"), color = Theme.colors.muted, style = Theme.text(12f))
		}
		Canvas(Modifier.fillMaxWidth().height(96.dp)) {
			fun line(list: List<Double?>, color: androidx.compose.ui.graphics.Color) {
				val known = list.filterNotNull()
				if (known.size < 2) return
				val lo = known.min()
				val hi = known.max().let { if (it - lo < 1e-6) lo + 1 else it }
				val path = Path()
				var started = false
				list.forEachIndexed { i, v ->
					if (v == null) return@forEachIndexed
					val p = Offset(i * size.width / (list.size - 1), size.height - ((v - lo) / (hi - lo)).toFloat() * (size.height - 6) - 3)
					if (!started) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
					started = true
				}
				drawPath(path, color, style = Stroke(2.dp.toPx()))
			}
			line(values, blue)
			line(mood, green)
		}
	}
}

@Composable
private fun Legend(text: String, color: androidx.compose.ui.graphics.Color) {
	Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		Box(Modifier.size(10.dp, 3.dp).clip(RoundedCornerShape(2.dp)).background(color))
		Text(text, color = Theme.colors.fg, style = Theme.text(12f))
	}
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DayScreen(app: App, nav: Nav, page: Page.Day) {
	val entries by app.repo.entries.collectAsState()
	val facts by app.repo.facts.collectAsState()
	val list = entries.filter { it.day() == page.date }.sortedBy { it.at }
	val checkIns = list.filterIsInstance<CheckIn>()
	val written = list.filter { it !is CheckIn }
	val f = facts[page.date]
	Body {
		dev.pshell.lib.ui.BackHeader(shortDay(page.date), nav::pop)
		if (checkIns.isNotEmpty()) Card(modifier = Modifier) {
			for ((i, c) in checkIns.withIndex()) {
				if (i > 0) HorizontalDivider(color = Theme.colors.line, thickness = 1.dp)
				Row(
					Modifier.fillMaxWidth().combinedClickable(onClick = {}, onLongClick = { app.repo.delete(c.id); app.repo.say(tr("Deleted")) }).padding(vertical = 9.dp),
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
				) {
					Box(Modifier.width(22.dp)) { Glyph(entryIcon(c), 20f, Theme.colors.muted) }
					Column(Modifier.weight(1f)) {
						Text("${slotLabel(c.slot)} · ${tr(MOODS[c.mood - 1])}", color = Theme.colors.fg, style = Theme.text(15f, 600))
						Text((listOf(clock(c.at)) + listOfNotNull(c.feelings.joinToString(", ") { tr(it) }.lowercase().ifEmpty { null }, c.tags.joinToString(", ") { tr(it) }.ifEmpty { null })).joinToString(" · "),
							color = Theme.colors.muted, style = Theme.text(12.5f))
						if (c.note.isNotBlank()) Text(c.note, Modifier.padding(top = 4.dp), color = Theme.colors.fg, style = Theme.text(13.5f))
					}
					Face(c.mood, 34.dp)
				}
			}
		}
		if (f != null) {
			val tiles = listOfNotNull(
				f.sleepMin?.let { Triple("sleep", tr("%d h %d", it / 60, it % 60), tr("Sleep")) },
				f.hrv?.let { Triple("heart_pulse", tr("%d ms", it), "HRV") },
				f.stress?.let { Triple("thermometer", "$it", tr("Stress")) },
				f.steps?.let { Triple("walk", "%,d".format(Lang.locale, it), tr("Steps")) },
				f.events?.let { Triple("calendar", "$it", tr("Events")) },
				f.screenSec?.let { Triple("cellphone", tr("%d h %d", it / 3600, it % 3600 / 60), tr("Screen")) },
				f.training?.let { Triple("dumbbell", if (it) tr("Yes") else "–", tr("Training")) },
				f.headache?.let { Triple("heart_pulse", if (it) tr("Yes") else tr("No"), tr("Headache")) },
				f.kcal?.let { Triple("coffee_outline", "%,d".format(Lang.locale, it.roundToInt()), "kcal") },
			)
			@OptIn(ExperimentalLayoutApi::class)
			FlowRow(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = 4) {
				for ((icon, value, label) in tiles) Column(
					Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface).padding(vertical = 10.dp, horizontal = 6.dp),
					horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
				) {
					Glyph(icon, 17f, Theme.colors.muted)
					Text(value, color = Theme.colors.fg, style = Theme.text(14f, 600), maxLines = 1)
					Text(label, color = Theme.colors.muted, style = Theme.text(10.5f))
				}
			}
		}
		if (written.isNotEmpty()) {
			Label(tr("Written"))
			for (e in written) JournalCard(e) { open(nav, e) }
		}
	}
}
