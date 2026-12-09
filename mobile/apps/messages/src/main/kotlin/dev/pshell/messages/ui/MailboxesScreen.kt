package dev.pshell.messages.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import dev.pshell.messages.App
import dev.pshell.messages.data.Draft
import dev.pshell.messages.data.Notify
import dev.pshell.messages.data.Threads
import kotlinx.coroutines.launch

/** Mockup screen 5: each mailbox's folders (to the chat list) and its notify level. */
@Composable
fun MailboxesScreen(app: App, nav: Nav) {
	val repo = app.repo
	val snapshot by repo.snapshot.collectAsState()
	val levels by repo.levels.collectAsState()
	Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 16.dp)) {
		Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			IconBtn("chevron_left") { nav.pop() }
			Text("Mailboxes", color = Theme.colors.fg, style = Theme.text(22f, 700))
		}
		if (snapshot.accounts.isEmpty()) Empty("No mailboxes")
		snapshot.accounts.forEachIndexed { index, account ->
			val label = if (account.kind == "outlook" || account.kind == "gmail") "${account.title} · ${if (account.kind == "gmail") "Gmail" else account.address}" else account.title
			IconLabel(account.icon, label, top = if (index == 0) 0.dp else 14.dp)
			Mini {
				Threads.folders(snapshot.chats, snapshot.archived, account.id).forEachIndexed { i, (folder, unread) ->
					MiniRow(folder.icon, folder.name, i == 0, if (unread > 0) "$unread" else "") {
						nav.account = account.id
						nav.folder = if (folder.id == "inbox") "inbox" else folder.id
						nav.pop()
					}
				}
				val level = levels[account.id] ?: account.notify
				var open by remember { mutableStateOf(false) }
				Box {
					MiniRow(if (level == Notify.NEVER) "bell_off_outline" else "bell_outline", "Notify", false, Notify.label(level), strong = true) { open = true }
					DropdownMenu(open, { open = false }, containerColor = Theme.colors.surface2) {
						for (choice in Notify.LEVELS) DropdownMenuItem({ Text(Notify.label(choice), color = Theme.colors.fg, style = Theme.text(14f, if (choice == level) 600 else 400)) }, {
							repo.setLevel(account.id, choice)
							open = false
						})
					}
				}
			}
		}
	}
}

/** A new mail: mailbox and From, to, subject, text (kept as the draft "new" on every device). */
@Composable
fun ComposeScreen(app: App, nav: Nav, page: Page.Compose) {
	val repo = app.repo
	val snapshot by repo.snapshot.collectAsState()
	val scope = rememberCoroutineScope()
	val kept = repo.drafts.value["new"]
	val choices = snapshot.accounts.flatMap { account -> account.from.map { account to it } }
	var from by remember { mutableStateOf(choices.firstOrNull { it.first.id == kept?.account } ?: choices.firstOrNull()) }
	var to by remember { mutableStateOf(page.to.ifEmpty { kept?.to?.joinToString(", ").orEmpty() }) }
	var subject by remember { mutableStateOf(page.subject.ifEmpty { kept?.subject.orEmpty() }) }
	var text by remember { mutableStateOf(kept?.text.orEmpty()) }
	var menu by remember { mutableStateOf(false) }
	fun keep() = repo.keepDraft(Draft("new", from?.first?.id.orEmpty(), to.split(',', ';', ' ').map { it.trim() }.filter { it.contains('@') }, subject, text, 0))
	Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 16.dp),
		verticalArrangement = Arrangement.spacedBy(10.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			IconBtn("close") { nav.pop() }
			Text("Mail", Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(22f, 700))
			Btn("Send", {
				val chosen = from ?: return@Btn
				val list = to.split(',', ';', ' ').map { it.trim() }.filter { it.contains('@') }
				scope.launch {
					if (repo.send("new", chosen.first.id, chosen.second, list, subject.trim(), text, null)) {
						repo.say("Sending")
						nav.pop()
					}
				}
			}, icon = "send", height = 40.dp, enabled = from != null && to.contains('@') && text.isNotBlank())
		}
		Box {
			Pill("From ${from?.second.orEmpty()}", "account_circle_outline", enabled = choices.size > 1) { menu = true }
			DropdownMenu(menu, { menu = false }, containerColor = Theme.colors.surface2) {
				for (choice in choices) DropdownMenuItem({ Text("${choice.second} · ${choice.first.title}", color = Theme.colors.fg, style = Theme.text(14f)) }, {
					from = choice
					menu = false
					keep()
				})
			}
		}
		Field(to, { to = it; keep() }, "To", keyboard = androidx.compose.ui.text.input.KeyboardType.Email)
		Field(subject, { subject = it; keep() }, "Subject")
		Box(Modifier.fillMaxWidth().heightIn(min = 200.dp).clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface2).padding(16.dp)) {
			if (text.isEmpty()) Text("Text", color = Theme.colors.muted, style = Theme.text(15f))
			BasicTextField(text, { text = it; keep() }, Modifier.fillMaxWidth(), textStyle = Theme.text(15f).copy(color = Theme.colors.fg),
				cursorBrush = SolidColor(Theme.colors.primary))
		}
	}
}
