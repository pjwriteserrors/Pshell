package dev.pshell.kitchen.data

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.Names
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate
import kotlin.math.roundToInt

// The records of docs/kitchen-app.md › Data. Each type reads its record
// (`of`) and writes all of its fields (`fields`).

fun JsonElement?.dbl(default: Double = 0.0): Double = num?.takeIf { !it.isNaN() } ?: default

fun JsonElement?.numbers(): Map<String, Double> =
	(this as? JsonObject)?.mapNotNull { (k, v) -> v.num?.takeIf { !it.isNaN() }?.let { k to it } }?.toMap().orEmpty()

fun date(text: String): LocalDate? = runCatching { LocalDate.parse(text.take(10)) }.getOrNull()

/** One card of the shopping list. */
data class ShopItem(
	val id: String,
	val name: String,
	val qty: String = "",
	val got: Boolean = false,
	val src: String = "",
	val by: String = "",
	val ref: String = "",
	val at: Long = 0,
	/** the translations of [name] (`i18n`, only for showing; never written back) */
	val i18n: Names = Names.None,
) {
	/** [name] in the language in use */
	val label: String get() = i18n.of(name)

	fun fields(): Map<String, Any?> = mapOf("name" to name, "qty" to qty, "got" to got, "src" to src, "by" to by, "ref" to ref, "at" to at)

	companion object {
		fun of(id: String, o: JsonElement): ShopItem =
			ShopItem(id, o["name"].str, o["qty"].str, o["got"].bool, o["src"].str, o["by"].str, o["ref"].str, o["at"].long, Names.of(o["i18n"]))
	}
}

enum class Place(val key: String, val label: String, val icon: String) {
	Fridge("fridge", "Fridge", "fridge_outline"),
	Cupboard("cupboard", "Cupboard", "cupboard_outline"),
	Freezer("freezer", "Freezer", "snowflake");

	companion object {
		fun of(key: String): Place = entries.firstOrNull { it.key == key } ?: Cupboard
	}
}

/** What is at home: an amount in g, ml or pieces, its pack, its best-before. */
data class Stock(
	val key: String,
	val name: String,
	val ref: String = "",
	val place: Place = Place.Cupboard,
	val amount: Double = 0.0,
	val pack: Double = 500.0,
	val unit: String = "g",
	val best: LocalDate? = null,
	/** scan (read from the pack), est (shelf-life table), hand */
	val bestFrom: String = "",
	val opened: Boolean = false,
	val i18n: Names = Names.None,
) {
	val label: String get() = i18n.of(name)

	val share: Double get() = if (pack > 0) amount / pack else 0.0
	val out: Boolean get() = amount <= 0.0
	val low: Boolean get() = share <= 0.25

	/** the amount in grams, pieces by the ingredient's piece weight */
	fun grams(piece: Double?): Double = if (unit == "pcs") amount * (piece ?: 100.0) else amount

	fun fields(): Map<String, Any?> = mapOf(
		"name" to name, "ref" to ref, "place" to place.key, "amount" to amount, "pack" to pack, "unit" to unit,
		"best" to (best?.toString() ?: ""), "best_from" to bestFrom, "opened" to opened,
	)

	companion object {
		fun of(key: String, o: JsonElement): Stock = Stock(
			key, o["name"].str, o["ref"].str, Place.of(o["place"].str), o["amount"].dbl(), o["pack"].dbl(500.0).takeIf { it > 0 } ?: 500.0,
			o["unit"].str.ifEmpty { "g" }, date(o["best"].str), o["best_from"].str, o["opened"].bool, Names.of(o["i18n"]),
		)

		fun keyOf(name: String): String = name.trim().lowercase().replace(Regex("[^a-z0-9äöüß]+"), "-").trim('-').ifEmpty { "x" }
	}
}

data class Part(val ref: String, val name: String, val grams: Double, val line: String = "") {
	fun fields(): Map<String, Any?> = mapOf("ref" to ref, "name" to name, "grams" to grams, "line" to line)
}

data class Step(val text: String, val minutes: Int = 0) {
	fun fields(): Map<String, Any?> = mapOf("text" to text, "minutes" to minutes)
}

/** A dish of Health plus steps, a time and where it came from. */
data class Recipe(
	val id: String,
	val name: String,
	val dish: String = "",
	val servings: Int = 2,
	val minutes: Int = 0,
	val icon: String = "silverware_fork_knife",
	val color: Long = 0xFF9A8CFF,
	/** me, web, video, photo, health, claude */
	val from: String = "me",
	val url: String = "",
	val parts: List<Part> = emptyList(),
	val steps: List<Step> = emptyList(),
	/** Health's dish as it was when the two were last the same (Repo.syncDishes) */
	val dishSig: String = "",
	/** `img:<id>` when it has a picture of the dish ([Pictures]) */
	val image: String = "",
	val i18n: Names = Names.None,
) {
	val label: String get() = i18n.of(name)

	/** a part's name / a step's text in the language in use */
	fun partLabel(p: Part): String = i18n.of(p.name)
	fun stepLabel(s: Step): String = i18n.of(s.text)

	fun fields(): Map<String, Any?> = mapOf(
		"name" to name, "dish" to dish, "dish_sig" to dishSig, "image" to image, "servings" to servings, "minutes" to minutes, "icon" to icon, "color" to "%08X".format(color),
		"from" to from, "url" to url, "parts" to parts.map { it.fields() }, "steps" to steps.map { it.fields() },
	)

	companion object {
		fun of(id: String, o: JsonElement): Recipe = Recipe(
			id, o["name"].str, o["dish"].str, o["servings"].dbl(2.0).roundToInt().coerceIn(1, 50), o["minutes"].dbl().roundToInt(),
			o["icon"].str.ifEmpty { "silverware_fork_knife" }, o["color"].str.toLongOrNull(16) ?: 0xFF9A8CFF, o["from"].str.ifEmpty { "me" }, o["url"].str,
			o["parts"].list.map { Part(it["ref"].str, it["name"].str, it["grams"].dbl(), it["line"].str) }.filter { it.name.isNotBlank() },
			o["steps"].list.map { Step(it["text"].str, it["minutes"].dbl().roundToInt()) }.filter { it.text.isNotBlank() },
			o["dish_sig"].str, o["image"].str, Names.of(o["i18n"]),
		)
	}
}

data class ReceiptLine(val name: String, val price: Double)

data class Receipt(
	val id: String,
	val store: String,
	val at: Long,
	val total: Double,
	val items: List<ReceiptLine> = emptyList(),
	/** house (split with the household) or me */
	val split: String = "house",
	val by: String = "",
) {
	fun fields(): Map<String, Any?> = mapOf(
		"store" to store, "at" to at, "total" to total, "items" to items.map { mapOf("name" to it.name, "price" to it.price) }, "split" to split, "by" to by,
	)

	companion object {
		fun of(id: String, o: JsonElement): Receipt = Receipt(
			id, o["store"].str, o["at"].long, o["total"].dbl(), o["items"].list.map { ReceiptLine(it["name"].str, it["price"].dbl()) }, o["split"].str.ifEmpty { "house" }, o["by"].str,
		)
	}
}

data class Settings(
	val zip: String = "",
	val autoLow: Boolean = true,
	val logHealth: Boolean = true,
	val usePantry: Boolean = true,
	val planShop: Boolean = true,
) {
	fun fields(): Map<String, Any?> = mapOf("zip" to zip, "auto_low" to autoLow, "log_health" to logHealth, "use_pantry" to usePantry, "plan_shop" to planShop)

	companion object {
		fun of(o: JsonElement?): Settings = if (o == null) Settings() else Settings(
			o["zip"].str, o["auto_low"].bool(true), o["log_health"].bool(true), o["use_pantry"].bool(true), o["plan_shop"].bool(true),
		)
	}
}

fun JsonElement?.bool(default: Boolean): Boolean = (this as? kotlinx.serialization.json.JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: default

/** Health's ingredient (`ing:` of `food`): per 100 g/ml; [piece] grams of one piece. */
data class Ing(val id: String, val name: String, val brand: String = "", val per100: Map<String, Double> = emptyMap(), val unit: String = "g", val piece: Double? = null, val facts: String = "", val i18n: Names = Names.None) {
	val label: String get() = i18n.of(name)
	val kcal get() = per100["kcal"]
	val protein get() = per100["protein"]

	/** Health's `ing:` fields (train/Food.kt Ingredient.fields) */
	fun fields(by: String): Map<String, Any?> = mapOf(
		"name" to name, "brand" to brand.ifEmpty { null }, "barcode" to id.removePrefix("ing:").takeIf { it.all(Char::isDigit) }, "per100" to per100, "unit" to unit,
		"piece" to piece, "by" to by.ifEmpty { null },
	).filterValues { it != null }

	companion object {
		fun of(id: String, o: JsonElement): Ing =
			Ing(id, o["name"].str, o["brand"].str, o["per100"].numbers(), o["unit"].str.ifEmpty { "g" }, o["piece"].dbl().takeIf { it > 0 }, o["facts"].str, Names.of(o["i18n"]))
	}
}

/** Health's dish (`dish:` of `food`): nutrients per serving. */
data class Dish(val id: String, val name: String, val servings: Double, val nutrients: Map<String, Double>, val parts: List<Part>, val i18n: Names = Names.None) {
	val label: String get() = i18n.of(name)
	fun partLabel(p: Part): String = i18n.of(p.name)

	companion object {
		fun of(id: String, o: JsonElement): Dish = Dish(
			id, o["name"].str, o["servings"].dbl(1.0).takeIf { it > 0 } ?: 1.0, o["nutrients"].numbers(),
			o["ingredients"].list.map { Part(it["ref"].str, it["name"].str, it["grams"].dbl()) }, Names.of(o["i18n"]),
		)
	}
}

/** What an import gave back, to check before it is saved. */
data class DraftPart(val name: String, val grams: Double, val line: String, val sure: Boolean, val ref: String = "")

data class Draft(
	val name: String,
	val servings: Int,
	val minutes: Int,
	val parts: List<DraftPart>,
	val steps: List<Step>,
	/** parser (the page's recipe data) or claude */
	val by: String,
	val url: String = "",
	val source: String = "link",
	/** `ki:<rid>:<n>`: the picture Claude chose for the dish */
	val image: String = "",
	/** Claude's nutrients of one serving (of [servings]); [stated]: the source's own values */
	val nutrients: Map<String, Double> = emptyMap(),
	val stated: Boolean = false,
	/** Claude's translations of the texts (`i18n` of the result), written once into the saved record */
	val i18n: Names = Names.None,
) {
	companion object {
		fun of(o: JsonElement?, by: String, url: String, source: String): Draft? {
			if (o == null || o["name"].str.isBlank()) return null
			return Draft(
				o["name"].str.trim(), o["servings"].dbl(2.0).roundToInt().coerceIn(1, 50), o["minutes"].dbl().roundToInt().coerceAtLeast(0),
				o["parts"].list.mapNotNull { p -> p["name"].str.takeIf { it.isNotBlank() }?.let { DraftPart(it.trim(), p["grams"].dbl(), p["line"].str, p["sure"].bool(false)) } },
				o["steps"].list.mapNotNull { s -> s["text"].str.takeIf { it.isNotBlank() }?.let { Step(it.trim(), s["minutes"].dbl().roundToInt().coerceAtLeast(0)) } },
				by, url, source, o["image"].str.takeIf { it.startsWith("ki:") }.orEmpty(),
				o["nutrients"].numbers(), o["stated"].bool(false), Names.of(o["i18n"]),
			)
		}
	}
}

/** An import on its way (`kq:` of the household's `ai`). */
data class Request(
	val id: String,
	val source: String,
	val url: String,
	val note: String,
	val state: String,
	val step: String,
	val error: String,
	val pc: String,
	val by: String,
	val at: Long,
	val photos: Int,
	/** one per dish Claude found (a video with several dishes gives several) */
	val drafts: List<Draft>,
	/** which of them are saved already */
	val saved: Set<Int> = emptySet(),
	/** a picture for a recipe afterwards (source "picture"): the recipe, and the `ki:` key found */
	val recipe: String = "",
	val picture: String = "",
	/** nutrients of a recipe afterwards (source "nutrition"): one serving of [asked] servings */
	val nutrients: Map<String, Double> = emptyMap(),
	val asked: Int = 0,
) {
	val open: List<Int> get() = drafts.indices.filter { it !in saved }
	val result: Draft? get() = open.firstOrNull()?.let { drafts[it] }

	val title: String
		get() = when (source) {
			"video" -> if (Regex("instagram\\.com/(?:[^/]+/)?p/").containsMatchIn(url)) "Instagram post" else videoSite(url)?.second?.let { tr("%s video", it) } ?: tr("Video")
			"photo" -> trn(photos, "%d photo", "%d photos")
			"use" -> tr("Use-up recipe")
			else -> host(url).ifEmpty { tr("Link") }
		}

	companion object {
		fun of(id: String, o: JsonElement): Request {
			val input = o["input"]
			val source = input["source"].str
			val url = input["url"].str
			return Request(
				id, source, url, input["note"].str, o["state"].str, o["step"].str, o["error"].str, o["pc"].str, o["by"].str, o["at"].long,
				input["photos"].list.size.takeIf { it > 0 } ?: input["photo_count"].dbl().roundToInt(),
				listOfNotNull(Draft.of(o["result"], "claude", url, source)).let { first ->
					if (first.isEmpty()) first else first + o["result"]["others"].list.mapNotNull { Draft.of(it, "claude", url, source) }
				},
				o["saved"].list.mapNotNull { it.dbl(-1.0).roundToInt().takeIf { i -> i >= 0 } }.toSet(),
				input["recipe"].str.ifEmpty { input["for"].str }, o["result"]["image"].str.takeIf { it.startsWith("ki:") }.orEmpty(),
				if (source == "nutrition") o["result"]["nutrients"].numbers() else emptyMap(), input["recipe"]["servings"].dbl().roundToInt(),
			)
		}
	}
}

data class Offer(val title: String, val store: String, val price: Double, val was: Double, val until: String, val url: String) {
	val percent: Int get() = if (was > price && was > 0) ((1 - price / was) * 100).roundToInt() else 0
}

fun host(url: String): String = runCatching { java.net.URI(url.trim()).host.orEmpty().removePrefix("www.") }.getOrDefault("")

/** TikTok, Instagram or YouTube: (key, name, icon) */
fun videoSite(url: String): Triple<String, String, String>? {
	val h = host(url)
	return when {
		h.endsWith("tiktok.com") -> Triple("tiktok", "TikTok", "play_box_outline")
		h.endsWith("instagram.com") -> Triple("instagram", "Instagram", "instagram")
		h.endsWith("youtube.com") || h == "youtu.be" -> Triple("youtube", "YouTube", "youtube")
		else -> null
	}
}

/** the first link in shared text ("Look at this https://… ") */
fun firstLink(text: String): String? = Regex("https?://\\S+").find(text)?.value?.trimEnd('.', ',', ')', '!', '?')
