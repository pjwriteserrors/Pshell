package dev.pshell.printer.ui

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeEncoder
import dev.pshell.lib.ui.BackHeader
import dev.pshell.lib.ui.ChipRow
import dev.pshell.lib.ui.ConfirmSheet
import dev.pshell.lib.ui.EmptyState
import dev.pshell.lib.ui.HeaderAction
import dev.pshell.lib.ui.KitSheet
import dev.pshell.lib.ui.PageHeader
import dev.pshell.lib.ui.BigNumber
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.CardLook
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Gap
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Hero
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.KitBar
import dev.pshell.lib.ui.KitCard
import dev.pshell.lib.ui.KitChip
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Ring
import dev.pshell.lib.ui.Section
import dev.pshell.lib.ui.Theme
import dev.pshell.printer.App
import dev.pshell.printer.data.Filament
import dev.pshell.printer.data.FilamentState
import dev.pshell.printer.data.Rgb
import dev.pshell.printer.data.Spool
import dev.pshell.printer.data.addSpool
import dev.pshell.printer.data.deleteSpool
import dev.pshell.printer.data.editSpool
import dev.pshell.printer.data.jsonOf
import dev.pshell.printer.data.loadSpool
import dev.pshell.printer.data.refreshFilament
import dev.pshell.printer.data.weigh
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.roundToInt

// docs/mockups/redesign/printer-filament.html "Phone · Smart Home app": the
// printer page's Filament and Stats tabs, the swap card of the Print tab, a
// spool's page, weighing with a label's QR code.

/** a sheet of the filament screens */
sealed interface SpoolSheet {
	data class Weigh(val id: String) : SpoolSheet

	/** pick a spool: to weigh it (no camera), or to say which one is in the printer */
	data class Pick(val weigh: Boolean) : SpoolSheet
	data class Form(val id: String?) : SpoolSheet
	data class Label(val id: String) : SpoolSheet
}

/** The camera reads a label; without one the spools to pick from. */
fun scanSpool(app: App, shell: Shell, open: (SpoolSheet) -> Unit) {
	val started = shell.scan { text ->
		val id = Filament.scanned(text)
		if (id != null && app.repo.filament.value?.spool(id) != null) open(SpoolSheet.Weigh(id)) else app.repo.say(tr("Not a spool label"))
	}
	if (!started) open(SpoolSheet.Pick(weigh = true))
}

/** `.spool`: the spool in its colour, filled as far as it is full */
@Composable
fun SpoolPic(colour: Int, percent: Double, size: Dp, modifier: Modifier = Modifier) {
	Ring(listOf(percent.toFloat().coerceIn(0f, 1f) to Color(colour)), modifier, size = size, stroke = size * 0.15f, track = Theme.colors.surface3) {
		Box(Modifier.size(size * 0.34f).clip(CircleShape).background(Color(colour).copy(alpha = 0.35f)).border(1.dp, Theme.colors.line, CircleShape))
	}
}

@Composable
fun SpoolPic(spool: Spool?, size: Dp, modifier: Modifier = Modifier) {
	if (spool == null) SpoolPic(0xFF808080.toInt(), 0.0, size, modifier) else SpoolPic(spool.colour, spool.percent, size, modifier)
}

/** a spool in a list: picture, name, the short line, grams (amber when low) */
@Composable
private fun SpoolRow(spool: Spool, today: LocalDate, selected: Boolean = false, onClick: () -> Unit) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if (selected) Theme.colors.primarySoft else Color.Transparent)
			.clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		SpoolPic(spool, 42.dp)
		Column(Modifier.weight(1f)) {
			Text(spool.label, color = if (spool.empty) Theme.colors.muted else Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Text(Filament.line(spool, today), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		Text(Filament.grams(spool.left), color = if (spool.low) Theme.colors.amber else if (spool.empty) Theme.colors.faint else Theme.colors.fg, style = Theme.text(14.5f, 700))
	}
}

// ── the Filament tab ──────────────────────────────────────────────────────
@Composable
fun FilamentScreen(app: App, shell: Shell, nav: Nav) {
	val state by app.repo.filament.collectAsState()
	var sheet by remember { mutableStateOf<SpoolSheet?>(null) }
	val f = state
	// what a notification or a widget asked for
	LaunchedEffect(nav.ask, f != null) {
		val ask = nav.ask ?: return@LaunchedEffect
		val now = f ?: return@LaunchedEffect
		if (ask !in setOf("weigh", "add")) return@LaunchedEffect
		nav.ask = null
		sheet = if (ask == "add") SpoolSheet.Form(null) else now.inPrinter?.let { SpoolSheet.Weigh(it.id) } ?: SpoolSheet.Pick(weigh = true)
	}
	Body(onRefresh = { app.repo.refreshFilament() }) {
		PageHeader(tr("Filament"), actions = listOf(
			HeaderAction("qrcode_scan") { scanSpool(app, shell) { sheet = it } },
			HeaderAction("plus") { sheet = SpoolSheet.Form(null) },
		))
		if (f == null) EmptyState("printer_3d_nozzle", tr("No spools")) else FilamentTab(f, nav) { sheet = it }
	}
	if (f != null) SpoolSheets(app, f, sheet) { sheet = it }
}

@Composable
private fun ColumnScope.FilamentTab(f: FilamentState, nav: Nav, open: (SpoolSheet) -> Unit) {
	val today = remember { LocalDate.now() }
	var lowOnly by remember { mutableStateOf(false) }
	val inPrinter = f.inPrinter
	Hero(Modifier.padding(bottom = 4.dp), onClick = inPrinter?.let { { nav.push(Page.Spool(it.id)) } }) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
			SpoolPic(inPrinter, 92.dp)
			Column(Modifier.weight(1f)) {
				Text(tr("In the printer"), color = Theme.colors.muted, style = Theme.text(12.5f, 550))
				Text(inPrinter?.label ?: tr("None"), color = Theme.colors.fg, style = Theme.text(19f, 750), maxLines = 1, overflow = TextOverflow.Ellipsis)
				if (inPrinter != null) BigNumber("${inPrinter.left.roundToInt()}", Modifier.padding(top = 4.dp), unit = "g", size = 34f)
			}
		}
		Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			if (inPrinter != null) Btn(tr("Weigh"), { open(SpoolSheet.Weigh(inPrinter.id)) }, icon = "scale_balance", height = 40.dp, size = 14f, padding = 16.dp)
			Btn(if (inPrinter != null) tr("Swap") else tr("Load"), { open(SpoolSheet.Pick(weigh = false)) }, primary = inPrinter == null, icon = "swap_horizontal", height = 40.dp, size = 14f, padding = 16.dp)
		}
	}
	val low = f.spools.count { it.low }
	Section(tr("Stock · %s", Filament.weight(f.stock.grams)))
	if (low > 0 || lowOnly) ChipRow(Modifier.padding(bottom = 8.dp)) {
		KitChip(tr("All"), on = !lowOnly) { lowOnly = false }
		KitChip(tr("Low · %d", low), on = lowOnly) { lowOnly = true }
	}
	val list = Filament.stock(f.spools, lowOnly)
	if (list.isEmpty()) EmptyState("printer_3d_nozzle", if (lowOnly) tr("None low") else tr("No spools"))
	else Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Theme.colors.surface).padding(6.dp)) {
		for (spool in list) SpoolRow(spool, today) { nav.push(Page.Spool(spool.id)) }
	}
}

// ── the Stats tab ─────────────────────────────────────────────────────────
@Composable
fun StatsScreen(app: App) {
	val state by app.repo.filament.collectAsState()
	Body(onRefresh = { app.repo.refreshFilament() }) {
		PageHeader(tr("Stats"))
		state?.let { StatsTab(it) } ?: EmptyState("chart_bar", tr("None yet"))
	}
}

@Composable
private fun ColumnScope.StatsTab(f: FilamentState) {
	val month = remember(f.prints) { Filament.month(f.prints, System.currentTimeMillis()) }
	Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Figure(euros(month.cost), tr("this month"), Modifier.weight(1f), size = 22f)
		Figure(Filament.weight(month.grams), tr("used"), Modifier.weight(1f), size = 22f)
		Figure(Filament.weight(month.waste), tr("failed"), Modifier.weight(1f), size = 22f)
	}
	Gap(8.dp)
	Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Figure(Filament.weight(f.stock.grams), trn(f.stock.count, "%d spool", "%d spools"), Modifier.weight(1f), size = 22f)
		Figure(euros(f.stock.value), tr("in stock"), Modifier.weight(1f), size = 22f)
	}
	Section(tr("Prints"))
	val prints = f.prints.asReversed().take(40)
	if (prints.isEmpty()) EmptyState("printer_3d", tr("None yet"))
	else Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Theme.colors.surface).padding(vertical = 4.dp)) {
		for (print in prints) Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
				for (s in print.spools.take(3).ifEmpty { listOf(null) }) Box(Modifier.size(20.dp).clip(CircleShape).background(s?.let { Color(it.colour) } ?: Theme.colors.surface3).border(1.5.dp, Theme.colors.surface, CircleShape))
			}
			Column(Modifier.weight(1f)) {
				Text(print.name.ifEmpty { tr("Print") } + if (print.finished) "" else " · " + tr(print.result), color = if (print.finished) Theme.colors.fg else Theme.colors.red, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
				Text("${Filament.shortDate(print.ended)} · ${Filament.grams(print.grams)}", color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
			}
			Text(euros(print.total), color = Theme.colors.fg, style = Theme.text(14f, 650))
		}
	}
}

// ── the Print tab: the swap ───────────────────────────────────────────────
/** While a print runs with a plan: the next swap counting down, or the swap that waits. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlanCard(app: App, f: FilamentState, onSwapNow: () -> Unit) {
	val plan = f.plan ?: return
	val scope = rememberCoroutineScope()
	val waiting = plan.waiting
	if (waiting != null) {
		val want = f.spool(waiting.spool)
		var chosen by remember(waiting.layer) { mutableStateOf(waiting.spool) }
		KitCard(Modifier.fillMaxWidth().padding(bottom = 12.dp), look = CardLook.Tint, accent = Theme.colors.amber) {
			Label(tr("Printer paused"), icon = "pause", color = Theme.colors.amber)
			Text(tr("Load %s", want?.label ?: tr("a spool")), Modifier.padding(top = 4.dp), color = Theme.colors.fg, style = Theme.text(19f, 750), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Text(tr("%1\$s · layer %2\$d", plan.name, waiting.layer), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
				for (spool in Filament.candidates(f.spools, want ?: f.spool(plan.current)).take(8)) {
					val on = spool.id == chosen
					Row(
						Modifier.height(34.dp).clip(RoundedCornerShape(12.dp)).background(if (on) Theme.colors.primary else Theme.colors.surface2).clickable { chosen = spool.id }.padding(horizontal = 10.dp),
						verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
					) {
						Box(Modifier.size(16.dp).clip(CircleShape).background(Color(spool.colour)).border(1.dp, Theme.colors.line, CircleShape))
						Text("${spool.label} · ${Filament.grams(spool.left)}", color = if (on) Theme.colors.onPrimary else Theme.colors.fg, style = Theme.text(13f, 550), maxLines = 1)
					}
				}
			}
			Btn(tr("Resume"), { scope.launch { app.repo.loadSpool(chosen, resume = true) } }, Modifier.fillMaxWidth().padding(top = 14.dp), icon = "play", enabled = chosen.isNotEmpty())
		}
		return
	}
	var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
	LaunchedEffect(Unit) {
		while (true) {
			delay(15_000)
			now = System.currentTimeMillis()
		}
	}
	val current = f.spool(plan.current)
	val next = plan.next
	KitCard(Modifier.fillMaxWidth().padding(bottom = 12.dp), look = CardLook.Tint) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Column(Modifier.weight(1f)) {
				if (next != null) {
					Label(if (next.change) tr("Colour change") else tr("Spool swap"), icon = "swap_horizontal")
					Text(Filament.countdown(Filament.secondsUntil(next, now)), Modifier.padding(top = 4.dp), color = Theme.colors.fg, style = Theme.text(24f, 750))
					Text(tr("layer %1\$d · %2\$s", next.layer, f.spool(next.spool)?.label ?: tr("none in stock")), color = if (next.spool.isEmpty()) Theme.colors.amber else Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
				} else {
					Label(tr("Spool"), icon = "printer_3d")
					Text(current?.label ?: tr("None"), Modifier.padding(top = 4.dp), color = Theme.colors.fg, style = Theme.text(19f, 750), maxLines = 1, overflow = TextOverflow.Ellipsis)
				}
			}
			SpoolPic(current, 56.dp)
		}
		if (current != null) {
			val tight = current.low || next != null
			KitBar(current.percent.toFloat(), Modifier.fillMaxWidth().padding(top = 12.dp), color = if (tight) Theme.colors.red else Theme.colors.primary, height = 6.dp)
			Text(tr("%s left", Filament.grams(current.left)), Modifier.padding(top = 4.dp), color = if (tight) Theme.colors.red else Theme.colors.muted, style = Theme.text(12.5f, 600))
		}
		Btn(tr("Swap now"), onSwapNow, Modifier.fillMaxWidth().padding(top = 12.dp), primary = false, icon = "skip_next", height = 42.dp, size = 14f)
	}
}

// ── sheets ────────────────────────────────────────────────────────────────
@Composable
fun SpoolSheets(app: App, f: FilamentState, sheet: SpoolSheet?, set: (SpoolSheet?) -> Unit) {
	when (sheet) {
		is SpoolSheet.Weigh -> f.spool(sheet.id)?.let { WeighSheet(app, f, it) { set(null) } } ?: set(null)
		is SpoolSheet.Pick -> PickSheet(app, f, sheet.weigh, set)
		is SpoolSheet.Form -> SpoolForm(app, f, sheet.id?.let(f::spool)) { set(null) }
		is SpoolSheet.Label -> f.spool(sheet.id)?.let { LabelSheet(it) { set(null) } } ?: set(null)
		null -> {}
	}
}

@Composable
private fun PickSheet(app: App, f: FilamentState, weigh: Boolean, set: (SpoolSheet?) -> Unit) {
	val scope = rememberCoroutineScope()
	val today = remember { LocalDate.now() }
	KitSheet({ set(null) }, if (weigh) tr("Weigh") else tr("In the printer")) {
		val list = if (weigh) Filament.stock(f.spools) else Filament.candidates(f.spools, f.inPrinter)
		for (spool in list) SpoolRow(spool, today, selected = !weigh && spool.loaded) {
			if (weigh) set(SpoolSheet.Weigh(spool.id))
			else {
				set(null)
				scope.launch { app.repo.loadSpool(spool.id) }
			}
		}
		if (!weigh && f.loaded.isNotEmpty()) Btn(tr("None"), { set(null); scope.launch { app.repo.loadSpool("") } }, Modifier.fillMaxWidth().padding(top = 10.dp), primary = false)
		if (list.isEmpty()) EmptyState("printer_3d_nozzle", tr("No spools"))
	}
}

/** The gross weight typed on a keypad (the scale's number), the empty spool's weight, what is left. */
@Composable
private fun WeighSheet(app: App, f: FilamentState, spool: Spool, onDismiss: () -> Unit) {
	val scope = rememberCoroutineScope()
	val known = f.tare(spool)
	var gross by remember { mutableStateOf("") }
	var tare by remember { mutableStateOf(known?.roundToInt()?.toString().orEmpty()) }
	var field by remember { mutableIntStateOf(if (known == null) 1 else 0) }
	var load by remember { mutableStateOf(false) }
	val g = Filament.number(gross)
	val t = Filament.number(tare)
	KitSheet(onDismiss) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			SpoolPic(spool, 46.dp)
			Column(Modifier.weight(1f)) {
				Text(spool.label, color = Theme.colors.fg, style = Theme.text(16f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
				Text(listOf(spool.material, spool.brand).filter { it.isNotEmpty() }.joinToString(" · "), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
			}
		}
		Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			ValueBox(tr("On the scale"), gross, field == 0, Modifier.weight(1.4f)) { field = 0 }
			ValueBox(tr("Empty spool"), tare, field == 1, Modifier.weight(1f)) { field = 1 }
		}
		Row(Modifier.padding(top = 10.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
			Text(tr("Left"), Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(13f))
			Text(if (g != null && t != null) Filament.grams(Filament.left(g, t)) else "–", color = Theme.colors.fg, style = Theme.text(18f, 700))
		}
		Keypad(load.takeUnless { spool.loaded }, { load = !load }) { key ->
			val text = if (field == 0) gross else tare
			val next = if (key == null) text.dropLast(1) else (text + key).take(5).trimStart('0')
			if (field == 0) gross = next else tare = next
		}
		Btn(tr("Save"), {
			onDismiss()
			scope.launch {
				val tareSent = t?.takeIf { known == null || (it - known).let { d -> d > 0.5 || d < -0.5 } }
				if (app.repo.weigh(spool.id, g ?: return@launch, tareSent) && load) app.repo.loadSpool(spool.id)
			}
		}, Modifier.fillMaxWidth().padding(top = 12.dp), enabled = g != null && t != null)
	}
}

@Composable
private fun ValueBox(label: String, value: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
	Column(
		modifier.clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface2)
			.then(if (on) Modifier.border(2.dp, Theme.colors.primary, RoundedCornerShape(18.dp)) else Modifier)
			.clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
	) {
		Text(label, color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1)
		Text(if (value.isEmpty()) "– g" else "$value g", color = Theme.colors.fg, style = Theme.text(24f, 700), maxLines = 1)
	}
}

/** 1–9, the printer key (load it too; null: hidden), 0, back */
@Composable
private fun Keypad(load: Boolean?, onLoad: () -> Unit, onKey: (Char?) -> Unit) {
	val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "load", "0", "back")
	Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
		for (row in keys.chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			for (key in row) {
				val on = key == "load" && load == true
				val hidden = key == "load" && load == null
				Box(
					Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(16.dp))
						.background(if (hidden) Color.Transparent else if (on) Theme.colors.primary else Theme.colors.surface2)
						.then(if (hidden) Modifier else Modifier.clickable { if (key == "load") onLoad() else onKey(if (key == "back") null else key[0]) }),
					contentAlignment = Alignment.Center,
				) {
					when (key) {
						"load" -> if (!hidden) Glyph("printer_3d", 22f, if (on) Theme.colors.onPrimary else Theme.colors.fg)
						"back" -> Glyph("backspace_outline", 22f, Theme.colors.fg)
						else -> Text(key, color = Theme.colors.fg, style = Theme.text(22f, 600))
					}
				}
			}
		}
	}
}

/** The label: the QR code the shell prints, to scan or show. */
@Composable
private fun LabelSheet(spool: Spool, onDismiss: () -> Unit) {
	val bitmap = remember(spool.id) { runCatching { BarcodeEncoder().encodeBitmap(Filament.label(spool.id), BarcodeFormat.QR_CODE, 600, 600) }.getOrNull() }
	KitSheet(onDismiss, spool.label) {
		Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
			if (bitmap != null) Box(Modifier.size(240.dp).clip(RoundedCornerShape(20.dp)).background(Color.White).padding(10.dp)) {
				Image(bitmap.asImageBitmap(), spool.label, Modifier.size(220.dp))
			}
		}
		Text(listOf(spool.material, spool.brand).filter { it.isNotEmpty() }.joinToString(" · "), Modifier.fillMaxWidth().padding(top = 10.dp), color = Theme.colors.muted, style = Theme.text(13f), textAlign = TextAlign.Center)
	}
}

/** Add (with a count) or edit a spool. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpoolForm(app: App, f: FilamentState, spool: Spool?, onDismiss: () -> Unit) {
	val scope = rememberCoroutineScope()
	fun num(value: Double?) = value?.let { if (it % 1.0 == 0.0) it.roundToInt().toString() else it.toString() }.orEmpty()
	var material by remember { mutableStateOf(spool?.material ?: "PLA") }
	var brand by remember { mutableStateOf(spool?.brand.orEmpty()) }
	var colour by remember { mutableIntStateOf(spool?.colour ?: 0xFF2B2B33.toInt()) }
	var name by remember { mutableStateOf(spool?.name.orEmpty()) }
	var net by remember { mutableStateOf(num(spool?.net ?: 1000.0)) }
	var tare by remember { mutableStateOf(num(spool?.tare)) }
	var price by remember { mutableStateOf(num(spool?.price?.takeIf { it > 0 })) }
	var left by remember { mutableStateOf(num(spool?.left)) }
	var profile by remember { mutableStateOf(spool?.profile.orEmpty()) }
	var count by remember { mutableIntStateOf(1) }
	var picking by remember { mutableStateOf(false) }
	var deleting by remember { mutableStateOf(false) }
	KitSheet(onDismiss, if (spool == null) tr("New spool") else tr("Edit spool")) {
		FormLabel(tr("Material"))
		FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
			for (m in Filament.MATERIALS) KitChip(m, on = material == m) { material = m }
		}
		Gap(6.dp)
		Field(material, { material = it }, tr("Material"))
		FormLabel(tr("Colour"))
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Box(Modifier.size(48.dp).clip(CircleShape).background(Color(colour)).border(1.dp, Theme.colors.line, CircleShape).clickable { picking = true })
			Field(name, { name = it }, tr("Name"), Modifier.weight(1f))
		}
		FormLabel(tr("Brand"))
		if (f.brands.isNotEmpty()) {
			FlowRow(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
				for (b in f.brands.keys.sorted()) KitChip(b, on = brand == b) {
					brand = b
					if (tare.isEmpty()) f.brands[b]?.let { tare = num(it) }
				}
			}
		}
		Field(brand, { brand = it }, tr("Brand"))
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Column(Modifier.weight(1f)) {
				FormLabel(tr("Net g"))
				Field(net, { net = it }, "1000", keyboard = KeyboardType.Decimal)
			}
			Column(Modifier.weight(1f)) {
				FormLabel(tr("Empty spool g"))
				Field(tare, { tare = it }, f.brands[brand]?.let(::num) ?: "–", keyboard = KeyboardType.Decimal)
			}
		}
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Column(Modifier.weight(1f)) {
				FormLabel(tr("Price €"))
				Field(price, { price = it }, "0", keyboard = KeyboardType.Decimal)
			}
			Column(Modifier.weight(1f)) {
				if (spool == null) {
					FormLabel(tr("Count"))
					Row(Modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
						IconBtn("minus") { count = (count - 1).coerceAtLeast(1) }
						Text("$count", Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(18f, 700), textAlign = TextAlign.Center)
						IconBtn("plus") { count = (count + 1).coerceAtMost(50) }
					}
				} else {
					FormLabel(tr("Left g"))
					Field(left, { left = it }, "0", keyboard = KeyboardType.Decimal)
				}
			}
		}
		FormLabel(tr("Orca profile"))
		Field(profile, { profile = it }, tr("Profile"))
		Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			if (spool != null) Btn(tr("Delete"), { deleting = true }, Modifier.weight(1f), primary = false, icon = "delete_outline")
			Btn(if (spool == null) tr("Add") else tr("Save"), {
				val body = Filament.body(
					material, colour, name, brand, Filament.number(net), Filament.number(tare), Filament.number(price), profile,
					count = if (spool == null) count else null, left = if (spool != null) Filament.number(left)?.takeIf { (it - spool.left).let { d -> d > 0.05 || d < -0.05 } } else null,
				)
				onDismiss()
				scope.launch { if (spool == null) app.repo.addSpool(body) else app.repo.editSpool(spool.id, body) }
			}, Modifier.weight(1f), enabled = material.isNotBlank())
		}
	}
	if (picking) ColourSheet(tr("Colour"), Rgb.of(colour shr 16 and 0xFF, colour shr 8 and 0xFF, colour and 0xFF), QUICK, { picking = false }) { colour = it.argb }
	if (deleting && spool != null) ConfirmSheet(tr("Delete %s", spool.label), tr("Delete"), onConfirm = {
		deleting = false
		onDismiss()
		scope.launch { app.repo.deleteSpool(spool.id) }
	}, onDismiss = { deleting = false })
}

private val QUICK = listOf(
	Rgb(0x2b, 0x2b, 0x33), Rgb(0xf2, 0xf0, 0xea), Rgb(0x9a, 0x9a, 0xa0), Rgb(0xd8, 0x34, 0x3a), Rgb(0xf0, 0x8a, 0x24), Rgb(0xf2, 0xc9, 0x3b),
	Rgb(0x3f, 0x9a, 0x62), Rgb(0x3c, 0x7f, 0xd6), Rgb(0x7a, 0x4c, 0xc2), Rgb(0xe9, 0x6f, 0xa8), Rgb(0x8a, 0x5a, 0x3c), Rgb(0xe9, 0xe2, 0xd0),
)

@Composable
private fun FormLabel(text: String) {
	Text(text, Modifier.padding(start = 4.dp, top = 12.dp, bottom = 6.dp), color = Theme.colors.muted, style = Theme.text(12.5f, 550), maxLines = 1)
}

// ── a spool's page ────────────────────────────────────────────────────────
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpoolScreen(app: App, nav: Nav, id: String) {
	val repo = app.repo
	val scope = rememberCoroutineScope()
	val state by repo.filament.collectAsState()
	val f = state
	val spool = f?.spool(id)
	var sheet by remember { mutableStateOf<SpoolSheet?>(null) }
	var setting by remember { mutableStateOf<String?>(null) }
	Body(onRefresh = { repo.refreshFilament() }) {
		BackHeader(spool?.label.orEmpty(), nav::pop, action = if (spool != null) HeaderAction("pencil") { sheet = SpoolSheet.Form(id) } else null)
		if (spool == null) {
			EmptyState("printer_3d_nozzle", tr("Gone"))
			return@Body
		}
		Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) { SpoolPic(spool, 150.dp) }
		Text(
			listOf(spool.material, spool.brand, Filament.price(spool.price)).filter { it.isNotEmpty() }.joinToString(" · "),
			Modifier.fillMaxWidth(), color = Theme.colors.muted, style = Theme.text(13f), textAlign = TextAlign.Center, maxLines = 1,
		)
		Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
			BigNumber("${spool.left.roundToInt()}", unit = "g", color = if (spool.low) Theme.colors.amber else Theme.colors.fg)
		}
		Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Btn(tr("Weigh"), { sheet = SpoolSheet.Weigh(id) }, Modifier.weight(1f), primary = false, icon = "scale_balance", height = 44.dp)
			Btn(if (spool.loaded) tr("In the printer") else tr("Load"), { scope.launch { repo.loadSpool(id) } }, Modifier.weight(1f), primary = false, icon = "printer_3d", height = 44.dp, enabled = !spool.loaded)
		}
		Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			DateCard(tr("Opened"), spool.opened, Modifier.weight(1f)) { setting = "opened" }
			DateCard(if (spool.dry) tr("Dry it") else tr("Dried"), spool.dried, Modifier.weight(1f), warn = spool.dry) { setting = "dried" }
		}
		Mini {
			MiniRow(tr("Label"), icon = "qrcode", first = true, onClick = { sheet = SpoolSheet.Label(id) })
		}
		if (spool.fits.isNotEmpty()) {
			Section(tr("Fits"), action = trn(spool.fits.size, "%d job", "%d jobs"))
			FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
				for (job in spool.fits) KitChip(job)
			}
		}
		if (spool.log.isNotEmpty()) {
			Section(tr("History"))
			Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Theme.colors.surface).padding(vertical = 4.dp)) {
				for (entry in spool.log.asReversed()) Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
					Column(Modifier.weight(1f)) {
						val title = when (entry.kind) {
							"print" -> entry.name.ifEmpty { tr("Print") }
							"weigh" -> tr("Weighed")
							else -> tr("Edited")
						}
						Text(title, color = if (entry.failed) Theme.colors.red else Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
						Text(Filament.shortDate(entry.at), color = Theme.colors.muted, style = Theme.text(12.5f))
					}
					Text((if (entry.grams > 0) "+" else if (entry.grams < 0) "−" else "") + Filament.grams(kotlin.math.abs(entry.grams)), color = Theme.colors.muted, style = Theme.text(14f, 600))
				}
			}
		}
	}
	if (f != null) SpoolSheets(app, f, sheet) { sheet = it }
	setting?.let { key ->
		ConfirmSheet(if (key == "opened") tr("Opened today") else tr("Dried today"), tr("Save"), onConfirm = {
			setting = null
			scope.launch { repo.editSpool(id, jsonOf(key to LocalDate.now().toString())) }
		}, onDismiss = { setting = null })
	}
}

@Composable
private fun DateCard(label: String, date: String?, modifier: Modifier, warn: Boolean = false, onClick: () -> Unit) {
	Column(modifier.clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface2).clickable(onClick = onClick).padding(12.dp)) {
		Text(label, color = if (warn) Theme.colors.amber else Theme.colors.muted, style = Theme.text(12.5f, 550))
		Text(Filament.shortDate(date), Modifier.padding(top = 4.dp), color = Theme.colors.fg, style = Theme.text(15f, 700))
	}
}
