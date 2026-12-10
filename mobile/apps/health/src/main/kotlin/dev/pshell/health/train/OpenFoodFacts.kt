package dev.pshell.health.train

import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** A blocking GET; call it off the main thread. */
fun interface Http {
	fun get(url: String): String
}

/** Plain OkHttp with a generic User-Agent (no account, nothing personal). */
class OkHttpGet(private val client: OkHttpClient = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()) : Http {
	override fun get(url: String): String {
		val request = Request.Builder().url(url).header("User-Agent", OpenFoodFacts.AGENT).header("Accept", "application/json").build()
		client.newCall(request).execute().use { response ->
			if (!response.isSuccessful) throw java.io.IOException("HTTP ${response.code}")
			return response.body.string()
		}
	}
}

/**
 * Open Food Facts: name search (search.openfoodfacts.org; the classic search
 * of world.openfoodfacts.org wants an account now) and barcode lookup (API
 * v2). Products become `ing:<barcode>` records with our nutrient keys; OFF
 * gives grams per 100 g, minerals and vitamin C become mg, vitamin D and B12 µg.
 */
class OpenFoodFacts(private val http: Http = OkHttpGet()) {
	companion object {
		const val AGENT = "pshell-health/1"
		const val PRODUCT = "https://world.openfoodfacts.org/api/v2/product/"
		const val SEARCH = "https://search.openfoodfacts.org/search"
		const val FIELDS = "code,product_name,brands,nutriments,nutriments_estimated,nutriscore_grade,quantity,product_quantity_unit,serving_size,nutrition_data_per"

		private const val MG = 1000.0
		private const val UG = 1_000_000.0

		/** our key → OFF key and the factor from OFF's grams */
		private val MAP = listOf(
			Triple("protein", "proteins", 1.0), Triple("carbs", "carbohydrates", 1.0), Triple("sugar", "sugars", 1.0), Triple("fat", "fat", 1.0),
			Triple("sat", "saturated-fat", 1.0), Triple("fibre", "fiber", 1.0), Triple("salt", "salt", 1.0), Triple("water", "water", 1.0),
			Triple("vit_c", "vitamin-c", MG), Triple("vit_d", "vitamin-d", UG), Triple("b12", "vitamin-b12", UG), Triple("calcium", "calcium", MG),
			Triple("iron", "iron", MG), Triple("magnesium", "magnesium", MG), Triple("potassium", "potassium", MG), Triple("zinc", "zinc", MG),
		)
		private val ESTIMATED_OK = setOf("water") + Nutrients.MICROS

		/** OFF nutriments (per 100 g) to ours. */
		fun nutrients(nutriments: JsonElement?, estimated: JsonElement? = null): Map<String, Double> {
			fun v(src: JsonElement?, key: String): Double? = src["${key}_100g"].num?.takeIf { !it.isNaN() && it >= 0 }
			val out = HashMap<String, Double>()
			val kcal = v(nutriments, "energy-kcal")
			val kj = v(nutriments, "energy-kj") ?: v(nutriments, "energy")
			out["kcal"] = when {
				// kJ typed into the kcal field (the same number in both)
				kcal != null && kj != null && kj > 40 && Math.abs(kcal - kj) < kj * 0.1 -> kj / 4.184
				kcal != null -> kcal
				kj != null -> kj / 4.184
				else -> Double.NaN
			}
			for ((ours, theirs, factor) in MAP) {
				val value = v(nutriments, theirs) ?: v(estimated, theirs)?.takeIf { ours in ESTIMATED_OK } ?: continue
				out[ours] = value * factor
			}
			if ("salt" !in out) v(nutriments, "sodium")?.let { out["salt"] = it * 2.5 }
			return Nutrients.clean(out)
		}

		private fun brand(e: JsonElement?): String = when (e) {
			is JsonArray -> e.map { it.str.substringAfter(':') }.firstOrNull { it.isNotBlank() }.orEmpty()
			else -> e.str.split(',').firstOrNull()?.trim().orEmpty()
		}

		/** A product (v2 product or a search hit) as an ingredient. */
		fun ingredient(product: JsonElement?, by: String = ""): Ingredient? {
			val code = product["code"].str.filter { it.isDigit() }
			val name = product["product_name"].str.trim()
			if (code.isEmpty() || name.isEmpty()) return null
			val quantity = product["quantity"].str.lowercase()
			val unit = if (product["product_quantity_unit"].str == "ml" || product["nutrition_data_per"].str == "100ml" ||
				Regex("\\d\\s*(ml|cl|l)\\b").containsMatchIn(quantity)) "ml" else "g"
			val serving = product["serving_size"].str.lowercase()
			val piece = if (Regex("piece|stück|stk|sausage|würstchen|egg|ei\\b").containsMatchIn(serving))
				Regex("([\\d.,]+)\\s*g").find(serving)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull() else null
			val grade = product["nutriscore_grade"].str.uppercase().takeIf { it.length == 1 && it[0] in 'A'..'E' }.orEmpty()
			return Ingredient("ing:$code", name, brand(product["brands"]), code, nutrients(product["nutriments"], product["nutriments_estimated"]), unit, piece, grade, by)
		}

		fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
	}

	/** A product by its barcode; null when OFF does not know it. */
	fun barcode(code: String, by: String = ""): Ingredient? {
		val clean = code.filter { it.isDigit() }
		if (clean.isEmpty()) return null
		val answer = parseJson(http.get("$PRODUCT$clean?fields=$FIELDS"))
		if (answer["status"].num?.toInt() == 0) return null
		return ingredient(answer["product"], by)
	}

	/** Products by name; ones without a name or a barcode are left out. */
	fun search(text: String, size: Int = 20, by: String = ""): List<Ingredient> {
		if (text.isBlank()) return emptyList()
		val answer = parseJson(http.get("$SEARCH?q=${enc(text.trim())}&page_size=$size&fields=$FIELDS"))
		return answer["hits"].list.mapNotNull { ingredient(it, by) }
	}
}
