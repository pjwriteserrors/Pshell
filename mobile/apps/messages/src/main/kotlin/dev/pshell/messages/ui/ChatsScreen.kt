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
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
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
	chat.mine -> "You: ${chat.preview.ifEmpty { chat.subject }}"
	chat.group && chat.sender.isNotEmpty() -> "${chat.sender.substringBefore(' ')}: ${chat.preview.ifEmpty { chat.subject }}"
	else -> chat.preview.ifEmpty { chat.subject }
}

/** The customer a chat belongs to: what the PC said, else one of whose people wrote. */
fun customerOf(chat: Chat, customers: List<Customer>): Customer? =
	customers.firstOrNull { it.id == chat.customer } ?: customers.firstOrNull { c -> (c.account.isEmpty() || c.account == chat.account) && chat.people.any { it.email in c.people } }

/** Mockup screen 1. */
@Composable
fun ChatsScreen(app: App, nav: Nav) {
	val repo = app.repo
	val snapshot by repo.snapshot.collectAsState()
	val snoozed by repo.snoozed.collectAsState()
	val customers by repo.customers.collectAsState()
	val live by repo.live.collectAsState()
	var searching by remember { mutableStateOf(false) }
	var query by remember { mutableStateOf("") }
	val now = ZonedDateTime.now()
	val zone = ZoneId.systemDefault()
	val shown = Threads.shown(snapshot.chats, snapshot.archived, nav.account, nav.folder, query)
	Box(Modifier.fillMaxSize()) {
		Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 6.dp)) {
			Head("Messages") {
				IconBtn("magnify") {
					searching = !searching
					if (!searching) query = ""
				}
				IconBtn("folder_outline") { nav.push(Page.Mailboxes) }
			}
			if (searching) {
				Field(query, { query = it }, "Search", Modifier.padding(bottom = 12.dp), icon = "magnify")
			}
			Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				val unread = Threads.unreadBy(snapshot.chats, emptyMap(), 0L).values.sum()
				Pill(if (unread > 0) "All · $unread" else "All", on = nav.account.isEmpty()) { nav.account = "" }
				for (account in snapshot.accounts) Pill(account.title, account.icon, on = nav.account == account.id) { nav.account = if (nav.account == account.id) "" else account.id }
				val folder = Threads.FOLDERS.firstOrNull { it.id == nav.folder }
				if (folder != null) Pill(folder.name, "close", on = true) { nav.folder = "" }
				if (!live && repo.seenAt.collectAsState().value > 0) Pill(Threads.short(repo.seenAt.value / 1000, zone, Instant.now()), "wifi_off") {}
			}
			LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
				if (shown.isEmpty()) item { Empty(if (snapshot.known || live) "No chats" else "No PC has shown mail yet") }
				else item {
					Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(6.dp)) {
						for (chat in shown) {
							val customer = customerOf(chat, customers)
							val until = snoozed[chat.id]?.takeIf { it > System.currentTimeMillis() }
							ChatLine(
								customer?.name ?: chat.title, chatSub(chat, until, now), Threads.short(chat.date, zone, Instant.now()), chat.unread,
								avatar = { Avatar(customer?.name ?: chat.title, muted = chat.unread == 0 && !chat.important && customer == null && chat.people.isEmpty()) },
								titleEnd = {
									if (customer != null) Tag("Customer")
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
		Row(
			Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 18.dp).height(56.dp).clip(RoundedCornerShape(20.dp)).background(Theme.colors.primary)
				.clickable { nav.push(Page.Compose()) }.padding(horizontal = 20.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			Glyph("plus", 22f, Theme.colors.onPrimary)
			Text("Mail", color = Theme.colors.onPrimary, style = Theme.text(14.5f, 600))
		}
	}
}
