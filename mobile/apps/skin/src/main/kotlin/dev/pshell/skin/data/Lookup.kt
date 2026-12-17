package dev.pshell.skin.data

import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** What a scan, a link or a photo found; the check runs on it right away. */
data class Found(val name: String = "", val brand: String = "", val size: String = "", val barcode: String = "", val ings: List<String> = emptyList(), val cat: String = "face")

/**
 * Finding a product without AI: Open Beauty Facts by barcode (only the
 * number is sent, with a generic User-Agent, as Health asks Open Food Facts),
 * a shop page's product data (its GTIN, else its ingredient section).
 */
class Lookup(
	private val client: OkHttpClient = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).followRedirects(true).build(),
	/** for tests: the body of a URL instead of the network */
	private val fetch: ((String) -> String)? = null,
) {
	private fun get(url: String, json: Boolean): String {
		fetch?.let { return it(url) }
		val request = Request.Builder().url(url).header("User-Agent", AGENT).header("Accept", if (json) "application/json" else "text/html").build()
		client.newCall(request).execute().use { response ->
			if (!response.isSuccessful) throw java.io.IOException("HTTP ${response.code}")
			return response.body.string()
		}
	}

	/**
	 * Open Beauty Facts, then the other open databases of the same project
	 * (Open Products Facts, Open Food Facts: some cosmetics are filed there).
	 * Found = a `product` with a name or ingredients (the API leaves `status`
	 * out when `fields` is given). Not found anywhere: only the barcode.
	 */
	suspend fun barcode(code: String): Found? = withContext(Dispatchers.IO) {
		val clean = code.filter(Char::isDigit)
		if (clean.isEmpty()) return@withContext null
		var reached = false
		for (base in BASES) {
			val answer = runCatching { parseJson(get("$base$clean.json?fields=$FIELDS", true)) }.getOrNull() ?: continue
			reached = true
			val p = answer["product"] as? JsonObject ?: continue
			val text = listOf("ingredients_text_en", "ingredients_text_de", "ingredients_text").map { p[it].str }.firstOrNull { it.isNotBlank() }.orEmpty()
			val name = p["product_name"].str.trim()
			if (name.isEmpty() && text.isEmpty()) continue
			return@withContext Found(
				name = name, brand = p["brands"].str.split(',').firstOrNull()?.trim().orEmpty(), size = p["quantity"].str,
				barcode = clean, ings = Inci.parse(text), cat = category(p["categories_tags"].list.map { it.str }),
			)
		}
		if (reached) Found(barcode = clean) else null
	}

	/** a shop's page: its GTIN (then Open Beauty Facts), else name and the ingredients section */
	suspend fun page(url: String): Found? = withContext(Dispatchers.IO) {
		val html = runCatching { get(url, false) }.getOrNull() ?: return@withContext null
		var name = ""
		var brand = ""
		var gtin = ""
		for (m in Regex("(?is)<script[^>]+application/ld\\+json[^>]*>(.*?)</script>").findAll(html)) {
			fun walk(e: JsonElement?) {
				when (e) {
					is JsonArray -> e.forEach(::walk)
					is JsonObject -> {
						val type = e["@type"].str + e["@type"].list.joinToString { it.str }
						if (type.contains("Product")) {
							if (name.isEmpty()) name = e["name"].str
							if (brand.isEmpty()) brand = e["brand"]["name"].str.ifEmpty { e["brand"].str }
							if (gtin.isEmpty()) gtin = listOf("gtin13", "gtin", "gtin12", "gtin8", "ean").map { e[it].str }.firstOrNull { it.isNotBlank() }.orEmpty()
						}
						e["@graph"]?.let(::walk)
					}
					else -> {}
				}
			}
			walk(parseJson(m.groupValues[1].trim()))
		}
		if (gtin.isNotEmpty()) barcode(gtin)?.takeIf { it.ings.isNotEmpty() }?.let { return@withContext it.copy(name = it.name.ifEmpty { name }, brand = it.brand.ifEmpty { brand }) }
		if (name.isEmpty()) name = Regex("(?is)<meta[^>]+property=\"og:title\"[^>]+content=\"([^\"]+)\"").find(html)?.groupValues?.get(1).orEmpty()
		val text = html.replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ").replace(Regex("<[^>]+>"), "\n").replace("&amp;", "&").replace("&nbsp;", " ")
		val section = Regex("(?i)(ingredients|inci|inhaltsstoffe)\\s*:?\\s*\\n*\\s*([^\\n]{30,3000})").find(text)?.groupValues?.get(2).orEmpty()
		val ings = if (section.count { it == ',' } >= 3) Inci.parse(section) else emptyList()
		Found(name = htmlText(name), brand = htmlText(brand), barcode = gtin, ings = ings)
	}

	companion object {
		const val AGENT = "pshell-skin/1"
		const val OBF = "https://world.openbeautyfacts.org/api/v2/product/"
		val BASES = listOf(OBF, "https://world.openproductsfacts.org/api/v2/product/", "https://world.openfoodfacts.org/api/v2/product/")
		const val FIELDS = "code,product_name,brands,quantity,ingredients_text,ingredients_text_en,ingredients_text_de,categories_tags"

		private fun htmlText(s: String) = s.replace("&amp;", "&").replace("&#39;", "'").replace("&quot;", "\"").trim()

		fun category(tags: List<String>): String {
			val t = tags.joinToString(" ")
			return when {
				Regex("sun|spf").containsMatchIn(t) -> "spf"
				Regex("hair|shampoo|conditioner").containsMatchIn(t) -> "hair"
				Regex("body|shower|bath|hand|feet").containsMatchIn(t) -> "body"
				else -> "face"
			}
		}
	}
}
