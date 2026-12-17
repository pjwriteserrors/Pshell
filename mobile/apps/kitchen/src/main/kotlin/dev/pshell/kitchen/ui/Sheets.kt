package dev.pshell.kitchen.ui

import androidx.compose.foundation.background
import dev.pshell.lib.ui.tr
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.kitchen.App
import dev.pshell.kitchen.data.Bon
import dev.pshell.kitchen.data.Ing
import dev.pshell.kitchen.data.Part
import dev.pshell.kitchen.data.Place
import dev.pshell.kitchen.data.Receipt
import dev.pshell.kitchen.data.ReceiptLine
import dev.pshell.kitchen.data.Recipe
import dev.pshell.kitchen.data.Repo
import dev.pshell.kitchen.data.Shelf
import dev.pshell.kitchen.data.Step
import dev.pshell.kitchen.data.Stock
import dev.pshell.kitchen.data.Units
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.KitChip
import dev.pshell.lib.ui.Segmented
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.roundToInt

@Composable
fun Sheets(app: App, shell: Shell, nav: Nav, sheet: Sheet) {
	run {
		dev.pshell.lib.ui.KitSheet({ nav.closeSheet() }) {
			when (sheet) {
				is Sheet.New -> NewSheet(app, shell, nav, sheet)
				is Sheet.Failed -> FailedSheet(app, nav, sheet.request)
				is Sheet.Plan -> PlanSheet(app, nav, sheet)
				is Sheet.Cooked -> CookedSheet(app, nav, sheet)
				Sheet.Done -> DoneSheet(app, shell, nav)
				is Sheet.Stock -> StockSheet(app, shell, nav, sheet.key)
				is Sheet.Pick -> PickSheet(app, shell, nav, sheet)
				is Sheet.Facts -> FactsSheet(app, shell, nav, sheet)
				is Sheet.Item -> {}
			}
		}
	}
}

// ── plan ────────────────────────────────────────────────────────────────
@Composable
private fun ColumnScope.PlanSheet(app: App, nav: Nav, sheet: Sheet.Plan) {
	val repo = app.repo
	val plan by repo.plan.collectAsState()
	val settings by repo.settings.collectAsState()
	if (sheet.recipe != null) {
		val r = repo.recipes.value[sheet.recipe] ?: return
		SheetTitle(tr("Cook %s", r.label))
		dayChips(plan.entries.firstOrNull { it.value == r.id && !it.key.isBefore(LocalDate.now()) }?.key) { d ->
			repo.setPlan(d, r.id)
			val n = if (settings.planShop) repo.addMissing(r) else 0
			repo.say("${r.label} · ${dayText(d)}" + if (n > 0) " · " + tr("%d → Shop", n) else "")
			nav.sheet = null
		}
		plan.entries.firstOrNull { it.value == r.id && !it.key.isBefore(LocalDate.now()) }?.let { e ->
			Gap(12.dp)
			Button(tr("Remove"), "calendar_remove_outline", Modifier.fillMaxWidth(), tone = "quiet") { repo.setPlan(e.key, null); nav.sheet = null }
		}
	} else {
		val day = sheet.day ?: LocalDate.now()
		SheetTitle(dayText(day))
		for (r in repo.recipes.value.values.sortedBy { it.label }) {
			val m = repo.missing(r).size
			PickRow(r.icon, r.label, "${r.minutes.takeIf { it > 0 }?.let { tr("%d min", it) + " · " } ?: ""}${if (m > 0) tr("%d missing", m) else tr("all there")}") {
				repo.setPlan(day, r.id)
				val n = if (settings.planShop) repo.addMissing(r) else 0
				repo.say("${r.label} · ${dayText(day)}" + if (n > 0) " · " + tr("%d → Shop", n) else "")
				nav.sheet = null
			}
		}
	}
	Gap(8.dp)
	OptionRow(tr("Add missing to Shop")) { Toggle(settings.planShop) { repo.saveSettings(settings.copy(planShop = it)) } }
}

// ── cooked / eaten ──────────────────────────────────────────────────────
@Composable
private fun ColumnScope.CookedSheet(app: App, nav: Nav, sheet: Sheet.Cooked) {
	val repo = app.repo
	val r = repo.recipes.value[sheet.recipe] ?: return
	val settings by repo.settings.collectAsState()
	var eaten by remember { mutableStateOf(1.0) }
	val s = repo.serving(r)
	SheetTitle(r.label)
	Panel(flat = true) {
		OptionRow(if (settings.logHealth) tr("Log in Health") else tr("Health")) {
			Stepper(tr("%s serv.", Repo.fmt(eaten)), { eaten = (eaten - 0.5).coerceAtLeast(0.0) }, { eaten += 0.5 }, small = true)
		}
		if (s.isNotEmpty()) Small(tr("%1\$d kcal · %2\$d g protein", ((s["kcal"] ?: 0.0) * eaten).roundToInt(), ((s["protein"] ?: 0.0) * eaten).roundToInt()), Modifier.padding(start = 6.dp, bottom = 8.dp))
		Line()
		OptionRow(tr("Take from pantry")) { Toggle(settings.usePantry) { repo.saveSettings(settings.copy(usePantry = it)) } }
	}
	Gap(14.dp)
	Button(tr("Save"), "check", Modifier.fillMaxWidth()) {
		val added = repo.cooked(r, if (settings.logHealth) eaten else 0.0, sheet.cooked)
		nav.sheet = null
		if (nav.pages.lastOrNull() is Page.Cooking) nav.pop()
		repo.say((if (settings.logHealth && eaten > 0) tr("%s serv. → Health", Repo.fmt(eaten)) else tr("Done")) + if (added.isNotEmpty()) " · " + tr("%d → Shop", added.size) else "")
	}
}

// ── done shopping ───────────────────────────────────────────────────────
@Composable
private fun ColumnScope.DoneSheet(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val items by repo.items.collectAsState()
	val cart = items.filter { it.got }
	var reading by remember { mutableStateOf(false) }
	var read by remember { mutableStateOf<Bon.Read?>(null) }
	var store by remember { mutableStateOf("") }
	var split by rememberSaveable { mutableStateOf(0) }
	val c = Theme.colors
	val bon = read
	if (bon == null) {
		SheetTitle(tr("%d in the cart", cart.size))
		Small(items.count { !it.got }.let { if (it > 0) tr("%d stay on the list", it) else tr("List done") })
		Gap(16.dp)
		if (reading) Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = c.primary) }
		else {
			Button(tr("Scan receipt"), "camera_document", Modifier.fillMaxWidth()) {
				shell.photo { uri ->
					if (uri == null) return@photo
					reading = true
					shell.read(uri) { text ->
						reading = false
						val b = Bon.read(text.orEmpty())
						if (b.lines.isEmpty() && b.total == null) repo.say(tr("No receipt found")) else { read = b; store = b.store }
					}
				}
			}
			Gap(8.dp)
			Button(tr("Done"), null, Modifier.fillMaxWidth(), tone = "quiet") { repo.finishShopping(null); nav.sheet = null; repo.say(tr("%d → Pantry", cart.size)) }
		}
		return
	}
	Row(verticalAlignment = Alignment.CenterVertically) {
		Column(Modifier.weight(1f)) {
			Input(store, { store = it }, tr("Store"))
		}
		Spacer(Modifier.size(12.dp))
		Text(euro(bon.total ?: 0.0), color = c.fg, style = Theme.text(24f, 700, (-0.6).sp))
	}
	Gap(10.dp)
	Panel(flat = true) {
		for ((i, l) in bon.lines.take(40).withIndex()) {
			if (i > 0) Line()
			val matched = cart.firstOrNull { Bon.match(it.name, listOf(l)) != null }
			Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				if (matched != null) Glyph("check", 14f, c.green)
				Text(l.name, Modifier.weight(1f), color = c.fg, style = Theme.text(13.5f), maxLines = 1)
				Text(euro(l.price), color = c.muted, style = Theme.text(13.5f))
			}
		}
	}
	Gap(14.dp)
	Segmented(listOf(tr("Household · ½"), tr("Me")), split, { split = it })
	Gap(14.dp)
	Button(tr("Save to Expenses"), "wallet_outline", Modifier.fillMaxWidth()) {
		val r = Receipt("bon:" + Repo.hex(6), store.trim(), System.currentTimeMillis(), bon.total ?: bon.lines.sumOf { it.price }, bon.lines, if (split == 0) "house" else "me", repo.me)
		repo.finishShopping(r)
		nav.sheet = null
		repo.say(tr("%s → Expenses", euro(r.total)))
	}
}

// ── a pantry entry ──────────────────────────────────────────────────────
@Composable
private fun ColumnScope.StockSheet(app: App, shell: Shell, nav: Nav, key: String?) {
	val repo = app.repo
	val stock by repo.stock.collectAsState()
	val scope = rememberCoroutineScope()
	var newKey by remember { mutableStateOf<String?>(null) }
	val s = (key ?: newKey)?.let { stock[it] }
	val c = Theme.colors
	if (s == null) {
		// add: Health's ingredients, a barcode, or a name
		var q by remember { mutableStateOf("") }
		var scanning by remember { mutableStateOf(false) }
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Box(Modifier.weight(1f)) { Input(q, { q = it }, tr("Health ingredients")) }
			Box(Modifier.size(46.dp).clip(CircleShape).background(c.surface2).clickable {
				shell.scan { code ->
					scanning = true
					scope.launch {
						val p = repo.offBarcode(code)
						scanning = false
						if (p == null) { repo.say(tr("Not found")); return@launch }
						val ing = repo.keepIng(p.ing)
						val st = Stock("pt:" + Stock.keyOf(ing.name), ing.name, ing.id, Shelf.place(ing.name), p.pack ?: 1.0, p.pack ?: 500.0, p.packUnit, Shelf.estimate(ing.name, false, null), "est")
						repo.saveStock(st)
						newKey = st.key
					}
				}
			}, contentAlignment = Alignment.Center) { if (scanning) CircularProgressIndicator(Modifier.size(18.dp), color = c.primary, strokeWidth = 2.dp) else Glyph("barcode_scan", 21f) }
		}
		Gap(6.dp)
		val found = repo.searchIngs(q).filter { i -> repo.stockOf(i.name, i.id) == null }.take(8)
		for (i in found) PickRow("food_apple_outline", i.label, listOfNotNull(i.brand.ifEmpty { null }, i.kcal?.let { "${it.roundToInt()} kcal / 100 ${i.unit}" }).joinToString(" · ")) {
			val pcs = i.piece != null
			val pack = if (pcs) 6.0 else if (i.unit == "ml") 1000.0 else 500.0
			val st = Stock("pt:" + Stock.keyOf(i.name), i.name, i.id, Shelf.place(i.name), pack, pack, if (pcs) "pcs" else i.unit, Shelf.estimate(i.name, false, null), "est")
			repo.saveStock(st)
			newKey = st.key
		}
		if (q.isNotBlank() && found.none { it.name.equals(q.trim(), true) }) PickRow("plus", q.trim().replaceFirstChar { it.uppercase() }) {
			val name = q.trim().replaceFirstChar { it.uppercase() }
			val st = Stock("pt:" + Stock.keyOf(name), name, "", Shelf.place(name), 500.0, 500.0, "g", Shelf.estimate(name, false, null), "est")
			repo.saveStock(st)
			newKey = st.key
		}
		return
	}
	// one entry: amount, pack, best-before, place
	Row(verticalAlignment = Alignment.CenterVertically) {
		Column(Modifier.weight(1f)) {
			Strong(s.label, size = 20f, lines = 2)
			Small(tr("Pack %s", amountText(s, s.pack)) + (repo.ing(s.ref)?.kcal?.let { " · ${it.roundToInt()} kcal / 100 ${s.unit.takeIf { u -> u != "pcs" } ?: "g"}" } ?: ""), lines = 1)
		}
		if (!s.out) KitChip(tr("Out")) { repo.saveStock(s.copy(amount = 0.0)) }
	}
	// scanned, but Open Food Facts had no values
	repo.ing(s.ref)?.takeIf { it.per100.isEmpty() }?.let { i ->
		Gap(12.dp)
		Panel(flat = true, padding = androidx.compose.foundation.layout.PaddingValues(12.dp)) { FactsPanel(app, shell, i) }
	}
	Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally)) {
		Box(Modifier.size(46.dp).clip(CircleShape).background(c.surface2).clickable { repo.saveStock(s.copy(amount = (s.amount - stepOf(s)).coerceAtLeast(0.0))) }, contentAlignment = Alignment.Center) { Glyph("minus", 20f) }
		Text(if (s.out) "0" else amountText(s), color = c.fg, style = Theme.text(34f, 750, (-1).sp))
		Box(Modifier.size(46.dp).clip(CircleShape).background(c.surface2).clickable { repo.saveStock(s.copy(amount = s.amount + stepOf(s))) }, contentAlignment = Alignment.Center) { Glyph("plus", 20f) }
	}
	Gap(12.dp)
	Flow(8.dp) {
		for ((label, f) in listOf("¼" to 0.25, "½" to 0.5, tr("1 pack") to 1.0, tr("2 packs") to 2.0)) KitChip(label, on = s.amount == s.pack * f, outline = true) { repo.saveStock(s.copy(amount = s.pack * f)) }
	}
	// best-before
	Ah("calendar_clock", tr("Best before"))
	Panel(flat = true, padding = androidx.compose.foundation.layout.PaddingValues(12.dp)) {
		var reading by remember { mutableStateOf(false) }
		Row(verticalAlignment = Alignment.CenterVertically) {
			Column(Modifier.weight(1f)) {
				val d = daysLeft(s.best)
				Strong(if (d == null) "–" else "${expText(d)} · ${s.best!!.dayOfMonth}.${s.best.monthValue}.${s.best.year % 100}", size = 17f)
				Small(when (s.bestFrom) { "scan" -> tr("From the pack"); "est" -> tr("Estimated"); "hand" -> tr("Set by hand"); else -> tr("No date") }, lines = 1)
			}
			Box(Modifier.size(42.dp).clip(CircleShape).background(c.surface3).clickable {
				shell.photo { uri ->
					if (uri == null) return@photo
					reading = true
					shell.read(uri) { text ->
						reading = false
						val d = Shelf.readDate(text.orEmpty())
						if (d == null) repo.say(tr("No date found")) else repo.saveStock(s.copy(best = d, bestFrom = "scan"))
					}
				}
			}, contentAlignment = Alignment.Center) { if (reading) CircularProgressIndicator(Modifier.size(18.dp), color = c.primary, strokeWidth = 2.dp) else Glyph("camera_outline", 20f) }
		}
		Gap(10.dp)
		Flow(6.dp) {
			KitChip("≈", icon = "auto_fix", outline = true) { repo.saveStock(s.copy(best = Shelf.estimate(s.name, s.opened, s.place), bestFrom = "est")) }
			for ((label, days) in listOf("+1" to 1L, "+3" to 3L, "+7" to 7L, "+30" to 30L)) KitChip(label, outline = true) {
				repo.saveStock(s.copy(best = (s.best ?: LocalDate.now()).plusDays(days), bestFrom = "hand"))
			}
			KitChip("−1", outline = true) { repo.saveStock(s.copy(best = (s.best ?: LocalDate.now()).minusDays(1), bestFrom = "hand")) }
		}
		Gap(6.dp)
		OptionRow(tr("Opened")) {
			Toggle(s.opened) { on ->
				val opened = Shelf.estimate(s.name, true, s.place)
				val best = if (on && (s.best == null || s.best.isAfter(opened))) opened else s.best
				repo.saveStock(s.copy(opened = on, best = best, bestFrom = if (best != s.best) "est" else s.bestFrom))
			}
		}
	}
	Gap(14.dp)
	Segmented(Place.entries.map { tr(it.label) }, Place.entries.indexOf(s.place), { repo.saveStock(s.copy(place = Place.entries[it])) })
	Gap(14.dp)
	Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Button("", "delete_outline", tone = "quiet") { repo.removeStock(s.key); nav.sheet = null }
		Button(tr("Done"), null, Modifier.weight(1f)) { nav.sheet = null }
	}
}

// ── a scanned product without values (docs/mockups/health-scan-no-facts.html) ──
/** the label's photo (Claude reads it) or an estimate from the name; a spinner while Claude works (foodai.py, `kind: facts`) */
@Composable
private fun ColumnScope.FactsPanel(app: App, shell: Shell, i: Ing) {
	val repo = app.repo
	val version by repo.version.collectAsState()
	val asked = remember(version) { repo.factsOf(i.id) }
	val state = asked?.second?.get("state").str
	val c = Theme.colors
	if (asked != null && state != "failed") {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			CircularProgressIndicator(Modifier.size(20.dp), color = c.primary, strokeWidth = 2.dp)
			Small(if (asked.second["from"].str == "label") tr("Reading the label") else tr("Estimating"), lines = 1)
		}
		return
	}
	Box(Modifier.clip(CircleShape).background(c.amber.copy(alpha = 0.16f)).padding(horizontal = 9.dp, vertical = 2.dp)) {
		Text(tr("NO NUTRITION FACTS"), color = c.amber, style = Theme.text(10.5f, 700, 0.5.sp))
	}
	if (state == "failed") Small(asked!!.second["error"].str.ifEmpty { tr("No answer") }, Modifier.padding(top = 6.dp))
	Gap(12.dp)
	var reading by remember { mutableStateOf(false) }
	Button(if (reading) "…" else tr("Photo of the label"), "camera_outline", Modifier.fillMaxWidth(), enabled = !reading) {
		shell.photo { uri ->
			if (uri == null) return@photo
			reading = true
			val photo = shell.photos(listOf(uri)).firstOrNull()
			if (photo == null) {
				reading = false
				repo.say(tr("Photo too large"))
				return@photo
			}
			// the text read here (the whole picture) goes along: Claude has the numbers even where the photo is soft
			shell.read(uri) { text ->
				reading = false
				repo.askFacts(i, photo, text)
			}
		}
	}
	Gap(8.dp)
	Button(tr("Estimate"), null, Modifier.fillMaxWidth(), tone = "quiet") { repo.askFacts(i, null) }
}

@Composable
private fun ColumnScope.FactsSheet(app: App, shell: Shell, nav: Nav, sheet: Sheet.Facts) {
	val version by app.repo.version.collectAsState()
	val i = remember(version) { app.repo.ing(sheet.ing) }
	if (i == null || i.per100.isNotEmpty()) {
		LaunchedEffect(Unit) { nav.sheet = sheet.back }
		return
	}
	Strong(i.label, size = 20f, lines = 2)
	if (i.brand.isNotEmpty()) Small(i.brand, lines = 1)
	Gap(10.dp)
	FactsPanel(app, shell, i)
}

// ── pick an ingredient: Health's, or one from Open Food Facts ──────────
@Composable
private fun ColumnScope.PickSheet(app: App, shell: Shell, nav: Nav, sheet: Sheet.Pick) {
	val repo = app.repo
	val scope = rememberCoroutineScope()
	var q by remember { mutableStateOf("") }
	var off by remember { mutableStateOf<List<Ing>>(emptyList()) }
	var busy by remember { mutableStateOf(false) }
	val c = Theme.colors
	fun choose(i: Ing) {
		val kept = repo.keepIng(i)
		nav.sheet = if (kept.per100.isEmpty()) Sheet.Facts(kept.id, sheet.back) else sheet.back
		sheet.onPick(kept)
	}
	Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Box(Modifier.weight(1f)) { Input(q, { q = it; off = emptyList() }, tr("Health ingredients"), onDone = {
			busy = true
			scope.launch { off = repo.offSearch(q).map { it.ing }; busy = false }
		}) }
		Box(Modifier.size(46.dp).clip(CircleShape).background(c.surface2).clickable {
			shell.scan { code -> busy = true; scope.launch { repo.offBarcode(code)?.let { choose(it.ing) } ?: repo.say(tr("Not found")); busy = false } }
		}, contentAlignment = Alignment.Center) { Glyph("barcode_scan", 21f) }
	}
	Gap(6.dp)
	for (i in repo.searchIngs(q).take(8)) PickRow("food_apple_outline", i.label, listOfNotNull(i.brand.ifEmpty { null }, i.kcal?.let { "${it.roundToInt()} kcal · ${(i.protein ?: 0.0).roundToInt()} g protein / 100 ${i.unit}" }).joinToString(" · ")) { choose(i) }
	if (q.isNotBlank()) {
		Ah("magnify", "Open Food Facts", if (off.isEmpty() && !busy) tr("Search") else null) { busy = true; scope.launch { off = repo.offSearch(q).map { it.ing }; busy = false } }
		if (busy) CircularProgressIndicator(Modifier.size(22.dp).align(Alignment.CenterHorizontally), color = c.primary, strokeWidth = 2.dp)
		for (i in off.take(10)) PickRow("earth", i.name, listOfNotNull(i.brand.ifEmpty { null }, i.kcal?.let { "${it.roundToInt()} kcal / 100 ${i.unit}" }).joinToString(" · ")) { choose(i) }
	}
}

// ── the editor ──────────────────────────────────────────────────────────
@Composable
fun EditScreen(app: App, nav: Nav, id: String?) {
	val repo = app.repo
	val old = id?.let { repo.recipes.value[it] }
	var name by rememberSaveable { mutableStateOf(old?.name.orEmpty()) }
	var servings by rememberSaveable { mutableStateOf(old?.servings ?: 2) }
	var minutes by rememberSaveable { mutableStateOf(old?.minutes ?: 0) }
	val parts = remember { mutableStateListOf<Part>().also { it.addAll(old?.parts.orEmpty()) } }
	val steps = remember { mutableStateListOf<Step>().also { it.addAll(old?.steps.orEmpty()) } }
	var step by remember { mutableStateOf("") }
	var stepMin by remember { mutableStateOf(0) }
	val c = Theme.colors
	Box(Modifier.fillMaxSize()) {
		Body(bottom = 100.dp) {
			SubHead(if (old == null) tr("New recipe") else tr("Edit"), "close", onBack = { nav.pop() })
			Input(name, { name = it }, tr("Name"))
			Row(Modifier.padding(top = 12.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Stepper(tr("%d min", minutes), { minutes = (minutes - 5).coerceAtLeast(0) }, { minutes += 5 }, small = true)
				Spacer(Modifier.weight(1f))
				Stepper("$servings ×", { servings = (servings - 1).coerceAtLeast(1) }, { servings += 1 }, small = true)
			}
			Ah("format_list_bulleted", tr("Ingredients"))
			Panel(flat = true) {
				for ((i, p) in parts.withIndex()) {
					if (i > 0) Line()
					val ing = repo.ing(p.ref)
					Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
						Column(Modifier.weight(1f)) {
							androidx.compose.foundation.text.BasicTextField(
								p.name, { v -> if (i < parts.size) parts[i] = p.copy(name = v) }, Modifier.fillMaxWidth(),
								textStyle = Theme.text(14f, 650).copy(color = c.fg), singleLine = true,
								cursorBrush = androidx.compose.ui.graphics.SolidColor(c.primary),
							)
							ing?.kcal?.let { Small("${(it * p.grams / 100).roundToInt()} kcal", lines = 1) }
						}
						Stepper(Units.gramsText(p.grams, ing?.piece), { parts[i] = p.copy(grams = (p.grams - gramStep(p.grams, ing?.piece)).coerceAtLeast(0.0)) }, { parts[i] = p.copy(grams = p.grams + gramStep(p.grams, ing?.piece)) }, small = true)
						Box(Modifier.size(28.dp).clip(CircleShape).clickable { parts.removeAt(i) }, contentAlignment = Alignment.Center) { Glyph("close", 16f, c.faint) }
					}
				}
				Row(Modifier.fillMaxWidth().clickable { nav.sheet = Sheet.Pick { i -> parts += Part(i.id, i.name, i.piece ?: 100.0) } }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					Box(Modifier.size(26.dp).clip(CircleShape).background(c.primarySoft), contentAlignment = Alignment.Center) { Glyph("plus", 15f, c.primary) }
					Strong(tr("Ingredient"), color = c.primary, size = 14f)
				}
			}
			Ah("chef_hat", tr("Steps"))
			Panel(flat = true) {
				for ((i, st) in steps.withIndex()) {
					if (i > 0) Line()
					Row(Modifier.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
						Text("${i + 1}", color = c.muted, style = Theme.text(13f, 750))
						Text(st.text + if (st.minutes > 0) " · " + tr("%d min", st.minutes) else "", Modifier.weight(1f), color = c.fg, style = Theme.text(14f))
						Box(Modifier.size(28.dp).clip(CircleShape).clickable { steps.removeAt(i) }, contentAlignment = Alignment.Center) { Glyph("close", 16f, c.faint) }
					}
				}
				Gap(6.dp)
				Input(step, { step = it }, tr("Step %d", steps.size + 1), single = false, onDone = null)
				Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					Stepper(if (stepMin > 0) tr("%d min", stepMin) else tr("Timer"), { stepMin = (stepMin - 1).coerceAtLeast(0) }, { stepMin += 1 }, small = true)
					Spacer(Modifier.weight(1f))
					Button(tr("Add"), "plus", Modifier.height(40.dp), tone = "tonal", enabled = step.isNotBlank()) { steps += Step(step.trim(), stepMin); step = ""; stepMin = 0 }
				}
			}
			Gap(10.dp)
		}
		Row(Modifier.align(Alignment.BottomCenter).padding(start = 14.dp, end = 14.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			if (old != null) Button("", "delete_outline", Modifier.height(56.dp), tone = "quiet") { repo.removeRecipe(old.id); nav.pop(); nav.pop() }
			Button(tr("Save"), "check", Modifier.weight(1f).height(56.dp), enabled = name.isNotBlank()) {
				val extra = step.trim().takeIf { it.isNotEmpty() }?.let { listOf(Step(it, stepMin)) }.orEmpty()
				var r = repo.saveRecipe((old ?: Recipe("", "", icon = iconFor(name), color = listOf(0xFFF0A23C, 0xFFFF9A7A, 0xFFFFD166, 0xFF9BD36B, 0xFFB79CFF, 0xFF7EC8FF)[kotlin.math.abs(name.hashCode()) % 6]))
					.copy(name = name.trim(), servings = servings, minutes = minutes, steps = steps.toList() + extra,
						// a renamed ingredient without a Health one is looked up again
						parts = parts.filter { it.name.isNotBlank() }.map { p -> if (p.ref.isEmpty()) p.copy(name = p.name.trim(), ref = repo.matchIng(p.name)?.id.orEmpty()) else p.copy(name = p.name.trim()) }))
				nav.pop()
				if (old == null) nav.push(Page.Recipe(r.id))
				repo.say(tr("Saved"))
			}
		}
	}
}

// ── settings ────────────────────────────────────────────────────────────
@Composable
fun SettingsScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val s by repo.settings.collectAsState()
	val info by repo.offersInfo.collectAsState()
	var editZip by remember { mutableStateOf(false) }
	dev.pshell.lib.ui.SettingsPage(nav::pop) {
		dev.pshell.lib.ui.SettingsGroup(label = tr("Cooking")) {
			dev.pshell.lib.ui.SettingToggle("heart_pulse", tr("Log cooked meals in Health"), s.logHealth, { repo.saveSettings(s.copy(logHealth = it)) })
			dev.pshell.lib.ui.SettingToggle("fridge_outline", tr("Take cooked amounts from the pantry"), s.usePantry, { repo.saveSettings(s.copy(usePantry = it)) })
			dev.pshell.lib.ui.SettingToggle("fridge_alert_outline", tr("Under ¼ pack → Shop"), s.autoLow, { repo.saveSettings(s.copy(autoLow = it)) })
			dev.pshell.lib.ui.SettingToggle("calendar_week", tr("Planned recipes: missing → Shop"), s.planShop, { repo.saveSettings(s.copy(planShop = it)) })
		}
		dev.pshell.lib.ui.SettingsGroup(label = tr("Offers")) {
			dev.pshell.lib.ui.SettingRow(
				"map_marker_outline", tr("Postcode"), value = s.zip.ifBlank { tr("Missing") }, warn = s.zip.isBlank(), nav = true, onClick = { editZip = true },
			)
			offersError(info)?.let { error -> dev.pshell.lib.ui.SettingRow("tag_outline", "marktguru", sub = error, warn = true) }
		}
		dev.pshell.lib.ui.SettingsGroup(label = tr("Receipts")) {
			dev.pshell.lib.ui.SettingRow("wallet_outline", tr("Save to"), value = "Expenses", nav = true, onClick = { shell.openApp(EXPENSES, "receipts") })
		}
	}
	if (editZip) {
		var zip by remember { mutableStateOf(s.zip) }
		val save = { repo.saveSettings(s.copy(zip = zip.trim())); editZip = false }
		dev.pshell.lib.ui.KitSheet({ editZip = false }, tr("Postcode")) {
			Input(zip, { zip = it.filter(Char::isDigit).take(5) }, tr("Postcode"), number = true, onDone = save)
			Gap(16.dp)
			Button(tr("Save"), null, Modifier.fillMaxWidth(), onClick = save)
		}
	}
}
