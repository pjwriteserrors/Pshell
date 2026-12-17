package dev.pshell.kitchen.ui

import androidx.compose.foundation.background
import dev.pshell.lib.ui.tr
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.kitchen.App
import dev.pshell.kitchen.data.Nutrition
import dev.pshell.kitchen.data.PartState
import dev.pshell.kitchen.data.Recipe
import dev.pshell.kitchen.data.Repo
import dev.pshell.kitchen.data.Units
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.KitChip
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.tint
import kotlinx.coroutines.delay
import java.time.LocalDate
import kotlin.math.roundToInt

private val DAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
fun dayText(d: LocalDate): String {
	val t = LocalDate.now()
	return when (d) { t -> tr("Today"); t.plusDays(1) -> tr("Tomorrow"); else -> tr(DAYS[d.dayOfWeek.value - 1]) }
}

// ── the tab ─────────────────────────────────────────────────────────────
@Composable
fun CookScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val v by repo.version.collectAsState()
	val recipes by repo.recipes.collectAsState()
	val plan by repo.plan.collectAsState()
	var filter by rememberSaveable { mutableStateOf("all") }
	var searching by rememberSaveable { mutableStateOf(false) }
	var query by rememberSaveable { mutableStateOf("") }
	val settings by repo.settings.collectAsState()
	val offersInfo by repo.offersInfo.collectAsState()
	val c = Theme.colors
	Body {
		dev.pshell.lib.ui.PageHeader(tr("Cook"), actions = listOf(
			dev.pshell.lib.ui.HeaderAction(if (searching) "close" else "magnify") { searching = !searching; if (!searching) query = "" },
			dev.pshell.lib.ui.HeaderAction("cog_outline", warn = offersWarn(settings.zip, offersInfo)) { nav.push(Page.Settings) },
		))
		if (searching) Input(query, { query = it }, tr("Search"), Modifier.padding(top = 4.dp, bottom = 4.dp), round = true, leading = "magnify")
		val filters = listOf("all" to tr("All"), "fits" to tr("Fits today"), "now" to tr("Can cook now"), "health" to tr("Health"), "quick" to tr("Under 20 min"))
		dev.pshell.lib.ui.ChipRow(Modifier.padding(bottom = 4.dp)) {
			for ((k, n) in filters) KitChip(n, on = filter == k) { filter = k }
		}
		val all = recipes.values.toList()
		val filtered = filter != "all" || query.isNotBlank()
		if (!filtered) {
			// the day's nutrition lives in Health
			LinkRow("heart_pulse", tr("Nutrition today"), "Health", Modifier.padding(top = 10.dp)) { shell.openApp(HEALTH, "food") }
			// hints from the last week
			val hints = remember(v, dev.pshell.lib.ui.Lang.code) { repo.hints().take(3) }
			if (hints.isNotEmpty()) {
				Ah("lightbulb_on_outline", tr("For you"))
				for (h in hints) Row(
					Modifier.padding(bottom = 6.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.surface)
						.then(if (h.recipe != null) Modifier.clickable { nav.push(Page.Recipe(h.recipe)) } else Modifier).padding(12.dp),
					horizontalArrangement = Arrangement.spacedBy(12.dp),
				) {
					Box(Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(if (h.warn) c.amber.copy(alpha = 0.18f) else c.primarySoft), contentAlignment = Alignment.Center) {
						Glyph(h.icon, 18f, if (h.warn) c.amber else c.primary)
					}
					Column(Modifier.weight(1f)) {
						Strong(h.title, size = 14f, lines = 2)
						if (h.body.isNotEmpty()) Small(h.body)
					}
					Box(Modifier.size(28.dp).clip(CircleShape).clickable { repo.hideHint(h.key) }, contentAlignment = Alignment.Center) { Glyph("close", 15f, c.faint) }
				}
			}
			// suggested: fits today, uses what expires, nothing missing
			val scored = remember(v) { all.map { r -> r to (repo.fit(r).score + repo.useScore(r).second * 0.6 + if (repo.missing(r).isEmpty()) 0.5 else -1.0) }.sortedByDescending { it.second } }
			if (all.size >= 2) {
				Ah("star_four_points_outline", tr("Suggested"))
				for ((r, _) in scored.take(3)) WideRecipe(repo, r) { nav.push(Page.Recipe(r.id)) }
			}
			// the week
			Ah("calendar_week", tr("This week"))
			Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				for (i in 0..6) {
					val d = LocalDate.now().plusDays(i.toLong())
					val r = plan[d]?.let { recipes[it] }
					Column(
						Modifier.width(116.dp).clip(RoundedCornerShape(20.dp)).background(if (r != null) c.surface else Color.Transparent)
							.then(if (r == null) Modifier.background(c.surface2.copy(alpha = 0.4f)) else Modifier)
							.clickable { if (r != null) nav.push(Page.Recipe(r.id)) else nav.sheet = Sheet.Plan(day = d) }.padding(horizontal = 12.dp, vertical = 11.dp),
					) {
						Text(dayText(d).uppercase(), color = c.muted, style = Theme.text(11.5f, 700, 0.4.sp))
						Box(Modifier.height(38.dp).padding(top = 4.dp)) {
							if (r != null) Strong(r.label, size = 13.5f, lines = 2) else Glyph("plus", 18f, c.faint)
						}
						if (r != null) { val m = repo.missing(r).size; Small(if (m > 0) tr("%d missing", m) else tr("All there"), color = if (m > 0) c.amber else c.green, lines = 1) }
					}
				}
			}
			Imports(app, nav)
			Ah("book_open_variant", tr("All recipes"))
		}
		val q = query.trim().lowercase()
		val shown = all.filter { r ->
			(q.isEmpty() || r.label.lowercase().contains(q) || r.name.lowercase().contains(q)) && when (filter) {
				"fits" -> repo.fit(r).let { f -> f.score > 1 && f.why.all { it.ok } }
				"now" -> repo.missing(r).isEmpty()
				"health" -> r.from == "health"
				"quick" -> r.minutes in 1..19
				else -> true
			}
		}.sortedBy { it.label.lowercase() }
		Gap(10.dp)
		if (shown.isEmpty()) Empty("chef_hat", if (all.isEmpty()) tr("No recipes yet") else tr("Nothing ready"))
		for (row in shown.chunked(2)) {
			Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				for (r in row) {
					val s = repo.serving(r)
					RecipeTile(r, repo.missing(r).size, s["kcal"]?.roundToInt()?.takeIf { r.dish.isNotEmpty() }, s["protein"]?.roundToInt()?.takeIf { r.dish.isNotEmpty() }, Modifier.weight(1f)) { nav.push(Page.Recipe(r.id)) }
				}
				if (row.size == 1) Spacer(Modifier.weight(1f))
			}
		}
	}
}

/** `.uc`: a recipe with why it is suggested */
@Composable
fun WideRecipe(repo: Repo, r: Recipe, extra: @Composable () -> Unit = {}, onClick: () -> Unit) {
	val c = Theme.colors
	val fit = repo.fit(r)
	val uses = repo.useScore(r).first
	val m = repo.missing(r).size
	Column(Modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surface).clickable(onClick = onClick).padding(14.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			RecipeIcon(r, 52.dp)
			Column(Modifier.weight(1f)) {
				Strong(r.label, size = 15.5f, lines = 2)
				Small(listOfNotNull(r.minutes.takeIf { it > 0 }?.let { tr("%d min", it) }, fit.serving.kcal.takeIf { it > 0 }?.let { "${it.roundToInt()} kcal" }, if (m > 0) tr("%d missing", m) else tr("all there")).joinToString(" · "), lines = 1)
			}
			extra()
		}
		if (fit.why.isNotEmpty() || uses.isNotEmpty()) Box(Modifier.padding(top = 10.dp)) {
			Flow(5.dp) {
				FitChips(fit.why)
				for (s in uses.take(2)) ExpBadge(s, s.label + " · ")
			}
		}
	}
}

// ── a recipe ────────────────────────────────────────────────────────────
@Composable
fun RecipeScreen(app: App, nav: Nav, id: String) {
	val repo = app.repo
	val v by repo.version.collectAsState()
	val r = repo.recipes.collectAsState().value[id] ?: return LaunchedEffect(Unit) { nav.pop() }
	val health by repo.health.collectAsState()
	val plan by repo.plan.collectAsState()
	var servings by rememberSaveable(id) { mutableStateOf(r.servings) }
	val factor = servings.toDouble() / r.servings
	val c = Theme.colors
	Box(Modifier.fillMaxSize()) {
		Body(bottom = 100.dp) {
			SubHead("", onBack = { nav.pop() }) {
				// a picture from the recipe's video, post or page, found again by Claude
				if (r.url.startsWith("https://")) Ghost("image_search_outline") { repo.findPicture(r) }
				Ghost("pencil_outline") { nav.push(Page.Edit(r.id)) }
				Ghost("calendar_plus") { nav.sheet = Sheet.Plan(recipe = r.id) }
			}
			Box(Modifier.fillMaxWidth()) {
				RecipeFace(r, Modifier.fillMaxWidth().height(if (r.image.isNotEmpty()) 210.dp else 120.dp).clip(RoundedCornerShape(30.dp)), 54f)
				if (r.image.isNotEmpty()) Box(
					Modifier.align(Alignment.TopEnd).padding(10.dp).size(34.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).clickable { repo.dropPicture(r) },
					contentAlignment = Alignment.Center,
				) { Glyph("close", 18f, Color.White) }
			}
			val looking = repo.requests.collectAsState().value.firstOrNull { it.source == "picture" && it.recipe == r.id }
			if (looking != null) Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				if (looking.state == "failed") {
					Glyph("alert_circle_outline", 16f, c.red)
					Small(looking.error.ifEmpty { tr("No picture found") }, Modifier.weight(1f), color = c.red, lines = 2)
					Glyph("close", 16f, c.faint, Modifier.clickable { repo.removeRequest(looking.id) })
				} else {
					androidx.compose.material3.CircularProgressIndicator(Modifier.size(14.dp), color = c.primary, strokeWidth = 2.dp)
					Small(if (looking.state == "working") tr("Looking for a picture") else tr("Waiting for a PC"), Modifier.weight(1f), lines = 1)
				}
			}
			Text(r.label, Modifier.padding(top = 14.dp), color = c.fg, style = Theme.text(28f, 750, (-0.9).sp), maxLines = 3)
			Row(Modifier.padding(top = 8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				if (r.minutes > 0) Pill(tr("%d min", r.minutes), "timer_outline")
				plan.entries.firstOrNull { it.value == r.id && !it.key.isBefore(LocalDate.now()) }?.let { Pill(dayText(it.key), "calendar_check", "app") }
				if (r.url.isNotEmpty()) Pill(dev.pshell.kitchen.data.host(r.url).take(18), "link_variant")
				Spacer(Modifier.weight(1f))
				Stepper("$servings ×", { servings = (servings - 1).coerceAtLeast(1) }, { servings += 1 })
			}
			// what a serving does to today
			val s = remember(v, id) { repo.serving(r) }
			if (r.dish.isNotEmpty() && s.isNotEmpty()) {
				val t = health.target
				Ah("heart_pulse", if (t != null) tr("Today with a serving") else tr("Health · per serving"))
				Panel(padding = androidx.compose.foundation.layout.PaddingValues(14.dp)) {
					for ((k, label) in listOf("kcal" to "kcal", "protein" to tr("Protein"), "carbs" to tr("Carbs"), "fat" to tr("Fat"))) {
						val serving = s[k] ?: 0.0
						if (t != null) {
							val target = when (k) { "kcal" -> t.kcal; "protein" -> t.protein; "carbs" -> t.carbs; else -> t.fat }
							val eaten = when (k) { "kcal" -> health.eaten.kcal; "protein" -> health.eaten.protein; "carbs" -> health.eaten.carbs; else -> health.eaten.fat }
							Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
								Small(label, Modifier.width(58.dp), lines = 1)
								Box(Modifier.weight(1f).height(7.dp).clip(RoundedCornerShape(4.dp)).background(c.surface3)) {
									val a = (eaten / target).toFloat().coerceIn(0f, 1f)
									val b = ((eaten + serving) / target).toFloat().coerceIn(0f, 1f)
									Box(Modifier.fillMaxWidth(b).height(7.dp).background(if (eaten + serving > target * 1.05) c.amber else c.primary.copy(alpha = 0.5f)))
									Box(Modifier.fillMaxWidth(a).height(7.dp).background(c.primary))
								}
								Text("+${serving.roundToInt()}${if (k == "kcal") "" else " g"}", Modifier.width(70.dp), color = c.fg, style = Theme.text(12.5f, 650), maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.End)
							}
						} else Row(Modifier.padding(vertical = 3.dp)) { Small(label, Modifier.weight(1f)); Strong("${serving.roundToInt()}${if (k == "kcal") "" else " g"}", size = 13.5f) }
					}
					val why = repo.fit(r).why
					if (why.isNotEmpty()) Box(Modifier.padding(top = 10.dp)) { Flow(5.dp) { FitChips(why, 5) } }
				}
			} else if (r.dish.isNotEmpty() && repo.dishOf(r) != null) {
				// in Health, but nothing knows its nutrients: Claude estimates a serving
				val asked = remember(v, r.id, r.dish) { repo.estimateOf(r) }
				Gap(14.dp)
				Panel(padding = androidx.compose.foundation.layout.PaddingValues(14.dp)) {
					Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
						val failed = asked?.second?.startsWith("failed:") == true
						if (asked != null && !failed) androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), color = c.primary, strokeWidth = 2.dp)
						Column(Modifier.weight(1f)) {
							Strong(tr("In Health · no nutrition values"))
							when {
								failed -> Small(asked!!.second.removePrefix("failed:").ifEmpty { tr("No answer") }, color = c.red, lines = 2)
								asked?.second == "working" -> Small(tr("Claude is estimating"), lines = 1)
								asked != null -> Small(tr("Waiting for a PC"), lines = 1)
							}
						}
						if (asked == null || failed) Button(tr("Estimate"), "creation", Modifier.height(40.dp)) { repo.estimate(r) }
						else Glyph("close", 16f, c.faint, Modifier.clickable { repo.dropEstimate(asked.first) })
					}
				}
			} else {
				Gap(14.dp)
				Panel(padding = androidx.compose.foundation.layout.PaddingValues(14.dp)) {
					Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
						Column(Modifier.weight(1f)) {
							Strong(tr("Not in Health yet"))
							if (s.isNotEmpty()) Small(tr("≈ %1\$d kcal · %2\$d g protein", (s["kcal"] ?: 0.0).roundToInt(), (s["protein"] ?: 0.0).roundToInt()))
						}
						Button(tr("Save as dish"), "heart_plus_outline", Modifier.height(40.dp)) { repo.saveAsDish(r); repo.say(tr("Saved as dish in Health")) }
					}
				}
			}
			// ingredients
			val missing = r.parts.filter { repo.state(it, factor) == PartState.Missing }
			Ah("format_list_bulleted", tr("Ingredients"), if (missing.isNotEmpty()) tr("Add %d to Shop", missing.size) else null) {
				val n = repo.addMissing(r, factor)
				repo.say(tr("%d → Shop", n))
			}
			Panel {
				for ((i, p) in r.parts.withIndex()) {
					if (i > 0) Line()
					val st = repo.state(p, factor)
					val home = repo.stockOf(p.name, p.ref)
					Row(
						Modifier.fillMaxWidth().then(if (st == PartState.Missing) Modifier.clickable { repo.addItem(p.name, Units.toBuy((p.grams * factor - repo.atHome(p)).coerceAtLeast(1.0), repo.piece(p)), "recipe", p.ref); repo.say(tr("%s → Shop", r.partLabel(p))) } else Modifier)
							.padding(vertical = 10.dp),
						verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp),
					) {
						val (bg, fg, icon) = when (st) {
							PartState.Have -> Triple(c.green.copy(alpha = 0.2f), c.green, "check")
							PartState.OnList -> Triple(c.primarySoft, c.primary, "cart_outline")
							PartState.Missing -> Triple(c.amber.copy(alpha = 0.2f), c.amber, "plus")
						}
						Box(Modifier.size(26.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) { Glyph(icon, 15f, fg) }
						Column(Modifier.weight(1f)) {
							Strong(r.partLabel(p), size = 14.5f)
							if (home != null && !home.out) Small(tr("%s at home", amountText(home)), color = if (st == PartState.Have) c.faint else c.amber, lines = 1)
						}
						if (p.grams > 0) Small(Units.gramsText(p.grams * factor, repo.piece(p)), lines = 1)
					}
				}
			}
			Ah("chef_hat", tr("Steps"))
			if (r.steps.isEmpty()) Button(tr("Add steps"), "plus", Modifier.fillMaxWidth(), tone = "quiet") { nav.push(Page.Edit(r.id)) }
			else Panel {
				for ((i, st) in r.steps.withIndex()) {
					if (i > 0) Line()
					Row(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
						Box(Modifier.size(26.dp).clip(CircleShape).background(c.surface3), contentAlignment = Alignment.Center) { Text("${i + 1}", color = c.fg, style = Theme.text(12.5f, 750)) }
						Column(Modifier.weight(1f)) {
							Text(r.stepLabel(st), color = c.fg, style = Theme.text(14f).copy(lineHeight = 20.sp))
							if (st.minutes > 0) Box(Modifier.padding(top = 4.dp)) { Pill(tr("%d min", st.minutes), "timer_outline") }
						}
					}
				}
			}
		}
		Row(Modifier.align(Alignment.BottomCenter).padding(start = 14.dp, end = 14.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			if (r.steps.isNotEmpty()) Button(tr("Cook"), "chef_hat", Modifier.weight(1f).height(56.dp)) { nav.push(Page.Cooking(r.id, servings)) }
			else Button(tr("Eat"), "silverware_fork_knife", Modifier.weight(1f).height(56.dp)) { nav.sheet = Sheet.Cooked(r.id, factor) }
		}
	}
}

fun amountText(s: dev.pshell.kitchen.data.Stock, value: Double = s.amount): String = when {
	s.unit == "pcs" -> "${Repo.fmt(value)} ${tr("pcs")}"
	value >= 1000 -> "${Repo.fmt((value / 100).roundToInt() / 10.0)} ${if (s.unit == "ml") "l" else "kg"}"
	else -> "${value.roundToInt()} ${s.unit}"
}

// ── cooking ─────────────────────────────────────────────────────────────
@Composable
fun CookingScreen(app: App, shell: Shell, nav: Nav, page: Page.Cooking) {
	val repo = app.repo
	val r = repo.recipes.collectAsState().value[page.id] ?: return LaunchedEffect(Unit) { nav.pop() }
	var step by rememberSaveable { mutableStateOf(0) }
	var timerStep by rememberSaveable { mutableStateOf(-1) }
	var timerEnd by rememberSaveable { mutableLongStateOf(0L) }
	var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
	DisposableEffect(Unit) {
		shell.keepAwake(true)
		onDispose { shell.keepAwake(false) }
	}
	LaunchedEffect(timerEnd) {
		while (timerEnd > 0) {
			now = System.currentTimeMillis()
			if (now >= timerEnd) { timerEnd = 0; timerStep = -1; repo.say(tr("Timer done")); break }
			delay(500)
		}
	}
	val c = Theme.colors
	val s = r.steps.getOrNull(step) ?: return
	val factor = page.servings.toDouble() / r.servings
	Column(Modifier.fillMaxSize()) {
		SubHead(r.label, "close", onBack = { nav.pop() })
		Column(Modifier.weight(1f).padding(horizontal = 24.dp)) {
			Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
				for (i in r.steps.indices) Box(Modifier.weight(1f).height(5.dp).clip(RoundedCornerShape(3.dp)).background(if (i <= step) c.primary else c.surface3))
			}
			dev.pshell.lib.ui.Kicker(tr("Step %1\$d of %2\$d", step + 1, r.steps.size), Modifier.padding(top = 16.dp))
			Text(r.stepLabel(s), Modifier.padding(top = 14.dp), color = c.fg, style = Theme.text(25f, 650, (-0.5).sp).copy(lineHeight = 33.sp))
			if (s.minutes > 0) {
				val running = timerStep == step && timerEnd > 0
				val left = ((timerEnd - now) / 1000).coerceAtLeast(0)
				Row(
					Modifier.padding(top = 26.dp).clip(RoundedCornerShape(22.dp)).background(if (running) c.primary else c.primarySoft)
						.clickable { if (running) { timerEnd = 0; timerStep = -1 } else { timerStep = step; timerEnd = System.currentTimeMillis() + s.minutes * 60_000L } }
						.padding(start = 14.dp, end = 18.dp, top = 12.dp, bottom = 12.dp),
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
				) {
					Glyph(if (running) "timer_sand" else "timer_outline", 26f, if (running) c.onPrimary else c.primary)
					Text(if (running) "%02d:%02d".format(left / 60, left % 60) else "${s.minutes}:00", color = if (running) c.onPrimary else c.primary, style = Theme.text(22f, 750))
				}
			}
			Spacer(Modifier.weight(1f))
			// the ingredients this step names
			val named = r.parts.filter { p -> val w = r.partLabel(p).lowercase().split(' ').first().trimEnd('s'); w.length >= 3 && r.stepLabel(s).lowercase().contains(w) }
			if (named.isNotEmpty()) Panel(Modifier.padding(bottom = 14.dp), flat = true) {
				for ((i, p) in named.withIndex()) {
					if (i > 0) Line()
					Row(Modifier.padding(vertical = 9.dp)) { Strong(r.partLabel(p), Modifier.weight(1f), size = 14f); Small(Units.gramsText(p.grams * factor, repo.piece(p)), lines = 1) }
				}
			}
		}
		Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 22.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Button("", "arrow_left", Modifier.weight(1f).height(58.dp), tone = "quiet", enabled = step > 0) { step -= 1 }
			if (step < r.steps.size - 1) Button(tr("Next"), "arrow_right", Modifier.weight(2.4f).height(58.dp)) { step += 1 }
			else Button(tr("Done"), "check", Modifier.weight(2.4f).height(58.dp)) { nav.sheet = Sheet.Cooked(r.id, factor) }
		}
	}
}

/** the week's day picker and the recipes to put there */
@Composable
fun dayChips(selected: LocalDate?, onPick: (LocalDate) -> Unit) {
	Flow(8.dp) {
		for (i in 0..6) {
			val d = LocalDate.now().plusDays(i.toLong())
			KitChip(dayText(d), on = d == selected) { onPick(d) }
		}
	}
}
