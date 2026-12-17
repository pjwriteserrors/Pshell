package dev.pshell.skin.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.KitChip
import dev.pshell.lib.ui.RoundIcon
import dev.pshell.lib.ui.Section
import dev.pshell.lib.ui.Segmented
import dev.pshell.lib.ui.Theme
import dev.pshell.skin.App
import dev.pshell.skin.data.Flag
import dev.pshell.skin.data.Inci
import dev.pshell.skin.data.Planner
import dev.pshell.skin.data.Reminder
import dev.pshell.skin.data.Repeat
import dev.pshell.skin.data.Slot
import dev.pshell.skin.data.Status
import java.time.LocalDate

private val REM_PRESETS = listOf(
	"Hair mask" to "hair_dryer_outline", "Face mask" to "face_mask_outline", "Peeling" to "spa_outline",
	"Nails" to "hand_back_left_outline", "Self-tan" to "sun_clock_outline", "Brows" to "content_cut",
)
private val TASK_PRESETS = listOf("Brush teeth" to "tooth_outline", "Floss" to "tooth_outline", "Lip balm" to "lotion_outline", "Face massage" to "spa_outline")
private val WHY = listOf("Skin irritated", "Forgot", "Ran out", "Not home", "Too tired")

@Composable
fun Sheets(app: App, nav: Nav, sheet: Sheet) {
	val repo = app.repo
	val products by repo.products.collectAsState()
	val profile by repo.profile.collectAsState()
	val routine by repo.routine.collectAsState()
	val days by repo.days.collectAsState()
	val c = Theme.colors
	dev.pshell.lib.ui.KitSheet({ nav.closeSheet() }) {
		when (sheet) {
			is Sheet.NotAll -> {
				val today = repo.today()
				val state = repo.slot(sheet.slot, today)
				val log = days[today] ?: repo.day(today)
				Title(sheet.slot.label)
				Gap(12.dp)
				for (id in state.ids) {
					val p = products[id] ?: continue
					StepRow(p, "", state.marks[id], null) { repo.cycle(sheet.slot, id) }
				}
				Section(tr("Why not"))
				Flow { for (w in WHY) KitChip(tr(w), on = log.why[sheet.slot] == w) { repo.setWhy(sheet.slot, if (log.why[sheet.slot] == w) null else w) } }
				Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					Btn(tr("All used"), { repo.markAll(sheet.slot, "d"); nav.sheet = null }, Modifier.weight(1f), primary = false)
					Btn(tr("Save"), {
						nav.sheet = null
						val now = repo.day(today)
						if (now.why[sheet.slot] == "Skin irritated") {
							val suspects = now.of(sheet.slot).keys.mapNotNull { products[it] }.filter { !it.task }
							val names = dev.pshell.skin.data.culprits(suspects, products.values.toList(), profile.avoid)
							if (names.isNotEmpty()) nav.sheet = Sheet.Culprit(suspects.map { it.id }, names)
						}
					}, Modifier.weight(1f))
				}
			}

			is Sheet.Reminder -> ReminderEditor(app, nav, sheet.id)

			is Sheet.Ing -> {
				val ing = Inci.find(sheet.name)
				val avoided = Inci.avoided(sheet.name, profile.avoid)
				val inProducts = products.values.filter { p -> !p.task && p.status != Status.Used && p.ings.any { Inci.norm(it) == Inci.norm(sheet.name) || ing != null && Inci.find(it) == ing || Inci.find(it)?.family?.equals(sheet.name, true) == true } }
				Title(ing?.name ?: sheet.name, ing?.fx?.joinToString(" · ") { tr(it) }?.ifEmpty { null } ?: if (ing == null && sheet.name !in Inci.FAMILIES) tr("Unknown ingredient") else null)
				if (ing != null && ing.flag != Flag.None) Warn(tr(ing.why))
				if (ing?.note?.isNotEmpty() == true) Warn(tr(ing.note))
				if (inProducts.isNotEmpty()) {
					Section(tr("In"))
					Flow { for (p in inProducts) dev.pshell.lib.ui.KitPill(p.name) }
				}
				Gap(16.dp)
				val label = ing?.name ?: sheet.name
				if (avoided) Btn(tr("Don't avoid"), {
					val drop = profile.avoid.filter { a -> Inci.avoided(label, listOf(a)) && (a.equals(label, true) || a.equals(sheet.name, true) || Inci.find(a) == ing) }
					repo.saveProfile(profile.copy(avoid = profile.avoid - drop.toSet()))
					nav.closeSheet()
				}, Modifier.fillMaxWidth(), primary = false, icon = "check")
				else Btn(tr("Avoid"), { repo.toggleAvoid(label); nav.closeSheet() }, Modifier.fillMaxWidth(), icon = "cancel")
			}

			is Sheet.Culprit -> {
				Title(tr("Avoid an ingredient?"), sheet.ids.mapNotNull { products[it]?.name }.joinToString(", "))
				Gap(8.dp)
				for (n in sheet.names) {
					val on = profile.avoid.any { it.equals(n, true) }
					val ing = Inci.find(n)
					SheetRow(n, ing?.takeIf { it.flag != Flag.None }?.why?.let { tr(it) }) { Toggle(on) { repo.toggleAvoid(n) } }
				}
				Btn(tr("Done"), { nav.sheet = null }, Modifier.padding(top = 14.dp).fillMaxWidth())
			}

			is Sheet.Days -> {
				val step = routine[sheet.slot].firstOrNull { it.p == sheet.id }
				val p = products[sheet.id]
				if (step == null || p == null) { nav.sheet = null; return@KitSheet }
				Title(p.name, sheet.slot.label + if (p.task) "" else " · " + tr("recommended %s", recText(p.rec)))
				Gap(16.dp)
				DayPick(step.days) { w -> repo.setDays(sheet.slot, p.id, if (w in step.days) step.days - w else step.days + w) }
				Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
					KitChip(tr("Every day")) { repo.setDays(sheet.slot, p.id, (0..6).toSet()) }
					KitChip(tr("Every other day")) { repo.setDays(sheet.slot, p.id, setOf(0, 2, 4, 6)) }
				}
				Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					Btn(tr("Remove"), { repo.removeStep(sheet.slot, p.id); nav.sheet = null }, Modifier.weight(1f), primary = false, icon = "minus_circle_outline")
					if (!p.task) Btn(tr("Product"), { nav.sheet = null; nav.push(Page.Product(p.id)) }, Modifier.weight(1f))
				}
			}

			is Sheet.AddTo -> {
				var custom by remember { mutableStateOf("") }
				val have = routine[sheet.slot].map { it.p }.toSet()
				val haveTasks = have.mapNotNull { products[it] }.filter { it.task }.map { it.name }
				Title(tr("Add to %s", sheet.slot.label.lowercase()))
				Section(tr("Without product"))
				Flow { for ((n, i) in TASK_PRESETS.filter { it.first !in haveTasks && tr(it.first) !in haveTasks }) KitChip(tr(n), icon = i) { repo.addTask(sheet.slot, tr(n), i); nav.sheet = null } }
				Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					Box(Modifier.weight(1f)) { Input(custom, { custom = it }, tr("Other step")) }
					RoundIcon("plus") { if (custom.isNotBlank()) { repo.addTask(sheet.slot, custom.trim(), "checkbox_marked_circle_outline"); nav.sheet = null } }
				}
				Section(tr("Products"))
				val list = products.values.filter { it.status == Status.Mine && !it.task && it.id !in have }.sortedBy { it.name }
				if (list.isEmpty()) Small(tr("All your products are in it"))
				for (p in list) Row(
					Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { repo.addStep(sheet.slot, p.id); nav.sheet = null }.padding(8.dp),
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
				) {
					ProductIcon(p, 42.dp)
					Column(Modifier.weight(1f)) {
						Text(p.name, color = c.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
						Small(listOf(p.brand, recText(p.rec)).filter { it.isNotEmpty() }.joinToString(" · "))
					}
					Glyph("plus", 22f, c.primary)
				}
			}

			is Sheet.ToRoutine -> {
				Title(tr("Add to routine"), products[sheet.id]?.name)
				Gap(8.dp)
				for (slot in listOf(Slot.Am, Slot.Pm, Slot.Sh)) SheetRow(slot.label, onClick = { repo.addStep(slot, sheet.id); nav.sheet = null; nav.go(TabId.Routine) }) {
					Glyph(slot.icon, 20f, slot.color())
				}
			}

			Sheet.Suggest -> {
				val plan = remember(routine, products, profile) { Planner.suggest(routine, products, profile.concerns) }
				val changes = remember(plan) { Planner.changes(routine, plan, products) }
				Title(tr("Suggested routine"), tr("Your products · %s", profile.concerns.joinToString(", ") { if (dev.pshell.lib.ui.Lang.de) tr(it) else tr(it).lowercase() }.ifEmpty { tr("no concerns set") }))
				for (slot in listOf(Slot.Am, Slot.Pm, Slot.Sh)) {
					SlotHead(slot)
					Text(
						plan[slot].mapNotNull { s -> products[s.p]?.takeIf { it.status == Status.Mine }?.let { it.name + if (s.days.size < 7) " (" + Planner.daysText(s.days) + ")" else "" } }.joinToString(" → ").ifEmpty { "–" },
						color = c.fg, style = Theme.text(13.5f),
					)
				}
				Section(tr("Changes"))
				if (changes.isEmpty()) Small(tr("Your routine already fits"))
				for (line in changes) Row(Modifier.padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					Glyph("swap_horizontal", 18f, PM)
					Text(line, color = c.fg, style = Theme.text(13.5f))
				}
				Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					Btn(tr("Keep mine"), { nav.sheet = null }, Modifier.weight(1f), primary = false)
					if (changes.isNotEmpty()) Btn(tr("Use this"), { repo.saveRoutine(plan); nav.sheet = null; repo.say(tr("Routine updated")) }, Modifier.weight(1f))
				}
			}

			is Sheet.Menu -> {
				val p = products[sheet.id] ?: run { nav.sheet = null; return@KitSheet }
				Title(p.name, p.brand)
				Gap(8.dp)
				if (p.status != Status.Mine) SheetRow(tr("Move to Mine"), onClick = { repo.setStatus(p.id, Status.Mine); nav.sheet = null }) { Glyph("check", 20f, c.fg) }
				if (p.status != Status.Wish) SheetRow(tr("Move to Wishlist"), onClick = { repo.setStatus(p.id, Status.Wish); nav.sheet = null }) { Glyph("heart_outline", 20f, c.fg) }
				if (p.status == Status.Mine) SheetRow(tr("Used up"), onClick = { repo.setStatus(p.id, Status.Used); nav.sheet = null; repo.say(tr("Used up · out of the routine")) }) { Glyph("archive_outline", 20f, c.fg) }
				SheetRow(tr("Delete"), onClick = { repo.deleteProduct(p.id); nav.sheet = null; nav.pop() }) { Glyph("delete_outline", 20f, BAD) }
			}
		}
	}
}

@Composable
private fun ReminderEditor(app: App, nav: Nav, id: String?) {
	val repo = app.repo
	val old = id?.let { i -> repo.reminders.value.firstOrNull { it.id == i } }
	var name by remember { mutableStateOf(old?.name.orEmpty()) }
	var icon by remember { mutableStateOf(old?.icon ?: "bell_outline") }
	var date by remember { mutableStateOf(old?.date ?: repo.today()) }
	var time by remember { mutableStateOf(old?.time ?: "20:00") }
	var rep by remember { mutableStateOf(old?.repeat ?: Repeat.Once) }
	var picker by remember { mutableStateOf(false) }
	var datePicker by remember { mutableStateOf(false) }
	val c = Theme.colors
	Title(old?.name ?: tr("Reminder"))
	Gap(12.dp)
	Flow { for ((n, i) in REM_PRESETS) KitChip(tr(n), on = name == tr(n), icon = i) { name = tr(n); icon = i } }
	Gap(10.dp)
	Input(name, { name = it }, tr("Name"))
	Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Box(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(c.surface2).clickable { datePicker = true }.padding(14.dp)) {
			Text(whenText(date).replaceFirstChar { it.uppercase() } + " · " + date.toString(), color = c.fg, style = Theme.text(15f, 600))
		}
		Box(Modifier.clip(RoundedCornerShape(16.dp)).background(c.surface2).clickable { picker = true }.padding(14.dp)) {
			Text(time, color = c.fg, style = Theme.text(15f, 700))
		}
	}
	Segmented(Repeat.entries.map { it.label }, rep.ordinal, { rep = Repeat.entries[it] }, Modifier.padding(top = 10.dp))
	Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		if (old != null) Btn(tr("Delete"), { repo.deleteReminder(old.id); nav.sheet = null }, Modifier.weight(1f), primary = false, icon = "delete_outline")
		Btn(tr("Save"), {
			if (name.isBlank()) return@Btn
			val icn = REM_PRESETS.firstOrNull { tr(it.first).equals(name.trim(), true) }?.second ?: old?.takeIf { it.name == name.trim() }?.icon ?: "bell_outline"
			repo.saveReminder(Reminder(old?.id ?: repo.newId(), name.trim(), icn, date, time, rep))
			nav.sheet = null
		}, Modifier.weight(1.3f), icon = "check")
	}
	if (picker) TimePickerDialog(time, { picker = false }) { time = it; picker = false }
	if (datePicker) {
		val context = androidx.compose.ui.platform.LocalContext.current
		androidx.compose.runtime.DisposableEffect(Unit) {
			val d = android.app.DatePickerDialog(context, { _, y, m, dd -> date = LocalDate.of(y, m + 1, dd); datePicker = false }, date.year, date.monthValue - 1, date.dayOfMonth)
			d.setOnCancelListener { datePicker = false }
			d.show()
			onDispose { d.setOnCancelListener(null); d.dismiss() }
		}
	}
}
