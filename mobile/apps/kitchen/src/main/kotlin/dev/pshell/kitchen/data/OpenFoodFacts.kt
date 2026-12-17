package dev.pshell.kitchen.data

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

/**
 * Open Food Facts as Health asks it (apps/health train/OpenFoodFacts.kt):
 * name search and barcode, products as `ing:<barcode>` with Health's nutrient
 * keys; here also the pack size ("500 g", "1 l", "6 Stück") for the pantry.
 */
object OpenFoodFacts {
	private const val AGENT = "pshell-kitchen/1"
	private const val PRODUCT = "https://world.openfoodfacts.org/api/v2/product/"
	private const val SEARCH = "https://search.openfoodfacts.org/search"
	private const val FIELDS = "code,product_name,brands,nutriments,quantity,product_quantity,product_quantity_unit,serving_size,nutrition_data_per"
	private val client = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()

	private val MAP = listOf(
		Triple("protein", "proteins", 1.0), Triple("carbs", "carbohydrates", 1.0), Triple("sugar", "sugars", 1.0), Triple("fat", "fat", 1.0),
		Triple("sat", "saturated-fat", 1.0), Triple("fibre", "fiber", 1.0), Triple("salt", "salt", 1.0), Triple("water", "water", 1.0),
		Triple("vit_c", "vitamin-c", 1000.0), Triple("vit_d", "vitamin-d", 1_000_000.0), Triple("b12", "vitamin-b12", 1_000_000.0), Triple("calcium", "calcium", 1000.0),
		Triple("iron", "iron", 1000.0), Triple("magnesium", "magnesium", 1000.0), Triple("potassium", "potassium", 1000.0), Triple("zinc", "zinc", 1000.0),
	)

	data class Product(val ing: Ing, val pack: Double?, val packUnit: String)

	private fun get(url: String): String {
		val request = Request.Builder().url(url).header("User-Agent", AGENT).header("Accept", "application/json").build()
		client.newCall(request).execute().use { r ->
			if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
			return r.body.string()
		}
	}

	private fun nutrients(n: JsonElement?): Map<String, Double> {
		fun v(key: String) = n["${key}_100g"].num?.takeIf { !it.isNaN() && it >= 0 }
		val out = HashMap<String, Double>()
		(v("energy-kcal") ?: v("energy-kj")?.div(4.184) ?: v("energy")?.div(4.184))?.let { out["kcal"] = (it * 10).toInt() / 10.0 }
		for ((ours, theirs, f) in MAP) v(theirs)?.let { out[ours] = it * f }
		if ("salt" !in out) v("sodium")?.let { out["salt"] = it * 2.5 }
		return out
	}

	private fun brand(e: JsonElement?): String = when (e) {
		is JsonArray -> e.map { it.str.substringAfter(':') }.firstOrNull { it.isNotBlank() }.orEmpty()
		else -> e.str.split(',').firstOrNull()?.trim().orEmpty()
	}

	fun product(p: JsonElement?): Product? {
		val code = p["code"].str.filter { it.isDigit() }
		val name = p["product_name"].str.trim()
		if (code.isEmpty() || name.isEmpty()) return null
		val quantity = p["quantity"].str.lowercase()
		val ml = p["product_quantity_unit"].str == "ml" || p["nutrition_data_per"].str == "100ml" || Regex("\\d\\s*(ml|cl|l)\\b").containsMatchIn(quantity)
		val serving = p["serving_size"].str.lowercase()
		val piece = if (Regex("piece|stück|stk|egg|ei\\b").containsMatchIn(serving)) Regex("([\\d.,]+)\\s*g").find(serving)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull() else null
		val pieces = Regex("(\\d+)\\s*(stück|stk|st\\.|pcs|eier|x\\b)").find(quantity)?.groupValues?.get(1)?.toDoubleOrNull()
		val pack = pieces ?: p["product_quantity"].num ?: Units.amount(quantity.replace(Regex("\\s+"), " ").trim())?.first
		return Product(Ing("ing:$code", name, brand(p["brands"]), nutrients(p["nutriments"]), if (ml) "ml" else "g", piece), pack, if (pieces != null) "pcs" else if (ml) "ml" else "g")
	}

	fun barcode(code: String): Product? {
		val clean = code.filter { it.isDigit() }.ifEmpty { return null }
		val answer = parseJson(get("$PRODUCT$clean?fields=$FIELDS"))
		if (answer["status"].num?.toInt() == 0) return null
		return product(answer["product"])
	}

	fun search(text: String, size: Int = 15): List<Product> {
		if (text.isBlank()) return emptyList()
		val answer = parseJson(get("$SEARCH?q=${URLEncoder.encode(text.trim(), "UTF-8")}&page_size=$size&fields=$FIELDS"))
		return answer["hits"].list.mapNotNull { product(it) }
	}
}
