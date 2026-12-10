package dev.pshell.work.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.work.App
import dev.pshell.work.data.Note
import dev.pshell.work.data.NoteGrid
import dev.pshell.work.data.ReadText
import dev.pshell.work.data.Reading
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** A text offered to read: from share, marked text, the clipboard or a note. */
fun offerOf(app: App, text: String, title: String = ""): ReadText? {
	val words = Reading.words(text)
	if (words.isEmpty()) return null
	val id = Reading.id(words)
	val known = app.repo.reading.value.firstOrNull { it.id == id }
	val wpm = app.repo.prefs.getInt("reader-wpm", 300)
	return ReadText(id, title.trim().ifEmpty { known?.title ?: Reading.title(text) }, text.trim(), if (known != null && !known.finished) known.index else 0, words.size, wpm, System.currentTimeMillis())
}

// ── notes: the PC's sticky notes ───────────────────────────────────────────
@Composable
fun NotesPull(app: App) {
	LaunchedEffect(Unit) {
		while (true) {
			app.repo.pullNotes()
			delay(20_000)
		}
	}
}

/** `.notes`: two columns, a long one over both */
@Composable
fun NoteRow(row: NoteGrid.Row, onOpen: (Note) -> Unit) {
	Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		for (note in row.notes) NoteCard(note, Modifier.weight(1f).fillMaxHeight(), row.wide) { onOpen(note) }
		if (!row.wide && row.notes.size == 1) Spacer(Modifier.weight(1f))
	}
}

@Composable
private fun NoteCard(note: Note, modifier: Modifier, wide: Boolean, onClick: () -> Unit) {
	Column(
		modifier.clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface).clickable(onClick = onClick)
			.then(if (wide) Modifier else Modifier.heightIn(min = 96.dp)).padding(horizontal = 13.dp, vertical = 12.dp),
	) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			Text(note.shownTitle, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			if (note.pinned) Glyph("pin", 14f, Theme.colors.primary)
		}
		if (note.body.isNotBlank()) Text(
			note.body.trim(), Modifier.padding(top = 6.dp), color = Theme.colors.muted, style = Theme.text(12f).copy(lineHeight = 1.45.em),
			maxLines = 4, overflow = TextOverflow.Ellipsis,
		)
	}
}

/** `.fab` */
@Composable
fun Fab(icon: String, text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
	Row(
		modifier.height(56.dp).clip(RoundedCornerShape(18.dp)).background(Theme.colors.primary).clickable(onClick = onClick).padding(horizontal = 18.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		Glyph(icon, 20f, Theme.colors.onPrimary)
		Text(text, color = Theme.colors.onPrimary, style = Theme.text(14.5f, 600))
	}
}

@Composable
private fun TopIcon(icon: String, tint: Color = Theme.colors.fg, onClick: () -> Unit) {
	Box(Modifier.size(38.dp).clip(CircleShape).background(Theme.colors.surface2).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
		Glyph(icon, 19f, tint)
	}
}

private val hhmm = DateTimeFormatter.ofPattern("HH:mm")

@Composable
fun NoteScreen(app: App, nav: Nav, id: String) {
	val repo = app.repo
	val state by repo.notes.collectAsState()
	val note = state.notes.firstOrNull { it.id == id }
	var title by remember(id) { mutableStateOf(note?.title ?: "") }
	var body by remember(id) { mutableStateOf(note?.body ?: "") }
	var typed by remember(id) { mutableLongStateOf(0L) }
	var deleting by remember { mutableStateOf(false) }
	NotesPull(app)
	// a change from the PC comes in while nothing is typed here
	LaunchedEffect(note?.title, note?.body) {
		if (note != null && System.currentTimeMillis() - typed > 3_000) {
			title = note.title
			body = note.body
		}
	}
	// saved as typed: a moment after the last key, and when the page goes
	val latest by rememberUpdatedState(title to body)
	LaunchedEffect(title, body) {
		if (typed == 0L) return@LaunchedEffect
		delay(600)
		repo.saveNote(id, title, body)
	}
	DisposableEffect(id) {
		onDispose {
			val (t, b) = latest
			val now = repo.note(id)
			if (typed > 0 && (now == null || now.title != t.trim() || now.body != b)) repo.launch { repo.saveNote(id, t, b) }
		}
	}
	Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
		Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			TopIcon("arrow_left") { nav.pop() }
			Spacer(Modifier.weight(1f))
			val pinned = note?.pinned ?: true
			TopIcon(if (pinned) "pin" else "pin_outline", if (pinned) Theme.colors.primary else Theme.colors.fg) { if (note != null) repo.launch { repo.pinNote(id, !pinned) } }
			TopIcon("book_open_variant") { offerOf(app, listOf(title, body).filter { it.isNotBlank() }.joinToString("\n\n"), title)?.let { nav.offer = it } }
			TopIcon("delete_outline") { if (note == null) nav.pop() else deleting = true }
		}
		Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
			Editor(title, { title = it; typed = System.currentTimeMillis() }, "Title", Theme.text(24f, 700, (-0.4).sp), Modifier.padding(start = 2.dp, end = 2.dp, top = 6.dp, bottom = 10.dp), single = true)
			Editor(body, { body = it; typed = System.currentTimeMillis() }, "Note", Theme.text(14.5f).copy(lineHeight = 1.6.em), Modifier.padding(horizontal = 2.dp))
			val meta = listOfNotNull(
				"On the PC's desktop".takeIf { note?.pinned == true },
				state.syncedAt.takeIf { it > 0 && note != null }?.let { "synced " + hhmm.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())) },
			).joinToString(" · ")
			if (meta.isNotEmpty()) Text(meta, Modifier.padding(start = 2.dp, top = 14.dp, bottom = 24.dp), color = Theme.colors.faint, style = Theme.text(11.5f))
		}
	}
	if (deleting) Ask("Delete note?", "Delete", {
		deleting = false
		repo.launch { repo.deleteNote(id) }
		nav.pop()
	}, { deleting = false })
}

@Composable
private fun Editor(value: String, onChange: (String) -> Unit, placeholder: String, style: androidx.compose.ui.text.TextStyle, modifier: Modifier, single: Boolean = false) {
	Box(modifier.fillMaxWidth()) {
		if (value.isEmpty()) Text(placeholder, color = Theme.colors.faint, style = style)
		BasicTextField(value, onChange, Modifier.fillMaxWidth(), textStyle = style.copy(color = Theme.colors.fg), cursorBrush = SolidColor(Theme.colors.primary), singleLine = single)
	}
}

// ── reading ───────────────────────────────────────────────────────────────
@Composable
fun ReadingList(app: App, nav: Nav, filter: String) {
	val texts by app.repo.reading.collectAsState()
	val clipboard = LocalClipboardManager.current
	val started = texts.filter { !it.finished && (filter.isBlank() || it.title.contains(filter, true)) }
	Column {
		if (started.isNotEmpty()) {
			Label("Continue")
			Card(tight = true) {
				for (read in started) Row(
					Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable { nav.push(Page.Reader(read)) }.padding(horizontal = 8.dp, vertical = 10.dp),
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
				) {
					Column(Modifier.weight(1f)) {
						Text(read.title, color = Theme.colors.fg, style = Theme.text(14f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
						Text("${Reading.minutesLeft(read.count, read.index, read.wpm)} min left · ${read.wpm} wpm", Modifier.padding(top = 3.dp), color = Theme.colors.muted, style = Theme.text(12f))
						Box(Modifier.padding(top = 7.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Theme.colors.surface3)) {
							Box(Modifier.fillMaxHeight().fillMaxWidth(read.progress.coerceIn(0f, 1f)).background(Theme.colors.primary))
						}
					}
					Box(Modifier.size(36.dp).clip(CircleShape).background(Theme.colors.surface3).clickable { nav.push(Page.Reader(read)) }, contentAlignment = Alignment.Center) {
						Glyph("play", 19f)
					}
				}
			}
		}
		Row(
			Modifier.padding(top = 12.dp).fillMaxWidth().height(48.dp).clip(CircleShape).background(Theme.colors.surface2)
				.clickable { offerOf(app, clipboard.getText()?.text.orEmpty())?.let { nav.offer = it } ?: app.repo.say("Nothing to paste") }.padding(horizontal = 16.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			Glyph("content_paste", 20f, Theme.colors.muted)
			Text("Paste a text", color = Theme.colors.muted, style = Theme.text(15f))
		}
	}
}

/** "Read fast": what the text is, the speed, here or on the PC. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadSheet(app: App, nav: Nav, offer: ReadText) {
	var wpm by remember(offer.id) { mutableIntStateOf(offer.wpm) }
	ModalBottomSheet({ nav.offer = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Theme.colors.surface,
		shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)) {
		Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 20.dp).navigationBarsPadding()) {
			Text("Read fast", color = Theme.colors.fg, style = Theme.text(20f, 700, (-0.3).sp))
			val left = offer.count - offer.index
			Text(
				"${Reading.number(offer.count)} words · about ${Reading.minutesLeft(left, 0, wpm)} min at $wpm wpm", Modifier.padding(top = 4.dp),
				color = Theme.colors.muted, style = Theme.text(13f),
			)
			Text(
				offer.text, Modifier.padding(top = 12.dp).fillMaxWidth().heightIn(max = 96.dp).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface2)
					.padding(horizontal = 14.dp, vertical = 12.dp),
				color = Theme.colors.muted, style = Theme.text(13f).copy(lineHeight = 1.5.em), overflow = TextOverflow.Ellipsis,
			)
			Row(Modifier.padding(top = 14.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				for (speed in Reading.speeds) ActionChip("$speed", on = wpm == speed) {
					wpm = speed
					app.repo.prefs.edit().putInt("reader-wpm", speed).apply()
				}
			}
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Btn("On the PC", {
					val read = offer.copy(wpm = wpm, at = System.currentTimeMillis())
					nav.offer = null
					app.repo.launch { app.repo.readOnPc(read) }
				}, Modifier.weight(1f), primary = false, icon = "monitor")
				Btn("Read here", {
					val read = offer.copy(wpm = wpm, at = System.currentTimeMillis())
					nav.offer = null
					nav.go(TabId.Todos)
					nav.todosView = READING
					nav.push(Page.Reader(read))
				}, Modifier.weight(1f), icon = "play")
			}
		}
	}
}

// ── the reader: one word at a time ────────────────────────────────────────
@Composable
fun ReaderScreen(app: App, nav: Nav, start: ReadText) {
	val repo = app.repo
	val words = remember(start.id) { Reading.words(start.text) }
	if (words.isEmpty()) {
		LaunchedEffect(Unit) { nav.pop() }
		return
	}
	val view = LocalView.current
	var index by remember(start.id) { mutableIntStateOf(if (start.finished) 0 else start.index.coerceIn(0, words.lastIndex)) }
	var wpm by remember(start.id) { mutableIntStateOf(start.wpm.takeIf { it in 100..1000 } ?: 300) }
	var playing by remember(start.id) { mutableStateOf(true) }
	var counting by remember(start.id) { mutableIntStateOf(3) }
	fun now() = start.copy(index = index, count = words.size, wpm = wpm, at = System.currentTimeMillis())
	val current by rememberUpdatedState(now())

	LaunchedEffect(playing, counting, index, wpm) {
		if (!playing) return@LaunchedEffect
		if (counting > 0) {
			delay(650)
			counting -= 1
			return@LaunchedEffect
		}
		delay(Reading.duration(words[index], wpm))
		if (index < words.lastIndex) {
			index += 1
			// kept here now and then; it goes out when the words stop
			if (index % 25 == 0) repo.keepReading(current, send = false)
		} else playing = false
	}
	LaunchedEffect(playing) { repo.keepReading(current, send = !playing) }
	DisposableEffect(playing) {
		view.keepScreenOn = playing
		onDispose { view.keepScreenOn = false }
	}
	DisposableEffect(start.id) { onDispose { repo.launch { repo.keepReading(current, send = true) } } }

	fun play() {
		if (index >= words.lastIndex) index = 0
		counting = 3
		playing = true
	}

	Column(Modifier.fillMaxSize().background(Theme.colors.bg).padding(horizontal = 22.dp).padding(top = 12.dp, bottom = 28.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Box(Modifier.size(36.dp).clip(CircleShape).clickable { nav.pop() }, contentAlignment = Alignment.Center) { Glyph("arrow_left", 22f) }
			Text(start.title, Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(13f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Text("$wpm wpm", Modifier.clip(CircleShape).clickable {
				wpm = Reading.speeds.firstOrNull { it > wpm } ?: Reading.speeds.first()
				repo.prefs.edit().putInt("reader-wpm", wpm).apply()
			}.padding(horizontal = 6.dp, vertical = 4.dp), color = Theme.colors.muted, style = Theme.text(13f))
		}
		Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
			Text(if (counting > 0) "" else words.getOrElse(index - 1) { "" }, Modifier.height(20.dp), color = Theme.colors.faint, style = Theme.text(15f), maxLines = 1)
			Guide()
			Box(Modifier.fillMaxWidth().height(72.dp), contentAlignment = Alignment.Center) {
				if (counting > 0) Text("$counting", color = Theme.colors.muted, style = Theme.text(52f, 600))
				else Word(words[index])
			}
			Guide()
			Text(if (counting > 0) "" else words.getOrElse(index + 1) { "" }, Modifier.height(20.dp), color = Theme.colors.faint, style = Theme.text(15f), maxLines = 1)
		}
		Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Theme.colors.surface3)) {
			Box(Modifier.fillMaxHeight().fillMaxWidth(if (words.size > 1) index.toFloat() / words.lastIndex else 1f).background(Theme.colors.primary))
		}
		Text(
			"${Reading.number(index + 1)} of ${Reading.number(words.size)}", Modifier.fillMaxWidth().padding(top = 8.dp),
			color = Theme.colors.muted, style = Theme.text(12f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
		)
		Row(Modifier.fillMaxWidth().padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(22.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
			Round("rewind_10", 54.dp, Theme.colors.surface2, Theme.colors.fg) { index = Reading.back(index) }
			Round(if (playing) "pause" else "play", 74.dp, Theme.colors.primary, Theme.colors.onPrimary) { if (playing) { playing = false; counting = 0 } else play() }
			Round("monitor", 54.dp, Theme.colors.surface2, Theme.colors.fg) {
				playing = false
				counting = 0
				val read = now()
				repo.launch { if (repo.readOnPc(read)) nav.pop() }
			}
		}
	}
}

@Composable
private fun Guide() = Box(Modifier.width(2.dp).height(14.dp).background(Theme.colors.faint))

/** the word with its pivot letter on the centre, the part before it right-aligned, the rest left */
@Composable
private fun Word(word: String) {
	val pivot = Reading.pivot(word).coerceIn(0, (word.length - 1).coerceAtLeast(0))
	val longest = maxOf(pivot, word.length - pivot - 1)
	val size = when {
		longest <= 6 -> 52f
		longest <= 9 -> 40f
		longest <= 12 -> 32f
		else -> 26f
	}
	val style = Theme.text(size, 600, (-0.5).sp)
	Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
		Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { Text(word.take(pivot), color = Theme.colors.fg, style = style, maxLines = 1, softWrap = false) }
		Text(word.substring(pivot, (pivot + 1).coerceAtMost(word.length)), color = Theme.colors.red, style = style, maxLines = 1, softWrap = false)
		Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) { Text(word.drop(pivot + 1), color = Theme.colors.fg, style = style, maxLines = 1, softWrap = false) }
	}
}

@Composable
private fun Round(icon: String, size: androidx.compose.ui.unit.Dp, background: Color, tint: Color, onClick: () -> Unit) {
	Box(Modifier.size(size).clip(CircleShape).background(background).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
		Glyph(icon, if (size > 60.dp) 32f else 22f, tint)
	}
}
