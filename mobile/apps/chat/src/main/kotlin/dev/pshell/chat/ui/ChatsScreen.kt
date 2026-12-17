package dev.pshell.chat.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.chat.App
import dev.pshell.chat.data.Chat
import dev.pshell.chat.data.Names
import dev.pshell.lib.ui.ConfirmSheet
import dev.pshell.lib.ui.EmptyState
import dev.pshell.lib.ui.HeaderAction
import dev.pshell.lib.ui.PageHeader
import dev.pshell.lib.ui.Fab
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Section
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.accentSoft

/** Screen 1: the chats, the same as the launcher's >chats, with a box to ask straight away. */
@Composable
fun ChatsScreen(app: App, nav: Nav) {
	val repo = app.repo
	val chats by repo.chats.collectAsState()
	val pcs by repo.pcs.collectAsState()
	val setting by repo.setting.collectAsState()
	var searching by remember { mutableStateOf(false) }
	var query by remember { mutableStateOf("") }
	var question by remember { mutableStateOf("") }
	var deleting by remember { mutableStateOf<Chat?>(null) }
	val tools = remember(pcs) { repo.tools() }
	val now = System.currentTimeMillis()
	val q = query.trim().lowercase()
	val shown = if (q.isEmpty()) chats else chats.filter { chat ->
		chat.title.lowercase().contains(q) || chat.messages.any { it.content.lowercase().contains(q) }
	}
	val use = remember(pcs, setting) { repo.use() }

	fun askNow() {
		val text = question.trim()
		if (text.isEmpty()) return
		val id = repo.newChat()
		repo.send(id, text, emptyList())
		question = ""
		nav.open(id)
	}

	Box(Modifier.fillMaxSize()) {
		Body(bottom = 120.dp) {
			PageHeader(tr("Assistant"), actions = listOf(
				HeaderAction("magnify") { searching = !searching; if (!searching) query = "" },
				HeaderAction("cog_outline", warn = setting.default == null) { nav.push(Page.Settings) },
			))
			// `.ask`: a question starts a chat at once
			Column(
				Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(14.dp),
			) {
				Box(Modifier.fillMaxWidth().heightIn(min = 44.dp), contentAlignment = Alignment.TopStart) {
					if (question.isEmpty()) Text(tr("Ask anything"), color = Theme.colors.faint, style = Theme.text(16f))
					BasicTextField(
						question, { question = it }, Modifier.fillMaxWidth(), maxLines = 5,
						textStyle = Theme.text(16f).copy(color = Theme.colors.fg), cursorBrush = SolidColor(Theme.colors.primary),
						keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { askNow() }),
					)
				}
				Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					Row(
						Modifier.weight(1f, fill = false).clip(CircleShape).background(Theme.colors.surface2).clickable { nav.picking = Picking(PickFor.Default) }
							.padding(horizontal = 12.dp, vertical = 7.dp),
						verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
					) {
						Box(Modifier.size(7.dp).clip(CircleShape).background(if (use != null && !use.wake) Theme.colors.green else Theme.colors.faint))
						Text(
							use?.let { listOf(Names.model(it.ref, tools), it.ref.pc).filter { s -> s.isNotEmpty() }.joinToString(" · ") } ?: tr("Choose a model"),
							color = Theme.colors.fg, style = Theme.text(12.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis,
						)
					}
					Box(Modifier.weight(1f))
					Box(
						Modifier.size(40.dp).clip(CircleShape).background(if (question.isBlank()) Theme.colors.accentSoft else Theme.colors.primary).clickable { askNow() },
						contentAlignment = Alignment.Center,
					) { Glyph("arrow_up", 21f, if (question.isBlank()) Theme.colors.primary else Theme.colors.onPrimary) }
				}
			}
			Section(tr("Recent"))
			if (searching) SearchField(query, { query = it }, tr("Search chats"))
			if (shown.isEmpty()) EmptyState("chat_outline", if (q.isEmpty()) tr("No chats yet") else tr("Nothing found"))
			else Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(6.dp)) {
				for (chat in shown) ChatRow(
					chat.icon, chat.title.ifEmpty { tr("Chat") }, listOf(Names.model(chat.ref, tools), chat.pc).filter { it.isNotEmpty() }.joinToString(" · "),
					Names.ago(chat.updated, now), onClick = { nav.open(chat.id) }, onLongClick = { deleting = chat },
				)
			}
		}
		Fab("plus", tr("Chat"), { nav.open(repo.newChat(), focus = true) }, Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 20.dp, bottom = 24.dp))
	}
	deleting?.let { chat ->
		ConfirmSheet(tr("Delete “%s”?", chat.title), tr("Delete"), onConfirm = {
			repo.delete(chat)
			deleting = null
		}, onDismiss = { deleting = null })
	}
}
