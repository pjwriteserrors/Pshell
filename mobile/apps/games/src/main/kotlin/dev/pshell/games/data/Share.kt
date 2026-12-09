package dev.pshell.games.data

import java.net.URLDecoder

/**
 * A store page shared to the app (or pasted) as a wish for pcore
 * (`POST /api/games/wishes {store, key, title, url}`): Steam's app id,
 * GOG's and Epic's page names. The title from what was shared with it (the
 * page's title, without the store's words), else from the address.
 */
object Share {
	data class WishRequest(val store: String, val key: String, val title: String, val url: String)

	private val URL = Regex("""https?://\S+""")
	private val STEAM = Regex("""^https?://store\.steampowered\.com/app/(\d+)(?:/([^/?#]*))?""", RegexOption.IGNORE_CASE)
	private val STEAM_SHORT = Regex("""^https?://s\.team/a/(\d+)""", RegexOption.IGNORE_CASE)
	private val GOG = Regex("""^https?://(?:www\.)?gog\.com/(?:[a-z]{2}(?:-[a-z]{2})?/)?game/([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
	private val EPIC = Regex("""^https?://store\.epicgames\.com/(?:[a-z]{2}(?:-[A-Za-z]{2})?/)?(?:p|product)/([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
	private val NOISE = listOf(
		Regex("""^Save \d+% on """, RegexOption.IGNORE_CASE),
		Regex(""" on Steam$""", RegexOption.IGNORE_CASE),
		Regex("""\s*[|–-]\s*(GOG\.com|Download and Buy Today - Epic Games Store|Epic Games Store)$""", RegexOption.IGNORE_CASE),
		Regex("""^Buy """, RegexOption.IGNORE_CASE),
	)

	/** The first store page in [text]; [subject] the shared page's title. */
	fun parse(text: String, subject: String = ""): WishRequest? {
		val url = URL.findAll(text).map { it.value.trimEnd('.', ',', ')', '"', '\'') }.firstNotNullOfOrNull { candidate ->
			val match = STEAM.find(candidate) ?: STEAM_SHORT.find(candidate) ?: GOG.find(candidate) ?: EPIC.find(candidate)
			match?.let { candidate to it }
		} ?: return null
		val (address, match) = url
		val store = when {
			address.contains("steampowered") || address.contains("s.team") -> "steam"
			address.contains("gog.com") -> "gog"
			else -> "epic"
		}
		val key = match.groupValues[1]
		val slug = match.groupValues.getOrNull(2)?.takeIf { store == "steam" && it.isNotEmpty() } ?: if (store == "steam") "" else key
		val title = clean(subject).ifEmpty { clean(text.replace(address, "")) }.ifEmpty { fromSlug(slug) }.ifEmpty { "App $key" }
		val canonical = when (store) {
			"steam" -> "https://store.steampowered.com/app/$key/"
			"gog" -> "https://www.gog.com/game/$key"
			else -> "https://store.epicgames.com/p/$key"
		}
		return WishRequest(store, key, title.take(160), canonical)
	}

	fun clean(text: String): String {
		var out = text.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
		if (URL.containsMatchIn(out)) return ""
		for (noise in NOISE) out = noise.replace(out, "")
		return out.trim()
	}

	fun fromSlug(slug: String): String = runCatching { URLDecoder.decode(slug, "UTF-8") }.getOrDefault(slug)
		.replace('_', ' ').replace('-', ' ').trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
		.joinToString(" ") { word -> word.replaceFirstChar { it.uppercase() } }
}
