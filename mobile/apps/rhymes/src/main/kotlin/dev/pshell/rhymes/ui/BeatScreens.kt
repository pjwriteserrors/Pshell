package dev.pshell.rhymes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Bar
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Chip
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Sub
import dev.pshell.lib.ui.Theme
import dev.pshell.rhymes.App
import dev.pshell.rhymes.audio.Metronome
import dev.pshell.rhymes.audio.TakeMath
import dev.pshell.rhymes.data.Format
import dev.pshell.rhymes.data.LineTime
import dev.pshell.rhymes.data.Lyrics
import dev.pshell.rhymes.data.Song
import dev.pshell.rhymes.data.Take
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val SPEEDS = listOf(1f, 0.9f, 0.8f, 0.75f, 1.1f, 1.25f)

/** The beat of [song] in the player while the screen is there. */
@Composable
private fun Prepared(app: App, song: Song) {
	LaunchedEffect(song.id, song.beat?.nas, song.takes.map { it.file to it.on }, song.bpm, song.offset) { app.session.prepare(song) }
}

// ── 4. Beat ──────────────────────────────────────────────────────────────────
@Composable
fun BeatScreen(app: App, shell: Shell, nav: Nav, songId: String) {
	val library by app.repo.library.collectAsState()
	val song = library.byId[songId] ?: return
	Prepared(app, song)
	val player = app.session.player
	val position by player.position.collectAsState()
	val playing by player.playing.collectAsState()
	val speed by player.speed.collectAsState()
	val wave by app.session.wave.collectAsState()
	var metronome by remember { mutableStateOf(player.metronome) }
	var loop by remember(songId) { mutableStateOf(player.loop) }
	val taps = remember { mutableStateListOf<Long>() }
	val lines = song.lines
	val times = song.times
	val marks = Lyrics.marks(lines, times)
	val row = app.session.row(songId).let { r -> Lyrics.writtenRows(lines).firstOrNull { it >= r } ?: Lyrics.writtenRows(lines).lastOrNull() ?: 0 }
	val scope = rememberCoroutineScope()

	Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
		PageHead("Beat", nav::pop) {
			Menu(listOf(
				"Rap along" to { nav.push(Page.Rap(songId)) },
				"Takes" to { nav.push(Page.Takes(songId)) },
				"Clear the times" to { app.repo.set(songId, mapOf("timed" to dev.pshell.rhymes.data.Timed.pairs(lines, List(lines.size) { null }))) },
			))
		}
		if (song.beat == null && song.day == null) {
			Text("No beat", Modifier.padding(vertical = 40.dp).fillMaxWidth(), color = Theme.colors.muted, style = Theme.text(15f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
			return@Column
		}
		WaveView(
			wave, position, song.bpm, song.offset, song.bar, marks.map { it.t }, loop,
			onSeek = { at ->
				player.cue = at
				player.seek(at)
				app.repo.set(songId, mapOf("cue" to Math.round(at * 100) / 100.0), touch = false)
			},
			onLoop = { range ->
				loop = range
				player.loop = range
				app.repo.set(songId, mapOf("loop" to range?.let { listOf(it.first, it.second) }), touch = false)
			},
			modifier = Modifier.padding(bottom = 10.dp),
		)
		Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Tool({ Text(if (song.bpm > 0) Format.bpm(song.bpm).removeSuffix(" BPM") else "–", color = Theme.colors.fg, style = Theme.text(17f, 700)) }, "BPM · tap", false, Modifier.weight(1f),
				onLongClick = { taps.clear() }) {
				val now = System.currentTimeMillis()
				if (taps.isNotEmpty() && now - taps.last() > 2000) taps.clear()
				taps += now
				Metronome.tapped(taps)?.let { bpm ->
					// the first tap of this run is the bar's first beat
					val offset = if (playing) (player.now() - (taps.size - 1) * 60.0 / bpm).coerceAtLeast(0.0) else song.offset
					app.repo.set(songId, mapOf("bpm" to bpm, "offset" to Math.round(offset * 1000) / 1000.0))
				}
			}
			Tool({ Glyph("metronome", 17f, if (metronome) Theme.colors.primary else Theme.colors.fg) }, "Click", metronome, Modifier.weight(1f)) {
				metronome = !metronome
				player.metronome = metronome
			}
			val section = Lyrics.section(lines, row).ifEmpty { "line" }
			Tool({ Glyph("repeat", 17f, if (loop != null) Theme.colors.primary else Theme.colors.fg) }, if (loop != null) "Loop" else "Loop ${section.lowercase()}", loop != null, Modifier.weight(1f)) {
				val range = if (loop != null) null else sectionLoop(lines, times, row, wave.duration)
				loop = range
				player.loop = range
				app.repo.set(songId, mapOf("loop" to range?.let { listOf(it.first, it.second) }), touch = false)
			}
			Tool({ Text(Format.speed(speed), color = if (speed != 1f) Theme.colors.primary else Theme.colors.fg, style = Theme.text(17f, 700)) }, "Speed", speed != 1f, Modifier.weight(1f)) {
				player.setSpeed(SPEEDS[(SPEEDS.indexOf(speed) + 1) % SPEEDS.size])
			}
		}
		Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(22.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
			RoundIcon("stop") { player.stop() }
			Box(Modifier.size(60.dp).clip(RoundedCornerShape(22.dp)).background(Theme.colors.primary).clickable { player.toggle() }, contentAlignment = Alignment.Center) {
				Glyph(if (playing) "pause" else "play", 26f, Theme.colors.onPrimary)
			}
			RoundIcon("microphone_outline") { nav.push(Page.Takes(songId)) }
		}
		// the two lines timed last and the one that comes next
		val written = Lyrics.writtenRows(lines)
		val earlier = written.filter { it < row && times.getOrNull(it) is LineTime.At }.takeLast(2)
		Card(tight = true) {
			for (r in earlier) LineRow((times[r] as LineTime.At).let { Format.clock(it.seconds) }, lines[r], on = true, current = false)
			if (row in lines.indices) LineRow("next", lines[row], on = false, current = true)
		}
		Btn("Line starts now", {
			if (row !in lines.indices) return@Btn
			app.repo.time(songId, row, player.now())
			written.firstOrNull { it > row }?.let { app.session.row(songId, it) }
		}, Modifier.fillMaxWidth().padding(top = 4.dp).height(64.dp), size = 16f, enabled = playing)
		Box(Modifier.height(24.dp))
	}
}

/** The loop of the section [row] is in: from its first timed line to the next section's first (or the end). */
private fun sectionLoop(lines: List<String>, times: List<LineTime?>, row: Int, duration: Double): Pair<Double, Double>? {
	val rows = Lyrics.sectionRows(lines, row)
	val starts = rows.mapNotNull { (times.getOrNull(it) as? LineTime.At)?.seconds }
	val from = starts.minOrNull() ?: return null
	val after = (rows.last + 1 until lines.size).firstNotNullOfOrNull { (times.getOrNull(it) as? LineTime.At)?.seconds }
	val to = after ?: duration.takeIf { it > from } ?: return null
	return from to to
}

/** `.ln` inside a card: the start (or "next") and the line. */
@Composable
private fun LineRow(time: String, text: String, on: Boolean, current: Boolean) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (current) Theme.colors.surface2 else Color.Transparent).padding(horizontal = 8.dp, vertical = 7.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		Text(time, Modifier.width(30.dp), color = if (on) Theme.colors.primary else Theme.colors.faint, style = Theme.text(10f))
		Text(text, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f), maxLines = 2, overflow = TextOverflow.Ellipsis)
	}
}

// ── 5. Record a take ─────────────────────────────────────────────────────────
@Composable
fun TakesScreen(app: App, shell: Shell, nav: Nav, songId: String) {
	val library by app.repo.library.collectAsState()
	val song = library.byId[songId] ?: return
	Prepared(app, song)
	val player = app.session.player
	val recorder = app.session.recorder
	val recording by recorder.running.collectAsState()
	val level by recorder.level.collectAsState()
	val position by player.position.collectAsState()
	val pc by app.repo.pc.collectAsState()
	val scope = rememberCoroutineScope()
	var monitor by remember { mutableStateOf(app.repo.prefs.getBoolean("monitor", false)) }
	var line by remember { mutableStateOf(0.0) }
	var latency by remember { mutableStateOf(song.latency ?: app.repo.prefs.getFloat("latency", 120f).toDouble()) }
	var askLatency by remember { mutableStateOf(false) }
	var dropping by remember { mutableStateOf<Take?>(null) }
	var busy by remember { mutableStateOf("") }
	val lines = song.lines
	val written = Lyrics.writtenRows(lines)
	val row = app.session.row(songId).let { r -> written.firstOrNull { it >= r } ?: written.firstOrNull() ?: 0 }
	val rowTime = (song.times.getOrNull(row) as? LineTime.At)?.seconds ?: player.cue
	DisposableEffect(Unit) { onDispose { if (recorder.running.value) stopTake(app, song, row) } }

	Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
		PageHead("Takes", nav::pop) {
			Row(Modifier.clip(CircleShape).clickable {
				monitor = !monitor
				app.repo.prefs.edit().putBoolean("monitor", monitor).apply()
			}) { Chip("Monitor", "headphones", if (monitor) Theme.colors.primary else Theme.colors.muted) }
			Menu(listOf("Latency" to { askLatency = true }))
		}
		val count = if (recording) TakeMath.counting(position, line, song.bpm) else 0
		Column(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
			Text(if (recording && count > 0) "$count" else if (recording) Format.clock(position) else "${written.indexOf(row) + 1}",
				color = Theme.colors.primary, style = Theme.text(84f, 200).copy(lineHeight = 84.sp))
			Text(if (recording && count == 0) "line ${written.indexOf(row) + 1}" else "from line ${written.indexOf(row) + 1} · one bar counted in",
				Modifier.padding(top = 6.dp), color = Theme.colors.muted, style = Theme.text(13f))
		}
		Meter(level)
		Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
			Box(
				Modifier.size(98.dp).clip(CircleShape).background(Theme.colors.red.copy(alpha = 0.15f)).padding(8.dp).clip(CircleShape).background(Theme.colors.red)
					.clickable(remember { MutableInteractionSource() }, null) {
						if (recording) stopTake(app, song, row)
						else shell.askMicrophone {
							scope.launch {
								if (!app.session.prepare(song)) return@launch
								val countIn = TakeMath.countIn(song.bpm, song.bar)
								line = rowTime
								val from = TakeMath.from(rowTime, countIn)
								val name = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(Date()) + ".wav"
								val file = app.repo.takeFile(song, name)
								recorder.start(file, monitor)
								// the recorder needs a moment before it hears anything (rhymes.py does the same)
								var waited = 0
								while (recorder.startedNs == 0L && waited < 1000) { delay(10); waited += 10 }
								player.seek(from)
								player.play()
								val started = System.nanoTime()
								app.session.take = Pending(file, TakeMath.start(from, recorder.startedNs, started, latency), row)
							}
						}
					},
				contentAlignment = Alignment.Center,
			) { Glyph(if (recording) "stop" else "microphone", 32f, Color.White) }
		}
		if (song.takes.isNotEmpty()) {
			Label("Takes")
			Card(tight = true) {
				for (take in song.takes.sortedByDescending { it.created }) {
					val section = Lyrics.section(lines, take.line.coerceAtLeast(0))
					ListRow("microphone", listOf(take.name, section).filter { it.isNotEmpty() }.joinToString(" · "),
						iconColor = if (take == song.takes.maxByOrNull { it.created }) Theme.colors.red else Theme.colors.fg,
						onClick = { app.repo.editTake(songId, take.file, mapOf("on" to !take.on)) },
						onLongClick = { dropping = take },
						subtitle = {
							Sub("${Format.clock(take.start)} – ${Format.clock(take.start + take.length)} ·")
							if (take.on) Bar(take.gain.toFloat().coerceIn(0f, 1f), Modifier.width(60.dp)) else Sub("off")
						},
					) { if (take.on) Glyph("check", 20f, Theme.colors.green) }
				}
			}
		}
		if (pc != null) Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			val newest = song.takes.filter { it.on }.maxByOrNull { it.created }
			Btn(if (busy == "align") "Timing…" else "Time lines from take", {
				if (newest == null || busy.isNotEmpty()) return@Btn
				busy = "align"
				scope.launch { app.repo.align(song, newest); busy = "" }
			}, Modifier.weight(1f), primary = false, padding = 10.dp, size = 13.5f, enabled = newest != null && newest.nas.isNotEmpty())
			Btn(if (busy == "mix") "Mixing…" else "Mixdown", {
				if (busy.isNotEmpty()) return@Btn
				busy = "mix"
				scope.launch { app.repo.mixdown(song); busy = "" }
			}, Modifier.weight(1f), primary = false, padding = 10.dp, size = 13.5f, enabled = song.beat != null)
		}
		Box(Modifier.height(24.dp).navigationBarsPadding())
	}
	if (askLatency) {
		var value by remember { mutableStateOf(latency.toFloat()) }
		Ask("Latency", "Done", {
			latency = value.toDouble()
			app.repo.prefs.edit().putFloat("latency", value).apply()
			app.repo.set(songId, mapOf("latency" to Math.round(value).toDouble()), touch = false)
			askLatency = false
		}, { askLatency = false }) {
			Text("${Math.round(value)} ms", color = Theme.colors.fg, style = Theme.text(15f, 600))
			Slider(value, { value = it }, valueRange = 0f..400f, steps = 39, colors = SliderDefaults.colors(thumbColor = Theme.colors.primary, activeTrackColor = Theme.colors.primary))
		}
	}
	dropping?.let { take -> Ask("Delete ${take.name}?", "Delete", { app.repo.dropTake(songId, take.file); dropping = null }, { dropping = null }) }
}

/** A take being recorded: the file, where it starts in the beat, the line it began at. */
data class Pending(val file: java.io.File, val start: Double, val row: Int)

private fun stopTake(app: App, song: Song, row: Int) {
	app.session.recorder.stop()
	app.session.player.pause()
	val pending = app.session.take ?: return
	app.session.take = null
	if (pending.file.length() > 44 + 44100) app.repo.addTake(song.id, pending.file, pending.start, pending.row)
	else pending.file.delete()
}

/** `.meter`: twelve steps, the last ones hot. */
@Composable
private fun Meter(level: Float) {
	val lit = (Math.sqrt(level.toDouble()) * 12).toInt().coerceIn(0, 12)
	Row(Modifier.fillMaxWidth().height(10.dp).padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
		for (i in 0 until 12) {
			val color = when {
				i >= lit -> Theme.colors.surface3
				i >= 9 -> Theme.colors.red
				i >= 6 -> Theme.colors.amber
				else -> Theme.colors.green
			}
			Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(2.dp)).background(color))
		}
	}
}

// ── 6. Rap along ─────────────────────────────────────────────────────────────
@Composable
fun RapScreen(app: App, nav: Nav, songId: String) {
	val library by app.repo.library.collectAsState()
	val song = library.byId[songId] ?: return
	Prepared(app, song)
	val player = app.session.player
	val position by player.position.collectAsState()
	val playing by player.playing.collectAsState()
	val wave by app.session.wave.collectAsState()
	val lines = song.lines
	val marks = Lyrics.marks(lines, song.times)
	val index = marks.indexOfLast { it.t <= position }
	val now = marks.getOrNull(index)
	val next = marks.getOrNull(index + 1)
	val prev = marks.getOrNull(index - 1)
	Box(Modifier.fillMaxSize().background(Theme.colors.bg).clickable(remember { MutableInteractionSource() }, null) { player.toggle() }.statusBarsPadding().navigationBarsPadding()) {
		Column(Modifier.fillMaxSize().padding(horizontal = 22.dp), verticalArrangement = Arrangement.spacedBy(22.dp, Alignment.CenterVertically)) {
			Text(prev?.let { lines[it.shows] } ?: "", color = Theme.colors.faint, style = Theme.text(17f).copy(lineHeight = 23.sp))
			val big = now?.let { lines[it.shows].trim() } ?: (marks.firstOrNull()?.let { lines[it.shows].trim() } ?: "")
			val span = if (now != null) ((next?.t ?: (now.t + 4.0)) - now.t).coerceAtLeast(0.5) else 1.0
			val fill = if (now != null) ((position - now.t) / span).coerceIn(0.0, 1.0) else 0.0
			val cut = (big.length * fill).toInt().let { at -> if (at in 1 until big.length) big.indexOf(' ', at).let { if (it < 0) big.length else it } else at }
			Text(buildAnnotatedString {
				withStyle(SpanStyle(color = Theme.colors.primary)) { append(big.take(cut)) }
				append(big.drop(cut))
			}, color = Theme.colors.fg, style = Theme.text(30f, 700, (-0.5).sp).copy(lineHeight = 37.sp))
			Text(next?.let { lines[it.shows] } ?: "", color = Theme.colors.faint, style = Theme.text(17f).copy(lineHeight = 23.sp))
		}
		Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 22.dp, end = 22.dp, bottom = 40.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			Glyph(if (playing) "pause" else "play", 20f, Theme.colors.fg)
			Bar(if (wave.duration > 0) (position / wave.duration).toFloat() else 0f, Modifier.weight(1f))
			Text(Format.clock(position), color = Theme.colors.muted, style = Theme.text(12f))
		}
	}
}
