package dev.pshell.messages.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Chevron
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.EmptyState
import dev.pshell.lib.ui.HeaderAction
import dev.pshell.lib.ui.PageHeader
import dev.pshell.lib.ui.Segmented
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import dev.pshell.messages.App
import dev.pshell.messages.data.Customer
import dev.pshell.messages.data.Sender
import dev.pshell.messages.data.Threads
import java.time.Instant
import java.time.ZoneId

/** "today", "Sun", "Dec 2": when a customer last wrote */
private fun last(seconds: Long): String {
	val zone = ZoneId.systemDefault()
	val said = Threads.short(seconds, zone, Instant.now())
	return if (said.contains(':')) tr("today") else said
}

/** Contacts: customers and identities, one segment each. */
@Composable
fun ContactsScreen(app: App, shell: Shell, nav: Nav) {
	var making by remember { mutableStateOf(false) }
	Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 6.dp)) {
		PageHeader(tr("Contacts"), actions = listOf(HeaderAction("plus") { if (nav.identities) app.repo.createIdentity() else making = true }))
		Segmented(listOf(tr("Customers"), tr("Identities")), if (nav.identities) 1 else 0, { nav.identities = it == 1 }, Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 12.dp))
		Box(Modifier.weight(1f)) {
			if (nav.identities) IdentitiesScreen(app, shell) else CustomersScreen(app, nav, making) { making = false }
		}
	}
}

/** Mockup screen 6: the customers and the recent chats of the one picked. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CustomersScreen(app: App, nav: Nav, making: Boolean, made: () -> Unit) {
	val repo = app.repo
	val snapshot by repo.snapshot.collectAsState()
	val customers by repo.customers.collectAsState()
	var picked by remember { mutableStateOf(repo.prefs.getString("customer", null).orEmpty()) }
	var editing by remember { mutableStateOf<Customer?>(null) }
	val chats = snapshot.chats + snapshot.archived
	val zone = ZoneId.systemDefault()
	Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
		if (customers.isEmpty()) EmptyState("account_group_outline", tr("No customers"))
		else Column(Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(6.dp)) {
			for (customer in customers) {
				val theirs = Threads.ofCustomer(chats, customer)
				val unread = theirs.sumOf { it.unread }
				val color = tint(customer.name)
				Row(
					Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if (picked == customer.id) Theme.colors.surface2 else Theme.colors.surface)
						.combinedClickable(onClick = {
							picked = customer.id
							repo.prefs.edit().putString("customer", customer.id).apply()
						}, onLongClick = { editing = customer }).padding(horizontal = 8.dp, vertical = 10.dp),
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
				) {
					Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(color.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
						Text(Threads.initials(customer.name), color = color, style = Theme.text(15f, 800))
					}
					Column(Modifier.weight(1f)) {
						Text(customer.name, color = Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
						val people = trn(customer.people.size, "%d person", "%d people")
						Text(listOfNotNull(people, theirs.firstOrNull()?.let { tr("last: %s", last(it.date)) }).joinToString(" · "), Modifier.padding(top = 2.dp),
							color = Theme.colors.muted, style = Theme.text(12f))
					}
					if (unread > 0) Count(unread) else Chevron()
				}
			}
		}
		val customer = customers.firstOrNull { it.id == picked } ?: customers.firstOrNull()
		if (customer != null) {
			val recent = Threads.recentPeople(chats, customer)
			if (recent.isNotEmpty()) {
				Label(tr("%s · recent", customer.name))
				Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(6.dp)) {
					for ((person, chat) in recent) ChatLine(
						person.shown.substringBefore(' '), chat.preview.ifEmpty { chat.subject }, Threads.short(chat.date, zone, Instant.now()), 0,
						avatar = { Avatar(person.shown, 36.dp, tint(customer.name)) },
					) { nav.push(Page.Chat(chat.id)) }
				}
			}
		}
	}
	if (making) {
		var name by remember { mutableStateOf("") }
		var account by remember { mutableStateOf(snapshot.accounts.firstOrNull { it.kind == "outlook" }?.id ?: snapshot.accounts.firstOrNull()?.id.orEmpty()) }
		Ask(tr("Customer"), tr("Add"), {
			picked = repo.newCustomer(name, account, emptyList()).id
			made()
		}, made, enabled = name.isNotBlank()) {
			Field(name, { name = it }, "Name")
			Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				for (box in snapshot.accounts) Pill(box.title, box.icon, on = account == box.id) { account = box.id }
			}
		}
	}
	editing?.let { customer ->
		var name by remember(customer.id) { mutableStateOf(customer.name) }
		var people by remember(customer.id) { mutableStateOf(customer.people) }
		Ask(tr("Customer"), tr("Save"), {
			repo.saveCustomer(customer.copy(name = name.trim(), people = people))
			editing = null
		}, { editing = null }, dismiss = tr("Delete"), onDismissButton = {
			repo.removeCustomer(customer)
			editing = null
		}, enabled = name.isNotBlank()) {
			Field(name, { name = it }, "Name")
			for (email in customer.people) Row(Modifier.fillMaxWidth().clickable { people = if (email in people) people - email else people + email }.padding(vertical = 4.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				Glyph(if (email in people) "check_circle_outline" else "circle_outline", 20f, if (email in people) Theme.colors.primary else Theme.colors.faint)
				Text(email, color = Theme.colors.fg, style = Theme.text(13.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			}
		}
	}
}

/** "3 a week", "weekly", "monthly", "now and then": the newsletters.py scan looks at six months */
fun often(count: Int): String {
	val perWeek = count / 26.0
	return when {
		perWeek >= 1.5 -> tr("%d a week", Math.round(perWeek))
		perWeek >= 0.75 -> tr("weekly")
		perWeek >= 0.2 -> tr("monthly")
		else -> tr("now and then")
	}
}

/** Mockup screen 7: the newsletters (the Inbox's Letters chip); only the ticked ones are left, and only on the tap of Leave. */
@Composable
fun Letters(app: App, modifier: Modifier = Modifier) {
	val repo = app.repo
	val letters by repo.letters.collectAsState()
	var ticked by remember { mutableStateOf(setOf<String>()) }
	val senders = letters.senders.filter { it.id !in letters.working }
	LaunchedEffect(letters.senders) { ticked = ticked.filter { id -> senders.any { it.id == id } }.toSet() }
	Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 96.dp)) {
		if (senders.isEmpty()) EmptyState("newspaper_variant_outline", if (letters.scanning) "…" else tr("No newsletters"))
		else Column(Modifier.padding(bottom = 4.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(6.dp)) {
			for (sender in senders) Letter(sender, sender.id in ticked) { ticked = if (sender.id in ticked) ticked - sender.id else ticked + sender.id }
		}
		if (ticked.isNotEmpty()) Btn(tr("Leave %d", ticked.size), {
			repo.leave(ticked.toList())
			ticked = emptySet()
		}, Modifier.fillMaxWidth().padding(top = 4.dp), height = 50.dp)
	}
}

@Composable
private fun Letter(sender: Sender, on: Boolean, onClick: () -> Unit) {
	Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 9.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
		Glyph(if (on) "check_circle_outline" else "circle_outline", 22f, if (on) Theme.colors.primary else Theme.colors.faint)
		Column(Modifier.weight(1f)) {
			Text(sender.name.ifEmpty { sender.domain }, color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Text(trn(sender.count, "%d mail", "%d mails") + " · " + often(sender.count), color = Theme.colors.muted, style = Theme.text(12f))
		}
	}
}

/** "Nov 28", "Oct": when an identity was made */
private fun made(ms: Long, short: Boolean): String {
	if (ms <= 0) return ""
	val at = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
	return at.format(java.time.format.DateTimeFormatter.ofPattern(if (short) "MMM" else if (dev.pshell.lib.ui.Lang.de) "d. MMM" else "MMM d", dev.pshell.lib.ui.Lang.locale))
}

/** "14.03.1982" of "1982-03-14" */
private fun born(iso: String): String = Regex("(\\d{4})-(\\d{2})-(\\d{2})").find(iso)?.destructured?.let { (y, m, d) -> "$d.$m.$y" } ?: iso

/** "2 min ago" */
private fun ago(ms: Long): String {
	val minutes = ((System.currentTimeMillis() - ms) / 60_000).coerceAtLeast(0)
	return when {
		minutes < 1 -> tr("now")
		minutes < 60 -> tr("%d min ago", minutes)
		minutes < 1440 -> tr("%d h ago", minutes / 60)
		else -> tr("%d d ago", minutes / 1440)
	}
}

/** Mockup screen 8: the identities from the vault, the picked one open with its newest code from the PC. */
@Composable
private fun IdentitiesScreen(app: App, shell: Shell) {
	val repo = app.repo
	val identities by repo.identities.collectAsState()
	val state by repo.identityState.collectAsState()
	val codes by repo.codes.collectAsState()
	var picked by remember { mutableStateOf("") }
	LaunchedEffect(Unit) { repo.loadIdentities() }
	val current = identities.firstOrNull { it.id == picked } ?: identities.firstOrNull()
	LaunchedEffect(current?.id) {
		val id = current?.id ?: return@LaunchedEffect
		if (repo.pc() != null) runCatching { repo.call("look", mapOf("id" to id), topic = "identities") }
	}
	Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
		if (identities.isEmpty()) EmptyState("incognito", state.ifEmpty { tr("No identities") })
		if (current != null) Column(Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(16.dp)) {
			Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
				Avatar(current.name, color = Theme.colors.cyan)
				Column {
					Text(current.name, color = Theme.colors.fg, style = Theme.text(17f, 700))
					Text(listOf(current.title, made(current.created, false)).filter { it.isNotEmpty() }.joinToString(" · "), color = Theme.colors.muted, style = Theme.text(12f))
				}
			}
			if (current.mail.isNotEmpty()) Kv(tr("Mail"), current.mail + if (current.mailGone) " · " + tr("gone") else "") { shell.copy(current.mail) }
			if (current.phone.isNotEmpty()) Kv(tr("Phone"), current.phone + if (current.phoneGone) " · " + tr("gone") else "") { shell.copy(current.phone) }
			if (current.birthday.isNotEmpty()) Kv(tr("Born"), listOf(born(current.birthday), current.city).filter { it.isNotEmpty() }.joinToString(" · ")) { shell.copy(born(current.birthday)) }
			codes[current.id]?.let { code ->
				Row(Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Theme.colors.primarySoft).clickable { shell.copy(code.code) }
					.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					Glyph(if (code.sms) "cellphone_message" else "email_outline", 20f, Theme.colors.primary)
					Text("${if (code.sms) "SMS" else tr("Mail")} · ${ago(code.at)}", Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(12f))
					Text(code.code.chunked(3).joinToString(" "), color = Theme.colors.primary, style = Theme.text(22f, 700, 3.sp))
				}
			}
		}
		val others = identities.filter { it.id != current?.id }
		if (others.isNotEmpty()) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(6.dp)) {
			for (identity in others) ChatLine(
				identity.name, listOf(identity.title, if (identity.mailGone) tr("mailbox gone") else "").filter { it.isNotEmpty() }.joinToString(" · "),
				made(identity.created, true), 0, avatar = { Avatar(identity.name, 36.dp, muted = true) },
			) { picked = identity.id }
		}
	}
}

/** `.kv`: a value with its copy button */
@Composable
private fun Kv(key: String, value: String, onCopy: () -> Unit) {
	Box(Modifier.fillMaxWidth().height(1.dp).background(Theme.colors.line))
	Row(Modifier.fillMaxWidth().clickable(onClick = onCopy).padding(horizontal = 2.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		Text(key, Modifier.size(64.dp, 18.dp), color = Theme.colors.muted, style = Theme.text(12f))
		Text(value, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(13.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		Glyph("content_copy", 17f, Theme.colors.muted)
	}
}
