package dev.pshell.smarthome.ui

import android.app.DatePickerDialog
import android.content.Context
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.BigNumber
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Chevron
import dev.pshell.lib.ui.ChipRow
import dev.pshell.lib.ui.Fab
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Hero
import dev.pshell.lib.ui.KitCard
import dev.pshell.lib.ui.KitChip
import dev.pshell.lib.ui.KitPill
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.Tone
import dev.pshell.lib.ui.dockPadding
import dev.pshell.smarthome.App
import dev.pshell.smarthome.data.Meter
import dev.pshell.smarthome.data.MeterEntry
import dev.pshell.smarthome.data.MeterReading
import dev.pshell.smarthome.data.MeterYear
import dev.pshell.smarthome.data.Provider
import dev.pshell.smarthome.data.jsonOf
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs

// ── on the Energy tab ─────────────────────────────────────────────────────

/** The billing year: back payment or credit, forecast against the payments, paid so far. */
@Composable
fun YearHero(p: Provider, year: MeterYear) {
	val c = Theme.colors
	val from = runCatching { LocalDate.parse(year.from) }.getOrNull()
	val to = runCatching { LocalDate.parse(year.to).minusDays(1) }.getOrNull()
	val span = if (from != null && to != null) "${month(from)} – ${month(to)}" else ""
	Hero(accent = c.primary) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Label("Billing year · $span", Modifier.weight(1f))
			val back = year.back
			if (back != null) KitPill(if (back > 0) "Back payment" else "Credit", if (back > 0) Tone.Bad else Tone.Ok)
		}
		val back = year.back
		when {
			back != null -> BigNumber(eurosShort(abs(back)), Modifier.padding(top = 8.dp))
			year.cost != null -> BigNumber(eurosShort(year.cost), Modifier.padding(top = 8.dp), unit = "forecast")
			else -> BigNumber(MeterEntry.kwh(year.kwh), Modifier.padding(top = 8.dp), unit = "kWh")
		}
		val line = listOfNotNull(
			year.cost?.let { "${eurosShort(it)} forecast" }, year.payments?.let { "${eurosShort(it)} payments" }, "${MeterEntry.kwh(year.kwh)} kWh",
		).joinToString(" · ")
		Text(line, Modifier.padding(top = 4.dp), color = c.muted, style = Theme.text(13f), maxLines = 1)
		val cost = year.cost
		val payments = year.payments
		val paid = year.paid
		if (cost != null && payments != null && paid != null && cost > 0) {
			val top = maxOf(cost, payments)
			val short = c.red.copy(alpha = 0.55f)
			val plan = c.primary.copy(alpha = 0.38f)
			Canvas(Modifier.fillMaxWidth().padding(top = 16.dp).height(12.dp)) {
				val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2, size.height / 2)
				drawRoundRect(if (cost > payments) short else c.surface3, cornerRadius = r)
				drawRoundRect(plan, size = Size((payments / top * size.width).toFloat(), size.height), cornerRadius = r)
				drawRoundRect(c.primary, size = Size((paid / top * size.width).toFloat(), size.height), cornerRadius = r)
			}
			Row(Modifier.padding(top = 9.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
				Legend(c.primary, "${eurosShort(paid)} paid")
				if (payments > paid) Legend(plan, "${eurosShort(payments - paid)} to come")
				if (cost > payments) Legend(short, "${eurosShort(cost - payments)} short")
			}
		}
	}
}

@Composable
private fun Legend(color: Color, text: String) {
	Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
		Box(Modifier.size(8.dp).clip(RoundedCornerShape(3.dp)).background(color))
		Text(text, color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1)
	}
}

private fun month(day: LocalDate) = day.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)

/** "Meter today ≈ 14,101 kWh", read when; Reading adds one, a tap opens the readings. */
@Composable
fun MeterCard(meter: Meter?, onAdd: () -> Unit, onOpen: () -> Unit) {
	val c = Theme.colors
	KitCard(Modifier.fillMaxWidth(), onClick = onOpen) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Column(Modifier.weight(1f)) {
				Label(if (meter == null) "Meter" else "Meter today", icon = "meter_electric_outline")
				val now = meter?.now
				val last = meter?.last
				if (now != null && last != null) {
					BigNumber((if (now != last.kwh) "≈ " else "") + MeterEntry.kwh(now), Modifier.padding(top = 8.dp), unit = "kWh", size = 24f)
					Text("read ${MeterEntry.dayText(MeterEntry.day(last.at))} · ${MeterEntry.kwh(last.kwh)}", Modifier.padding(top = 4.dp), color = c.muted, style = Theme.text(12.5f), maxLines = 1)
				} else {
					BigNumber("–", Modifier.padding(top = 8.dp), size = 24f)
				}
			}
			Btn("Reading", onAdd, primary = false, icon = "plus", height = 38.dp, size = 13.5f, padding = 16.dp)
		}
	}
}

/** kWh by month of the billing year: past solid, this month split at today, ahead faded. */
@Composable
fun MonthsCard(meter: Meter) {
	val c = Theme.colors
	KitCard(Modifier.fillMaxWidth()) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Label("kWh by month", Modifier.weight(1f), icon = "calendar_month_outline")
			meter.rate?.let { Text("${"%.1f".format(Locale.ENGLISH, it)} kWh / day", color = c.muted, style = Theme.text(12.5f)) }
		}
		val top = (meter.months.maxOfOrNull { it.second } ?: 0.0).coerceAtLeast(1.0)
		val today = LocalDate.now()
		Canvas(Modifier.fillMaxWidth().padding(top = 14.dp).height(76.dp)) {
			val n = meter.months.size.coerceAtLeast(1)
			val gap = 5.dp.toPx()
			val w = (size.width - gap * (n - 1)) / n
			val r = androidx.compose.ui.geometry.CornerRadius(5.dp.toPx(), 5.dp.toPx())
			meter.months.forEachIndexed { i, (key, kwh, part) ->
				val h = (kwh / top * size.height).toFloat().coerceAtLeast(3f)
				val x = i * (w + gap)
				val y = size.height - h
				when (part) {
					"future" -> drawRoundRect(c.primary.copy(alpha = 0.25f), Offset(x, y), Size(w, h), r)
					"now" -> {
						drawRoundRect(c.primary.copy(alpha = 0.25f), Offset(x, y), Size(w, h), r)
						val ym = runCatching { YearMonth.parse(key) }.getOrNull()
						val done = if (ym != null && ym == YearMonth.from(today)) today.dayOfMonth.toFloat() / ym.lengthOfMonth() else 0.5f
						drawRoundRect(c.primary, Offset(x, size.height - h * done), Size(w, h * done), r)
					}
					else -> drawRoundRect(c.primary, Offset(x, y), Size(w, h), r)
				}
			}
		}
		Row(Modifier.fillMaxWidth().padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
			for ((key, _, part) in meter.months) {
				val letter = runCatching { YearMonth.parse(key).month.getDisplayName(TextStyle.NARROW, Locale.ENGLISH) }.getOrDefault("")
				Text(letter, Modifier.weight(1f), color = if (part == "now") c.primary else c.faint, style = Theme.text(10f, 600), textAlign = TextAlign.Center)
			}
		}
	}
}

// ── the readings ──────────────────────────────────────────────────────────

/** Every reading with what was used since the one before; today's estimate on top. */
@Composable
fun ReadingsScreen(app: App, nav: Nav) {
	val repo = app.repo
	val home by repo.home.collectAsState()
	val meter = home.provider.meter
	val c = Theme.colors
	var adding by remember { mutableStateOf(false) }
	var removing by remember { mutableStateOf<MeterReading?>(null) }
	val yearFrom = meter?.year?.from
	Box(Modifier.fillMaxSize()) {
		Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(dockPadding())) {
			PageHead("Readings", nav::pop)
			Column(Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(c.surface).padding(6.dp)) {
				val last = meter?.last
				val now = meter?.now
				if (last != null && now != null && MeterEntry.day(last.at) != LocalDate.now()) {
					ReadingRow("history", "≈ ${MeterEntry.kwh(now)} kWh", "Today · estimated", "+${MeterEntry.kwh(now - last.kwh)}",
						meter.rate?.let { "${"%.1f".format(Locale.ENGLISH, it)} / day" }, estimated = true)
				}
				for (reading in meter?.readings.orEmpty()) {
					val day = MeterEntry.day(reading.at)
					val start = yearFrom != null && day.toString() == yearFrom
					val sub = MeterEntry.dayText(day) + when {
						reading.old != null -> " · new meter, old one ${MeterEntry.kwh(reading.old)}"
						start -> " · start of billing year"
						else -> ""
					}
					ReadingRow(
						if (start) "flag_outline" else if (reading.old != null) "swap_horizontal" else "meter_electric_outline",
						"${MeterEntry.kwh(reading.kwh)} kWh", sub, reading.used?.let { "+${MeterEntry.kwh(it)}" },
						reading.perDay?.let { "${"%.1f".format(Locale.ENGLISH, it)} / day" },
					) { removing = reading }
				}
				if (meter == null) Text("–", Modifier.fillMaxWidth().padding(24.dp), color = c.faint, textAlign = TextAlign.Center)
			}
		}
		Fab("plus", "Reading", { adding = true }, Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 24.dp))
	}
	if (adding) ReadingSheet(app, home.provider) { adding = false }
	removing?.let { reading ->
		Ask("Remove reading?", "Remove", {
			removing = null
			repo.launch { repo.act { repo.call("DELETE", "/api/smarthome/provider/readings/${reading.id}") }; repo.refresh() }
		}, { removing = null }) {
			Text("${MeterEntry.kwh(reading.kwh)} kWh · ${MeterEntry.dayText(MeterEntry.day(reading.at))}", color = c.muted, style = Theme.text(14f))
		}
	}
}

@Composable
private fun ReadingRow(icon: String, title: String, sub: String, used: String?, perDay: String?, estimated: Boolean = false, onClick: (() -> Unit)? = null) {
	val c = Theme.colors
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(10.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp),
	) {
		val shape = RoundedCornerShape(14.dp)
		Box(
			Modifier.size(42.dp).then(
				if (estimated) Modifier.drawDashed(c.faint) else Modifier.clip(shape).background(c.primarySoft),
			),
			contentAlignment = Alignment.Center,
		) { Glyph(icon, 21f, if (estimated) c.muted else c.primary) }
		Column(Modifier.weight(1f)) {
			Text(title, color = if (estimated) c.muted else c.fg, style = Theme.text(15f, 620), maxLines = 1)
			Text(sub, Modifier.padding(top = 2.dp), color = c.muted, style = Theme.text(12.5f), maxLines = 1)
		}
		Column(horizontalAlignment = Alignment.End) {
			if (used != null) Text(used, color = if (estimated) c.muted else c.fg, style = Theme.text(14f, 650))
			if (perDay != null) Text(perDay, color = c.faint, style = Theme.text(13f))
		}
	}
}

private fun Modifier.drawDashed(color: Color) = drawBehind {
	val radius = androidx.compose.ui.geometry.CornerRadius(14.dp.toPx(), 14.dp.toPx())
	drawRoundRect(color, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))), cornerRadius = radius)
}

// ── a new reading ─────────────────────────────────────────────────────────

/**
 * The keypad sheet: the number, the expected one today, the day. Lower than the reading
 * before: red, Save off, unless "New meter" asks for the old one's last number.
 */
@Composable
fun ReadingSheet(app: App, p: Provider, onDismiss: () -> Unit) {
	val c = Theme.colors
	val context = LocalContext.current
	val meter = p.meter
	val today = LocalDate.now()
	var text by remember { mutableStateOf("") }
	var day by remember { mutableStateOf(today) }
	var swap by remember { mutableStateOf(false) }
	var old by remember { mutableStateOf("") }
	val value = MeterEntry.value(text)
	val before = MeterEntry.before(meter?.readings.orEmpty(), day)
	val oldValue = old.replace(',', '.').toDoubleOrNull()
	val below = value != null && before != null && value < before.kwh && !swap
	val ready = value != null && !below && (!swap || (oldValue != null && (before == null || oldValue >= before.kwh)))
	Sheet(onDismiss) {
		SheetTitle("Meter reading")
		Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.Bottom) {
			Text(MeterEntry.shown(text), color = if (below) c.red else if (text.isEmpty()) c.faint else c.fg, style = Theme.text(46f, 750, (-1.5).sp), maxLines = 1)
			Text(" kWh", Modifier.padding(bottom = 7.dp), color = c.muted, style = Theme.text(18f, 600))
		}
		Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.Center) {
			when {
				below && before != null -> KitPill("below ${MeterEntry.kwh(before.kwh)} (${MeterEntry.dayText(MeterEntry.day(before.at))})", Tone.Bad)
				day == today && meter?.now != null && meter.readings.size >= 1 -> {
					val near = value == null || abs(value - meter.now) <= maxOf(meter.now * 0.02, 20.0)
					KitPill("expected ≈ ${MeterEntry.kwh(meter.now)}", if (value == null) Tone.Neutral else if (near) Tone.Ok else Tone.Warn, if (value != null && near) "check" else null)
				}
			}
		}
		if (below || swap) {
			Row(
				Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(c.surface2).clickable { swap = true }.padding(12.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
			) {
				Box(Modifier.size(40.dp).clip(CircleShape).background(c.primarySoft), contentAlignment = Alignment.Center) { Glyph("swap_horizontal", 20f, c.primary) }
				Column(Modifier.weight(1f)) {
					Text("New meter", color = c.fg, style = Theme.text(15f, 620))
					Text("final reading of the old one", color = c.muted, style = Theme.text(12.5f))
				}
				if (!swap) Chevron()
			}
			if (swap) Field(old, { old = it }, "Old meter (kWh)", Modifier.padding(top = 8.dp), keyboard = KeyboardType.Decimal)
		}
		ChipRow(Modifier.padding(top = 12.dp)) {
			KitChip("Today", on = day == today, icon = "calendar_today") { day = today }
			KitChip("Yesterday", on = day == today.minusDays(1)) { day = today.minusDays(1) }
			val other = day != today && day != today.minusDays(1)
			KitChip(if (other) MeterEntry.dayText(day) else "Date", on = other, icon = "calendar_month_outline", outline = true) {
				pickDay(context, day) { if (!it.isAfter(today)) day = it }
			}
		}
		Keypad(Modifier.padding(top = 12.dp)) { text = MeterEntry.press(text, it) }
		Btn("Save", {
			val kwh = value ?: return@Btn
			onDismiss()
			app.repo.launch {
				app.repo.act {
					app.repo.call("POST", "/api/smarthome/provider/readings", jsonOf("kwh" to kwh, "day" to day.toString(), "old" to if (swap) oldValue else null))
				}
				app.repo.refresh()
			}
		}, Modifier.fillMaxWidth().padding(top = 16.dp), enabled = ready, height = 48.dp, size = 15f)
	}
}

@Composable
private fun Keypad(modifier: Modifier = Modifier, onKey: (Char) -> Unit) {
	val c = Theme.colors
	val keys = listOf("123", "456", "789", ".0<")
	Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
		for (row in keys) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			for (key in row) {
				val quiet = !key.isDigit()
				Box(
					Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(14.dp)).background(if (quiet) Color.Transparent else c.surface2).clickable { onKey(key) },
					contentAlignment = Alignment.Center,
				) {
					if (key == '<') Glyph("backspace_outline", 20f, c.muted)
					else Text(key.toString(), color = if (quiet) c.muted else c.fg, style = Theme.text(20f, 600))
				}
			}
		}
	}
}

fun pickDay(context: Context, of: LocalDate, set: (LocalDate) -> Unit) {
	DatePickerDialog(context, { _, y, m, d -> set(LocalDate.of(y, m + 1, d)) }, of.year, of.monthValue - 1, of.dayOfMonth).show()
}

// ── the tariff ────────────────────────────────────────────────────────────

/** The € button: provider, price, base fee, payment, billing year and its first reading, new prices from a day. */
@Composable
fun TariffSheet(app: App, p: Provider, onDismiss: () -> Unit) {
	val c = Theme.colors
	val context = LocalContext.current
	val repo = app.repo
	fun shown(value: Double?) = value?.let { "%.2f".format(Locale.ROOT, it).removeSuffix(".00") } ?: ""
	fun number(text: String): Double? = text.replace(',', '.').trim().toDoubleOrNull()
	var name by remember { mutableStateOf(p.name) }
	var price by remember { mutableStateOf(shown(p.price)) }
	var base by remember { mutableStateOf(shown(p.base)) }
	var monthly by remember { mutableStateOf(shown(p.monthly)) }
	var yearFrom by remember { mutableStateOf(p.yearFrom) }
	val start = p.meter?.year?.from?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
	val startReading = p.meter?.readings?.firstOrNull { start != null && MeterEntry.day(it.at) == start }
	var first by remember { mutableStateOf(startReading?.kwh?.let { MeterEntry.kwh(it).replace(",", "") } ?: "") }
	var change by remember { mutableStateOf(false) }
	Sheet(onDismiss) {
		SheetTitle("Tariff")
		Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
			Field(name, { name = it }, "Provider")
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Field(price, { price = it }, "Price (ct/kWh)", Modifier.weight(1f), keyboard = KeyboardType.Decimal)
				Field(base, { base = it }, "Base fee (€/month)", Modifier.weight(1f), keyboard = KeyboardType.Decimal)
			}
			Field(monthly, { monthly = it }, "Payment (€/month)", keyboard = KeyboardType.Decimal)
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Pick("Billing year from", MeterEntry.monthDay(yearFrom), Modifier.weight(1f)) {
					val now = LocalDate.now()
					val of = yearFrom?.let { runCatching { LocalDate.parse("${now.year}-$it") }.getOrNull() } ?: now
					pickDay(context, of) { yearFrom = "%02d-%02d".format(it.monthValue, it.dayOfMonth) }
				}
				Field(first, { first = it }, "Reading then (kWh)", Modifier.weight(1f), keyboard = KeyboardType.Decimal)
			}
			for (tariff in p.changes) Row(
				Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.surface2).padding(start = 16.dp, end = 6.dp).height(48.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				val from = runCatching { LocalDate.parse(tariff.from).format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH)) }.getOrDefault(tariff.from)
				Text(listOfNotNull("From $from", tariff.price?.let { "${shown(it)} ct" }, tariff.base?.let { "${shown(it)} €" }).joinToString(" · "),
					Modifier.weight(1f), color = c.fg, style = Theme.text(14.5f, 550), maxLines = 1)
				Box(Modifier.size(36.dp).clip(CircleShape).clickable {
					repo.launch { repo.act { repo.call("PATCH", "/api/smarthome/provider", jsonOf("from" to tariff.from, "price" to "", "base" to "")) }; repo.refresh() }
				}, contentAlignment = Alignment.Center) { Glyph("close", 18f, c.muted) }
			}
			Row(
				Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.surface2).clickable { change = true }.padding(horizontal = 16.dp).height(48.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Text("New price from …", Modifier.weight(1f), color = c.fg, style = Theme.text(15f, 550))
				Chevron()
			}
		}
		Row(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
			Btn("Cancel", onDismiss, primary = false, height = 40.dp, size = 14f, padding = 18.dp)
			Btn("Save", {
				onDismiss()
				repo.launch {
					repo.act {
						repo.call("PATCH", "/api/smarthome/provider", jsonOf(
							"name" to name, "monthly" to number(monthly), "base" to number(base), "year_from" to yearFrom,
							"price" to number(price),
						))
						val kwh = number(first)
						val from = yearFrom?.let {
							val now = LocalDate.now()
							runCatching { LocalDate.parse("${now.year}-$it") }.getOrNull()?.let { d -> if (d.isAfter(now)) d.minusYears(1) else d }
						}
						if (kwh != null && from != null && kwh != startReading?.kwh) {
							repo.call("POST", "/api/smarthome/provider/readings", jsonOf("kwh" to kwh, "day" to from.toString()))
						}
					}
					repo.refresh()
				}
			}, height = 40.dp, size = 14f, padding = 18.dp)
		}
	}
	if (change) NewPriceDialog(app, p) { change = false }
}

@Composable
private fun Pick(label: String, value: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
	Column(modifier.height(48.dp).clip(CircleShape).background(Theme.colors.surface2).clickable(onClick = onClick).padding(horizontal = 16.dp), verticalArrangement = Arrangement.Center) {
		Text(label, color = Theme.colors.muted, style = Theme.text(11f), maxLines = 1)
		Text(value, color = Theme.colors.fg, style = Theme.text(14.5f, 550), maxLines = 1)
	}
}

@Composable
private fun NewPriceDialog(app: App, p: Provider, onDismiss: () -> Unit) {
	val context = LocalContext.current
	var from by remember { mutableStateOf(LocalDate.now().withDayOfMonth(1).plusMonths(1)) }
	var price by remember { mutableStateOf("") }
	var base by remember { mutableStateOf("") }
	fun number(text: String): Double? = text.replace(',', '.').trim().toDoubleOrNull()
	Ask("New price", "Save", {
		onDismiss()
		app.repo.launch {
			app.repo.act { app.repo.call("PATCH", "/api/smarthome/provider", jsonOf("from" to from.toString(), "price" to number(price), "base" to number(base))) }
			app.repo.refresh()
		}
	}, onDismiss, enabled = number(price) != null || number(base) != null) {
		Pick("From", from.format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH)), Modifier.fillMaxWidth()) { pickDay(context, from) { from = it } }
		Field(price, { price = it }, p.price?.let { "Price (ct/kWh) · now ${"%.2f".format(Locale.ROOT, it).removeSuffix(".00")}" } ?: "Price (ct/kWh)", keyboard = KeyboardType.Decimal)
		Field(base, { base = it }, "Base fee (€/month)", keyboard = KeyboardType.Decimal)
	}
}
