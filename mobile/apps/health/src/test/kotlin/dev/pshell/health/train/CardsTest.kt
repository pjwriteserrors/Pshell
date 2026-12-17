package dev.pshell.health.train

import dev.pshell.health.train.TestData.fields
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class CardsTest {
	private val lib = TestData.library
	private val catalog = Catalog.of(lib)

	// Wednesday
	private val today = LocalDate.parse("2026-12-09")
	private val now = today.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() + 7 * 3_600_000L
	private val profile = mapOf(
		"sex" to "male", "born" to "1990", "weight" to 80.0, "height" to 182, "equipment" to listOf("dumbbells:2-24", "bench", "pullup_bar"),
		"goal" to "muscle", "days" to 3, "minutes" to 40,
	)

	private fun trainer(records: Map<String, Fields>, at: Long = now, day: LocalDate = today) = Trainer(lib, records, emptyMap(), day, ZoneOffset.UTC, at, "lu")

	private fun start(): Map<String, Fields> {
		val records = mapOf("profile" to fields(profile))
		return TestData.apply(records, trainer(records).rebuild())
	}

	private fun ms(day: LocalDate, hour: Int = 18) = day.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() + hour * 3_600_000L

	/** A session of one exercise: [sets] sets of [reps] at [kg] against the same target. */
	private fun session(id: String, sets: Int, reps: Int = 10, kg: Double = 0.0, target: Int = reps) = fields(mapOf(
		"exercises" to listOf(mapOf("id" to id, "target" to mapOf("sets" to sets, "reps" to target, "kg" to kg), "sets" to (1..sets).map { mapOf("reps" to reps, "kg" to kg) })),
	))

	private fun album(records: Map<String, Fields>, levels: Levels = Levels(emptyMap()), day: LocalDate = today, excused: Set<String> = emptySet()) =
		Album(catalog, records, levels, day, ZoneOffset.UTC, excused)

	@Test
	fun rarityFollowsTheLevel() {
		assertEquals(Rarity.COMMON, Rarity.ofLevel(1))
		assertEquals(Rarity.COMMON, Rarity.ofLevel(2))
		assertEquals(Rarity.UNCOMMON, Rarity.ofLevel(3))
		assertEquals(Rarity.RARE, Rarity.ofLevel(6))
		assertEquals(Rarity.EPIC, Rarity.ofLevel(7))
		assertEquals(Rarity.LEGENDARY, Rarity.ofLevel(10))
		// the hand-made ladders give the level: push-ups L3, diamond push-ups L10
		assertEquals(Rarity.UNCOMMON, catalog["Pushups"]!!.rarity)
		assertEquals(Rarity.LEGENDARY, catalog["Push-Ups_-_Close_Triceps_Position"]!!.rarity)
		assertEquals("Diamond push-ups", catalog["Push-Ups_-_Close_Triceps_Position"]!!.name)
		// Mythic only for achievements
		assertTrue(catalog.cards.filter { it.rarity == Rarity.MYTHIC }.all { it.kind == CardKind.ACHIEVEMENT })
		assertTrue(catalog.cards.any { it.id == "a:streak_52" && it.rarity == Rarity.MYTHIC })
		// every variant is a card, stretching and cardio are not
		assertTrue(catalog.cards.count { it.kind == CardKind.EXERCISE } > 700)
		// stretching only in its own sets (docs/health-stretching.md), cardio never
		val mobility = Catalog.MOBILITY.flatMap { it.third.map { m -> m.first } }.toSet()
		assertTrue(catalog.cards.none { it.exercise?.category == "cardio" || it.exercise?.category == "stretching" && it.id !in mobility })
		assertTrue(catalog.sets.any { it.key == "neck" } && catalog.cards.any { it.id == "a:posture_wall" && it.rarity == Rarity.MYTHIC })
		assertEquals(catalog.cards.size, catalog.cards.map { it.number }.toSet().size)
	}

	@Test
	fun aCardIsEarnedByTheFirstCleanSetAndWaitsForItsReveal() {
		var records = start()
		val day = trainer(records).plan!!.split.values.first()
		val (puts, _) = trainer(records).finish(now, TestData.session(day))
		val cards = puts.first { it.id == "cards" }.fields
		for (e in day.exercises) {
			val entry = cards[e.id] as Map<*, *>
			assertEquals("done", entry["how"])
			assertEquals(false, entry["seen"])
		}
		assertTrue("a:first_session" in cards)
		records = TestData.apply(records, puts)
		val t = trainer(records)
		assertEquals(cards.size, t.album.pending.size)
		records = TestData.apply(records, t.seen(t.album.pending.map { it.id }))
		val after = trainer(records)
		assertTrue(after.album.pending.isEmpty())
		assertTrue(day.exercises.all { after.album.has(it.id) })
		// a second session earns nothing again
		val (again, _) = after.finish(now + 86_400_000L, TestData.session(day))
		assertTrue(again.none { it.id == "cards" })
	}

	@Test
	fun setsBelowTheTargetEarnNoCard() {
		val records = start()
		val day = trainer(records).plan!!.split.values.first()
		val (puts, _) = trainer(records).finish(now, TestData.session(day, clean = false))
		val cards = puts.firstOrNull { it.id == "cards" }?.fields.orEmpty()
		assertTrue(day.exercises.none { it.id in cards })
		assertTrue("a:first_session" in cards)
	}

	@Test
	fun cardsOffWritesNoCards() {
		val records = TestData.apply(start(), listOf(Put(TRAINING, "profile", mapOf("features" to mapOf("cards" to false)))))
		val day = trainer(records).plan!!.split.values.first()
		val (puts, _) = trainer(records).finish(now, TestData.session(day))
		assertTrue(puts.none { it.id == "cards" })
	}

	@Test
	fun sessionsFromBeforeCountWithoutAReveal() {
		val records = mapOf("ses:${ms(today.minusDays(20))}" to session("Pushups", 3))
		val a = album(records)
		assertTrue(a.has("Pushups"))
		assertTrue(a.pending.isEmpty())
		assertTrue(a.has("a:first_session"))
	}

	@Test
	fun framesAfter10_50_100CleanSets() {
		fun frame(sets: Int, clean: Boolean = true) = album(mapOf("ses:${ms(today)}" to session("Pushups", sets, if (clean) 10 else 6, target = 10))).frame("Pushups")
		assertNull(frame(9))
		assertEquals(Frame.BRONZE, frame(10))
		assertEquals(Frame.SILVER, frame(50))
		assertEquals(Frame.GOLD, frame(100))
		assertNull(frame(100, clean = false))
		assertEquals(Frame.GOLD, Frame.next(60))
	}

	@Test
	fun foilAfterARecord() {
		val first = mapOf("ses:${ms(today.minusDays(7))}" to session("Dumbbell_Bench_Press", 3, 10, 20.0))
		assertFalse(album(first).foil("Dumbbell_Bench_Press"))
		val second = first + ("ses:${ms(today)}" to session("Dumbbell_Bench_Press", 3, 10, 22.0))
		val a = album(second)
		assertTrue(a.foil("Dumbbell_Bench_Press"))
		assertTrue(a.has("a:first_record"))
	}

	@Test
	fun aFullSetGivesTheBonusCard() {
		val set = catalog.sets.first { it.key == "push_ups" }
		assertEquals(5, set.members.size)
		val four = set.members.dropLast(1).associateWith { Owned(it, now, "unlock", true).fields() }
		var records = mapOf("cards" to fields(four))
		var a = album(records)
		assertEquals(4, a.progress(set))
		assertFalse(a.has(set.bonus))
		records = mapOf("cards" to fields(four + (set.members.last() to Owned(set.members.last(), now, "unlock", true).fields())))
		a = album(records)
		assertTrue(a.has(set.bonus))
		val bonus = catalog[set.bonus]!!
		assertEquals(CardKind.SET, bonus.kind)
		assertEquals(Rarity.LEGENDARY, bonus.rarity)
	}

	@Test
	fun spendingAnUnlock() {
		var records = start()
		records = TestData.apply(records, listOf(Put(TRAINING, "levels", mapOf("unlocks" to 2))))
		val t = trainer(records)
		val options = t.unlockOptions()
		assertEquals(Group.entries.size, options.size)
		assertTrue(options.none { t.album.has(it.id) })
		val pick = options.first { it.group == Group.CHEST }
		val puts = t.spend(pick.id)
		assertEquals(1L, (puts.first { it.id == "levels" }.fields["unlocks"] as Number).toLong())
		records = TestData.apply(records, puts)
		val after = trainer(records)
		assertEquals(1, after.levels.unlocks)
		assertTrue(after.album.has(pick.id))
		assertTrue(after.album.unlocked(pick.id))
		assertEquals(listOf(pick.id), after.album.pending.map { it.id })
		assertNotEquals(pick.id, after.unlockOptions().first { it.group == Group.CHEST }.id)
		// owned already, or none ready: nothing
		assertTrue(after.spend(pick.id).isEmpty())
		records = TestData.apply(records, listOf(Put(TRAINING, "levels", mapOf("unlocks" to 0))))
		assertTrue(trainer(records).spend(after.unlockOptions().first().id).isEmpty())
	}

	@Test
	fun theSundayBooster() {
		var records = start()
		val t0 = trainer(records)
		val monday = today.minusDays(9) // 2026-11-30
		assertEquals("2026-11-30", monday.toString())
		// a week without sessions earns none
		assertTrue(t0.boosters().isEmpty())
		val day = t0.plan!!.split.values.first()
		records = TestData.apply(records, listOf(Put(TRAINING, "ses:${ms(monday)}", TestData.session(day)), Put(TRAINING, "ses:${ms(monday.plusDays(2))}", TestData.session(day))))
		val t = trainer(records)
		// earned, and its Sunday (Dec 6) has come; this week's (Sunday Dec 13) has not
		assertEquals(listOf(monday), t.boosters())
		val cards = t.album.booster(monday)
		assertEquals(3, cards.size)
		assertEquals(3, cards.toSet().size)
		assertTrue(cards.none { t.album.has(it.id) })
		assertTrue(cards[2].rarity >= Rarity.UNCOMMON)
		// the same on every device
		assertEquals(cards, trainer(records).album.booster(monday))
		val (opened, puts) = t.openBooster(monday)
		assertEquals(cards, opened)
		records = TestData.apply(records, puts)
		val after = trainer(records)
		assertTrue(after.boosters().isEmpty())
		assertTrue(cards.all { after.album.has(it.id) && it in after.album.pending })
		assertTrue(after.openBooster(monday).second.isEmpty())
	}

	@Test
	fun streakInWeeksPausedWhenExcused() {
		val days = setOf("2026-11-10", "2026-11-17", "2026-11-25", "2026-12-02")
		// this week not yet trained: it does not break the streak
		assertEquals(4, Streak.current(days, emptySet(), today))
		assertEquals(5, Streak.current(days + "2026-12-08", emptySet(), today))
		// a week off breaks it, unless ill or a headache excused it
		val gap = setOf("2026-11-10", "2026-11-25", "2026-12-02")
		assertEquals(2, Streak.current(gap, emptySet(), today))
		assertEquals(3, Streak.current(gap, setOf("2026-11-18"), today))
		assertEquals(4, Streak.best(days, emptySet(), today))
		val year = (0L until 52L).map { LocalDate.parse("2025-12-10").plusWeeks(it).toString() }.toSet()
		val a = album(year.associate { "ses:${ms(LocalDate.parse(it))}" to session("Pushups", 1) })
		assertEquals(52, a.stats.bestStreak)
		assertTrue(a.has("a:streak_52"))
	}

	@Test
	fun achievementsFromTheSessions() {
		val pull = mapOf("ses:${ms(today)}" to session("Pullups", 1, 5))
		assertTrue(album(pull).has("a:first_pullup"))
		assertFalse(album(mapOf("ses:${ms(today)}" to session("Band_Assisted_Pull-Up", 1, 5))).has("a:first_pullup"))
		val many = (0 until 10).associate { "ses:${ms(today.minusDays(it.toLong()))}" to session("Pushups", 5, 20) }
		val a = album(many)
		assertEquals(1000, a.stats.pushUps)
		assertTrue(a.has("a:pushups_1000"))
		assertTrue(a.has("a:sessions_10"))
		assertFalse(a.has("a:sessions_50"))
	}

	@Test
	fun theWeekInReview() {
		var records = start()
		val day = trainer(records).plan!!.split.values.first()
		val monday = LocalDate.parse("2026-12-07")
		records = TestData.apply(records, listOf(
			Put(TRAINING, "ses:${ms(monday.minusDays(7))}", TestData.session(day)),
			Put(TRAINING, "ses:${ms(monday)}", TestData.session(day) + mapOf("end" to ms(monday) + 40 * 60_000L)),
		))
		val w = trainer(records).week()
		assertEquals(monday, w.monday)
		assertEquals(1, w.sessions)
		// the plan starts on Wednesday
		assertEquals(2, w.planned)
		assertEquals(40, w.minutes)
		assertEquals(0, w.change)
	}

	@Test
	fun picturesDifferWithinEveryLadder() {
		for (ladder in Ladders.CORE) {
			val ids = ladder.rungs.map { it.id }.distinct().mapNotNull { lib[it] }
			val signatures = ids.map { Moves.signature(it) }
			assertEquals("${ladder.key}: ${ids.map { it.id }}", ids.size, signatures.toSet().size)
		}
		val all = catalog.cards.mapNotNull { it.exercise }
		val distinct = all.map { Moves.signature(it) }.toSet().size
		assertTrue("$distinct distinct of ${all.size}", distinct > all.size * 0.6)
		// the main movements have their own pose
		assertEquals(Move.PUSHUP, Moves.of(lib["Pushups"]!!))
		assertEquals(Move.PULLUP, Moves.of(lib["Pullups"]!!))
		assertEquals(Move.BENCH_PRESS, Moves.of(lib["Barbell_Bench_Press_-_Medium_Grip"]!!))
		assertEquals(Move.SQUAT, Moves.of(lib["Bodyweight_Squat"]!!))
		assertEquals(Move.HINGE, Moves.of(lib["Barbell_Deadlift"]!!))
	}

	@Test
	fun nextWeekCanSkipAProposal() {
		var records = start()
		val t = trainer(records)
		val plan = t.plan!!
		val (wd, day) = plan.split.entries.first()
		// two clean sessions of the same day: the optimizer raises its exercises
		var d = today.minusDays(14)
		while (weekday(d) != wd) d = d.plusDays(1)
		records = TestData.apply(records, listOf(Put(TRAINING, "ses:${ms(d)}", TestData.session(day)), Put(TRAINING, "ses:${ms(d.plusDays(7))}", TestData.session(day))))
		val (review, _) = trainer(records).nextWeek()
		val steps = review.added.filter { it.key.startsWith("progress:") }
		assertTrue(steps.size >= 2)
		val skip = steps.first()
		val puts = trainer(records).accept(review, setOf(skip.id))
		records = TestData.apply(records, puts)
		assertEquals("true", records[skip.id]!!["undone"].toString())
		val next = trainer(records).plan!!
		val skipped = skip.key.removePrefix("progress:")
		assertEquals(plan.split.values.flatMap { it.exercises }.first { it.id == skipped }, next.split.values.flatMap { it.exercises }.first { it.id == skipped })
		assertTrue(next.version > plan.version)
		assertTrue(records["plan"]!!["why"].str.isNotEmpty())
	}
}
