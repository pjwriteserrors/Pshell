package dev.pshell.printer.data

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.isNull
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

// The spools at home and what each print takes of them: core's
// `/api/smarthome/filament` (pshell_core/filament.py, docs/core.md
// "Filament"), beside the printer. One spool in the printer at a time.

data class SpoolLog(val at: Long, val kind: String, val grams: Double, val name: String) {
	/** a print that did not finish (core adds ` · <result>` to its name) */
	val failed: Boolean get() = kind == "print" && name.contains(" · ")
}

data class Spool(
	val id: String, val material: String, val base: String, val colour: Int, val name: String, val brand: String,
	val net: Double, val left: Double, val tare: Double?, val price: Double, val profile: String, val opened: String?, val dried: String?,
	val note: String, val created: Long, val weighed: Long?, val log: List<SpoolLog>, val percent: Double, val value: Double,
	val loaded: Boolean, val low: Boolean, val empty: Boolean, val dry: Boolean, val fits: List<String>,
) {
	/** `Galaxy Black`, else the material */
	val label: String get() = name.ifEmpty { material.ifEmpty { tr("Spool") } }

	/** never opened and still full */
	val sealed: Boolean get() = opened == null && left >= net - 1
}

data class FilamentSettings(val low: Double, val buffer: Double, val warn: Double, val pauseBy: String, val kwh: Double, val plug: String, val dryDays: Int)

data class PrintSpool(val spool: String, val grams: Double, val colour: Int)

data class PrintRecord(
	val name: String, val started: Long, val ended: Long, val result: String, val grams: Double, val spools: List<PrintSpool>,
	val cost: Double, val kwh: Double?, val power: Double?,
) {
	val finished: Boolean get() = result == "finished"

	/** filament and power */
	val total: Double get() = cost + (power ?: 0.0)
}

data class PlanSegment(val spool: String, val from: Int, val to: Int)

data class Swap(val layer: Int, val seconds: Double, val spool: String, val change: Boolean, val secondsAhead: Double?, val at: Long?, val done: Boolean)

data class Waiting(val layer: Int, val spool: String, val since: Long)

data class FilamentPlan(
	val file: String, val name: String, val layer: Int, val layers: Int, val grams: Double, val segments: List<PlanSegment>,
	val swaps: List<Swap>, val waiting: Waiting?, val started: Long, val pauseBy: String,
) {
	/** the spool the printer prints with now */
	val current: String get() = segments.firstOrNull { layer in it.from..it.to }?.spool ?: segments.firstOrNull()?.spool.orEmpty()

	/** the next swap still ahead */
	val next: Swap? get() = swaps.firstOrNull { !it.done && it.layer > layer && waiting?.layer != it.layer }
}

data class Stock(val grams: Double, val value: Double, val count: Int)

data class FilamentState(
	val spools: List<Spool>, val loaded: String, val brands: Map<String, Double>, val settings: FilamentSettings, val stock: Stock,
	val plan: FilamentPlan?, val prints: List<PrintRecord>,
) {
	fun spool(id: String): Spool? = spools.firstOrNull { it.id == id }

	val inPrinter: Spool? get() = spool(loaded)

	/** the empty spool's weight: the spool's own, else its brand's */
	fun tare(spool: Spool): Double? = spool.tare ?: brands[spool.brand]

	companion object {
		fun of(json: JsonElement?): FilamentState? {
			if (json.isNull || json !is JsonObject || json["spools"] == null) return null
			val s = json["settings"]
			return FilamentState(
				json["spools"].list.map(Filament::spool),
				json["loaded"].str,
				(json["brands"] as? JsonObject)?.mapNotNull { (k, v) -> v.num?.let { k to it } }?.toMap().orEmpty(),
				FilamentSettings(
					s["low"].num ?: 100.0, s["buffer"].num ?: 15.0, s["warn"].num ?: 10.0, s["pauseBy"].str.ifEmpty { "core" },
					s["kwh"].num ?: 0.32, s["plug"].str, s["dryDays"].num?.toInt() ?: 30,
				),
				json["stock"].let { Stock(it["grams"].num ?: 0.0, it["value"].num ?: 0.0, it["count"].num?.toInt() ?: 0) },
				Filament.plan(json["plan"]),
				json["prints"].list.map(Filament::print),
			)
		}
	}
}

data class MonthStats(val cost: Double, val power: Double, val grams: Double, val waste: Double, val prints: Int)

object Filament {
	const val LABEL = "pshell:spool:"
	val MATERIALS = listOf("PLA", "PLA Matte", "PLA Silk", "PETG", "TPU", "ABS", "ASA")

	fun colour(text: String): Int = Rgb.parse(text)?.argb ?: 0xFF808080.toInt()

	private fun day(json: JsonElement?): String? = json.str.takeIf { it.length == 10 }

	fun spool(json: JsonElement?) = Spool(
		json["id"].str, json["material"].str, json["base"].str, colour(json["colour"].str), json["name"].str, json["brand"].str,
		json["net"].num ?: 1000.0, json["left"].num ?: 0.0, json["tare"].num, json["price"].num ?: 0.0, json["profile"].str,
		day(json["opened"]), day(json["dried"]), json["note"].str, json["created"].num?.toLong() ?: 0, json["weighed"].num?.toLong(),
		json["log"].list.map { SpoolLog(it["at"].num?.toLong() ?: 0, it["kind"].str, it["grams"].num ?: 0.0, it["name"].str) },
		json["percent"].num ?: 0.0, json["value"].num ?: 0.0, json["loaded"].bool, json["low"].bool, json["empty"].bool, json["dry"].bool,
		json["fits"].list.map { it.str }.filter { it.isNotEmpty() },
	)

	fun print(json: JsonElement?) = PrintRecord(
		json["name"].str, json["started"].num?.toLong() ?: 0, json["ended"].num?.toLong() ?: 0, json["result"].str, json["grams"].num ?: 0.0,
		json["spools"].list.map { PrintSpool(it["spool"].str, it["grams"].num ?: 0.0, colour(it["colour"].str)) },
		json["cost"].num ?: 0.0, json["kwh"].num, json["power"].num,
	)

	fun plan(json: JsonElement?): FilamentPlan? {
		if (json.isNull || json !is JsonObject) return null
		val waiting = json["waiting"].takeUnless { it.isNull }?.let { Waiting(it["layer"].num?.toInt() ?: 0, it["spool"].str, it["since"].num?.toLong() ?: 0) }
		return FilamentPlan(
			json["file"].str, json["name"].str, json["layer"].num?.toInt() ?: 0, json["layers"].num?.toInt() ?: 0, json["grams"].num ?: 0.0,
			json["segments"].list.map { PlanSegment(it["spool"].str, it["from"].num?.toInt() ?: 1, it["to"].num?.toInt() ?: 0) },
			json["swaps"].list.map {
				Swap(
					it["layer"].num?.toInt() ?: 0, it["seconds"].num ?: 0.0, it["spool"].str, it["change"].bool, it["secondsAhead"].num,
					it["at"].num?.toLong(), it["done"].bool,
				)
			},
			waiting, json["started"].num?.toLong() ?: 0, json["pauseBy"].str.ifEmpty { "core" },
		)
	}

	/** the spool's id of a label's QR code (`pshell:spool:<id>`), null for anything else */
	fun scanned(text: String): String? = text.trim().takeIf { it.startsWith(LABEL) }?.removePrefix(LABEL)?.takeIf { it.isNotBlank() && it.length <= 40 && ' ' !in it }

	fun label(id: String): String = LABEL + id

	/** what is left after weighing: gross − the empty spool */
	fun left(gross: Double, tare: Double): Double = (gross - tare).coerceAtLeast(0.0)

	/** seconds until a swap, from its time of day when core gave one */
	fun secondsUntil(swap: Swap, now: Long): Double? = swap.at?.let { ((it - now) / 1000.0).coerceAtLeast(0.0) } ?: swap.secondsAhead

	/** `in 9 min`, `in 1 h 05`, `now` */
	fun countdown(seconds: Double?): String = when {
		seconds == null -> ""
		seconds < 60 -> tr("now")
		else -> tr("in %s", Printer.duration(seconds))
	}

	fun days(date: String?, today: LocalDate): Int? = date?.let { runCatching { ChronoUnit.DAYS.between(LocalDate.parse(it), today).toInt() }.getOrNull() }

	/** `PLA Matte · sealed`, `PETG · dry · open 34 d`, `PLA Silk · fits 4 jobs`, `PLA · low` */
	fun line(spool: Spool, today: LocalDate): String {
		val extra = when {
			spool.empty -> tr("empty")
			spool.dry -> tr("dry") + (days(spool.dried ?: spool.opened, today)?.let { tr(" · open %d d", it) } ?: "")
			spool.sealed -> tr("sealed")
			spool.low -> tr("low")
			spool.fits.isNotEmpty() && spool.percent < 0.5 -> trn(spool.fits.size, "fits %d job", "fits %d jobs")
			else -> null
		}
		return listOfNotNull(spool.material.ifEmpty { null }, extra).joinToString(" · ")
	}

	/** the stock as listed: the spool in the printer first, then by what is left; empty ones last */
	fun stock(spools: List<Spool>, lowOnly: Boolean = false): List<Spool> =
		spools.filter { !lowOnly || it.low }.sortedWith(compareBy<Spool> { it.empty }.thenByDescending { it.loaded }.thenByDescending { it.left })

	/** the spools to put in for a swap: same material first, then the fullest; empty ones not at all */
	fun candidates(spools: List<Spool>, like: Spool?): List<Spool> =
		spools.filter { !it.empty }.sortedWith(compareByDescending<Spool> { like != null && it.base == like.base && it.colour == like.colour }
			.thenByDescending { like != null && it.base == like.base }.thenByDescending { it.left })

	/** `21 Oct` */
	fun shortDate(date: String?): String = date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.let { "${it.dayOfMonth} ${month(it.monthValue)}" } ?: "–"

	fun shortDate(millis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
		if (millis <= 0) "–" else Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().let { "${it.dayOfMonth} ${month(it.monthValue)}" }

	private fun month(m: Int) = java.time.Month.of(m.coerceIn(1, 12)).getDisplayName(java.time.format.TextStyle.SHORT, Lang.locale)

	/** the prints that ended in this month: cost (filament + power), used, waste (prints that did not finish) */
	fun month(prints: List<PrintRecord>, now: Long, zone: ZoneId = ZoneId.systemDefault()): MonthStats {
		val month = YearMonth.from(Instant.ofEpochMilli(now).atZone(zone))
		val these = prints.filter { it.ended > 0 && YearMonth.from(Instant.ofEpochMilli(it.ended).atZone(zone)) == month }
		return MonthStats(
			these.sumOf { it.total }, these.sumOf { it.power ?: 0.0 }, these.sumOf { it.grams }, these.filter { !it.finished }.sumOf { it.grams }, these.size,
		)
	}

	/** `€22.99` */
	fun price(value: Double): String = if (value <= 0) "" else "€" + String.format(java.util.Locale.ROOT, "%.2f", value).removeSuffix(".00")

	fun grams(value: Double): String = "${value.roundToInt()} g"

	/** `3.1 kg`, `860 g` */
	fun weight(value: Double): String = if (value >= 1000) String.format(java.util.Locale.ROOT, "%.1f kg", value / 1000) else "${value.roundToInt()} g"

	/** a spool's fields for `POST …/spools` / `PATCH …/spools/<id>` */
	fun body(
		material: String, colour: Int, name: String, brand: String, net: Double?, tare: Double?, price: Double?, profile: String,
		count: Int? = null, left: Double? = null,
	): JsonObject = jsonOf(
		*listOfNotNull(
			"material" to material.trim().ifEmpty { "PLA" }, "colour" to "#%06x".format(colour and 0xFFFFFF), "name" to name.trim(), "brand" to brand.trim(),
			net?.let { "net" to it }, tare?.let { "tare" to it }, "price" to (price ?: 0.0), "profile" to profile.trim(),
			count?.let { "count" to it }, left?.let { "left" to it },
		).toTypedArray(),
	)

	/** a number as typed (`22,99` too); null when empty or not a number */
	fun number(text: String): Double? = text.trim().replace(',', '.').takeIf { it.isNotEmpty() }?.toDoubleOrNull()?.takeIf { it >= 0 }
}

// ── core ──────────────────────────────────────────────────────────────────
private const val BASE = "/api/smarthome/filament"

/** the view core answers with after every change */
private fun Repo.take(answer: JsonElement?): Boolean {
	val json = answer as? JsonObject ?: return false
	FilamentState.of(json) ?: return false
	setFilament(json)
	return true
}

suspend fun Repo.refreshFilament() {
	try {
		take(call("GET", BASE))
	} catch (_: ApiError) {
		// an older core without filament: the tabs stay away
	}
}

suspend fun Repo.addSpool(body: JsonObject): Boolean = act { call("POST", "$BASE/spools", body) }?.let(::take) ?: false

suspend fun Repo.editSpool(id: String, body: JsonObject): Boolean = act { call("PATCH", "$BASE/spools/${Repo.enc(id)}", body) }?.let(::take) ?: false

suspend fun Repo.deleteSpool(id: String): Boolean = act { call("DELETE", "$BASE/spools/${Repo.enc(id)}") }?.let(::take) ?: false

suspend fun Repo.weigh(id: String, gross: Double, tare: Double?): Boolean =
	act { call("POST", "$BASE/spools/${Repo.enc(id)}/weigh", jsonOf(*listOfNotNull("gross" to gross, tare?.let { "tare" to it }).toTypedArray())) }?.let(::take) ?: false

/** the spool now in the printer ("" none); while a swap waits the one the print goes on with ([resume] resumes) */
suspend fun Repo.loadSpool(id: String, resume: Boolean = false): Boolean =
	act { call("POST", "$BASE/load", jsonOf("id" to id, "resume" to resume)) }?.let(::take) ?: false

/** pause now and go on with [spool] (core's choice when empty) from the next layer */
suspend fun Repo.swapNow(spool: String = ""): Boolean = act { call("POST", "$BASE/swap", jsonOf("spool" to spool)) }?.let(::take) ?: false

/** `PATCH …/settings`: low, buffer, warn, kwh, dryDays, plug */
suspend fun Repo.setFilamentSettings(vararg change: Pair<String, Any?>): Boolean = act { call("PATCH", "$BASE/settings", jsonOf(*change)) }?.let(::take) ?: false
