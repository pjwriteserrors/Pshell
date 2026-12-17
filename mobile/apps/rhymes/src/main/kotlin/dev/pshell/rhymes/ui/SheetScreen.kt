package dev.pshell.rhymes.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.BackHeader
import dev.pshell.lib.ui.ConfirmSheet
import dev.pshell.lib.ui.HeaderIcon
import dev.pshell.lib.ui.KitPill
import dev.pshell.lib.ui.Segmented
import dev.pshell.lib.ui.Tone
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import dev.pshell.rhymes.App
import dev.pshell.rhymes.data.Format
import dev.pshell.rhymes.data.LineTime
import dev.pshell.rhymes.data.Lyrics
import dev.pshell.rhymes.data.Merge
import dev.pshell.rhymes.data.Song
import dev.pshell.rhymes.data.Words
import dev.pshell.rhymes.engine.Analysis
import dev.pshell.rhymes.engine.Found
import kotlinx.coroutines.delay

/** The words before the cursor (the last three of its line, else of the line above): what the rhymes are for. */
fun wordsBefore(text: String, cursor: Int): List<String> {
	val upTo = text.substring(0, cursor.coerceIn(0, text.length))
	val lines = upTo.split("\n")
	var here = Words.tokens(lines.last())
	var index = lines.size - 2
	while (here.isEmpty() && index >= 0) {
		if (!Lyrics.heading(lines[index])) here = Words.tokens(lines[index])
		index -= 1
	}
	return here.takeLast(3)
}

/** A rhyme of the bar: the group's letter (M, P, N, Y) and the words. */
data class BarItem(val key: String, val text: String)

/** The bar over the keyboard (mockup screen 2): the best of each kind for the words before the cursor. */
fun barItems(whole: Found?, last: Found?): List<BarItem> {
	fun group(found: Found?, kind: String) = found?.groups?.firstOrNull { it.kind == kind }?.items.orEmpty().map { it.text }
	val out = ArrayList<BarItem>()
	group(whole, "multi").take(1).forEach { out += BarItem("M", it) }
	group(last, "perfect").take(2).forEach { out += BarItem("P", it) }
	group(last, "near").take(1).forEach { out += BarItem("N", it) }
	group(whole, "yours").take(1).forEach { out += BarItem("Y", it) }
	// more of the same when a kind had nothing
	group(last, "perfect").drop(2).forEach { if (out.size < 6) out += BarItem("P", it) }
	group(whole, "multi").drop(1).forEach { if (out.size < 6) out += BarItem("M", it) }
	return out.distinctBy { it.text }
}

private class Editing(text: String) {
	var value by mutableStateOf(TextFieldValue(text, TextRange(text.length)))
	/** what was last written to the song or taken from it */
	var base = text
	val undo = mutableStateListOf<String>()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongScreen(app: App, shell: Shell, nav: Nav, songId: String) {
	val library by app.repo.library.collectAsState()
	val song = library.byId[songId]
	if (song == null) {
		LaunchedEffect(Unit) {
			delay(4000)
			if (app.repo.song(songId) == null) nav.pop()
		}
		Box(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp)) { BackHeader("", nav::pop) }
		return
	}
	val text = song.text
	val edit = remember(songId) { Editing(text ?: "") }
	val words = app.repo.words
	var analysis by remember(songId) { mutableStateOf<Analysis?>(null) }
	var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
	var focused by remember { mutableStateOf(false) }
	var sheetFor by remember { mutableStateOf<List<String>?>(null) }
	var renaming by remember { mutableStateOf(false) }
	var deleting by remember { mutableStateOf(false) }
	val ready by words.ready.collectAsState()

	// words from elsewhere: taken in when nothing typed here waits
	LaunchedEffect(text) {
		val incoming = text ?: return@LaunchedEffect
		if (incoming == edit.base) return@LaunchedEffect
		if (edit.value.text == edit.base) {
			val cursor = Merge.cursor(edit.value.text, incoming, edit.value.selection.start)
			edit.value = TextFieldValue(incoming, TextRange(cursor))
			edit.base = incoming
		}
	}
	// what is typed: written a moment after (the base keeps what came from elsewhere), kept for undo at each pause
	LaunchedEffect(edit.value.text) {
		val now = edit.value.text
		if (now == edit.base) return@LaunchedEffect
		delay(300)
		val base = edit.base
		if (edit.undo.lastOrNull() != base) edit.undo += base
		if (edit.undo.size > 100) edit.undo.removeAt(0)
		edit.base = now
		app.repo.write(songId, base, now)
	}
	LaunchedEffect(edit.value.text, ready) {
		delay(150)
		analysis = words.analyze(edit.value.text)
	}
	val cursorRow = edit.value.text.substring(0, edit.value.selection.start.coerceIn(0, edit.value.text.length)).count { it == '\n' }
	LaunchedEffect(cursorRow) { app.session.row(songId, cursorRow) }
	var around by remember { mutableStateOf<Pair<Found?, Found?>>(null to null) }
	val before = wordsBefore(edit.value.text, edit.value.selection.start)
	LaunchedEffect(before, ready) {
		delay(60)
		around = if (before.isEmpty()) null to null else words.rhymes(before) to words.rhymes(before.takeLast(1))
	}

	fun insert(word: String) {
		val value = edit.value
		val at = value.selection.start.coerceIn(0, value.text.length)
		val left = value.text.substring(0, at)
		val pad = if (left.isNotEmpty() && !left.last().isWhitespace()) " " else ""
		val next = left + pad + word + value.text.substring(at)
		edit.value = TextFieldValue(next, TextRange(at + pad.length + word.length))
	}

	val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
	Column(Modifier.fillMaxSize().statusBarsPadding().imePadding().then(if (keyboard) Modifier else Modifier.navigationBarsPadding())) {
		Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			BackHeader(song.title, nav::pop, Modifier.weight(1f))
			if (nav.songTab == SongTab.Sheet && edit.undo.isNotEmpty()) HeaderIcon("undo", {
				val back = edit.undo.removeAt(edit.undo.lastIndex)
				edit.value = TextFieldValue(back, TextRange(Merge.cursor(edit.value.text, back, edit.value.selection.start)))
			}, ghost = true)
			Menu(listOfNotNull(
				if (song.beat != null || song.day != null) tr("Timing") to { nav.push(Page.Timing(songId)) } else null,
				tr("Rename") to { renaming = true },
				tr("Delete") to { deleting = true },
			))
		}
		val facts = listOf(Format.bpm(song.bpm), song.keyName, song.camelot).filter { it.isNotEmpty() } +
			listOfNotNull(song.day?.word?.takeIf { it.isNotEmpty() }?.let { "“$it”" })
		if (facts.isNotEmpty()) Row(Modifier.padding(horizontal = 18.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			facts.forEachIndexed { i, fact -> KitPill(fact, if (i == 0 && song.bpm > 0) Tone.Accent else Tone.Neutral) }
		}
		Segmented(SongTab.entries.map { tr(it.label) }, nav.songTab.ordinal, { nav.songTab = SongTab.entries[it] }, Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 10.dp))
		when (nav.songTab) {
			SongTab.Sheet -> {
				val scroll = rememberScrollState()
				Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 16.dp)) {
					if (song.beat != null || song.day != null) BeatCard(app, song, cursorRow)
					if (text == null) {
						Text("…", color = Theme.colors.faint, style = Theme.text(14.5f))
					} else {
						Lines(app, nav, song, edit, analysis, layout, cursorRow, focused, { layout = it }, { focused = it })
					}
					Box(Modifier.height(120.dp))
				}
				if (keyboard && focused) RhymeBar(barItems(around.first, around.second), onPick = ::insert, onMore = { if (before.isNotEmpty()) sheetFor = before })
			}
			SongTab.Takes -> TakesTab(app, shell, song, Modifier.weight(1f))
			SongTab.Rap -> RapTab(app, song, Modifier.weight(1f))
			SongTab.Versions -> VersionsTab(app, nav, songId, Modifier.weight(1f))
		}
	}

	sheetFor?.let { asked ->
		dev.pshell.lib.ui.KitSheet({ sheetFor = null }, scroll = false) {
			RhymesSheet(app, asked, edit.value.text, cursorRow, analysis) { picked ->
				insert(picked)
				sheetFor = null
			}
		}
	}
	if (renaming) {
		var title by remember { mutableStateOf(song.title) }
		ConfirmSheet(tr("Rename"), tr("Rename"), onConfirm = {
			app.repo.set(songId, mapOf("title" to title.trim().ifEmpty { "Untitled" }))
			renaming = false
		}, onDismiss = { renaming = false }) { Field(title, { title = it }, tr("Title"), Modifier.padding(bottom = 8.dp)) }
	}
	if (deleting) ConfirmSheet(tr("Delete “%s”?", song.title), tr("Delete"), onConfirm = {
		app.repo.delete(songId)
		deleting = false
		nav.pop()
	}, onDismiss = { deleting = false })
}

/**
 * The lines: one text over all of them (one cursor glides over all), each
 * line's start on the left, its scheme letter and syllables on the right,
 * rhyming words underlined in their rhyme's colour (`.ln`).
 */
@Composable
private fun Lines(
	app: App, nav: Nav, song: Song, edit: Editing, analysis: Analysis?, layout: TextLayoutResult?, cursorRow: Int, focused: Boolean,
	onLayout: (TextLayoutResult) -> Unit, onFocus: (Boolean) -> Unit,
) {
	val c = Theme.colors
	val text = edit.value.text
	val lines = text.split("\n")
	val times = song.times.let { if (it.size == lines.size) it else dev.pshell.rhymes.data.Timed.align(song.timed, lines) }
	val starts = remember(text) {
		val out = IntArray(lines.size)
		var at = 0
		lines.forEachIndexed { i, line -> out[i] = at; at += line.length + 1 }
		out
	}
	val headingStyle = SpanStyle(color = c.muted, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
	val transformation = remember(text, c) {
		VisualTransformation { source ->
			val shown = buildAnnotatedString {
				append(source.text)
				lines.forEachIndexed { i, line ->
					if (Lyrics.heading(line)) addStyle(headingStyle, starts[i], starts[i] + line.length)
				}
			}
			// headings in capitals where that keeps their length
			val upper = shown.text.split("\n").mapIndexed { i, line -> if (Lyrics.heading(line) && line.uppercase().length == line.length) line.uppercase() else line }.joinToString("\n")
			TransformedText(AnnotatedString(upper, shown.spanStyles), OffsetMapping.Identity)
		}
	}
	val density = LocalDensity.current
	val sections = remember(text) {
		val count = HashMap<String, Int>()
		lines.forEach { line -> Lyrics.HEADING.matchEntire(line)?.let { val k = it.groupValues[1].trim().lowercase().replace(Regex("\\s*\\d+$"), ""); count[k] = (count[k] ?: 0) + 1 } }
		count
	}
	Box(Modifier.fillMaxWidth().drawBehind {
		val result = layout ?: return@drawBehind
		if (!focused || cursorRow !in lines.indices) return@drawBehind
		val first = result.getLineForOffset(starts[cursorRow].coerceAtMost(result.layoutInput.text.length))
		val last = result.getLineForOffset((starts[cursorRow] + lines[cursorRow].length).coerceAtMost(result.layoutInput.text.length))
		val top = result.getLineTop(first)
		val bottom = result.getLineBottom(last)
		drawRoundRect(c.surface, Offset(0f, top), Size(size.width, bottom - top), CornerRadius(10.dp.toPx()))
	}) {
		BasicTextField(
			edit.value, { edit.value = it },
			Modifier.fillMaxWidth().padding(start = 42.dp, end = 52.dp).onFocusChanged { onFocus(it.isFocused) }.drawBehind {
				val result = layout ?: return@drawBehind
				val lineInfos = analysis?.lines ?: return@drawBehind
				if (lineInfos.size != lines.size) return@drawBehind
				val length = result.layoutInput.text.length
				lineInfos.forEachIndexed { i, info ->
					for (word in info.words) {
						val group = word.g ?: continue
						val from = (starts[i] + word.s).coerceAtMost(length)
						val to = (starts[i] + word.e).coerceAtMost(length)
						if (to <= from) continue
						val visual = result.getLineForOffset(from)
						if (visual != result.getLineForOffset(to - 1)) continue
						val x1 = result.getHorizontalPosition(from, true)
						val x2 = result.getHorizontalPosition(to, true)
						val y = result.getLineBaseline(visual) + 3.dp.toPx()
						val color = rhymeColorOf(group, c)
						// a highlighter mark: a soft band behind the word and a line under it
						val top = result.getLineTop(visual) + 5.dp.toPx()
						drawRoundRect(color.copy(alpha = 0.2f), Offset(minOf(x1, x2) - 2.dp.toPx(), top), Size(kotlin.math.abs(x2 - x1) + 4.dp.toPx(), y - top), CornerRadius(4.dp.toPx()))
						drawRect(color, Offset(minOf(x1, x2), y), Size(kotlin.math.abs(x2 - x1), 2.dp.toPx()))
					}
				}
			},
			textStyle = Theme.text(14.5f).copy(color = c.fg, lineHeight = 30.sp),
			cursorBrush = SolidColor(c.primary),
			keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = true),
			visualTransformation = transformation,
			onTextLayout = onLayout,
		)
		val result = layout
		if (result != null && result.layoutInput.text.length == text.length) {
			lines.forEachIndexed { i, line ->
				val visual = result.getLineForOffset(starts[i].coerceAtMost(text.length))
				val top = result.getLineTop(visual)
				val height = result.getLineBottom(visual) - top
				val y = with(density) { top.toDp() }
				val h = with(density) { height.toDp() }
				val heading = Lyrics.heading(line)
				if (!heading && line.isNotBlank()) {
					val time = times.getOrNull(i)
					Box(Modifier.offset { IntOffset(0, top.toInt()) }.width(34.dp).height(h).combinedClickable(
						onClick = { app.session.row(song.id, i); nav.push(Page.Timing(song.id)) },
						onLongClick = { if (time != null) app.repo.time(song.id, i, null) },
					), contentAlignment = Alignment.CenterStart) {
						Text(if (time is LineTime.At) Format.clock(time.seconds) else "—", color = if (time is LineTime.At) c.primary else c.faint, style = Theme.text(10f))
					}
				}
				val info = analysis?.lines?.getOrNull(i)?.takeIf { analysis.lines.size == lines.size }
				Row(Modifier.align(Alignment.TopEnd).offset { IntOffset(0, top.toInt()) }.height(h), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					if (heading) {
						val key = Lyrics.HEADING.matchEntire(line)!!.groupValues[1].trim().lowercase().replace(Regex("\\s*\\d+$"), "")
						val count = sections[key] ?: 1
						if (count > 1) Text("$count×", color = c.muted, style = Theme.text(11f, 700))
					} else if (info != null && info.scheme.isNotEmpty()) {
						val group = info.words.lastOrNull()?.g
						val color = schemeColor(info.scheme, group)
						Box(
							Modifier.size(18.dp).clip(RoundedCornerShape(6.dp)).then(if (info.self) Modifier.border(1.5.dp, color, RoundedCornerShape(6.dp)) else Modifier.background(color)),
							contentAlignment = Alignment.Center,
						) { Text(info.scheme.take(2), color = if (info.self) color else c.bg, style = Theme.text(10.5f, 700)) }
						Text(if (info.syl > 0) "${info.syl}" else "", Modifier.width(18.dp), color = c.muted, style = Theme.text(11f), textAlign = TextAlign.End)
					}
				}
				@Suppress("UNUSED_EXPRESSION") y
			}
		}
	}
}

private fun rhymeColorOf(group: Int, c: dev.pshell.lib.ui.Palette) = listOf(c.primary, c.blue, c.green, c.pink, c.amber, c.cyan, c.red)[Math.floorMod(group, 7)]

/** `.rbar`: over the keyboard; a tap puts the words in, holding one opens all the rhymes. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RhymeBar(items: List<BarItem>, onPick: (String) -> Unit, onMore: () -> Unit) {
	Column(Modifier.fillMaxWidth().background(Theme.colors.surface)) {
		HorizontalDivider(color = Theme.colors.line, thickness = 1.dp)
		Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
			if (items.isEmpty()) TapChip(tr("Rhymes"), icon = "format_quote_open", height = 30, onClick = onMore)
			for (item in items) TapChip(item.text, key = item.key, height = 30, onLongClick = onMore) { onPick(item.text) }
		}
	}
}

/** Mockup screen 3: every rhyme for the words, and words of the same meaning. */
@Composable
private fun RhymesSheet(app: App, asked: List<String>, text: String, row: Int, analysis: Analysis?, onPick: (String) -> Unit) {
	val words = app.repo.words
	var tab by remember { mutableStateOf(0) }
	var found by remember { mutableStateOf<Found?>(null) }
	var synonyms by remember { mutableStateOf<Words.Synonyms?>(null) }
	val thesaurus by words.thesaurus.collectAsState()
	val phrase = asked.joinToString(" ")
	val last = asked.last()
	// the end of the line above: synonyms that rhyme with it first
	val lines = text.split("\n")
	val above = (row - 1 downTo 0).firstOrNull { lines.getOrNull(it)?.let { l -> l.isNotBlank() && !Lyrics.heading(l) } == true }?.let { Words.tokens(lines[it]).lastOrNull() }.orEmpty()
	LaunchedEffect(phrase) { found = words.rhymes(asked) }
	LaunchedEffect(last, thesaurus) { if (thesaurus == Words.Thesaurus.Ready) synonyms = words.synonyms(last, above) }
	Column(Modifier.fillMaxWidth()) {
		Row(Modifier.padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 12.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Text(phrase, color = Theme.colors.fg, style = Theme.text(24f, 700, (-0.4).sp))
			val syllables = found?.syllables ?: 0
			Text(listOf(words.phones(last), if (syllables > 0) Format.plural(syllables, "%d syllable", "%d syllables") else "").filter { it.isNotEmpty() }.joinToString(" · "),
				Modifier.padding(bottom = 4.dp), color = Theme.colors.muted, style = Theme.text(12.5f))
		}
		Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			TapChip(tr("Rhymes"), on = tab == 0) { tab = 0 }
			TapChip(tr("Words"), on = tab == 1) { tab = 1 }
		}
		Column(Modifier.verticalScroll(rememberScrollState())) {
			if (tab == 0) {
				for (group in found?.groups.orEmpty()) {
					Group(tr(group.kind.replaceFirstChar { it.uppercase() })) {
						for (item in group.items) Word(item.text, yours = group.kind == "yours", count = if (item.syllables != (found?.syllables ?: 0) && item.syllables > 0) item.syllables else null) { onPick(item.text) }
					}
				}
			} else {
				when (thesaurus) {
					Words.Thesaurus.Ready -> {
						val got = synonyms
						if (got != null && got.rhyming.isNotEmpty()) Group(tr("Rhyming with “%s”", above)) { for (w in got.rhyming) Word(w, yours = true) { onPick(w) } }
						for (sense in got?.senses.orEmpty()) Group(sense.kind) { for (w in sense.words) Word(w) { onPick(w) } }
					}
					Words.Thesaurus.Loading -> Text("…", color = Theme.colors.muted, style = Theme.text(13f))
					Words.Thesaurus.Missing -> Btn(tr("Get the thesaurus (19 MB)"), { words.fetchThesaurus() }, Modifier.fillMaxWidth().padding(bottom = 12.dp), primary = false)
				}
				val often = analysis?.let { result ->
					result.lines.flatMapIndexed { i, line -> line.words.filter { (it.r ?: 0) >= 3 }.map { w -> lines.getOrNull(i)?.let { l -> l.substring(w.s.coerceAtMost(l.length), w.e.coerceAtMost(l.length)).lowercase() }.orEmpty() } }
						.filter { it.isNotEmpty() }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(12)
				}.orEmpty()
				if (often.isNotEmpty()) Group(tr("Used again and again")) { for ((w, n) in often) Word(w, count = n) {} }
			}
		}
	}
}

@Composable
private fun Group(label: String, content: @Composable () -> Unit) {
	Column(Modifier.padding(bottom = 12.dp)) {
		Text(label, Modifier.padding(start = 4.dp, end = 4.dp, bottom = 6.dp), color = Theme.colors.muted, style = Theme.text(11f))
		FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
	}
}

/** `.rwords span` (`.y` ringed: the user's own) */
@Composable
private fun Word(text: String, yours: Boolean = false, count: Int? = null, onClick: () -> Unit) {
	Row(
		Modifier.clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface2).then(if (yours) Modifier.border(1.5.dp, Theme.colors.primary, RoundedCornerShape(12.dp)) else Modifier)
			.combinedClickable(onClick = onClick).padding(horizontal = 11.dp, vertical = 6.dp),
		verticalAlignment = Alignment.Bottom,
	) {
		Text(text, color = Theme.colors.fg, style = Theme.text(13.5f))
		if (count != null) Text("$count", Modifier.padding(start = 4.dp), color = Theme.colors.muted, style = Theme.text(10f))
	}
}
