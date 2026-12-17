package dev.pshell.calendar.data

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.roundToInt

/** Where the weather is for: a city typed in or the phone's own place. */
data class Place(val name: String, val lat: Double, val lon: Double)

data class Hour(val at: LocalDateTime, val temp: Double, val code: Int, val day: Boolean, val rain: Int, val mm: Double) {
	val icon get() = Weather.icon(code, day)
	val wet get() = mm >= 0.2 || rain >= 60
}

data class Day(val date: LocalDate, val code: Int, val max: Double, val min: Double, val rain: Int) {
	val icon get() = Weather.icon(code, true)
}

data class Alert(val event: String, val headline: String, val onset: LocalDateTime?, val expires: LocalDateTime?, val severity: String)

/**
 * Open-Meteo, as the shell's Weather.qml asks it (no key), plus the
 * warnings of the DWD through Bright Sky.
 */
data class Weather(
	val place: Place,
	val temp: Double,
	val feels: Double?,
	val code: Int,
	val day: Boolean,
	val hours: List<Hour>,
	val days: List<Day>,
	val alerts: List<Alert> = emptyList(),
	val fetched: Long = 0,
) {
	val icon get() = icon(code, day)
	val text get() = describe(code)
	val today: Day? get() = days.firstOrNull()

	/** the hours from the one now on */
	fun from(now: LocalDateTime): List<Hour> = hours.filter { !it.at.isBefore(now.withMinute(0).withSecond(0).withNano(0)) }

	/** the first wet hour from now within [within] hours */
	fun rainFrom(now: LocalDateTime, within: Long = 24): Hour? = from(now).takeWhile { it.at.isBefore(now.plusHours(within)) }.firstOrNull { it.wet }

	/** the last dry hour before rain, from now on (null: wet now) */
	fun dryUntil(now: LocalDateTime): Hour? = rainFrom(now)?.takeIf { it.at.isAfter(now) }

	/** the hour nearest to [at] */
	fun at(at: LocalDateTime): Hour? = hours.minByOrNull { kotlin.math.abs(java.time.Duration.between(it.at, at).toMinutes()) }
		?.takeIf { kotlin.math.abs(java.time.Duration.between(it.at, at).toHours()) <= 1 }

	companion object {
		fun url(lat: Double, lon: Double) = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
			"&current=temperature_2m,apparent_temperature,weather_code,is_day" +
			"&hourly=temperature_2m,weather_code,is_day,precipitation_probability,precipitation" +
			"&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
			"&timezone=auto&forecast_days=8"

		fun geocodeUrl(city: String) =
			"https://geocoding-api.open-meteo.com/v1/search?name=${java.net.URLEncoder.encode(city, "UTF-8")}&count=1&language=en&format=json"

		fun alertsUrl(lat: Double, lon: Double) = "https://api.brightsky.dev/alerts?lat=$lat&lon=$lon"

		fun parse(json: JsonElement?, place: Place, fetched: Long = 0): Weather? {
			val current = json["current"]
			val temp = current["temperature_2m"].num ?: return null
			val hourly = json["hourly"]
			val times = hourly["time"].list
			val hours = times.mapIndexedNotNull { i, time ->
				val at = Times.parse(time.str) ?: return@mapIndexedNotNull null
				Hour(
					at, hourly["temperature_2m"].list.getOrNull(i).num ?: return@mapIndexedNotNull null,
					hourly["weather_code"].list.getOrNull(i).num?.toInt() ?: 3, (hourly["is_day"].list.getOrNull(i).num ?: 1.0) >= 1.0,
					hourly["precipitation_probability"].list.getOrNull(i).num?.roundToInt() ?: 0, hourly["precipitation"].list.getOrNull(i).num ?: 0.0,
				)
			}
			val daily = json["daily"]
			val days = daily["time"].list.mapIndexedNotNull { i, time ->
				val date = runCatching { LocalDate.parse(time.str) }.getOrNull() ?: return@mapIndexedNotNull null
				Day(
					date, daily["weather_code"].list.getOrNull(i).num?.toInt() ?: 3,
					daily["temperature_2m_max"].list.getOrNull(i).num ?: return@mapIndexedNotNull null,
					daily["temperature_2m_min"].list.getOrNull(i).num ?: return@mapIndexedNotNull null,
					daily["precipitation_probability_max"].list.getOrNull(i).num?.roundToInt() ?: 0,
				)
			}
			return Weather(place, temp, current["apparent_temperature"].num, current["weather_code"].num?.toInt() ?: 3,
				(current["is_day"].num ?: 1.0) >= 1.0, hours, days, fetched = fetched)
		}

		fun place(json: JsonElement?): Place? {
			val result = json["results"].list.firstOrNull() ?: return null
			return Place(result["name"].str, result["latitude"].num ?: return null, result["longitude"].num ?: return null)
		}

		/** Bright Sky's `alerts` (the DWD's warnings) */
		fun alerts(json: JsonElement?): List<Alert> = json["alerts"].list.map {
			Alert(
				it[if (Lang.de) "event_de" else "event_en"].str.ifEmpty { it[if (Lang.de) "event_en" else "event_de"].str }.replaceFirstChar { c -> c.uppercase() },
				it[if (Lang.de) "headline_de" else "headline_en"].str.ifEmpty { it[if (Lang.de) "headline_en" else "headline_de"].str },
				Times.parse(it["onset"].str), Times.parse(it["expires"].str), it["severity"].str,
			)
		}.filter { it.event.isNotBlank() }

		fun describe(code: Int) = when (code) {
			0 -> tr("Clear sky")
			1 -> tr("Mainly clear")
			2 -> tr("Partly cloudy")
			3 -> tr("Overcast")
			45, 48 -> tr("Fog")
			51, 53, 55, 56, 57 -> tr("Drizzle")
			61, 63, 65, 66, 67, 80, 81, 82 -> tr("Rain")
			71, 73, 75, 77, 85, 86 -> tr("Snow")
			95, 96, 99 -> tr("Thunderstorm")
			else -> tr("Cloudy")
		}

		fun icon(code: Int, day: Boolean = true) = when (code) {
			0 -> if (day) "weather_sunny" else "weather_night"
			1, 2 -> if (day) "weather_partly_cloudy" else "weather_night_partly_cloudy"
			3 -> "weather_cloudy"
			45, 48 -> "weather_fog"
			51, 53, 55, 56, 57, 61, 80 -> "weather_rainy"
			63, 65, 66, 67, 81, 82 -> "weather_pouring"
			71, 73, 75, 77, 85, 86 -> "weather_snowy"
			95, 96, 99 -> "weather_lightning"
			else -> "weather_cloudy"
		}

		fun deg(value: Double) = "${value.roundToInt()}°".replace("-", "−")
	}
}
