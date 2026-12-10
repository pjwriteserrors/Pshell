package dev.pshell.health.train

import dev.pshell.health.data.json
import kotlinx.serialization.json.JsonObject
import java.io.File

object TestData {
	val library: Library by lazy { Library.parse(File("src/main/assets/exercises.json").readText()) }

	fun fields(map: Map<String, Any?>): Fields = json(map) as JsonObject

	/** Applies puts of one collection to a record map the way Records.put merges fields. */
	fun apply(records: Map<String, Fields>, puts: List<Put>, col: String = TRAINING): Map<String, Fields> {
		val out = records.toMutableMap()
		for (p in puts.filter { it.col == col }) {
			val old = out[p.id] ?: JsonObject(emptyMap())
			out[p.id] = JsonObject(old + fields(p.fields))
		}
		return out
	}

	/** A session with every set at its target. */
	fun session(plan: PlanDay, clean: Boolean = true): Map<String, Any?> = mapOf(
		"day" to "plan",
		"exercises" to plan.exercises.map { e ->
			mapOf("id" to e.id, "target" to mapOf("sets" to e.sets, "reps" to e.reps, "kg" to e.kg),
				"sets" to (1..e.sets).map { mapOf("reps" to if (clean) e.reps else e.reps - 3, "kg" to e.kg) })
		},
		"source" to "plan",
	)
}
