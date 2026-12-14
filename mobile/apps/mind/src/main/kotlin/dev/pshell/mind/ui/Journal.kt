package dev.pshell.mind.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.mind.App
import dev.pshell.mind.data.CheckIn
import dev.pshell.mind.data.Entry
import dev.pshell.mind.data.Gratitude
import dev.pshell.mind.data.Journal
import dev.pshell.mind.data.MOODS
import dev.pshell.mind.data.Thought
import dev.pshell.mind.data.Voice

private val FILTERS = listOf("All", "Journal", "Gratitude", "Thoughts", "Voice")

fun entryIcon(e: Entry) = when (e) {
	is CheckIn -> if (e.slot == dev.pshell.mind.data.Slot.Morning) "weather_sunny" else "weather_night"
	is Journal -> "pencil_outline"
	is Gratitude -> "flower_outline"
	is Thought -> "brain"
	is Voice -> "microphone_outline"
}

fun entryTitle(e: Entry) = when (e) {
	is CheckIn -> "${e.slot.name} check-in"
	is Journal -> "Journal"
	is Gratitude -> "Gratitude"
	is Thought -> "Thought record"
	is Voice -> "Voice note"
}

fun entrySnippet(e: Entry): String = when (e) {
	is CheckIn -> (listOf(MOODS[e.mood - 1]) + e.tags + listOfNotNull(e.note.takeIf { it.isNotBlank() })).joinToString(" · ")
	is Journal -> e.text.trim()
	is Gratitude -> e.items.filter { it.isNotBlank() }.joinToString(" · ")
	is Thought -> listOf(e.thought, e.balanced).filter { it.isNotBlank() }.joinToString(" → ") { if (it == e.thought) "“$it”" else it }
	is Voice -> e.text.trim()
}

fun open(nav: Nav, e: Entry) = nav.push(
	when (e) {
		is CheckIn -> Page.Day(e.day())
		is Journal -> Page.JournalEntry(e.id)
		is Gratitude -> Page.Gratitude(e.id)
		is Thought -> Page.Thought(e.id)
		is Voice -> Page.Voice(e.id)
	},
)

private fun matches(e: Entry, filter: String) = when (filter) {
	"Journal" -> e is Journal
	"Gratitude" -> e is Gratitude
	"Thoughts" -> e is Thought
	"Voice" -> e is Voice
	else -> e !is CheckIn
}

/** `.li` of Today and the Day: icon, title, time and what it says */
@Composable
fun EntryRow(e: Entry, onClick: () -> Unit) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) { Glyph(entryIcon(e), 21f) }
		Column(Modifier.weight(1f)) {
			Text(entryTitle(e), color = Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1)
			Text(clock(e.at) + entrySnippet(e).takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty(), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		if (e is CheckIn) Face(e.mood, 26.dp) else Glyph("chevron_right", 20f, Theme.colors.faint)
	}
}

/** `.je`: a card of the journal */
@Composable
fun JournalCard(e: Entry, onClick: () -> Unit) {
	Row(
		Modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface).clickable(onClick = onClick).padding(horizontal = 13.dp, vertical = 12.dp),
		horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) { Glyph(entryIcon(e), 19f) }
		Column(Modifier.weight(1f)) {
			Row(verticalAlignment = Alignment.CenterVertically) {
				Text(entryTitle(e), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f, 600))
				Text(clock(e.at) + if (e is Voice) " · %d:%02d".format(e.seconds / 60, e.seconds % 60) else "", color = Theme.colors.faint, style = Theme.text(12f))
			}
			val snippet = entrySnippet(e)
			if (snippet.isNotEmpty()) Text(snippet, Modifier.padding(top = 3.dp), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 2, overflow = TextOverflow.Ellipsis)
			if (e is Thought) e.feelings.firstOrNull { it.after >= 0 }?.let { f ->
				Row(Modifier.padding(top = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
					Text("${f.name} ${f.before}", Modifier.clip(CircleShape).background(Theme.colors.surface2).padding(horizontal = 8.dp, vertical = 2.dp), color = Theme.colors.muted, style = Theme.text(11.5f))
					Glyph("arrow_right", 13f, Theme.colors.muted)
					Text("${f.after}", Modifier.clip(CircleShape).background(Theme.colors.surface2).padding(horizontal = 8.dp, vertical = 2.dp), color = Theme.colors.muted, style = Theme.text(11.5f))
				}
			}
		}
	}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun JournalScreen(app: App, nav: Nav) {
	val entries by app.repo.entries.collectAsState()
	var filter by rememberSaveable { mutableStateOf("All") }
	var searching by rememberSaveable { mutableStateOf(false) }
	var query by rememberSaveable { mutableStateOf("") }
	var adding by remember { mutableStateOf(false) }
	val shown = entries.filter { matches(it, filter) && (query.isBlank() || entrySnippet(it).contains(query.trim(), ignoreCase = true)) }
	Box(Modifier.fillMaxSize()) {
		val moods = remember(entries) { dev.pshell.mind.data.dailyMood(entries) }
		Body(bottom = dev.pshell.lib.ui.DockSpace + 80.dp) {
			Head("Journal") { IconBtn(if (searching) "close" else "magnify") { searching = !searching; query = "" } }
			if (searching) Tile(Modifier.padding(bottom = 12.dp), radius = 999.dp, padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 13.dp)) {
				Area(query, { query = it }, "Search", single = true)
			}
			FlowRow(Modifier.padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				for (f in FILTERS) Pick(f, f == filter) { filter = f }
			}
			for ((day, list) in shown.groupBy { it.day() }) {
				// one stream by day; the day's mood as a dot in the calm scale
				Row(Modifier.padding(start = 4.dp, top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					val mood = moods[day]
					Box(Modifier.size(10.dp).clip(CircleShape).background(if (mood != null) moodColor(kotlin.math.round(mood).toInt()) else Theme.colors.surface3))
					Text(dayLabel(day), color = Theme.colors.fg, style = Theme.text(14f, 700))
				}
				for (e in list) JournalCard(e) { open(nav, e) }
			}
		}
		dev.pshell.lib.ui.Fab("plus", "New", { adding = true }, Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 18.dp, bottom = dev.pshell.lib.ui.DockSpace))
		if (adding) Sheet({ adding = false }) {
			for ((icon, label, page) in listOf(
				Triple("pencil_outline", "Journal", Page.JournalEntry()), Triple("flower_outline", "Gratitude", Page.Gratitude()),
				Triple("brain", "Thought record", Page.Thought()), Triple("microphone_outline", "Voice note", Page.Voice()),
				Triple("emoticon_outline", "Check-in", Page.CheckIn()),
			)) {
				Row(
					Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable { adding = false; nav.push(page) }.padding(horizontal = 4.dp, vertical = 9.dp),
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
				) {
					Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(Theme.colors.primarySoft), contentAlignment = Alignment.Center) { Glyph(icon, 21f, Theme.colors.primary) }
					Text(label, color = Theme.colors.fg, style = Theme.text(15f, 600))
				}
			}
		}
	}
}
