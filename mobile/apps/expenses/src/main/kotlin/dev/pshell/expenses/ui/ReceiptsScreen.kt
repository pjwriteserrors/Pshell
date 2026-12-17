package dev.pshell.expenses.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.expenses.App
import dev.pshell.expenses.data.Receipt
import dev.pshell.expenses.data.Say
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import java.time.LocalDate
import java.time.format.TextStyle

/** Receipts: what Kitchen saved after shopping ("Save to Expenses"), this month's sum and by store. */
@Composable
fun ReceiptsScreen(app: App, shell: Shell) {
	val repo = app.repo
	val receipts by repo.receipts.collectAsState()
	var open by remember { mutableStateOf<Receipt?>(null) }
	LaunchedEffect(Unit) { repo.refreshReceipts() }
	val month = LocalDate.now().withDayOfMonth(1)
	val thisMonth = remember(receipts) { receipts.filter { !it.day.isBefore(month) } }

	Body(onRefresh = { repo.refreshReceipts() }) {
		dev.pshell.lib.ui.PageHeader(tr("Receipts"), Modifier.padding(bottom = 6.dp), actions = listOf(
			// scanning a receipt lives in Kitchen (Shop › receipt)
			dev.pshell.lib.ui.HeaderAction("camera_outline") { shell.openApp("dev.pshell.kitchen", "open", "receipt") },
		))
		if (receipts.isEmpty()) {
			dev.pshell.lib.ui.EmptyState("receipt", tr("No receipts"))
			return@Body
		}
		dev.pshell.lib.ui.KitCard(Modifier.padding(top = 4.dp)) {
			dev.pshell.lib.ui.Label(month.month.getDisplayName(TextStyle.FULL, Lang.locale), icon = "cart_outline")
			Text(Say.euro(thisMonth.sumOf { it.total }), Modifier.padding(top = 4.dp), color = Theme.colors.fg, style = Theme.text(28f, 750, (-0.8).sp))
			Text(tr("Your part %s", Say.euro(thisMonth.sumOf { it.part })), Modifier.padding(top = 2.dp), color = Theme.colors.muted, style = Theme.text(13f))
		}
		val stores = remember(thisMonth) { Receipt.byStore(thisMonth) }
		if (stores.size > 1) {
			dev.pshell.lib.ui.Section(tr("By store"))
			Card(tight = true) {
				val total = thisMonth.sumOf { it.total }.coerceAtLeast(0.01)
				for ((store, sum) in stores) Row(Modifier.padding(horizontal = 10.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					Text(store, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14f, 600), maxLines = 1)
					Box(Modifier.width(90.dp).height(7.dp).clip(RoundedCornerShape(4.dp)).background(Theme.colors.surface3)) {
						Box(Modifier.fillMaxWidth((sum / total).toFloat().coerceIn(0f, 1f)).height(7.dp).background(Theme.colors.primary))
					}
					Text(Say.euro(sum), Modifier.width(76.dp), color = Theme.colors.fg, style = Theme.text(13.5f, 600), textAlign = TextAlign.End)
				}
			}
		}
		dev.pshell.lib.ui.Section(tr("Kitchen"))
		Card(tight = true) {
			for (r in receipts.take(60)) GroupRow(
				"cart_outline", r.store.ifEmpty { tr("Receipt") },
				{ Line(Say.short(r.day) + " · " + trn(r.lines.size, "%d item", "%d items") + " · " + if (r.split == "house") tr("Household") else tr("Me")) },
				Say.euro(r.total), onClick = { open = r },
			)
		}
	}
	open?.let { r ->
		dev.pshell.lib.ui.KitSheet({ open = null }, r.store.ifEmpty { tr("Receipt") }) {
			Text(Say.short(r.day) + " · " + Say.euro(r.total), Modifier.padding(bottom = 10.dp), color = Theme.colors.muted, style = Theme.text(13.5f))
			for (line in r.lines) Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Text(line.name, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14f), maxLines = 1)
				Text(Say.euro(line.price), color = Theme.colors.muted, style = Theme.text(14f))
			}
			if (r.lines.isEmpty()) Column { dev.pshell.lib.ui.EmptyState("receipt", tr("No items")) }
		}
	}
}
