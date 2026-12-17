package dev.pshell.calendar.data

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.tr
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.text.Normalizer
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The People tab's texts and orders (docs/mockups/calendar-people.html). */
object People {
	/** "Anna Krüger" → AK, "Mama" → M, from the given and family name when the card has them */
	fun initials(contact: Contact): String {
		val parts = listOf(contact.given, contact.family).map { it.trim() }.filter { it.isNotEmpty() }
		val words = if (parts.isNotEmpty()) parts else contact.name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.let { if (it.size > 2) listOf(it.first(), it.last()) else it }
		return words.take(2).mapNotNull { w -> w.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar() }.joinToString("").ifEmpty { "?" }
	}

	/** which of the avatar colours a contact has, the same on every start */
	fun colorIndex(uid: String, count: Int): Int {
		var hash = 0
		for (ch in uid) hash = hash * 31 + ch.code
		return Math.floorMod(hash, count)
	}

	/** the name without accents, for sorting and search: "Äbe" → "abe" */
	fun fold(text: String): String =
		Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace("ß", "ss").lowercase(Locale.ROOT)

	/** the letter a name is listed under: A–Z, "#" for the rest */
	fun letter(name: String): String = fold(name.trim()).firstOrNull()?.uppercaseChar()?.takeIf { it in 'A'..'Z' }?.toString() ?: "#"

	/** A–Z, "#" last, each by its folded name */
	fun groups(contacts: List<Contact>): List<Pair<String, List<Contact>>> =
		contacts.sortedWith(compareBy({ fold(it.name) }, { it.uid })).groupBy { letter(it.name) }.toList()
			.sortedBy { if (it.first == "#") "￿" else it.first }

	fun search(contacts: List<Contact>, query: String): List<Contact> {
		val words = fold(query.trim())
		if (words.isEmpty()) return contacts
		val digits = query.filter { it.isDigit() }
		return contacts.filter { c ->
			fold(c.name).contains(words) || fold(c.org).contains(words) || c.emails.any { it.lowercase().contains(words) } ||
				(digits.length >= 3 && c.phones.any { p -> p.filter { it.isDigit() }.contains(digits) })
		}
	}

	/** the next birthdays from [today] on, the soonest first */
	fun upcoming(contacts: List<Contact>, today: LocalDate, limit: Int = 8): List<Pair<Contact, LocalDate>> =
		contacts.mapNotNull { c -> Birthday.parse(c.birthday)?.let { c to it.next(today) } }.sortedWith(compareBy({ it.second }, { fold(it.first.name) })).take(limit)

	private fun pattern(p: String, de: String = p) = DateTimeFormatter.ofPattern(if (Lang.de) de else p, Lang.locale)

	/** the strip's line: "Today · 34", "Today", "Dec 19" */
	fun stripLine(birthday: Birthday, today: LocalDate): String {
		val next = birthday.next(today)
		if (next != today) return Text.short(next)
		return birthday.age(next)?.let { tr("Today · %d", it) } ?: tr("Today")
	}

	/** "December 8, 1992", "December 19" */
	fun date(birthday: Birthday): String {
		val day = birthday.inYear(birthday.year ?: 2000)
		return if (birthday.year != null) pattern("MMMM d, yyyy", "d. MMMM yyyy").format(day) else pattern("MMMM d", "d. MMMM").format(day)
	}

	/** "Turns 34", "" without a year */
	fun turns(birthday: Birthday, today: LocalDate): String = birthday.age(birthday.next(today))?.let { tr("Turns %d", it) }.orEmpty()

	fun days(birthday: Birthday, today: LocalDate): Long = ChronoUnit.DAYS.between(today, birthday.next(today))

	/** "Saturday, in 11 days", "Today", "Thursday, tomorrow" */
	fun nextLine(birthday: Birthday, today: LocalDate): String {
		val next = birthday.next(today)
		val weekday = pattern("EEEE").format(next)
		return when (val n = days(birthday, today)) {
			0L -> tr("Today")
			1L -> tr("%s, tomorrow", weekday)
			else -> tr("%s, in %d days", weekday, n)
		}
	}

	/**
	 * The events with this person: they are a guest (by email), or the title
	 * names them (the whole name, or the given name of three letters and more).
	 */
	fun together(contact: Contact, events: List<Event>, today: LocalDate): List<Event> {
		val mails = contact.emails.map { it.lowercase() }.toSet()
		val names = listOfNotNull(contact.name.takeIf { it.length >= 3 }, contact.given.trim().takeIf { it.length >= 3 })
			.map { Regex("(?<![\\p{L}\\d])" + Regex.escape(it.lowercase()) + "(?![\\p{L}\\d])") }
		return events.filter { e ->
			e.source != Source.Birthday && !e.lastDay.isBefore(today) &&
				(e.guests.any { it.email.lowercase() in mails } || e.organizer?.email?.lowercase()?.let { it in mails } == true ||
					names.any { it.containsMatchIn(e.title.lowercase()) })
		}.distinctBy { it.id }.sortedBy { it.start }
	}

	/** a phone label: "Mobile", "Work", "" */
	fun phoneLabel(type: String) = when (type) {
		"mobile" -> tr("Mobile")
		"home" -> tr("Home")
		"work" -> tr("Work")
		else -> type.replaceFirstChar { it.uppercase() }
	}

	/** a number as digits, the last nine (+49 151 … and 0151 … are the same) */
	fun phoneKey(number: String) = number.filter { it.isDigit() }.takeLast(9)

	/** already in the address book: the same name and a common number (or neither has one) */
	fun known(form: ContactForm, contacts: List<Contact>): Boolean {
		val name = fold(form.displayName)
		val phones = form.phones.map { phoneKey(it.first) }.filter { it.isNotEmpty() }.toSet()
		return contacts.any { c ->
			fold(c.name) == name && (phones.isEmpty() && c.phones.isEmpty() || c.phones.any { phoneKey(it) in phones })
		}
	}
}

/**
 * The New/edit contact form; [json] is what goes to core: every field for a
 * new one, only the changed ones for an edit, so core keeps the rest of the card.
 */
data class ContactForm(
	val given: String = "", val family: String = "", val birthday: String = "",
	val phones: List<Pair<String, String>> = emptyList(), val emails: List<String> = emptyList(),
	val org: String = "", val address: String = "", val note: String = "",
) {
	val displayName: String get() = listOf(given.trim(), family.trim()).filter { it.isNotEmpty() }.joinToString(" ")

	val valid: Boolean get() = given.isNotBlank() || family.isNotBlank()

	private fun cleanPhones() = phones.map { it.first.trim() to it.second }.filter { it.first.isNotEmpty() }

	private fun cleanEmails() = emails.map { it.trim() }.filter { it.isNotEmpty() }

	fun json(original: ContactForm? = null): JsonObject {
		val out = LinkedHashMap<String, JsonElement>()
		val was = original ?: ContactForm()
		val fresh = original == null
		if (fresh || given.trim() != was.given.trim() || family.trim() != was.family.trim()) {
			out["given"] = JsonPrimitive(given.trim())
			out["family"] = JsonPrimitive(family.trim())
		}
		val day = Birthday.parse(birthday)?.api().orEmpty()
		if (if (fresh) day.isNotEmpty() else day != Birthday.parse(was.birthday)?.api().orEmpty()) out["birthday"] = JsonPrimitive(day)
		val phoneList = cleanPhones()
		if (if (fresh) phoneList.isNotEmpty() else phoneList != was.cleanPhones()) {
			out["phones"] = JsonArray(phoneList.map { (number, type) -> JsonObject(mapOf("number" to JsonPrimitive(number), "type" to JsonPrimitive(type))) })
		}
		val mails = cleanEmails()
		if (if (fresh) mails.isNotEmpty() else mails != was.cleanEmails()) out["emails"] = JsonArray(mails.map(::JsonPrimitive))
		for ((key, now, before) in listOf(Triple("org", org, was.org), Triple("address", address, was.address), Triple("note", note, was.note))) {
			if (if (fresh) now.isNotBlank() else now.trim() != before.trim()) out[key] = JsonPrimitive(now.trim())
		}
		return JsonObject(out)
	}

	companion object {
		fun of(c: Contact): ContactForm {
			val named = c.given.isNotBlank() || c.family.isNotBlank()
			return ContactForm(
				given = if (named) c.given else c.name, family = if (named) c.family else "", birthday = c.birthday,
				phones = c.phones.mapIndexed { i, p -> p to c.phoneType(i) }, emails = c.emails, org = c.org, address = c.address, note = c.note,
			)
		}
	}
}
