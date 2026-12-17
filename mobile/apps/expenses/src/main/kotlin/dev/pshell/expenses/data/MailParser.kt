package dev.pshell.expenses.data

import dev.pshell.lib.ui.tr
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64

/** A mail as it came: from a share (subject and text) or the mail itself (message/rfc822). */
data class Mail(val from: String = "", val subject: String = "", val date: LocalDate? = null, val body: String = "")

/** What a mail says about a subscription: a new entry to check and add. */
data class MailDraft(
	val sender: String,
	val subject: String,
	val name: String,
	val amount: Double?,
	val interval: String,
	/** the next payment, the entry's due day */
	val next: LocalDate?,
	/** the mail's own day (a receipt's) */
	val sent: LocalDate?,
) {
	/** the mockup's line under the subject: "Dec 8 · 11.99 € · next payment Jan 8" */
	fun summary(today: LocalDate = LocalDate.now()): String = listOfNotNull(
		sent?.let { Say.date(it, today) }, amount?.let { Say.euro(it) }, next?.let { tr("next payment %s", Say.date(it, today)) },
	).joinToString(" · ")
}

/**
 * Reads a subscription out of a mail: the provider, the amount in euros
 * (comma or dot), the interval (English and German words) and the next
 * payment. No network, no Android: tested in MailParserTest.
 */
object MailParser {
	fun parse(mail: Mail, today: LocalDate = LocalDate.now()): MailDraft {
		val text = clean(mail.body)
		val all = mail.subject + "\n" + text
		val (amount, line) = amount(all)
		val interval = interval(all, line)
		val sent = mail.date
		val next = next(all, today) ?: sent?.let { after(it, interval) }?.let { d -> var x = d; while (x.isBefore(today)) x = after(x, interval); x }
		return MailDraft(address(mail.from).ifEmpty { senderIn(text) }, mail.subject, provider(mail, text), amount, interval, next, sent)
	}

	/** A shared text: Gmail and others send the subject apart and the body as text (a forwarded header block may be in it). */
	fun shared(subject: String?, text: String?): Mail {
		val body = text.orEmpty()
		val header = Regex("(?im)^\\s*(?:from|von)\\s*:\\s*(.+)$").find(body)?.groupValues?.get(1)?.trim().orEmpty()
		val dateLine = Regex("(?im)^\\s*(?:date|datum|sent|gesendet)\\s*:\\s*(.+)$").find(body)?.groupValues?.get(1)?.trim()
		val subjectLine = Regex("(?im)^\\s*(?:subject|betreff)\\s*:\\s*(.+)$").find(body)?.groupValues?.get(1)?.trim()
		return Mail(header, subject?.trim()?.ifEmpty { null } ?: subjectLine.orEmpty(), dateLine?.let { dateIn(it, LocalDate.now(), future = false) }, body)
	}

	// ── message/rfc822 ─────────────────────────────────────────────────────
	fun rfc822(raw: String): Mail {
		val (headers, body) = split(raw)
		val from = decodeWords(headers["from"].orEmpty())
		val subject = decodeWords(headers["subject"].orEmpty())
		val date = headers["date"]?.let { h -> runCatching { ZonedDateTime.parse(h.replace(Regex("\\s*\\(.*\\)$"), "").trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toLocalDate() }.getOrNull() }
		return Mail(from, subject, date, text(headers, body))
	}

	/** headers (lower case, folded lines joined) and the body */
	private fun split(raw: String): Pair<Map<String, String>, String> {
		val normal = raw.replace("\r\n", "\n")
		val cut = normal.indexOf("\n\n").takeIf { it >= 0 } ?: normal.length
		val headers = LinkedHashMap<String, String>()
		var last: String? = null
		for (line in normal.substring(0, cut).split("\n")) {
			if ((line.startsWith(" ") || line.startsWith("\t")) && last != null) headers[last] = headers[last] + " " + line.trim()
			else {
				val colon = line.indexOf(':')
				if (colon <= 0) continue
				last = line.substring(0, colon).trim().lowercase()
				if (last !in headers) headers[last] = line.substring(colon + 1).trim() else last = null
			}
		}
		return headers to if (cut < normal.length) normal.substring(cut + 2) else ""
	}

	/** the readable text of a part: text/plain first, else text/html without its tags */
	private fun text(headers: Map<String, String>, body: String): String {
		val type = headers["content-type"].orEmpty()
		val lower = type.lowercase()
		if (lower.startsWith("multipart/")) {
			val boundary = Regex("boundary=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE).find(type)?.groupValues?.get(1) ?: return body
			val parts = body.split("--$boundary").drop(1).filter { !it.startsWith("--") }.map { split(it.trimStart('\n')) }
			val plain = parts.firstOrNull { it.first["content-type"].orEmpty().lowercase().let { t -> t.isEmpty() || t.startsWith("text/plain") } }
			val nested = parts.firstOrNull { it.first["content-type"].orEmpty().lowercase().startsWith("multipart/") }
			val html = parts.firstOrNull { it.first["content-type"].orEmpty().lowercase().startsWith("text/html") }
			val pick = plain ?: nested ?: html ?: return ""
			return text(pick.first, pick.second)
		}
		val decoded = decode(body, headers["content-transfer-encoding"].orEmpty(), charset(type))
		return if (lower.startsWith("text/html")) html(decoded) else decoded
	}

	private fun charset(type: String): String = Regex("charset=\"?([\\w-]+)\"?", RegexOption.IGNORE_CASE).find(type)?.groupValues?.get(1) ?: "UTF-8"

	private fun decode(body: String, encoding: String, charset: String): String {
		val set = runCatching { java.nio.charset.Charset.forName(charset) }.getOrDefault(Charsets.UTF_8)
		return when (encoding.trim().lowercase()) {
			"base64" -> runCatching { String(Base64.getMimeDecoder().decode(body.trim()), set) }.getOrDefault(body)
			"quoted-printable" -> quoted(body, set)
			else -> body
		}
	}

	private fun quoted(text: String, charset: java.nio.charset.Charset, underscores: Boolean = false): String {
		val joined = text.replace(Regex("=\\r?\\n"), "")
		val out = java.io.ByteArrayOutputStream()
		var i = 0
		while (i < joined.length) {
			val c = joined[i]
			if (c == '=' && i + 2 < joined.length && joined.substring(i + 1, i + 3).matches(Regex("[0-9A-Fa-f]{2}"))) {
				out.write(joined.substring(i + 1, i + 3).toInt(16))
				i += 3
			} else {
				val bytes = (if (underscores && c == '_') " " else c.toString()).toByteArray(charset)
				out.write(bytes, 0, bytes.size)
				i += 1
			}
		}
		return String(out.toByteArray(), charset)
	}

	/** RFC 2047: =?UTF-8?B?…?= and =?UTF-8?Q?…?= */
	fun decodeWords(value: String): String = Regex("=\\?([^?]+)\\?([BbQq])\\?([^?]*)\\?=(?:\\s+(?==\\?))?").replace(value) { m ->
		val set = runCatching { java.nio.charset.Charset.forName(m.groupValues[1]) }.getOrDefault(Charsets.UTF_8)
		if (m.groupValues[2].equals("B", true)) runCatching { String(Base64.getDecoder().decode(m.groupValues[3]), set) }.getOrDefault(m.value)
		else quoted(m.groupValues[3], set, underscores = true)
	}.trim()

	private fun html(text: String): String = text
		.replace(Regex("(?is)<(style|script)[^>]*>.*?</\\1>"), " ")
		.replace(Regex("(?i)<br\\s*/?>|</p>|</div>|</tr>|</h\\d>|</li>"), "\n")
		.replace(Regex("<[^>]+>"), " ")
		.replace("&nbsp;", " ").replace("&euro;", "€").replace("&amp;", "&").replace("&#8364;", "€")
		.replace("&auml;", "ä").replace("&ouml;", "ö").replace("&uuml;", "ü").replace("&szlig;", "ß")

	private fun clean(text: String): String = text.replace(" ", " ").replace("\r", "").replace(Regex("[ \\t]+"), " ")

	// ── the provider ───────────────────────────────────────────────────────
	/** providers known by name, as they are written */
	private val KNOWN = listOf(
		"Netflix", "Spotify", "Disney+", "Amazon Prime", "Prime Video", "Apple Music", "Apple TV+", "iCloud", "YouTube Premium", "YouTube",
		"Google One", "Dropbox", "Microsoft 365", "Xbox Game Pass", "PlayStation Plus", "Nintendo Switch Online", "Steam", "Audible", "DAZN",
		"Sky", "WOW", "Crunchyroll", "Paramount+", "RTL+", "Joyn", "Deezer", "Tidal", "Adobe", "ChatGPT", "OpenAI", "Claude", "Anthropic",
		"GitHub", "Patreon", "Telekom", "Vodafone", "O2", "1&1", "congstar", "Deutschlandticket", "Proton", "Bitwarden", "NordVPN", "Mullvad",
	)

	private val GENERIC = setOf("noreply", "no-reply", "no reply", "billing", "service", "info", "support", "team", "mail", "news", "newsletter",
		"rechnung", "invoice", "receipts", "receipt", "account", "accounts", "payments", "payment", "kundenservice", "customer service", "do not reply")

	fun provider(mail: Mail, text: String = clean(mail.body)): String {
		val head = mail.from + "\n" + mail.subject
		KNOWN.firstOrNull { Regex("(?i)(?<![\\w])" + Regex.escape(it) + "(?![\\w])").containsMatchIn(head) }?.let { return it }
		display(mail.from)?.let { return it }
		domainName(address(mail.from))?.let { return it }
		KNOWN.firstOrNull { Regex("(?i)(?<![\\w])" + Regex.escape(it) + "(?![\\w])").containsMatchIn(text) }?.let { return it }
		domainName(senderIn(text))?.let { return it }
		return ""
	}

	/** "Spotify <billing@spotify.com>" → Spotify; a generic name ("Billing") → null */
	private fun display(from: String): String? {
		val name = from.substringBefore('<').trim().trim('"', '\'').trim()
		if (name.isEmpty() || '@' in name) return null
		val stripped = name.replace(Regex("(?i)\\b(team|billing|service|support|kundenservice|gmbh|inc\\.?|ltd\\.?|ag|se)\\b"), "").replace(Regex("\\s+"), " ").trim(' ', ',', '-', '|')
		return stripped.takeIf { it.isNotEmpty() && it.lowercase() !in GENERIC }
	}

	fun address(from: String): String = Regex("[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+").find(from)?.value.orEmpty()

	private fun senderIn(text: String): String =
		Regex("(?im)^\\s*(?:from|von)\\s*:.*?([\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+)").find(text)?.groupValues?.get(1).orEmpty()

	/** billing@mail.spotify.com → Spotify */
	private fun domainName(address: String): String? {
		val host = address.substringAfter('@', "").lowercase().ifEmpty { return null }
		val labels = host.split('.').filter { it.isNotEmpty() }
		if (labels.size < 2) return null
		val twoPart = labels.size >= 3 && labels[labels.size - 2] in setOf("co", "com") && labels.last().length == 2
		val name = labels[labels.size - (if (twoPart) 3 else 2)]
		if (name in setOf("gmail", "googlemail", "outlook", "hotmail", "gmx", "web", "yahoo", "icloud", "posteo", "mailbox", "proton", "protonmail")) return null
		return name.replaceFirstChar { it.uppercase() }
	}

	// ── the amount ─────────────────────────────────────────────────────────
	private const val NUMBER = "(\\d{1,3}(?:[.,\\u202f ]\\d{3})+(?:[.,]\\d{1,2})?|\\d+(?:[.,]\\d{1,2})?)"
	private val AFTER = Regex("$NUMBER\\s?(?:€|EUR\\b|Euro\\b)", RegexOption.IGNORE_CASE)
	private val BEFORE = Regex("(?:€|EUR\\b)\\s?$NUMBER", RegexOption.IGNORE_CASE)
	private val TOTAL = Regex("(?i)\\b(total|gesamt|summe|insgesamt|amount due|zu zahlen|endbetrag|rechnungsbetrag|charged|abgebucht|you paid|bezahlt)")
	private val PRICE = Regex("(?i)\\b(price|preis|betrag|amount|payment|zahlung|monthly|monatlich|yearly|jährlich|per month|pro monat|plan|abo|subscription|premium)")
	private val NOT = Regex("(?i)\\b(subtotal|zwischensumme|tax|vat|mwst|ust|steuer|discount|rabatt|gutschrift|credit|saved|sparst|savings)")

	/** "1.234,56" / "1,234.56" / "11,99" / "11.99" / "1 234,56" → the number */
	fun number(text: String): Double? {
		val t = text.replace(" ", "").replace(" ", "")
		val lastDot = t.lastIndexOf('.')
		val lastComma = t.lastIndexOf(',')
		val decimal = when {
			lastDot >= 0 && lastComma >= 0 -> maxOf(lastDot, lastComma)
			lastDot >= 0 -> lastDot.takeIf { t.length - it - 1 in 1..2 }
			lastComma >= 0 -> lastComma.takeIf { t.length - it - 1 in 1..2 }
			else -> null
		}
		val whole = (if (decimal != null) t.substring(0, decimal) else t).replace(".", "").replace(",", "")
		val cents = if (decimal != null) t.substring(decimal + 1) else ""
		return "$whole${if (cents.isNotEmpty()) ".$cents" else ""}".toDoubleOrNull()
	}

	/** the amount and the line it stood in: a total first, then a price, never a tax or a discount */
	fun amount(text: String): Pair<Double?, String> {
		var best: Triple<Int, Double, String>? = null
		for (line in text.split("\n")) {
			val found = (AFTER.findAll(line).map { it.groupValues[1] } + BEFORE.findAll(line).map { it.groupValues[1] }).mapNotNull(::number).filter { it > 0 && it < 100_000 }.toList()
			if (found.isEmpty()) continue
			var score = 0
			if (NOT.containsMatchIn(line)) score -= 3
			else if (TOTAL.containsMatchIn(line)) score += 3
			if (PRICE.containsMatchIn(line)) score += 2
			if (best == null || score > best.first) best = Triple(score, found.first(), line)
		}
		return best?.let { it.second to it.third } ?: (null to "")
	}

	// ── the interval ───────────────────────────────────────────────────────
	private fun words(words: String, slash: String) = Regex("(?i)(?:\\b(?:$words)(?![\\wäöü])|/\\s?(?:$slash)\\b)")

	private val WORDS = listOf(
		"weekly" to words("weekly|per week|a week|every week|wöchentlich|woechentlich|pro woche|je woche", "week|wk|woche"),
		"quarterly" to words("quarterly|per quarter|every 3 months|vierteljährlich|vierteljaehrlich|quartalsweise|pro quartal|je quartal|alle 3 monate", "quarter|quartal"),
		"halfyearly" to words("half-yearly|half yearly|halfyearly|semi-annual|semi-annually|semiannual|every 6 months|halbjährlich|halbjaehrlich|alle 6 monate|pro halbjahr", "half-year|halbjahr"),
		"yearly" to words("yearly|annual|annually|jährliche[nrms]?|jaehrliche[nrms]?|per year|a year|every year|jährlich|jaehrlich|pro jahr|je jahr|im jahr|jahresabo|jahresbeitrag|12 months|12 monate", "year|yr|jahr"),
		"monthly" to words("monthly|monatliche[nrms]?|per month|a month|every month|monatlich|pro monat|je monat|im monat|mtl\\.?|monatsabo|monatsbeitrag", "month|mo|monat|mon"),
	)

	/** the words next to the amount first, then the first anywhere; monthly when none */
	fun interval(text: String, near: String = ""): String {
		fun first(of: String): String? = WORDS.mapNotNull { (name, re) -> re.find(of)?.let { name to it.range.first } }.minByOrNull { it.second }?.first
		return near.takeIf { it.isNotBlank() }?.let(::first) ?: first(text) ?: "monthly"
	}

	fun after(day: LocalDate, interval: String): LocalDate = when (interval) {
		"weekly" -> day.plusWeeks(1)
		"quarterly" -> day.plusMonths(3)
		"halfyearly" -> day.plusMonths(6)
		"yearly" -> day.plusYears(1)
		else -> day.plusMonths(1)
	}

	// ── the next payment ───────────────────────────────────────────────────
	private val NEXT = Regex(
		"(?i)(next (?:payment|billing(?: date)?|charge|bill|renewal)|renews? on|renewal date|will renew|billed on|due on|nächste[nrs]? (?:zahlung|abbuchung|abrechnung|belastung|rechnung)|verlängert sich am|verlaengert sich am|wird am|abgebucht am|fällig am|faellig am)",
	)

	/** the day after a "next payment" phrase (within 60 characters), never in the past */
	fun next(text: String, today: LocalDate): LocalDate? {
		for (m in NEXT.findAll(text)) {
			val tail = text.substring(m.range.last + 1, minOf(text.length, m.range.last + 61))
			val found = dateIn(tail, today, future = true) ?: continue
			if (!found.isBefore(today)) return found
		}
		return null
	}

	private val MONTHS = mapOf(
		"jan" to 1, "januar" to 1, "january" to 1, "jän" to 1, "feb" to 2, "februar" to 2, "february" to 2, "mar" to 3, "mär" to 3, "märz" to 3, "maerz" to 3, "march" to 3,
		"apr" to 4, "april" to 4, "may" to 5, "mai" to 5, "jun" to 6, "juni" to 6, "june" to 6, "jul" to 7, "juli" to 7, "july" to 7, "aug" to 8, "august" to 8,
		"sep" to 9, "sept" to 9, "september" to 9, "oct" to 10, "okt" to 10, "oktober" to 10, "october" to 10, "nov" to 11, "november" to 11, "dec" to 12, "dez" to 12, "dezember" to 12, "december" to 12,
	)
	private const val MONTH = "(jan(?:uary|uar)?|jän|feb(?:ruary|ruar)?|mar(?:ch)?|mär(?:z)?|maerz|apr(?:il)?|may|mai|june?|juni|july?|juli|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|okt(?:ober)?|nov(?:ember)?|dec(?:ember)?|dez(?:ember)?)\\.?(?![a-zäöü])"

	/** the first date in a piece of text: ISO, 08.01.2027, 8 Jan 2027, 8. Januar 2027, Jan 8, 2027, Jan 8 */
	fun dateIn(text: String, today: LocalDate, future: Boolean): LocalDate? {
		data class Hit(val at: Int, val day: LocalDate)
		val hits = ArrayList<Hit>()
		fun add(at: Int, y: Int?, m: Int?, d: Int?) {
			if (m == null || d == null) return
			val year = when {
				y == null -> null
				y < 100 -> 2000 + y
				else -> y
			}
			if (year != null) runCatching { LocalDate.of(year, m, d) }.getOrNull()?.let { hits += Hit(at, it) }
			else {
				val guess = runCatching { LocalDate.of(today.year, m, d) }.getOrNull() ?: return
				hits += Hit(at, if (future && guess.isBefore(today)) guess.plusYears(1) else guess)
			}
		}
		Regex("\\b(\\d{4})-(\\d{2})-(\\d{2})\\b").findAll(text).forEach { add(it.range.first, it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3].toInt()) }
		Regex("\\b(\\d{1,2})\\.(\\d{1,2})\\.(\\d{2,4})?").findAll(text).forEach { m ->
			if (m.groupValues[3].isEmpty() && text.getOrNull(m.range.last + 1)?.isDigit() == true) return@forEach
			add(m.range.first, m.groupValues[3].toIntOrNull(), m.groupValues[2].toInt(), m.groupValues[1].toInt())
		}
		Regex("\\b(\\d{1,2})/(\\d{1,2})/(\\d{2,4})\\b").findAll(text).forEach { m ->
			val a = m.groupValues[1].toInt()
			val b = m.groupValues[2].toInt()
			// 13/01/2027 is day/month; 01/08/2027 is read the US way (month/day), as English mails write it
			if (a > 12) add(m.range.first, m.groupValues[3].toInt(), b, a) else add(m.range.first, m.groupValues[3].toInt(), a, b)
		}
		Regex("(?i)\\b(\\d{1,2})(?:st|nd|rd|th)?\\.?\\s+(?:of\\s+)?$MONTH(?:\\s+(\\d{4}))?").findAll(text).forEach { m ->
			add(m.range.first, m.groupValues[3].toIntOrNull(), MONTHS[m.groupValues[2].lowercase().trimEnd('.')], m.groupValues[1].toInt())
		}
		Regex("(?i)\\b$MONTH\\s+(\\d{1,2})(?:st|nd|rd|th)?\\b(?:,?\\s+(\\d{4}))?").findAll(text).forEach { m ->
			add(m.range.first, m.groupValues[3].toIntOrNull(), MONTHS[m.groupValues[1].lowercase().trimEnd('.')], m.groupValues[2].toInt())
		}
		return hits.minByOrNull { it.at }?.day
	}

}
