package dev.pshell.lib.ui

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The translations of a synced record's texts (its `i18n` field):
 * `{"en": {"<stored text>": "<English>"}, "de": {…}}`. [of] gives a text in
 * the language in use ([Lang.code]), as stored when it has no entry. Only for
 * showing: the stored text is what edits and matching keep using.
 */
class Names(private val map: Map<String, Map<String, String>> = emptyMap()) {
	override fun equals(other: Any?) = other is Names && other.map == map
	override fun hashCode() = map.hashCode()

	fun of(text: String, code: String = Lang.code): String = if (text.isEmpty()) text else map[code]?.get(text)?.takeIf { it.isNotBlank() } ?: text

	/** the entries whose source text is one of [texts], to write into a record that holds just those texts; empty when none */
	fun only(texts: Collection<String>): Map<String, Map<String, String>> {
		val keep = texts.toSet()
		return map.mapValues { (_, table) -> table.filterKeys { it in keep } }.filterValues { it.isNotEmpty() }
	}

	val isEmpty: Boolean get() = map.isEmpty()

	companion object {
		val None = Names()

		/** from the record's `i18n` value; anything else gives [None] */
		fun of(element: JsonElement?): Names {
			val root = element as? JsonObject ?: return None
			val map = root.mapNotNull { (code, entries) ->
				val table = (entries as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { k to it } }?.toMap()
				table?.takeIf { it.isNotEmpty() }?.let { code to it }
			}.toMap()
			return if (map.isEmpty()) None else Names(map)
		}
	}
}
