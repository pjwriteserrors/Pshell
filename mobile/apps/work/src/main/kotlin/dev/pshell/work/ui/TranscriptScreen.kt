package dev.pshell.work.ui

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import dev.pshell.work.App
import dev.pshell.work.data.Agent
import dev.pshell.work.data.Transcript
import dev.pshell.work.data.Turn
import kotlinx.coroutines.delay

/** Mockup docs/mockups/old-app-rest.html, Work › Agents › transcript: what the agent and you said, read from its session on the PC. */
@Composable
fun TranscriptScreen(app: App, nav: Nav, opened: Agent) {
	val repo = app.repo
	val agents by repo.agents.collectAsState()
	val agent = agents.firstOrNull { it.pc == opened.pc && it.window == opened.window } ?: opened.copy(state = "done")
	var transcript by remember { mutableStateOf<Transcript?>(null) }
	var failed by remember { mutableStateOf("") }
	var reply by remember { mutableStateOf("") }
	var again by remember { mutableStateOf(0) }
	val clipboard = LocalClipboardManager.current
	val list = rememberLazyListState()
	val now = nowSeconds(true) * 1000
	// read again every few seconds while it is open, and after a reply
	LaunchedEffect(agent.pc, agent.window, again) {
		while (true) {
			try {
				transcript = repo.transcript(agent, transcript?.file.orEmpty()) ?: transcript
				failed = ""
			} catch (error: LinkError) {
				failed = error.message ?: "The PC is not reachable"
			}
			delay(if (agent.state == "done") 30_000 else 6_000)
		}
	}
	val turns = transcript?.turns.orEmpty()
	LaunchedEffect(turns.size) { if (turns.isNotEmpty()) list.scrollToItem(turns.size + 1) }
	fun send() {
		val text = reply.trim()
		if (text.isEmpty()) return
		repo.launch {
			if (repo.reply(agent, text)) {
				reply = ""
				delay(1500)
				again++
			}
		}
	}
	Column(Modifier.fillMaxSize().imePadding()) {
		LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), state = list, contentPadding = PaddingValues(top = 6.dp, bottom = 12.dp)) {
			item {
				Row(Modifier.padding(start = 2.dp, top = 8.dp, bottom = 14.dp)) { IconBtn("arrow_left", nav::pop) }
				// `.tr-head`
				Row(Modifier.padding(start = 2.dp, end = 2.dp, top = 2.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
					Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) { Glyph("console", 22f) }
					Column(Modifier.weight(1f)) {
						val project = transcript?.cwd?.substringAfterLast('/').orEmpty()
						val name = agent.topic.ifEmpty { transcript?.title.orEmpty() }.ifEmpty { agent.agent }
						Text(listOf(project, name).filter { it.isNotEmpty() }.distinct().joinToString(" · "), color = Theme.colors.fg, style = Theme.text(16f, 700), maxLines = 2, overflow = TextOverflow.Ellipsis)
						Text(agentLine(agent, now), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
					}
				}
				// `.tr-acts`
				Row(Modifier.padding(top = 4.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					Btn("Copy", {
						val text = transcript?.lastAnswer.orEmpty()
						if (text.isNotEmpty()) {
							clipboard.setText(AnnotatedString(text))
							repo.say("Copied")
						}
					}, primary = false, icon = "content_copy", height = 38.dp, size = 13f, padding = 14.dp)
					if (agent.state != "done") Btn("Show on the PC", { repo.showOnPc(agent) }, primary = false, icon = "monitor", height = 38.dp, size = 13f, padding = 14.dp)
				}
				when {
					transcript == null && failed.isNotEmpty() -> Text(failed, Modifier.padding(10.dp), color = Theme.colors.muted, style = Theme.text(13f))
					transcript == null -> Text("Reading", Modifier.padding(10.dp), color = Theme.colors.muted, style = Theme.text(13f))
					turns.isEmpty() -> Text("Nothing said yet", Modifier.padding(10.dp), color = Theme.colors.muted, style = Theme.text(13f))
				}
			}
			itemsIndexed(turns) { _, turn -> TurnView(turn) }
			item { Box(Modifier.size(1.dp)) }
		}
		// `.reply`
		if (agent.state != "done") Row(
			Modifier.fillMaxWidth().background(Theme.colors.bg).padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 10.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
		) {
			Field(reply, { reply = it }, "Reply", Modifier.weight(1f), onDone = ::send)
			Box(Modifier.size(44.dp).clip(CircleShape).background(Theme.colors.primary).clickable { send() }, contentAlignment = Alignment.Center) {
				Glyph("send", 19f, Theme.colors.onPrimary)
			}
		}
	}
}

/** `.turn.you`, `.turn.tool`, `.turn.ag` */
@Composable
private fun TurnView(turn: Turn) {
	when (turn.kind) {
		"tool" -> Row(Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 4.dp).padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Glyph(Transcript.icon(turn.tool), 15f, Theme.colors.muted)
			Text(turn.text, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		else -> {
			val you = turn.kind == "you"
			Column(
				Modifier.padding(start = if (you) 34.dp else 0.dp, bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp))
					.background(if (you) Theme.colors.primarySoft else Theme.colors.surface).padding(horizontal = 13.dp, vertical = 11.dp),
			) {
				val time = Transcript.clock(turn.at)
				Text(listOf(if (you) "You" else "Agent", time).filter { it.isNotEmpty() }.joinToString(" · "), Modifier.padding(bottom = 4.dp), color = Theme.colors.muted, style = Theme.text(11f))
				SelectionContainer { Answer(turn.text) }
			}
		}
	}
}

/** Text with `inline code` and fenced blocks. */
@Composable
private fun Answer(text: String) {
	val style = Theme.text(13.5f).copy(color = Theme.colors.fg, lineHeight = 20.sp)
	Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
		var run = mutableListOf<Transcript.Piece>()
		val groups = ArrayList<List<Transcript.Piece>>()
		for (piece in Transcript.pieces(text)) {
			if (piece.block) {
				if (run.isNotEmpty()) groups += run
				groups += listOf(piece)
				run = mutableListOf()
			} else run += piece
		}
		if (run.isNotEmpty()) groups += run
		for (group in groups) {
			val first = group.first()
			if (first.block) Text(
				first.text, Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Theme.colors.surface3).horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 8.dp),
				color = Theme.colors.fg, style = Theme.text(12f).copy(fontFamily = Theme.mono), softWrap = false,
			) else Text(
				buildAnnotatedString {
					for (piece in group) {
						if (piece.code) withStyle(SpanStyle(fontFamily = Theme.mono, fontSize = 12.sp, background = Theme.colors.surface3)) { append(piece.text) }
						else append(piece.text)
					}
				},
				style = style,
			)
		}
	}
}
