package dev.pshell.calendar.data

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.tr
import java.time.LocalDate
import java.time.MonthDay

/** A person's birthday as the address book or a gift idea writes it. */
data class Birthday(val month: Int, val day: Int, val year: Int?) {
	/** the day it falls on in [year]: the 29th of February is the 1st of March in other years (like core) */
	fun inYear(year: Int): LocalDate =
		if (month == 2 && day == 29 && !java.time.Year.isLeap(year.toLong())) LocalDate.of(year, 3, 1) else LocalDate.of(year, month, day)

	/** the next one from [today] on (today counts) */
	fun next(today: LocalDate): LocalDate {
		val now = inYear(today.year)
		return if (now.isBefore(today)) inYear(today.year + 1) else now
	}

	/** how old the person turns on [on]; null without a year */
	fun age(on: LocalDate): Int? = year?.let { on.year - it }?.takeIf { it > 0 }

	/** what core takes: "1990-04-12", "--04-12" without a year */
	fun api(): String = if (year != null) "%04d-%02d-%02d".format(year, month, day) else "--%02d-%02d".format(month, day)

	companion object {
		/** "1990-04-12", "--04-12", "--0412", "04-12"; null for anything else */
		fun parse(text: String?): Birthday? {
			val value = text?.trim().orEmpty()
			if (value.isEmpty()) return null
			Regex("^(\\d{4})-?(\\d{2})-?(\\d{2})(?:T.*)?$").find(value)?.let { m ->
				val (y, mo, d) = m.destructured
				return valid(mo.toInt(), d.toInt(), y.toInt().takeIf { it > 1800 })
			}
			Regex("^(?:--)?(\\d{2})-?(\\d{2})$").find(value)?.let { m ->
				val (mo, d) = m.destructured
				return valid(mo.toInt(), d.toInt(), null)
			}
			return null
		}

		private fun valid(month: Int, day: Int, year: Int?): Birthday? =
			runCatching { MonthDay.of(month, day) }.getOrNull()?.let { Birthday(month, day, year) }
	}
}

/** Somebody with a birthday: a contact, or only the name on a gift idea. */
data class Celebrant(val key: String, val name: String, val birthday: Birthday?, val contact: String)

object Birthdays {
	/**
	 * Everyone with a birthday: the contacts, and the people on gift ideas
	 * that are not in the address book (by contact uid, else by name).
	 */
	fun people(contacts: List<Contact>, gifts: List<Watch>): List<Celebrant> {
		val out = LinkedHashMap<String, Celebrant>()
		for (contact in contacts) {
			val birthday = Birthday.parse(contact.birthday) ?: continue
			out["c:" + contact.uid] = Celebrant("c:" + contact.uid, contact.name, birthday, contact.uid)
		}
		val names = out.values.map { it.name.lowercase() }.toMutableSet()
		for (gift in gifts) {
			val person = gift.person ?: continue
			if (person.contact.isNotEmpty() && out.containsKey("c:" + person.contact)) continue
			if (person.name.lowercase() in names) continue
			val birthday = Birthday.parse(person.birthday) ?: continue
			val key = if (person.contact.isNotEmpty()) "c:" + person.contact else "n:" + person.name.lowercase()
			out[key] = Celebrant(key, person.name, birthday, person.contact)
			names += person.name.lowercase()
		}
		return out.values.toList()
	}

	/** the gift ideas for a person (by contact uid, else by name) */
	fun giftsFor(person: Celebrant, gifts: List<Watch>): List<Watch> = gifts.filter { gift ->
		val p = gift.person ?: return@filter false
		(person.contact.isNotEmpty() && p.contact == person.contact) || p.name.equals(person.name, ignoreCase = true)
	}

	/** whole-day entries for every birthday from [from] to [to] (inclusive) */
	fun events(people: List<Celebrant>, from: LocalDate, to: LocalDate): List<Event> {
		val out = ArrayList<Event>()
		for (person in people) {
			val birthday = person.birthday ?: continue
			for (year in from.year..to.year) {
				val day = birthday.inYear(year)
				if (day.isBefore(from) || day.isAfter(to)) continue
				out += Event(
					id = "birthday:${person.key}:$day", source = Source.Birthday, title = if (Lang.de) tr("Birthday of %s", person.name) else possessive(person.name) + " birthday",
					start = day.atStartOfDay(), end = day.plusDays(1).atStartOfDay(), allDay = true, tone = Tone.Birthday,
					readOnly = true, ref = person.key, notes = birthday.age(day)?.let { tr("Turns %d", it) }.orEmpty(),
				)
			}
		}
		return out
	}

	fun possessive(name: String) = if (name.endsWith("s") || name.endsWith("x") || name.endsWith("z")) "$name'" else "$name's"

	/** The people with gift ideas, the next birthday first; those without a day last. */
	fun grouped(gifts: List<Watch>, contacts: List<Contact>, today: LocalDate): List<Pair<Celebrant?, List<Watch>>> {
		val people = people(contacts, gifts)
		val used = HashSet<String>()
		val groups = ArrayList<Pair<Celebrant?, List<Watch>>>()
		for (person in people) {
			val mine = giftsFor(person, gifts).filter { it.id !in used }
			if (mine.isEmpty()) continue
			used += mine.map { it.id }
			groups += person to mine
		}
		groups.sortBy { it.first?.birthday?.next(today) ?: LocalDate.MAX }
		// named without a known birthday, then nobody
		val rest = gifts.filter { it.id !in used }
		for ((name, mine) in rest.groupBy { it.person?.name.orEmpty() }) {
			groups += (if (name.isEmpty()) null else Celebrant("n:" + name.lowercase(), name, null, mine.first().person?.contact.orEmpty())) to mine
		}
		return groups
	}
}
