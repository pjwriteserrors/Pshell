package dev.pshell.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.dp
import dev.pshell.chat.App
import dev.pshell.chat.data.Chat
import dev.pshell.chat.data.Names
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.Theme

/** Screen 1: the chats, the same as the launcher's >chats. */
@Composable
fun ChatsScreen(app: App, nav: Nav) {
	val repo = app.repo
	val chats by repo.chats.collectAsState()
	val pcs by repo.pcs.collectAsState()
	var query by remember { mutableStateOf("") }
	var deleting by remember { mutableStateOf<Chat?>(null) }
	val tools = remember(pcs) { repo.tools() }
	val now = System.currentTimeMillis()
	val q = query.trim().lowercase()
	val shown = if (q.isEmpty()) chats else chats.filter { chat ->
		chat.title.lowercase().contains(q) || chat.messages.any { it.content.lowercase().contains(q) }
	}
	Box(Modifier.fillMaxSize()) {
		Body(bottom = 100.dp) {
			Head("Chats")
			SearchField(query, { query = it }, "Search chats")
			if (shown.isNotEmpty()) Card(tight = true) {
				for (chat in shown) ChatRow(
					chat.icon, chat.title.ifEmpty { "Chat" }, listOf(Names.model(chat.ref, tools), chat.pc).filter { it.isNotEmpty() }.joinToString(" · "),
					Names.ago(chat.updated, now), onClick = { nav.open(chat.id) }, onLongClick = { deleting = chat },
				)
			}
		}
		Row(
			Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 16.dp).height(56.dp).shadow(8.dp, RoundedCornerShape(20.dp))
				.clip(RoundedCornerShape(20.dp)).background(Theme.colors.primary).clickable { nav.open(repo.newChat(), focus = true) }.padding(horizontal = 20.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			Glyph("plus", 22f, Theme.colors.onPrimary)
			Text("Chat", color = Theme.colors.onPrimary, style = Theme.text(14.5f, 600))
		}
	}
	deleting?.let { chat ->
		Ask("Delete “${chat.title}”?", "Delete", onConfirm = {
			repo.delete(chat)
			deleting = null
		}, onDismiss = { deleting = null })
	}
}
