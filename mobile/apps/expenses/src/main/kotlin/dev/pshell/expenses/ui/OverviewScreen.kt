package dev.pshell.expenses.ui

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import dev.pshell.expenses.App
import dev.pshell.expenses.data.Calc
import dev.pshell.expenses.data.Due
import dev.pshell.expenses.data.Group
import dev.pshell.expenses.data.Overview
import dev.pshell.expenses.data.Say
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

/** Mockup screen 1: your part of the month against the income, the groups, twelve months. */
@Composable
fun OverviewScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val overview by repo.overview.collectAsState()
	val scope = rememberCoroutineScope()
	var menu by remember { mutableStateOf(false) }
	var income by remember { mutableStateOf(false) }

	Body(onRefresh = { repo.refresh() }) {
		dev.pshell.lib.ui.PageHeader(tr("Expenses"), Modifier.padding(bottom = 6.dp), actions = listOf(
			dev.pshell.lib.ui.HeaderAction("plus") { menu = true },
			dev.pshell.lib.ui.HeaderAction("cog_outline") { nav.push(Page.Settings) },
		))
		if (overview.groups.isEmpty()) {
			if (overview.loaded) dev.pshell.lib.ui.EmptyState("wallet_outline", tr("No expenses yet"))
			return@Body
		}
		Hero(overview) { income = true }
		// the groups as a bento of tiles in their colours
		Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
			overview.groups.withIndex().chunked(2).forEach { pair ->
				Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					for ((index, g) in pair) GroupTile(g, index, Modifier.weight(1f)) { nav.push(Page.Group(g.id)) }
					if (pair.size == 1) Spacer(Modifier.weight(1f))
				}
			}
		}
		overview.power?.takeIf { it.monthly != null || it.forecast != null }?.let { power ->
			dev.pshell.lib.ui.KitCard(Modifier.padding(top = 12.dp)) {
				dev.pshell.lib.ui.Label(tr("Electricity"), icon = "lightning_bolt")
				power.monthly?.let { Text(Say.euro(it) + " " + tr("a month"), Modifier.padding(top = 4.dp), color = Theme.colors.fg, style = Theme.text(22f, 750, (-0.5).sp)) }
				power.forecast?.let { Text(tr("Forecast %s", Say.euro(it)), Modifier.padding(top = 2.dp), color = Theme.colors.muted, style = Theme.text(13f)) }
			}
		}
		// the energy use itself lives in Smart Home
		LinkRow("home_lightbulb_outline", tr("Energy use"), "Smart Home", Modifier.padding(top = 10.dp)) { shell.openApp("dev.pshell.smarthome", "tab", "energy") }
		if (overview.months.isNotEmpty()) {
			dev.pshell.lib.ui.Section(tr("Twelve months"))
			Card(modifier = Modifier) {
				Months(overview.months, Calc.bars(overview.months))
			}
		}
	}
	if (menu) dev.pshell.lib.ui.KitSheet({ menu = false }) {
		if (overview.groups.any { it.writable }) dev.pshell.lib.ui.SheetOption(tr("New entry"), false, { menu = false; nav.push(Page.New()) }, first = true)
		dev.pshell.lib.ui.SheetOption(tr("New group"), false, { menu = false; nav.push(Page.Look(null)) }, first = overview.groups.none { it.writable })
	}
	if (income) AskNumber(tr("Net income a month"), overview.income, "€", { income = false }, allowEmpty = true) { value ->
		scope.launch { repo.setIncome(value) }
	}
}

/** `.hero`: your part of the month as the one big number, the change against last month, the groups' bar */
@Composable
private fun Hero(overview: Overview, onIncome: () -> Unit) {
	dev.pshell.lib.ui.Hero(onClick = onIncome) {
		dev.pshell.lib.ui.Label(tr("Your part · %s", Say.monthName(YearMonth.now().toString())), icon = "wallet_outline")
		Row(Modifier.padding(top = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.Bottom) {
			dev.pshell.lib.ui.BigNumber(Say.euro(overview.part), size = 44f)
			overview.income?.let { Text("  " + tr("of %s", Say.euro(it)), Modifier.padding(bottom = 6.dp), color = Theme.colors.muted, style = Theme.text(15f, 600)) }
		}
		val change = Calc.change(overview.months)
		if (change != null && kotlin.math.abs(change) >= 0.005) dev.pshell.lib.ui.KitPill(
			tr("%s vs last month", (if (change > 0) "+" else "−") + Say.euro(kotlin.math.abs(change))),
			if (change > 0) dev.pshell.lib.ui.Tone.Warn else dev.pshell.lib.ui.Tone.Ok,
			if (change > 0) "trending_up" else "trending_down",
		)
		Stack(stackOf(Calc.stack(overview)), Modifier.padding(top = 14.dp, bottom = 8.dp))
		Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
			Legend(tr("Spent"), Say.euro(overview.part))
			val left = overview.left
			when {
				left == null -> Legend(tr("A year"), Say.euro(overview.yearly))
				left < 0 -> Legend(tr("Short"), Say.euro(-left))
				else -> Legend(tr("Left"), Say.euro(left))
			}
		}
	}
}

/** a group as a tile: its icon in its colour, your part big, how many entries */
@Composable
private fun GroupTile(g: Group, index: Int, modifier: Modifier, onClick: () -> Unit) {
	val color = groupColor(g.color, Theme.colors, index)
	Column(
		modifier.height(132.dp).clip(RoundedCornerShape(26.dp)).background(color.copy(alpha = 0.14f).compositeOver(Theme.colors.surface)).clickable(onClick = onClick).padding(14.dp),
	) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Box(Modifier.size(34.dp).clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
				dev.pshell.lib.ui.Glyph(g.icon.ifEmpty { "currency_eur" }, 18f, color)
			}
			Spacer(Modifier.weight(1f))
			if (g.shared || !g.mine) dev.pshell.lib.ui.Glyph("account_multiple_outline", 16f, Theme.colors.muted)
		}
		Spacer(Modifier.weight(1f))
		Text(Say.euro(g.part), color = Theme.colors.fg, style = Theme.text(22f, 750, (-0.6).sp), maxLines = 1)
		Text(g.name, color = Theme.colors.muted, style = Theme.text(12.5f, 550), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
	}
}

@Composable
private fun Legend(key: String, value: String) {
	Text(
		buildAnnotatedString {
			append("$key ")
			withStyle(SpanStyle(color = Theme.colors.fg, fontWeight = FontWeight(700))) { append(value) }
		},
		color = Theme.colors.muted, style = Theme.text(12f),
	)
}

/** a group on the overview: "6 entries · shared with EV", your part of the whole */
@Composable
private fun GroupLine(g: Group, index: Int, me: String, onClick: () -> Unit) {
	val color = groupColor(g.color, Theme.colors, index)
	val entries = trn(g.items.size, "%d entry", "%d entries")
	val with = when {
		!g.mine -> if (g.access == "read") tr("%s's · to read", g.owner) else tr("%s's", g.owner)
		g.shared -> tr("shared with %s", g.members.joinToString(", ") { Say.initials(it.user) })
		else -> null
	}
	GroupRow(
		g.icon.ifEmpty { "currency_eur" }, g.name, { Line(listOfNotNull(entries, with).joinToString(" · ")) },
		Say.euro(g.part), of = if (kotlin.math.abs(g.part - g.total) > 0.005) Say.euro(g.total) else null, color = color, onClick = onClick,
	)
}

/** Mockup screen 4: notice periods, what is due this week and later. */
@Composable
fun DueScreen(app: App, nav: Nav) {
	val repo = app.repo
	val overview by repo.overview.collectAsState()
	val today = LocalDate.now()
	val notices = remember(overview, today) { Calc.notices(overview.groups, today) }
	val (week, later) = remember(overview, today) { Calc.split(overview.upcoming, today) }
	val debits by repo.debits.collectAsState()
	LaunchedEffect(Unit) { repo.refreshDebits() }

	Body(onRefresh = { repo.refresh(); repo.refreshDebits() }) {
		dev.pshell.lib.ui.PageHeader(tr("Due"), Modifier.padding(bottom = 6.dp))
		if (notices.isNotEmpty()) {
			Label(tr("Notice periods"))
			Card(tight = true) {
				for (row in notices) {
					val tone = when {
						row.late -> Theme.colors.red
						Calc.noticeWarn(row) -> Theme.colors.amber
						else -> null
					}
					GroupRow(
						Calc.icon(row.item.name, row.group.icon), row.item.name, { Line(Calc.noticeLine(row, today)) }, "", color = tone,
						onClick = { nav.push(Page.Entry(row.group.id, row.item.id)) },
						end = { Tag(Calc.noticeTag(row), if (row.late) TagKind.Bad else if (Calc.noticeWarn(row)) TagKind.Warn else TagKind.Plain) },
					)
				}
			}
		}
		if (week.isEmpty() && later.isEmpty() && notices.isEmpty() && debits.isEmpty() && overview.loaded) dev.pshell.lib.ui.EmptyState("calendar_check_outline", tr("Nothing due"))
		if (week.isNotEmpty()) {
			Day(tr("THIS WEEK"))
			Card(tight = true) { for (due in week) DueLine(overview, due) { nav.push(Page.Entry(due.group, due.item)) } }
		}
		if (later.isNotEmpty()) {
			Day(tr("LATER"))
			Card(tight = true) { for (due in later) DueLine(overview, due) { nav.push(Page.Entry(due.group, due.item)) } }
		}
		// what was debited this week before today (was "Debited this week" on Calendar's Today)
		if (debits.isNotEmpty()) {
			Day(tr("DEBITED THIS WEEK"))
			Card(tight = true) { for (due in debits) DueLine(overview, due) { nav.push(Page.Entry(due.group, due.item)) } }
		}
	}
}

/** `.day` */
@Composable
private fun Day(text: String) {
	Text(text, Modifier.padding(start = 6.dp, end = 6.dp, top = 12.dp, bottom = 4.dp), color = Theme.colors.muted, style = Theme.text(11.5f, 700))
}

@Composable
private fun DueLine(overview: Overview, due: Due, onClick: () -> Unit) {
	val fallback = overview.group(due.group)?.icon.orEmpty().ifEmpty { due.icon }
	// a day timeline: the date as a column, the payment as the card beside it
	Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
		Column(Modifier.width(46.dp), horizontalAlignment = Alignment.CenterHorizontally) {
			Text(due.date.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Lang.locale).uppercase(), color = Theme.colors.muted, style = Theme.text(10.5f, 700))
			Text(due.date.dayOfMonth.toString(), color = Theme.colors.fg, style = Theme.text(20f, 750, (-0.4).sp))
		}
		Box(Modifier.weight(1f)) {
			GroupRow(
				Calc.icon(due.name, fallback), due.name, { Line(due.groupName) }, Say.euro(due.part),
				of = if (kotlin.math.abs(due.part - due.amount) > 0.005) Say.euro(due.amount) else null, onClick = onClick,
			)
		}
	}
}
