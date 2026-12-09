package dev.pshell.expenses.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.pshell.expenses.App
import dev.pshell.expenses.data.Calc
import dev.pshell.expenses.data.Group
import dev.pshell.expenses.data.Say
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Palette
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch

/** Mockup screen 2: a group's entries, your part and the whole. */
@Composable
fun GroupScreen(app: App, nav: Nav, id: String) {
	val repo = app.repo
	val overview by repo.overview.collectAsState()
	val index = overview.groups.indexOfFirst { it.id == id }
	val g = overview.groups.getOrNull(index)
	if (g == null) {
		Body { PageHead("", { nav.pop() }) }
		return
	}
	val scope = rememberCoroutineScope()
	var menu by remember { mutableStateOf(false) }
	var asking by remember { mutableStateOf<String?>(null) }
	val color = groupColor(g.color, Theme.colors, index)

	Box(Modifier.fillMaxSize()) {
		Body(onRefresh = { repo.refresh() }, bottom = 96.dp) {
			PageHead(g.name, { nav.pop() }) {
				IconBtn("account_multiple_outline") { nav.push(Page.Members(g.id)) }
				Box {
					IconBtn("dots_vertical") { menu = true }
					DropdownMenu(menu, { menu = false }, containerColor = Theme.colors.surface2) {
						if (g.mine) {
							DropdownMenuItem({ Text("Name and look", color = Theme.colors.fg) }, {
								menu = false
								nav.push(Page.Look(g.id))
							})
							DropdownMenuItem({ Text("Delete group", color = Theme.colors.red) }, {
								menu = false
								asking = "delete"
							})
						} else DropdownMenuItem({ Text("Leave group", color = Theme.colors.red) }, {
							menu = false
							asking = "leave"
						})
					}
				}
			}
			Two(
				{ FieldBox(if (g.shared) "Your part · ${Say.pct(g.shareOf(overview.me))}" else "A month", Say.euro(if (g.shared) g.part else g.total), it) },
				{ FieldBox(if (g.shared) "Whole group" else "A year", Say.euro(if (g.shared) g.total else g.yearly), it) },
			)
			Gap(4.dp)
			if (g.items.isEmpty()) Quiet("No entries")
			else Card(tight = true) {
				val sorted = g.items.sortedWith(compareBy({ if (it.monthly > 0) 0 else 1 }, { -Calc.rowAmount(it) }, { it.name.lowercase() }))
				for (item in sorted) {
					val off = item.paused != null || item.ended
					GroupRow(
						Calc.icon(item.name, g.icon), item.name,
						{
							when {
								item.paused != null -> Tag("Paused")
								item.ended -> Tag("Ended")
								else -> {
									Line(Calc.itemLine(g, item, overview.me))
									if (item.notice == "soon") Tag("notice by ${Say.short(item.cancelDay!!)}", TagKind.Warn)
									if (item.notice == "late") Tag("renews ${Say.short(item.termDay!!)}", TagKind.Bad)
								}
							}
						},
						Say.euro(Calc.rowAmount(item)), dim = off, onClick = { nav.push(Page.Entry(g.id, item.id)) },
					)
				}
			}
		}
		if (g.writable) Fab("Entry") { nav.push(Page.New(group = g.id)) }
	}
	when (asking) {
		"delete" -> Ask("Delete “${g.name}”?", "Delete", {
			asking = null
			scope.launch { if (repo.deleteGroup(g.id)) nav.go(TabId.Overview) }
		}, { asking = null }) {
			Text((if (g.items.size == 1) "1 entry" else "${g.items.size} entries") + (if (g.shared) ", also for " + g.members.joinToString(", ") { it.user } else ""),
				color = Theme.colors.muted, style = Theme.text(13.5f))
		}
		"leave" -> Ask("Leave “${g.name}”?", "Leave", {
			asking = null
			scope.launch { if (repo.leaveGroup(g.id)) nav.go(TabId.Overview) }
		}, { asking = null })
	}
}

/** Mockup screen 5: who sees the group, who carries what, and your income. */
@Composable
fun MembersScreen(app: App, nav: Nav, id: String) {
	val repo = app.repo
	val overview by repo.overview.collectAsState()
	val g = overview.group(id)
	if (g == null) {
		Body { PageHead("Members", { nav.pop() }) }
		return
	}
	val scope = rememberCoroutineScope()
	val access = remember(g) { mutableStateMapOf<String, String>().apply { g.members.forEach { put(it.user, it.access) } } }
	val split = remember(g) { mutableStateMapOf<String, Double>().apply { putAll(g.split) } }
	var editing by remember { mutableStateOf<String?>(null) }
	var adding by remember { mutableStateOf(false) }
	var income by remember { mutableStateOf(false) }
	var busy by remember { mutableStateOf(false) }
	val others = access.keys.sorted()
	val ownerShare = 100 - others.sumOf { split[it] ?: 0.0 }
	val palette = Theme.colors
	val colors = listOf(palette.pink, palette.blue, palette.green, palette.amber, palette.cyan)
	fun colorOf(user: String) = if (user == g.owner) palette.primary else colors[others.indexOf(user).coerceAtLeast(0) % colors.size]
	val changed = access.toMap() != g.members.associate { it.user to it.access } || split.filterValues { it > 0 } != g.split.filterValues { it > 0 }

	Body {
		PageHead("Members", { nav.pop() }) {
			if (g.mine) Btn("Save", {
				if (ownerShare < 0) repo.say("The shares are more than 100 %")
				else if (!busy) {
					busy = true
					scope.launch {
						if (repo.share(g.id, access.toMap(), others.associateWith { split[it] ?: 0.0 })) nav.pop()
						busy = false
					}
				}
			}, height = 38.dp, enabled = changed && !busy)
		}
		Stack(listOf(ownerShare.coerceAtLeast(0.0).toFloat() / 100f to palette.primary) + others.map { (split[it] ?: 0.0).toFloat() / 100f to colorOf(it) },
			Modifier.padding(bottom = 14.dp), height = 14.dp)
		Card(modifier = Modifier) {
			Member(if (g.owner == overview.me) "You" else g.owner, "Owner", Say.pct(ownerShare.coerceAtLeast(0.0)), colorOf(g.owner), g.owner)
			for (user in others) {
				Member(
					if (user == overview.me) "You" else user, if (access[user] == "write") "Can write" else "Can read", Say.pct(split[user] ?: 0.0), colorOf(user), user,
					onClick = if (g.mine) ({ editing = user }) else null,
				)
			}
		}
		if (g.mine) {
			val addable = overview.users.filter { it !in access && it != g.owner }
			if (addable.isNotEmpty()) Mini { MiniRow("Add member", icon = "account_plus_outline", first = true, onClick = { adding = true }) { Glyph("chevron_right", 18f, Theme.colors.muted) } }
		} else {
			Btn("Leave group", {
				scope.launch { if (repo.leaveGroup(g.id)) nav.go(TabId.Overview) }
			}, Modifier.padding(bottom = 12.dp).fillMaxWidth(), primary = false, icon = "logout")
		}
		Label("Your income")
		Mini { MiniRow("Net income a month", overview.income?.let(Say::euro) ?: "–", icon = "cash_multiple", first = true, valueColor = Theme.colors.fg, onClick = { income = true }) }
	}

	editing?.let { user ->
		var share by remember(user) { mutableStateOf(split[user]?.let(Say::plain).orEmpty()) }
		Ask(user, "Done", {
			split[user] = share.replace(',', '.').toDoubleOrNull()?.coerceIn(0.0, 100.0) ?: 0.0
			editing = null
		}, { editing = null }, dismiss = "Remove", onDismissButton = {
			access.remove(user)
			split.remove(user)
			editing = null
		}) {
			Opt {
				Pill("Can read", on = access[user] == "read") { access[user] = "read" }
				Pill("Can write", on = access[user] == "write") { access[user] = "write" }
			}
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Field(share, { share = it }, "0", Modifier.weight(1f), keyboard = androidx.compose.ui.text.input.KeyboardType.Decimal)
				Text("%", color = Theme.colors.muted, style = Theme.text(16f, 600))
			}
		}
	}
	if (adding) Ask("Add member", "Done", { adding = false }, { adding = false }, dismiss = null) {
		Opt {
			for (user in overview.users.filter { it !in access && it != g.owner }) Pill(user, icon = "account_plus_outline") {
				access[user] = "write"
				adding = false
			}
		}
	}
	if (income) AskNumber("Net income a month", overview.income, "€", { income = false }, allowEmpty = true) { value ->
		scope.launch { repo.setIncome(value) }
	}
}

/** `.mem` */
@Composable
private fun Member(name: String, role: String, percent: String, color: androidx.compose.ui.graphics.Color, user: String, onClick: (() -> Unit)? = null) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 4.dp, vertical = 9.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Avatar(user, color)
		Column(Modifier.weight(1f)) {
			Text(name, color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1)
			Text(role, color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1)
		}
		Text(percent, Modifier.width(56.dp), color = Theme.colors.fg, style = Theme.text(15f, 700), textAlign = TextAlign.End, maxLines = 1)
	}
}

/** A new group, or a group's name, colour and icon. */
@Composable
fun LookScreen(app: App, nav: Nav, id: String?) {
	val repo = app.repo
	val overview by repo.overview.collectAsState()
	val g: Group? = id?.let { overview.group(it) }
	val scope = rememberCoroutineScope()
	var name by remember { mutableStateOf(g?.name.orEmpty()) }
	var color by remember { mutableStateOf(g?.color?.ifEmpty { null } ?: Calc.COLORS[overview.groups.size % Calc.COLORS.size]) }
	var icon by remember { mutableStateOf(g?.icon?.ifEmpty { null } ?: "currency_eur") }
	var busy by remember { mutableStateOf(false) }
	val shown = Palette.parse(color) ?: Theme.colors.primary

	Body {
		PageHead(if (g == null) "New group" else g.name, { nav.pop() }, icon = if (g == null) "close" else "chevron_left") {
			Btn(if (g == null) "Create" else "Save", {
				if (name.isBlank() || busy) return@Btn
				busy = true
				scope.launch {
					if (g == null) {
						val made = repo.addGroup(name.trim(), icon, color)
						if (made != null) nav.replace(Page.Group(made))
					} else if (repo.changeGroup(g.id, name.trim(), icon, color)) nav.pop()
					busy = false
				}
			}, height = 38.dp, enabled = name.isNotBlank() && !busy)
		}
		FieldInput("Name", name, { name = it })
		Label("Colour")
		Opt { for (c in Calc.COLORS) Swatch(Palette.parse(c) ?: Theme.colors.primary, c.equals(color, true)) { color = c } }
		Label("Icon")
		Opt {
			for (name2 in Calc.GROUP_ICONS) {
				val on = name2 == icon
				Box(
					Modifier.clip(RoundedCornerShape(14.dp)).clickable { icon = name2 },
				) { Tile(name2, if (on) shown else null) }
			}
		}
	}
}
