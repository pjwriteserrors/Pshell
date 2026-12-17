package dev.pshell.health.ui

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.health.App
import dev.pshell.health.data.Format
import dev.pshell.health.data.Training
import dev.pshell.health.train.Dish
import dev.pshell.health.train.DishPart
import dev.pshell.health.train.Fields
import dev.pshell.health.train.Food
import dev.pshell.health.train.Ingredient
import dev.pshell.health.train.Nutrients
import dev.pshell.health.train.Portion
import dev.pshell.health.train.Put
import dev.pshell.health.train.TRAINING
import dev.pshell.health.train.Totals
import dev.pshell.health.train.Trainer
import dev.pshell.health.train.plain
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate
import java.util.Locale

private fun numbers(e: kotlinx.serialization.json.JsonElement?): Map<String, Double> =
	(e as? JsonObject)?.mapNotNull { (k, v) -> v.num?.let { k to it } }?.toMap().orEmpty()

fun pieceLabel(i: Ingredient): String = i.pieceName.ifEmpty { tr("piece") }

private fun ingredientLine(i: Ingredient): String {
	val kcal = i.per100["kcal"]
	val base = when {
		i.piece != null && kcal != null -> tr("1 %s = %s %s · %s kcal", pieceLabel(i), grams(i.piece), i.unit, kcalText(kcal * i.piece / 100))
		i.piece != null -> tr("1 %s = %s %s", pieceLabel(i), grams(i.piece), i.unit)
		kcal != null -> tr("%s kcal / 100 %s", kcalText(kcal), i.unit)
		else -> tr("per 100 %s", i.unit)
	}
	return listOf(i.brand, base, i.grade).filter { it.isNotEmpty() }.joinToString(" · ")
}

private fun dishLine(d: Dish, me: String): String {
	val parts = mutableListOf<String>()
	d.nutrients["kcal"]?.let { parts += "${kcalText(it)} kcal" }
	d.nutrients["protein"]?.let { parts += tr("%s g protein", grams(it)) }
	parts += d.from
	if (d.by.isNotEmpty() && d.by != me) parts += tr("by %s", d.by)
	return parts.joinToString(" · ")
}

/** Recently eaten refs first. */
private fun recent(trainer: Trainer, app: App): List<String> =
	app.repo.training.all().filterKeys { it.startsWith("ate:") }.toList().sortedByDescending { it.first }.map { it.second["ref"].str }.filter { it.isNotEmpty() }.distinct()

/** One tap: a dish's serving, an ingredient's piece; the rest asks how much. */
private fun quickEat(app: App, nav: Nav, ref: String) {
	val train = app.repo.train
	val trainer = train.trainer()
	val fields = app.repo.food.get(ref) ?: return
	if (ref.startsWith("dish:")) {
		val dish = Dish.of(ref, fields)
		if (dish.portions.isNotEmpty()) {
			nav.sheet = Sheet.Eat(ref)
			return
		}
		train.apply(trainer.eat(dish))
		app.repo.say(tr("Logged · %s", dish.label) + (dish.nutrients["kcal"]?.let { " · ${kcalText(it)} kcal" } ?: ""))
	} else {
		val ing = Ingredient.of(ref, fields)
		if (ing.piece == null) {
			nav.sheet = Sheet.Eat(ref)
			return
		}
		val put = trainer.eat(ing, pieces = 1.0)
		train.apply(put)
		app.repo.say(tr("Logged · %s", ing.label))
	}
}

/** A barcode: the saved ingredient, else Open Food Facts (saved for the household). */
private suspend fun lookup(app: App, code: String): Ingredient? {
	val train = app.repo.train
	val trainer = train.trainer()
	val id = Ingredient.id(code)
	val saved = app.repo.food.get(id)?.let { Ingredient.of(id, it) }
	if (saved != null && saved.per100.isNotEmpty()) return saved
	// saved without values: Open Food Facts may have them by now
	val found = runCatching { train.barcode(code) }.getOrElse {
		if (saved != null) return saved
		app.repo.say(tr("Open Food Facts not reachable"))
		return null
	}
	if (found == null || (saved != null && found.per100.isEmpty())) {
		if (saved != null) return saved
		app.repo.say(tr("Not in Open Food Facts"))
		return null
	}
	train.apply(trainer.saveIngredient(found))
	return found
}

@Composable
fun FoodTab(app: App, shell: Shell, nav: Nav, trainer: Trainer) {
	val repo = app.repo
	val scope = rememberCoroutineScope()
	val me = repo.core.account.value?.name.orEmpty()
	Row(Modifier.padding(bottom = 10.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		for ((label, icon) in listOf("Photo" to "camera_outline", "Scan" to "barcode_scan", "Search" to "magnify")) {
			Row(
				Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface).clickable {
					when (label) {
						"Photo" -> nav.push(Page.AddFood(camera = true))
						"Search" -> nav.push(Page.FindFood)
						else -> shell.scan { code -> scope.launch { lookup(app, code)?.let { nav.sheet = Sheet.Eat(it.id) } } }
					}
				},
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
			) {
				Glyph(icon, 18f, Metric.kcal)
				Text(tr(label), color = Theme.colors.fg, style = Theme.text(13.5f, 600))
			}
		}
	}
	Queue(app, nav)
	FoodLog(app, nav, trainer)
	val dishes = remember(trainer) { trainer.dishes() }
	val ingredients = remember(trainer) { trainer.ingredients() }
	val order = remember(trainer) { recent(trainer, app) }
	fun <T> sorted(list: List<T>, id: (T) -> String, name: (T) -> String) =
		list.sortedWith(compareBy({ order.indexOf(id(it)).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { name(it).lowercase() }))
	var which by remember { mutableIntStateOf(0) }
	Segments(listOf(tr("Dishes · %d", dishes.size), tr("Ingredients · %d", ingredients.size)), which, bottom = 10) { which = it }
	Panel(tight = true) {
		if (which == 0) {
			FoodRow("plus", tr("New dish"), "", muted = true) {
				nav.train.clearDish()
				nav.push(Page.NewDish())
			}
			for (d in sorted(dishes, { it.id }, { it.label })) FoodRow("silverware_fork_knife", d.label, dishLine(d, me), tr("Eat"), { quickEat(app, nav, d.id) }) {
				nav.sheet = Sheet.Eat(d.id)
			}
		} else {
			if (ingredients.isEmpty()) FoodRow("magnify", tr("Find food"), "", muted = true) { nav.push(Page.FindFood) }
			for (i in sorted(ingredients, { it.id }, { it.label })) FoodRow(if (i.barcode.isNotEmpty()) "barcode" else "food_apple", i.label, ingredientLine(i), tr("Eat"), { quickEat(app, nav, i.id) }) {
				nav.sheet = Sheet.Eat(i.id)
			}
		}
	}
}

/** The Claude requests that are not eaten yet: waiting, working, ready, failed. */
@Composable
private fun Queue(app: App, nav: Nav) {
	val version by app.repo.version.collectAsState()
	LaunchedEffect(version) { app.repo.train.settleRequests() }
	val requests = remember(version) { app.repo.training.all().filterKeys { it.startsWith("aq:") }.toList().sortedBy { it.second["at"].num ?: 0.0 } }
	for ((id, f) in requests) {
		val state = f["state"].str
		val forDish = f["for_dish"].str
		val (icon, color, text) = if (forDish.isNotEmpty()) {
			val name = app.repo.food.get(forDish)?.get("name").str
			if (state == "failed") Triple("alert_circle_outline", Theme.colors.red, tr("Estimate failed · %s", name)) else Triple("creation", Theme.colors.amber, tr("Claude estimates · %s", name))
		} else when (state) {
			"done" -> Triple("creation", Color(0xFFC58BFF), tr("Ready · %s", f["result"]["name"].str.ifEmpty { tr("food") }))
			"failed" -> Triple("alert_circle_outline", Theme.colors.red, tr("Failed · %s", f["error"].str.ifEmpty { tr("no answer") }))
			"working" -> Triple("creation", Theme.colors.amber, tr("Claude is working on it · %s", f["pc"].str))
			else -> Triple("timer_sand", Theme.colors.amber, tr("Waiting for Claude"))
		}
		Row(
			Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(color.copy(alpha = 0.12f)).clickable { if (forDish.isNotEmpty()) nav.sheet = Sheet.Eat(forDish) else nav.push(Page.AddFood(id)) }
				.padding(horizontal = 12.dp, vertical = 8.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
		) {
			Glyph(icon, 17f, color)
			Text(text, Modifier.weight(1f), color = color, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
	}
}

/** The Food tab's day: 0 today, back to -6; it stays while a page is open over the tab. */
private var foodDay by mutableIntStateOf(0)

/** The entry just removed, for Undo. */
private var removed by mutableStateOf<Pair<String, Fields>?>(null)

private fun dayName(day: LocalDate, today: LocalDate): String = when (day) {
	today -> tr("Today")
	today.minusDays(1) -> tr("Yesterday")
	else -> Format.weekday(day.toString())
}

/** A record's fields to write back (without `_deleted` and the like). */
private fun fieldsOf(f: Fields): Map<String, Any?> =
	(f.plain() as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value }.orEmpty().filterKeys { !it.startsWith("_") }

/** An `ate:` record as the log shows it; [food] is its saved dish or ingredient. */
private class Eaten(val id: String, f: Fields, food: Fields?) {
	val ref = f["ref"].str
	val name = Food.label(f["name"].str, food).ifEmpty { tr("Food") }
	val at = id.removePrefix("ate:").toLongOrNull() ?: 0L
	val nutrients = Nutrients.clean(numbers(f["nutrients"]))
	private val ing = if (ref.startsWith("ing:") && food != null) Ingredient.of(ref, food) else null
	private val barcode = ing?.barcode?.isNotEmpty() == true
	val icon = when {
		ref.startsWith("dish:") -> "silverware_fork_knife"
		ref.startsWith("ing:") -> if (barcode) "barcode" else "food_apple"
		else -> "creation"
	}
	val source = when {
		ref.startsWith("dish:") -> tr("dish")
		ref.startsWith("ing:") -> if (barcode) "Open Food Facts" else tr("ingredient")
		else -> "Claude"
	}
	val amount: String = run {
		val portion = f["portion"].str
		val g = f["grams"].num
		val piece = ing?.piece
		val unit = ing?.unit ?: "g"
		when {
			portion == "serving" -> tr("1 serving")
			portion.isNotEmpty() -> portion
			f["pieces"].num != null && g != null -> "${grams(f["pieces"].num!!)} × ${f["piece_name"].str.ifEmpty { tr("piece") }} · ${grams(g)} $unit"
			g != null && piece != null && f["pieces"] == null && ing.pieceName.isEmpty() && Math.abs(g / piece - Math.round(g / piece)) < 0.01 -> (g / piece).let { n -> "${grams(n)} ${if (n == 1.0) tr("piece") else tr("pieces")} · ${grams(g)} $unit" }
			g != null -> "${grams(g)} $unit"
			else -> ""
		}
	}

	fun line(vararg more: String): String = (listOf(Format.clock(at / 1000), amount) + more).filter { it.isNotEmpty() }.joinToString(" · ")
}

private fun eatenOn(app: App, trainer: Trainer, day: LocalDate): List<Eaten> =
	trainer.eaten(day).map { (id, f) -> Eaten(id, f, f["ref"].str.takeIf { it.isNotEmpty() }?.let { app.repo.food.get(it) }) }

/** The day switch, the day against its targets, what was eaten, its nutrients. */
@Composable
private fun FoodLog(app: App, nav: Nav, trainer: Trainer) {
	val today = trainer.today
	val day = today.plusDays(foodDay.toLong())
	val list = remember(trainer, day, Lang.code) { eatenOn(app, trainer, day) }
	val totals = remember(trainer, day) { trainer.totals(day) }
	Row(Modifier.padding(bottom = 8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
		val back = foodDay > -6
		val ahead = foodDay < 0
		Box(Modifier.size(38.dp).clip(CircleShape).clickable(enabled = back) { foodDay -= 1 }, contentAlignment = Alignment.Center) {
			Glyph("chevron_left", 22f, if (back) Theme.colors.fg else Theme.colors.faint)
		}
		Text(dayName(day, today), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(15f, 700), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
		Box(Modifier.size(38.dp).clip(CircleShape).clickable(enabled = ahead) { foodDay += 1 }, contentAlignment = Alignment.Center) {
			Glyph("chevron_right", 22f, if (ahead) Theme.colors.fg else Theme.colors.faint)
		}
	}
	if (foodDay == 0) FuelCard(app, nav, trainer) else DayCard(trainer, day, totals)
	removed?.let { (id, f) -> UndoBar(app, id, f) }
	Label(tr("Eaten · %d", list.size))
	Panel(tight = true) {
		if (list.isEmpty()) Muted(tr("Nothing eaten"), Modifier.padding(10.dp))
		for (e in list) EatenRow(e) { nav.sheet = Sheet.Eaten(e.id) }
	}
	if (list.isNotEmpty()) NutrientsCard(nav, day, totals)
}

/** A past day's kcal and protein against that day's targets. */
@Composable
private fun DayCard(trainer: Trainer, day: LocalDate, totals: Totals) {
	val t = remember(trainer, day) { trainer.targetsOn(day) }
	val kcal = totals["kcal"] ?: 0.0
	val protein = totals["protein"] ?: 0.0
	fun share(have: Double, of: Int?): Float = if (of == null || of <= 0) 0f else (have / of).toFloat().coerceIn(0f, 1f)
	Panel {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
			dev.pshell.lib.ui.Ring(listOf(share(kcal, t.kcal) to Metric.kcal, share(protein, t.protein) to Metric.protein), size = 112.dp, stroke = 12.dp, gap = 4.dp)
			Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
				MetricLine(Metric.kcal, kcalText(kcal) + (t.kcal?.let { " / ${kcalText(it.toDouble())}" } ?: ""), "kcal")
				MetricLine(Metric.protein, "${protein.toInt()}" + (t.protein?.let { " / $it g" } ?: " g"), tr("protein"))
			}
		}
	}
}

@Composable
private fun UndoBar(app: App, id: String, f: Fields) {
	LaunchedEffect(id) {
		delay(4000)
		if (removed?.first == id) removed = null
	}
	Row(
		Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface3).padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		Glyph("delete_outline", 17f, Theme.colors.muted)
		Text(tr("Removed · %s", Food.label(f["name"].str, f["ref"].str.takeIf { it.isNotEmpty() }?.let { app.repo.food.get(it) })), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		Text(
			tr("Undo"),
			Modifier.clip(RoundedCornerShape(10.dp)).clickable {
				removed = null
				app.repo.train.apply(Put(TRAINING, id, fieldsOf(f) + ("_deleted" to false)))
			}.padding(horizontal = 12.dp, vertical = 8.dp),
			color = Theme.colors.primary, style = Theme.text(13.5f, 700),
		)
	}
}

@Composable
private fun EatenRow(e: Eaten, onClick: () -> Unit) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 8.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Metric.kcal.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) { Glyph(e.icon, 19f, Metric.kcal) }
		Column(Modifier.weight(1f)) {
			Text(e.name, color = Theme.colors.fg, style = Theme.text(14f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Text(e.line(), color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		Column(horizontalAlignment = Alignment.End) {
			Text(kcalText(e.nutrients["kcal"]), color = Theme.colors.fg, style = Theme.text(14f, 700))
			Text(e.nutrients["protein"]?.let { "${grams(it)} g" } ?: "–", color = Theme.colors.muted, style = Theme.text(11.5f))
		}
	}
}

/** A few of the day's nutrients; a row opens the page with its sources. */
@Composable
private fun NutrientsCard(nav: Nav, day: LocalDate, totals: Totals) {
	Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
		Label(tr("Nutrients"))
		Box(Modifier.weight(1f))
		Text(
			tr("All"), Modifier.clip(RoundedCornerShape(10.dp)).clickable { nav.push(Page.NutrientsDay(day)) }.padding(horizontal = 10.dp, vertical = 6.dp),
			color = Theme.colors.primary, style = Theme.text(13.5f, 600),
		)
	}
	Panel(tight = true) {
		for (k in listOf("carbs", "fat", "fibre")) totals[k]?.let { NutrientRow(k, it, REFERENCE[k]) { nav.push(Page.NutrientsDay(day, k)) } }
		val micros = listOf("magnesium", "vit_d", "calcium", "iron").filter { totals[it] != null }
		if (micros.isNotEmpty()) {
			Text(tr("Vitamins and minerals · %d of %d foods", totals.knownAny, totals.foods), Modifier.padding(start = 6.dp, top = 10.dp, bottom = 4.dp), color = Theme.colors.muted, style = Theme.text(12f, 600))
			for (k in micros) NutrientRow(k, totals[k], REFERENCE[k]) { nav.push(Page.NutrientsDay(day, k)) }
		}
	}
}

/** An eaten entry: its values and source; remove it (Undo on the tab) or eat it again. */
@Composable
fun EatenSheet(app: App, nav: Nav, id: String) {
	val repo = app.repo
	val f = remember { repo.training.get(id) }
	if (f == null) {
		Empty("silverware_fork_knife", tr("Gone"))
		return
	}
	val e = remember { Eaten(id, f, f["ref"].str.takeIf { it.isNotEmpty() }?.let { repo.food.get(it) }) }
	Text(e.name, color = Theme.colors.fg, style = Theme.text(19f, 700))
	Muted(e.line(e.source), Modifier.padding(top = 2.dp, bottom = 12.dp))
	Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		for ((value, label) in listOf(kcalText(e.nutrients["kcal"]) to "kcal", (e.nutrients["protein"]?.let { "${grams(it)} g" } ?: "–") to tr("protein"))) {
			Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface2).padding(vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
				Text(value, color = Theme.colors.fg, style = Theme.text(17f, 700))
				Text(label, color = Theme.colors.muted, style = Theme.text(10.5f))
			}
		}
	}
	Column(Modifier.padding(top = 10.dp, bottom = 14.dp)) {
		for (k in Nutrients.MACROS.drop(2) + Nutrients.MICROS) {
			val v = e.nutrients[k] ?: continue
			Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 3.dp)) {
				Text(tr(NAMES[k] ?: k).removePrefix("· "), Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(13f))
				Text(nutrientText(k, v), color = Theme.colors.fg, style = Theme.text(13f, 600))
			}
		}
	}
	Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Btn(tr("Remove"), {
			removed = id to f
			repo.train.delete(id)
			nav.sheet = null
		}, Modifier.weight(1f), primary = false, height = 48.dp, icon = "delete_outline")
		Btn(tr("Eat again"), {
			repo.train.apply(Put(TRAINING, "ate:${System.currentTimeMillis()}", fieldsOf(f)))
			foodDay = 0
			repo.say(tr("Logged · %s", e.name))
			nav.sheet = null
		}, Modifier.weight(1f), height = 48.dp, icon = "repeat")
	}
}

/** A plain text field in the shape of `.fin`. */
@Composable
fun InputBox(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier, single: Boolean = false, number: Boolean = false) {
	Box(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface2).padding(horizontal = 14.dp, vertical = 12.dp)) {
		if (value.isEmpty()) Text(placeholder, color = Theme.colors.faint, style = Theme.text(14f))
		BasicTextField(
			value, onChange, Modifier.fillMaxWidth(), textStyle = Theme.text(14f).copy(color = Theme.colors.fg), singleLine = single,
			keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Decimal) else KeyboardOptions.Default, cursorBrush = SolidColor(Theme.colors.primary),
		)
	}
}

/** Add food: a photo and/or words → a request to Claude on a PC; its state, then the result with portions. */
@Composable
fun AddFoodPage(app: App, shell: Shell, nav: Nav, page: Page.AddFood) {
	val repo = app.repo
	val train = repo.train
	val version by repo.version.collectAsState()
	val id = page.request
	if (id == null) {
		var text by remember { mutableStateOf("") }
		var photo by remember { mutableStateOf<String?>(null) }
		var preview by remember { mutableStateOf<ImageBitmap?>(null) }
		fun take(gallery: Boolean) = shell.photo(gallery) { bitmap ->
			photo = Training.photo(bitmap)
			preview = bitmap.asImageBitmap()
			if (photo == null) repo.say(tr("Photo too big"))
		}
		LaunchedEffect(Unit) { if (page.camera) take(false) }
		Screen {
			SubHead(tr("Add food"), nav, icon = "close")
			Box(
				Modifier.padding(bottom = 12.dp).fillMaxWidth().height(if (preview != null) 200.dp else 110.dp).clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface2).clickable { take(false) },
				contentAlignment = Alignment.Center,
			) {
				val p = preview
				if (p != null) Image(p, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
				else Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
					Glyph("camera_outline", 30f, Theme.colors.muted)
					Box(Modifier.size(44.dp).clip(CircleShape).clickable { take(true) }, contentAlignment = Alignment.Center) { Glyph("image_outline", 26f, Theme.colors.muted) }
				}
			}
			InputBox(text, { text = it }, tr("What is it? e.g. pasta with pesto, big plate"))
			Gap(14)
			Btn(tr("Send to Claude"), {
				val made = train.ask(photo, text)
				nav.pop()
				nav.push(Page.AddFood(made))
			}, Modifier.fillMaxWidth(), height = 50.dp, enabled = photo != null || text.isNotBlank(), icon = "creation")
			Gap(10)
			Btn(tr("Find food"), { nav.pop(); nav.push(Page.FindFood) }, Modifier.fillMaxWidth(), primary = false, height = 46.dp, icon = "magnify")
		}
		return
	}
	val f = remember(version) { repo.training.get(id) }
	Screen {
		SubHead(tr("Add food"), nav, icon = "close")
		if (f == null) {
			Empty("silverware_fork_knife", tr("Gone"))
			return@Screen
		}
		val text = f["text"].str
		if (text.isNotEmpty()) InputBox(text, {}, "")
		when (f["state"].str) {
			"done" -> Result(app, nav, id, f)
			"failed" -> {
				Gap(10)
				Panel { Text(f["error"].str.ifEmpty { tr("No answer") }, color = Theme.colors.red, style = Theme.text(13.5f)) }
				Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					Btn(tr("Delete"), { train.delete(id); nav.pop() }, Modifier.weight(1f), primary = false, height = 48.dp)
					Btn(tr("Try again"), {
						repo.training.put(id, mapOf("state" to "waiting", "error" to "", "pc" to "", "claimed" to 0))
						train.flushSoon()
					}, Modifier.weight(1f), height = 48.dp, enabled = text.isNotEmpty())
				}
			}
			else -> {
				Gap(10)
				val working = f["state"].str == "working"
				Row(
					Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Theme.colors.amber.copy(alpha = 0.12f)).padding(horizontal = 12.dp, vertical = 10.dp),
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
				) {
					Glyph(if (working) "creation" else "timer_sand", 17f, Theme.colors.amber)
					Text(if (working) tr("Claude is working on it · %s", f["pc"].str) else tr("Waiting for Claude"), color = Theme.colors.amber, style = Theme.text(13f))
				}
				LaunchedEffect(Unit) {
					while (true) {
						delay(8000)
						runCatching { repo.training.pull() }
					}
				}
				Btn(tr("Delete"), { train.delete(id); nav.pop() }, Modifier.fillMaxWidth(), primary = false, height = 46.dp)
			}
		}
	}
}

@Composable
private fun Result(app: App, nav: Nav, id: String, f: Fields) {
	val train = app.repo.train
	val result = f["result"] as? JsonObject ?: return
	val nutrients = remember(result) { Nutrients.clean(numbers(result["nutrients"])) }
	val portions = remember(result) { Portion.list(result["portions"]) }
	var factor by remember { mutableStateOf(portions.minByOrNull { Math.abs(it.factor - 1.0) }?.factor ?: 1.0) }
	val saved = f["dish"].str
	Column(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface).padding(horizontal = 14.dp, vertical = 12.dp)) {
		Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			Glyph("creation", 14f, Color(0xFFC58BFF))
			Text("Claude" + f["pc"].str.takeIf { it.isNotEmpty() }?.let { tr(" · on %s", it) }.orEmpty(), color = Color(0xFFC58BFF), style = Theme.text(12f, 600))
		}
		Text(result["name"].str, Modifier.padding(bottom = 4.dp), color = Theme.colors.fg, style = Theme.text(15.5f, 700))
		for (ing in result["ingredients"].list) Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
			Text(ing["name"].str, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(13.5f))
			ing["grams"].num?.let { Text("${grams(it * factor)} g", color = Theme.colors.fg, style = Theme.text(13.5f, 600)) }
		}
		val shown = Nutrients.times(nutrients, factor)
		Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(1.dp).background(Theme.colors.line))
		Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Text("${kcalText(shown["kcal"])} kcal", color = Theme.colors.fg, style = Theme.text(18f, 700))
			Text(
				listOf("protein", "carbs", "fat", "fibre", "salt").mapNotNull { k -> shown[k]?.let { "${grams(it)} g ${tr(k)}" } }.joinToString(" · "),
				Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(12f),
			)
		}
	}
	Gap(12)
	if (portions.isNotEmpty()) Segments(portions.map { it.name }, portions.indexOfFirst { it.factor == factor }.coerceAtLeast(0)) { factor = portions[it].factor }
	Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Btn(tr("Delete"), { train.delete(id); nav.pop() }, Modifier.weight(1f), primary = false, height = 48.dp)
		if (saved.isEmpty()) Btn(tr("Save as dish"), {
			val put = train.trainer().dishFromResult(result, if (f["from"].str == "photo") "photo" else "text") ?: return@Btn
			train.apply(put)
			train.delete(id)
			app.repo.say(tr("Saved as dish"))
			nav.pop()
		}, Modifier.weight(1f), primary = false, height = 48.dp)
		Btn(tr("Ate it"), {
			val trainer = train.trainer()
			val dish = saved.takeIf { it.isNotEmpty() }?.let { app.repo.food.get(it) }?.let { Dish.of(saved, it) }
			val portion = portions.firstOrNull { it.factor == factor }
			val put = if (dish != null) trainer.eat(dish, portion ?: Portion("as shown", factor)) else trainer.eat(result["name"].str, Nutrients.times(nutrients, factor))
			train.apply(put)
			train.delete(id)
			app.repo.say(tr("Logged · %s kcal", kcalText(Nutrients.times(nutrients, factor)["kcal"])))
			nav.pop()
		}, Modifier.weight(1f), height = 48.dp)
	}
}

/** A search field with the scan icon at its end. */
@Composable
private fun SearchField(value: String, onChange: (String) -> Unit, placeholder: String, onScan: () -> Unit) {
	Row(
		Modifier.padding(bottom = 6.dp).fillMaxWidth().height(48.dp).clip(CircleShape).background(Theme.colors.surface2).padding(start = 16.dp, end = 6.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Glyph("magnify", 20f, Theme.colors.muted)
		Box(Modifier.weight(1f)) {
			if (value.isEmpty()) Text(placeholder, color = Theme.colors.muted, style = Theme.text(15f))
			BasicTextField(value, onChange, Modifier.fillMaxWidth(), textStyle = Theme.text(15f).copy(color = Theme.colors.fg), singleLine = true, cursorBrush = SolidColor(Theme.colors.primary))
		}
		Box(Modifier.size(38.dp).clip(CircleShape).clickable(onClick = onScan), contentAlignment = Alignment.Center) { Glyph("barcode_scan", 20f, Theme.colors.muted) }
	}
}

/** Open Food Facts for a text, a little after the typing stopped. */
@Composable
private fun offResults(app: App, text: String): Pair<List<Ingredient>, String?> {
	var found by remember { mutableStateOf<Pair<List<Ingredient>, String?>>(emptyList<Ingredient>() to null) }
	LaunchedEffect(text) {
		if (text.trim().length < 3) {
			found = emptyList<Ingredient>() to null
			return@LaunchedEffect
		}
		delay(600)
		found = runCatching { app.repo.train.searchOff(text) }.fold({ it to null }, { emptyList<Ingredient>() to tr("Open Food Facts not reachable") })
	}
	return found
}

/** Find food: saved ones first, then Open Food Facts (Save shares it in the household). */
@Composable
fun FindFoodPage(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val version by repo.version.collectAsState()
	val trainer = remember(version) { repo.train.trainer() }
	val scope = rememberCoroutineScope()
	var text by remember { mutableStateOf("") }
	val (online, error) = offResults(app, text)
	val me = repo.core.account.value?.name.orEmpty()
	Screen {
		SubHead(tr("Find food"), nav)
		SearchField(text, { text = it }, tr("Search food")) { shell.scan { code -> scope.launch { lookup(app, code)?.let { nav.sheet = Sheet.Eat(it.id) } } } }
		val saved = remember(trainer, text) {
			if (text.isBlank()) recent(trainer, app).mapNotNull { id -> repo.food.get(id)?.let { id to it } }.take(8) else trainer.findFood(text)
		}
		if (saved.isNotEmpty()) {
			Label(if (text.isBlank()) tr("Recently eaten") else tr("Saved"))
			Panel(tight = true) {
				for ((id, f) in saved) SavedRow(app, nav, id, f, me, tr("Eat")) { quickEat(app, nav, id) }
			}
		}
		val fresh = online.filter { repo.food.get(it.id) == null }
		if (fresh.isNotEmpty() || error != null) {
			Label(tr("Open Food Facts"))
			Panel(tight = true) {
				if (error != null) Muted(error, Modifier.padding(8.dp))
				for (i in fresh) FoodRow("earth", listOf(i.name, i.brand).filter { it.isNotEmpty() }.joinToString(" · "), ingredientLine(i.copy(brand = "")), tr("Save"), {
					repo.train.apply(trainer.saveIngredient(i))
					repo.say(tr("Saved · shared in the household"))
				})
			}
		}
	}
}

@Composable
private fun SavedRow(app: App, nav: Nav, id: String, f: Fields, me: String, action: String, onAction: () -> Unit) {
	if (id.startsWith("dish:")) {
		val d = Dish.of(id, f)
		FoodRow("silverware_fork_knife", d.label, dishLine(d, me), action, onAction)
	} else {
		val i = Ingredient.of(id, f)
		FoodRow(if (i.barcode.isNotEmpty()) "barcode" else "food_apple", i.label, ingredientLine(i) + if (i.by.isNotEmpty() && i.by != me) " · " + tr("by %s", i.by) else "", action, onAction)
	}
}

private val REFERENCE = mapOf(
	"carbs" to 260.0, "sugar" to 50.0, "fat" to 70.0, "sat" to 20.0, "fibre" to 30.0, "salt" to 6.0, "water" to 2500.0,
	"vit_c" to 100.0, "vit_d" to 20.0, "b12" to 4.0, "calcium" to 1000.0, "iron" to 14.0, "magnesium" to 375.0, "potassium" to 3500.0, "zinc" to 10.0,
)
private val LIMITS = setOf("sugar", "sat", "salt")
private val NAMES = mapOf(
	"kcal" to "Calories", "protein" to "Protein", "carbs" to "Carbs", "sugar" to "· sugar", "fat" to "Fat", "sat" to "· saturated", "fibre" to "Fibre",
	"salt" to "Salt", "water" to "Water", "vit_c" to "Vitamin C", "vit_d" to "Vitamin D", "b12" to "Vitamin B12", "calcium" to "Calcium", "iron" to "Iron",
	"magnesium" to "Magnesium", "potassium" to "Potassium", "zinc" to "Zinc",
)

/** A day's nutrients (today without one): every key, the unknown ones as "–"; a row opens its sources. */
@Composable
fun NutrientsPage(app: App, nav: Nav, day: LocalDate? = null, open: String? = null) {
	val version by app.repo.version.collectAsState()
	val trainer = remember(version) { app.repo.train.trainer() }
	val date = day ?: trainer.today
	val totals = remember(trainer, date) { trainer.totals(date) }
	val targets = remember(trainer, date) { trainer.targetsOn(date) }
	val list = remember(trainer, date) { eatenOn(app, trainer, date) }
	var opened by remember { mutableStateOf(open) }
	Screen {
		SubHead(dayName(date, trainer.today), nav)
		if (totals.foods == 0) {
			Empty("silverware_fork_knife", tr("Nothing eaten"))
			return@Screen
		}
		val toggle = { k: String -> opened = if (opened == k) null else k }
		Panel(tight = true) {
			for (k in Nutrients.MACROS) {
				val goal = when (k) {
					"kcal" -> targets.kcal?.toDouble()
					"protein" -> targets.protein?.toDouble()
					"water" -> targets.water?.toDouble() ?: REFERENCE[k]
					else -> REFERENCE[k]
				}
				NutrientRow(k, totals[k], goal) { toggle(k) }
				if (opened == k) Sources(k, list)
			}
		}
		Label(tr("Vitamins and minerals · known for %d of %d foods", totals.knownAny, totals.foods))
		Panel(tight = true) {
			for (k in Nutrients.MICROS) {
				NutrientRow(k, totals[k], REFERENCE[k]) { toggle(k) }
				if (opened == k) Sources(k, list)
			}
		}
	}
}

/** Where a nutrient came from: the foods by their share, then the ones that don't know it. */
@Composable
private fun Sources(key: String, list: List<Eaten>) {
	val known = list.filter { it.nutrients[key] != null }.sortedByDescending { it.nutrients[key] }
	val unknown = list.filter { it.nutrients[key] == null }.map { it.name }.distinct()
	Column(Modifier.padding(start = 6.dp, end = 6.dp, bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface2).padding(horizontal = 10.dp, vertical = 6.dp)) {
		for (e in known) Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Text(e.name, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Text(nutrientText(key, e.nutrients[key]!!), color = Theme.colors.fg, style = Theme.text(12.5f, 600))
		}
		if (unknown.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Text(unknown.joinToString(", "), Modifier.weight(1f), color = Theme.colors.faint, style = Theme.text(12.5f), maxLines = 2, overflow = TextOverflow.Ellipsis)
			Text(tr("unknown"), color = Theme.colors.faint, style = Theme.text(12.5f))
		}
	}
}

private fun nutrientText(key: String, value: Double): String = when {
	key == "water" && value >= 1000 -> "%.1f l".format(Locale.ROOT, value / 1000)
	key == "kcal" -> "${kcalText(value)} kcal"
	else -> "${if (value < 10) "%.1f".format(Locale.ROOT, value) else Math.round(value).toString()} ${Nutrients.UNITS[key] ?: ""}"
}

/** A nutrient against what a day needs; unknown (null) shows "–" with an empty bar. */
@Composable
private fun NutrientRow(key: String, value: Double?, goal: Double?, onClick: (() -> Unit)? = null) {
	val fill = if (value != null && goal != null && goal > 0) (value / goal).toFloat() else 0f
	val color = when {
		key in LIMITS && fill > 1f -> Theme.colors.red
		key in LIMITS && fill > 0.8f -> Theme.colors.amber
		key == "water" -> Theme.colors.blue
		else -> Theme.colors.green
	}
	val shown = value?.let { nutrientText(key, it) } ?: "–"
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 6.dp, vertical = 6.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		Text(tr(NAMES[key] ?: key), Modifier.width(88.dp), color = if (value == null) Theme.colors.faint else Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
		Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Theme.colors.surface3)) {
			Box(Modifier.fillMaxWidth(fill.coerceIn(0f, 1f)).height(6.dp).clip(RoundedCornerShape(3.dp)).background(color))
		}
		Text(shown, Modifier.width(76.dp), color = if (value == null) Theme.colors.faint else Theme.colors.fg, style = Theme.text(12.5f, 600), maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.End)
	}
}

/** New dish: ingredients with amounts, values per portion. */
@Composable
fun NewDishPage(app: App, nav: Nav, dishId: String?) {
	val repo = app.repo
	val t = nav.train
	val version by repo.version.collectAsState()
	LaunchedEffect(dishId) {
		if (dishId != null && t.dishId != dishId) {
			val f = repo.food.get(dishId) ?: return@LaunchedEffect
			val d = Dish.of(dishId, f)
			t.clearDish()
			t.dishId = dishId
			t.dishName = d.name
			t.servings = d.servings
			t.parts.addAll(d.ingredients)
		}
	}
	val food = remember(version) { repo.food.all() }
	val per = remember(version, t.parts.toList(), t.servings) {
		dev.pshell.health.train.Food.perServing(t.parts.toList(), { p -> food[p.ref]?.let { Ingredient.of(p.ref, it).per100 } }, t.servings).ifEmpty {
			// the ingredients give nothing: what the dish has (Claude's estimate) for the servings shown
			t.dishId?.let { id -> food[id] }?.let { Dish.of(t.dishId!!, it) }?.let { d -> Nutrients.times(d.nutrients, d.servings / t.servings) }.orEmpty()
		}
	}
	Screen {
		SubHead(if (dishId == null) tr("New dish") else t.dishName.ifEmpty { tr("Dish") }, nav)
		InputBox(t.dishName, { t.dishName = it }, tr("Name"), single = true)
		Gap(12)
		Panel(tight = true) {
			t.parts.forEachIndexed { i, p ->
				val ing = food[p.ref]?.let { Ingredient.of(p.ref, it) }
				Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
						Glyph(if (ing?.barcode?.isNotEmpty() == true) "barcode" else "food_apple", 19f, Theme.colors.muted)
					}
					Column(Modifier.weight(1f)) {
						Text(listOf(ing?.label ?: p.name, ing?.brand.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · "), color = Theme.colors.fg, style = Theme.text(14f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
						val kcal = ing?.per100?.get("kcal")
						val piece = ing?.piece
						Text(
							if (p.pieces != null && piece != null) "${grams(p.grams)} ${ing.unit}" + (kcal?.let { " · ${kcalText(it * p.grams / 100)} kcal" } ?: "")
							else kcal?.let { "${kcalText(it * p.grams / 100)} kcal" } ?: "",
							color = Theme.colors.muted, style = Theme.text(11.5f),
						)
					}
					val piece = ing?.piece
					val inPieces = p.pieces != null && piece != null
					var amount by remember(i, p.ref, inPieces) { mutableStateOf(grams(if (inPieces) p.pieces!! else p.grams)) }
					Row(Modifier.width(64.dp).clip(RoundedCornerShape(10.dp)).background(Theme.colors.surface2).padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
						BasicTextField(
							amount, { v ->
								amount = v
								v.replace(',', '.').toDoubleOrNull()?.let { n ->
									if (i < t.parts.size) t.parts[i] = if (inPieces) p.copy(grams = n * piece!!, pieces = n) else p.copy(grams = n, pieces = null)
								}
							},
							Modifier.weight(1f), textStyle = Theme.text(13f, 600).copy(color = Theme.colors.fg, textAlign = androidx.compose.ui.text.style.TextAlign.End), singleLine = true,
							keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), cursorBrush = SolidColor(Theme.colors.primary),
						)
					}
					// the unit: the ingredient's piece or grams; without a piece, setting one
					Row(
						Modifier.clip(RoundedCornerShape(9.dp)).background(if (inPieces) Theme.colors.primary.copy(alpha = 0.16f) else Theme.colors.surface3).clickable {
							when {
								piece == null -> nav.sheet = Sheet.Eat(p.ref, piece = true)
								inPieces -> t.parts[i] = p.copy(pieces = null)
								else -> t.parts[i] = p.copy(pieces = p.grams / piece)
							}
						}.padding(horizontal = 8.dp, vertical = 6.dp),
						verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp),
					) {
						Text(if (inPieces) pieceLabel(ing!!) else ing?.unit ?: "g", color = if (inPieces) Theme.colors.primary else Theme.colors.fg, style = Theme.text(12f, 650), maxLines = 1)
						Glyph(if (piece == null) "plus" else "swap_horizontal", 12f, Theme.colors.muted)
					}
					Box(Modifier.size(28.dp).clip(CircleShape).clickable { t.parts.removeAt(i) }, contentAlignment = Alignment.Center) { Glyph("close", 16f, Theme.colors.faint) }
				}
			}
			FoodRow("plus", tr("Add ingredient"), "", muted = true) { nav.push(Page.AddIngredient) }
		}
		Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface).padding(horizontal = 11.dp, vertical = 9.dp)) {
				Text("${kcalText(per["kcal"])} kcal", color = Theme.colors.fg, style = Theme.text(17f, 700))
				Text(tr("per portion"), color = Theme.colors.muted, style = Theme.text(10.5f))
			}
			Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface).padding(horizontal = 11.dp, vertical = 9.dp)) {
				Text("${per["protein"]?.let(::grams) ?: "–"} g", color = Theme.colors.fg, style = Theme.text(17f, 700))
				Text(tr("protein"), color = Theme.colors.muted, style = Theme.text(10.5f))
			}
			Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface).padding(horizontal = 6.dp, vertical = 9.dp)) {
				Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
					Box(Modifier.size(22.dp).clip(CircleShape).background(Theme.colors.surface3).clickable { t.servings = (t.servings - 1).coerceAtLeast(1.0) }, contentAlignment = Alignment.Center) { Glyph("minus", 14f) }
					Text(grams(t.servings), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(17f, 700), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
					Box(Modifier.size(22.dp).clip(CircleShape).background(Theme.colors.surface3).clickable { t.servings += 1 }, contentAlignment = Alignment.Center) { Glyph("plus", 14f) }
				}
				Text(if (t.servings == 1.0) tr("portion") else tr("portions"), Modifier.fillMaxWidth(), color = Theme.colors.muted, style = Theme.text(10.5f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
			}
		}
		Gap(12)
		Btn(tr("Save dish"), {
			val trainer = repo.train.trainer()
			repo.train.apply(trainer.saveDish(t.dishName.trim(), t.parts.toList(), t.servings, id = t.dishId))
			repo.say(tr("Dish saved · shared"))
			t.clearDish()
			nav.pop()
		}, Modifier.fillMaxWidth(), height = 50.dp, enabled = t.dishName.isNotBlank() && t.parts.isNotEmpty())
		if (dishId != null) {
			Gap(10)
			Btn(tr("Delete"), {
				repo.food.delete(dishId)
				repo.train.flushSoon()
				t.clearDish()
				nav.pop()
			}, Modifier.fillMaxWidth(), primary = false, height = 46.dp)
		}
	}
}

/** Add ingredient: recently used and all saved, a search (Open Food Facts too), the scanner. */
@Composable
fun AddIngredientPage(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val version by repo.version.collectAsState()
	val trainer = remember(version) { repo.train.trainer() }
	val scope = rememberCoroutineScope()
	var text by remember { mutableStateOf("") }
	val (online, error) = offResults(app, text)
	fun add(i: Ingredient) {
		nav.train.parts += DishPart(i.id, i.name, i.piece ?: 100.0, if (i.piece != null) 1.0 else null)
		nav.pop()
	}
	Screen {
		SubHead(tr("Add ingredient"), nav)
		SearchField(text, { text = it }, tr("Search ingredients")) {
			shell.scan { code ->
				scope.launch {
					lookup(app, code)?.let { i ->
						add(i)
						if (i.per100.isEmpty()) nav.sheet = Sheet.Facts(i.id)
					}
				}
			}
		}
		val all = remember(trainer) { trainer.ingredients().sortedBy { it.label.lowercase() } }
		if (text.isBlank()) {
			val used = remember(trainer) {
				val inDishes = trainer.dishes().flatMap { d -> d.ingredients.map { it.ref } }
				(recent(trainer, app) + inDishes).filter { it.startsWith("ing:") }.distinct().mapNotNull { id -> all.firstOrNull { it.id == id } }.take(5)
			}
			if (used.isNotEmpty()) {
				Label(tr("Recently used"))
				Panel(tight = true) { for (i in used) FoodRow(if (i.barcode.isNotEmpty()) "barcode" else "food_apple", i.label, ingredientLine(i), tr("Add"), { add(i) }) }
			}
			if (all.isNotEmpty()) {
				Label(tr("All saved · %d", all.size))
				Panel(tight = true) { for (i in all) FoodRow(if (i.barcode.isNotEmpty()) "barcode" else "food_apple", i.label, ingredientLine(i), tr("Add"), { add(i) }) }
			}
		} else {
			val words = text.lowercase().split(' ').filter { it.isNotBlank() }
			val saved = all.filter { i -> "${i.name} ${i.label} ${i.brand}".lowercase().let { n -> words.all { it in n } } }
			if (saved.isNotEmpty()) {
				Label(tr("Saved"))
				Panel(tight = true) { for (i in saved) FoodRow(if (i.barcode.isNotEmpty()) "barcode" else "food_apple", i.label, ingredientLine(i), tr("Add"), { add(i) }) }
			}
			val fresh = online.filter { o -> all.none { it.id == o.id } }
			if (fresh.isNotEmpty() || error != null) {
				Label(tr("Open Food Facts"))
				Panel(tight = true) {
					if (error != null) Muted(error, Modifier.padding(8.dp))
					for (i in fresh) FoodRow("earth", listOf(i.name, i.brand).filter { it.isNotEmpty() }.joinToString(" · "), ingredientLine(i.copy(brand = "")), tr("Add"), {
						repo.train.apply(trainer.saveIngredient(i))
						add(i)
					})
				}
			}
		}
	}
}

/** Eat a saved dish (a portion, servings) or ingredient (grams or pieces). */
@Composable
fun EatSheet(app: App, shell: Shell, nav: Nav, ref: String, pieceEditor: Boolean = false) {
	val repo = app.repo
	val f = remember { repo.food.get(ref) }
	if (f == null) {
		Empty("silverware_fork_knife", tr("Gone"))
		return
	}
	val trainer = remember { repo.train.trainer() }
	if (ref.startsWith("dish:")) {
		val version by repo.version.collectAsState()
		LaunchedEffect(version) { repo.train.settleRequests() }
		val dish = remember(version) { repo.food.get(ref)?.let { Dish.of(ref, it) } ?: Dish.of(ref, f) }
		var portion by remember { mutableStateOf(dish.portions.minByOrNull { Math.abs(it.factor - 1.0) }) }
		var servings by remember { mutableStateOf(1.0) }
		Text(dish.label, color = Theme.colors.fg, style = Theme.text(19f, 700))
		Muted(dishLine(dish, repo.core.account.value?.name.orEmpty()), Modifier.padding(top = 2.dp, bottom = 12.dp))
		if (dish.portions.isNotEmpty()) Segments(dish.portions.map { it.name }, dish.portions.indexOf(portion).coerceAtLeast(0)) { portion = dish.portions[it] }
		else Amount(grams(servings), if (servings == 1.0) tr("serving") else tr("servings"), { servings = (servings - 0.5).coerceAtLeast(0.5) }) { servings += 0.5 }
		val factor = (portion?.factor ?: 1.0) * servings
		val kcal = dish.nutrients["kcal"]?.let { it * factor }
		Btn(tr("Ate it") + (kcal?.let { " · ${kcalText(it)} kcal" } ?: ""), {
			repo.train.apply(trainer.eat(dish, portion, servings))
			repo.say(tr("Logged · %s", dish.label))
			nav.sheet = null
		}, Modifier.fillMaxWidth(), height = 50.dp)
		Gap(8)
		Btn(tr("Change dish"), { nav.sheet = null; nav.push(Page.NewDish(ref)) }, Modifier.fillMaxWidth(), primary = false, height = 44.dp)
		Gap(8)
		var deleting by remember { mutableStateOf(false) }
		Btn(if (deleting) tr("Tap again to delete") else tr("Delete dish"), {
			if (!deleting) deleting = true
			else {
				repo.food.delete(ref)
				repo.train.flushSoon()
				repo.say(tr("Deleted · %s", dish.label))
				nav.sheet = null
			}
		}, Modifier.fillMaxWidth(), primary = false, height = 44.dp)
		if (dish.nutrients.isEmpty()) {
			Gap(8)
			val asked = remember(version) { repo.train.estimateOf(ref) }
			val failed = asked?.second?.get("state").str == "failed"
			if (asked != null && !failed) Muted(if (asked.second["state"].str == "working") tr("Claude is estimating") else tr("Waiting for Claude"), Modifier.fillMaxWidth())
			else {
				if (failed) Muted(asked!!.second["error"].str.ifEmpty { tr("No answer") }, Modifier.fillMaxWidth())
				Btn(tr("Estimate with Claude"), {
					asked?.let { repo.train.delete(it.first) }
					repo.train.apply(trainer.estimate(dish))
				}, Modifier.fillMaxWidth(), primary = false, height = 44.dp)
			}
		}
	} else {
		val version by repo.version.collectAsState()
		val ing = remember(version) { repo.food.get(ref)?.let { Ingredient.of(ref, it) } ?: Ingredient.of(ref, f) }
		// no values (Open Food Facts had none): the label or an estimate first
		if (ing.per100.isEmpty() && !pieceEditor) {
			FactsBlock(app, shell, ing, nav)
			return
		}
		var editing by remember { mutableStateOf(pieceEditor) }
		var byPiece by remember(ing.piece) { mutableStateOf(ing.piece != null) }
		var amount by remember(ing.piece) { mutableStateOf(if (ing.piece != null) 1.0 else 100.0) }
		FactsTag(ing)
		Text(ing.label, color = Theme.colors.fg, style = Theme.text(19f, 700))
		Muted(listOf(ing.brand, ing.per100["kcal"]?.let { tr("%s kcal / 100 %s", kcalText(it), ing.unit) }.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · "), Modifier.padding(top = 2.dp, bottom = 10.dp))
		if (editing) PieceEditor(ing, { editing = false }) { name, g ->
			repo.train.apply(repo.train.trainer().saveIngredient(ing.copy(piece = g, pieceName = name)))
			editing = false
			if (pieceEditor) {
				// back in the dish: the part that asked is now in pieces
				val parts = nav.train.parts
				parts.indices.filter { parts[it].ref == ref && g != null }.forEach { parts[it] = parts[it].copy(pieces = parts[it].grams / g!!) }
				nav.sheet = null
			}
		}
		else Row(
			Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface2).clickable { editing = true }.padding(horizontal = 12.dp, vertical = 11.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			Glyph(if (ing.piece != null) "scale_balance" else "plus", 18f, Metric.kcal)
			Text(if (ing.piece != null) tr("1 %s = %s %s", pieceLabel(ing), grams(ing.piece), ing.unit) else tr("One piece"), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(13.5f, if (ing.piece != null) 600 else 400))
			Glyph("pencil", 16f, Theme.colors.faint)
		}
		if (pieceEditor) return
		val piece = ing.piece
		if (piece != null) Segments(listOf(pieceLabel(ing), ing.unit), if (byPiece) 0 else 1, bottom = 4) { n ->
			val toPiece = n == 0
			if (toPiece != byPiece) amount = if (toPiece) (Math.round(amount / piece * 2) / 2.0).coerceAtLeast(0.5) else Math.round(amount * piece).toDouble()
			byPiece = toPiece
		}
		if (byPiece && piece != null) {
			Amount("${grams(amount)} ×", pieceLabel(ing), { amount = if (amount <= 1.0) 0.5 else amount - 1 }) { amount = if (amount == 0.5) 1.0 else amount + 1 }
			Text("${grams(amount * piece)} ${ing.unit}", Modifier.fillMaxWidth().padding(bottom = 10.dp), color = Theme.colors.muted, style = Theme.text(12.5f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
		} else {
			var text by remember(byPiece) { mutableStateOf(grams(amount)) }
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				InputBox(text, { v -> text = v; v.replace(',', '.').toDoubleOrNull()?.let { amount = it } }, "100", Modifier.weight(1f), single = true, number = true)
				Text(ing.unit, color = Theme.colors.muted, style = Theme.text(14f))
			}
			Gap(12)
		}
		val pieces = byPiece && piece != null
		val g = if (pieces) amount * piece!! else amount
		val kcal = ing.per100["kcal"]?.let { it * g / 100 }
		Btn(tr("Ate it") + (kcal?.let { " · ${kcalText(it)} kcal" } ?: ""), {
			repo.train.apply(if (pieces) trainer.eat(ing, pieces = amount) else trainer.eat(ing, grams = amount))
			repo.say(tr("Logged · %s", ing.label))
			nav.sheet = null
		}, Modifier.fillMaxWidth(), height = 50.dp, enabled = amount > 0)
		Gap(8)
		Btn(tr("Add to dish"), {
			nav.train.parts += DishPart(ing.id, ing.name, g, if (pieces) amount else null)
			nav.sheet = null
			nav.push(Page.NewDish(nav.train.dishId))
		}, Modifier.fillMaxWidth(), primary = false, icon = "silverware_fork_knife", height = 44.dp)
		Gap(8)
		DeleteIngredient(app, nav, ing)
	}
}

/** Gone from the household's food (what was eaten keeps its values); a second tap to be sure. */
@Composable
private fun DeleteIngredient(app: App, nav: Nav, ing: Ingredient) {
	var deleting by remember { mutableStateOf(false) }
	Btn(if (deleting) tr("Tap again to delete") else tr("Delete ingredient"), {
		if (!deleting) deleting = true
		else {
			app.repo.train.factsOf(ing.id)?.let { app.repo.train.delete(it.first) }
			app.repo.food.delete(ing.id)
			app.repo.train.flushSoon()
			app.repo.say(tr("Deleted · %s", ing.label))
			nav.sheet = null
		}
	}, Modifier.fillMaxWidth(), primary = false, height = 44.dp)
}

/** `1 [name] = [g] g`: what one piece of an ingredient is, for everyone in the household. */
@Composable
private fun PieceEditor(ing: Ingredient, cancel: () -> Unit, save: (String, Double?) -> Unit) {
	var name by remember { mutableStateOf(ing.pieceName) }
	var g by remember { mutableStateOf(ing.piece?.let(::grams).orEmpty()) }
	Column(Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface2).padding(10.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Text("1", color = Theme.colors.fg, style = Theme.text(15f, 700))
			InputBox(name, { name = it.take(24) }, tr("piece"), Modifier.weight(1.4f), single = true)
			Text("=", color = Theme.colors.fg, style = Theme.text(15f, 700))
			InputBox(g, { g = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(6) }, "g", Modifier.weight(1f), single = true, number = true)
			Text(ing.unit, color = Theme.colors.muted, style = Theme.text(13f))
		}
		Row(Modifier.padding(top = 10.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			if (ing.piece != null) Btn(tr("Remove"), { save("", null) }, Modifier.weight(1f), primary = false, height = 42.dp)
			else Btn(tr("Cancel"), cancel, Modifier.weight(1f), primary = false, height = 42.dp)
			val grams = g.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 }
			Btn(tr("Save"), { save(name.trim(), grams) }, Modifier.weight(1f), height = 42.dp, enabled = grams != null)
		}
	}
}

@Composable
private fun Amount(value: String, unit: String, minus: () -> Unit, plus: () -> Unit) {
	Row(Modifier.padding(bottom = 14.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally)) {
		Box(Modifier.size(40.dp).clip(CircleShape).background(Theme.colors.surface3).clickable(onClick = minus), contentAlignment = Alignment.Center) { Glyph("minus", 18f) }
		Text("$value $unit", color = Theme.colors.fg, style = Theme.text(17f, 600))
		Box(Modifier.size(40.dp).clip(CircleShape).background(Theme.colors.surface3).clickable(onClick = plus), contentAlignment = Alignment.Center) { Glyph("plus", 18f) }
	}
}

/** where an ingredient's values came from (docs/mockups/health-scan-no-facts.html) */
@Composable
private fun FactsTag(ing: Ingredient) {
	val (text, color) = when {
		ing.facts == "label" -> tr("FROM THE LABEL") to Theme.colors.green
		ing.facts == "est" -> tr("ESTIMATED") to Theme.colors.amber
		ing.barcode.isNotEmpty() && ing.per100.isNotEmpty() -> tr("OPEN FOOD FACTS") to Theme.colors.muted
		else -> return
	}
	Box(Modifier.padding(bottom = 8.dp).clip(CircleShape).background(if (color == Theme.colors.muted) Theme.colors.surface2 else color.copy(alpha = 0.16f)).padding(horizontal = 9.dp, vertical = 2.dp)) {
		Text(text, color = color, style = Theme.text(10.5f, 700, 0.5.sp))
	}
}

/**
 * A product without values: the label's photo (Claude reads it) or an
 * estimate from the name; while Claude works, a spinner. The sheet turns
 * into the eat sheet once the values are there (foodai.py, `kind: facts`).
 */
@Composable
private fun FactsBlock(app: App, shell: Shell, ing: Ingredient, nav: Nav? = null) {
	val repo = app.repo
	val version by repo.version.collectAsState()
	LaunchedEffect(version) { repo.train.settleRequests() }
	val asked = remember(version) { repo.train.factsOf(ing.id) }
	val state = asked?.second?.get("state").str
	Text(ing.label, color = Theme.colors.fg, style = Theme.text(21f, 700))
	if (asked != null && state != "failed") {
		Box(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
			androidx.compose.material3.CircularProgressIndicator(Modifier.size(28.dp), color = Theme.colors.primary, strokeWidth = 3.dp)
		}
		Muted(if (asked.second["from"].str == "label") tr("Reading the label") else tr("Estimating"), Modifier.fillMaxWidth().padding(bottom = 8.dp))
		return
	}
	Box(Modifier.padding(top = 2.dp).clip(CircleShape).background(Theme.colors.amber.copy(alpha = 0.16f)).padding(horizontal = 9.dp, vertical = 2.dp)) {
		Text(tr("NO NUTRITION FACTS"), color = Theme.colors.amber, style = Theme.text(10.5f, 700, 0.5.sp))
	}
	Muted(
		if (state == "failed") asked!!.second["error"].str.ifEmpty { tr("No answer") } else listOf(ing.brand, ing.barcode.takeIf { it.isNotEmpty() }?.let { tr("Barcode %s", it) }.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · "),
		Modifier.padding(top = 6.dp, bottom = 16.dp),
	)
	Btn(tr("Photo of the label"), {
		shell.photo(false) { bitmap ->
			val photo = dev.pshell.health.data.Training.labelPhoto(bitmap)
			if (photo == null) repo.say(tr("Photo too large"))
			// the text read here goes along: Claude has the numbers even where the photo is soft
			else shell.read(bitmap) { text -> repo.train.askFacts(ing, photo, text) }
		}
	}, Modifier.fillMaxWidth(), icon = "camera_outline", height = 52.dp)
	Gap(10)
	Btn(tr("Estimate"), { repo.train.askFacts(ing, null) }, Modifier.fillMaxWidth(), primary = false, height = 52.dp)
	if (nav != null) {
		Gap(8)
		DeleteIngredient(app, nav, ing)
	}
}

/** [FactsBlock] on its own, for an ingredient added to a dish; it closes once the values are there. */
@Composable
fun FactsSheet(app: App, shell: Shell, nav: Nav, ref: String) {
	val version by app.repo.version.collectAsState()
	val ing = remember(version) { app.repo.food.get(ref)?.let { Ingredient.of(ref, it) } }
	if (ing == null || ing.per100.isNotEmpty()) {
		LaunchedEffect(Unit) { nav.sheet = null }
		return
	}
	FactsBlock(app, shell, ing)
}

