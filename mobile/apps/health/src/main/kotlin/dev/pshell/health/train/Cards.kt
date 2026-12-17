package dev.pshell.health.train

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.Lang
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.str
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

/** How rare a card is: by the variant's level (Common L1–2 … Legendary L9–10); Mythic only for achievements. */
enum class Rarity(val key: String, private val englishLabel: String, private val englishShort: String, val levels: IntRange?) {
	COMMON("common", "Common", "Common", 1..2),
	UNCOMMON("uncommon", "Uncommon", "Uncomm.", 3..4),
	RARE("rare", "Rare", "Rare", 5..6),
	EPIC("epic", "Epic", "Epic", 7..8),
	LEGENDARY("legendary", "Legendary", "Legend.", 9..10),
	MYTHIC("mythic", "Mythic", "Mythic", null);

	val label: String get() = tr(englishLabel)
	val short: String get() = tr(englishShort)

	fun up(): Rarity = entries[(ordinal + 1).coerceAtMost(LEGENDARY.ordinal)]

	companion object {
		fun ofLevel(level: Int): Rarity = entries.firstOrNull { it.levels?.contains(level) == true } ?: if (level < 1) COMMON else LEGENDARY
	}
}

/** The frame a card gets from its clean sets. */
enum class Frame(private val english: String, val sets: Int) {
	BRONZE("Bronze", 10),
	SILVER("Silver", 50),
	GOLD("Gold", 100);

	val label: String get() = tr(english)

	companion object {
		fun of(sets: Int): Frame? = entries.lastOrNull { sets >= it.sets }

		fun next(sets: Int): Frame? = entries.firstOrNull { sets < it.sets }
	}
}

enum class CardKind { EXERCISE, ACHIEVEMENT, SET }

/** A card of the collection: an exercise variant, an achievement (`a:<key>`) or a set's bonus card (`set:<ladder>`). */
data class Card(
	val id: String,
	val number: Int,
	val kind: CardKind,
	val name: String,
	val group: Group?,
	val level: Int,
	val rarity: Rarity,
	val exercise: Exercise? = null,
	val icon: String? = null,
	val about: String = "",
) {
	val numberText: String get() = "#" + number.toString().padStart(3, '0')
}

/** The cards of a hand-made ladder: owning all of them gives the bonus card. */
data class CardSet(val key: String, val name: String, val group: Group, val members: List<String>, val bonus: String)

/** What achievements look at. */
data class Stats(
	val sessions: Int, val bestStreak: Int, val pushUps: Int, val pullUp: Boolean, val records: Int, val total: Int,
	/** posture checks and stretching (docs/health-stretching.md) */
	val wallBest: Double? = null, val hipsFree: Boolean = false, val stretchWeeks: Int = 0,
)

data class Achievement(val key: String, val name: String, val about: String, val rarity: Rarity, val icon: String, val met: (Stats) -> Boolean)

/** A card in the `cards` record: when, how (done|unlock|booster|set|achievement), whether it was revealed. */
data class Owned(val id: String, val at: Long, val how: String, val seen: Boolean) {
	fun fields(): Map<String, Any?> = mapOf("at" to at, "how" to how, "seen" to seen)
}

/** Every card there is, from the library (stretching and cardio are not cards). */
class Catalog private constructor(val library: Library) {
	/** the texts are made in the language in use; another language builds the catalog again */
	private val lang = Lang.code
	val cards: List<Card>
	val byId: Map<String, Card>
	val sets: List<CardSet>

	init {
		val rungLevel = HashMap<String, Int>()
		val rungLabel = HashMap<String, String>()
		for (ladder in Ladders.CORE) for (rung in ladder.rungs) {
			rungLevel.putIfAbsent(rung.id, rung.level)
			rung.english?.let { rungLabel.putIfAbsent(rung.id, it) }
		}
		val out = ArrayList<Card>()
		for (e in library.exercises) {
			if (e.category == "stretching" || e.category == "cardio") continue
			val group = e.group ?: continue
			val level = rungLevel[e.id] ?: Ladders.levelOf(e)
			out += Card(e.id, out.size + 1, CardKind.EXERCISE, rungLabel[e.id]?.let { tr(it) } ?: e.name, group, level, Rarity.ofLevel(level), e)
		}
		val exercises = out.associateBy { it.id }
		val sets = ArrayList<CardSet>()
		for (ladder in Ladders.CORE) {
			val members = ladder.rungs.map { it.id }.distinct().filter { it in exercises }
			if (members.size < 3) continue
			val bonus = "set:${ladder.key}"
			val top = members.maxOf { exercises.getValue(it).rarity.ordinal }
			sets += CardSet(ladder.key, tr("%s set", ladder.name), ladder.group, members, bonus)
			out += Card(bonus, out.size + 1, CardKind.SET, tr("%s master", ladder.name), ladder.group, members.maxOf { exercises.getValue(it).level },
				Rarity.entries[top].up(), icon = "cards", about = tr("%s set complete", ladder.name))
		}
		// stretching and posture: their own sets (docs/health-stretching.md "Cards")
		for ((key, name, members) in MOBILITY) {
			val ids = ArrayList<String>()
			for ((id, rarity) in members) {
				val e = library[id] ?: continue
				if (id !in exercises && out.none { it.id == id }) out += Card(id, out.size + 1, CardKind.EXERCISE, e.name, e.group ?: Group.CORE, rarity.ordinal * 2 + 1, rarity, e)
				ids += id
			}
			if (ids.size < 3) continue
			val group = library[ids.first()]?.group ?: Group.CORE
			sets += CardSet(key, tr(name), group, ids, "set:$key")
			out += Card("set:$key", out.size + 1, CardKind.SET, tr("%s master", tr(name)), group, 9, Rarity.LEGENDARY, icon = "yoga", about = tr("%s set complete", tr(name)))
		}
		for (a in ACHIEVEMENTS) out += Card("a:${a.key}", out.size + 1, CardKind.ACHIEVEMENT, tr(a.name), null, 0, a.rarity, icon = a.icon, about = tr(a.about))
		cards = out
		byId = out.associateBy { it.id }
		this.sets = sets
	}

	operator fun get(id: String): Card? = byId[id]

	fun forGroup(group: Group): List<Card> = cards.filter { it.group == group }

	val achievements: List<Card> get() = cards.filter { it.kind == CardKind.ACHIEVEMENT }

	fun setsOf(id: String): List<CardSet> = sets.filter { id in it.members }

	companion object {
		@Volatile private var last: Catalog? = null

		fun of(library: Library): Catalog = last?.takeIf { it.library === library && it.lang == Lang.code } ?: Catalog(library).also { last = it }

		/** the stretching and posture sets: key, name, members with their rarity */
		val MOBILITY: List<Triple<String, String, List<Pair<String, Rarity>>>> = listOf(
			Triple("neck", "Straight neck", listOf("PS_Chin_Tuck" to Rarity.COMMON, "PS_Chin_Tuck_Head_Lift" to Rarity.UNCOMMON, "PS_Wall_Slide" to Rarity.UNCOMMON, "PS_Prone_YTW" to Rarity.RARE, "Face_Pull" to Rarity.UNCOMMON)),
			Triple("pelvis", "Neutral pelvis", listOf("PS_Posterior_Pelvic_Tilt" to Rarity.COMMON, "Dead_Bug" to Rarity.COMMON, "PS_Bird_Dog" to Rarity.UNCOMMON, "Butt_Lift_Bridge" to Rarity.COMMON, "Barbell_Hip_Thrust" to Rarity.RARE, "PS_RKC_Plank" to Rarity.EPIC)),
			Triple("hips", "Open hips", listOf("PS_Hip_Flexor_Glute" to Rarity.COMMON, "PS_Couch_Stretch" to Rarity.RARE, "PS_Pigeon" to Rarity.UNCOMMON, "Seated_Floor_Hamstring_Stretch" to Rarity.COMMON, "Childs_Pose" to Rarity.COMMON)),
			Triple("chest", "Open chest", listOf("PS_Doorway_Chest_Stretch" to Rarity.COMMON, "PS_Lat_Stretch" to Rarity.COMMON, "Triceps_Stretch" to Rarity.COMMON, "PS_Cross_Body_Shoulder" to Rarity.COMMON, "PS_Open_Book" to Rarity.UNCOMMON)),
			Triple("warm", "Warm-up", listOf("Arm_Circles" to Rarity.COMMON, "Cat_Stretch" to Rarity.COMMON, "Band_Pull_Apart" to Rarity.COMMON, "PS_Leg_Swings" to Rarity.COMMON, "Standing_Hip_Circles" to Rarity.COMMON)),
		)

		val ACHIEVEMENTS: List<Achievement> = listOf(
			Achievement("posture_wall", "Head to the wall", "Back of the head 3 cm or less from the wall", Rarity.MYTHIC, "human_male_height") { (it.wallBest ?: 99.0) <= 3.0 },
			Achievement("posture_hips", "Free hips", "The hip flexors pass the Thomas test", Rarity.LEGENDARY, "yoga") { it.hipsFree },
			Achievement("stretch_week", "Stretch week", "The weekly stretching goal reached", Rarity.EPIC, "calendar_check") { it.stretchWeeks >= 1 },
			Achievement("first_session", "First workout", "The first session", Rarity.COMMON, "flag_checkered") { it.sessions >= 1 },
			Achievement("sessions_10", "10 workouts", "10 sessions", Rarity.UNCOMMON, "dumbbell") { it.sessions >= 10 },
			Achievement("sessions_50", "50 workouts", "50 sessions", Rarity.RARE, "dumbbell") { it.sessions >= 50 },
			Achievement("sessions_100", "100 workouts", "100 sessions", Rarity.EPIC, "weight_lifter") { it.sessions >= 100 },
			Achievement("sessions_250", "250 workouts", "250 sessions", Rarity.LEGENDARY, "weight_lifter") { it.sessions >= 250 },
			Achievement("streak_4", "4 weeks in a row", "Trained 4 weeks in a row", Rarity.UNCOMMON, "fire") { it.bestStreak >= 4 },
			Achievement("streak_12", "12 weeks in a row", "Trained 12 weeks in a row", Rarity.RARE, "fire") { it.bestStreak >= 12 },
			Achievement("streak_26", "26 weeks in a row", "Trained half a year without a break", Rarity.LEGENDARY, "fire") { it.bestStreak >= 26 },
			Achievement("streak_52", "52 weeks in a row", "Trained a whole year without a break", Rarity.MYTHIC, "trophy") { it.bestStreak >= 52 },
			Achievement("first_pullup", "First pull-up", "A clean pull-up or chin-up", Rarity.RARE, "arm_flex") { it.pullUp },
			Achievement("pushups_100", "100 push-ups", "100 push-ups in all", Rarity.UNCOMMON, "numeric_10_box") { it.pushUps >= 100 },
			Achievement("pushups_1000", "1000 push-ups", "1000 push-ups in all", Rarity.EPIC, "medal_outline") { it.pushUps >= 1000 },
			Achievement("pushups_10000", "10 000 push-ups", "10 000 push-ups in all", Rarity.MYTHIC, "crown") { it.pushUps >= 10_000 },
			Achievement("first_record", "First record", "A personal record", Rarity.UNCOMMON, "trophy_outline") { it.records >= 1 },
			Achievement("records_25", "25 records", "25 personal records", Rarity.EPIC, "trophy_outline") { it.records >= 25 },
			Achievement("level_10", "Total level 10", "Total level 10", Rarity.RARE, "stairs_up") { it.total >= 10 },
			Achievement("level_30", "Total level 30", "Total level 30", Rarity.EPIC, "stairs_up") { it.total >= 30 },
			Achievement("level_60", "Total level 60", "Total level 60", Rarity.LEGENDARY, "crown_outline") { it.total >= 60 },
		)

		private val PULL_UP = Regex("pull-?ups?\\b|chin-?ups?\\b|pullups")
		private val NOT_PULL_UP = Regex("band assisted|scapular|assisted|negative|lat pull|kipping")
		private val PUSH_UP = Regex("push-?ups?\\b|pushups")
		private val NOT_PUSH_UP = Regex("handstand|plus")

		fun isPullUp(e: Exercise): Boolean = e.name.lowercase().let { PULL_UP.containsMatchIn(it) && !NOT_PULL_UP.containsMatchIn(it) }

		fun isPushUp(e: Exercise): Boolean = e.name.lowercase().let { PUSH_UP.containsMatchIn(it) && !NOT_PUSH_UP.containsMatchIn(it) }
	}
}

/** Weeks in a row with a session; an excused week (ill, headache) pauses the streak instead of breaking it. */
object Streak {
	private fun monday(day: LocalDate): LocalDate = day.minusDays((day.dayOfWeek.value - 1).toLong())

	private fun weeks(days: Set<String>): Set<LocalDate> = days.mapNotNull(::date).map(::monday).toSet()

	/** The streak now: the running week counts once trained, and does not break it before it is over. */
	fun current(trained: Set<String>, excused: Set<String>, today: LocalDate): Int {
		val done = weeks(trained)
		val paused = weeks(excused)
		val first = done.minOrNull() ?: return 0
		var week = monday(today)
		var n = 0
		if (week in done) n++
		week = week.minusWeeks(1)
		while (!week.isBefore(first)) {
			when {
				week in done -> n++
				week in paused -> Unit
				else -> return n
			}
			week = week.minusWeeks(1)
		}
		return n
	}

	/** The longest streak there ever was. */
	fun best(trained: Set<String>, excused: Set<String>, today: LocalDate): Int {
		val done = weeks(trained)
		val paused = weeks(excused)
		var week = done.minOrNull() ?: return 0
		val end = monday(today)
		var run = 0
		var best = 0
		while (!week.isAfter(end)) {
			when {
				week in done -> run++
				week in paused || week == end -> Unit
				else -> run = 0
			}
			best = maxOf(best, run)
			week = week.plusWeeks(1)
		}
		return best
	}
}

/**
 * The collection over the `training` records: what is owned (the `cards`
 * record, and what the sessions show: an exercise's first clean set, an
 * achievement met, a set complete), frames from clean sets, foil after a
 * record, pending reveals and the Sunday boosters (`cards` fields `b:<monday>`).
 */
class Album(
	val catalog: Catalog,
	training: Map<String, Fields>,
	val levels: Levels,
	private val today: LocalDate,
	private val zone: ZoneId = ZoneId.systemDefault(),
	excused: Set<String> = emptySet(),
) {
	private val record: Fields = training["cards"].obj()

	/** what the `cards` record holds */
	val stored: Map<String, Owned> = record.filterKeys { !it.startsWith("b:") }.mapNotNull { (id, v) ->
		val o = v.obj()
		if (id !in catalog.byId) null else id to Owned(id, o["at"].long, o["how"].str, o["seen"].flag(true))
	}.toMap()

	/** opened boosters: monday → card ids */
	val opened: Map<String, List<String>> = record.filterKeys { it.startsWith("b:") }.map { (k, v) -> k.removePrefix("b:") to v.obj()["cards"].strings() }.toMap()

	private val sessions: List<Pair<Long, Fields>> = training.filterKeys { it.startsWith("ses:") }
		.mapNotNull { (id, s) -> id.removePrefix("ses:").toLongOrNull()?.let { it to s } }.sortedBy { it.first }

	/** clean sets per exercise */
	val clean: Map<String, Int>

	/** the start of the session with an exercise's first clean set */
	val firstClean: Map<String, Long>

	/** the days with a record, per exercise */
	val records: Map<String, List<LocalDate>>

	val trainedDays: Set<String>

	val stats: Stats

	val owned: Set<String>

	init {
		val clean = HashMap<String, Int>()
		val first = HashMap<String, Long>()
		val best = HashMap<String, Pair<Double, Int>>()
		val records = HashMap<String, MutableList<LocalDate>>()
		val days = HashSet<String>()
		var pushUps = 0
		var pullUp = false
		var count = 0
		for ((start, s) in sessions) {
			val day = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
			var any = false
			for (entry in s["stretch"].list) {
				if (entry["phase"].str == "ramp") continue
				val id = entry["id"].str
				val n = entry["sets"].list.count { it["reps"].int() > 0 }
				if (n == 0 || id !in catalog.byId) continue
				clean.merge(id, n, Int::plus)
				first.putIfAbsent(id, start)
			}
			for (entry in s["exercises"].list) {
				val id = entry["id"].str
				val exercise = catalog.library[id]
				val target = Target.of(entry["target"])
				val sets = entry["sets"].list.map { it.obj() }.filter { it["reps"].int() > 0 }
				if (sets.isEmpty()) continue
				any = true
				val n = sets.count { Leveling.clean(it, target) }
				if (n > 0) {
					clean.merge(id, n, Int::plus)
					first.putIfAbsent(id, start)
					if (exercise != null && Catalog.isPullUp(exercise)) pullUp = true
				}
				if (exercise != null && Catalog.isPushUp(exercise)) pushUps += sets.sumOf { it["reps"].int() }
				val top = sets.map { it["kg"].dbl() to it["reps"].int() }.maxWithOrNull(compareBy({ it.first }, { it.second })) ?: continue
				val old = best[id]
				if (old == null) best[id] = top
				else if (top.first > old.first || top.first == old.first && top.second > old.second) {
					best[id] = top
					records.getOrPut(id) { ArrayList() } += day
				}
			}
			if (any) {
				days += day.toString()
				count++
			}
		}
		this.clean = clean
		this.firstClean = first
		this.records = records
		this.trainedDays = days
		val checks = Posture.checks(training)
		val goal = Profile.of(training["profile"]).stretchGoal
		val stretchWeeks = sessions.groupBy { (start, _) -> Stretch.monday(Instant.ofEpochMilli(start).atZone(zone).toLocalDate()) }.count { (monday, _) ->
			Stretch.week(training.filterKeys { it.startsWith("ses:") }, catalog.library, monday, zone).minutes >= goal
		}
		stats = Stats(
			count, Streak.best(days, excused, today), pushUps, pullUp, records.values.sumOf { it.size }, levels.total,
			checks.minOfOrNull { it.wall }, checks.lastOrNull()?.hipsFree == true, stretchWeeks,
		)
		val base = HashSet<String>(stored.keys)
		first.keys.filter { it in catalog.byId }.forEach { base += it }
		Catalog.ACHIEVEMENTS.filter { it.met(stats) }.forEach { base += "a:${it.key}" }
		catalog.sets.filter { set -> set.members.all { it in base } }.forEach { base += it.bonus }
		owned = base
	}

	fun has(id: String): Boolean = id in owned

	fun sets(id: String): Int = clean[id] ?: 0

	fun frame(id: String): Frame? = Frame.of(sets(id))

	fun foil(id: String): Boolean = records[id].orEmpty().isNotEmpty()

	/** unlocked with an unlock (the variant can be chosen before its level) */
	fun unlocked(id: String): Boolean = stored[id]?.how == "unlock"

	/** earned, not revealed yet, oldest first */
	val pending: List<Card> get() = stored.values.filter { !it.seen }.sortedWith(compareBy({ it.at }, { catalog[it.id]?.number ?: 0 })).mapNotNull { catalog[it.id] }

	fun count(rarity: Rarity): Pair<Int, Int> {
		val all = catalog.cards.filter { it.rarity == rarity }
		return all.count { has(it.id) } to all.size
	}

	val total: Int get() = catalog.cards.size

	val ownedCount: Int get() = catalog.cards.count { has(it.id) }

	fun progress(set: CardSet): Int = set.members.count { has(it) }

	/** The puts for what [after] owns and this album did not: new cards waiting for their reveal. */
	fun earned(after: Album, at: Long, how: String): List<Put> {
		val new = (after.owned - owned).filter { it !in after.stored }
		if (new.isEmpty()) return emptyList()
		val fields = new.associateWith { id ->
			val h = when {
				id.startsWith("a:") -> "achievement"
				id.startsWith("set:") -> "set"
				else -> how
			}
			Owned(id, at, h, false).fields()
		}
		return listOf(Put(TRAINING, "cards", fields))
	}

	/** Revealed: the full entries again (a field is replaced as a whole when merged). */
	fun seen(ids: Collection<String>): List<Put> {
		val fields = ids.mapNotNull { stored[it] }.filter { !it.seen }.associate { it.id to it.copy(seen = true).fields() }
		return if (fields.isEmpty()) emptyList() else listOf(Put(TRAINING, "cards", fields))
	}

	// ── unlocks ────────────────────────────────────────────────────────────

	/** What an unlock can take: per muscle group the easiest variant not owned yet (the hand-made ladders first). */
	fun unlockOptions(profile: Profile): List<Card> = Group.entries.mapNotNull { g ->
		val lib = catalog.library
		val core = Ladders.CORE.filter { it.group == g }.flatMap { Ladders.usable(it, lib, profile.have, profile.limits) }.sortedBy { it.level }
		val pick = core.firstOrNull { !has(it.id) && catalog[it.id] != null }
			?: Ladders.generated(lib, g).rungs.firstOrNull { r ->
				val e = lib[r.id]
				e != null && !has(r.id) && catalog[r.id] != null && e.fits(profile.have) && Limits.allows(e, profile.limits)
			}
		pick?.let { catalog[it.id] }
	}

	/** Spend one unlock ready on a card: the card (and a set it completes) waits for its reveal. */
	fun spend(id: String, training: Map<String, Fields>, at: Long): List<Put> {
		if (levels.unlocks <= 0 || has(id) || catalog[id] == null) return emptyList()
		val entry = Owned(id, at, "unlock", false)
		val cards = JsonObjects.merge(training["cards"].obj(), mapOf(id to entry.fields()))
		val after = Album(catalog, training + ("cards" to cards), levels, today, zone)
		val bonus = (after.owned - owned - id).associateWith { Owned(it, at, if (it.startsWith("set:")) "set" else "achievement", false).fields() }
		return listOf(
			Put(TRAINING, "levels", mapOf("unlocks" to levels.unlocks - 1)),
			Put(TRAINING, "cards", mapOf(id to entry.fields()) + bonus),
		)
	}

	// ── the Sunday booster ─────────────────────────────────────────────────

	private fun monday(day: LocalDate): LocalDate = day.minusDays((day.dayOfWeek.value - 1).toLong())

	/** Sessions of the week starting on [monday]. */
	fun sessionsIn(monday: LocalDate): Int = sessions.count { (start, s) ->
		val d = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
		!d.isBefore(monday) && d.isBefore(monday.plusDays(7)) && s["exercises"].list.any { e -> e["sets"].list.any { it["reps"].int() > 0 } }
	}

	/** Earned with at least one session and half of the plan's days. */
	fun boosterEarned(monday: LocalDate, plan: Plan?): Boolean {
		val need = maxOf(1, ((plan?.split?.size ?: 1) + 1) / 2)
		return sessionsIn(monday) >= need
	}

	/** The boosters ready: earned weeks of the last four whose Sunday has come, not opened yet (mondays, newest first). */
	fun boosters(plan: Plan?): List<LocalDate> {
		val sunday = today.minusDays((today.dayOfWeek.value % 7).toLong())
		return (0L until 4L).map { monday(sunday).minusWeeks(it) }.filter { it.toString() !in opened && boosterEarned(it, plan) }
	}

	/** Three cards not owned yet, near the levels reached; the same on every device for the same week. */
	fun booster(monday: LocalDate): List<Card> {
		val top = Group.entries.maxOf { levels.level(it) }
		val missing = catalog.cards.filter { it.kind == CardKind.EXERCISE && !has(it.id) }
		val near = missing.filter { it.level <= top + 2 }.ifEmpty { missing }
		if (near.isEmpty()) return emptyList()
		val random = Random(monday.toString().hashCode())
		val weight = mapOf(Rarity.COMMON to 50, Rarity.UNCOMMON to 30, Rarity.RARE to 14, Rarity.EPIC to 5, Rarity.LEGENDARY to 1)
		val out = ArrayList<Card>()
		repeat(3) { slot ->
			val pool = near.filter { it !in out && (slot < 2 || it.rarity >= Rarity.UNCOMMON) }.ifEmpty { near.filter { it !in out } }
			if (pool.isEmpty()) return@repeat
			val sum = pool.sumOf { weight[it.rarity] ?: 1 }
			var roll = random.nextInt(sum)
			out += pool.first { c -> roll -= weight[c.rarity] ?: 1; roll < 0 }
		}
		return out
	}

	/** Open a booster: its cards wait for their reveal, the week is marked opened. */
	fun openBooster(monday: LocalDate, training: Map<String, Fields>, at: Long): Pair<List<Card>, List<Put>> {
		if (monday.toString() in opened) return emptyList<Card>() to emptyList()
		val cards = booster(monday)
		val fields = cards.associate { it.id to Owned(it.id, at, "booster", false).fields() }
		val merged = JsonObjects.merge(training["cards"].obj(), fields)
		val after = Album(catalog, training + ("cards" to merged), levels, today, zone)
		val bonus = (after.owned - owned - cards.map { it.id }.toSet()).associateWith { Owned(it, at, if (it.startsWith("set:")) "set" else "achievement", false).fields() }
		return cards to listOf(Put(TRAINING, "cards", fields + bonus + mapOf("b:$monday" to mapOf("at" to at, "cards" to cards.map { it.id }))))
	}
}

internal object JsonObjects {
	fun merge(old: Fields, add: Map<String, Any?>): Fields =
		kotlinx.serialization.json.JsonObject(old + (dev.pshell.health.data.json(add) as kotlinx.serialization.json.JsonObject))
}

/** The week's review: Sunday 18:00. */
object Sunday {
	val AT: java.time.LocalTime = java.time.LocalTime.of(18, 0)

	/** The next review time after [now]. */
	fun next(now: java.time.LocalDateTime): java.time.LocalDateTime {
		var day = now.toLocalDate()
		while (day.dayOfWeek != java.time.DayOfWeek.SUNDAY || !day.atTime(AT).isAfter(now)) day = day.plusDays(1)
		return day.atTime(AT)
	}
}
