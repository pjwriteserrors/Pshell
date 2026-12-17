package dev.pshell.messages.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Fab
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.ChipRow
import dev.pshell.lib.ui.EmptyState
import dev.pshell.lib.ui.HeaderAction
import dev.pshell.lib.ui.KitChip
import dev.pshell.lib.ui.KitSheet
import dev.pshell.lib.ui.PageHeader
import dev.pshell.lib.ui.SheetOption
import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import dev.pshell.messages.App
import dev.pshell.messages.data.Chat
import dev.pshell.messages.data.Customer
import dev.pshell.messages.data.Snooze
import dev.pshell.messages.data.Threads
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** What a chat's second line says: snoozed until, you, who wrote in a group, else the preview. */
fun chatSub(chat: Chat, until: Long?, now: ZonedDateTime): String = when {
	until != null && until > now.toInstant().toEpochMilli() -> Snooze.until(until, now)
	chat.mine -> tr("You: %s", chat.preview.ifEmpty { chat.subject })
	chat.group && chat.sender.isNotEmpty() -> "${chat.sender.substringBefore(' ')}: ${chat.preview.ifEmpty { chat.subject }}"
	else -> chat.preview.ifEmpty { chat.subject }
}

/** The customer a chat belongs to: what the PC said, else one of whose people wrote. */
fun customerOf(chat: Chat, customers: List<Customer>): Customer? =
	customers.firstOrNull { it.id == chat.customer } ?: customers.firstOrNull { c -> (c.account.isEmpty() || c.account == chat.account) && chat.people.any { it.email in c.people } }

/** Mockup screen 1: the Inbox, with the mailbox chip and the filter chips. */
@Composable
fun ChatsScreen(app: App, nav: Nav) {
	val repo = app.repo
	val snapshot by repo.snapshot.collectAsState()
	val snoozed by repo.snoozed.collectAsState()
	val customers by repo.customers.collectAsState()
	val live by repo.live.collectAsState()
	val seenAt by repo.seenAt.collectAsState()
	var searching by remember { mutableStateOf(false) }
	var query by remember { mutableStateOf("") }
	var boxes by remember { mutableStateOf(false) }
	val now = ZonedDateTime.now()
	val zone = ZoneId.systemDefault()
	val nowMs = System.currentTimeMillis()
	val inBox = Threads.shown(snapshot.chats, snapshot.archived, nav.account, nav.folder, query)
	fun isSnoozed(chat: Chat) = (snoozed[chat.id] ?: 0L) > nowMs
	val shown = when (nav.filter) {
		Filter.All -> inBox.filter { !isSnoozed(it) }
		Filter.Unread -> inBox.filter { !isSnoozed(it) && it.unread > 0 }
		Filter.Customers -> inBox.filter { !isSnoozed(it) && customerOf(it, customers) != null }
		Filter.Snoozed -> inBox.filter(::isSnoozed)
		Filter.Letters -> emptyList()
	}
	val warn = snapshot.accounts.any { it.error.isNotEmpty() }
	Box(Modifier.fillMaxSize()) {
		Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 6.dp)) {
			PageHeader(tr("Inbox"), actions = listOf(
				HeaderAction("magnify") {
					searching = !searching
					if (!searching) query = ""
				},
				HeaderAction("cog_outline", warn = warn) { nav.push(Page.Settings) },
			))
			if (searching) Field(query, { query = it }, tr("Search mail"), Modifier.padding(top = 6.dp, bottom = 6.dp), icon = "magnify")
			ChipRow(Modifier.padding(bottom = 6.dp)) {
				val account = snapshot.accounts.firstOrNull { it.id == nav.account }
				val folder = Threads.FOLDERS.firstOrNull { it.id == nav.folder }
				val box = listOfNotNull(account?.title ?: tr("All mailboxes"), folder?.takeIf { it.id != "inbox" }?.let { tr(it.name) }).joinToString(" · ")
				KitChip("$box ▾", on = account != null || folder != null, icon = account?.icon ?: "email_outline") { boxes = true }
				val unread = Threads.unreadBy(inBox, snoozed, nowMs).values.sum()
				for (f in Filter.entries) {
					val label = if (f == Filter.All && unread > 0) tr("All · %d", unread) else tr(f.label)
					KitChip(label, on = nav.filter == f) { nav.filter = f }
				}
				if (!live && seenAt > 0) KitChip(Threads.short(seenAt / 1000, zone, Instant.now()), icon = "wifi_off", outline = true)
			}
			if (nav.filter == Filter.Letters) Letters(app, Modifier.weight(1f))
			else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
				if (shown.isEmpty()) item { EmptyState(if (nav.filter == Filter.Snoozed) "alarm_snooze" else "email_outline", if (snapshot.known || live) tr("No mail") else tr("No PC yet")) }
				else item {
					Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(6.dp)) {
						for (chat in shown) {
							val customer = customerOf(chat, customers)
							val until = snoozed[chat.id]?.takeIf { it > nowMs }
							Swiped(onArchive = { repo.archive(chat.id) }, onSnooze = { nav.snoozing = chat.id }) {
							ChatLine(
								customer?.name ?: chat.title, chatSub(chat, until, now), Threads.short(chat.date, zone, Instant.now()), chat.unread,
								avatar = { Avatar(customer?.name ?: chat.title, muted = chat.unread == 0 && !chat.important && customer == null && chat.people.isEmpty()) },
								titleEnd = {
									if (customer != null) Tag(tr("Customer"))
									if (chat.attachments) Glyph("paperclip", 14f, Theme.colors.muted)
									if (until != null) Glyph("alarm_snooze", 14f, Theme.colors.muted)
								},
								onLongClick = { nav.snoozing = chat.id },
							) { nav.push(Page.Chat(chat.id)) }
							}
						}
					}
				}
			}
		}
		if (nav.filter != Filter.Letters) Fab("pencil_outline", tr("Write"), { nav.push(Page.Compose()) }, Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 16.dp))
	}
	if (boxes) MailboxSheet(app, nav) { boxes = false }
}

/** The mailbox chip's sheet: all mailboxes or one, and that one's folders. */
@Composable
private fun MailboxSheet(app: App, nav: Nav, onDismiss: () -> Unit) {
	val snapshot by app.repo.snapshot.collectAsState()
	KitSheet(onDismiss, tr("Mailbox")) {
		SheetOption(tr("All mailboxes"), nav.account.isEmpty(), {
			nav.account = ""
			nav.folder = ""
			onDismiss()
		}, first = true)
		for (account in snapshot.accounts) SheetOption(account.title, nav.account == account.id && nav.folder.isEmpty(), {
			nav.account = account.id
			nav.folder = ""
			onDismiss()
		})
		val account = snapshot.accounts.firstOrNull { it.id == nav.account }
		if (account != null) {
			val folders = Threads.folders(snapshot.chats, snapshot.archived, account.id).filter { it.first.id != "inbox" }
			if (folders.isNotEmpty()) {
				IconLabel(null, tr("Folders"))
				for ((folder, unread) in folders) SheetLine(folder.icon, tr(folder.name), if (unread > 0) "$unread" else "") {
					nav.folder = folder.id
					onDismiss()
				}
			}
		}
	}
}

/**
 * A chat line that swipes: to the right archives (green), to the left
 * snoozes (amber, the snooze sheet opens); the line springs back.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun Swiped(onArchive: () -> Unit, onSnooze: () -> Unit, content: @Composable () -> Unit) {
	val state = androidx.compose.material3.rememberSwipeToDismissBoxState()
	androidx.compose.runtime.LaunchedEffect(state.currentValue) {
		when (state.currentValue) {
			androidx.compose.material3.SwipeToDismissBoxValue.StartToEnd -> { onArchive(); state.snapTo(androidx.compose.material3.SwipeToDismissBoxValue.Settled) }
			androidx.compose.material3.SwipeToDismissBoxValue.EndToStart -> { onSnooze(); state.snapTo(androidx.compose.material3.SwipeToDismissBoxValue.Settled) }
			else -> Unit
		}
	}
	androidx.compose.material3.SwipeToDismissBox(state, backgroundContent = {
		val toRight = state.dismissDirection == androidx.compose.material3.SwipeToDismissBoxValue.StartToEnd
		val color = if (toRight) Theme.colors.green else Theme.colors.amber
		Row(
			Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)).background(color.copy(alpha = 0.2f)).padding(horizontal = 20.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (toRight) Arrangement.Start else Arrangement.End,
		) { Glyph(if (toRight) "archive_arrow_down_outline" else "alarm_snooze", 22f, color) }
	}) { Box(Modifier.background(Theme.colors.surface)) { content() } }
}
