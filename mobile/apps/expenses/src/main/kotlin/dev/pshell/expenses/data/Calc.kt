package dev.pshell.expenses.data

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.tr
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** Money and days in words, the way the mockup writes them; English or German by [Lang]. */
object Say {
	private val en = Locale.ENGLISH
	private val loc get() = Lang.locale

	/** "1,184 €", "45 €", "13.99 €"; whole euros from 100 on and when there are no cents */
	fun euro(value: Double?): String {
		if (value == null) return "–"
		val sign = if (value < 0) "−" else ""
		val v = abs(value)
		val cents = (v * 100).roundToLong()
		return if (v >= 100 || cents % 100 == 0L) sign + "%,d €".format(loc, (v).roundToLong())
		else sign + "%,.2f €".format(loc, cents / 100.0)
	}

	/** always with cents: "1,150.00 €" (fields, the price history's exact values) */
	fun exact(value: Double): String = "%,.2f €".format(loc, value)

	/** a number for an input field: "11.99", "45" */
	fun plain(value: Double): String = if ((value * 100).roundToLong() % 100 == 0L) value.roundToLong().toString() else "%.2f".format(en, value)

	fun pct(value: Double): String = if (abs(value - value.roundToLong()) < 0.05) "${value.roundToLong()} %" else "%.1f %%".format(loc, value)

	fun ordinal(day: Int): String = if (Lang.de) "$day." else day.toString() + when {
		day % 100 in 11..13 -> "th"
		day % 10 == 1 -> "st"
		day % 10 == 2 -> "nd"
		day % 10 == 3 -> "rd"
		else -> "th"
	}

	fun short(day: LocalDate): String = day.format(DateTimeFormatter.ofPattern(if (Lang.de) "d. MMM" else "MMM d", loc))

	/** "Jan 31", "Jan 31, 2028" when not this year */
	fun date(day: LocalDate, today: LocalDate = LocalDate.now()): String =
		if (day.year == today.year) short(day) else day.format(DateTimeFormatter.ofPattern(if (Lang.de) "d. MMM yyyy" else "MMM d, yyyy", loc))

	/** "Fri, Dec 11" */
	fun weekday(day: LocalDate): String = day.format(DateTimeFormatter.ofPattern(if (Lang.de) "EEE, d. MMM" else "EEE, MMM d", loc))

	fun dayName(day: LocalDate): String = day.dayOfWeek.getDisplayName(TextStyle.SHORT, loc)

	fun monthName(month: String): String = runCatching { java.time.YearMonth.parse(month).month.getDisplayName(TextStyle.FULL, loc) }.getOrDefault(month)

	fun monthLetter(month: String): String = monthName(month).take(1)

	/** "today", "tomorrow", "in 3 days", else the date */
	fun relative(day: LocalDate, today: LocalDate = LocalDate.now()): String = when (val n = ChronoUnit.DAYS.between(today, day)) {
		0L -> tr("today")
		1L -> tr("tomorrow")
		in 2..6 -> tr("in %d days", n)
		else -> date(day, today)
	}

	val intervals = listOf("weekly", "monthly", "quarterly", "halfyearly", "yearly")

	fun interval(interval: String): String = when (interval) {
		"weekly" -> tr("Weekly")
		"quarterly" -> tr("Quarterly")
		"halfyearly" -> tr("Half-yearly")
		"yearly" -> tr("Yearly")
		else -> tr("Monthly")
	}

	/** the field "Every": Week, Month, Quarter, Half-year, Year */
	fun every(interval: String): String = when (interval) {
		"weekly" -> tr("Week")
		"quarterly" -> tr("Quarter")
		"halfyearly" -> tr("Half-year")
		"yearly" -> tr("Year")
		else -> tr("Month")
	}

	val reminders = listOf(0, 1, 3, 7, 14)

	fun remind(days: Int): String = when (days) {
		0 -> tr("None")
		1 -> tr("1 day before")
		7 -> tr("1 week before")
		14 -> tr("2 weeks before")
		else -> tr("%d days before", days)
	}

	val notices = listOf(0, 14, 30, 60, 90)

	fun notice(days: Int): String = when (days) {
		0 -> tr("None")
		14 -> tr("2 weeks")
		30 -> tr("1 month")
		60 -> tr("2 months")
		90 -> tr("3 months")
		else -> tr("%d days", days)
	}

	val renewals = listOf(0, 1, 12, 24)

	fun renew(months: Int): String = when (months) {
		0 -> tr("Ends")
		1 -> tr("Every month")
		12 -> tr("Every year")
		24 -> tr("Every 2 years")
		else -> tr("Every %d months", months)
	}

	/** after the term: "then monthly", "then ends" */
	fun then(months: Int): String = when (months) {
		0 -> tr("then ends")
		1 -> tr("then monthly")
		12 -> tr("then yearly")
		else -> tr("then every %d months", months)
	}

	fun source(source: String): String = when (source) {
		"power_monthly" -> tr("Electricity payment")
		"power_forecast" -> tr("Electricity forecast")
		else -> tr("Fixed")
	}

	fun initials(user: String): String {
		val words = user.split(Regex("[\\s._-]+")).filter { it.isNotEmpty() }
		return (if (words.size >= 2) words.take(2).joinToString("") { it.take(1) } else user.take(2)).uppercase()
	}
}

/** One part of a stacked bar: a group's colour and how much of the bar it takes. */
data class Segment(val group: String, val color: String, val fraction: Float)

/** A row of the price history: the time it held, the price, the bar (a month's worth, against the highest). */
data class PriceRow(val label: String, val amount: Double, val interval: String, val fraction: Float)

/** A notice period on the Due tab. */
data class NoticeRow(val group: Group, val item: Item, val late: Boolean, val days: Long, val cancelBy: LocalDate, val term: LocalDate)

/** A notification to give (key: once per due day / per term). */
data class Alert(val key: String, val notice: Boolean, val title: String, val text: String, val group: String, val item: String)

/** The overview's sums and the lists of the Due tab, without Android. */
object Calc {
	/** € a month of an amount every [interval] (expenses.py `monthly`) */
	fun monthly(amount: Double, interval: String): Double = when (interval) {
		"weekly" -> amount * 52 / 12
		"quarterly" -> amount / 3
		"halfyearly" -> amount / 6
		"yearly" -> amount / 12
		else -> amount
	}

	/**
	 * The hero's bar: every group's part in its colour, of the income when
	 * there is one (the rest stays empty: what is left), else of the part.
	 */
	fun stack(overview: Overview, fallback: (Int) -> String = { "" }): List<Segment> {
		val list = overview.groups.withIndex().filter { it.value.part > 0 }.sortedByDescending { it.value.part }
		val sum = list.sumOf { it.value.part }
		val whole = maxOf(overview.income ?: 0.0, sum)
		if (whole <= 0) return emptyList()
		return list.map { (index, g) -> Segment(g.id, g.color.ifEmpty { fallback(index) }, (g.part / whole).toFloat()) }
	}

	/** heights of the twelve bars, 0 … 1 against the highest */
	fun bars(months: List<MonthSum>, part: Boolean = true): List<Float> {
		val values = months.map { if (part) it.part else it.total }
		val high = values.maxOrNull()?.takeIf { it > 0 } ?: return values.map { 0f }
		return values.map { (it / high).toFloat() }
	}

	/** the due days of the next week (today and six more) and the ones after */
	fun split(upcoming: List<Due>, today: LocalDate): Pair<List<Due>, List<Due>> {
		val edge = today.plusDays(7)
		val ahead = upcoming.filter { !it.date.isBefore(today) }.sortedWith(compareBy({ it.date }, { it.name.lowercase() }))
		return ahead.filter { it.date.isBefore(edge) } to ahead.filter { !it.date.isBefore(edge) }
	}

	/** this week's due days only (the Calendar's Today page does the same) */
	fun thisWeek(upcoming: List<Due>, today: LocalDate) = split(upcoming, today).first

	/**
	 * Every entry with a notice period whose term runs: the late ones (the
	 * day to give notice has passed, it renews) and those still to give, by
	 * the day to give notice. Paused and ended entries are left out.
	 */
	fun notices(groups: List<Group>, today: LocalDate): List<NoticeRow> = groups.flatMap { g ->
		g.items.mapNotNull { item ->
			if (item.noticeDays <= 0 || item.ended || item.paused != null) return@mapNotNull null
			val cancel = item.cancelDay ?: return@mapNotNull null
			val term = item.termDay ?: return@mapNotNull null
			val days = ChronoUnit.DAYS.between(today, cancel)
			NoticeRow(g, item, item.notice == "late" || days < 0, days, cancel, term)
		}
	}.sortedWith(compareBy({ !it.late }, { it.cancelBy }))

	/** a notice period's tag: "Too late", "today", "53 days" */
	fun noticeTag(row: NoticeRow): String = when {
		row.late -> tr("Too late")
		row.days == 0L -> tr("today")
		else -> trn(row.days.toInt(), "%d day", "%d days")
	}

	/** amber from two months before, else plain */
	fun noticeWarn(row: NoticeRow) = !row.late && row.days <= 60

	fun noticeLine(row: NoticeRow, today: LocalDate): String =
		if (row.late) {
			if (row.item.renewMonths > 0) tr("Renews %s for %s", Say.date(row.term, today), months(row.item.renewMonths)) else tr("Ends %s", Say.date(row.term, today))
		} else tr("Cancel by %s · ends %s", Say.date(row.cancelBy, today), Say.date(row.term, today))

	fun months(n: Int) = trn(n, "%d month", "%d months")

	/** "Due on" of an entry: "3rd of the month", "Fridays", "Mar 3, every year" */
	fun dueText(item: Item, today: LocalDate = LocalDate.now()): String {
		val anchor = item.nextDay ?: item.due?.let(::day) ?: return "–"
		return when (item.interval) {
			"monthly" -> tr("%s of the month", Say.ordinal(anchor.dayOfMonth))
			"weekly" -> if (Lang.de) anchor.dayOfWeek.getDisplayName(TextStyle.FULL, Lang.locale).lowercase() + "s" else anchor.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH) + "s"
			"yearly" -> tr("%s, every year", Say.short(anchor))
			"quarterly" -> tr("%s, every 3 months", Say.date(anchor, today))
			else -> tr("%s, every 6 months", Say.date(anchor, today))
		}
	}

	/** the second line of an entry in its group (`.grow .t2`) */
	fun itemLine(group: Group, item: Item, me: String): String {
		val due = (item.nextDay ?: item.due?.let(::day))?.let { if (item.interval == "weekly") Say.dayName(it) else Say.ordinal(it.dayOfMonth) }
		val parts = mutableListOf<String>()
		when {
			item.source.isNotEmpty() -> parts += tr("From the smart home")
			item.split != null && group.shared -> {
				val mine = if (me == group.owner) 100 - item.split.filterKeys { it != me }.values.sum() else item.split[me] ?: 0.0
				parts += tr("Own split · %s me", Say.pct(mine))
			}
			item.interval != "monthly" -> parts += tr("%s · %s", Say.interval(item.interval), Say.euro(item.amount))
			else -> parts += Say.interval(item.interval)
		}
		if (due != null && item.split == null && item.interval in setOf("monthly", "weekly")) parts += due
		return parts.joinToString(" · ")
	}

	/** what an entry costs a month as shown in its row: the paused one's old price too */
	fun rowAmount(item: Item): Double = if (item.monthly > 0 || item.source.isNotEmpty()) item.monthly else monthly(item.amount, item.interval)

	/** The price history, newest first: "since Jul", "Jan – Jun", "2024". */
	fun history(prices: List<Price>, today: LocalDate = LocalDate.now()): List<PriceRow> {
		val sorted = prices.mapNotNull { p -> day(p.from)?.let { it to p } }.sortedBy { it.first }
		if (sorted.isEmpty()) return emptyList()
		val high = sorted.maxOf { monthly(it.second.amount, it.second.interval) }.takeIf { it > 0 } ?: 1.0
		val rows = sorted.mapIndexed { index, (from, price) ->
			val until = sorted.getOrNull(index + 1)?.first?.minusDays(1)
			val label = if (until == null) tr("since %s", monthOf(from, today)) else range(from, until, today)
			PriceRow(label, price.amount, price.interval, (monthly(price.amount, price.interval) / high).toFloat())
		}
		return rows.reversed()
	}

	private fun monthOf(day: LocalDate, today: LocalDate) =
		if (day.year == today.year) day.format(DateTimeFormatter.ofPattern("MMM", Lang.locale)) else day.format(DateTimeFormatter.ofPattern("MMM yyyy", Lang.locale))

	private fun range(from: LocalDate, until: LocalDate, today: LocalDate): String {
		if (from.year == until.year && from.dayOfYear == 1 && until.plusDays(1).year != until.year) return from.year.toString()
		if (from.year == until.year) {
			val month = { d: LocalDate -> d.format(DateTimeFormatter.ofPattern("MMM", Lang.locale)) }
			val text = if (from.month == until.month) month(from) else "${month(from)} – ${month(until)}"
			return if (from.year == today.year) text else "$text ${from.year}"
		}
		return "${monthOf(from, today)} – ${monthOf(until, today)}"
	}

	/**
	 * What to tell now: a due day within the entry's reminder (days before),
	 * a notice period running out within two weeks (expenses.py NOTICE_AHEAD);
	 * only for entries the member carries a part of, never twice ([told] keys).
	 */
	fun alerts(overview: Overview, today: LocalDate, told: Set<String>): List<Alert> {
		val out = ArrayList<Alert>()
		for (g in overview.groups) for (item in g.items) {
			if (item.share <= 0 || item.paused != null || item.ended) continue
			val next = item.nextDay
			if (item.remind > 0 && next != null) {
				val days = ChronoUnit.DAYS.between(today, next)
				val key = "due|${item.id}|$next"
				if (days in 0..item.remind.toLong() && key !in told) {
					val due = overview.upcoming.firstOrNull { it.item == item.id && it.date == next }
					val part = due?.part ?: (item.amount * item.share / 100)
					val whole = due?.amount ?: item.amount
					val money = if (kotlin.math.abs(part - whole) > 0.005) tr("%s of %s", Say.euro(part), Say.euro(whole)) else Say.euro(part)
					out += Alert(key, false, tr("%s is due %s", item.name, Say.relative(next, today)), "${g.name} · $money", g.id, item.id)
				}
			}
			val cancel = item.cancelDay
			val term = item.termDay
			if (item.noticeDays > 0 && cancel != null && term != null && item.notice != "late") {
				val days = ChronoUnit.DAYS.between(today, cancel)
				val key = "notice|${item.id}|$term"
				if (days in 0..14 && key !in told) {
					val after = if (item.renewMonths > 0) tr("otherwise it renews for %s", months(item.renewMonths)) else tr("it ends %s", Say.date(term, today))
					out += Alert(key, true, if (days == 0L) tr("Notice for %s today", item.name) else tr("Notice for %s by %s", item.name, Say.date(cancel, today)), "${g.name} · $after", g.id, item.id)
				}
			}
		}
		return out
	}

	/** an icon for an entry by its name, else the group's */
	fun icon(name: String, fallback: String): String {
		val n = name.lowercase()
		return ICONS.firstOrNull { (words, _) -> words.any { it in n } }?.second ?: fallback.ifEmpty { "currency_eur" }
	}

	private val ICONS = listOf(
		listOf("rent", "miete", "kaltmiete", "warmmiete", "nebenkosten", "hausgeld") to "home_outline",
		listOf("power", "strom", "electric", "energie", "energy") to "lightning_bolt",
		listOf("gas", "heiz", "heating") to "fire",
		listOf("water", "wasser") to "water",
		listOf("internet", "dsl", "wifi", "wlan", "fiber", "glasfaser", "router") to "wifi",
		listOf("insurance", "versicherung", "haftpflicht", "hausrat") to "shield_check_outline",
		listOf("phone", "handy", "mobile", "telefon", "sim", "vodafone", "telekom", "o2", "congstar") to "cellphone",
		listOf("gym", "fitness", "sport", "verein") to "dumbbell",
		listOf("netflix", "disney", "prime video", "youtube", "dazn", "sky", "wow", "crunchyroll", "paramount", "rtl+", "joyn", "tv", "rundfunk", "gez") to "play_box_multiple_outline",
		listOf("spotify", "music", "musik", "deezer", "tidal", "apple music") to "music_note",
		listOf("game", "playstation", "xbox", "nintendo", "steam", "humble") to "gamepad_variant_outline",
		listOf("cloud", "icloud", "dropbox", "google one", "onedrive", "backup") to "cloud_sync",
		listOf("audible", "book", "buch", "kindle", "zeitung", "news", "magazin") to "book_open_outline",
		listOf("car", "auto", "kfz", "fuel", "tank", "leasing") to "car_outline",
		listOf("train", "bahn", "deutschlandticket", "ticket", "öpnv", "bus") to "train",
		listOf("save", "spar", "invest", "etf", "depot", "pension", "rente") to "piggy_bank_outline",
		listOf("loan", "kredit", "credit", "bank", "konto") to "bank_outline",
		listOf("food", "essen", "grocer", "lebensmittel", "supermarkt") to "cart_outline",
		listOf("pet", "hund", "katze", "dog", "cat") to "paw",
		listOf("kid", "kita", "kinder", "baby") to "baby_face_outline",
		listOf("chatgpt", "openai", "claude", "github", "adobe", "microsoft", "software", "app", "vpn") to "cloud_sync",
	)

	/** the colours the portal offers for a group (expenses.js COLORS) */
	val COLORS = listOf("#4f8ef7", "#2fa3a3", "#3fa66b", "#e3b341", "#f07c3c", "#e0457b", "#b462d6", "#7b6cf6", "#8d8d8d")

	/** the icons the portal offers (expenses.js ICONS; the portal's font has only the shell's names) */
	val GROUP_ICONS = listOf(
		"currency_eur", "home_outline", "television", "wifi", "cellphone", "lightning_bolt_outline", "shield_check_outline", "bank_outline",
		"receipt_outline", "dumbbell", "music_note", "gamepad_variant_outline", "book_open_outline", "heart_outline", "paw", "baby_face_outline",
		"airplane", "washing_machine", "cloud_sync", "tag_outline", "account_group_outline",
	)

	/** your part this month against last month (null without both months) */
	fun change(months: List<MonthSum>): Double? {
		val now = java.time.YearMonth.now()
		val current = months.firstOrNull { it.month == now.toString() } ?: return null
		val last = months.firstOrNull { it.month == now.minusMonths(1).toString() } ?: return null
		return current.part - last.part
	}
}
