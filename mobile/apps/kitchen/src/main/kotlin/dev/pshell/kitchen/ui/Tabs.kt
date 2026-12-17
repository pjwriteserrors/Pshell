package dev.pshell.kitchen.ui

import androidx.compose.foundation.background
import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.kitchen.App
import dev.pshell.kitchen.data.Place
import dev.pshell.kitchen.data.Repo
import dev.pshell.kitchen.data.ShopItem
import dev.pshell.kitchen.data.Units
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.KitChip
import dev.pshell.lib.ui.Segmented
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

fun euro(v: Double): String = "%.2f €".format(Locale.GERMANY, v)

// ── Use up ──────────────────────────────────────────────────────────────
/** Pantry's "Use up" chip: what expires soon, what to cook first, Claude for a recipe */
@Composable
private fun ColumnScope.UseUp(app: App, nav: Nav) {
	val repo = app.repo
	val v by repo.version.collectAsState()
	val recipes by repo.recipes.collectAsState()
	val soon = remember(v) { repo.expiring() }
	run {
		Ah("clock_alert_outline", tr("Expires soon"))
		if (soon.isEmpty()) Small(tr("Nothing in the next 5 days"), Modifier.padding(horizontal = 6.dp))
		else Flow(6.dp) {
			for (s in soon) Row(
				Modifier.height(34.dp).clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface2).clickable { nav.sheet = Sheet.Stock(s.key) }.padding(horizontal = 12.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
			) {
				Text(s.label, color = Theme.colors.fg, style = Theme.text(13.5f, 550), maxLines = 1)
				ExpBadge(s)
			}
		}
		Imports(app, nav)
		val ranked = remember(v) {
			recipes.values.map { it to repo.useScore(it) }.filter { it.second.first.isNotEmpty() }
				.sortedByDescending { (r, u) -> u.second + repo.fit(r).score * 0.5 }
		}
		if (ranked.isNotEmpty()) {
			Ah("chef_hat", tr("Cook first"))
			for ((r, _) in ranked) WideRecipe(repo, r, extra = {
				Ghost("calendar_plus") { repo.setPlan(LocalDate.now(), r.id); repo.say(tr("%s → today", r.label)) }
			}) { nav.push(Page.Recipe(r.id)) }
		}
		if (soon.isNotEmpty()) {
			Gap(8.dp)
			Row(
				Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Theme.colors.surface).clickable {
					repo.sendRequest("use", note = "", pantry = soon.map { it.name })
					repo.say(tr("Asked Claude"))
				}.padding(14.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
			) {
				Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Theme.colors.primarySoft), contentAlignment = Alignment.Center) { Glyph("creation", 22f, Theme.colors.primary) }
				Column(Modifier.weight(1f)) {
					Strong(tr("Ask Claude for a recipe"))
					Small(soon.take(3).joinToString(", ") { it.label } + if (soon.size > 3) " …" else "", lines = 1)
				}
			}
		}
	}
}

// ── Shop ────────────────────────────────────────────────────────────────
@Composable
fun ShopScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val items by repo.items.collectAsState()
	val v by repo.version.collectAsState()
	var text by rememberSaveable { mutableStateOf("") }
	var edit by rememberSaveable { mutableStateOf(false) }
	val focus = remember { FocusRequester() }
	LaunchedEffect(nav.focusAdd) { if (nav.focusAdd) { runCatching { focus.requestFocus() }; nav.focusAdd = false } }
	val left = items.filter { !it.got }.sortedBy { aisleOf(it.name) }
	val cart = items.filter { it.got }
	val c = Theme.colors
	fun add() {
		val (n, q) = Units.shopText(text)
		if (n.isBlank()) return
		repo.addItem(n, q)
		text = ""
	}
	Body(bottom = dev.pshell.lib.ui.DockSpace + if (cart.isNotEmpty()) 76.dp else 12.dp) {
		dev.pshell.lib.ui.PageHeader(tr("Shop"), actions = listOf(
			dev.pshell.lib.ui.HeaderAction("receipt") { nav.sheet = Sheet.Done },
			dev.pshell.lib.ui.HeaderAction(if (edit) "check" else "pencil_outline") { edit = !edit },
		))
		Small(tr("%d left", left.size), Modifier.padding(start = 4.dp))
		Gap(12.dp)
		Input(text, { text = it }, tr("Add"), focus = focus, round = true, leading = "plus", onDone = { add() })
		// suggestions: what runs low, what was bought before
		val low = remember(v) { repo.stock.value.values.filter { it.low && repo.onList(it.name) == null }.sortedBy { it.share }.take(4) }
		val q = text.trim()
		Gap(10.dp)
		Flow(7.dp) {
			if (q.isNotEmpty()) {
				val (n, amount) = Units.shopText(q)
				KitChip(n + if (amount.isNotEmpty()) " · $amount" else "", on = true, icon = "plus") { add() }
				for (i in repo.searchIngs(n).filter { repo.onList(it.name) == null && !it.name.equals(n, true) }.take(4)) KitChip(i.label, icon = "plus") { repo.addItem(i.name, "", "", i.id); text = "" }
			} else {
				for (s in low) KitChip(s.label, icon = "fridge_alert_outline") { repo.addItem(s.name, "", "pantry", s.ref) }
				val before = remember(v) { repo.receipts.value.flatMap { r -> r.items.map { it.name } }.groupingBy { it }.eachCount().filter { it.value >= 2 }.keys.filter { repo.onList(it) == null }.take(4) }
				for (n in before) KitChip(n, icon = "history") { repo.addItem(n) }
			}
		}
		Gap(16.dp)
		if (left.isEmpty() && cart.isEmpty()) Empty("basket_outline", tr("Nothing on the list"))
		else if (left.isEmpty()) Empty("basket_check_outline", tr("All in the cart"))
		Cards(left, repo, edit)
		if (cart.isNotEmpty()) {
			Ah("cart_check", tr("In cart · %d", cart.size))
			Cards(cart, repo, edit)
		}
		OnSale(app)
	}
}

/** groceries by a rough store order (produce first, household last) */
private fun aisleOf(name: String): Int {
	val n = name.lowercase()
	val order = listOf(
		"apfel|äpfel|banan|tomat|zwiebel|knoblauch|salat|spinat|gurke|paprika|zitron|avocado|kartoffel|möhre|karott|beere|apple|banana|tomato|onion|garlic|lemon|potato|carrot|spinach|herb|kräuter",
		"brot|brötchen|bread|croissant|toast",
		"milch|joghurt|käse|butter|eier|\\bei\\b|quark|sahne|feta|skyr|milk|yogurt|cheese|egg|cream",
		"hähnchen|huhn|rind|schwein|hack|lachs|fisch|wurst|chicken|beef|pork|salmon|fish|tofu",
		"tiefkühl|frozen|eis\\b|ice cream",
		"nudel|pasta|reis|rice|mehl|zucker|öl|oil|linsen|lentil|dose|kaffee|coffee|haferflocken|oats|müsli|honig|nuss|chocolate|schokolade",
		"wasser|saft|bier|wein|cola|water|juice|beer|wine",
	)
	val i = order.indexOfFirst { Regex(it).containsMatchIn(n) }
	return if (i < 0) order.size else i
}

@Composable
private fun Cards(list: List<ShopItem>, repo: Repo, edit: Boolean) {
	val c = Theme.colors
	for (row in list.chunked(2)) {
		Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			for (i in row) {
				val offer = repo.offerFor(i.name)
				Column(
					Modifier.weight(1f).heightIn(min = 92.dp).clip(RoundedCornerShape(22.dp))
						.then(if (i.got) Modifier.border(1.5.dp, c.line, RoundedCornerShape(22.dp)) else Modifier.background(c.surface))
						.clickable(enabled = !edit) { repo.toggle(i.id) }.padding(start = 14.dp, end = 12.dp, top = 13.dp, bottom = 12.dp),
				) {
					Row(verticalAlignment = Alignment.Top) {
						Box(Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(if (i.got) c.primary else c.primarySoft), contentAlignment = Alignment.Center) {
							Glyph(if (i.got) "check" else icon(i.name), 17f, if (i.got) c.onPrimary else c.primary)
						}
						Spacer(Modifier.weight(1f))
						if (edit) Box(Modifier.size(28.dp).clip(CircleShape).background(c.surface3).clickable { repo.removeItem(i.id) }, contentAlignment = Alignment.Center) { Glyph("close", 15f) }
						else srcIcon(i.src, repo)?.let { Glyph(it, 15f, c.faint) }
					}
					Spacer(Modifier.weight(1f))
					Text(i.label, Modifier.padding(top = 8.dp), color = if (i.got) c.muted else c.fg, style = Theme.text(15.5f, 680, (-0.2).sp).copy(textDecoration = if (i.got) TextDecoration.LineThrough else null), maxLines = 2)
					if (edit) Box(Modifier.padding(top = 6.dp)) { Stepper(i.qty.ifEmpty { "1" }, { repo.setQty(i.id, step(i.qty, -1)) }, { repo.setQty(i.id, step(i.qty, 1)) }, small = true) }
					else if (i.qty.isNotEmpty()) Small(i.qty, lines = 1)
					if (!i.got && !edit && offer != null && offer.percent > 0) Box(Modifier.padding(top = 4.dp)) { Pill("−${offer.percent}% ${offer.store}", tone = "bad") }
				}
			}
			if (row.size == 1) Spacer(Modifier.weight(1f))
		}
	}
}

private fun step(qty: String, dir: Int): String {
	val m = Regex("^(\\d+(?:[.,]\\d+)?)\\s*(.*)$").find(qty.trim()) ?: return if (dir > 0) "2" else ""
	val unit = m.groupValues[2]
	val st = when (unit) { "g" -> 100.0; "ml" -> 250.0; else -> 1.0 }
	val next = (m.groupValues[1].replace(',', '.').toDouble() + st * dir)
	if (next < st) return if (unit.isEmpty()) "" else "${st.toInt()} $unit"
	val n = Repo.fmt(next)
	return if (unit.isEmpty()) (if (n == "1") "" else n) else "$n $unit"
}

private fun srcIcon(src: String, repo: Repo): String? = when (src) {
	"pantry" -> "fridge_outline"
	"recipe" -> "chef_hat"
	"health" -> "heart_pulse"
	"printer" -> "printer_3d"
	"pc" -> "monitor"
	"", repo.me -> null
	else -> "account_outline"
}

private fun icon(name: String): String = when (aisleOf(name)) {
	0 -> "fruit_cherries"
	1 -> "bread_slice_outline"
	2 -> "cheese"
	3 -> "food_steak"
	4 -> "snowflake"
	5 -> "cupboard_outline"
	6 -> "bottle_soda_outline"
	else -> "tag_outline"
}

// ── Pantry ──────────────────────────────────────────────────────────────
@Composable
fun PantryScreen(app: App, nav: Nav) {
	val repo = app.repo
	val stock by repo.stock.collectAsState()
	val c = Theme.colors
	Body {
		dev.pshell.lib.ui.PageHeader(tr("Pantry"), actions = listOf(dev.pshell.lib.ui.HeaderAction("plus") { nav.sheet = Sheet.Stock() }))
		dev.pshell.lib.ui.ChipRow {
			for (p in Place.entries) KitChip(tr(p.label), on = nav.pantry == p.key, icon = p.icon) { nav.pantry = p.key }
			KitChip(tr("Use up"), on = nav.pantry == "use", icon = "clock_outline") { nav.pantry = "use" }
		}
		if (nav.pantry == "use") {
			UseUp(app, nav)
			return@Body
		}
		val place = Place.of(nav.pantry)
		val list = stock.values.filter { it.place == place }
			.sortedWith(compareBy({ it.out }, { daysLeft(it.best) ?: 9999 }, { it.share }))
		Gap(10.dp)
		if (list.isEmpty()) Empty(place.icon, tr("Empty"))
		Panel(padding = androidx.compose.foundation.layout.PaddingValues(6.dp)) {
			for ((i, s) in list.withIndex()) {
				if (i > 0) Line()
				Row(
					Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable { nav.sheet = Sheet.Stock(s.key) }.padding(horizontal = 10.dp, vertical = 10.dp),
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
				) {
					Column(Modifier.weight(1f)) {
						Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
							Strong(s.label, Modifier.weight(1f, fill = false))
							ExpBadge(s)
						}
						val onList = repo.onList(s.name) != null
						Small((if (onList) tr("On Shop") + " · " else "") + (if (s.out) tr("Out") else amountText(s)) + if (s.opened && !s.out) " · " + tr("opened") else "", color = if (onList) c.primary else c.muted, lines = 1)
						Box(Modifier.padding(top = 7.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(c.surface3)) {
							Box(Modifier.fillMaxWidth(s.share.toFloat().coerceIn(0f, 1f)).height(6.dp).background(if (s.low) c.amber else c.primary))
						}
					}
					Stepper("", { repo.saveStock(s.copy(amount = (s.amount - stepOf(s)).coerceAtLeast(0.0))) }, { repo.saveStock(s.copy(amount = s.amount + stepOf(s))) }, small = true)
				}
			}
		}
	}
}

fun stepOf(s: dev.pshell.kitchen.data.Stock): Double = when {
	s.unit == "pcs" -> 1.0
	s.pack >= 500 -> 50.0
	else -> 10.0
}

// ── On sale (a section of Shop) ─────────────────────────────────────────
/** a missing postcode or an answer of marktguru that is an error: the settings row and the cog get the warning dot */
fun offersWarn(zip: String, info: String): Boolean = zip.isBlank() || offersError(info) != null

fun offersError(info: String): String? = info.takeIf { it.isNotEmpty() && it.toLongOrNull() == null }

@Composable
private fun OnSale(app: App) {
	val repo = app.repo
	val offers by repo.offers.collectAsState()
	val info by repo.offersInfo.collectAsState()
	val settings by repo.settings.collectAsState()
	val v by repo.version.collectAsState()
	var all by rememberSaveable { mutableStateOf(false) }
	LaunchedEffect(settings.zip) { repo.refreshOffers() }
	val c = Theme.colors
	val wanted = remember(v, offers) {
		val names = (repo.items.value.filter { !it.got }.map { it.name } + repo.stock.value.values.filter { it.low }.map { it.name } +
			repo.plan.value.filterKeys { !it.isBefore(LocalDate.now()) }.values.mapNotNull { repo.recipes.value[it] }.flatMap { r -> r.parts.map { it.name } } +
			repo.receipts.value.flatMap { r -> r.items.map { it.name } }).distinct()
		offers.filter { o -> names.any { n -> n.lowercase().split(' ').filter { it.length >= 4 }.any { o.title.lowercase().contains(it) } } }
	}
	val shown = (if (all) offers else wanted).sortedByDescending { it.percent }
	Ah("sale", tr("On sale"), if (info.isNotEmpty()) offersAge(info) else null, c.faint)
	if (settings.zip.isBlank() || offers.isEmpty()) {
		Empty("tag_outline", tr("No offers"))
		return
	}
	Segmented(listOf(tr("For you"), tr("All nearby")), if (all) 1 else 0, { all = it == 1 })
	Gap(10.dp)
	if (shown.isEmpty()) Empty("tag_outline", tr("No offers"))
	else Panel(padding = androidx.compose.foundation.layout.PaddingValues(4.dp)) {
		for ((i, o) in shown.take(40).withIndex()) {
			if (i > 0) Line()
			Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
				Box(Modifier.size(46.dp).clip(RoundedCornerShape(15.dp)).background(c.red.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
					Text(if (o.percent > 0) "−${o.percent}%" else "%", color = c.red, style = Theme.text(13f, 800))
				}
				Column(Modifier.weight(1f)) {
					Strong(o.title, size = 14.5f)
					Small(o.store + if (o.until.isNotEmpty()) " · " + tr("until %s", untilText(o.until)) else "", lines = 1)
				}
				Column(horizontalAlignment = Alignment.End) {
					Strong(euro(o.price), size = 15f)
					if (o.was > o.price) Text(euro(o.was), color = c.faint, style = Theme.text(11.5f).copy(textDecoration = TextDecoration.LineThrough))
				}
				Box(Modifier.size(34.dp).clip(CircleShape).background(c.surface2).clickable {
					val name = o.title.replace(Regex("\\s[\\d,]+\\s?(g|kg|ml|l|x|×).*$", RegexOption.IGNORE_CASE), "").trim()
					repo.addItem(name, "", "")
					repo.say(tr("%1\$s → Shop · %2\$s", name, o.store))
				}, contentAlignment = Alignment.Center) { Glyph("cart_plus", 17f) }
			}
		}
	}
}

private fun offersAge(updated: String): String? {
	val ms = updated.toLongOrNull()?.takeIf { it > 0 } ?: return null
	return "marktguru · " + SimpleDateFormat("HH:mm", Locale.GERMANY).format(Date(ms))
}

private fun untilText(until: String): String = runCatching {
	val d = LocalDate.parse(until.take(10))
	val days = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(), d)
	if (days in 0..6) dayText(d) else "${d.dayOfMonth}.${d.monthValue}."
}.getOrDefault(until)
