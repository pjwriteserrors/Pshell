package dev.pshell.words.data

import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class Language(val code: String, val label: String, val name: String)

/** The launcher's languages (core/services/Translator.qml): the same list, names and codes. */
object Languages {
	val all = listOf(
		Language("auto", "Auto", "Auto"),
		Language("de", "DE", "German"),
		Language("en", "EN", "English"),
		Language("fr", "FR", "French"),
		Language("es", "ES", "Spanish"),
		Language("it", "IT", "Italian"),
		Language("pt", "PT", "Portuguese"),
		Language("nl", "NL", "Dutch"),
		Language("pl", "PL", "Polish"),
		Language("tr", "TR", "Turkish"),
		Language("ru", "RU", "Russian"),
		Language("ja", "JA", "Japanese"),
		Language("zh", "ZH", "Chinese"),
	)
	private val extra = mapOf(
		"ar" to "Arabic", "cs" to "Czech", "da" to "Danish", "el" to "Greek", "fi" to "Finnish", "hu" to "Hungarian",
		"ko" to "Korean", "no" to "Norwegian", "ro" to "Romanian", "sv" to "Swedish", "uk" to "Ukrainian", "hr" to "Croatian",
		"sk" to "Slovak", "sl" to "Slovenian", "bg" to "Bulgarian", "id" to "Indonesian", "hi" to "Hindi", "vi" to "Vietnamese",
		"th" to "Thai", "he" to "Hebrew", "iw" to "Hebrew", "la" to "Latin", "ca" to "Catalan", "et" to "Estonian", "lt" to "Lithuanian", "lv" to "Latvian",
	)

	fun base(code: String) = code.lowercase().split('-', '_').first()

	fun name(code: String): String {
		val value = base(code)
		if (value.isEmpty()) return ""
		return tr(all.firstOrNull { it.code == value }?.name ?: extra[value] ?: value.uppercase())
	}

	/** "EN", "DE" */
	fun label(code: String) = base(code).uppercase()
}

/** What came back: the text, the language it was taken as, where it went, who translated. */
data class Translation(val input: String, val text: String, val source: String, val target: String, val provider: String)

/**
 * Text translation as the launcher's >t (core/services/Translator.qml):
 * Google's dict-chrome-ex endpoint first, MyMemory as fallback. "auto"
 * translates German to English and everything else to German: to German
 * first and, when the detected source already is German, again to English.
 * [fetch] answers a URL's body, null when it failed (tests give their own).
 */
class Translator(private val fetch: suspend (String) -> String?) {
	suspend fun translate(text: String, source: String = "auto", target: String = "auto"): Translation? {
		val value = text.trim()
		if (value.isEmpty()) return null
		val explicit = target != "auto" && target.isNotEmpty()
		val from = if (source.isEmpty()) "auto" else source
		// a known German source goes to English at once
		val first = when {
			explicit -> target
			Languages.base(from) == "de" -> "en"
			else -> "de"
		}
		val done = once(value, from, first) ?: return null
		if (!explicit && first == "de" && Languages.base(done.source) == "de") return once(value, from, "en") ?: done
		return done
	}

	private suspend fun once(text: String, source: String, target: String): Translation? {
		parseGoogle(fetch(googleUrl(text, source, target)))?.let { (out, detected) ->
			return Translation(text, out, Languages.base(detected.ifEmpty { if (source == "auto") "" else source }), target, "Google")
		}
		parseMyMemory(fetch(myMemoryUrl(text, source, target)))?.let { (out, detected) ->
			return Translation(text, out, Languages.base(detected.ifEmpty { if (source == "auto") "" else source }), target, "MyMemory")
		}
		return null
	}

	/** a word's other translations (Google's dictionary part): "Fernweh, Wanderlust" */
	suspend fun alternatives(word: String, target: String): List<String> {
		val raw = fetch(googleUrl(word.trim(), "auto", target, dictionary = true)) ?: return emptyList()
		return parseAlternatives(raw)
	}

	companion object {
		private fun enc(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

		fun googleUrl(text: String, source: String, target: String, dictionary: Boolean = false) =
			"https://translate.googleapis.com/translate_a/single?client=dict-chrome-ex&sl=${enc(source.ifEmpty { "auto" })}&tl=${enc(target)}&dt=t" +
				(if (dictionary) "&dt=bd" else "") + "&q=${enc(text)}"

		fun myMemoryUrl(text: String, source: String, target: String) =
			"https://api.mymemory.translated.net/get?q=${enc(text)}&langpair=${if (source == "auto" || source.isEmpty()) "Autodetect" else enc(source)}|${enc(target)}"

		/** [["Das Treffen …","The meeting …",…],…],null,"en",… → ("Das Treffen …", "en") */
		fun parseGoogle(raw: String?): Pair<String, String>? {
			val data = parseJson(raw ?: return null) as? JsonArray ?: return null
			val segments = data.getOrNull(0) as? JsonArray ?: return null
			val text = segments.joinToString("") { segment -> ((segment as? JsonArray)?.getOrNull(0) as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty() }
			if (text.isEmpty()) return null
			return text to (data.getOrNull(2) as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
		}

		fun parseMyMemory(raw: String?): Pair<String, String>? {
			val data = parseJson(raw ?: return null)
			val text = data["responseData"]["translatedText"].str
			if (text.isEmpty() || data["responseStatus"].long != 200L) return null
			return text to data["responseData"]["detectedLanguage"].str
		}

		/** the first word class's terms of `dt=bd`, at most three */
		fun parseAlternatives(raw: String): List<String> {
			val data = parseJson(raw) as? JsonArray ?: return emptyList()
			val first = ((data.getOrNull(1) as? JsonArray)?.getOrNull(0) as? JsonArray) ?: return listOfNotNull(parseGoogle(raw)?.first)
			return (first.getOrNull(1) as? JsonArray)?.map { it.str }?.filter { it.isNotEmpty() }?.distinct()?.take(3)
				?: listOfNotNull(parseGoogle(raw)?.first)
		}

		fun http(): Translator {
			val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
			return Translator { url ->
				withContext(Dispatchers.IO) {
					try {
						client.newCall(Request.Builder().url(url).header("User-Agent", "pshell-words/1.0").build()).execute().use { response ->
							if (response.isSuccessful) response.body.string() else null
						}
					} catch (error: IOException) {
						null
					}
				}
			}
		}
	}
}

/** The direction to show for the last translation: "EN → DE" */
fun direction(source: String, target: String): String =
	if (source.isEmpty()) tr("Auto → %s", Languages.label(target)) else "${Languages.label(source)} → ${Languages.label(target)}"

