package dev.pshell.skin.data

import dev.pshell.lib.ui.tr
import java.time.LocalDate

/** Two products that should not meet in one slot on one weekday. */
data class Conflict(val slot: Slot, val day: Int, val a: Product, val b: Product)

object Planner {
	/** what a slot holds on [date] (the shower slot only on a shower day); a past day keeps what was ticked then */
	fun scheduled(slot: Slot, date: LocalDate, routine: Routine, products: Map<String, Product>, log: DayLog?, today: LocalDate): List<String> {
		if (slot == Slot.Sh && log?.shower != true) return emptyList()
		val marked = log?.of(slot).orEmpty()
		if (date.isBefore(today) && marked.isNotEmpty()) return marked.keys.filter { it in products }
		val w = date.wd()
		return routine[slot].filter { w in it.days && products[it.p]?.status == Status.Mine }.map { it.p }
	}

	fun conflicts(routine: Routine, products: Map<String, Product>): List<Conflict> {
		val out = ArrayList<Conflict>()
		for (slot in listOf(Slot.Am, Slot.Pm)) for (w in 0..6) {
			val ps = routine[slot].filter { w in it.days }.mapNotNull { products[it.p] }.filter { it.status == Status.Mine }
			val ret = ps.firstOrNull { "retinoid" in it.tags } ?: continue
			ps.firstOrNull { it.id != ret.id && ("exfoliant" in it.tags || "vitc" in it.tags || "bpo" in it.tags) }?.let { out += Conflict(slot, w, ret, it) }
		}
		return out
	}

	/**
	 * The routine rearranged from her own products only (never anything to
	 * buy): vitamin C to the morning, exfoliants on the evenings without the
	 * retinoid, a product she owns that helps one of her concerns but sits in
	 * no slot gets a place, SPF last in the morning.
	 */
	fun suggest(routine: Routine, products: Map<String, Product>, concerns: List<String>): Routine {
		var am = routine[Slot.Am].toMutableList()
		val pm = routine[Slot.Pm].toMutableList()
		val sh = routine[Slot.Sh]
		pm.filter { products[it.p]?.let { p -> "vitc" in p.tags } == true }.forEach { step ->
			pm.remove(step)
			if (am.none { it.p == step.p }) am.add(maxOf(0, am.size - 1), step)
		}
		val retDays = pm.firstOrNull { products[it.p]?.let { p -> "retinoid" in p.tags && p.status == Status.Mine } == true }?.days.orEmpty()
		val free = (0..6).filter { it !in retDays }
		for ((i, step) in pm.withIndex()) {
			val p = products[step.p] ?: continue
			if (p.status != Status.Mine || ("exfoliant" !in p.tags && "bpo" !in p.tags) || retDays.isEmpty()) continue
			val want = minOf(maxOf(1, p.rec), free.size)
			val pick = (0 until want).map { free[(it * free.size) / want] }.toSet()
			pm[i] = step.copy(days = pick)
		}
		val used = (am + pm + sh).map { it.p }.toSet()
		for (p in products.values.filter { it.status == Status.Mine && !it.task && it.id !in used && it.cat != "body" && it.cat != "hair" }) {
			val known = p.ings.mapNotNull(Inci::find)
			if (concerns.none { c -> known.any { c in it.helps } }) continue
			when {
				"vitc" in p.tags || p.cat == "spf" -> am.add(maxOf(0, am.size - 1), Step(p.id))
				"exfoliant" in p.tags -> pm.add(minOf(1, pm.size), Step(p.id, free.take(maxOf(1, p.rec)).toSet().ifEmpty { setOf(0, 3) }))
				"retinoid" in p.tags -> pm.add(minOf(1, pm.size), Step(p.id, if (retDays.isEmpty()) setOf(1, 3, 5) else retDays))
				else -> pm.add(minOf(1, pm.size), Step(p.id))
			}
		}
		am = (am.filter { products[it.p]?.cat != "spf" } + am.filter { products[it.p]?.cat == "spf" }).toMutableList()
		return Routine(mapOf(Slot.Am to am, Slot.Pm to pm, Slot.Sh to sh))
	}

	/** "Retinal: Mon · Thu → Mon · Fri" lines */
	fun changes(old: Routine, new: Routine, products: Map<String, Product>): List<String> {
		val out = ArrayList<String>()
		for (slot in Slot.entries) for (s in new[slot]) {
			val name = products[s.p]?.name ?: continue
			val was = old[slot].firstOrNull { it.p == s.p }
			if (was == null) out += "$name → ${slot.label.lowercase()} · ${daysText(s.days)}"
			else if (was.days != s.days) out += "$name: ${daysText(was.days)} → ${daysText(s.days)}"
		}
		for (slot in Slot.entries) for (s in old[slot]) if (new[slot].none { it.p == s.p }) {
			val to = Slot.entries.firstOrNull { o -> o != slot && new[o].any { it.p == s.p } }
			products[s.p]?.let { out += if (to != null) "${it.name} → ${to.label.lowercase()}" else tr("%s out of %s", it.name, slot.label.lowercase()) }
		}
		return out.distinct()
	}

	fun daysText(days: Set<Int>): String = when {
		days.size == 7 -> tr("every day")
		days.isEmpty() -> tr("no days")
		else -> days.sorted().joinToString(" · ") { DAY_NAMES[it] }
	}

	// ── shower days ───────────────────────────────────────────────────────
	data class ShowerPlan(val per: Int, val auto: Int, val days: Set<LocalDate>, val next: LocalDate?)

	/**
	 * The next 14 days: every choice of shower days is tried and the one
	 * with the most even gaps (from the last shower; too short counts double),
	 * the usual weekdays of the last 8 weeks, every sport day and [per] in
	 * the first week wins. [showered]: the days of the last 56 that had a shower.
	 */
	fun showers(today: LocalDate, showered: Set<LocalDate>, perSetting: Int, sport: Set<Int>): ShowerPlan {
		val h = 14
		val n28 = (1..28).count { today.minusDays(it.toLong()) in showered }
		val auto = (Math.round(n28 / 4.0).toInt()).coerceIn(1, 7)
		val per = if (perSetting in 1..7) perSetting else auto
		val ideal = 7.0 / per
		val count = IntArray(7)
		val hit = IntArray(7)
		for (i in 1..56) {
			val d = today.minusDays(i.toLong())
			count[d.wd()]++
			if (d in showered) hit[d.wd()]++
		}
		val pref = DoubleArray(7) { if (count[it] > 0) hit[it].toDouble() / count[it] else 0.0 }
		var last = -maxOf(1, Math.round(ideal).toInt())
		for (i in 1..60) if (today.minusDays(i.toLong()) in showered) { last = -i; break }
		val todayOn = today in showered
		val wd = IntArray(h) { today.plusDays(it.toLong()).wd() }
		var best = 0
		var bestCost = Double.MAX_VALUE
		for (m in 0 until (1 shl h)) {
			if (todayOn && m and 1 == 0) continue
			var c = 0.0
			var prev = last
			var n7 = 0
			var t = 0
			while (t < h) {
				val on = (m shr t) and 1 == 1
				if (wd[t] in sport && !on) c += 40
				if (on) {
					val g = (t - prev).toDouble()
					c += (g - ideal) * (g - ideal) * (if (g < ideal) 4 else 2) - pref[wd[t]] * 1.2
					prev = t
					if (t < 7) n7++
				}
				if (c >= bestCost) break
				t++
			}
			if (t < h) continue
			if (h - prev > ideal) c += (h - prev - ideal) * (h - prev - ideal) * 2
			c += Math.abs(n7 - per) * 4
			if (c < bestCost) { bestCost = c; best = m }
		}
		val days = (0 until h).filter { (best shr it) and 1 == 1 }.map { today.plusDays(it.toLong()) }.toSet()
		val next = days.sorted().firstOrNull { it.isAfter(today) || (it == today && !todayOn) }
		return ShowerPlan(per, auto, days, next)
	}
}
