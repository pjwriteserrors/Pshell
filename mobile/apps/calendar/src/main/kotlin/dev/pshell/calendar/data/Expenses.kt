package dev.pshell.calendar.data

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.isNull
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement
import java.time.LocalDate
import java.util.Locale

/**
 * The calendar "Expenses": what core's expenses.py says is due
 * (`/api/expenses/due`, the member's part), the last day to give notice and
 * the end of a term (`/api/expenses`, its entries). A tap opens the entry in
 * the Expenses app (dev.pshell.expenses, extras group and item).
 */
data class ExpenseDay(
	val kind: Kind,
	val group: String,
	val groupName: String,
	val item: String,
	val name: String,
	val date: LocalDate,
	val amount: Double = 0.0,
	val part: Double = 0.0,
	val icon: String = "",
	/** the term renews after it (months), 0 it ends */
	val renew: Int = 0,
) {
	enum class Kind { Due, Notice, Term }

	val title: String
		get() = when (kind) {
			Kind.Due -> "$name · ${Expenses.euro(part)}"
			Kind.Notice -> tr("Last day to cancel %s", name)
			Kind.Term -> if (renew > 0) tr("%s renews", name) else tr("%s ends", name)
		}

	fun event(): Event = Event(
		id = "expense:${kind.name.lowercase()}:$item:$date", source = Source.Expense, title = title,
		start = date.atStartOfDay(), end = date.plusDays(1).atStartOfDay(), allDay = true, tone = Tone.Expense,
		notes = groupName, calendarName = tr("Expenses"), readOnly = true, ref = "$group/$item",
	)
}

object Expenses {
	/** `/api/expenses/due?from&to` → the payments */
	fun due(json: JsonElement?): List<ExpenseDay> = json["due"].list.mapNotNull { d ->
		val date = runCatching { LocalDate.parse(d["date"].str) }.getOrNull() ?: return@mapNotNull null
		ExpenseDay(ExpenseDay.Kind.Due, d["group"].str, d["group_name"].str, d["item"].str, d["name"].str, date, d["amount"].num ?: 0.0, d["part"].num ?: 0.0, d["icon"].str)
	}

	/** `/api/expenses` → every running term's notice day and end (paused and ended ones left out, none for a part of 0) */
	fun terms(json: JsonElement?): List<ExpenseDay> = json["groups"].list.flatMap { g ->
		g["items"].list.flatMap { i ->
			val term = runCatching { LocalDate.parse(i["term"].str) }.getOrNull()
			if (term == null || i["ended"].bool || !i["paused"].isNull || (i["share"].num ?: 100.0) <= 0) return@flatMap emptyList()
			val base = ExpenseDay(ExpenseDay.Kind.Term, g["id"].str, g["name"].str, i["id"].str, i["name"].str, term, icon = g["icon"].str, renew = i["renew_months"].num?.toInt() ?: 0)
			val cancel = runCatching { LocalDate.parse(i["cancel_by"].str) }.getOrNull()
			val notice = if (cancel != null && (i["notice_days"].num ?: 0.0) > 0 && i["notice"].str != "late") base.copy(kind = ExpenseDay.Kind.Notice, date = cancel) else null
			listOfNotNull(notice, base)
		}
	}

	/** what is debited from today on for a week (the Today page), by day */
	fun thisWeek(list: List<ExpenseDay>, today: LocalDate): List<ExpenseDay> =
		list.filter { it.kind == ExpenseDay.Kind.Due && !it.date.isBefore(today) && it.date.isBefore(today.plusDays(7)) }.sortedWith(compareBy({ it.date }, { it.name.lowercase() }))

	/** the range asked of core: from two months back, 270 days (core takes at most 400) */
	fun range(today: LocalDate): Pair<LocalDate, LocalDate> {
		val from = today.withDayOfMonth(1).minusMonths(2)
		return from to from.plusDays(270)
	}

	fun euro(value: Double): String {
		val cents = Math.round(value * 100)
		return if (value >= 100 || cents % 100 == 0L) "%,d €".format(Lang.locale, Math.round(value)) else "%,.2f €".format(Lang.locale, cents / 100.0)
	}
}
