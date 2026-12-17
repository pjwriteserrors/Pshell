package dev.pshell.chat.ui

import dev.pshell.lib.ui.tr
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.pshell.chat.App
import dev.pshell.chat.data.Attachment
import dev.pshell.chat.data.Message
import dev.pshell.chat.data.Names
import dev.pshell.chat.data.Repo
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import java.io.File

/** Screen 2: a chat: pictures and files, edit, ask again, thinking, short answers, stop. */
@Composable
fun ChatScreen(app: App, shell: Shell, nav: Nav, id: String) {
	val repo = app.repo
	val context = LocalContext.current
	val chats by repo.chats.collectAsState()
	val drafts by repo.drafts.collectAsState()
	val pcs by repo.pcs.collectAsState()
	val live by repo.live.collectAsState()
	val chat = chats.firstOrNull { it.id == id }
	val ref = remember(chats, drafts) { repo.refOf(id) }
	val tools = remember(pcs) { repo.tools() }
	val reachable = remember(pcs, ref) { ref?.let(repo::runnable) != null }
	val answer = live[id]?.takeIf { a -> chat?.messages?.none { it.id == a.id } ?: true }
	val running = answer?.running == true
	var text by remember { mutableStateOf("") }
	var editing by remember { mutableStateOf<Message?>(null) }
	var menu by remember { mutableStateOf(false) }
	var deleting by remember { mutableStateOf(false) }
	val pending = remember { mutableStateListOf<Repo.Pending>() }
	val focus = remember { FocusRequester() }
	val list = rememberLazyListState()
	val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
		for (uri in uris) runCatching { pending += Attach.read(context, uri) }.onFailure { repo.say("${Attach.name(context, uri)}: ${it.message ?: tr("could not be read")}") }
	}
	LaunchedEffect(nav.shared, nav.sharedText) {
		if (nav.shared.isNotEmpty() || nav.sharedText.isNotEmpty()) {
			pending += nav.shared
			if (nav.sharedText.isNotEmpty()) text = nav.sharedText
			nav.shared = emptyList()
			nav.sharedText = ""
		}
	}
	LaunchedEffect(nav.focus) { if (nav.focus > 0) runCatching { focus.requestFocus() } }
	val messages = chat?.messages.orEmpty()
	val count = messages.size + (if (answer != null) 1 else 0)
	LaunchedEffect(count, answer?.raw?.length, answer?.reasoning?.length) { if (count > 0) list.scrollToItem(count - 1, Int.MAX_VALUE) }

	Column(Modifier.fillMaxSize()) {
		// `.mhead`
		Row(Modifier.fillMaxWidth().padding(16.dp, 4.dp, 16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			IconBtn("chevron_left") { nav.pop() }
			Row(
				Modifier.weight(1f).heightIn(min = 40.dp).clip(CircleShape).background(Theme.colors.surface2).clickable { nav.picking = Picking(PickFor.Chat, id) }.padding(horizontal = 14.dp, vertical = 10.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
			) {
				Box(Modifier.size(8.dp).clip(CircleShape).background(if (reachable) Theme.colors.green else Theme.colors.faint))
				Text(ref?.let { Names.model(it, tools) } ?: tr("Pick a model"), Modifier.weight(1f, fill = false), color = Theme.colors.fg, style = Theme.text(13.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
				if (ref != null && ref.pc.isNotEmpty()) Text("· ${ref.pc}", color = Theme.colors.muted, style = Theme.text(13.5f, 500), maxLines = 1)
				Spacer(Modifier.weight(1f))
				Glyph("chevron_down", 16f, Theme.colors.muted)
			}
			Box {
				IconBtn("dots_vertical") { menu = true }
				DropdownMenu(menu, { menu = false }, containerColor = Theme.colors.surface2) {
					DropdownMenuItem({ Text(tr("Delete chat"), color = Theme.colors.fg, style = Theme.text(14f)) }, enabled = chat != null, onClick = {
						menu = false
						deleting = true
					})
				}
			}
		}
		if (ref != null && !reachable && repo.pcOf(ref.pc)?.linked == false) Row(
			Modifier.padding(16.dp, 0.dp, 16.dp, 8.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface).padding(12.dp, 8.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Text(tr("%s is off", repo.pcOf(ref.pc)?.name ?: ref.pc), Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(13f))
			WakeButton { repo.wake(ref.pc) }
		}
		LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
			items(messages, key = { it.id }) { message ->
				if (message.role == "user") UserMessage(repo, message, editing?.id == message.id) {
					if (!running) {
						editing = message
						text = message.content
						runCatching { focus.requestFocus() }
					}
				} else AiMessage(
					message.content, message.thinking, message.thought, false, "",
					onCopy = { shell.copy(message.content) }, onCopyCode = { shell.copy(it) },
					onAgain = if (message == messages.last() && !running) ({ repo.again(id) }) else null,
				)
			}
			if (answer != null) item(key = "live") {
				AiMessage(answer.text, answer.thinking, answer.thought, answer.running, if (answer.stopped) "" else answer.error,
					onCopy = { shell.copy(answer.text) }, onCopyCode = { shell.copy(it) }, onAgain = if (!answer.running) ({ repo.again(id) }) else null, thinkingNow = answer.running && answer.text.isEmpty() && answer.thinking.isNotEmpty())
			}
		}
		if (pending.isNotEmpty()) Row(Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			pending.forEachIndexed { index, item -> Pill(item.name, icon = if (item.image.isNotEmpty()) "image_outline" else "file_document_outline") { pending.removeAt(index) } }
		}
		// `.input`
		Row(
			Modifier.padding(12.dp, 0.dp, 12.dp, 16.dp).fillMaxWidth().shadow(10.dp, RoundedCornerShape(26.dp)).clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface)
				.padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
		) {
			if (editing != null) RoundIcon("close", 36.dp, 19f) {
				editing = null
				text = ""
			} else RoundIcon("paperclip", 36.dp, 19f) { picker.launch(arrayOf("image/*", "text/*", "application/json", "application/xml")) }
			Box(Modifier.weight(1f).padding(horizontal = 4.dp), contentAlignment = Alignment.CenterStart) {
				if (text.isEmpty()) Text(if (editing != null) tr("Edit message") else tr("Message"), color = Theme.colors.faint, style = Theme.text(14f))
				BasicTextField(
					text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus), maxLines = 6,
					textStyle = Theme.text(14f).copy(color = Theme.colors.fg), cursorBrush = SolidColor(Theme.colors.primary),
				)
			}
			RoundIcon("brain", 36.dp, 19f, if (repo.thinking(id)) Theme.colors.primary else Theme.colors.muted) { repo.toggleThinking(id) }
			RoundIcon("lightning_bolt_outline", 36.dp, 19f, if (repo.short(id)) Theme.colors.primary else Theme.colors.muted) { repo.toggleShort(id) }
			if (running) RoundIcon("stop", 36.dp, 19f, Theme.colors.onPrimary, Theme.colors.primary) { repo.stop(id) }
			else RoundIcon("send", 36.dp, 19f, Theme.colors.onPrimary, Theme.colors.primary) {
				val edited = editing
				if (edited != null) repo.edit(id, edited, text)
				else repo.send(id, text, pending.toList())
				if (ref != null) {
					text = ""
					pending.clear()
					editing = null
				}
			}
		}
	}
	if (deleting && chat != null) dev.pshell.lib.ui.ConfirmSheet(tr("Delete “%s”?", chat.title), tr("Delete"), onConfirm = {
		deleting = false
		repo.delete(chat)
		nav.pop()
	}, onDismiss = { deleting = false })
}

@Composable
private fun UserMessage(repo: Repo, message: Message, editing: Boolean, onEdit: () -> Unit) {
	Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
		for (file in repo.imageFiles(message.id)) Picture(file)
		val files = message.attachments.filter { !it.isImage || repo.imageFiles(message.id).isEmpty() }
		if (files.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			for (attachment in files) Pill(attachment.name, icon = icon(attachment))
		}
		// `.me`: as wide as its text, at most 82 %, on the right
		Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
			Spacer(Modifier.fillMaxWidth(0.18f))
			Text(
				message.content, Modifier.clip(RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp))
					.background(if (editing) Theme.colors.primarySoft else Theme.colors.primary).padding(14.dp, 10.dp),
				color = if (editing) Theme.colors.primary else Theme.colors.onPrimary, style = Theme.text(14f).copy(lineHeight = 1.45.em),
			)
		}
		RoundIcon("pencil_outline", onClick = onEdit)
	}
}

private fun icon(attachment: Attachment) = if (attachment.isImage) "image_outline" else "file_document_outline"

@Composable
private fun Picture(file: File) {
	val bitmap = remember(file) { runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull() } ?: return
	Image(bitmap.asImageBitmap(), null, Modifier.size(130.dp, 90.dp).clip(RoundedCornerShape(16.dp)), contentScale = ContentScale.Crop)
}

@Composable
private fun AiMessage(
	content: String, thinking: String, thought: Long, running: Boolean, error: String,
	onCopy: () -> Unit, onAgain: (() -> Unit)?, thinkingNow: Boolean = false, onCopyCode: ((String) -> Unit)? = null,
) {
	var open by remember { mutableStateOf(false) }
	Column(Modifier.fillMaxWidth()) {
		if (thinking.isNotEmpty()) {
			Row(Modifier.padding(bottom = 4.dp).clip(RoundedCornerShape(8.dp)).clickable { open = !open }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				Glyph("brain", 13f, Theme.colors.muted)
				Text(
					when {
						thinkingNow -> tr("Thinking")
						thought > 0 -> tr("Thought for %d s", thought)
						else -> tr("Thought")
					},
					color = Theme.colors.muted, style = Theme.text(12f),
				)
			}
			if (open || thinkingNow) Text(thinking, Modifier.padding(bottom = 6.dp), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = if (open) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis)
		}
		if (content.isNotEmpty() || running) Markdown(content, trailing = if (running) " ▍" else "", onCopyCode = onCopyCode)
		if (error.isNotEmpty()) Text(error, Modifier.padding(top = 4.dp), color = Theme.colors.red, style = Theme.text(13.5f))
		if (!running) Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
			if (content.isNotEmpty()) RoundIcon("content_copy", onClick = onCopy)
			if (onAgain != null) RoundIcon("refresh", onClick = onAgain)
		}
	}
}

