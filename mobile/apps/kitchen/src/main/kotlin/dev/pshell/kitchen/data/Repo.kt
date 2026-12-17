package dev.pshell.kitchen.data

import dev.pshell.lib.ui.Names
import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.Lang
import android.content.Context
import android.content.SharedPreferences
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.net.URLEncoder
import java.security.SecureRandom
import java.time.LocalDate
import java.util.UUID
import kotlinx.serialization.json.JsonElement
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/** a part of a recipe against the pantry and the list */
enum class PartState { Have, OnList, Missing }

/**
 * Kitchen's data (docs/kitchen-app.md › Data): the household's `kitchen`
 * (list, pantry, recipes, plan, receipts), Health's household `food`
 * (ingredients and dishes), the member's `training` (targets, what was eaten),
 * the household's `ai` (imports by Claude on a PC). Each is a file here as
 * well, so the app works without pcore.
 */
@OptIn(FlowPreview::class)
class Repo(private val context: Context, val core: CoreConnection, val scope: CoroutineScope) {
	val prefs: SharedPreferences = context.getSharedPreferences("kitchen-app", Context.MODE_PRIVATE)
	private val node: String = prefs.getString("node", null) ?: ("phone-" + hex(8)).also { prefs.edit().putString("node", it).apply() }
	private val dir = File(context.filesDir, "sync")
	val kitchen = Records(dir, CoreRemote(core.api, "kitchen", scope = "household") { ready() }, node, "kitchen")
	val food = Records(dir, CoreRemote(core.api, "food", scope = "household") { ready() }, node, "food")
	val training = Records(dir, CoreRemote(core.api, "training") { ready() }, node, "training")
	val ai = Records(dir, CoreRemote(core.api, "ai", scope = "household") { ready() }, node, "ai")

	val items = MutableStateFlow<List<ShopItem>>(emptyList())
	val stock = MutableStateFlow<Map<String, Stock>>(emptyMap())
	val recipes = MutableStateFlow<Map<String, Recipe>>(emptyMap())
	val plan = MutableStateFlow<Map<LocalDate, String>>(emptyMap())
	val receipts = MutableStateFlow<List<Receipt>>(emptyList())
	val settings = MutableStateFlow(Settings())
	val ings = MutableStateFlow<Map<String, Ing>>(emptyMap())
	val dishes = MutableStateFlow<Map<String, Dish>>(emptyMap())
	val requests = MutableStateFlow<List<Request>>(emptyList())
	val health = MutableStateFlow(Today(null, Macros(), emptyMap(), emptyMap(), 0, false))
	val week = MutableStateFlow<List<Day>>(emptyList())
	val offers = MutableStateFlow<List<Offer>>(emptyList())
	val offersInfo = MutableStateFlow("")
	/** bumped after every decode, for what reads several flows at once */
	val version = MutableStateFlow(0)
	val message = MutableStateFlow<String?>(null)

	/** widgets follow every change (set by App) */
	var changed: () -> Unit = {}

	val me: String get() = core.account.value?.name.orEmpty()

	init {
		Pictures.source = { key -> (if (key.startsWith("ki:")) ai.get(key) else kitchen.get(key))?.get("data").str }
		decodeKitchen(); decodeFood(); decodeTraining(); decodeAi()
		loadOffersCache()
		scope.launch { kitchen.version.debounce(60).collect { decodeKitchen(); changed() } }
		scope.launch { food.version.debounce(150).collect { decodeFood() } }
		scope.launch { training.version.debounce(150).collect { decodeTraining() } }
		scope.launch { ai.version.debounce(100).collect { decodeAi() } }
	}

	fun say(text: String) { message.value = text }

	private suspend fun ready() {
		if (core.where.value.base == null) withTimeoutOrNull(8000) { core.where.first { it.base != null } }
	}

	// ── reading ───────────────────────────────────────────────────────────
	private fun decodeKitchen() {
		val its = ArrayList<ShopItem>()
		val st = HashMap<String, Stock>()
		val rs = HashMap<String, Recipe>()
		val pl = HashMap<LocalDate, String>()
		val bons = ArrayList<Receipt>()
		val all = kitchen.all()
		for ((id, o) in all) when {
			id.startsWith("it:") -> ShopItem.of(id, o).takeIf { it.name.isNotBlank() }?.let(its::add)
			id.startsWith("pt:") -> Stock.of(id, o).takeIf { it.name.isNotBlank() }?.let { st[id] = it }
			id.startsWith("rc:") -> Recipe.of(id, o).takeIf { it.name.isNotBlank() }?.let { rs[id] = it }
			id.startsWith("pl:") -> date(id.removePrefix("pl:"))?.let { d -> o["recipe"].str.takeIf { it.isNotEmpty() }?.let { pl[d] = it } }
			id.startsWith("bon:") -> bons += Receipt.of(id, o)
		}
		items.value = its.sortedBy { it.at }
		stock.value = st
		recipes.value = rs
		plan.value = pl
		receipts.value = bons.sortedByDescending { it.at }
		settings.value = Settings.of(all["settings"])
		Pictures.version += 1
		version.value += 1
	}

	private fun decodeFood() {
		val i = HashMap<String, Ing>()
		val d = HashMap<String, Dish>()
		for ((id, o) in food.all()) when {
			id.startsWith("ing:") -> Ing.of(id, o).takeIf { it.name.isNotBlank() }?.let { i[id] = it }
			id.startsWith("dish:") -> Dish.of(id, o).takeIf { it.name.isNotBlank() }?.let { d[id] = it }
		}
		ings.value = i
		dishes.value = d
		version.value += 1
	}

	private fun decodeTraining() {
		val all = training.all()
		val today = LocalDate.now()
		health.value = Nutrition.today(all, today)
		week.value = Nutrition.week(all, today)
		version.value += 1
		applyEstimates()
	}

	private fun decodeAi() {
		val me = me
		requests.value = ai.all().filter { (id, o) -> id.startsWith("kq:") && o["kind"].str == "kitchen_recipe" && (me.isEmpty() || o["by"].str == me || o["by"].str.isEmpty()) }
			.map { (id, o) -> Request.of(id, o) }.sortedByDescending { it.at }
		Pictures.version += 1
		version.value += 1
		applyPictures()
		applyNutrition()
	}

	fun ing(ref: String): Ing? = ings.value[ref]
	fun piece(part: Part): Double? = ings.value[part.ref]?.piece ?: Units.pieceGrams(part.name)
	fun dishOf(r: Recipe): Dish? = dishes.value[r.dish]
	fun serving(r: Recipe): Map<String, Double> = Nutrition.serving(r, ings.value, dishOf(r))
	fun stockOf(name: String, ref: String = ""): Stock? {
		val st = stock.value
		return st["pt:" + Stock.keyOf(name)] ?: st.values.firstOrNull { ref.isNotEmpty() && it.ref == ref } ?: st.values.firstOrNull { it.name.equals(name, true) }
	}

	fun onList(name: String): ShopItem? = items.value.firstOrNull { !it.got && it.name.equals(name, true) }

	/** grams of a part at home */
	fun atHome(part: Part): Double = stockOf(part.name, part.ref)?.grams(piece(part)) ?: 0.0

	fun state(part: Part, factor: Double = 1.0): PartState = when {
		onList(part.name) != null -> PartState.OnList
		part.grams <= 0 -> if (stockOf(part.name, part.ref)?.out == false) PartState.Have else PartState.Missing
		atHome(part) >= part.grams * factor * 0.95 -> PartState.Have
		else -> PartState.Missing
	}

	fun missing(r: Recipe, factor: Double = 1.0): List<Part> = r.parts.filter { state(it, factor) == PartState.Missing }

	/** what expires within [days], soonest first */
	fun expiring(days: Int = 5): List<Stock> {
		val limit = LocalDate.now().plusDays(days.toLong())
		return stock.value.values.filter { !it.out && it.best != null && !it.best.isAfter(limit) }.sortedBy { it.best }
	}

	/** how much of what expires soon a recipe uses (earlier dates count more), less what is missing */
	fun useScore(r: Recipe): Pair<List<Stock>, Double> {
		val soon = expiring()
		val today = LocalDate.now()
		val uses = soon.filter { s -> r.parts.any { it.name.equals(s.name, true) || (it.ref.isNotEmpty() && it.ref == s.ref) } }
		val score = uses.sumOf { s ->
			val part = r.parts.first { it.name.equals(s.name, true) || (it.ref.isNotEmpty() && it.ref == s.ref) }
			val days = java.time.temporal.ChronoUnit.DAYS.between(today, s.best).coerceAtLeast(0)
			(6 - days).coerceAtLeast(1) * minOf(1.0, part.grams / max(1.0, s.grams(piece(part))))
		}
		return uses to score - missing(r).size * 1.5
	}

	fun fit(r: Recipe): Fit = Nutrition.fit(serving(r), health.value)

	fun hints(): List<Hint> {
		val rs = recipes.value.values.toList()
		val hidden = prefs.getStringSet("hidden_hints_" + java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR.getFrom(LocalDate.now()), emptySet()).orEmpty()
		return Nutrition.hints(week.value, health.value, rs.associate { it.id to serving(it) }.filterValues { it.isNotEmpty() }, rs.associate { it.id to it.label })
			.filter { it.key !in hidden }
	}

	fun hideHint(key: String) {
		val k = "hidden_hints_" + java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR.getFrom(LocalDate.now())
		prefs.edit().putStringSet(k, prefs.getStringSet(k, emptySet()).orEmpty() + key).apply()
		version.value += 1
	}

	// ── writing: the list ─────────────────────────────────────────────────
	private fun put(id: String, fields: Map<String, Any?>) {
		kitchen.put(id, fields)
		decodeKitchen()
		changed()
		flushSoon()
	}

	private fun del(id: String) {
		kitchen.delete(id)
		decodeKitchen()
		changed()
		flushSoon()
	}

	fun addItem(name: String, qty: String = "", src: String = "", ref: String = ""): ShopItem? {
		val n = name.trim().ifEmpty { return null }
		items.value.firstOrNull { it.name.equals(n, true) }?.let { old ->
			val next = old.copy(got = false, qty = qty.ifEmpty { old.qty }, at = if (old.got) System.currentTimeMillis() else old.at)
			put(old.id, next.fields())
			return next
		}
		val item = ShopItem("it:" + hex(6), n, qty, false, src.ifEmpty { me }, me, ref, System.currentTimeMillis())
		put(item.id, item.fields())
		return item
	}

	fun toggle(id: String) {
		val i = items.value.firstOrNull { it.id == id } ?: return
		put(id, mapOf("got" to !i.got))
	}

	fun setQty(id: String, qty: String) = put(id, mapOf("qty" to qty))

	fun removeItem(id: String) = del(id)

	/** the cart goes home: into the pantry, the receipt (if any) into the receipts */
	fun finishShopping(receipt: Receipt?) {
		val cart = items.value.filter { it.got }
		for (i in cart) {
			toPantry(i.name, i.qty, i.ref)
			kitchen.delete(i.id)
		}
		if (receipt != null) kitchen.put(receipt.id, receipt.fields())
		decodeKitchen(); changed(); flushSoon()
	}

	// ── writing: the pantry ───────────────────────────────────────────────
	fun saveStock(s: Stock) {
		put(s.key, s.fields())
		lowCheck(s)
	}

	fun removeStock(key: String) = del(key)

	/** under ¼ pack it goes on the list (when the setting says so) */
	private fun lowCheck(s: Stock) {
		if (settings.value.autoLow && s.low && onList(s.name) == null) {
			addItem(s.name, "", "pantry", s.ref)
			say(tr("%s → Shop", s.label))
		}
	}

	/** bought [qty] of [name] ("", "6", "500 g") */
	fun toPantry(name: String, qty: String, ref: String) {
		val ing = ings.value[ref] ?: matchIng(name)
		val old = stockOf(name, ref)
		val amount = Units.amount(qty)
		val unit = old?.unit ?: amount?.second ?: if (ing?.piece != null) "pcs" else ing?.unit ?: "g"
		val pack = old?.pack ?: amount?.first?.takeIf { amount.second == unit && it > 0 } ?: if (unit == "pcs") 6.0 else 500.0
		var add = when {
			amount == null -> pack
			amount.second == unit -> amount.first
			amount.second == "pcs" -> amount.first * pack
			unit == "pcs" -> amount.first / (ing?.piece ?: 100.0)
			else -> amount.first
		}
		if (add <= 0) add = pack
		val place = old?.place ?: Shelf.place(name)
		val stockWasOut = old == null || old.out
		val best = if (stockWasOut || old?.best == null) Shelf.estimate(name, false, place) else old.best
		val s = (old ?: Stock("pt:" + Stock.keyOf(name), name, ref.ifEmpty { ing?.id.orEmpty() }, place, 0.0, pack, unit))
			.copy(amount = (old?.amount ?: 0.0) + add, best = best, bestFrom = if (stockWasOut || old?.best == null) "est" else old.bestFrom, opened = if (stockWasOut) false else old.opened)
		kitchen.put(s.key, s.fields())
	}

	// ── writing: recipes and the plan ─────────────────────────────────────
	/** a recipe is always Health's dish too (syncDishes keeps them the same) */
	fun saveRecipe(r: Recipe): Recipe {
		val fresh = r.id.isEmpty()
		val next = if (fresh) r.copy(id = "rc:" + hex(6)) else r
		val saved = saveAsDish(next)
		// Claude's translations go in once, with the recipe's first save; later edits never touch them
		if (fresh) {
			val own = r.i18n.only(listOf(r.name) + r.parts.map { it.name } + r.steps.map { it.text })
			if (own.isNotEmpty()) put(saved.id, mapOf("i18n" to own))
		}
		return saved
	}

	/** [keepDish]: Health removed the dish already */
	fun removeRecipe(id: String, keepDish: Boolean = false) {
		val r = recipes.value[id]
		for ((d, rid) in plan.value) if (rid == id) kitchen.delete("pl:$d")
		del(id)
		if (r != null && r.image.isNotEmpty()) kitchen.delete(r.image)
		if (!keepDish && r != null && r.dish.isNotEmpty() && food.get(r.dish) != null) {
			food.delete(r.dish)
			decodeFood()
			scope.launch { runCatching { food.flush() } }
		}
	}

	/** both pulled at least once since start: only then is a missing dish a removed one */
	@Volatile private var pulledBoth = false

	/**
	 * Every recipe is a Health dish: a recipe without a dish gets one, a dish
	 * Health removed takes the recipe with it, and a change on either side
	 * goes to the other ([Recipe.dishSig] is the dish as both last agreed on;
	 * when both changed, Health wins). Health's own dishes do not become
	 * recipes (only by "From a Health dish"). A new dish's id comes from the
	 * recipe's, so two phones doing this at once write the same record.
	 */
	fun syncDishes() {
		if (!pulledBoth) return
		val ds = dishes.value
		val rs = recipes.value
		var changed = false
		for (r in rs.values) {
			// build 501499 made every Health dish a recipe: those go again (the dish stays)
			if (r.from == "health" && r.steps.isEmpty() && r.dish.isNotEmpty() && r.id == "rc:" + digest(r.dish).take(12)) {
				removeRecipe(r.id, keepDish = true)
				changed = true
				continue
			}
			val d = if (r.dish.isEmpty()) null else ds[r.dish]
			when {
				d == null && r.dish.isNotEmpty() && r.dishSig.isNotEmpty() -> removeRecipe(r.id, keepDish = true)
				d == null -> saveAsDish(r)
				else -> {
					val sd = servingSig(d.name, d.servings, d.parts)
					val sr = servingSig(r.name, r.servings.toDouble(), r.parts)
					when {
						// a dish of Kitchen from before holds the whole recipe: it becomes one serving
						sd == sr && d.servings != 1.0 && food.get(d.id)?.get("from").str == "kitchen" -> saveAsDish(r)
						sd == sr -> if (r.dishSig != sd) put(r.id, mapOf("dish_sig" to sd)) else continue
						sd != r.dishSig -> fromDish(r, d)
						else -> saveAsDish(r)
					}
				}
			}
			changed = true
		}
		if (changed) { decodeKitchen(); flushSoon() }
	}

	/** a Health dish as a recipe (New recipe › From a Health dish) */
	fun fromHealth(d: Dish): Recipe {
		val color = listOf(0xFFF0A23C, 0xFFFF9A7A, 0xFFFFD166, 0xFF9BD36B, 0xFFB79CFF, 0xFF7EC8FF)[kotlin.math.abs(d.name.hashCode()) % 6]
		val r = Recipe("rc:" + hex(6), d.name, d.id, d.servings.roundToInt().coerceAtLeast(1), 0, dev.pshell.kitchen.ui.iconFor(d.name), color, "health", "",
			d.parts.filter { it.name.isNotBlank() }.map { it.copy(line = lineOf(it)) }, emptyList(), servingSig(d.name, d.servings, d.parts))
		put(r.id, r.fields())
		return r
	}

	/** Health changed the dish: its name and ingredients into the recipe, for the recipe's servings (lines and the parts without grams stay) */
	private fun fromDish(r: Recipe, d: Dish) {
		val old = r.parts
		val factor = r.servings / d.servings
		val parts = d.parts.filter { it.name.isNotBlank() }.map { it.copy(grams = it.grams * factor) }.map { p ->
			val was = old.firstOrNull { o -> p.ref.isNotEmpty() && o.ref == p.ref } ?: old.firstOrNull { o -> o.name.equals(p.name, true) }
			p.copy(line = if (was != null && kotlin.math.abs(was.grams - p.grams) < 0.5) was.line else lineOf(p))
		}
		val kept = old.filter { it.grams <= 0 && parts.none { p -> p.name.equals(it.name, true) } }
		val next = r.copy(name = d.name, parts = parts + kept, dishSig = servingSig(d.name, d.servings, d.parts))
		put(next.id, next.fields())
	}

	private fun lineOf(p: Part): String = "${Units.gramsText(p.grams, piece(p))} ${p.name}".trim()

	fun setPlan(day: LocalDate, recipe: String?) {
		if (recipe == null) del("pl:$day") else put("pl:$day", mapOf("recipe" to recipe))
	}

	fun addMissing(r: Recipe, factor: Double = 1.0): Int {
		val m = missing(r, factor)
		for (p in m) {
			val need = p.grams * factor - atHome(p)
			addItem(p.name, if (need > 0) Units.toBuy(need, piece(p)) else "", "recipe", p.ref)
		}
		return m.size
	}

	/**
	 * Health's dish for a recipe: always one serving (the ingredients divided
	 * by the recipe's servings). Nutrients as Food.dish: from the ingredients,
	 * a nutrient counts when the ingredients that know it make up 90 % of
	 * the grams; without them the dish keeps what it has (Claude's estimate).
	 */
	fun saveAsDish(r: Recipe): Recipe {
		val grams = r.parts.sumOf { it.grams.coerceAtLeast(0.0) }
		val sums = HashMap<String, Double>()
		val cover = HashMap<String, Double>()
		for (p in r.parts) {
			val per100 = ings.value[p.ref]?.per100 ?: continue
			for ((k, v) in per100) {
				sums.merge(k, v * p.grams / 100.0, Double::plus)
				cover.merge(k, p.grams, Double::plus)
			}
		}
		val nutrients = if (grams <= 0) emptyMap() else sums.filterKeys { (cover[it] ?: 0.0) >= grams * 0.9 }.mapValues { it.value / r.servings }
		val id = r.dish.ifEmpty { "dish:" + UUID.nameUUIDFromBytes(r.id.toByteArray()) }
		val n = r.servings.coerceAtLeast(1).toDouble()
		val fields = mutableMapOf<String, Any?>(
			"name" to r.name, "ingredients" to r.parts.filter { it.grams > 0 }.map { p -> mapOf("ref" to p.ref.ifEmpty { null }, "name" to p.name, "grams" to Math.round(p.grams / n * 10) / 10.0).filterValues { it != null } },
			"servings" to 1.0,
		)
		// Health's own fields (portions, where it came from) stay; nutrients only when the ingredients give them
		if (food.get(id) == null) {
			fields += mapOf("portions" to emptyList<Any>(), "nutrients" to nutrients, "from" to "kitchen", "by" to me.ifEmpty { null })
			r.i18n.only(listOf(r.name) + r.parts.map { it.name }).takeIf { it.isNotEmpty() }?.let { fields["i18n"] = it }
		}
		else if (nutrients.isNotEmpty() && food.get(id)?.get("stated").bool(false) != true) fields["nutrients"] = nutrients
		food.put(id, fields.filterValues { it != null })
		decodeFood()
		scope.launch { runCatching { food.flush() } }
		val next = r.copy(dish = id, dishSig = servingSig(r.name, r.servings.toDouble(), r.parts))
		put(next.id, next.fields())
		return next
	}

	// ── Claude's estimate of a dish's nutrients ───────────────────────────
	/** the open request for [r]: `kq:` of `ai` (kitchenai.py), or an older `aq:` of `training` (Health's foodai.py); or null */
	fun estimateOf(r: Recipe): Pair<String, String>? {
		requests.value.firstOrNull { it.source == "nutrition" && it.recipe == r.id }?.let { q ->
			return q.id to (if (q.state == "failed") "failed:" + q.error else q.state)
		}
		val dish = r.dish
		if (dish.isEmpty()) return null
		val (id, f) = training.all().entries.firstOrNull { it.key.startsWith("aq:") && it.value["for_dish"].str == dish } ?: return null
		return id to (if (f["state"].str == "failed") "failed:" + f["error"].str else f["state"].str)
	}

	/**
	 * Claude works out one serving of the recipe on a PC (kitchenai.py, source "nutrition") with all
	 * there is: the recipe (lines, steps, servings), its picture, and what its link says (page, video
	 * with transcript, post with caption and slides), where stated values win. The dish takes the
	 * answer ([applyNutrition]).
	 */
	fun estimate(r0: Recipe) {
		var r = r0
		if (r.dish.isEmpty() || dishOf(r) == null) r = saveAsDish(r)
		estimateOf(r)?.let { dropEstimate(it.first) }
		val id = "kq:" + hex(6)
		val picture = r.image.takeIf { it.isNotEmpty() }?.let { kitchen.get(it)?.get("data").str }?.takeIf { it.isNotEmpty() }
		if (picture != null) ai.put("kp:${id.removePrefix("kq:")}:0", mapOf("kind" to "kitchen_photo", "by" to me, "data" to picture))
		val input = buildMap<String, Any?> {
			put("source", "nutrition")
			put("for", r.id)
			if (r.url.startsWith("https://")) put("url", r.url)
			if (picture != null) put("photo_count", 1)
			put("note", "")
			put("recipe", mapOf(
				"name" to r.name, "servings" to r.servings,
				"lines" to r.parts.map { p -> listOf(fmt(Math.round(p.grams * 10) / 10.0) + " g " + p.name, p.line.trim()).filter { it.isNotBlank() }.distinct().joinToString(" · ") },
				"steps" to r.steps.map { it.text },
			))
		}
		ai.put(id, mapOf("kind" to "kitchen_recipe", "state" to "waiting", "by" to me, "at" to System.currentTimeMillis(), "input" to input, "step" to "", "result" to null, "error" to "", "pc" to null, "claimed" to null))
		decodeAi()
		watch()
	}

	fun dropEstimate(id: String) {
		if (id.startsWith("kq:")) return removeRequest(id)
		training.delete(id)
		decodeTraining()
		scope.launch { runCatching { training.flush() } }
	}

	/** [nutrients] of one serving into the recipe's dish; Claude's estimate yields to the ingredients' values, [stated] ones (the source's) do not */
	fun setNutrients(r: Recipe, nutrients: Map<String, Double>, stated: Boolean) {
		val d = dishOf(r) ?: return
		if (nutrients.isEmpty() || (!stated && d.nutrients.isNotEmpty() && food.get(r.dish)?.get("estimated").bool(false) != true)) return
		food.put(r.dish, mapOf("nutrients" to nutrients.mapValues { Math.round(it.value * 100) / 100.0 }, "estimated" to true, "stated" to stated))
		decodeFood()
		scope.launch { runCatching { food.flush() } }
	}

	private var settling = false

	/** an answered nutrition request goes into its recipe's dish at once, scaled when the servings changed since */
	private fun applyNutrition() {
		if (settling) return
		settling = true
		try {
			for (q in requests.value.filter { it.source == "nutrition" && it.state == "done" }) {
				val r = recipes.value[q.recipe]
				if (r != null && q.nutrients.isNotEmpty()) {
					val factor = if (q.asked > 0) q.asked.toDouble() / r.servings.coerceAtLeast(1) else 1.0
					setNutrients(r, q.nutrients.mapValues { it.value * factor }, true)
					say(tr("Nutrition updated"))
				}
				removeRequest(q.id)
			}
		} finally {
			settling = false
		}
	}

	private var estimating = false

	/** an answered estimate goes into its dish at once (Health does the same, whoever sees it first) */
	private fun applyEstimates() {
		if (estimating) return
		estimating = true
		try {
			var any = false
			for ((id, f) in training.all()) {
				if (!id.startsWith("aq:") || f["state"].str != "done") continue
				val forIng = f["for_ing"].str
				if (forIng.isNotEmpty()) {
					val per100 = f["result"]["nutrients"].numbers()
					// only whole facts: kcal and the three macros (a label half read is no answer)
					if (!listOf("kcal", "protein", "carbs", "fat").all { it in per100 }) {
						training.put(id, mapOf("state" to "failed", "error" to tr("Could not read the label")))
						any = true
						continue
					}
					if (food.get(forIng) != null) {
						val put = mutableMapOf<String, Any?>("per100" to per100, "facts" to if (f["from"].str == "label") "label" else "est")
						// Claude's translations of the ingredient's name, once
						val own = food.get(forIng)
						if (own?.get("i18n") == null) Names.of(f["result"]["i18n"]).only(listOf(own?.get("name").str)).takeIf { it.isNotEmpty() }?.let { put["i18n"] = it }
						food.put(forIng, put)
					}
					training.delete(id)
					any = true
					continue
				}
				val dish = f["for_dish"].str.ifEmpty { continue }
				val nutrients = f["result"]["nutrients"].numbers()
				if (food.get(dish) != null && nutrients.isNotEmpty()) food.put(dish, mapOf("nutrients" to nutrients, "estimated" to true))
				training.delete(id)
				any = true
			}
			if (any) {
				decodeFood()
				scope.launch { runCatching { food.flush() }; runCatching { training.flush() } }
			}
		} finally {
			estimating = false
		}
	}

	private var watchingTraining: Job? = null

	private fun watchTraining() {
		watchingTraining?.cancel()
		watchingTraining = scope.launch {
			repeat(90) {
				delay(10_000)
				runCatching { training.pull() }
				if (training.all().none { it.key.startsWith("aq:") && (it.value["for_dish"].str.isNotEmpty() || it.value["for_ing"].str.isNotEmpty()) && it.value["state"].str.let { s -> s == "waiting" || s == "working" } }) return@launch
			}
		}
	}

	/**
	 * Cooked: [eaten] servings into Health (`ate:`, Health's Food.eat(dish)
	 * format; the recipe becomes a dish first when it is none), [cooked] of the
	 * recipe's amounts off the pantry. → what went on the list
	 */
	fun cooked(r0: Recipe, eaten: Double, cooked: Double): List<String> {
		var r = r0
		val s = settings.value
		if (s.logHealth && eaten > 0) {
			if (r.dish.isEmpty() || dishOf(r) == null) r = saveAsDish(r)
			val dish = dishes.value[r.dish]
			val nutrients = (dish?.nutrients ?: serving(r)).mapValues { it.value * eaten }
			training.put("ate:${System.currentTimeMillis()}", mapOf(
				"ref" to r.dish, "name" to r.name, "portion" to if (eaten == 1.0) "serving" else "${fmt(eaten)} servings", "factor" to eaten, "nutrients" to nutrients,
			))
			decodeTraining()
			scope.launch { runCatching { training.flush() } }
		}
		val added = ArrayList<String>()
		if (s.usePantry) for (p in r.parts) {
			val st = stockOf(p.name, p.ref) ?: continue
			val take = if (st.unit == "pcs") ceil(p.grams * cooked / (piece(p) ?: 100.0)) else p.grams * cooked
			val next = st.copy(amount = (st.amount - take).coerceAtLeast(0.0), opened = true)
			kitchen.put(next.key, next.fields())
			if (s.autoLow && next.low && onList(next.name) == null) {
				kitchen.put("it:" + hex(6), ShopItem("", next.name, "", false, "pantry", me, next.ref, System.currentTimeMillis()).fields())
				added += next.name
			}
		}
		decodeKitchen(); changed(); flushSoon()
		return added
	}

	fun saveSettings(next: Settings) = put("settings", next.fields())

	// ── ingredients ───────────────────────────────────────────────────────
	private val SYN = mapOf(
		"eggs" to "eier", "egg" to "ei", "onion" to "zwiebel", "onions" to "zwiebeln", "garlic" to "knoblauch", "tomatoes" to "tomaten", "tomato" to "tomate",
		"lemon" to "zitrone", "lemons" to "zitronen", "butter" to "butter", "milk" to "milch", "oats" to "haferflocken", "rice" to "reis", "pasta" to "nudeln",
		"spinach" to "spinat", "salmon" to "lachs", "chicken" to "hähnchen", "flour" to "mehl", "sugar" to "zucker", "potatoes" to "kartoffeln", "carrots" to "karotten",
		"lentils" to "linsen", "chickpeas" to "kichererbsen", "coconut milk" to "kokosmilch", "olive oil" to "olivenöl", "cheese" to "käse", "yogurt" to "joghurt",
		"cream" to "sahne", "apple" to "apfel", "apples" to "äpfel", "banana" to "banane", "bananas" to "bananen", "honey" to "honig", "salt" to "salz", "pepper" to "pfeffer",
	)

	private fun words(s: String) = s.lowercase().split(Regex("[^a-zäöüß]+")).filter { it.length >= 2 }

	/** Health's ingredient that is most likely meant by [name], or null */
	fun matchIng(name: String): Ing? {
		val q = name.lowercase().trim()
		val alt = SYN[q] ?: SYN.entries.firstOrNull { it.value == q }?.key
		val wanted = listOfNotNull(q, alt)
		val all = ings.value.values
		all.firstOrNull { i -> wanted.any { i.name.equals(it, true) } }?.let { return it }
		val scored = all.mapNotNull { i ->
			val ws = words(i.name)
			val best = wanted.maxOf { w -> val qw = words(w); if (qw.isEmpty()) 0.0 else qw.count { x -> ws.any { it == x || it.startsWith(x) && x.length >= 4 } }.toDouble() / qw.size }
			if (best >= 1.0) i to (best - ws.size * 0.05) else null
		}
		return scored.maxByOrNull { it.second }?.first
	}

	fun searchIngs(text: String): List<Ing> {
		val ws = words(text)
		if (ws.isEmpty()) return ings.value.values.sortedBy { it.label }.take(30)
		return ings.value.values.filter { i -> val n = i.name.lowercase() + " " + i.label.lowercase() + " " + i.brand.lowercase(); ws.all { n.contains(it) } }.sortedBy { it.name.length }.take(30)
	}

	/** an Open Food Facts product into Health's ingredients (as Health saves them) */
	fun keepIng(i: Ing): Ing {
		val old = ings.value[i.id]
		// a product saved without values takes Open Food Facts' once it has them
		if (old == null || (old.per100.isEmpty() && i.per100.isNotEmpty())) {
			food.put(i.id, i.fields(me))
			decodeFood()
			scope.launch { runCatching { food.flush() } }
		}
		return ings.value[i.id] ?: i
	}

	// ── a scanned product without values (Health does the same, data/Training.kt askFacts) ──
	/** Claude reads the label in [photo] or estimates from the name: `aq:` of `training` (foodai.py, `kind: facts`) */
	fun askFacts(i: Ing, photo: String?, ocr: String? = null) {
		factsOf(i.id)?.let { training.delete(it.first) }
		val code = i.id.removePrefix("ing:").takeIf { it.all(Char::isDigit) }
		val text = listOfNotNull(i.name, i.brand.ifEmpty { null }, code?.let { "barcode $it" }).joinToString(" · ")
		training.put("aq:" + UUID.randomUUID(), mapOf(
			"kind" to "facts", "for_ing" to i.id, "text" to text, "photo" to photo, "ocr" to ocr?.trim()?.take(3000)?.ifEmpty { null },
			"from" to if (photo != null) "label" else "estimate",
			"state" to "waiting", "at" to System.currentTimeMillis(),
		).filterValues { it != null })
		decodeTraining()
		scope.launch { runCatching { training.flush() } }
		watchTraining()
	}

	/** the open facts request of an ingredient: its id and fields, or null */
	fun factsOf(ing: String): Pair<String, JsonElement>? =
		training.all().entries.firstOrNull { it.key.startsWith("aq:") && it.value["for_ing"].str == ing }?.let { it.key to it.value }

	suspend fun offSearch(text: String): List<OpenFoodFacts.Product> = withContext(Dispatchers.IO) { runCatching { OpenFoodFacts.search(text) }.getOrDefault(emptyList()) }
	suspend fun offBarcode(code: String): OpenFoodFacts.Product? = withContext(Dispatchers.IO) { runCatching { OpenFoodFacts.barcode(code) }.getOrNull() }

	// ── imports ───────────────────────────────────────────────────────────
	/** a page with recipe data, read by pcore (POST /api/kitchen/parse) → a draft, or null when it has none */
	suspend fun parse(url: String): Result<Draft?> = runCatching {
		ready()
		val answer = core.api.call("POST", "/api/kitchen/parse", json(mapOf("url" to url)))
		if (answer["error"].str.isNotEmpty()) return@runCatching null
		val lines = answer["lines"].list.map { it.str }.filter { it.isNotBlank() }
		if (lines.isEmpty()) return@runCatching null
		val parts = lines.map { l ->
			val first = Units.parse(l)
			val ing = matchIng(first.name)
			val line = if (ing?.piece != null) Units.parse(l, ing.piece) else first
			DraftPart(line.name, line.grams, l, line.sure && ing != null, ing?.id.orEmpty())
		}
		val steps = answer["steps"].list.map { it.str }.filter { it.isNotBlank() }.map { s ->
			Step(s, Regex("(\\d+)\\s*(min|minuten|minutes)", RegexOption.IGNORE_CASE).find(s)?.groupValues?.get(1)?.toIntOrNull() ?: 0)
		}
		Draft(answer["name"].str.ifEmpty { host(url) }, answer["servings"].str.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }?.coerceAtMost(50) ?: 2, answer["minutes"].str.toDoubleOrNull()?.toInt() ?: 0, parts, steps, "parser", url, "link")
	}

	/** an import for Claude on a PC (`kq:` of `ai`) */
	fun sendRequest(source: String, url: String = "", note: String = "", photos: List<String> = emptyList(), pantry: List<String> = emptyList()): String {
		val id = "kq:" + hex(6)
		val left = health.value.left
		val input = buildMap<String, Any?> {
			put("source", source)
			if (url.isNotBlank()) put("url", url.trim())
			if (photos.isNotEmpty()) put("photo_count", photos.size.coerceAtMost(6))
			put("note", note.trim().take(500))
			if (source == "use") {
				put("pantry", pantry.take(12))
				if (left != null) put("left", mapOf("kcal" to left.kcal.toInt(), "protein" to left.protein.toInt()))
			}
		}
		// each photo a record of its own (pcore takes 64 KB a record); the PC removes them with the answer
		photos.take(6).forEachIndexed { n, data -> ai.put("kp:${id.removePrefix("kq:")}:$n", mapOf("kind" to "kitchen_photo", "by" to me, "data" to data)) }
		ai.put(id, mapOf("kind" to "kitchen_recipe", "state" to "waiting", "by" to me, "at" to System.currentTimeMillis(), "input" to input, "step" to "", "result" to null, "error" to "", "pc" to null, "claimed" to null))
		decodeAi()
		watch()
		return id
	}

	fun retry(id: String) {
		ai.put(id, mapOf("state" to "waiting", "error" to "", "step" to "", "pc" to null, "claimed" to null))
		decodeAi()
		watch()
	}

	/** Claude looks for the dish's picture in the recipe's video or post again (Recipe › picture button) */
	fun findPicture(r: Recipe) {
		requests.value.filter { it.source == "picture" && it.recipe == r.id }.forEach { removeRequest(it.id) }
		ai.put("kq:" + hex(6), mapOf("kind" to "kitchen_recipe", "state" to "waiting", "by" to me, "at" to System.currentTimeMillis(),
			"input" to mapOf("source" to "picture", "url" to r.url, "dish" to r.name, "recipe" to r.id, "note" to ""),
			"step" to "", "result" to null, "error" to "", "pc" to null, "claimed" to null))
		decodeAi()
		watch()
	}

	private var applying = false

	/** a picture that was found goes on its recipe at once (no check: it can be removed on the recipe) */
	private fun applyPictures() {
		if (applying) return
		applying = true
		try {
			for (q in requests.value.filter { it.source == "picture" && it.state == "done" }) {
				val r = recipes.value[q.recipe]
				if (r != null && q.picture.isNotEmpty() && ai.get(q.picture) != null) { keepPicture(r, q.picture); decodeKitchen(); say(tr("Picture added")) }
				if (r == null || q.picture.isEmpty() || ai.get(q.picture) != null) removeRequest(q.id)
			}
		} finally {
			applying = false
		}
	}

	/** the recipe's picture goes */
	fun dropPicture(r: Recipe) { keepPicture(r, ""); decodeKitchen() }

	/** the import's picture ([from], a `ki:` key) as the recipe's own; "" drops it */
	fun keepPicture(r: Recipe, from: String): Recipe {
		val data = if (from.isEmpty()) null else ai.get(from)?.get("data").str?.takeIf { it.isNotEmpty() }
		val key = "img:${r.id}"
		val next = if (data != null) { kitchen.put(key, mapOf("data" to data, "by" to me)); r.copy(image = key) }
		else { if (r.image.isNotEmpty()) kitchen.delete(r.image); r.copy(image = "") }
		put(next.id, next.fields())
		return next
	}

	/** one of the request's dishes is saved; the request goes with the last */
	fun markSaved(id: String, index: Int) {
		val q = requests.value.firstOrNull { it.id == id } ?: return
		val saved = q.saved + index
		if (q.drafts.indices.all { it in saved }) removeRequest(id)
		else { ai.put(id, mapOf("saved" to saved.sorted())); decodeAi(); scope.launch { runCatching { ai.flush() } } }
	}

	fun removeRequest(id: String) {
		val rid = id.removePrefix("kq:")
		ai.all().keys.filter { it.startsWith("kp:$rid:") || it.startsWith("ki:$rid:") }.forEach { ai.delete(it) }
		ai.delete(id)
		decodeAi()
		scope.launch { runCatching { ai.flush() } }
	}

	/** a draft with Health's ingredients matched */
	fun matched(d: Draft): Draft = d.copy(parts = d.parts.map { p ->
		if (p.ref.isNotEmpty()) p else matchIng(p.name)?.let { p.copy(ref = it.id) } ?: p.copy(sure = false)
	})

	private var watching: Job? = null

	/** imports are answered within minutes when a PC is on; looked at until then */
	private fun watch() {
		watching?.cancel()
		watching = scope.launch {
			runCatching { ai.flush() }
			repeat(120) {
				delay(10_000)
				runCatching { ai.pull() }
				if (requests.value.none { it.state == "waiting" || it.state == "working" }) return@launch
			}
		}
	}

	// ── offers ────────────────────────────────────────────────────────────
	private fun loadOffersCache() {
		val saved = parseJson(prefs.getString("offers", null) ?: return)
		offers.value = saved["offers"].list.map { Offer(it["title"].str, it["store"].str, it["price"].dbl(), it["was"].dbl(), it["until"].str, it["url"].str) }
		offersInfo.value = saved["updated"].str
	}

	suspend fun refreshOffers() {
		val zip = settings.value.zip.trim()
		if (zip.isEmpty()) return
		runCatching {
			ready()
			val answer = core.api.call("GET", "/api/kitchen/offers?zip=" + URLEncoder.encode(zip, "UTF-8"))
			if (answer["error"].str.isNotEmpty() && answer["offers"].list.isEmpty()) { offersInfo.value = answer["error"].str; return }
			offers.value = answer["offers"].list.map { Offer(it["title"].str, it["store"].str, it["price"].dbl(), it["was"].dbl(), it["until"].str, it["url"].str) }.filter { it.title.isNotBlank() }
			offersInfo.value = answer["updated"].str
			prefs.edit().putString("offers", answer.toString()).apply()
		}
	}

	/** the offer for something on the list, planned, low or bought before */
	fun offerFor(name: String): Offer? {
		val ws = words(name).filter { it.length >= 3 }
		if (ws.isEmpty()) return null
		return offers.value.filter { o -> val t = o.title.lowercase(); ws.all { t.contains(it) } }.maxByOrNull { it.percent }
	}

	// ── sync ──────────────────────────────────────────────────────────────
	private var flushing: Job? = null

	private fun flushSoon() {
		flushing?.cancel()
		flushing = scope.launch {
			delay(400)
			runCatching { kitchen.flush() }
		}
	}

	suspend fun refresh() {
		runCatching { kitchen.flush() }
		val k = runCatching { kitchen.pull() }.isSuccess
		runCatching { food.flush() }
		val f = runCatching { food.pull() }.isSuccess
		if (k && f) {
			decodeKitchen(); decodeFood()
			pulledBoth = true
			syncDishes()
		}
		runCatching { training.flush() }
		runCatching { training.pull() }
		runCatching { ai.flush() }
		runCatching { ai.pull() }
		if (requests.value.any { it.state == "waiting" || it.state == "working" }) watch()
	}

	fun refreshSoon(): Job = scope.launch { refresh() }

	companion object {
		/** what recipe and dish must agree on: name, servings, the ingredients with grams */
		fun sig(name: String, servings: Double, parts: List<Part>): String = digest(
			name.trim().lowercase() + "|" + servings.roundToInt() + "|" +
				parts.filter { it.grams > 0 }.map { "${it.ref.ifEmpty { it.name.trim().lowercase() }}:${it.grams.roundToInt()}" }.sorted().joinToString(","),
		).take(16)

		/** [sig] of one serving: a recipe and its dish agree when one serving of each is the same */
		fun servingSig(name: String, servings: Double, parts: List<Part>): String {
			val n = servings.takeIf { it > 0 } ?: 1.0
			return sig(name, 1.0, parts.map { it.copy(grams = it.grams / n) })
		}

		/** what Claude gets to estimate one serving (Health's foodai.py, a text request) */
		fun estimateText(name: String, parts: List<Pair<String, Double>>): String {
			val weighed = parts.filter { it.second > 0 && it.first.isNotBlank() }.joinToString(", ") { "${fmt(Math.round(it.second * 10) / 10.0)} g ${it.first.trim()}" }
			val rest = parts.filter { it.second <= 0 && it.first.isNotBlank() }.joinToString(", ") { it.first.trim() }
			return "One serving of the dish \"${name.trim()}\"" + (if (weighed.isNotEmpty()) ": $weighed" else "") +
				(if (rest.isNotEmpty()) "; a little $rest" else "") + ". Estimate the nutrients of exactly this one serving."
		}

		fun digest(text: String): String = java.security.MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

		fun hex(bytes: Int): String = ByteArray(bytes).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
		fun fmt(v: Double): String = if (v == v.toLong().toDouble()) v.toLong().toString() else "%.1f".format(v).replace('.', ',')
	}
}
