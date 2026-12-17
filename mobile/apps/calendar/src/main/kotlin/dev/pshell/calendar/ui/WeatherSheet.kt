package dev.pshell.calendar.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.calendar.App
import dev.pshell.calendar.data.Alert
import dev.pshell.calendar.data.Radar
import dev.pshell.calendar.data.Text as Say
import dev.pshell.calendar.data.Weather
import dev.pshell.lib.ui.Bar
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.KitSheet
import dev.pshell.lib.ui.KitCard
import dev.pshell.lib.ui.CardLook
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** The Today card's sheet: now, warnings, the next hours and the week (no map). */
@Composable
fun WeatherSheet(w: Weather, now: LocalDateTime, onDismiss: () -> Unit) {
	KitSheet(onDismiss, w.place.name) {
		// .wxhero
		Column(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
			Text(Weather.deg(w.temp), color = Theme.colors.fg, style = Theme.text(64f, 200, (-3).sp).copy(lineHeight = 64.sp))
			val parts = listOfNotNull(w.text, w.feels?.let { tr("feels like %s", Weather.deg(it)) }, w.today?.let { Weather.deg(it.max) + " / " + Weather.deg(it.min) })
			Text(parts.joinToString(" · "), Modifier.padding(top = 6.dp), color = Theme.colors.muted, style = Theme.text(14f), textAlign = TextAlign.Center)
		}
		for (alert in w.alerts.filter { it.expires == null || it.expires.isAfter(now) }.take(3)) WarnCard(alert, now.toLocalDate())

		KitCard(look = CardLook.Flat) {
			val later = w.from(now).drop(1).filterIndexed { i, _ -> i % 2 == 0 }.take(5)
			val first = w.from(now).firstOrNull()
			Hours(listOfNotNull(first?.let { Triple(tr("Now"), w.icon, Weather.deg(w.temp)) }) + later.map { Triple(it.at.hour.toString(), it.icon, Weather.deg(it.temp)) })
		}

		val days = w.days.filter { !it.date.isBefore(now.toLocalDate()) }.take(7)
		if (days.isNotEmpty()) {
			val low = days.minOf { it.min }
			val high = days.maxOf { it.max }
			val span = (high - low).coerceAtLeast(1.0)
			KitCard(Modifier.padding(top = 8.dp), look = CardLook.Flat, padding = 8.dp) {
				for (day in days) {
					// .wk
					Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
						Text(if (day.date == now.toLocalDate()) tr("Today") else Say.weekday(day.date), Modifier.width(44.dp), color = Theme.colors.muted, style = Theme.text(13.5f), maxLines = 1)
						Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) { Glyph(day.icon, 19f) }
						Text(if (day.rain >= 30) "${day.rain} %" else "", Modifier.width(34.dp), color = Theme.colors.blue, style = Theme.text(11.5f))
						Text(Weather.deg(day.min), Modifier.width(30.dp), color = Theme.colors.muted, style = Theme.text(13.5f), textAlign = TextAlign.End)
						Range(((day.min - low) / span).toFloat(), ((day.max - low) / span).toFloat(), Modifier.weight(1f))
						Text(Weather.deg(day.max), Modifier.width(30.dp), color = Theme.colors.fg, style = Theme.text(13.5f))
					}
				}
			}
		}
	}
}

/** `.wk .rng`: the day's low to high on the week's scale */
@Composable
private fun Range(from: Float, to: Float, modifier: Modifier) {
	Box(modifier.height(5.dp).clip(RoundedCornerShape(3.dp)).background(Theme.colors.surface3)) {
		Row(Modifier.fillMaxWidth()) {
			if (from > 0f) Box(Modifier.weight(from).height(5.dp))
			Box(
				Modifier.weight((to - from).coerceAtLeast(0.04f)).height(5.dp).clip(RoundedCornerShape(3.dp))
					.background(Brush.horizontalGradient(listOf(Theme.colors.blue, Theme.colors.amber))),
			)
			if (to < 1f) Box(Modifier.weight(1f - to).height(5.dp))
		}
	}
}

/** `.warn-card`: a warning of the DWD */
@Composable
private fun WarnCard(alert: Alert, today: LocalDate) {
	Row(
		Modifier.padding(vertical = 12.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Theme.colors.amber.copy(alpha = 0.13f)).padding(horizontal = 14.dp, vertical = 12.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Glyph("alert_outline", 24f, Theme.colors.amber)
		Column {
			Text(alert.event, color = Theme.colors.fg, style = Theme.text(14f, 700))
			val span = listOfNotNull(alert.onset?.let { at(it, today) }, alert.expires?.let { at(it, today) }).joinToString(" – ")
			if (span.isNotEmpty()) Text(span, color = Theme.colors.fg, style = Theme.text(13f))
		}
	}
}

/** "Tonight 22:00", "Wed 09:00", "15:00" */
private fun at(time: LocalDateTime, today: LocalDate): String = when (time.toLocalDate()) {
	today -> if (time.hour >= 18) tr("Tonight %s", Say.time(time)) else Say.time(time)
	else -> Say.weekday(time.toLocalDate()) + " " + Say.time(time)
}

/** A city, or the phone's place. */
@Composable
fun PlaceForm(app: App, shell: Shell, done: () -> Unit) {
	var city by remember { mutableStateOf("") }
	var busy by remember { mutableStateOf(false) }
	val scope = rememberCoroutineScope()
	Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
		Field(city, { city = it }, tr("City"), icon = "magnify", onDone = {
			if (city.isNotBlank()) scope.launch { if (app.repo.setCity(city)) done() }
		})
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Btn(tr("Current location"), {
				if (!busy) {
					busy = true
					shell.locate { granted ->
						if (granted) scope.launch {
							if (app.repo.useHere()) done()
							busy = false
						} else busy = false
					}
				}
			}, primary = false, icon = "crosshairs_gps", height = 40.dp, size = 13.5f, padding = 16.dp)
			if (city.isNotBlank()) Btn(tr("Save"), { scope.launch { if (app.repo.setCity(city)) done() } }, height = 40.dp, size = 13.5f, padding = 16.dp)
		}
	}
}
