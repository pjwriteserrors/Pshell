package dev.pshell.rhymes.ui

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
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
import dev.pshell.lib.ui.ChipRow
import dev.pshell.lib.ui.ConfirmSheet
import dev.pshell.lib.ui.EmptyState
import dev.pshell.lib.ui.HeaderAction
import dev.pshell.lib.ui.KitChip
import dev.pshell.lib.ui.KitSheet
import dev.pshell.lib.ui.PageHeader
import dev.pshell.lib.ui.Segmented
import dev.pshell.lib.ui.SettingRow
import dev.pshell.lib.ui.SettingToggle
import dev.pshell.lib.ui.SettingsGroup
import dev.pshell.lib.ui.SettingsPage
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
	var droppingIdea by remember { mutableStateOf<Idea?>(null) }
	var opened by remember { mutableStateOf<Idea?>(null) }
	var adding by remember { mutableStateOf(false) }
	val terms = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
	val songs = if (nav.chip == 2) emptyList() else library.songs.filter { song ->
		terms.all { term -> song.title.lowercase().contains(term) || (song.text ?: "").lowercase().contains(term) }
	}
	val ideas = if (nav.chip == 1) emptyList() else library.ideas.filter { idea -> terms.all { idea.text.lowercase().contains(it) } }
	LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = dev.pshell.lib.ui.dockPadding(horizontal = 0.dp)) {
		item {
			PageHeader(tr("Songs"), actions = listOf(
				HeaderAction("plus") { adding = true },
				HeaderAction("cog_outline") { nav.push(Page.Settings) },
			))
			ChipRow(Modifier.padding(bottom = 10.dp)) {
				listOf("All", "Songs", "Ideas").forEachIndexed { i, label -> KitChip(tr(label), on = nav.chip == i) { nav.chip = i } }
				KitChip(tr("Search"), on = searching, icon = "magnify") { searching = !searching; query = "" }
			}
			if (searching) Field(query, { query = it }, tr("Search"), Modifier.padding(bottom = 14.dp), icon = "magnify")
		}
		if (songs.isNotEmpty()) item {
			Card(tight = true) {
				for (song in songs) SongRow(song, onClick = { nav.open(song.id) }, onLongClick = { dropping = song })
			}
		}
		if (ideas.isNotEmpty()) item {
			if (songs.isNotEmpty()) Label(tr("Ideas"))
			Card(tight = true) { ideas.forEachIndexed { index, idea -> IdeaLine(idea, index > 0, onLongClick = { droppingIdea = idea }) { opened = idea } } }
		}
		if (songs.isEmpty() && ideas.isEmpty()) item {
			EmptyState(if (nav.chip == 2) "lightbulb_outline" else "feather", if (query.isNotBlank()) tr("Nothing found") else if (nav.chip == 2) tr("No ideas") else tr("No songs"),
				Modifier.padding(top = 40.dp))
		}
	}
	if (adding) NewSheet(onDismiss = { adding = false }, start = if (nav.chip == 2) 1 else 0) { idea, title ->
		adding = false
		if (idea) app.repo.addIdea(title)
		else scope.launch { nav.open(app.repo.create(title)) }
	}
	opened?.let { idea ->
		KitSheet({ opened = null }, tr("Idea")) {
			Text(idea.text, Modifier.padding(bottom = 16.dp), color = Theme.colors.fg, style = Theme.text(16f).copy(lineHeight = 22.sp))
			Btn(tr("Write"), {
				opened = null
				scope.launch {
					val id = app.repo.create(idea.text.take(60))
					app.repo.write(id, "", idea.text)
					app.repo.dropIdea(idea.id)
					nav.open(id)
				}
			}, Modifier.fillMaxWidth(), icon = "feather")
			Btn(tr("Delete"), { opened = null; droppingIdea = idea }, Modifier.fillMaxWidth().padding(top = 8.dp), primary = false, icon = "delete_outline")
		}
	}
	dropping?.let { song ->
		ConfirmSheet(tr("Delete “%s”?", song.title), tr("Delete"), onConfirm = { app.repo.delete(song.id); dropping = null }, onDismiss = { dropping = null })
	}
	droppingIdea?.let { idea ->
		ConfirmSheet(tr("Delete this idea?"), tr("Delete"), onConfirm = { app.repo.dropIdea(idea.id); droppingIdea = null }, onDismiss = { droppingIdea = null })
	}
}

/** New song or idea: the kind, a title. */
@Composable
private fun NewSheet(onDismiss: () -> Unit, start: Int, onCreate: (idea: Boolean, title: String) -> Unit) {
	var kind by remember { mutableStateOf(start) }
	var title by remember { mutableStateOf("") }
	KitSheet(onDismiss, tr("New")) {
		Segmented(listOf(tr("Song"), tr("Idea")), kind, { kind = it }, Modifier.fillMaxWidth().padding(bottom = 12.dp))
		Field(title, { title = it }, if (kind == 1) tr("Idea…") else tr("Title"), onDone = { if (kind == 0 || title.isNotBlank()) onCreate(kind == 1, title) })
		Btn(tr("Create"), { if (kind == 0 || title.isNotBlank()) onCreate(kind == 1, title) }, Modifier.fillMaxWidth().padding(top = 16.dp))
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
			if (song.beat == null) add(tr("No beat"))
			if (song.beat != null && song.bpm <= 0) add(tr("Beat"))
			when {
				song.mix != null -> add(tr("mixdown"))
				song.takes.isNotEmpty() -> add(Format.plural(song.takes.size, "%d take", "%d takes"))
				song.beat == null -> add(Format.plural(song.written.lines.size, "%d line", "%d lines"))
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

// ── 7. Daily ─────────────────────────────────────────────────────────────────
@Composable
fun DailyScreen(app: App, nav: Nav) {
	val library by app.repo.library.collectAsState()
	val pc by app.repo.pc.collectAsState()
	val playing by app.session.player.playing.collectAsState()
	val scope = rememberCoroutineScope()
	val day = library.today
	val streak = library.streak()
	LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = dev.pshell.lib.ui.dockPadding(horizontal = 0.dp)) {
		item {
			PageHeader(tr("Daily"))
			if (streak > 0) Row(Modifier.padding(bottom = 10.dp)) { dev.pshell.lib.ui.Chip(Format.plural(streak, "%d day", "%d days"), "fire", Theme.colors.amber) }
		}
		item {
			val today = LocalDate.now().toString()
			if (day == null || day.date != today && pc != null) {
				Btn(tr("Draw today"), { scope.launch { app.repo.draw() } }, Modifier.fillMaxWidth().padding(bottom = 12.dp), icon = "fire")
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
			Label(tr("Log"))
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
		Text(listOf(Format.weekday(day.date), info.category.let { if (it.isNotEmpty()) tr("%s type beat", it) else "" }, tr("%s left", Format.plural(left, "%d day", "%d days"))).filter { it.isNotEmpty() }.joinToString(" · "),
			color = Theme.colors.muted, style = Theme.text(12f))
		Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.Bottom) {
			Text(info.word, color = Theme.colors.fg, style = Theme.text(34f, 800, (-1).sp))
			if (Lyrics.used(day.text ?: "", info.word)) Text(tr("✓ used"), Modifier.padding(start = 6.dp, bottom = 6.dp), color = Theme.colors.green, style = Theme.text(13f, 600))
		}
		Text(listOf(info.credit, Format.bpm(day.bpm.takeIf { it > 0 } ?: info.bpm), day.keyName).filter { it.isNotEmpty() }.joinToString(" · "), color = Theme.colors.muted, style = Theme.text(12.5f))
		val terms = buildList {
			add(tr("Free for profit"))
			if (info.creditRequired && info.credit.isNotEmpty()) add(tr("credit “%s”", info.credit))
			if (info.limit.isNotEmpty()) add(info.limit)
		}
		Text(terms.joinToString(" · "), Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.18f)).padding(horizontal = 10.dp, vertical = 8.dp),
			color = Theme.colors.muted, style = Theme.text(11.5f).copy(lineHeight = 16.sp))
		Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Btn(tr("Beat"), onPlay, Modifier.weight(1f), primary = false, icon = if (playing) "pause" else "play", height = 40.dp, size = 13f, padding = 8.dp)
			Btn(tr("Write"), onWrite, Modifier.weight(1f), primary = false, icon = "pencil_outline", height = 40.dp, size = 13f, padding = 8.dp)
			Btn(if (kept.isNotEmpty() || day.keepAsked > 0) tr("Kept") else tr("Keep"), onKeep, Modifier.weight(1f), icon = "content_save_outline", height = 40.dp, size = 13f, padding = 8.dp,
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
				Text(date.dayOfWeek.getDisplayName(java.time.format.TextStyle.NARROW, Lang.locale), color = color, style = Theme.text(11f, if (isToday) 700 else 400))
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
		kept -> tr("Kept as %s", keptAs)
		here != null -> listOf(first.takeIf { it.isNotEmpty() }?.let { "“$it…”" }.orEmpty(), tr("%s left", Format.plural(Format.left(entry.date), "%d day", "%d days"))).filter { it.isNotEmpty() }.joinToString(" · ")
		else -> listOf(first.takeIf { it.isNotEmpty() }?.let { "“$it…”" }.orEmpty(), tr("Gone")).filter { it.isNotEmpty() }.joinToString(" · ")
	}
	ListRow(if (kept) "content_save_outline" else "text_box_outline", title, iconColor = if (kept) Theme.colors.green else Theme.colors.fg,
		onClick = if (here != null) onClick else null, subtitle = { Sub(sub) })
}

// ── Versions (a tab of the song) ─────────────────────────────────────────────
@Composable
fun VersionsTab(app: App, nav: Nav, songId: String, modifier: Modifier = Modifier) {
	val library by app.repo.library.collectAsState()
	val versions = library.versionsOf(songId)
	var restoring by remember { mutableStateOf<dev.pshell.rhymes.data.Version?>(null) }
	LazyColumn(modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
		item {
			Card(tight = true) {
				ListRow("content_save_outline", tr("Keep a version"), iconColor = Theme.colors.primary, onClick = { app.repo.keepVersion(songId) })
			}
		}
		if (versions.isNotEmpty()) item {
			Card(tight = true) {
				for (version in versions) {
					val first = Lyrics.written(version.text).first
					ListRow(if (version.why == "kept") "content_save_outline" else "history", Format.day(version.at) + " · " + java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(java.util.Date((version.at * 1000).toLong())),
						onClick = { restoring = version }, subtitle = { Sub(first) })
				}
			}
		} else item { EmptyState("history", tr("No versions"), Modifier.padding(top = 24.dp)) }
	}
	restoring?.let { version ->
		ConfirmSheet(tr("Go back to this version?"), tr("Restore"), onConfirm = { app.repo.restore(version); restoring = null; nav.songTab = SongTab.Sheet }, onDismiss = { restoring = null }) {
			Text(version.text.trim().lines().take(8).joinToString("\n"), color = Theme.colors.muted, style = Theme.text(13f).copy(lineHeight = 18.sp),
				modifier = Modifier.padding(bottom = 8.dp).border(1.dp, Theme.colors.line, RoundedCornerShape(12.dp)).padding(10.dp))
		}
	}
}

// ── Settings ─────────────────────────────────────────────────────────────────
@Composable
fun RhymesSettings(app: App, nav: Nav) {
	val prefs = app.repo.prefs
	var monitor by remember { mutableStateOf(prefs.getBoolean("monitor", false)) }
	var latency by remember { mutableStateOf(prefs.getFloat("latency", 120f)) }
	var editLatency by remember { mutableStateOf(false) }
	SettingsPage(nav::pop) {
		SettingsGroup {
			SettingToggle("headphones", tr("Monitor while recording"), monitor, {
				monitor = it
				prefs.edit().putBoolean("monitor", it).apply()
			})
			SettingRow("timer_outline", tr("Latency"), value = "${Math.round(latency)} ms", nav = true, onClick = { editLatency = true })
		}
	}
	if (editLatency) {
		var value by remember { mutableStateOf(latency) }
		KitSheet({ editLatency = false }, tr("Latency")) {
			Text("${Math.round(value)} ms", color = Theme.colors.fg, style = Theme.text(15f, 600))
			androidx.compose.material3.Slider(value, { value = it }, valueRange = 0f..400f, steps = 39,
				colors = androidx.compose.material3.SliderDefaults.colors(thumbColor = Theme.colors.primary, activeTrackColor = Theme.colors.primary))
			Btn(tr("Done"), {
				latency = value
				prefs.edit().putFloat("latency", value).apply()
				editLatency = false
			}, Modifier.fillMaxWidth().padding(top = 12.dp))
		}
	}
}

@Suppress("unused")
private val spacer = @Composable { Spacer(Modifier.height(1.dp)) }
