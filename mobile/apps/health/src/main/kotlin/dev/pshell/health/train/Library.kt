package dev.pshell.health.train

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.Lang
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str

/** Our muscle groups; the fine muscles of free-exercise-db stay on the exercise for the anatomy figure. */
enum class Group(val key: String, private val english: String) {
	CHEST("chest", "Chest"),
	BACK("back", "Back"),
	SHOULDERS("shoulders", "Shoulders"),
	BICEPS("biceps", "Biceps"),
	TRICEPS("triceps", "Triceps"),
	FOREARMS("forearms", "Forearms"),
	CORE("core", "Core"),
	GLUTES("glutes", "Glutes"),
	LEGS("legs", "Legs");

	/** the label in running text: lower case in English (German nouns keep their capital) */
	val label: String get() = tr(english)

	val lower: String get() = if (Lang.de) label else label.lowercase()

	companion object {
		fun of(key: String): Group? = entries.firstOrNull { it.key == key }

		/** The group of a fine muscle (free-exercise-db's names). */
		fun ofMuscle(muscle: String): Group? = when (muscle.lowercase()) {
			"chest" -> CHEST
			"lats", "middle back", "lower back", "traps" -> BACK
			"shoulders", "neck" -> SHOULDERS
			"biceps" -> BICEPS
			"triceps" -> TRICEPS
			"forearms" -> FOREARMS
			"abdominals" -> CORE
			"glutes" -> GLUTES
			"quadriceps", "hamstrings", "calves", "adductors", "abductors" -> LEGS
			else -> null
		}
	}
}

/**
 * What can be at home: the profile's `equipment` ids. "dumbbells:24" says the
 * heaviest dumbbell; "gym" has everything.
 */
object Equipment {
	const val DUMBBELLS = "dumbbells"
	const val BENCH = "bench"
	const val PULLUP_BAR = "pullup_bar"
	const val BANDS = "bands"
	const val KETTLEBELL = "kettlebell"
	const val BARBELL = "barbell"
	const val GYM = "gym"
	const val BALL = "ball"
	const val MEDICINE_BALL = "medicine_ball"
	const val FOAM_ROLL = "foam_roll"
	const val DIP_BARS = "dip_bars"

	val ALL = listOf(DUMBBELLS, BENCH, PULLUP_BAR, BANDS, KETTLEBELL, BARBELL, GYM, BALL, MEDICINE_BALL, FOAM_ROLL, DIP_BARS)

	/** The ids without their weights. */
	fun ids(equipment: List<String>): Set<String> = equipment.map { it.substringBefore(':').trim().lowercase() }.toSet()

	/** The heaviest dumbbell (or kettlebell) when the profile says it, e.g. "dumbbells:2-24". */
	fun heaviest(equipment: List<String>, id: String): Double? =
		equipment.firstOrNull { it.substringBefore(':') == id && ':' in it }
			?.substringAfter(':')?.substringAfterLast('-')?.toDoubleOrNull()
}

/** An exercise of free-exercise-db as the bundled asset keeps it (scripts/health/exercises.py). */
data class Exercise(
	val id: String,
	val name: String,
	val category: String,
	val level: String,
	val equipment: String,
	val force: String,
	val mechanic: String,
	val primary: List<String>,
	val secondary: List<String>,
	val how: String,
	/** the form guide's pattern, checked by hand (scripts/health/exercise-forms.tsv) */
	val form: String = "",
) {
	val group: Group? get() = primary.firstNotNullOfOrNull(Group::ofMuscle)
	val groups: Set<Group> get() = (primary + secondary).mapNotNull(Group::ofMuscle).toSet()
	val compound: Boolean get() = mechanic == "compound"
	val static: Boolean get() = force == "static" && category != "stretching"
	val bodyweight: Boolean get() = equipment.isEmpty() || equipment == "body only"
	val strength: Boolean get() = category in setOf("strength", "powerlifting", "olympic weightlifting", "strongman", "plyometrics")

	/** 0 beginner, 1 intermediate, 2 expert */
	val rank: Int get() = when (level) {
		"intermediate" -> 1
		"expert" -> 2
		else -> 0
	}

	/** What it needs beyond the floor, as equipment ids (any one of each set). */
	val needs: List<Set<String>> get() {
		val out = ArrayList<Set<String>>()
		val n = name.lowercase()
		when (equipment) {
			"dumbbell" -> out += setOf(Equipment.DUMBBELLS)
			"kettlebells" -> out += if ("goblet" in n || "swing" in n) setOf(Equipment.KETTLEBELL, Equipment.DUMBBELLS) else setOf(Equipment.KETTLEBELL)
			"barbell", "e-z curl bar" -> out += setOf(Equipment.BARBELL)
			"bands" -> out += setOf(Equipment.BANDS)
			"cable", "machine" -> out += setOf(Equipment.GYM)
			"exercise ball" -> out += setOf(Equipment.BALL)
			"medicine ball" -> out += setOf(Equipment.MEDICINE_BALL)
			"foam roll" -> out += setOf(Equipment.FOAM_ROLL)
			"other" -> if (!OTHER_AT_HOME.containsMatchIn(n)) out += setOf(Equipment.GYM)
		}
		if (BAR.containsMatchIn(n)) out += setOf(Equipment.PULLUP_BAR)
		if ("band assisted" in n) out += setOf(Equipment.BANDS)
		if (DIPS.containsMatchIn(n)) out += setOf(Equipment.DIP_BARS, Equipment.PULLUP_BAR)
		if (equipment in setOf("dumbbell", "barbell") && BENCH.containsMatchIn(n)) out += setOf(Equipment.BENCH)
		return out
	}

	fun fits(have: Set<String>): Boolean = Equipment.GYM in have || needs.all { need -> need.any { it in have } }

	companion object {
		private val BAR = Regex("pull-?ups?\\b|chin-?up|hanging|muscle up|scapular pull")
		private val DIPS = Regex("^(dips|parallel bar dip|weighted bench dip)|^dips -")
		private val BENCH = Regex("bench|incline|decline|preacher|flye|pullover|lying")
		private val OTHER_AT_HOME = Regex("band assisted|farmers walk|towel|inverted row|suspended")
	}
}

/** The bundled exercises (assets/exercises.json). */
class Library(val exercises: List<Exercise>) {
	private val byId = exercises.associateBy { it.id }

	operator fun get(id: String): Exercise? = byId[id]

	fun forGroup(group: Group): List<Exercise> = exercises.filter { it.group == group }

	fun fitting(have: Set<String>): List<Exercise> = exercises.filter { it.fits(have) }

	/** Name search for adding exercises by hand. */
	fun search(text: String, limit: Int = 30): List<Exercise> {
		val words = text.lowercase().split(' ').filter { it.isNotBlank() }
		if (words.isEmpty()) return emptyList()
		return exercises.filter { e -> words.all { it in e.name.lowercase() } }.sortedBy { it.name.length }.take(limit)
	}

	companion object {
		fun parse(text: String): Library = Library(parseJson(text).list.mapNotNull { row ->
			val id = row["id"].str
			if (id.isEmpty()) null
			else Exercise(
				id, row["name"].str, row["category"].str, row["level"].str, row["equipment"].str, row["force"].str, row["mechanic"].str,
				row["primary"].strings(), row["secondary"].strings(), row["how"].str, row["form"].str,
			)
		})
	}
}
