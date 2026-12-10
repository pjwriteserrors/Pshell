package dev.pshell.health.ui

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
import dev.pshell.health.App
import dev.pshell.health.data.Format
import dev.pshell.health.data.Training
import dev.pshell.health.train.Dish
import dev.pshell.health.train.DishPart
import dev.pshell.health.train.Fields
import dev.pshell.health.train.Ingredient
import dev.pshell.health.train.Nutrients
import dev.pshell.health.train.Portion
import dev.pshell.health.train.Trainer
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
import java.util.Locale

private fun numbers(e: kotlinx.serialization.json.JsonElement?): Map<String, Double> =
	(e as? JsonObject)?.mapNotNull { (k, v) -> v.num?.let { k to it } }?.toMap().orEmpty()

private fun ingredientLine(i: Ingredient): String {
	val kcal = i.per100["kcal"]
	val base = when {
		i.piece != null && kcal != null -> "1 piece · ${kcalText(kcal * i.piece / 100)} kcal"
		kcal != null -> "${kcalText(kcal)} kcal / 100 ${i.unit}"
		else -> "per 100 ${i.unit}"
	}
	return listOf(i.brand, base, i.grade).filter { it.isNotEmpty() }.joinToString(" · ")
}

private fun dishLine(d: Dish, me: String): String {
	val parts = mutableListOf<String>()
	d.nutrients["kcal"]?.let { parts += "${kcalText(it)} kcal" }
	d.nutrients["protein"]?.let { parts += "${grams(it)} g protein" }
	parts += d.from
	if (d.by.isNotEmpty() && d.by != me) parts += "by ${d.by}"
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
		app.repo.say("Logged · ${dish.name}" + (dish.nutrients["kcal"]?.let { " · ${kcalText(it)} kcal" } ?: ""))
	} else {
		val ing = Ingredient.of(ref, fields)
		if (ing.piece == null) {
			nav.sheet = Sheet.Eat(ref)
			return
		}
		val put = trainer.eat(ing, pieces = 1.0)
		train.apply(put)
		app.repo.say("Logged · ${ing.name}")
	}
}

/** A barcode: the saved ingredient, else Open Food Facts (saved for the household). */
private suspend fun lookup(app: App, code: String): Ingredient? {
	val train = app.repo.train
	val trainer = train.trainer()
	val id = Ingredient.id(code)
	app.repo.food.get(id)?.let { return Ingredient.of(id, it) }
	val found = runCatching { train.barcode(code) }.getOrElse {
		app.repo.say("Open Food Facts not reachable")
		return null
	}
	if (found == null) {
		app.repo.say("Not in Open Food Facts")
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
				Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2).clickable {
					when (label) {
						"Photo" -> nav.push(Page.AddFood(camera = true))
						"Search" -> nav.push(Page.FindFood)
						else -> shell.scan { code -> scope.launch { lookup(app, code)?.let { nav.sheet = Sheet.Eat(it.id) } } }
					}
				},
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
			) {
				Glyph(icon, 17f, Theme.colors.green)
				Text(label, color = Theme.colors.fg, style = Theme.text(12.5f))
			}
		}
	}
	Queue(app, nav)
	FuelCard(app, nav, trainer)
	val dishes = remember(trainer) { trainer.dishes() }
	val ingredients = remember(trainer) { trainer.ingredients() }
	val order = remember(trainer) { recent(trainer, app) }
	fun <T> sorted(list: List<T>, id: (T) -> String, name: (T) -> String) =
		list.sortedWith(compareBy({ order.indexOf(id(it)).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { name(it).lowercase() }))
	var which by remember { mutableIntStateOf(0) }
	Segments(listOf("Dishes · ${dishes.size}", "Ingredients · ${ingredients.size}"), which, bottom = 10) { which = it }
	Panel(tight = true) {
		if (which == 0) {
			FoodRow("plus", "New dish", "", muted = true) {
				nav.train.clearDish()
				nav.push(Page.NewDish())
			}
			for (d in sorted(dishes, { it.id }, { it.name })) FoodRow("silverware_fork_knife", d.name, dishLine(d, me), "Eat", { quickEat(app, nav, d.id) }) {
				nav.sheet = Sheet.Eat(d.id)
			}
		} else {
			if (ingredients.isEmpty()) FoodRow("magnify", "Find food", "", muted = true) { nav.push(Page.FindFood) }
			for (i in sorted(ingredients, { it.id }, { it.name })) FoodRow(if (i.barcode.isNotEmpty()) "barcode" else "food_apple", i.name, ingredientLine(i), "Eat", { quickEat(app, nav, i.id) }) {
				nav.sheet = Sheet.Eat(i.id)
			}
		}
	}
}

/** The Claude requests that are not eaten yet: waiting, working, ready, failed. */
@Composable
private fun Queue(app: App, nav: Nav) {
	val version by app.repo.version.collectAsState()
	val requests = remember(version) { app.repo.training.all().filterKeys { it.startsWith("aq:") }.toList().sortedBy { it.second["at"].num ?: 0.0 } }
	for ((id, f) in requests) {
		val state = f["state"].str
		val (icon, color, text) = when (state) {
			"done" -> Triple("creation", Color(0xFFC58BFF), "Ready · ${f["result"]["name"].str.ifEmpty { "food" }}")
			"failed" -> Triple("alert_circle_outline", Theme.colors.red, "Failed · ${f["error"].str.ifEmpty { "no answer" }}")
			"working" -> Triple("creation", Theme.colors.amber, "Claude is working on it · ${f["pc"].str}")
			else -> Triple("timer_sand", Theme.colors.amber, "Waits for a PC with Claude")
		}
		Row(
			Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(color.copy(alpha = 0.12f)).clickable { nav.push(Page.AddFood(id)) }
				.padding(horizontal = 12.dp, vertical = 8.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
		) {
			Glyph(icon, 17f, color)
			Text(text, Modifier.weight(1f), color = color, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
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
			if (photo == null) repo.say("Photo too big")
		}
		LaunchedEffect(Unit) { if (page.camera) take(false) }
		Screen {
			SubHead("Add food", nav, icon = "close")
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
			InputBox(text, { text = it }, "What is it? e.g. pasta with pesto, big plate")
			Gap(14)
			Btn("Send to Claude", {
				val made = train.ask(photo, text)
				nav.pop()
				nav.push(Page.AddFood(made))
			}, Modifier.fillMaxWidth(), height = 50.dp, enabled = photo != null || text.isNotBlank(), icon = "creation")
			Gap(10)
			Btn("Find food", { nav.pop(); nav.push(Page.FindFood) }, Modifier.fillMaxWidth(), primary = false, height = 46.dp, icon = "magnify")
		}
		return
	}
	val f = remember(version) { repo.training.get(id) }
	Screen {
		SubHead("Add food", nav, icon = "close")
		if (f == null) {
			Empty("silverware_fork_knife", "Gone")
			return@Screen
		}
		val text = f["text"].str
		if (text.isNotEmpty()) InputBox(text, {}, "")
		when (f["state"].str) {
			"done" -> Result(app, nav, id, f)
			"failed" -> {
				Gap(10)
				Panel { Text(f["error"].str.ifEmpty { "No answer" }, color = Theme.colors.red, style = Theme.text(13.5f)) }
				Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					Btn("Delete", { train.delete(id); nav.pop() }, Modifier.weight(1f), primary = false, height = 48.dp)
					Btn("Try again", {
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
					Text(if (working) "Claude is working on it · ${f["pc"].str}" else "Waits for a PC with Claude", color = Theme.colors.amber, style = Theme.text(13f))
				}
				LaunchedEffect(Unit) {
					while (true) {
						delay(8000)
						runCatching { repo.training.pull() }
					}
				}
				Btn("Delete", { train.delete(id); nav.pop() }, Modifier.fillMaxWidth(), primary = false, height = 46.dp)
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
			Text("Claude" + f["pc"].str.takeIf { it.isNotEmpty() }?.let { " · on $it" }.orEmpty(), color = Color(0xFFC58BFF), style = Theme.text(12f, 600))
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
				listOf("protein", "carbs", "fat", "fibre", "salt").mapNotNull { k -> shown[k]?.let { "${grams(it)} g ${if (k == "fibre") "fibre" else k}" } }.joinToString(" · "),
				Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(12f),
			)
		}
	}
	Gap(12)
	if (portions.isNotEmpty()) Segments(portions.map { it.name }, portions.indexOfFirst { it.factor == factor }.coerceAtLeast(0)) { factor = portions[it].factor }
	Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Btn(if (saved.isNotEmpty()) "Saved" else "Save as dish", {
			if (saved.isNotEmpty()) return@Btn
			val put = train.trainer().dishFromResult(result, if (f["from"].str == "photo") "photo" else "text") ?: return@Btn
			train.apply(put)
			app.repo.training.put(id, mapOf("dish" to put.id))
			app.repo.say("Saved as dish")
		}, Modifier.weight(1f), primary = false, height = 48.dp, enabled = saved.isEmpty())
		Btn("Ate it", {
			val trainer = train.trainer()
			val dish = saved.takeIf { it.isNotEmpty() }?.let { app.repo.food.get(it) }?.let { Dish.of(saved, it) }
			val portion = portions.firstOrNull { it.factor == factor }
			val put = if (dish != null) trainer.eat(dish, portion ?: Portion("as shown", factor)) else trainer.eat(result["name"].str, Nutrients.times(nutrients, factor))
			train.apply(put)
			train.delete(id)
			app.repo.say("Logged · ${kcalText(Nutrients.times(nutrients, factor)["kcal"])} kcal")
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
		found = runCatching { app.repo.train.searchOff(text) }.fold({ it to null }, { emptyList<Ingredient>() to "Open Food Facts not reachable" })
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
		SubHead("Find food", nav)
		SearchField(text, { text = it }, "Search food") { shell.scan { code -> scope.launch { lookup(app, code)?.let { nav.sheet = Sheet.Eat(it.id) } } } }
		val saved = remember(trainer, text) {
			if (text.isBlank()) recent(trainer, app).mapNotNull { id -> repo.food.get(id)?.let { id to it } }.take(8) else trainer.findFood(text)
		}
		if (saved.isNotEmpty()) {
			Label(if (text.isBlank()) "Recently eaten" else "Saved")
			Panel(tight = true) {
				for ((id, f) in saved) SavedRow(app, nav, id, f, me, "Eat") { quickEat(app, nav, id) }
			}
		}
		val fresh = online.filter { repo.food.get(it.id) == null }
		if (fresh.isNotEmpty() || error != null) {
			Label("Open Food Facts")
			Panel(tight = true) {
				if (error != null) Muted(error, Modifier.padding(8.dp))
				for (i in fresh) FoodRow("earth", listOf(i.name, i.brand).filter { it.isNotEmpty() }.joinToString(" · "), ingredientLine(i.copy(brand = "")), "Save", {
					repo.train.apply(trainer.saveIngredient(i))
					repo.say("Saved · shared in the household")
				})
			}
		}
	}
}

@Composable
private fun SavedRow(app: App, nav: Nav, id: String, f: Fields, me: String, action: String, onAction: () -> Unit) {
	if (id.startsWith("dish:")) {
		val d = Dish.of(id, f)
		FoodRow("silverware_fork_knife", d.name, dishLine(d, me), action, onAction)
	} else {
		val i = Ingredient.of(id, f)
		FoodRow(if (i.barcode.isNotEmpty()) "barcode" else "food_apple", i.name, ingredientLine(i) + if (i.by.isNotEmpty() && i.by != me) " · by ${i.by}" else "", action, onAction)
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

/** Today's nutrients: everything known, with what a day needs. */
@Composable
fun NutrientsPage(app: App, nav: Nav) {
	val version by app.repo.version.collectAsState()
	val trainer = remember(version) { app.repo.train.trainer() }
	val totals = remember(trainer) { trainer.totals() }
	val targets = remember(trainer) { trainer.targets }
	Screen {
		SubHead("Today", nav)
		if (totals.foods == 0) {
			Empty("silverware_fork_knife", "Nothing eaten today")
			return@Screen
		}
		Panel(tight = true) {
			for (k in Nutrients.MACROS) {
				val v = totals[k] ?: continue
				val goal = when (k) {
					"kcal" -> targets.kcal?.toDouble()
					"protein" -> targets.protein?.toDouble()
					"water" -> targets.water?.toDouble() ?: REFERENCE[k]
					else -> REFERENCE[k]
				}
				NutrientRow(k, v, goal)
			}
		}
		val micros = Nutrients.MICROS.filter { totals[it] != null }
		if (micros.isNotEmpty()) {
			Label("Vitamins and minerals · known for ${totals.knownAny} of ${totals.foods} foods")
			Panel(tight = true) { for (k in micros) NutrientRow(k, totals[k]!!, REFERENCE[k]) }
		}
	}
}

@Composable
private fun NutrientRow(key: String, value: Double, goal: Double?) {
	val fill = if (goal != null && goal > 0) (value / goal).toFloat() else 0f
	val color = when {
		key in LIMITS && fill > 1f -> Theme.colors.red
		key in LIMITS && fill > 0.8f -> Theme.colors.amber
		key == "water" -> Theme.colors.blue
		else -> Theme.colors.green
	}
	val unit = Nutrients.UNITS[key] ?: ""
	val shown = when {
		key == "water" && value >= 1000 -> "%.1f l".format(Locale.ROOT, value / 1000)
		key == "kcal" -> "${kcalText(value)} kcal"
		else -> "${if (value < 10) "%.1f".format(Locale.ROOT, value) else Math.round(value).toString()} $unit"
	}
	Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Text(NAMES[key] ?: key, Modifier.width(88.dp), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
		Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Theme.colors.surface3)) {
			Box(Modifier.fillMaxWidth(fill.coerceIn(0f, 1f)).height(6.dp).clip(RoundedCornerShape(3.dp)).background(color))
		}
		Text(shown, Modifier.width(76.dp), color = Theme.colors.fg, style = Theme.text(12.5f, 600), maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.End)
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
		dev.pshell.health.train.Food.perServing(t.parts.toList(), { p -> food[p.ref]?.let { Ingredient.of(p.ref, it).per100 } }, t.servings)
	}
	Screen {
		SubHead(if (dishId == null) "New dish" else t.dishName.ifEmpty { "Dish" }, nav)
		InputBox(t.dishName, { t.dishName = it }, "Name", single = true)
		Gap(12)
		Panel(tight = true) {
			t.parts.forEachIndexed { i, p ->
				val ing = food[p.ref]?.let { Ingredient.of(p.ref, it) }
				Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
						Glyph(if (ing?.barcode?.isNotEmpty() == true) "barcode" else "food_apple", 19f, Theme.colors.muted)
					}
					Column(Modifier.weight(1f)) {
						Text(listOf(p.name, ing?.brand.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · "), color = Theme.colors.fg, style = Theme.text(14f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
						Text(ing?.per100?.get("kcal")?.let { "${kcalText(it)} kcal / 100 ${ing.unit}" } ?: "", color = Theme.colors.muted, style = Theme.text(11.5f))
					}
					var amount by remember(p) { mutableStateOf(grams(p.grams)) }
					Row(Modifier.width(78.dp).clip(RoundedCornerShape(10.dp)).background(Theme.colors.surface2).padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
						BasicTextField(
							amount, { v ->
								amount = v
								v.replace(',', '.').toDoubleOrNull()?.let { g -> if (i < t.parts.size) t.parts[i] = p.copy(grams = g) }
							},
							Modifier.weight(1f), textStyle = Theme.text(13f, 600).copy(color = Theme.colors.fg), singleLine = true,
							keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), cursorBrush = SolidColor(Theme.colors.primary),
						)
						Text(ing?.unit ?: "g", color = Theme.colors.muted, style = Theme.text(12f))
					}
					Box(Modifier.size(28.dp).clip(CircleShape).clickable { t.parts.removeAt(i) }, contentAlignment = Alignment.Center) { Glyph("close", 16f, Theme.colors.faint) }
				}
			}
			FoodRow("plus", "Add ingredient", "", muted = true) { nav.push(Page.AddIngredient) }
		}
		Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface).padding(horizontal = 11.dp, vertical = 9.dp)) {
				Text("${kcalText(per["kcal"])} kcal", color = Theme.colors.fg, style = Theme.text(17f, 700))
				Text("per portion", color = Theme.colors.muted, style = Theme.text(10.5f))
			}
			Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface).padding(horizontal = 11.dp, vertical = 9.dp)) {
				Text("${per["protein"]?.let(::grams) ?: "–"} g", color = Theme.colors.fg, style = Theme.text(17f, 700))
				Text("protein", color = Theme.colors.muted, style = Theme.text(10.5f))
			}
			Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface).padding(horizontal = 6.dp, vertical = 9.dp)) {
				Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
					Box(Modifier.size(22.dp).clip(CircleShape).background(Theme.colors.surface3).clickable { t.servings = (t.servings - 1).coerceAtLeast(1.0) }, contentAlignment = Alignment.Center) { Glyph("minus", 14f) }
					Text(grams(t.servings), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(17f, 700), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
					Box(Modifier.size(22.dp).clip(CircleShape).background(Theme.colors.surface3).clickable { t.servings += 1 }, contentAlignment = Alignment.Center) { Glyph("plus", 14f) }
				}
				Text(if (t.servings == 1.0) "portion" else "portions", Modifier.fillMaxWidth(), color = Theme.colors.muted, style = Theme.text(10.5f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
			}
		}
		Gap(12)
		Btn("Save dish", {
			val trainer = repo.train.trainer()
			repo.train.apply(trainer.saveDish(t.dishName.trim(), t.parts.toList(), t.servings, id = t.dishId))
			repo.say("Dish saved · shared")
			t.clearDish()
			nav.pop()
		}, Modifier.fillMaxWidth(), height = 50.dp, enabled = t.dishName.isNotBlank() && t.parts.isNotEmpty())
		if (dishId != null) {
			Gap(10)
			Btn("Delete", {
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
		nav.train.parts += DishPart(i.id, i.name, i.piece ?: 100.0)
		nav.pop()
	}
	Screen {
		SubHead("Add ingredient", nav)
		SearchField(text, { text = it }, "Search ingredients") { shell.scan { code -> scope.launch { lookup(app, code)?.let(::add) } } }
		val all = remember(trainer) { trainer.ingredients().sortedBy { it.name.lowercase() } }
		if (text.isBlank()) {
			val used = remember(trainer) {
				val inDishes = trainer.dishes().flatMap { d -> d.ingredients.map { it.ref } }
				(recent(trainer, app) + inDishes).filter { it.startsWith("ing:") }.distinct().mapNotNull { id -> all.firstOrNull { it.id == id } }.take(5)
			}
			if (used.isNotEmpty()) {
				Label("Recently used")
				Panel(tight = true) { for (i in used) FoodRow(if (i.barcode.isNotEmpty()) "barcode" else "food_apple", i.name, ingredientLine(i), "Add", { add(i) }) }
			}
			if (all.isNotEmpty()) {
				Label("All saved · ${all.size}")
				Panel(tight = true) { for (i in all) FoodRow(if (i.barcode.isNotEmpty()) "barcode" else "food_apple", i.name, ingredientLine(i), "Add", { add(i) }) }
			}
		} else {
			val words = text.lowercase().split(' ').filter { it.isNotBlank() }
			val saved = all.filter { i -> "${i.name} ${i.brand}".lowercase().let { n -> words.all { it in n } } }
			if (saved.isNotEmpty()) {
				Label("Saved")
				Panel(tight = true) { for (i in saved) FoodRow(if (i.barcode.isNotEmpty()) "barcode" else "food_apple", i.name, ingredientLine(i), "Add", { add(i) }) }
			}
			val fresh = online.filter { o -> all.none { it.id == o.id } }
			if (fresh.isNotEmpty() || error != null) {
				Label("Open Food Facts")
				Panel(tight = true) {
					if (error != null) Muted(error, Modifier.padding(8.dp))
					for (i in fresh) FoodRow("earth", listOf(i.name, i.brand).filter { it.isNotEmpty() }.joinToString(" · "), ingredientLine(i.copy(brand = "")), "Add", {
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
fun EatSheet(app: App, nav: Nav, ref: String) {
	val repo = app.repo
	val f = remember { repo.food.get(ref) }
	if (f == null) {
		Empty("silverware_fork_knife", "Gone")
		return
	}
	val trainer = remember { repo.train.trainer() }
	if (ref.startsWith("dish:")) {
		val dish = remember { Dish.of(ref, f) }
		var portion by remember { mutableStateOf(dish.portions.minByOrNull { Math.abs(it.factor - 1.0) }) }
		var servings by remember { mutableStateOf(1.0) }
		Text(dish.name, color = Theme.colors.fg, style = Theme.text(19f, 700))
		Muted(dishLine(dish, repo.core.account.value?.name.orEmpty()), Modifier.padding(top = 2.dp, bottom = 12.dp))
		if (dish.portions.isNotEmpty()) Segments(dish.portions.map { it.name }, dish.portions.indexOf(portion).coerceAtLeast(0)) { portion = dish.portions[it] }
		else Amount(grams(servings), if (servings == 1.0) "serving" else "servings", { servings = (servings - 0.5).coerceAtLeast(0.5) }) { servings += 0.5 }
		val factor = (portion?.factor ?: 1.0) * servings
		val kcal = dish.nutrients["kcal"]?.let { it * factor }
		Btn("Ate it" + (kcal?.let { " · ${kcalText(it)} kcal" } ?: ""), {
			repo.train.apply(trainer.eat(dish, portion, servings))
			repo.say("Logged · ${dish.name}")
			nav.sheet = null
		}, Modifier.fillMaxWidth(), height = 50.dp)
		Gap(8)
		Btn("Change dish", { nav.sheet = null; nav.push(Page.NewDish(ref)) }, Modifier.fillMaxWidth(), primary = false, height = 44.dp)
	} else {
		val ing = remember { Ingredient.of(ref, f) }
		val pieces = ing.piece != null
		var amount by remember { mutableStateOf(if (pieces) 1.0 else 100.0) }
		Text(ing.name, color = Theme.colors.fg, style = Theme.text(19f, 700))
		Muted(ingredientLine(ing), Modifier.padding(top = 2.dp, bottom = 12.dp))
		if (pieces) Amount(grams(amount), if (amount == 1.0) "piece" else "pieces", { amount = (amount - 0.5).coerceAtLeast(0.5) }) { amount += 0.5 }
		else {
			var text by remember { mutableStateOf("100") }
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				InputBox(text, { v -> text = v; v.replace(',', '.').toDoubleOrNull()?.let { amount = it } }, "100", Modifier.weight(1f), single = true, number = true)
				Text(ing.unit, color = Theme.colors.muted, style = Theme.text(14f))
			}
			Gap(12)
		}
		val g = if (pieces) amount * (ing.piece ?: 100.0) else amount
		val kcal = ing.per100["kcal"]?.let { it * g / 100 }
		Btn("Ate it" + (kcal?.let { " · ${kcalText(it)} kcal" } ?: ""), {
			repo.train.apply(if (pieces) trainer.eat(ing, pieces = amount) else trainer.eat(ing, grams = amount))
			repo.say("Logged · ${ing.name}")
			nav.sheet = null
		}, Modifier.fillMaxWidth(), height = 50.dp, enabled = amount > 0)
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
