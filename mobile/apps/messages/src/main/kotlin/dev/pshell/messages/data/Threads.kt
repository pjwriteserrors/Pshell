package dev.pshell.messages.data

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** A line of the chat: a day's heading or a mail. */
sealed interface Line {
	data class Day(val text: String) : Line
	data class One(val mail: Mail) : Line
}

/** The folders a mailbox shows (mockup screen 5), in this order. */
data class Folder(val id: String, val name: String, val icon: String)

object Threads {
	val FOLDERS = listOf(
		Folder("inbox", "Inbox", "inbox"), Folder("sent", "Sent", "send"), Folder("archive", "Archive", "archive_outline"),
		Folder("other", "Other", "folder_outline"),
	)

	/** "Today", "Yesterday", "Monday" within the week, else "Dec 2" / "Dec 2, 2025" */
	fun dayName(day: LocalDate, today: LocalDate): String {
		val ago = ChronoUnit.DAYS.between(day, today)
		return when {
			ago == 0L -> tr("Today")
			ago == 1L -> tr("Yesterday")
			ago in 2..6 -> day.dayOfWeek.getDisplayName(TextStyle.FULL, Lang.locale)
			day.year == today.year -> day.format(DateTimeFormatter.ofPattern(if (Lang.de) "d. MMM" else "MMM d", Lang.locale))
			else -> day.format(DateTimeFormatter.ofPattern(if (Lang.de) "d. MMM yyyy" else "MMM d, yyyy", Lang.locale))
		}
	}

	/** The mails in order with a heading before each new day. */
	fun lines(mails: List<Mail>, zone: ZoneId, today: LocalDate): List<Line> {
		val out = ArrayList<Line>()
		var last: LocalDate? = null
		for (mail in mails.sortedBy { it.date }) {
			val day = Instant.ofEpochSecond(mail.date).atZone(zone).toLocalDate()
			if (day != last) {
				out += Line.Day(dayName(day, today))
				last = day
			}
			out += Line.One(mail)
		}
		return out
	}

	/** "14:02" today, "Mon" within the week, "Dec 2" this year, else "Dec 2025" */
	fun short(seconds: Long, zone: ZoneId, now: Instant): String {
		val at = Instant.ofEpochSecond(seconds).atZone(zone)
		val today = now.atZone(zone).toLocalDate()
		val ago = ChronoUnit.DAYS.between(at.toLocalDate(), today)
		return when {
			ago == 0L -> at.format(DateTimeFormatter.ofPattern("HH:mm"))
			ago in 1..6 -> at.dayOfWeek.getDisplayName(TextStyle.SHORT, Lang.locale)
			at.year == today.year -> at.format(DateTimeFormatter.ofPattern(if (Lang.de) "d. MMM" else "MMM d", Lang.locale))
			else -> at.format(DateTimeFormatter.ofPattern("MMM yyyy", Lang.locale))
		}
	}

	/**
	 * The chats the list shows: of one mailbox ([account] "" = all) and one
	 * folder ([folder] "" = every chat but the archived ones), a [query] in
	 * who, subject or preview. Snoozed ones stay, saying until when (mockup).
	 */
	fun shown(chats: List<Chat>, archived: List<Chat>, account: String, folder: String, query: String = ""): List<Chat> {
		val pool = if (folder == "archive") archived + chats.filter { "archive" in it.folders } else chats
		val q = query.trim().lowercase()
		return pool.asSequence()
			.filter { account.isEmpty() || it.account == account }
			.filter {
				when (folder) {
					"", "archive" -> true
					"other" -> it.folders.any { f -> f !in listOf("inbox", "sent", "archive") }
					else -> folder in it.folders
				}
			}
			.filter { q.isEmpty() || it.title.lowercase().contains(q) || it.subject.lowercase().contains(q) || it.preview.lowercase().contains(q) || it.people.any { p -> p.email.contains(q) } }
			.distinctBy { it.id }
			.sortedByDescending { it.date }
			.toList()
	}

	/** Unread chats per mailbox, as the chips and the Unread widget count. */
	fun unreadBy(chats: List<Chat>, snoozed: Map<String, Long>, now: Long): Map<String, Int> =
		chats.filter { it.unread > 0 && (snoozed[it.id] ?: 0L) <= now }.groupBy { it.account }.mapValues { (_, list) -> list.sumOf { it.unread } }

	/** The folders a mailbox has (what its chats lie in) and the unread of each. */
	fun folders(chats: List<Chat>, archived: List<Chat>, account: String): List<Pair<Folder, Int>> {
		val mine = chats.filter { it.account == account }
		val present = (mine.flatMap { it.folders } + if (archived.any { it.account == account }) listOf("archive") else emptyList()).toSet()
		return FOLDERS.filter { folder ->
			folder.id == "inbox" || folder.id in present || (folder.id == "other" && present.any { it !in listOf("inbox", "sent", "archive") })
		}.map { folder -> folder to if (folder.id == "inbox") mine.filter { "inbox" in it.folders }.sumOf { it.unread } else 0 }
	}

	/** Initials: the first letters of the first two words ("Bezahlbare Blumen" → "BB"), else the first two letters. */
	fun initials(name: String): String {
		val words = name.split(Regex("[\\s._@-]+")).filter { it.isNotEmpty() && it[0].isLetterOrDigit() }
		return when {
			words.size >= 2 -> "${words[0][0]}${words[1][0]}".uppercase()
			words.size == 1 -> words[0].take(2).uppercase()
			else -> "?"
		}
	}

	/** A customer's chats: any of its people in it, newest first. */
	fun ofCustomer(chats: List<Chat>, customer: Customer): List<Chat> =
		chats.filter { chat -> (customer.account.isEmpty() || chat.account == customer.account) && chat.people.any { it.email in customer.people } }
			.sortedByDescending { it.date }

	/** The people of a customer with their newest chat each (mockup: Lisa, Marcus). */
	fun recentPeople(chats: List<Chat>, customer: Customer): List<Pair<Person, Chat>> {
		val seen = LinkedHashMap<String, Pair<Person, Chat>>()
		for (chat in ofCustomer(chats, customer)) for (person in chat.people) {
			if (person.email in customer.people && person.email !in seen) seen[person.email] = person to chat
		}
		return seen.values.toList()
	}
}
