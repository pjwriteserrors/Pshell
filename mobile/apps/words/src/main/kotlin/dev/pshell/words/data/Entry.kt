package dev.pshell.words.data

import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement

data class Sense(val n: String, val text: String, val tags: List<String>, val sub: Boolean)

data class Picture(val url: String, val caption: String, val credit: String, val width: Int, val height: Int)

/** What pcore's `/api/words/lookup` answers (pcore/server/pshell_core/words.py, the launcher's >d). */
data class Entry(
	val word: String,
	val lang: String,
	val langs: List<String>,
	val pos: String,
	val gender: String,
	val syllables: String,
	val ipa: String,
	val audio: String,
	val summary: String,
	val senses: List<Sense>,
	val example: String,
	val synonyms: List<String>,
	val origin: String,
	val url: String,
	val wiki: String,
	val english: String,
	val pictures: List<Picture>,
) {
	/** the first meaning that is not a sub-meaning */
	val gloss: String get() = (senses.firstOrNull { !it.sub } ?: senses.firstOrNull())?.text.orEmpty()

	/** "noun · neuter · Fern·weh · [ˈfɛʁnˌveː]" (syllables only when the word has more than one) */
	val meta: String get() = listOfNotNull(
		Words.pos(pos).takeIf { it.isNotEmpty() },
		Words.gender(gender).takeIf { it.isNotEmpty() },
		syllables.takeIf { it.contains('·') },
		ipa.takeIf { it.isNotEmpty() },
	).joinToString(" · ")

	/** "noun · [ipa]" for the popup */
	val short: String get() = listOfNotNull(Words.pos(pos).takeIf { it.isNotEmpty() }, ipa.takeIf { it.isNotEmpty() }).joinToString(" · ")

	/** where it came from: "de.wiktionary.org · Wikipedia · Commons" */
	val sources: String get() = listOfNotNull(
		Regex("https?://([^/]+)").find(url)?.groupValues?.get(1),
		"Wikipedia".takeIf { wiki.isNotEmpty() || summary.isNotEmpty() },
		"Commons".takeIf { pictures.any { "wikimedia.org" in it.url } },
		"Openverse".takeIf { pictures.any { "openverse" in it.url } },
	).joinToString(" · ")

	companion object {
		fun of(json: JsonElement?): Entry? {
			if (json["type"].str != "entry" || json["word"].str.isEmpty()) return null
			return Entry(
				word = json["word"].str,
				lang = json["lang"].str,
				langs = json["langs"].list.map { it.str },
				pos = json["pos"].str,
				gender = json["gender"].str,
				syllables = json["syllables"].str,
				ipa = json["ipa"].str,
				audio = json["audio"].str,
				summary = json["summary"].str,
				senses = json["senses"].list.map { Sense(it["n"].str, it["text"].str, it["tags"].list.map { tag -> tag.str }.filter { tag -> tag.isNotEmpty() }, it["sub"].bool) }
					.filter { it.text.isNotEmpty() },
				example = json["example"].str,
				synonyms = json["synonyms"].list.map { it.str }.filter { it.isNotEmpty() },
				origin = json["origin"].str,
				url = json["url"].str,
				wiki = json["wiki"].str,
				english = json["english"].str,
				pictures = json["pictures"].list.map { Picture(it["url"].str, it["caption"].str, it["credit"].str, it["width"].long.toInt(), it["height"].long.toInt()) }
					.filter { it.url.startsWith("http") },
			)
		}
	}
}

/** A lookup's outcome. */
sealed interface Lookup {
	data class Found(val entry: Entry) : Lookup
	data object None : Lookup

	/** [code]: offline, signin, netcore, upstream, failed */
	data class Failed(val code: String, val message: String) : Lookup
}

/** Names of the dictionary's languages and of de.wiktionary's word classes, in English. */
object Words {
	val dictionaryLangs = listOf("auto" to "Auto", "de" to "German", "en" to "English")

	private val classes = mapOf(
		"substantiv" to "noun", "verb" to "verb", "adjektiv" to "adjective", "adverb" to "adverb", "eigenname" to "proper noun",
		"pronomen" to "pronoun", "personalpronomen" to "pronoun", "präposition" to "preposition", "konjunktion" to "conjunction",
		"subjunktion" to "conjunction", "interjektion" to "interjection", "numerale" to "numeral", "kardinalzahl" to "numeral",
		"partikel" to "particle", "artikel" to "article", "abkürzung" to "abbreviation", "redewendung" to "idiom",
		"toponym" to "place name", "vorname" to "first name", "nachname" to "surname", "partizip i" to "participle",
		"partizip ii" to "participle", "deklinierte form" to "inflected form", "konjugierte form" to "inflected form",
		"sprichwort" to "proverb", "wortverbindung" to "phrase", "affix" to "affix", "präfix" to "prefix", "suffix" to "suffix",
	)

	/** "Substantiv, Eigenname" → "noun, proper noun"; English classes stay */
	fun pos(value: String): String = value.split(",").map { it.trim() }.filter { it.isNotEmpty() }
		.map { tr(classes[it.lowercase()] ?: it.lowercase()) }.distinct().joinToString(", ")

	fun gender(value: String): String = when (value.lowercase()) {
		"maskulin" -> tr("masculine")
		"feminin" -> tr("feminine")
		"neutrum" -> tr("neuter")
		else -> value
	}
}
