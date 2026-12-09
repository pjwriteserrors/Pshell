package dev.pshell.rhymes.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * The dictionary the build made (dict.gradle.kts), the engine on it, and what the
 * Python engine answered (scripts/rhymes/make_fixtures.py), read into the Kotlin types.
 */
object Fixtures {
	val dict: File = File(System.getProperty("rhymes.dict") ?: "build/generated/rhymes/assets/rhymes/dict.bin")

	val ph: Phonetics by lazy { Phonetics.load(dict) }

	val json: JsonObject by lazy {
		val text = Fixtures::class.java.getResourceAsStream("/rhymes-fixtures.json")!!.bufferedReader().readText()
		Json.parseToJsonElement(text).jsonObject
	}

	val extras: List<String> by lazy { json["extras"]!!.jsonArray.map { it.jsonPrimitive.content } }

	val own: List<OwnLine> by lazy {
		json["own"]!!.jsonArray.map { OwnLine(it.jsonObject.string("text"), it.jsonObject.string("song")) }
	}

	val engine: Engine by lazy { Engine(ph).apply { build(extras) } }

	val learned: Engine by lazy { Engine(ph).apply { build(extras); learn(own) } }

	fun JsonObject.string(key: String): String = this[key]!!.jsonPrimitive.content

	fun JsonObject.int(key: String): Int = this[key]!!.jsonPrimitive.int

	fun strings(e: JsonElement): List<String> = e.jsonArray.map { it.jsonPrimitive.content }

	fun found(e: JsonElement): Found {
		val o = e.jsonObject
		return Found(
			o.int("syllables"),
			o["known"]!!.jsonPrimitive.boolean,
			o["vowels"]?.let(::strings) ?: emptyList(),
			o["groups"]!!.jsonArray.map { g ->
				Group(g.jsonObject.string("kind"), g.jsonObject["items"]!!.jsonArray.map { i ->
					val item = i.jsonObject
					Item(item.string("text"), item.int("syllables"), item["song"]?.jsonPrimitive?.content)
				})
			},
		)
	}

	fun around(e: JsonElement): Around {
		val o = e.jsonObject
		return Around(
			strings(o["words"]!!),
			o["splits"]!!.jsonArray.map { split ->
				split.jsonArray.map { p -> Piece(p.jsonObject.int("from"), p.jsonObject.int("to"), p.jsonObject.string("text")) }
			},
			(o["spans"] as JsonArray?).orEmpty().map { s -> Span(s.jsonObject.int("from"), s.jsonObject.int("to"), found(s)) },
		)
	}

	/** The Python analysis, its offsets (code points) turned into UTF-16 indexes. */
	fun analysis(e: JsonElement): Analysis {
		val o = e.jsonObject
		return Analysis(
			o["lines"]!!.jsonArray.map { l ->
				val line = l.jsonObject
				val t = line.string("t")
				fun utf16(points: Int) = t.offsetByCodePoints(0, points)
				LineInfo(
					t,
					line.int("syl"),
					line.string("stress"),
					line.string("scheme"),
					line["words"]!!.jsonArray.map { w ->
						val word = w.jsonObject
						WordInfo(
							utf16(word.int("s")),
							utf16(word.int("e")),
							word.int("n"),
							word["g"]?.jsonPrimitive?.int,
							word["m"]?.jsonPrimitive?.content,
							word["r"]?.jsonPrimitive?.int,
							word["u"] != null,
						)
					},
					line["self"] != null,
				)
			},
			o["sections"]!!.jsonArray.map { s ->
				val section = s.jsonObject
				Section(section.int("line"), section.string("name"), section.string("kind"), section["ref"]?.jsonPrimitive?.content?.toIntOrNull())
			},
			o.int("groups"),
		)
	}
}
