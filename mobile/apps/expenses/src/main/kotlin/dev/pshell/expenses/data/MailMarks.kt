package dev.pshell.expenses.data

import java.util.Locale

/** Where in a mail the parser found its amount and name: a short excerpt with those places marked. */
object MailMarks {
	data class Excerpt(val text: String, val marks: List<IntRange>)

	/** the amount as mails write it: 9,99 · 9.99 · 9,99 € · €9.99 */
	fun amountForms(amount: Double): List<String> {
		val dot = String.format(Locale.ROOT, "%.2f", amount)
		val comma = dot.replace('.', ',')
		val whole = if (amount % 1.0 == 0.0) listOf(String.format(Locale.ROOT, "%.0f", amount)) else emptyList()
		return (listOf(comma, dot) + whole).distinct()
	}

	fun excerpt(body: String, draft: MailDraft?, around: Int = 160): Excerpt? {
		if (draft == null || body.isBlank()) return null
		val flat = body.replace(Regex("\\s+"), " ").trim()
		val found = ArrayList<IntRange>()
		draft.amount?.let { amount ->
			for (form in amountForms(amount)) {
				var at = flat.indexOf(form)
				while (at >= 0) {
					val before = flat.getOrNull(at - 1)
					val after = flat.getOrNull(at + form.length)
					// not a part of a longer number
					if ((before == null || !before.isDigit()) && (after == null || !after.isDigit())) found += at until at + form.length
					at = flat.indexOf(form, at + form.length)
				}
				if (found.isNotEmpty()) break
			}
		}
		if (draft.name.length >= 3) {
			val at = flat.indexOf(draft.name, ignoreCase = true)
			if (at >= 0) found += at until at + draft.name.length
		}
		if (found.isEmpty()) return null
		val first = found.minOf { it.first }
		val start = (first - around / 2).coerceAtLeast(0)
		val end = (start + around).coerceAtMost(flat.length)
		val text = (if (start > 0) "…" else "") + flat.substring(start, end) + (if (end < flat.length) "…" else "")
		val shift = (if (start > 0) 1 else 0) - start
		val marks = found.filter { it.first >= start && it.last < end }.map { (it.first + shift)..(it.last + shift) }.sortedBy { it.first }
		return Excerpt(text, marks)
	}
}
