package dev.pshell.health.train

import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import java.time.LocalDate
import java.time.ZoneId

/**
 * What the Train tab calls. Reads the records of `training` (user) and `food`
 * (household) as `Records.all()` gives them and answers with the records to
 * write ([Put]: `records(col).put(id, fields)`); it keeps no state of its own,
 * so make a new one after the records changed.
 */
class Trainer(
	val library: Library,
	private val training: Map<String, Fields>,
	private val food: Map<String, Fields> = emptyMap(),
	val today: LocalDate = LocalDate.now(),
	private val zone: ZoneId = ZoneId.systemDefault(),
	private val now: Long = System.currentTimeMillis(),
	private val by: String = "",
) {
	/** the measurements (`measure:`), whose latest weight, height and body fat the profile takes */
	val body: Body = Body(training)
	val profile: Profile = Profile.of(training["profile"]).let { p ->
		p.copy(weight = body.current("weight") ?: p.weight, height = body.current("height") ?: p.height, bodyfat = body.current("bodyfat") ?: p.bodyfat)
	}
	val plan: Plan? = Plan.of(training["plan"], library)
	val levels: Levels = training["levels"]?.let { Levels.of(it) } ?: Leveling.start(profile)
	/** Today's needs: with today's session (done or planned), or a rest day. */
	val targets: Targets get() = targetsOn(today)

	/** A day's needs: the session's burn on a training day (the recorded one's kcal when there is one), nothing on a rest day. */
	fun targetsOn(day: LocalDate): Targets = Targets.of(profile, day, burn(day))

	/** kcal of training on a day: recorded sessions' kcal, else the plan's session estimated; 0 for a rest day. */
	fun burn(day: LocalDate): Double {
		val done = sessionsOn(day)
		if (done.isNotEmpty()) {
			val weight = profile.weight ?: 75.0
			return done.sumOf { (start, s) ->
				s["kcal"].num ?: Energy.session(weight, (((s["end"].num?.toLong() ?: start) - start) / 60_000).toInt().coerceIn(10, 150))
			}
		}
		val planned = if (day == today) today().takeIf { !it.rest }?.minutes else plan?.day(day)?.minutes
		return planned?.let { Energy.session(profile.weight ?: 75.0, it) } ?: 0.0
	}

	/** The sessions started on a day: (start ms, fields). */
	fun sessionsOn(day: LocalDate): List<Pair<Long, Fields>> = sessions.mapNotNull { (id, s) ->
		val start = id.removePrefix("ses:").toLongOrNull() ?: return@mapNotNull null
		if (java.time.Instant.ofEpochMilli(start).atZone(zone).toLocalDate() == day) start to s else null
	}
	val changes: List<Change> = Change.all(training)
	val feelings: List<Feeling> = Feeling.all(training)
	val sessions: Map<String, Fields> = training.filterKeys { it.startsWith("ses:") }
	val feeling: Feeling? get() = training["fb:$today"]?.let { Feeling.of(today.toString(), it) }

	private fun put(id: String, fields: Map<String, Any?>) = Put(TRAINING, id, fields)

	// ---- plan

	/** First start, or the profile changed (goal, equipment, days, limits): a new block now. */
	fun rebuild(why: String = "New plan"): List<Put> {
		val version = (plan?.version ?: 0) + 1
		val next = PlanEngine.build(profile, levels, library, today, version, why, plan)
		val out = mutableListOf(put("plan", next.fields()))
		if (training["levels"] == null) out += put("levels", levels.copy(settled = today.minusDays(1).toString()).fields())
		if (plan != null) out += put("chg:$now", Change("chg:$now", "rebuild", "New plan", why, "block", null, before = plan.fields()).fields())
		return out
	}

	/** One exercise of today as the session shows it: the default variant for the level, the easier ones a tap away. */
	data class Item(val exercise: PlanExercise, val name: String, val variants: Variants?)

	/** Today: the plan day after the block changes, today's feedback and the cycle; `reasons` say what changed it. */
	data class Today(val name: String, val items: List<Item>, val minutes: Int, val rest: Boolean, val reasons: List<String>, val warmup: Boolean, val decision: Decision?)

	fun today(): Today {
		val planned = plan?.day(today)
		val reasons = ArrayList<String>()
		var effect = Optimizer.effect(changes, today)
		changes.filter { it.kind == "block" && it.activeOn(today) && !it.effect.fields().isEmpty() }.forEach { reasons += "${it.what} · ${it.why}" }
		val fb = feeling
		val decision = fb?.decision
		if (decision != null && decision.change == "today" && !fb.kept) {
			effect += decision.effect
			reasons += decision.what
		} else if (decision != null && decision.effect.warmup) effect += Effect(warmup = true)
		val cycle = profile.cycle?.takeIf { profile.features.cycle && profile.sex == "female" }
		if (cycle != null && cycle.dayOf(today) <= 3) {
			effect += Effect(volume = 0.9)
			reasons += "Cycle day ${cycle.dayOf(today)}: a bit lighter"
		}
		val day = FeedbackRules.apply(planned, effect, plan, library)
		if (day == null) return Today(if (effect.rest) "Rest" else "Rest day", emptyList(), 0, true, reasons, false, decision)
		val items = day.exercises.map { e -> item(e) }
		val shown = PlanDay(day.name, items.map { it.exercise })
		return Today(day.name, items, shown.minutes, false, reasons, effect.warmup, decision)
	}

	private fun item(e: PlanExercise): Item {
		val ladder = e.ladder?.let(Ladders::byKey) ?: Ladders.ladderOf(e.id)
		val group = e.group ?: library[e.id]?.group
		val variants = if (ladder != null && group != null && profile.features.levels)
			Ladders.variants(ladder, levels.level(ladder.group), library, profile.have, profile.limits) else null
		var chosen = e
		val current = ladder?.rungs?.firstOrNull { it.id == e.id }
		if (variants != null && current != null && variants.default.level > current.level) chosen = swapTo(e, variants.default.id, ladder.group)
		return Item(chosen, name(chosen.id, ladder), variants)
	}

	private fun name(id: String, ladder: Ladder?): String =
		ladder?.rungs?.firstOrNull { it.id == id }?.label ?: library[id]?.name ?: id

	/** The same slot with another variant (the user picked an easier one, or the level made a harder one the default). */
	fun swapTo(e: PlanExercise, id: String, group: Group? = null): PlanExercise {
		val next = library[id] ?: return e
		val old = library[e.id]
		val kg = if (old != null && old.equipment == next.equipment) e.kg else StartWeights.kg(next, profile, levels.level(group ?: next.group ?: Group.CORE))
		return e.copy(id = id, kg = kg, hold = next.static, reps = if (next.static && !e.hold) 30 else if (!next.static && e.hold) 10 else e.reps)
	}

	// ---- feedback

	/** "How do you feel?": the decision and the records (fb, and a chg when it changes the block). */
	fun feel(tags: Set<String>, muscles: Set<String>, vitals: Vitals, headaches: Set<String> = emptySet()): Pair<Decision, List<Put>> {
		val history = feelings.filter { it.day != today.toString() }
		val decision = FeedbackRules.decide(tags, muscles, vitals, history, plan, today, headaches)
		val out = mutableListOf(put("fb:$today", Feeling(today.toString(), tags, muscles, decision).fields()))
		if (decision.change == "block") {
			out += put("chg:$now", Change("chg:$now", "fb:$today", decision.what, decision.why, "block", today.plusDays(14).toString(), effect = decision.effect).fields())
		} else if (decision.change == "today") {
			out += put("chg:$now", Change("chg:$now", "fb:$today", decision.what, decision.why, "today", today.toString(), effect = decision.effect, day = today.toString()).fields())
		}
		return decision to out
	}

	/** "Keep my plan anyway". */
	fun keepAnyway(): List<Put> {
		val out = mutableListOf(put("fb:$today", mapOf("kept" to true)))
		changes.filter { it.key == "fb:$today" && !it.undone }.forEach { out += put(it.id, mapOf("undone" to true)) }
		return out
	}

	// ---- sessions and levels

	/** A finished session (`ses:<start ms>` fields): the session, the levels with its points, and what leveled up. */
	fun finish(start: Long, session: Map<String, Any?>): Pair<List<Put>, List<LevelEvent>> {
		val fields = dev.pshell.health.data.json(session) as Fields
		val out = mutableListOf(put("ses:$start", session))
		var next = levels
		var events = emptyList<LevelEvent>()
		if (profile.features.levels) {
			val (l, e) = Leveling.award(levels, fields, library, today.toString())
			next = l
			events = e
			out += put("levels", next.fields())
		}
		if (profile.features.cards) {
			val after = Album(Catalog.of(library), training + ("ses:$start" to fields), next, today, zone, excused())
			out += album.earned(after, now, "done")
		}
		return out to events
	}

	// ---- collection cards

	val catalog: Catalog get() = Catalog.of(library)

	/** The collection as the records stand (docs/health-app.md "Collection cards"). */
	val album: Album by lazy { Album(catalog, training, levels, today, zone, excused()) }

	/** Revealed: no longer waiting. */
	fun seen(ids: Collection<String>): List<Put> = album.seen(ids)

	fun unlockOptions(): List<Card> = album.unlockOptions(profile)

	/** One unlock ready spent on a card. */
	fun spend(id: String): List<Put> = album.spend(id, training, now)

	fun boosters(): List<LocalDate> = album.boosters(plan)

	fun openBooster(monday: LocalDate): Pair<List<Card>, List<Put>> = album.openBooster(monday, training, now)

	/** Weeks in a row now; [extra] days trained elsewhere (the watch's workouts), [headaches] excuse a week too. */
	fun streak(extra: Set<String> = emptySet(), headaches: Set<String> = emptySet()): Int =
		Streak.current(album.trainedDays + extra, excused(headaches), today)

	// ---- the week in review

	data class Week(
		val monday: LocalDate,
		val sessions: Int,
		val planned: Int,
		val minutes: Int,
		val volume: Double,
		val before: Double,
		val records: Int,
	) {
		/** volume against the week before, in % (null without the week before) */
		val change: Int? get() = if (before > 0) Math.round((volume - before) / before * 100).toInt() else null
	}

	/** The week of [day] (Monday to Sunday): sessions against the plan, time, volume against the week before, records. */
	fun week(day: LocalDate = today): Week {
		val monday = day.minusDays((day.dayOfWeek.value - 1).toLong())
		fun inWeek(m: LocalDate) = sessions.mapNotNull { (id, s) ->
			val start = id.removePrefix("ses:").toLongOrNull() ?: return@mapNotNull null
			val d = java.time.Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
			if (!d.isBefore(m) && d.isBefore(m.plusDays(7))) start to s else null
		}
		val now = inWeek(monday)
		val minutes = now.sumOf { (start, s) -> (((s["end"].num?.toLong() ?: start) - start) / 60_000).toInt().coerceAtLeast(0) }
		val planStart = plan?.start?.let(::date)
		val planned = (0L until 7L).map { monday.plusDays(it) }.count { d -> plan?.day(d) != null && (planStart == null || !d.isBefore(planStart)) }
		val records = album.records.values.sumOf { days -> days.count { !it.isBefore(monday) && it.isBefore(monday.plusDays(7)) } }
		return Week(monday, album.sessionsIn(monday), planned, minutes, volume(now.map { it.second }), volume(inWeek(monday.minusWeeks(1)).map { it.second }), records)
	}

	/** kg × reps of the sets; a set without weight counts as about two thirds of the body weight. */
	fun volume(list: List<Fields>): Double {
		val body = (profile.weight ?: 75.0) * 0.65
		return list.sumOf { s ->
			s["exercises"].list.sumOf { e -> e["sets"].list.sumOf { set -> val kg = set["kg"].dbl(); set["reps"].int() * (if (kg > 0) kg else body) } }
		}
	}

	/** What changes next week: the optimizer's look now (not written) and the changes of the last seven days. */
	fun nextWeek(days: Map<String, DayFacts> = emptyMap(), headaches: Set<String> = emptySet()): Pair<Review, List<Change>> {
		val review = Optimizer.review(input(days, headaches))
		val since = now - 7 * 86_400_000L
		val recent = changes.filter { c ->
			(c.id.removePrefix("chg:").toLongOrNull() ?: 0) >= since && !c.undone && c.ended == null && c.kind == "block" && c.what.isNotEmpty()
		}.sortedBy { it.id }
		return review to recent
	}

	/** "Looks good": the reviewed changes but the skipped ones (those rest like an undone change). */
	fun accept(review: Review, skip: Set<String>): List<Put> {
		val out = ArrayList<Put>()
		val kept = review.added.filter { it.id !in skip }
		review.added.filter { it.id in skip }.forEach { out += put(it.id, it.copy(undone = true).fields()) }
		kept.forEach { out += put(it.id, it.fields()) }
		review.ended.forEach { (id, day) -> out += put(id, mapOf("ended" to day)) }
		val plan = plan ?: return out
		if (review.added.any { it.key == "block" }) {
			if (kept.any { it.key == "block" }) review.plan?.let { out += put("plan", it.fields()) }
		} else {
			val keys = kept.map { it.key }.toSet()
			val steps = Progression.steps(plan, sessions, library, profile).filter { "progress:${it.id}" in keys }
			if (steps.isNotEmpty()) out += put("plan", Progression.apply(plan, steps).copy(version = plan.version + 1).fields())
		}
		return out
	}

	/** Days excused from losing levels: ill or headache days, rest decided by feedback. */
	fun excused(headaches: Set<String> = emptySet()): Set<String> =
		feelings.filter { f -> Tags.ILL in f.tags || Tags.HEADACHE in f.tags || f.decision?.effect?.rest == true }.map { it.day }.toSet() + headaches

	/** Counts skipped plan days since the last time (call once a day, e.g. when the tab opens). */
	fun settle(headaches: Set<String> = emptySet()): Pair<List<Put>, List<LevelEvent>> {
		if (levels.settled == today.minusDays(1).toString()) return emptyList<Put>() to emptyList()
		val trained = Leveling.trainedDays(sessions, library, zone)
		val (next, events) = Leveling.settle(levels, plan, trained, excused(headaches), today, profile.features.loseLevels)
		return listOf(put("levels", next.fields())) to events
	}

	fun weekPoints(): Int = Leveling.weekPoints(sessions, library, today, zone)

	fun sessionsBack(group: Group): Int? =
		Leveling.sessionsBack(levels, group, sessions.toList().sortedBy { it.first }.map { it.second }, library)

	// ---- optimizer

	/**
	 * The weekly (or daily) look at everything: `days` has the watch's or the
	 * entered sleep, HRV and resting HR; food comes from the `ate:` records.
	 */
	private fun input(days: Map<String, DayFacts>, headaches: Set<String>): Optimizer.Input {
		val eaten = Food.days(training, zone)
		val merged = (days.keys + eaten.keys).associateWith { d ->
			val base = days[d] ?: DayFacts(d)
			val e = eaten[d]
			base.copy(kcal = base.kcal ?: e?.first, protein = base.protein ?: e?.second)
		}
		return Optimizer.Input(
			today, profile, plan, levels, library, changes, feelings, merged, sessions, Leveling.trainedDays(sessions, library, zone), headaches, now,
		)
	}

	/** The optimizer's rules as they stand (Fuel's week shows them). */
	fun ruleStates(days: Map<String, DayFacts> = emptyMap(), headaches: Set<String> = emptySet()): List<Optimizer.RuleState> =
		Optimizer.states(input(days, headaches))

	fun review(days: Map<String, DayFacts> = emptyMap(), headaches: Set<String> = emptySet()): Pair<Review, List<Put>> {
		val input = input(days, headaches)
		val review = Optimizer.review(input)
		val out = ArrayList<Put>()
		review.added.forEach { out += put(it.id, it.fields()) }
		review.ended.forEach { (id, day) -> out += put(id, mapOf("ended" to day)) }
		review.plan?.let { out += put("plan", it.fields()) }
		return review to out
	}

	/** Undo a change: marked undone; one that replaced the plan brings the old plan back. */
	fun undo(id: String): List<Put> {
		val change = changes.firstOrNull { it.id == id } ?: return emptyList()
		val out = mutableListOf(put(id, mapOf("undone" to true)))
		val before = change.before
		if (before != null) {
			val version = (plan?.version ?: 0) + 1
			out += put("plan", before + mapOf("version" to version))
		}
		if (change.key == "fb:$today") out += put("fb:$today", mapOf("kept" to true))
		return out
	}

	// ---- food

	fun totals(day: LocalDate = today): Totals = Food.totals(training, day, zone)

	fun ingredients(): List<Ingredient> = food.filterKeys { it.startsWith("ing:") }.map { (id, o) -> Ingredient.of(id, o) }

	fun dishes(): List<Dish> = food.filterKeys { it.startsWith("dish:") }.map { (id, o) -> Dish.of(id, o) }

	fun findFood(text: String): List<Pair<String, Fields>> = Food.search(food, training, text)

	fun saveIngredient(i: Ingredient): Put = Put(FOOD, i.id, i.copy(by = i.by.ifEmpty { by }).fields())

	fun saveDish(name: String, parts: List<DishPart>, servings: Double, portions: List<Portion> = emptyList(), id: String? = null): Put {
		val dish = Food.dish(name, parts, servings, food, portions, by, "built", id)
		return Put(FOOD, dish.id, dish.fields())
	}

	fun eat(ingredient: Ingredient, grams: Double? = null, pieces: Double? = null, at: Long = now): Put = put("ate:$at", Food.eat(ingredient, grams, pieces))

	fun eat(dish: Dish, portion: Portion? = null, servings: Double = 1.0, at: Long = now): Put = put("ate:$at", Food.eat(dish, portion, servings))

	fun eat(name: String, nutrients: Map<String, Double>, grams: Double? = null, at: Long = now): Put = put("ate:$at", Food.eat(name, nutrients, grams))

	/** A Claude result of an `aq:` request saved as a dish of the household. */
	fun dishFromResult(result: Fields, from: String): Put? {
		val name = result["name"].str.ifEmpty { return null }
		val parts = result["ingredients"].list.map { DishPart("", it["name"].str, it["grams"].dbl()) }
		val nutrients = Nutrients.clean(result["nutrients"].numbers())
		val dish = Dish("dish:${java.util.UUID.randomUUID()}", name, parts, 1.0, Portion.list(result["portions"]), nutrients, from, by)
		return Put(FOOD, dish.id, dish.fields())
	}
}
