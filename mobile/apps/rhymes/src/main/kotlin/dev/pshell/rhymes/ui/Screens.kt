package dev.pshell.rhymes.ui

import androidx.compose.foundation.layout.navigationBarsPadding

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Sub
import dev.pshell.lib.ui.Theme
import dev.pshell.rhymes.App
import dev.pshell.rhymes.data.Format
import dev.pshell.rhymes.data.Idea
import dev.pshell.rhymes.data.LogEntry
import dev.pshell.rhymes.data.Lyrics
import dev.pshell.rhymes.data.Song
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate

// ── 1. Songs ─────────────────────────────────────────────────────────────────
@Composable
fun SongsScreen(app: App, nav: Nav) {
	val library by app.repo.library.collectAsState()
	val scope = rememberCoroutineScope()
	var searching by remember { mutableStateOf(false) }
	var query by remember { mutableStateOf("") }
	var dropping by remember { mutableStateOf<Song?>(null) }
	val songs = if (query.isBlank()) library.songs else library.songs.filter { song ->
		val terms = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
		terms.all { term -> song.title.lowercase().contains(term) || (song.text ?: "").lowercase().contains(term) }
	}
	Box(Modifier.fillMaxSize()) {
		LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 6.dp, bottom = 190.dp)) {
			item {
				TabHead("Songs") { dev.pshell.lib.ui.RoundIcon(if (searching) "close" else "magnify", size = 36.dp) { searching = !searching; query = "" } }
				if (searching) Field(query, { query = it }, "Search", Modifier.padding(bottom = 14.dp), icon = "magnify")
			}
			val today = library.today
			if (today != null && !searching) item { DailyCard(today, library.streak()) { nav.go(TabId.Daily) } }
			if (songs.isNotEmpty()) item {
				Card(tight = true) {
					for (song in songs) SongRow(song, onClick = { nav.open(song.id) }, onLongClick = { dropping = song })
				}
			}
			val ideas = if (query.isBlank()) library.ideas.take(2) else library.ideas.filter { it.text.contains(query, ignoreCase = true) }
			if (ideas.isNotEmpty()) item {
				Label("Ideas")
				Card(tight = true) { ideas.forEachIndexed { index, idea -> IdeaLine(idea, index > 0) { nav.go(TabId.Ideas) } } }
			}
		}
		dev.pshell.lib.ui.Fab("plus", "Song", { scope.launch { nav.open(app.repo.create()) } }, Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 20.dp, bottom = 104.dp))
	}
	dropping?.let { song ->
		Ask("Delete “${song.title}”?", "Delete", { app.repo.delete(song.id); dropping = null }, { dropping = null })
	}
}

/** `.fab` */
@Composable
fun Fab(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
	Row(
		modifier.height(56.dp).clip(RoundedCornerShape(20.dp)).background(Theme.colors.primary).clickable(onClick = onClick).padding(horizontal = 20.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Glyph("plus", 22f, Theme.colors.onPrimary)
		Text(text, color = Theme.colors.onPrimary, style = Theme.text(14.5f, 600))
	}
}

/** `.daily-card` */
@Composable
private fun DailyCard(day: Song, streak: Int, onClick: () -> Unit) {
	val info = day.day ?: return
	Row(
		Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Theme.colors.primarySoft).clickable(onClick = onClick).padding(14.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.size(54.dp).clip(CircleShape).background(Brush.sweepGradient(listOf(Theme.colors.primary, Theme.colors.pink, Theme.colors.primary))), contentAlignment = Alignment.Center) {
			Box(Modifier.size(16.dp).clip(CircleShape).background(Theme.colors.bg))
		}
		Column(Modifier.weight(1f)) {
			Text(if (day.date == LocalDate.now().toString()) "Today's beat" else Format.weekday(day.date), color = Theme.colors.fg, style = Theme.text(15f, 700), maxLines = 1)
			Text(listOf(info.category.let { if (it.isNotEmpty()) "$it type" else it }, info.credit).filter { it.isNotEmpty() }.joinToString(" · "), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			if (info.word.isNotEmpty()) Text("“${info.word}”", Modifier.padding(top = 4.dp), color = Theme.colors.primary, style = Theme.text(13f, 700))
		}
		if (streak > 0) Column(horizontalAlignment = Alignment.CenterHorizontally) {
			Text("$streak", color = Theme.colors.amber, style = Theme.text(20f, 700))
			Text(if (streak == 1) "day" else "days", color = Theme.colors.muted, style = Theme.text(11f))
		}
	}
}

@Composable
private fun SongRow(song: Song, onClick: () -> Unit, onLongClick: () -> Unit) {
	Column {
		SongLine(song, onClick, onLongClick)
		val strip = sectionStrip(song.text)
		if (strip.isNotEmpty()) Row(Modifier.padding(start = 64.dp, end = 12.dp, bottom = 8.dp).fillMaxWidth().height(4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
			for (part in strip.take(12)) Box(Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(2.dp)).background(sectionColor(part)))
		}
	}
}

/** the colour of a section kind in the strip */
@Composable
private fun sectionColor(kind: String): androidx.compose.ui.graphics.Color = when {
	kind.startsWith("hook") || kind.startsWith("chorus") || kind.startsWith("refrain") -> Theme.colors.pink
	kind.startsWith("verse") || kind.startsWith("strophe") || kind.startsWith("part") -> Theme.colors.primary
	kind.startsWith("bridge") -> Theme.colors.blue
	kind.startsWith("intro") || kind.startsWith("outro") -> Theme.colors.faint
	else -> Theme.colors.cyan
}

@Composable
private fun SongLine(song: Song, onClick: () -> Unit, onLongClick: () -> Unit) {
	val color = when {
		song.beat == null -> Theme.colors.faint
		song.mix != null -> Theme.colors.blue
		else -> Theme.colors.primary
	}
	ListRow(if (song.beat == null) "text_box_outline" else "music_note", song.title, iconColor = color, onClick = onClick, onLongClick = onLongClick, subtitle = {
		if (song.beat != null && song.bpm > 0) {
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
				Glyph("waveform", 13f, Theme.colors.muted)
				Sub(Format.bpm(song.bpm))
			}
		}
		val parts = buildList {
			if (song.beat == null) add("No beat")
			if (song.beat != null && song.bpm <= 0) add("Beat")
			when {
				song.mix != null -> add("mixdown")
				song.takes.isNotEmpty() -> add(Format.plural(song.takes.size, "take"))
				song.beat == null -> add(Format.plural(song.written.lines.size, "line"))
			}
			add(Format.day(song.modified))
		}.filter { it.isNotEmpty() }
		Sub((if (song.beat != null && song.bpm > 0) "· " else "") + parts.joinToString(" · "))
	})
}

/** `.idea` */
@Composable
private fun IdeaLine(idea: Idea, divider: Boolean, onLongClick: (() -> Unit)? = null, onClick: () -> Unit = {}) {
	if (divider) HorizontalDivider(color = Theme.colors.line, thickness = 1.dp)
	Text(
		idea.text, Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(horizontal = 10.dp, vertical = 9.dp),
		color = Theme.colors.fg, style = Theme.text(13.5f),
	)
}

// ── Ideas ────────────────────────────────────────────────────────────────────
@Composable
fun IdeasScreen(app: App) {
	val library by app.repo.library.collectAsState()
	var text by remember { mutableStateOf("") }
	var dropping by remember { mutableStateOf<Idea?>(null) }
	LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 6.dp, bottom = 24.dp)) {
		item {
			TabHead("Ideas")
			Field(text, { text = it }, "Idea…", Modifier.padding(bottom = 14.dp), icon = "lightbulb_outline", onDone = {
				app.repo.addIdea(text)
				text = ""
			})
		}
		if (library.ideas.isNotEmpty()) item {
			Card(tight = true) {
				library.ideas.forEachIndexed { index, idea -> IdeaLine(idea, index > 0, onLongClick = { dropping = idea }) }
			}
		}
	}
	dropping?.let { idea -> Ask("Delete this idea?", "Delete", { app.repo.dropIdea(idea.id); dropping = null }, { dropping = null }) }
}

// ── 7. Daily ─────────────────────────────────────────────────────────────────
@Composable
fun DailyScreen(app: App, nav: Nav) {
	val library by app.repo.library.collectAsState()
	val pc by app.repo.pc.collectAsState()
	val playing by app.session.player.playing.collectAsState()
	val scope = rememberCoroutineScope()
	val day = library.today
	val streak = library.streak()
	LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 6.dp, bottom = 24.dp)) {
		item {
			TabHead("Daily") { if (streak > 0) dev.pshell.lib.ui.Chip(Format.plural(streak, "day"), "fire", Theme.colors.amber) }
		}
		item {
			val today = LocalDate.now().toString()
			if (day == null || day.date != today && pc != null) {
				Btn("Draw today", { scope.launch { app.repo.draw() } }, Modifier.fillMaxWidth().padding(bottom = 12.dp), icon = "fire")
			}
			if (day != null) DayHero(app, day, playing && app.session.player.loaded.isNotEmpty() && app.session.loadedSong == day.id,
				onPlay = {
					scope.launch {
						val player = app.session.player
						if (app.session.loadedSong == day.id && player.playing.value) player.stop()
						else if (app.session.prepare(day)) player.play()
					}
				},
				onWrite = { nav.open(day.id) },
				onKeep = { app.repo.keep(day) })
		}
		item { Week(library) }
		val log = library.log.filter { it.date != day?.date }
		if (log.isNotEmpty()) item {
			Label("Log")
			Card(tight = true) { for (entry in log) LogRow(library, entry) { library.byId["d:${entry.date}"]?.let { nav.open(it.id) } } }
		}
	}
}

/** `.dhero` */
@Composable
private fun DayHero(app: App, day: Song, playing: Boolean, onPlay: () -> Unit, onWrite: () -> Unit, onKeep: () -> Unit) {
	val info = day.day ?: return
	val kept = app.repo.library.value.log.firstOrNull { it.date == day.date }?.kept.orEmpty()
	Column(
		Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp))
			.background(Brush.linearGradient(listOf(Theme.colors.primary.copy(alpha = 0.22f), Theme.colors.pink.copy(alpha = 0.12f)))).padding(16.dp),
	) {
		val left = Format.left(day.date)
		Text(listOf(Format.weekday(day.date), info.category.let { if (it.isNotEmpty()) "$it type beat" else "" }, Format.plural(left, "day") + " left").filter { it.isNotEmpty() }.joinToString(" · "),
			color = Theme.colors.muted, style = Theme.text(12f))
		Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.Bottom) {
			Text(info.word, color = Theme.colors.fg, style = Theme.text(34f, 800, (-1).sp))
			if (Lyrics.used(day.text ?: "", info.word)) Text("✓ used", Modifier.padding(start = 6.dp, bottom = 6.dp), color = Theme.colors.green, style = Theme.text(13f, 600))
		}
		Text(listOf(info.credit, Format.bpm(day.bpm.takeIf { it > 0 } ?: info.bpm), day.keyName).filter { it.isNotEmpty() }.joinToString(" · "), color = Theme.colors.muted, style = Theme.text(12.5f))
		val terms = buildList {
			add("Free for profit")
			if (info.creditRequired && info.credit.isNotEmpty()) add("credit “${info.credit}”")
			if (info.limit.isNotEmpty()) add(info.limit)
		}
		Text(terms.joinToString(" · "), Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.18f)).padding(horizontal = 10.dp, vertical = 8.dp),
			color = Theme.colors.muted, style = Theme.text(11.5f).copy(lineHeight = 16.sp))
		Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Btn("Beat", onPlay, Modifier.weight(1f), primary = false, icon = if (playing) "pause" else "play", height = 40.dp, size = 13f, padding = 8.dp)
			Btn("Write", onWrite, Modifier.weight(1f), primary = false, icon = "pencil_outline", height = 40.dp, size = 13f, padding = 8.dp)
			Btn(if (kept.isNotEmpty() || day.keepAsked > 0) "Kept" else "Keep", onKeep, Modifier.weight(1f), icon = "content_save_outline", height = 40.dp, size = 13f, padding = 8.dp,
				enabled = kept.isEmpty() && day.keepAsked <= 0)
		}
	}
}

/** `.cal7`: this week, written days green, today tinted. */
@Composable
private fun Week(library: dev.pshell.rhymes.data.Library) {
	val today = LocalDate.now()
	val monday = today.with(DayOfWeek.MONDAY)
	val written = (library.log.filter { it.words > 0 }.map { it.date } + library.days.filter { it.written.words > 0 }.map { it.date }).toSet()
	Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		for (i in 0..6) {
			val date = monday.plusDays(i.toLong())
			val isToday = date == today
			val done = date.toString() in written
			val (background, color) = when {
				isToday -> Theme.colors.primarySoft to Theme.colors.primary
				done -> Theme.colors.green.copy(alpha = 0.15f) to Theme.colors.green
				else -> Theme.colors.surface to Theme.colors.muted
			}
			Box(Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(12.dp)).background(background), contentAlignment = Alignment.Center) {
				Text(date.dayOfWeek.name.take(1), color = color, style = Theme.text(11f, if (isToday) 700 else 400))
			}
		}
	}
}

@Composable
private fun LogRow(library: dev.pshell.rhymes.data.Library, entry: LogEntry, onClick: () -> Unit) {
	val kept = entry.kept.isNotEmpty()
	val here = library.byId["d:${entry.date}"]
	val title = listOf("“${entry.info.word}”", entry.info.category).filter { it.length > 2 }.joinToString(" · ")
	val keptAs = if (kept) library.songs.firstOrNull { it.folder == entry.kept }?.title ?: entry.kept else ""
	val first = here?.written?.first?.ifEmpty { null } ?: entry.first
	val sub = when {
		kept -> "Kept as $keptAs"
		here != null -> listOf(first.takeIf { it.isNotEmpty() }?.let { "“$it…”" }.orEmpty(), Format.plural(Format.left(entry.date), "day") + " left").filter { it.isNotEmpty() }.joinToString(" · ")
		else -> listOf(first.takeIf { it.isNotEmpty() }?.let { "“$it…”" }.orEmpty(), "Gone").filter { it.isNotEmpty() }.joinToString(" · ")
	}
	ListRow(if (kept) "content_save_outline" else "text_box_outline", title, iconColor = if (kept) Theme.colors.green else Theme.colors.fg,
		onClick = if (here != null) onClick else null, subtitle = { Sub(sub) })
}

// ── Versions (from the sheet's menu) ─────────────────────────────────────────
@Composable
fun VersionsScreen(app: App, nav: Nav, songId: String) {
	val library by app.repo.library.collectAsState()
	val versions = library.versionsOf(songId)
	var restoring by remember { mutableStateOf<dev.pshell.rhymes.data.Version?>(null) }
	Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
		PageHead("Versions", nav::pop) { IconBtn("content_save_outline") { app.repo.keepVersion(songId) } }
		LazyColumn(Modifier.weight(1f)) {
			if (versions.isNotEmpty()) item {
				Card(tight = true) {
					for (version in versions) {
						val first = Lyrics.written(version.text).first
						ListRow(if (version.why == "kept") "content_save_outline" else "history", Format.day(version.at) + " · " + java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(java.util.Date((version.at * 1000).toLong())),
							onClick = { restoring = version }, subtitle = { Sub(first) })
					}
				}
			}
		}
	}
	restoring?.let { version ->
		Ask("Go back to this version?", "Restore", { app.repo.restore(version); restoring = null; nav.pop() }, { restoring = null }) {
			Text(version.text.trim().lines().take(8).joinToString("\n"), color = Theme.colors.muted, style = Theme.text(13f).copy(lineHeight = 18.sp),
				modifier = Modifier.border(1.dp, Theme.colors.line, RoundedCornerShape(12.dp)).padding(10.dp))
		}
	}
}

@Suppress("unused")
private val spacer = @Composable { Spacer(Modifier.height(1.dp)) }
