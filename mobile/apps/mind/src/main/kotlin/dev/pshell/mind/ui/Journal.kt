package dev.pshell.mind.ui

import dev.pshell.lib.ui.tr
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
import java.time.LocalDate

private val FILTERS = listOf("All", "Check-ins", "Entries", "Notes", "Headaches")

/** One row of the journal: an entry of Mind, a headache (`health`), a note (`notes`). */
private sealed interface Item {
	val at: Long

	data class Of(val e: Entry) : Item { override val at get() = e.at }
	data class Ache(val h: dev.pshell.mind.data.Headache) : Item { override val at get() = h.at }
	data class Text(val n: dev.pshell.mind.data.Note) : Item { override val at get() = n.at }
}

private fun Item.day(): LocalDate? = when (this) {
	is Item.Of -> e.day()
	is Item.Ache -> h.day()
	is Item.Text -> if (at > 0) java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDate() else null
}

private fun Item.text(): String = when (this) {
	is Item.Of -> entrySnippet(e)
	is Item.Ache -> (h.where + h.taken).joinToString(" ")
	is Item.Text -> n.title + " " + n.body
}

private fun keeps(item: Item, filter: String) = when (filter) {
	"Check-ins" -> item is Item.Of && item.e is CheckIn
	"Entries" -> item is Item.Of && item.e !is CheckIn
	"Notes" -> item is Item.Text
	"Headaches" -> item is Item.Ache
	else -> true
}

fun entryIcon(e: Entry) = when (e) {
	is CheckIn -> if (e.slot == dev.pshell.mind.data.Slot.Morning) "weather_sunny" else "weather_night"
	is Journal -> "pencil_outline"
	is Gratitude -> "flower_outline"
	is Thought -> "brain"
	is Voice -> "microphone_outline"
}

fun entryTitle(e: Entry) = when (e) {
	is CheckIn -> checkInTitle(e.slot)
	is Journal -> tr("Journal")
	is Gratitude -> tr("Gratitude")
	is Thought -> tr("Thought record")
	is Voice -> tr("Voice note")
}

fun entrySnippet(e: Entry): String = when (e) {
	is CheckIn -> (listOf(tr(MOODS[e.mood - 1])) + e.tags.map { tr(it) } + listOfNotNull(e.note.takeIf { it.isNotBlank() })).joinToString(" · ")
	is Journal -> e.text.trim()
	is Gratitude -> e.items.filter { it.isNotBlank() }.joinToString(" · ")
	is Thought -> listOf(e.thought, e.balanced).filter { it.isNotBlank() }.joinToString(" → ") { if (it == e.thought) "“$it”" else it }
	is Voice -> e.text.trim()
}

fun open(nav: Nav, e: Entry) = nav.push(
	when (e) {
		is CheckIn -> Page.Day(e.day())
		is Journal -> Page.Editor(Kind.Journal, e.id)
		is Gratitude -> Page.Editor(Kind.Gratitude, e.id)
		is Thought -> Page.Editor(Kind.Thought, e.id)
		is Voice -> Page.Editor(Kind.Voice, e.id)
	},
)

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
					Text("${tr(f.name)} ${f.before}", Modifier.clip(CircleShape).background(Theme.colors.surface2).padding(horizontal = 8.dp, vertical = 2.dp), color = Theme.colors.muted, style = Theme.text(11.5f))
					Glyph("arrow_right", 13f, Theme.colors.muted)
					Text("${f.after}", Modifier.clip(CircleShape).background(Theme.colors.surface2).padding(horizontal = 8.dp, vertical = 2.dp), color = Theme.colors.muted, style = Theme.text(11.5f))
				}
			}
		}
	}
}

/** a journal card of a headache or a note */
@Composable
private fun OtherCard(icon: String, title: String, time: String, snippet: String, onClick: () -> Unit) {
	Row(
		Modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface).clickable(onClick = onClick).padding(horizontal = 13.dp, vertical = 12.dp),
		horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) { Glyph(icon, 19f) }
		Column(Modifier.weight(1f)) {
			Row(verticalAlignment = Alignment.CenterVertically) {
				Text(title, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
				if (time.isNotEmpty()) Text(time, color = Theme.colors.faint, style = Theme.text(12f))
			}
			if (snippet.isNotEmpty()) Text(snippet, Modifier.padding(top = 3.dp), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 2, overflow = TextOverflow.Ellipsis)
		}
	}
}

fun headacheSnippet(h: dev.pshell.mind.data.Headache): String =
	(listOfNotNull(h.strength.takeIf { it > 0 }?.let { tr("Strength %d", it) }) + h.where.map { tr(it) } + h.taken.map { tr(it) }).joinToString(" · ")

@Composable
fun JournalScreen(app: App, nav: Nav) {
	val entries by app.repo.entries.collectAsState()
	val headaches by app.repo.headaches.collectAsState()
	val notes by app.repo.notes.collectAsState()
	var filter by nav::journalFilter
	var searching by rememberSaveable { mutableStateOf(false) }
	var query by rememberSaveable { mutableStateOf("") }
	val items = remember(entries, headaches, notes) { entries.map { Item.Of(it) } + headaches.map { Item.Ache(it) } + notes.map { Item.Text(it) } }
	val shown = items.filter { keeps(it, filter) && (query.isBlank() || it.text().contains(query.trim(), ignoreCase = true)) }.sortedByDescending { it.at }
	val moods = remember(entries) { dev.pshell.mind.data.dailyMood(entries) }
	Body {
		dev.pshell.lib.ui.PageHeader(tr("Journal"), actions = listOf(
			dev.pshell.lib.ui.HeaderAction(if (searching) "close" else "magnify") { searching = !searching; query = "" },
			dev.pshell.lib.ui.HeaderAction("plus") { nav.push(Page.Editor(if (filter == "Notes") Kind.Note else Kind.Journal)) },
		))
		if (searching) Tile(Modifier.padding(bottom = 12.dp), radius = 999.dp, padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 13.dp)) {
			Area(query, { query = it }, tr("Search"), single = true)
		}
		dev.pshell.lib.ui.ChipRow(Modifier.padding(bottom = 4.dp)) {
			for (f in FILTERS) dev.pshell.lib.ui.KitChip(tr(f), on = f == filter) { filter = f }
		}
		if (shown.isEmpty()) dev.pshell.lib.ui.EmptyState("book_open_page_variant", tr("No entries"))
		for ((day, list) in shown.groupBy { it.day() }) {
			// one stream by day; the day's mood as a dot in the calm scale
			Row(Modifier.padding(start = 4.dp, top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				val mood = day?.let { moods[it] }
				Box(Modifier.size(10.dp).clip(CircleShape).background(if (mood != null) moodColor(kotlin.math.round(mood).toInt()) else Theme.colors.surface3))
				Text(day?.let { dayLabel(it) } ?: tr("Notes"), color = Theme.colors.fg, style = Theme.text(14f, 700))
			}
			for (item in list) when (item) {
				is Item.Of -> JournalCard(item.e) { open(nav, item.e) }
				is Item.Ache -> OtherCard("head_flash_outline", tr("Headache"), clock(item.h.at), headacheSnippet(item.h)) { nav.headache = HeadacheEdit(item.h) }
				is Item.Text -> OtherCard(Kind.Note.icon, item.n.shownTitle.ifEmpty { tr("Note") }, if (item.at > 0) clock(item.at) else "", item.n.body.trim().takeIf { item.n.title.isNotBlank() } ?: "") {
					nav.push(Page.Editor(Kind.Note, item.n.id))
				}
			}
		}
	}
}
