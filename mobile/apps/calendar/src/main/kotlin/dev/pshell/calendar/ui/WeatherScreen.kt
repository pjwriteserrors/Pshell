package dev.pshell.calendar.ui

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
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Bar
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** Mockup screen 6: now, warnings, the next hours, the rain radar and the week. */
@Composable
fun WeatherScreen(app: App, shell: Shell) {
	val repo = app.repo
	val weather by repo.weather.collectAsState()
	val radar by repo.radar.collectAsState()
	var placing by remember { mutableStateOf(false) }
	val minute = rememberMinute()
	val now = remember(minute) { LocalDateTime.now() }
	val scope = rememberCoroutineScope()

	Body(onRefresh = { scope.launch { repo.refreshWeather() } }) {
		Title(weather?.place?.name ?: "Weather", "Weather") { IconBtn("map_marker_radius_outline") { placing = true } }
		val w = weather
		if (w == null) {
			PlaceForm(app, shell) {}
			return@Body
		}
		// .wxhero
		Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
			Text(Weather.deg(w.temp), color = Theme.colors.fg, style = Theme.text(64f, 200, (-3).sp).copy(lineHeight = 64.sp))
			val parts = listOfNotNull(w.text, w.feels?.let { "feels like " + Weather.deg(it) }, w.today?.let { Weather.deg(it.max) + " / " + Weather.deg(it.min) })
			Text(parts.joinToString(" · "), Modifier.padding(top = 6.dp), color = Theme.colors.muted, style = Theme.text(14f), textAlign = TextAlign.Center)
		}
		for (alert in w.alerts.filter { it.expires == null || it.expires.isAfter(now) }.take(3)) WarnCard(alert, now.toLocalDate())

		Card {
			val later = w.from(now).drop(1).filterIndexed { i, _ -> i % 2 == 0 }.take(5)
			val first = w.from(now).firstOrNull()
			Hours(listOfNotNull(first?.let { Triple("Now", w.icon, Weather.deg(w.temp)) }) + later.map { Triple(it.at.hour.toString(), it.icon, Weather.deg(it.temp)) })
		}

		// .radar
		Box(Modifier.fillMaxWidth().height(120.dp)) {
			val frame = radar
			MapView(w.place.lat, w.place.lon, 7, Modifier.fillMaxWidth().height(120.dp), pin = null, overlay = frame?.let { f -> { z: Int, x: Int, y: Int -> Radar.tile(f, z, x, y) } }) {
				Me()
				val rain = w.rainFrom(now, 24)
				Row(
					Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
				) {
					val hours = rain?.let { ChronoUnit.HOURS.between(now.withMinute(0), it.at).toInt() }
					val label = when {
						rain == null -> "Dry for 24 h"
						hours!! <= 0 -> "Rain now"
						else -> "Rain in $hours h"
					}
					Text(label, color = Theme.colors.fg, style = Theme.text(11.5f))
					if (rain != null && hours!! > 0) {
						Bar(hours / 24f, Modifier.weight(1f).height(4.dp))
						Text(Say.time(rain.at), color = Theme.colors.fg, style = Theme.text(11.5f))
					}
				}
			}
		}

		val days = w.days.filter { it.date.isAfter(now.toLocalDate()) }
		if (days.isNotEmpty()) {
			val low = days.minOf { it.min }
			val high = days.maxOf { it.max }
			val span = (high - low).coerceAtLeast(1.0)
			Card(tight = true, modifier = Modifier.padding(top = 12.dp)) {
				for (day in days) {
					// .wk
					Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
						Text(Say.weekday(day.date), Modifier.width(36.dp), color = Theme.colors.muted, style = Theme.text(13.5f))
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
	if (placing) Ask("Place", "Done", { placing = false }, { placing = false }, dismiss = null) {
		PlaceForm(app, shell) { placing = false }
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
	today -> if (time.hour >= 18) "Tonight " + Say.time(time) else Say.time(time)
	else -> Say.weekday(time.toLocalDate()) + " " + Say.time(time)
}

/** A city, or the phone's place. */
@Composable
private fun PlaceForm(app: App, shell: Shell, done: () -> Unit) {
	var city by remember { mutableStateOf("") }
	var busy by remember { mutableStateOf(false) }
	val scope = rememberCoroutineScope()
	Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
		Field(city, { city = it }, "City", icon = "magnify", onDone = {
			if (city.isNotBlank()) scope.launch { if (app.repo.setCity(city)) done() }
		})
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Btn("Current location", {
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
			if (city.isNotBlank()) Btn("Save", { scope.launch { if (app.repo.setCity(city)) done() } }, height = 40.dp, size = 13.5f, padding = 16.dp)
		}
	}
}
