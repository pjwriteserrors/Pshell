package dev.pshell.skin.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.ChipRow
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.KitBar
import dev.pshell.lib.ui.KitChip
import dev.pshell.lib.ui.KitPill
import dev.pshell.lib.ui.RoundIcon
import dev.pshell.lib.ui.Section
import dev.pshell.lib.ui.Segmented
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.Tone
import dev.pshell.skin.App
import dev.pshell.skin.data.CATEGORIES
import dev.pshell.skin.data.Found
import dev.pshell.skin.data.Inci
import dev.pshell.skin.data.Lookup
import dev.pshell.skin.data.Planner
import dev.pshell.skin.data.Product
import dev.pshell.skin.data.Slot
import dev.pshell.skin.data.Status
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil

fun eur(v: Double): String = "%.2f €".format(Locale.GERMANY, v)

private fun avg(vararg v: Int): Double = v.filter { it > 0 }.let { if (it.isEmpty()) 0.0 else it.average() }

fun recText(r: Int): String = when {
	r >= 14 -> tr("2× daily")
	r >= 7 -> tr("daily")
	else -> tr("%d× a week", r)
}

@Composable
fun ProductsScreen(app: App, nav: Nav) {
	val repo = app.repo
	val products by repo.products.collectAsState()
	val profile by repo.profile.collectAsState()
	val routine by repo.routine.collectAsState()
	var seg by remember { mutableStateOf(Status.Mine) }
	var cat by remember { mutableStateOf("all") }
	var query by remember { mutableStateOf<String?>(null) }
	val all = products.values.filter { !it.task }
	val list = all.filter { p ->
		val q = query
		if (!q.isNullOrBlank()) (p.name + " " + p.brand + " " + p.ings.joinToString(" ")).contains(q, true)
		else p.status == seg && (cat == "all" || p.cat == cat)
	}.sortedByDescending { it.added }
	val today = repo.today()
	Body {
		dev.pshell.lib.ui.PageHeader(tr("Products"), Modifier.padding(top = 10.dp), actions = listOf(
			dev.pshell.lib.ui.HeaderAction(if (query != null) "close" else "magnify") { query = if (query == null) "" else null },
			dev.pshell.lib.ui.HeaderAction("plus") { nav.push(Page.Edit()) },
		))
		query?.let { Input(it, { v -> query = v }, tr("Name, brand, ingredient")); Gap(10.dp) }
		if (query == null) {
			ChipRow {
				for (st in Status.entries) KitChip("${st.label} · ${all.count { it.status == st }}", on = seg == st) { seg = st }
			}
			ChipRow(Modifier.padding(top = 8.dp)) {
				KitChip(tr("All"), on = cat == "all") { cat = "all" }
				for ((k, n) in CATEGORIES) KitChip(n, on = cat == k) { cat = k }
			}
		}
		Gap(6.dp)
		if (list.isEmpty()) dev.pshell.lib.ui.EmptyState("lotion_outline", if (all.isEmpty()) tr("No products yet") else tr("Nothing here"))
		for (p in list) {
			val inSlots = Slot.entries.filter { s -> routine[s].any { it.p == p.id } }
			val months = p.monthsLeft(today)
			val check = remember(p, profile, products) { repo.check(p) }
			Row(
				Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable { nav.push(Page.Product(p.id)) }.padding(horizontal = 6.dp, vertical = 9.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp),
			) {
				ProductIcon(p, 46.dp)
				Column(Modifier.weight(1f)) {
					Text(p.name, color = Theme.colors.fg, style = Theme.text(15f, 650), maxLines = 1, overflow = TextOverflow.Ellipsis)
					val sub = listOf(p.brand) + if (p.status == Status.Mine) listOf(inSlots.joinToString(", ") { it.label.lowercase() }.ifEmpty { tr("not in routine") }) else listOfNotNull(p.price?.let(::eur))
					Small(sub.filter { it.isNotEmpty() }.joinToString(" · "))
					val r = avg(p.effect, p.priceRating, p.feel)
					if (r > 0) Box(Modifier.padding(top = 3.dp)) { Stars(r, 13f) }
				}
				when {
					check.safety == dev.pshell.skin.data.Safety.Avoid -> KitPill(tr("Avoid"), Tone.Bad)
					p.status == Status.Mine && p.left <= 15 -> KitPill("${p.left} %", Tone.Warn)
					p.status == Status.Mine && months != null && months <= 2 -> KitPill(if (months <= 0) tr("expired") else tr("%d mo left", ceil(months).toInt()), Tone.Bad)
					p.status == Status.Wish -> KitPill(when (check.fit) { dev.pshell.skin.data.Fit.Yes -> tr("Worth it"); dev.pshell.skin.data.Fit.Maybe -> tr("Maybe"); else -> tr("Skip") }, when (check.fit) { dev.pshell.skin.data.Fit.Yes -> Tone.Ok; dev.pshell.skin.data.Fit.Maybe -> Tone.Warn; else -> Tone.Bad })
				}
			}
		}
	}
}

@Composable
fun ProductScreen(app: App, nav: Nav, id: String) {
	val repo = app.repo
	val products by repo.products.collectAsState()
	val profile by repo.profile.collectAsState()
	val routine by repo.routine.collectAsState()
	repo.days.collectAsState().value
	val p = products[id] ?: run { LaunchedEffect(Unit) { nav.pop() }; return }
	val today = repo.today()
	val c = Theme.colors
	Body(bottom = 30.dp) {
		SubHead(p.name, onBack = { nav.pop() }) {
			RoundIcon("pencil_outline", size = 38.dp) { nav.push(Page.Edit(p.id)) }
			RoundIcon("dots_vertical", size = 38.dp) { nav.sheet = Sheet.Menu(p.id) }
		}
		dev.pshell.lib.ui.Hero {
			Row(verticalAlignment = Alignment.Top) {
				Column(Modifier.weight(1f)) {
					Small(listOf(p.brand, p.size).filter { it.isNotEmpty() }.joinToString(" · "))
					Text(p.name, Modifier.padding(top = 2.dp), color = c.fg, style = Theme.text(24f, 780, (-0.6).sp), maxLines = 3)
					ChipRow(Modifier.padding(top = 6.dp)) {
						KitPill(CATEGORIES[p.cat] ?: tr("Other"), Tone.Accent)
						for (s in Slot.entries.filter { s -> routine[s].any { it.p == p.id } }) KitPill(s.label, Tone.Accent)
						p.price?.let { KitPill(eur(it)) }
					}
				}
				Box(Modifier.size(52.dp).clip(dev.pshell.lib.ui.CookieShape).background(c.primary), contentAlignment = Alignment.Center) { Glyph(p.glyph, 26f, c.onPrimary) }
			}
		}
		Gap(12.dp)
		CheckCard(remember(p, profile, products) { repo.check(p) })
		if (p.ings.isNotEmpty()) OnlineCard(app, p)
		Section(tr("Mine"))
		dev.pshell.lib.ui.KitCard {
			for ((label, value, set) in listOf(
				Triple(tr("Effect"), p.effect) { v: Int -> repo.saveProduct(p.copy(effect = if (p.effect == v) 0 else v)) },
				Triple(tr("Price"), p.priceRating) { v: Int -> repo.saveProduct(p.copy(priceRating = if (p.priceRating == v) 0 else v)) },
				Triple(tr("Feel"), p.feel) { v: Int ->
					val nv = if (p.feel == v) 0 else v
					repo.saveProduct(p.copy(feel = nv))
					if (nv in 1..2) {
						val names = dev.pshell.skin.data.culprits(listOf(p), products.values.toList(), profile.avoid)
						if (names.isNotEmpty()) nav.sheet = Sheet.Culprit(listOf(p.id), names)
					}
				},
			)) {
				Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
					Text(label, Modifier.weight(1f), color = c.fg, style = Theme.text(14.5f))
					Stars(value.toDouble(), 24f, set)
				}
			}
		}
		if (p.status == Status.Wish) {
			Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Btn(tr("Remove"), { repo.deleteProduct(p.id); nav.pop() }, Modifier.weight(1f), primary = false)
				Btn(tr("I bought it"), { repo.setStatus(p.id, Status.Mine) }, Modifier.weight(1.3f))
			}
		} else {
			Section(tr("Use"))
			dev.pshell.lib.ui.KitCard {
				val pw = repo.perWeek(p.id)
				Row(verticalAlignment = Alignment.CenterVertically) {
					Text(tr("Recommended"), Modifier.weight(1f), color = c.fg, style = Theme.text(14f))
					RoundIcon("minus", size = 32.dp) { repo.saveProduct(p.copy(rec = stepRec(p.rec, -1))) }
					Text(recText(p.rec), Modifier.width(78.dp), color = c.fg, style = Theme.text(13.5f, 700), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
					RoundIcon("plus", size = 32.dp) { repo.saveProduct(p.copy(rec = stepRec(p.rec, 1))) }
				}
				Gap(10.dp)
				Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					Text(tr("You · 4 weeks"), Modifier.width(110.dp), color = c.fg, style = Theme.text(13.5f))
					KitBar((pw / maxOf(1, p.rec)).toFloat(), Modifier.weight(1f), height = 10.dp)
					Text("%.1f×".format(Locale.GERMANY, pw), Modifier.width(44.dp), color = c.fg, style = Theme.text(12.5f, 700), textAlign = androidx.compose.ui.text.style.TextAlign.End)
				}
				Gap(14.dp)
				val opened = p.opened
				if (opened == null) Btn(tr("Opened today"), { repo.saveProduct(p.copy(opened = today)) }, primary = false)
				else {
					val left = p.monthsLeft(today) ?: 0.0
					Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
						Glyph("timer_sand", 16f, c.muted)
						Small(tr("Opened %s", opened.format(DateTimeFormatter.ofPattern(if (dev.pshell.lib.ui.Lang.de) "d. MMM" else "d MMM", dev.pshell.lib.ui.Lang.locale))))
						KitBar((1 - left / p.pao).toFloat(), Modifier.weight(1f), color = if (left < 2) WARN else c.primary)
						Text(if (left <= 0) tr("expired") else tr("%d mo", ceil(left).toInt()), color = c.fg, style = Theme.text(12.5f, 700))
					}
					ChipRow(Modifier.padding(top = 6.dp)) {
						for (m in listOf(3, 6, 12, 24)) KitChip("$m M", on = p.pao == m) { repo.saveProduct(p.copy(pao = m)) }
					}
				}
				if (p.status == Status.Mine) {
					var left by remember(p.id) { mutableFloatStateOf(p.left.toFloat()) }
					Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
						Text(tr("Left"), Modifier.width(40.dp), color = c.muted, style = Theme.text(13f))
						Slider(
							left, { left = it }, Modifier.weight(1f), valueRange = 0f..100f, steps = 19,
							onValueChangeFinished = { repo.saveProduct(p.copy(left = left.toInt())) },
							colors = SliderDefaults.colors(thumbColor = c.primary, activeTrackColor = c.primary, inactiveTrackColor = c.surface3),
						)
						Text("${left.toInt()} %", Modifier.width(44.dp), color = c.fg, style = Theme.text(13f, 700))
					}
				}
				p.price?.let { price ->
					val uses = maxOf(1.0, p.rec * 4.3 * 3)
					Small(tr("~%s per use (3 months)", eur(price / uses)), Modifier.padding(top = 6.dp))
				}
			}
			if (p.status == Status.Mine) {
				val inSlots = Slot.entries.filter { s -> routine[s].any { it.p == p.id } }
				if (inSlots.isEmpty()) Btn(tr("Add to routine"), { nav.sheet = Sheet.ToRoutine(p.id) }, Modifier.padding(top = 10.dp).fillMaxWidth(), primary = false)
				else ChipRow(Modifier.padding(top = 8.dp)) {
					for (s in inSlots) KitChip("${s.label} · ${Planner.daysText(routine[s].first { it.p == p.id }.days)}", icon = s.icon) { nav.sheet = Sheet.Days(s, p.id) }
				}
			}
		}
		if (p.ings.isNotEmpty()) {
			Section(tr("Ingredients"))
			Flow { for (n in p.ings) IngChip(n, Inci.avoided(n, profile.avoid)) { nav.sheet = Sheet.Ing(n) } }
		}
		val conflicts = repo.conflicts().filter { it.a.id == p.id || it.b.id == p.id }
		val mates = Slot.entries.filter { s -> routine[s].any { it.p == p.id } }.flatMap { s -> routine[s].map { it.p } }.distinct()
			.filter { it != p.id }.mapNotNull { products[it] }.filter { !it.task && it.status == Status.Mine }
		if (mates.isNotEmpty()) {
			Section(tr("Goes with"))
			for (m in mates) {
				val bad = conflicts.firstOrNull { it.a.id == m.id || it.b.id == m.id }
				Row(
					Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { nav.push(Page.Product(m.id)) }.padding(8.dp),
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
				) {
					Glyph(if (bad != null) "alert_outline" else "check_circle", 20f, if (bad != null) WARN else c.primary)
					Column(Modifier.weight(1f)) {
						Text(m.name, color = c.fg, style = Theme.text(14.5f, 600))
						if (bad != null) Small((if (bad.slot == Slot.Pm) tr("not on the same evening") else tr("not on the same morning")) + " · " + dev.pshell.skin.data.DAY_NAMES[bad.day])
					}
				}
			}
		}
	}
}

private val REC_STEPS = listOf(1, 2, 3, 4, 5, 7, 14)
private fun stepRec(r: Int, by: Int): Int {
	val i = REC_STEPS.indexOfFirst { it >= r }.let { if (it < 0) REC_STEPS.lastIndex else it }
	return REC_STEPS[(i + by).coerceIn(0, REC_STEPS.lastIndex)]
}

/** a new product (scan, link, photo or typed) or the details of one; the check runs as it is filled */
@Composable
fun EditScreen(app: App, shell: Shell, nav: Nav, page: Page.Edit) {
	val repo = app.repo
	val products by repo.products.collectAsState()
	val profile by repo.profile.collectAsState()
	val old = page.id?.let { products[it] }
	val scope = rememberCoroutineScope()
	val lookup = remember { Lookup() }
	var name by remember { mutableStateOf(old?.name.orEmpty()) }
	var brand by remember { mutableStateOf(old?.brand.orEmpty()) }
	var size by remember { mutableStateOf(old?.size.orEmpty()) }
	var price by remember { mutableStateOf(old?.price?.let { "%.2f".format(Locale.GERMANY, it) }.orEmpty()) }
	var cat by remember { mutableStateOf(old?.cat ?: "face") }
	var barcode by remember { mutableStateOf(old?.barcode.orEmpty()) }
	var ingText by remember { mutableStateOf(old?.ings?.joinToString(", ").orEmpty()) }
	var link by remember { mutableStateOf<String?>(null) }
	var busy by remember { mutableStateOf<String?>(null) }
	var filled by remember { mutableStateOf(old != null) }
	val c = Theme.colors

	fun photo() = shell.readIngredients { text ->
		if (text == null) return@readIngredients
		val ings = Inci.parse(text)
		if (ings.isEmpty()) repo.say(tr("No ingredient list found in the photo"))
		else ingText = ings.joinToString(", ")
		filled = true
	}
	fun take(f: Found?, what: String) {
		busy = null
		if (f == null) { repo.say(tr("No connection – take a photo of the ingredients")); filled = true; photo(); return }
		if (f.name.isNotEmpty()) name = f.name
		if (f.brand.isNotEmpty()) brand = f.brand
		if (f.size.isNotEmpty()) size = f.size
		if (f.barcode.isNotEmpty()) barcode = f.barcode
		cat = f.cat
		filled = true
		if (f.ings.isNotEmpty()) ingText = f.ings.joinToString(", ")
		else {
			// not known (or known without ingredients): straight to the photo of the list
			repo.say(if (f.name.isEmpty()) tr("Not in the database – photo of the ingredients") else tr("No ingredients known – photo of the list"))
			photo()
		}
	}
	fun scan() = shell.scan { code ->
		busy = tr("Looking up the barcode…")
		scope.launch { take(lookup.barcode(code), "barcode") }
	}
	val ings = remember(ingText) { if (ingText.isBlank()) emptyList() else Inci.parse(ingText) }
	val draft = Product(
		id = old?.id ?: "draft", name = name.trim(), brand = brand.trim(), cat = cat, status = old?.status ?: Status.Mine,
		price = price.replace(',', '.').toDoubleOrNull(), size = size.trim(), barcode = barcode, ings = ings,
		rec = old?.rec ?: Inci.defaultRec(ings, name), opened = old?.opened, pao = old?.pao ?: 12, left = old?.left ?: 100,
		effect = old?.effect ?: 0, priceRating = old?.priceRating ?: 0, feel = old?.feel ?: 0, added = old?.added ?: System.currentTimeMillis(),
	)
	fun save(status: Status) {
		if (draft.name.isEmpty()) return repo.say(tr("Name missing"))
		val id = old?.id ?: repo.newId()
		val p = draft.copy(id = id, status = if (old == null) status else old.status, opened = if (old == null && status == Status.Mine) repo.today() else draft.opened)
		repo.saveProduct(p)
		nav.pop()
		if (old == null) nav.push(Page.Product(id))
	}

	Body(bottom = 30.dp) {
		SubHead(if (old == null) tr("Add product") else tr("Details"), icon = "close", onBack = { nav.pop() })
		if (old == null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Source("barcode_scan", tr("Scan"), Modifier.weight(1f)) { scan() }
			Source("link_variant", tr("Link"), Modifier.weight(1f)) { link = link ?: "" }
			Source("camera_outline", tr("Ingredients photo"), Modifier.weight(1f)) { photo() }
		}
		link?.let { l ->
			Gap(10.dp)
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Box(Modifier.weight(1f)) { Input(l, { link = it }, "https://…") }
				RoundIcon("arrow_right", filled = true) {
					val url = l.trim()
					if (!url.startsWith("http")) return@RoundIcon
					busy = tr("Reading the page…")
					link = null
					scope.launch { take(lookup.page(url), "page") }
				}
			}
		}
		busy?.let {
			Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
				androidx.compose.material3.CircularProgressIndicator(Modifier.size(22.dp), color = c.primary, strokeWidth = 3.dp)
				Text(it, color = c.fg, style = Theme.text(14f, 600))
			}
		}
		if (old == null && !filled) {
			Gap(14.dp)
			Btn(tr("Type it in"), { filled = true }, Modifier.fillMaxWidth(), primary = false)
		}
		if (filled) {
			if (ings.isNotEmpty()) { Gap(14.dp); CheckCard(remember(draft, profile, products) { repo.check(draft) }) }
			Section(tr("Product"))
			Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
				Input(name, { name = it }, tr("Name"))
				Input(brand, { brand = it }, tr("Brand"))
				Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					Box(Modifier.weight(1f)) { Input(size, { size = it }, tr("Size")) }
					Box(Modifier.weight(1f)) { Input(price, { price = it }, tr("Price €"), number = true) }
				}
			}
			ChipRow(Modifier.padding(top = 8.dp)) { for ((k, n) in CATEGORIES) KitChip(n, on = cat == k) { cat = k } }
			Section(tr("Ingredients"), action = tr("Photo")) { photo() }
			Input(ingText, { ingText = it }, "Aqua, Glycerin, Niacinamide, …", single = false, minHeight = 90.dp)
			if (ings.isNotEmpty()) {
				Gap(8.dp)
				Flow { for (n in ings) IngChip(n, Inci.avoided(n, profile.avoid)) { nav.sheet = Sheet.Ing(n) } }
			}
			Gap(18.dp)
			if (old == null) {
				Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					Btn(tr("Wishlist"), { save(Status.Wish) }, Modifier.weight(1f), primary = false)
					Btn(tr("I own it"), { save(Status.Mine) }, Modifier.weight(1f))
				}
				Btn(tr("Not for me"), { nav.pop() }, Modifier.padding(top = 6.dp).fillMaxWidth(), primary = false)
			} else Btn(tr("Save"), { save(old.status) }, Modifier.fillMaxWidth())
		}
	}
}

@Composable
private fun Source(icon: String, label: String, modifier: Modifier, onClick: () -> Unit) {
	Column(
		modifier.clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface2).clickable(onClick = onClick).padding(vertical = 16.dp, horizontal = 6.dp),
		horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
	) {
		Glyph(icon, 26f, Theme.colors.primary)
		Text(label, color = Theme.colors.fg, style = Theme.text(12.5f, 650), maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
	}
}


/** Claude's rating, asked of a PC in the household (only on a tap; scripts/sync/skinai.py) */
@Composable
private fun OnlineCard(app: App, p: Product) {
	val rating by app.repo.rating.collectAsState()
	val state = rating[p.id]
	val c = Theme.colors
	Section(tr("Online"), action = if (p.online != null && state == null) tr("Again") else null) { app.repo.requestRating(p) }
	dev.pshell.lib.ui.KitCard {
		val online = p.online
		when {
			state == "waiting" || state == "working" -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
				androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp), color = c.primary, strokeWidth = 3.dp)
				Text(if (state == "working") tr("Claude is rating…") else tr("Waiting for Claude…"), color = c.fg, style = Theme.text(14f, 600))
			}
			online != null -> {
				for ((label, v) in listOf(tr("Quality") to online[0], tr("Formula") to online[1], tr("Price") to online.getOrNull(2))) {
					if (v == null) continue
					Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
						Text(label, Modifier.weight(1f), color = c.fg, style = Theme.text(14f))
						Stars(v, 18f)
					}
				}
				for (n in p.onlineNotes) Small(n, Modifier.padding(top = 4.dp))
			}
			else -> {
				if (state != null && state.startsWith("failed")) Small(state.removePrefix("failed: ").ifEmpty { tr("Failed") }, Modifier.padding(bottom = 8.dp), color = WARN)
				Btn(tr("Rate with Claude"), { app.repo.requestRating(p) }, Modifier.fillMaxWidth(), primary = false, icon = "auto_fix")
			}
		}
	}
}
