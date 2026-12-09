package dev.pshell.messages.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import dev.pshell.messages.App
import dev.pshell.messages.data.Help
import kotlinx.coroutines.launch

/** Mockup screen 3: the mail assistant, written on the PC with the AI default (Good) or the fastest local model (Fast). */
@Composable
fun AssistScreen(app: App, nav: Nav, chat: String, summary: Boolean) {
	val repo = app.repo
	val scope = rememberCoroutineScope()
	var prompt by remember { mutableStateOf(repo.drafts.value[chat]?.text.orEmpty()) }
	var whole by remember { mutableStateOf(repo.prefs.getBoolean("assist-whole", true)) }
	var fast by remember { mutableStateOf(repo.prefs.getBoolean("assist-fast", false)) }
	var help by remember { mutableStateOf<Help?>(null) }
	var busy by remember { mutableStateOf(false) }

	fun run() {
		if (busy) return
		busy = true
		repo.prefs.edit().putBoolean("assist-whole", whole).putBoolean("assist-fast", fast).apply()
		scope.launch {
			val answer = if (summary) repo.summarize(chat, fast) else repo.assist(chat, prompt, whole, fast)
			if (answer != null) help = answer
			busy = false
		}
	}
	LaunchedEffect(summary) { if (summary) run() }

	Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 16.dp)) {
		Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			IconBtn("close") { nav.pop() }
			Text(if (summary) "Summary" else "Draft reply", color = Theme.colors.fg, style = Theme.text(22f, 700))
		}
		if (!summary) {
			Column(Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface2).padding(horizontal = 14.dp, vertical = 12.dp)) {
				Text(if (whole) "What should it say?" else "What you wrote", Modifier.padding(bottom = 4.dp), color = Theme.colors.muted, style = Theme.text(11.5f))
				BasicTextField(prompt, { prompt = it }, Modifier.fillMaxWidth().heightIn(min = 20.dp), textStyle = Theme.text(14f).copy(color = Theme.colors.fg),
					cursorBrush = SolidColor(Theme.colors.primary))
			}
		}
		Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			if (!summary) {
				Pill("Whole mail", on = whole) { whole = true }
				Pill("Only greeting and closing", on = !whole) { whole = false }
			}
			Pill("Fast", on = fast) { fast = true }
			Pill("Good", on = !fast) { fast = false }
		}
		val shown = help
		if (shown != null || busy) Column(
			Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface).padding(horizontal = 16.dp, vertical = 14.dp),
		) {
			Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				Glyph("creation", 13f, Theme.colors.primary)
				val label = shown?.let { listOf(it.model, if (it.isDefault) "default" else "").filter { part -> part.isNotEmpty() }.joinToString(" · ") }.orEmpty()
				Text(if (busy) "…" else label, color = Theme.colors.primary, style = Theme.text(11.5f, 700))
			}
			if (shown != null) Text(shown.text, color = if (busy) Theme.colors.muted else Theme.colors.fg, style = Theme.text(14f).copy(lineHeight = 1.55.em))
		}
		if (summary) {
			Btn("Again", { run() }, Modifier.fillMaxWidth(), primary = false, icon = "reply", enabled = !busy)
		} else if (shown == null) {
			Btn("Write", { run() }, Modifier.fillMaxWidth(), icon = "creation", enabled = !busy && prompt.isNotBlank())
		} else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Btn("Again", { run() }, Modifier.weight(1f), primary = false, icon = "reply", enabled = !busy)
			Btn("Use", {
				nav.taken = chat to shown.text
				nav.pop()
			}, Modifier.weight(1f), icon = "check_circle_outline", enabled = !busy)
		}
	}
}
