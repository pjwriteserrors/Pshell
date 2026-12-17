package dev.pshell.messages.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.tr
import dev.pshell.messages.App
import dev.pshell.messages.data.Attachment
import dev.pshell.messages.data.Chat
import dev.pshell.messages.data.Draft
import dev.pshell.messages.data.Line
import dev.pshell.messages.data.Mail
import dev.pshell.messages.data.MailPlan
import dev.pshell.messages.data.Picks
import dev.pshell.messages.data.Sending
import dev.pshell.messages.data.Threads
import dev.pshell.messages.data.Tracking
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

/**
 * Mockup screen 2: a chat, its parcels, the assistant's chips, From and the
 * answer; the clip, the chips and the bubble on its way after
 * docs/mockups/messages-attachments.html.
 */
@Composable
fun ChatScreen(app: App, shell: Shell, nav: Nav, id: String) {
	val repo = app.repo
	val snapshot by repo.snapshot.collectAsState()
	val threads by repo.threads.collectAsState()
	val drafts by repo.drafts.collectAsState()
	val customers by repo.customers.collectAsState()
	val allPicks by repo.outbox.picks.collectAsState()
	val outgoing by repo.outbox.entries.collectAsState()
	val moving by repo.outbox.progress.collectAsState()
	val scope = rememberCoroutineScope()
	DisposableEffect(id) {
		repo.open(id)
		onDispose { repo.close() }
	}
	val chat: Chat? = snapshot.chats.firstOrNull { it.id == id } ?: snapshot.archived.firstOrNull { it.id == id }
	val open = snapshot.open?.takeIf { it.id == id }
	val mails: List<Mail> = open?.mails?.takeIf { it.isNotEmpty() } ?: threads[id].orEmpty()
	val account = snapshot.account(chat?.account ?: id.substringBefore('|'))
	val zone = ZoneId.systemDefault()
	val lines = Threads.lines(mails, zone, LocalDate.now(zone))
	val parcels = remember(mails) { mails.flatMap { Tracking.find(it.text, "${it.from.shown} ${it.from.email} ${it.subject} ${chat?.subject.orEmpty()}") }.distinctBy { it.number } }
	val customer = chat?.let { customerOf(it, customers) }
	val title = customer?.name ?: chat?.title ?: mails.lastOrNull { !it.mine }?.from?.shown ?: ""
	// mails of this chat on their way; a sent one until the mailbox shows it
	val sending = outgoing.filter { entry ->
		entry.key == id && !(entry.state == Sending.SENT && mails.any { it.mine && it.date * 1000 >= entry.at - 60_000 })
	}
	val picks = allPicks[id].orEmpty()
	val split = MailPlan.split(picks)
	var attaching by remember { mutableStateOf(false) }
	val list = rememberLazyListState()
	LaunchedEffect(lines.size, sending.size) {
		if (lines.isNotEmpty() || sending.isNotEmpty()) list.scrollToItem((lines.size + sending.size + parcels.size - 1).coerceAtLeast(0))
	}

	// the answer: kept on every device as a draft
	var text by remember(id) { mutableStateOf(drafts[id]?.text.orEmpty()) }
	val taken = nav.taken
	LaunchedEffect(taken) {
		if (taken != null && taken.first == id) {
			text = taken.second
			nav.taken = null
			repo.keepDraft(Draft(id, account?.id.orEmpty(), emptyList(), "", text, 0))
		}
	}
	var from by remember(id, account) { mutableStateOf(account?.address?.lowercase().orEmpty()) }
	var menu by remember { mutableStateOf(false) }
	var fromMenu by remember { mutableStateOf(false) }
	var naming by remember { mutableStateOf(false) }

	Column(Modifier.fillMaxSize().imePadding()) {
		Row(
			Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			IconBtn("chevron_left") { nav.pop() }
			Avatar(title, 34.dp)
			Column(Modifier.weight(1f)) {
				Text(title, color = Theme.colors.fg, style = Theme.text(15f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
				val who = chat?.people?.firstOrNull()?.email.orEmpty()
				Text(listOfNotNull(account?.title, who.ifEmpty { null }).joinToString(" · "), color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			}
			IconBtn("alarm_snooze") { nav.snoozing = id }
			Box {
				IconBtn("dots_vertical") { menu = true }
				DropdownMenu(menu, { menu = false }, containerColor = Theme.colors.surface2) {
					@Composable
					fun item(label: String, icon: String, run: () -> Unit) = DropdownMenuItem(
						{ Text(label, color = Theme.colors.fg, style = Theme.text(14f)) }, { menu = false; run() },
						leadingIcon = { Glyph(icon, 18f, Theme.colors.muted) },
					)
					item(tr("Mark unread"), "email_mark_as_unread") { repo.markRead(id, false); nav.pop() }
					item(if (chat?.flagged == true) tr("Unflag") else tr("Flag"), "flag_outline") { repo.flag(id, chat?.flagged != true) }
					if (repo.snoozed.value.containsKey(id)) item(tr("Wake"), "alarm") { repo.wake(id) }
					item(tr("Archive"), "archive_outline") { repo.archive(id); nav.pop() }
					item(tr("Delete"), "delete_outline") { repo.remove(id); nav.pop() }
					if (customer == null && chat != null && chat.people.isNotEmpty()) item(tr("Customer"), "account_group_outline") { naming = true }
				}
			}
		}
		LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), state = list, contentPadding = PaddingValues(bottom = 12.dp),
			verticalArrangement = Arrangement.spacedBy(8.dp)) {
			if (lines.isEmpty()) item { Empty(if (open?.loading == true || repo.pc() != null) "…" else tr("Not on this phone yet")) }
			items(lines.size) { index ->
				when (val line = lines[index]) {
					is Line.Day -> Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
						Text(line.text, color = Theme.colors.faint, style = Theme.text(11f))
					}
					is Line.One -> Bubble(line.mail, chat, if (index == lines.indexOfFirst { it is Line.One }) chat?.subject.orEmpty() else line.mail.subject) { attachment ->
						scope.launch {
							val file = repo.attachment(id, line.mail.id, attachment) ?: return@launch
							shell.openFile(file, attachment.type)
						}
					}
				}
			}
			items(sending, key = { it.id }) { entry ->
				SendingBubble(entry, moving[entry.id], { repo.outbox.retry(entry.id) }, { repo.outbox.remove(entry.id) })
			}
			items(parcels.size) { index ->
				val parcel = parcels[index]
				Row(
					Modifier.clip(RoundedCornerShape(14.dp)).background(Theme.colors.blue.copy(alpha = 0.12f))
						.clickable { repo.track(parcel, "${parcel.carrierName} · ${title}") }.padding(horizontal = 12.dp, vertical = 8.dp),
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
				) {
					Glyph("package_variant_closed", 18f, Theme.colors.blue)
					Text(parcel.number, color = Theme.colors.blue, style = Theme.text(12.5f, 600))
					Glyph("calendar_plus", 18f, Theme.colors.blue, Modifier.padding(start = 6.dp))
					Text(tr("Track in Calendar"), color = Theme.colors.blue, style = Theme.text(12.5f, 600))
				}
			}
		}
		// `.compose`
		Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 16.dp)) {
			if (snapshot.assistant) Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				Pill(tr("Draft reply"), "creation") { nav.push(Page.Assist(id, false)) }
				Pill(tr("Summarize"), "text_short") { nav.push(Page.Assist(id, true)) }
			}
			if (picks.isNotEmpty()) AttachChips(picks, split.linked, MailPlan.linkLine(split.linked)) { pick ->
				repo.outbox.setPicks(id, Picks.remove(picks, pick.id))
				repo.outbox.discard(pick)
			}
			if (account != null) Box {
				Row(Modifier.padding(start = 8.dp, bottom = 6.dp).clip(CircleShape).clickable(enabled = account.from.size > 1) { fromMenu = true },
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
					Glyph("account_circle_outline", 13f, Theme.colors.muted)
					Text(tr("From %s", from), color = Theme.colors.muted, style = Theme.text(11.5f))
				}
				DropdownMenu(fromMenu, { fromMenu = false }, containerColor = Theme.colors.surface2) {
					for (address in account.from) DropdownMenuItem({ Text(address, color = Theme.colors.fg, style = Theme.text(14f)) }, { from = address; fromMenu = false })
				}
			}
			Row(
				Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Theme.colors.surface).padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
			) {
				Box(Modifier.size(36.dp).clip(CircleShape).clickable { attaching = true }, contentAlignment = Alignment.Center) {
					Glyph("paperclip", 19f, Theme.colors.muted)
				}
				Box(Modifier.weight(1f).heightIn(min = 36.dp), contentAlignment = Alignment.CenterStart) {
					if (text.isEmpty()) Text(tr("Reply"), color = Theme.colors.faint, style = Theme.text(14f))
					BasicTextField(text, {
						text = it
						repo.keepDraft(Draft(id, account?.id.orEmpty(), emptyList(), "", it, 0))
					}, Modifier.fillMaxWidth(), textStyle = Theme.text(14f).copy(color = Theme.colors.fg), cursorBrush = SolidColor(Theme.colors.primary), maxLines = 8)
				}
				Box(Modifier.size(36.dp).clip(CircleShape).background(Theme.colors.primary).clickable(enabled = (text.isNotBlank() || picks.isNotEmpty()) && account != null) {
					val to = replyTo(chat, mails, account?.from.orEmpty())
					if (to.isEmpty()) return@clickable repo.say(tr("Nobody to send it to"))
					val reply = mails.lastOrNull { !it.mine }?.id ?: mails.lastOrNull()?.id
					val sent = text
					val files = picks
					text = ""
					repo.dropDraft(id)
					// the bubble shows at once; the outbox uploads and sends when a PC is there
					scope.launch { repo.outbox.add(id, account!!.id, from, to, "", sent, reply.orEmpty(), files) }
				}, contentAlignment = Alignment.Center) { Glyph("send", 19f, Theme.colors.onPrimary) }
			}
		}
	}
	if (attaching) AttachSheet(app, picks, { repo.outbox.setPicks(id, it) }, { attaching = false })
	if (naming && chat != null) {
		var name by remember { mutableStateOf(chat.people.firstOrNull()?.email?.substringAfter('@')?.substringBefore('.')?.replaceFirstChar { it.uppercase() }.orEmpty()) }
		Ask(tr("Customer"), tr("Add"), {
			val existing = repo.customers.value.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) && (it.account.isEmpty() || it.account == chat.account) }
			if (existing != null) repo.saveCustomer(existing.copy(people = (existing.people + chat.people.map { it.email }).distinct()))
			else repo.newCustomer(name, chat.account, chat.people.map { it.email })
			naming = false
		}, { naming = false }, enabled = name.isNotBlank()) {
			Field(name, { name = it }, tr("Name"))
		}
	}
}

/** who an answer goes to: everybody of the chat but oneself, else who wrote last */
fun replyTo(chat: Chat?, mails: List<Mail>, own: List<String>): List<String> {
	val people = chat?.people?.map { it.email }.orEmpty().filter { it !in own }
	if (people.isNotEmpty()) return people
	val last = mails.lastOrNull { !it.mine } ?: return emptyList()
	return listOf(last.from.email)
}

/** `.bub.them` / `.bub.me` with its subject, the sender in a group, the attachments */
@Composable
private fun Bubble(mail: Mail, chat: Chat?, subject: String, onAttachment: (Attachment) -> Unit) {
	val mine = mail.mine
	Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
		Column(
			Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = if (mine) 20.dp else 6.dp, bottomEnd = if (mine) 6.dp else 20.dp))
				.background(if (mine) Theme.colors.primarySoft else Theme.colors.surface).padding(horizontal = 13.dp, vertical = 10.dp),
		) {
			if (!mine && chat?.group == true) Text(mail.from.shown, Modifier.padding(bottom = 3.dp), color = Theme.colors.muted, style = Theme.text(11f))
			if (subject.isNotEmpty()) Text(subject, Modifier.padding(bottom = 3.dp), color = Theme.colors.fg, style = Theme.text(13.5f, 700))
			Text(mail.text.trim(), color = Theme.colors.fg, style = Theme.text(13.5f).copy(lineHeight = 1.45.em))
			for (attachment in mail.attachments) Row(
				Modifier.padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface2).clickable { onAttachment(attachment) }
					.padding(horizontal = 10.dp, vertical = 7.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
			) {
				Glyph(fileIcon(attachment), 18f, if (attachment.type.contains("pdf") || attachment.name.endsWith(".pdf", true)) Theme.colors.red else Theme.colors.muted)
				Text(attachment.name, color = Theme.colors.fg, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			}
		}
	}
}

fun fileIcon(attachment: Attachment) = when {
	attachment.type.contains("pdf") || attachment.name.endsWith(".pdf", true) -> "file_pdf_box"
	attachment.type.startsWith("image/") -> "image_outline"
	else -> "file_outline"
}
