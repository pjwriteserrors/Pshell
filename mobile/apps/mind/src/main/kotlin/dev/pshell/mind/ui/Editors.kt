package dev.pshell.mind.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import dev.pshell.mind.App
import dev.pshell.mind.data.FEELINGS
import dev.pshell.mind.data.Feel
import dev.pshell.mind.data.Gratitude
import dev.pshell.mind.data.Journal
import dev.pshell.mind.data.MOODS
import dev.pshell.mind.data.PROMPTS
import dev.pshell.mind.data.TAGS
import dev.pshell.mind.data.Thought
import dev.pshell.mind.data.newId
import dev.pshell.mind.data.tagIcon
import java.time.Instant
import java.time.ZoneId

@Composable
private fun DoneHead(title: String, existing: Boolean, onClose: () -> Unit, onDelete: () -> Unit, onDone: () -> Unit) {
	SubHead(title, "close", onClose) {
		if (existing) IconBtn("trash_can_outline", onDelete)
		Btn("Done", onDone, primary = false, height = 34.dp, size = 13f, padding = 14.dp)
	}
}

@Composable
private fun When(at: Long, withTime: Boolean = true) {
	val day = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
	Text(shortDay(day) + if (withTime) " · " + clock(at) else "", Modifier.padding(start = 4.dp, bottom = 12.dp), color = Theme.colors.muted, style = Theme.text(12.5f))
}

@Composable
fun JournalEntryScreen(app: App, shell: Shell, nav: Nav, page: Page.JournalEntry) {
	val entries by app.repo.entries.collectAsState()
	val prefs by app.repo.mindPrefs.collectAsState()
	val old = remember { entries.firstOrNull { it.id == page.id } as? Journal }
	val at = remember { old?.at ?: System.currentTimeMillis() }
	var prompt by remember { mutableStateOf(old?.prompt ?: PROMPTS[(System.currentTimeMillis() / 86_400_000L % PROMPTS.size).toInt()]) }
	var text by remember { mutableStateOf(old?.text ?: "") }
	var mood by remember { mutableIntStateOf(old?.mood ?: 0) }
	val tags = remember { mutableStateListOf<String>().apply { addAll(old?.tags.orEmpty()) } }
	var showTags by remember { mutableStateOf(false) }
	var showMood by remember { mutableStateOf(false) }
	val dictation = rememberDictation { heard -> text = (text.trimEnd() + " " + heard).trim() }
	fun done() {
		if (text.isNotBlank()) app.repo.save(Journal(old?.id ?: newId("jo"), at, prompt, text.trim(), mood, tags.toList()))
		nav.pop()
	}
	Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp, vertical = 6.dp)) {
		DoneHead("", old != null, { nav.pop() }, { app.repo.delete(old!!.id); nav.pop() }, ::done)
		When(at)
		if (prompt.isNotEmpty()) Row(
			Modifier.padding(bottom = 16.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Theme.colors.primarySoft)
				.clickable { prompt = PROMPTS[(PROMPTS.indexOf(prompt) + 1) % PROMPTS.size] }.padding(horizontal = 14.dp, vertical = 12.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			Glyph("format_quote_open", 18f, Theme.colors.primary)
			Text(prompt, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f, 600))
			Glyph("swap_horizontal", 18f, Theme.colors.primary)
		}
		Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 4.dp)) {
			Area(text, { text = it }, "", size = 16f, minHeight = 200.dp)
		}
		if (showTags) Box(Modifier.padding(vertical = 8.dp)) {
			Picks((TAGS.map { it.first } + prefs.tags).distinct(), tags, ::tagIcon) { app.repo.savePrefs(prefs.copy(tags = (prefs.tags + it).distinct())) }
		}
		if (showMood) Box(Modifier.padding(vertical = 8.dp)) { MoodPicker(mood, 36) { mood = it; showMood = false } }
		HorizontalDivider(color = Theme.colors.line, thickness = 1.dp)
		Row(Modifier.padding(top = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			ToolButton(if (dictation.listening) "stop" else "microphone_outline", dictation.listening) {
				if (dictation.listening) dictation.stop() else shell.microphone { ok -> if (ok) dictation.start() }
			}
			ToolButton("tag_outline", showTags || tags.isNotEmpty()) { showTags = !showTags }
			Spacer(Modifier.weight(1f))
			Row(
				Modifier.clip(CircleShape).background(Theme.colors.surface2).clickable { showMood = !showMood }.padding(start = 8.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
			) {
				if (mood > 0) Face(mood, 24.dp) else NoFace(24.dp)
				Text(if (mood > 0) MOODS[mood - 1] else "Mood", color = Theme.colors.fg, style = Theme.text(13f))
			}
		}
	}
}

@Composable
fun ToolButton(icon: String, on: Boolean = false, onClick: () -> Unit) {
	Box(Modifier.size(40.dp).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
		Glyph(icon, 20f, if (on) Theme.colors.primary else Theme.colors.fg)
	}
}

@Composable
fun GratitudeScreen(app: App, nav: Nav, page: Page.Gratitude) {
	val entries by app.repo.entries.collectAsState()
	val old = remember { entries.firstOrNull { it.id == page.id } as? Gratitude }
	val at = remember { old?.at ?: System.currentTimeMillis() }
	val items = remember { mutableStateListOf<String>().apply { addAll((old?.items.orEmpty() + List(3) { "" }).take(maxOf(3, old?.items?.size ?: 0))) } }
	fun done() {
		if (items.any { it.isNotBlank() }) app.repo.save(Gratitude(old?.id ?: newId("gr"), at, items.map { it.trim() }.filter { it.isNotEmpty() }))
		nav.pop()
	}
	Body {
		DoneHead("Gratitude", old != null, { nav.pop() }, { app.repo.delete(old!!.id); nav.pop() }, ::done)
		When(at, withTime = false)
		for (i in items.indices) {
			Row(
				Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface).padding(16.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
			) {
				Box(Modifier.size(30.dp).clip(CircleShape).background(Theme.colors.primarySoft), contentAlignment = Alignment.Center) {
					Text("${i + 1}", color = Theme.colors.primary, style = Theme.text(14f, 600))
				}
				Area(items[i], { items[i] = it }, "", Modifier.weight(1f), size = 15.5f)
			}
		}
	}
}

@Composable
private fun Block(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
	Column(modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface).padding(horizontal = 14.dp, vertical = 10.dp)) {
		Small(label, Modifier.padding(bottom = 3.dp))
		Area(value, onChange, "", size = 14f)
	}
}

@Composable
private fun Strength(name: String, value: Int, onChange: (Int) -> Unit) {
	Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		Text(name, Modifier.width(84.dp), color = Theme.colors.fg, style = Theme.text(13.5f), maxLines = 1)
		Slider(
			value.toFloat(), { onChange(it.toInt()) }, Modifier.weight(1f), valueRange = 0f..100f,
			colors = SliderDefaults.colors(thumbColor = Theme.colors.primary, activeTrackColor = moodColor(5 - value / 25), inactiveTrackColor = Theme.colors.surface3),
		)
		Text("$value", Modifier.width(26.dp), color = Theme.colors.muted, style = Theme.text(12.5f))
	}
}

@Composable
fun ThoughtScreen(app: App, nav: Nav, page: Page.Thought) {
	val entries by app.repo.entries.collectAsState()
	val prefs by app.repo.mindPrefs.collectAsState()
	val old = remember { entries.firstOrNull { it.id == page.id } as? Thought }
	val at = remember { old?.at ?: System.currentTimeMillis() }
	var situation by remember { mutableStateOf(old?.situation ?: "") }
	var thought by remember { mutableStateOf(old?.thought ?: "") }
	var evidenceFor by remember { mutableStateOf(old?.evidenceFor ?: "") }
	var against by remember { mutableStateOf(old?.evidenceAgainst ?: "") }
	var balanced by remember { mutableStateOf(old?.balanced ?: "") }
	val feels = remember { mutableStateListOf<Feel>().apply { addAll(old?.feelings.orEmpty()) } }
	val names = remember { mutableStateListOf<String>().apply { addAll(old?.feelings.orEmpty().map { it.name }) } }
	// the picked feelings and their strengths stay in step
	androidx.compose.runtime.LaunchedEffect(names.toList()) {
		names.filter { n -> feels.none { it.name == n } }.forEach { feels.add(Feel(it, 50)) }
		feels.removeAll { it.name !in names }
	}
	fun done() {
		if (listOf(situation, thought, balanced).any { it.isNotBlank() })
			app.repo.save(Thought(old?.id ?: newId("th"), at, situation.trim(), thought.trim(), feels.toList(), evidenceFor.trim(), against.trim(), balanced.trim()))
		nav.pop()
	}
	Body {
		DoneHead("Thought record", old != null, { nav.pop() }, { app.repo.delete(old!!.id); nav.pop() }, ::done)
		Block("Situation", situation, { situation = it })
		Block("Thought", thought, { thought = it })
		Column(Modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface).padding(horizontal = 14.dp, vertical = 10.dp)) {
			Small("Feeling", Modifier.padding(bottom = 8.dp))
			Picks((FEELINGS + prefs.feelings).distinct(), names) { app.repo.savePrefs(prefs.copy(feelings = (prefs.feelings + it).distinct())) }
			for ((i, f) in feels.withIndex()) Strength(f.name, f.before) { feels[i] = f.copy(before = it) }
		}
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Block("For", evidenceFor, { evidenceFor = it }, Modifier.weight(1f))
			Block("Against", against, { against = it }, Modifier.weight(1f))
		}
		Block("Balanced thought", balanced, { balanced = it })
		if (feels.isNotEmpty()) Column(Modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface).padding(horizontal = 14.dp, vertical = 10.dp)) {
			Small("Feeling now", Modifier.padding(bottom = 3.dp))
			for ((i, f) in feels.withIndex()) Strength(f.name, if (f.after >= 0) f.after else f.before) { feels[i] = f.copy(after = it) }
		}
	}
}
