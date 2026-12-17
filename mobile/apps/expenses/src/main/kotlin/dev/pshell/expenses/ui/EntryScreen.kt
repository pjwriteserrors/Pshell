package dev.pshell.expenses.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.expenses.App
import dev.pshell.expenses.data.Calc
import dev.pshell.expenses.data.Group
import dev.pshell.expenses.data.Item
import dev.pshell.expenses.data.Overview
import dev.pshell.expenses.data.Say
import dev.pshell.expenses.data.day
import dev.pshell.expenses.data.jsonOf
import dev.pshell.lib.ui.Bar
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate

/** Mockup screen 3: one entry, what it costs, when it is due, its term and notice, its price history. */
@Composable
fun EntryScreen(app: App, nav: Nav, groupId: String, itemId: String) {
	val repo = app.repo
	val overview by repo.overview.collectAsState()
	val g = overview.group(groupId)
	val item = g?.item(itemId)
	if (g == null || item == null) {
		Body { PageHead("", { nav.pop() }) }
		return
	}
	val scope = rememberCoroutineScope()
	val today = LocalDate.now()
	var asking by remember { mutableStateOf<String?>(null) }
	val write = g.writable

	Body(onRefresh = { repo.refresh() }) {
		PageHead(item.name, { nav.pop() }) {
			if (write) IconBtn("pencil_outline") { nav.push(Page.Edit(g.id, item.id)) }
		}
		Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
			val big = if (item.source.isNotEmpty()) item.monthly else item.amount
			Text(Say.euro(big), color = Theme.colors.fg, style = Theme.text(46f, 700, (-1.5).sp))
			val line = buildList {
				add(if (item.source.isNotEmpty()) tr("monthly") else Say.interval(item.interval).lowercase())
				if (item.interval != "monthly" && item.source.isEmpty()) add(tr("%s a month", Say.euro(Calc.monthly(item.amount, item.interval))))
				if (g.shared) add(tr("your part %s", Say.euro(item.part)))
			}.joinToString(" · ")
			Text(line, Modifier.padding(top = 2.dp), color = Theme.colors.muted, style = Theme.text(13f), textAlign = TextAlign.Center)
		}
		Mini {
			var first = true
			fun once(): Boolean = first.also { first = false }
			if (item.source.isNotEmpty()) MiniRow(tr("Amount from"), Say.source(item.source), icon = "lightning_bolt", first = once())
			MiniRow(tr("Due on"), if (item.paused != null) tr("Paused") else Calc.dueText(item, today), icon = "calendar_month", first = once())
			MiniRow(tr("Reminder"), Say.remind(item.remind), icon = "bell_outline", first = once(), onClick = if (write) ({ asking = "remind" }) else null)
			if (item.termEnd != null) {
				val term = item.termDay
				MiniRow(tr("Term until"), listOfNotNull(term?.let { Say.date(it, today) }, if (item.ended) tr("ended") else Say.then(item.renewMonths)).joinToString(" · "), icon = "file_document_outline", first = once())
				if (item.noticeDays > 0) {
					val cancel = item.cancelDay
					val text = if (cancel != null) tr("%s · by %s", Say.notice(item.noticeDays), Say.date(cancel, today)) else Say.notice(item.noticeDays)
					val color = when (item.notice) {
						"late" -> Theme.colors.red
						"soon" -> Theme.colors.amber
						else -> if (cancel != null && !cancel.isAfter(today.plusDays(60))) Theme.colors.amber else null
					}
					MiniRow(tr("Notice period"), if (item.notice == "late") tr("Too late · renews %s", term?.let { Say.date(it, today) }.orEmpty()) else text, icon = "alert_circle_outline", first = once(), valueColor = color)
				}
			}
			if (g.shared) MiniRow(tr("Own split"), icon = "percent", first = once()) {
				Switch(item.split != null) { on ->
					if (on) asking = "split" else scope.launch { repo.changeItem(g.id, item.id, jsonOf("split" to null)) }
				}
			}
			if (item.note.isNotBlank()) MiniRow(item.note, icon = "note_text_outline", first = once())
		}
		if (g.shared && item.split != null) {
			Opt(Modifier.padding(bottom = 12.dp)) {
				val ownerShare = 100 - item.split.filterKeys { it != g.owner }.values.sum()
				Pill("${if (g.owner == overview.me) tr("You") else g.owner} ${Say.pct(ownerShare)}") { if (write) asking = "split" }
				for ((user, pct) in item.split) Pill("${if (user == overview.me) tr("You") else user} ${Say.pct(pct)}") { if (write) asking = "split" }
			}
		}
		val history = remember(item.prices) { Calc.history(item.prices, today) }
		if (history.isNotEmpty() && item.source.isEmpty()) {
			Label(tr("Price history"))
			Card(modifier = Modifier) {
				for (row in history) Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					Text(row.label, Modifier.width(84.dp), color = Theme.colors.muted, style = Theme.text(13f), maxLines = 1)
					Bar(row.fraction, Modifier.weight(1f))
					Text(Say.euro(row.amount) + if (row.interval != item.interval) " " + Say.interval(row.interval).lowercase() else "", color = Theme.colors.fg, style = Theme.text(13f, 700), maxLines = 1)
				}
			}
		}
		if (write) Opt(Modifier.padding(top = 4.dp)) {
			Pill(if (item.paused != null) tr("Resume") else tr("Pause"), icon = if (item.paused != null) "play_circle_outline" else "pause_circle_outline") {
				scope.launch { repo.pause(g.id, item) }
			}
			if (item.source.isEmpty()) Pill(tr("New amount from"), icon = "history") { asking = "price" }
			Pill(tr("Delete"), icon = "delete_outline", color = Theme.colors.red) { asking = "delete" }
		}
	}

	when (asking) {
		"remind" -> Choose(tr("Reminder"), Say.reminders, item.remind, Say::remind, { asking = null }) { days ->
			scope.launch { repo.changeItem(g.id, item.id, jsonOf("remind" to days)) }
		}
		"split" -> SplitAsk(g, item, overview, { asking = null }) { split ->
			scope.launch { repo.changeItem(g.id, item.id, jsonOf("split" to split)) }
		}
		"price" -> PriceAsk(item, { asking = null }) { amount, interval, since ->
			scope.launch { repo.changeItem(g.id, item.id, jsonOf("amount" to amount, "interval" to interval, "since" to since)) }
		}
		"delete" -> Ask(tr("Delete “%s”?", item.name), tr("Delete"), {
			asking = null
			scope.launch { if (repo.deleteItem(g.id, item.id)) nav.pop() }
		}, { asking = null })
	}
}

/** an entry's own split: what each member carries in % (the owner the rest) */
@Composable
private fun SplitAsk(g: Group, item: Item, overview: Overview, onDismiss: () -> Unit, onDone: (Map<String, Double>) -> Unit) {
	val values = remember { mutableStateMapOf<String, String>().apply { g.members.forEach { put(it.user, Say.plain((item.split ?: g.split)[it.user] ?: 0.0)) } } }
	val sum = values.values.sumOf { it.replace(',', '.').toDoubleOrNull() ?: 0.0 }
	Ask(tr("Own split"), tr("Save"), {
		if (sum <= 100) {
			onDone(values.mapValues { it.value.replace(',', '.').toDoubleOrNull()?.coerceIn(0.0, 100.0) ?: 0.0 })
			onDismiss()
		}
	}, onDismiss, enabled = sum <= 100) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Text(if (g.owner == overview.me) tr("You") else g.owner, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f, 600))
			Text(Say.pct((100 - sum).coerceAtLeast(0.0)), color = if (sum > 100) Theme.colors.red else Theme.colors.fg, style = Theme.text(15f, 700))
		}
		for (member in g.members) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Text(if (member.user == overview.me) tr("You") else member.user, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1)
			Field(values[member.user].orEmpty(), { values[member.user] = it }, "0", Modifier.width(110.dp), keyboard = KeyboardType.Decimal)
			Text("%", color = Theme.colors.muted, style = Theme.text(15f, 600))
		}
	}
}

/** "New amount from": a price from a day on (the months before keep the old one) */
@Composable
private fun PriceAsk(item: Item, onDismiss: () -> Unit, onDone: (Double, String, LocalDate) -> Unit) {
	val context = LocalContext.current
	var amount by remember { mutableStateOf(Say.plain(item.amount)) }
	var interval by remember { mutableStateOf(item.interval) }
	var since by remember { mutableStateOf(LocalDate.now()) }
	val value = amount.replace(',', '.').toDoubleOrNull()
	Ask(tr("New amount from"), tr("Save"), {
		if (value != null) {
			onDone(value, interval, since)
			onDismiss()
		}
	}, onDismiss, enabled = value != null && (value != item.amount || interval != item.interval)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Field(amount, { amount = it }, "0", Modifier.weight(1f), keyboard = KeyboardType.Decimal)
			Text("€", color = Theme.colors.muted, style = Theme.text(16f, 600))
		}
		Opt { for (each in Say.intervals) Pill(Say.every(each), on = each == interval) { interval = each } }
		Opt { Pill(tr("From %s", Say.date(since)), icon = "calendar_month") { pickDate(context, since) { since = it } } }
	}
}

/** What the entry editor holds; [body] is what core takes (the portal's itemDialog). */
class Form(item: Item?, group: Group?) {
	var name by mutableStateOf(item?.name.orEmpty())
	var amount by mutableStateOf(item?.let { Say.plain(it.amount) }.orEmpty())
	var interval by mutableStateOf(item?.interval ?: "monthly")
	var source by mutableStateOf(item?.source.orEmpty())
	var due by mutableStateOf((item?.next ?: item?.due)?.let(::day))
	var remind by mutableStateOf(item?.remind ?: 1)
	var termEnd by mutableStateOf(item?.termEnd?.let(::day))
	var noticeDays by mutableStateOf(item?.noticeDays ?: 0)
	var renewMonths by mutableStateOf(item?.renewMonths ?: 12)
	var note by mutableStateOf(item?.note.orEmpty())
	var own by mutableStateOf(item?.split != null)
	val split = mutableStateMapOf<String, String>().apply { group?.members?.forEach { put(it.user, Say.plain((item?.split ?: group.split)[it.user] ?: 0.0)) } }
	var since by mutableStateOf(LocalDate.now())
	private val before = item

	val value: Double? get() = amount.trim().replace(',', '.').toDoubleOrNull()

	/** the price changes (an existing entry): it holds from [since] */
	val priceChanged: Boolean get() = before != null && source.isEmpty() && (value != before.amount || interval != before.interval)

	val ok: Boolean get() = name.isNotBlank() && (source.isNotEmpty() || value != null) && splitSum <= 100

	val splitSum: Double get() = split.values.sumOf { it.replace(',', '.').toDoubleOrNull() ?: 0.0 }

	fun body(group: Group?): JsonObject {
		val out = LinkedHashMap<String, Any?>()
		out["name"] = name.trim()
		out["note"] = note.trim()
		out["source"] = source
		out["due"] = due?.toString()
		out["remind"] = if (due != null) remind else 0
		out["term_end"] = termEnd?.toString()
		out["notice_days"] = if (termEnd != null) noticeDays else 0
		out["renew_months"] = if (termEnd != null) renewMonths else 0
		if (source.isEmpty()) {
			out["amount"] = value ?: 0.0
			out["interval"] = interval
			if (priceChanged) out["since"] = since.toString()
		} else if (before == null) out["amount"] = 0
		if (group != null && group.shared) out["split"] = if (own) split.mapValues { it.value.replace(',', '.').toDoubleOrNull()?.coerceIn(0.0, 100.0) ?: 0.0 } else null
		return JsonObject(out.mapValues { (_, v) -> if (v == null) JsonNull else dev.pshell.expenses.data.json(v) })
	}
}

/** The fields (mockup screen 6's `.field`s); [full] with term, notice, source, split and note. */
@Composable
private fun FormFields(form: Form, group: Group?, overview: Overview, full: Boolean) {
	val context = LocalContext.current
	var picking by remember { mutableStateOf<String?>(null) }
	FieldInput(tr("Name"), form.name, { form.name = it })
	if (overview.power != null && full) FieldBox(tr("Amount from"), Say.source(form.source), onClick = { picking = "source" })
	if (form.source.isEmpty()) Two(
		{ FieldInput(tr("Amount"), form.amount, { form.amount = it }, it, keyboard = KeyboardType.Decimal, suffix = " €") },
		{ FieldBox(tr("Every"), Say.every(form.interval), it, onClick = { picking = "interval" }) },
	)
	if (form.priceChanged) FieldBox(tr("New amount from"), Say.date(form.since), onClick = { pickDate(context, form.since) { form.since = it } })
	Two(
		{
			val due = form.due
			val text = when {
				due == null -> ""
				form.interval == "monthly" || form.source.isNotEmpty() -> Say.ordinal(due.dayOfMonth)
				form.interval == "weekly" -> Say.dayName(due)
				else -> Say.date(due)
			}
			FieldBox(tr("Due on"), text, it, onClick = { pickDate(context, form.due) { day -> form.due = day } })
		},
		{ FieldBox(tr("Reminder"), if (form.due == null) "" else Say.remind(form.remind), it, onClick = { if (form.due != null) picking = "remind" }) },
	)
	if (!full) return
	Two(
		{ FieldBox(tr("Term until"), form.termEnd?.let { Say.date(it) }.orEmpty(), it, onClick = { pickDate(context, form.termEnd) { day -> form.termEnd = day } }) },
		{ FieldBox(tr("Notice period"), if (form.termEnd == null) "" else Say.notice(form.noticeDays), it, onClick = { if (form.termEnd != null) picking = "notice" }) },
	)
	if (form.termEnd != null) FieldBox(tr("Then"), Say.renew(form.renewMonths), onClick = { picking = "renew" })
	if (form.due != null || form.termEnd != null) Opt(Modifier.padding(bottom = 8.dp)) {
		if (form.due != null) Pill(tr("No due day"), icon = "close") { form.due = null }
		if (form.termEnd != null) Pill(tr("No term"), icon = "close") { form.termEnd = null }
	}
	if (group != null && group.shared) {
		Mini { MiniRow(tr("Own split"), icon = "percent", first = true) { Switch(form.own) { form.own = it } } }
		if (form.own) Card(modifier = Modifier) {
			Row(verticalAlignment = Alignment.CenterVertically) {
				Text(if (group.owner == overview.me) tr("You") else group.owner, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f, 600))
				Text(Say.pct((100 - form.splitSum).coerceAtLeast(0.0)), color = if (form.splitSum > 100) Theme.colors.red else Theme.colors.fg, style = Theme.text(15f, 700))
			}
			for (member in group.members) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Text(if (member.user == overview.me) tr("You") else member.user, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1)
				Field(form.split[member.user].orEmpty(), { form.split[member.user] = it }, "0", Modifier.width(110.dp), keyboard = KeyboardType.Decimal)
				Text("%", color = Theme.colors.muted, style = Theme.text(15f, 600))
			}
		}
	}
	FieldInput(tr("Note"), form.note, { form.note = it })

	when (picking) {
		"interval" -> Choose(tr("Every"), Say.intervals, form.interval, Say::every, { picking = null }) { form.interval = it }
		"remind" -> Choose(tr("Reminder"), Say.reminders, form.remind, Say::remind, { picking = null }) { form.remind = it }
		"notice" -> Choose(tr("Notice period"), Say.notices, form.noticeDays, Say::notice, { picking = null }) { form.noticeDays = it }
		"renew" -> Choose(tr("Then"), Say.renewals, form.renewMonths, Say::renew, { picking = null }) { form.renewMonths = it }
		"source" -> {
			val power = overview.power
			Choose(tr("Amount from"), listOf("", "power_monthly", "power_forecast"), form.source, { s ->
				Say.source(s) + when (s) {
					"power_monthly" -> power?.monthly?.let { " · " + Say.euro(it) }.orEmpty()
					"power_forecast" -> power?.forecast?.let { " · " + Say.euro(it) }.orEmpty()
					else -> ""
				}
			}, { picking = null }) { form.source = it }
		}
	}
}

/** The pencil of an entry: every field. */
@Composable
fun EditScreen(app: App, nav: Nav, groupId: String, itemId: String) {
	val repo = app.repo
	val overview by repo.overview.collectAsState()
	val g = overview.group(groupId)
	val item = g?.item(itemId)
	if (g == null || item == null) {
		Body { PageHead("", { nav.pop() }) }
		return
	}
	val form = remember(itemId) { Form(item, g) }
	val scope = rememberCoroutineScope()
	var busy by remember { mutableStateOf(false) }
	Body {
		PageHead(item.name, { nav.pop() }, icon = "close") {
			Btn(tr("Save"), {
				if (!form.ok || busy) return@Btn
				busy = true
				scope.launch {
					if (repo.changeItem(g.id, item.id, form.body(g))) nav.pop()
					busy = false
				}
			}, height = 38.dp, enabled = form.ok && !busy)
		}
		FormFields(form, g, overview, full = true)
	}
}

/** Mockup screen 6: a new entry, from a mail (prefilled) or by hand; the group picked below. */
@Composable
fun NewScreen(app: App, nav: Nav, page: Page.New) {
	val repo = app.repo
	val overview by repo.overview.collectAsState()
	val writable = overview.groups.filter { it.writable }
	var groupId by remember { mutableStateOf(page.group ?: repo.prefs.getString("last-group", null)?.takeIf { id -> writable.any { it.id == id } } ?: writable.firstOrNull()?.id) }
	val g = groupId?.let { overview.group(it) }
	val draft = page.draft
	val form = remember(page) {
		Form(null, g).apply {
			if (draft != null) {
				name = draft.name
				amount = draft.amount?.let(Say::plain).orEmpty()
				interval = draft.interval
				due = draft.next
			}
		}
	}
	val scope = rememberCoroutineScope()
	var busy by remember { mutableStateOf(false) }
	var more by remember { mutableStateOf(false) }
	var newGroup by remember { mutableStateOf(false) }

	Body {
		PageHead(tr("New entry"), { nav.pop() }, icon = "close") {
			Btn(tr("Add"), {
				val target = g ?: return@Btn
				if (!form.ok || busy) return@Btn
				busy = true
				scope.launch {
					val id = repo.addItem(target.id, form.body(target))
					if (id != null) {
						repo.prefs.edit().putString("last-group", target.id).apply()
						nav.replace(Page.Group(target.id))
						nav.push(Page.Entry(target.id, id))
					}
					busy = false
				}
			}, height = 38.dp, enabled = form.ok && g != null && !busy)
		}
		if (page.mail != null) MailCard(page.mail.from.ifEmpty { draft?.sender.orEmpty() }, page.mail.subject, draft?.summary().orEmpty(), page.mail.body, draft)
		FormFields(form, g, overview, full = more)
		if (!more) Opt(Modifier.padding(bottom = 4.dp)) { Pill(tr("Term, notice, note"), icon = "plus") { more = true } }
		Label(tr("Group"))
		Opt {
			for (each in writable) Pill(each.name, on = each.id == groupId) {
				groupId = each.id
				form.split.clear()
				each.members.forEach { form.split[it.user] = Say.plain(each.split[it.user] ?: 0.0) }
			}
			Pill("", icon = "plus") { newGroup = true }
		}
	}
	if (newGroup) {
		var name by remember { mutableStateOf("") }
		Ask(tr("New group"), tr("Create"), {
			if (name.isNotBlank()) {
				newGroup = false
				scope.launch { repo.addGroup(name.trim(), "currency_eur", Calc.COLORS[overview.groups.size % Calc.COLORS.size])?.let { groupId = it } }
			}
		}, { newGroup = false }, enabled = name.isNotBlank()) {
			Field(name, { name = it }, tr("Name"))
		}
	}
}

/** `.mail`: where the entry came from */
@Composable
private fun MailCard(from: String, subject: String, summary: String, body: String = "", draft: dev.pshell.expenses.data.MailDraft? = null) {
	Column(Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface2).padding(horizontal = 14.dp, vertical = 12.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			Glyph("email_outline", 14f, Theme.colors.muted)
			Text(from.ifEmpty { tr("Mail") }, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
		}
		if (subject.isNotBlank()) Text(subject, Modifier.padding(vertical = 2.dp), color = Theme.colors.fg, style = Theme.text(14f, 700), maxLines = 2)
		if (summary.isNotBlank()) Text(summary, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
		// what was found, marked in the mail's own words: a wrong amount shows before saving
		val excerpt = remember(body, draft) { dev.pshell.expenses.data.MailMarks.excerpt(body, draft) }
		if (excerpt != null) {
			val mark = Theme.colors.primary
			Text(
				androidx.compose.ui.text.buildAnnotatedString {
					append(excerpt.text)
					for (range in excerpt.marks) addStyle(androidx.compose.ui.text.SpanStyle(background = mark.copy(alpha = 0.28f), color = Theme.colors.fg, fontWeight = androidx.compose.ui.text.font.FontWeight(700)), range.first, range.last + 1)
				},
				Modifier.padding(top = 8.dp), color = Theme.colors.muted, style = Theme.text(12.5f).copy(lineHeight = 18.sp), maxLines = 6,
			)
		}
	}
}
