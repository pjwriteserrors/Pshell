package dev.pshell.music.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.music.App
import dev.pshell.music.Shown
import dev.pshell.music.data.Found
import dev.pshell.music.data.Grouping
import dev.pshell.music.data.Lrc
import dev.pshell.music.data.Words
import kotlinx.coroutines.launch

/** what the screens show of what plays, wherever it plays */
private class Playing(val title: String, val sub: String, val cover: String, val seed: String, val path: String, val playing: Boolean, val length: Double, val position: Double, val where: String, val pc: Boolean)

@Composable
private fun playing(app: App, shown: Shown, tick: Long): Playing {
	val song = app.songOf(shown)
	val cover = song?.let { app.repo.library.value.albumOf(it)?.cover ?: it.path }.orEmpty()
	return when (shown) {
		is Shown.Phone -> Playing(
			shown.now.title.ifEmpty { song?.title.orEmpty() }, listOf(shown.now.artist, shown.now.album).filter { it.isNotEmpty() }.joinToString(" · "),
			cover, song?.albumId ?: shown.now.title, shown.now.path, shown.now.playing, shown.now.durationMs / 1000.0, app.player.positionMs() / 1000.0, "This phone", false,
		)
		is Shown.Pc -> Playing(
			shown.play.title, listOf(shown.play.artist, shown.play.album).filter { it.isNotEmpty() }.joinToString(" · "), cover, song?.albumId ?: shown.play.title,
			shown.play.nas, shown.play.playing, shown.play.length, shown.play.positionNow(tick), shown.play.name, true,
		)
		Shown.Nothing -> Playing("", "", "", "", "", false, 0.0, 0.0, "This phone", false)
	}
}

/** Screen 3: Now playing, with the waveform to seek on like the desktop's */
@Composable
fun NowScreen(app: App, nav: Nav) {
	val shown by app.shown.collectAsState()
	val tick = ticking(app.playing(shown), 200)
	val now = playing(app, shown, tick)
	val phone by app.player.now.collectAsState()
	if (shown == Shown.Nothing) {
		LaunchedEffect(Unit) { nav.pop() }
		return
	}
	val tint = pageTint(coverColor(app, now.cover, now.seed))
	val sleep by app.sleep.collectAsState()
	Column(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to tint, 0.62f to Theme.colors.bg)).statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp)) {
		Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
			Tap("chevron_down", 26f, Theme.colors.fg) { nav.pop() }
			Spacer(Modifier.weight(1f))
			if (sleep != null) Glyph("sleep", 18f, Theme.colors.primary, Modifier.padding(end = 6.dp))
			if (now.path.isNotEmpty() || !now.pc) Tap("dots_vertical", 24f, Theme.colors.fg) { nav.sheet = Sheet.Song(listOf(now.path).filter { it.isNotEmpty() }, now.title, now = true) }
		}
		Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
			Cover(app, now.cover, Modifier.padding(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 16.dp).aspectRatio(1f, matchHeightConstraintsFirst = true), 34.dp, seed = now.seed, big = true)
		}
		Text(now.title, color = Theme.colors.fg, style = Theme.text(24f, 750), maxLines = 1, overflow = TextOverflow.Ellipsis)
		Text(now.sub, color = Theme.colors.muted, style = Theme.text(15f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		val points by produceState(emptyList<Float>(), now.path) { value = if (now.path.isNotEmpty()) app.repo.wave(now.path) else emptyList() }
		val fraction = if (now.length > 0) (now.position / now.length).toFloat() else 0f
		Wave(points, fraction, Modifier.padding(top = 14.dp, bottom = 4.dp).fillMaxWidth().height(44.dp)) { app.seek(it * now.length) }
		Row(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
			Text(Grouping.clock(now.position), color = Theme.colors.muted, style = Theme.text(11f))
			Spacer(Modifier.weight(1f))
			Text(if (now.length > 0) Grouping.clock(now.length) else "", color = Theme.colors.muted, style = Theme.text(11f))
		}
		Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp).padding(bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
			Tap("shuffle_variant", 26f, if (!now.pc && phone.shuffle) Theme.colors.primary else Theme.colors.muted) { if (!now.pc) app.player.shuffle(!phone.shuffle) }
			Tap("skip_previous", 34f, Theme.colors.fg) { app.previous() }
			Box(Modifier.size(80.dp).clip(dev.pshell.lib.ui.SquircleShape).background(Theme.colors.primary).clickable { app.toggle() }, contentAlignment = Alignment.Center) {
				Glyph(if (now.playing) "pause" else "play", 40f, Theme.colors.onPrimary)
			}
			Tap("skip_next", 34f, Theme.colors.fg) { app.next() }
			Tap(if (!now.pc && phone.repeat == "one") "repeat_once" else "repeat", 26f, if (!now.pc && phone.repeat != "off") Theme.colors.primary else Theme.colors.muted) { if (!now.pc) app.player.cycleRepeat() }
		}
		Row(Modifier.fillMaxWidth().padding(bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
			Row(
				Modifier.height(36.dp).clip(CircleShape).background(Theme.colors.surface2).clickable { nav.sheet = Sheet.PlayOn }.padding(horizontal = 12.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
			) {
				Glyph(if (now.pc) "monitor" else "cellphone", 17f, Theme.colors.primary)
				Text(now.where, color = Theme.colors.fg, style = Theme.text(12.5f, 600))
			}
			Spacer(Modifier.weight(1f))
			Tap("text_box_outline", 22f) { nav.push(Page.Lyrics) }
			if (!now.pc) Tap("playlist_music", 22f) { nav.push(Page.Queue) }
		}
	}
}

/** `.wave`: bars of how loud the song is, the played part in the accent; tap or drag to seek */
@Composable
fun Wave(points: List<Float>, fraction: Float, modifier: Modifier, onSeek: (Double) -> Unit) {
	var dragging by remember { mutableStateOf<Float?>(null) }
	val played = Theme.colors.primary
	val rest = Theme.colors.surface3
	val bars = if (points.isEmpty()) List(60) { 0.35f } else points
	Canvas(
		modifier
			.pointerInput(Unit) { detectTapGestures { onSeek((it.x / size.width).toDouble().coerceIn(0.0, 1.0)) } }
			.pointerInput(Unit) {
				detectHorizontalDragGestures(
					onDragStart = { dragging = (it.x / size.width).coerceIn(0f, 1f) },
					onDragEnd = { dragging?.let { onSeek(it.toDouble()) }; dragging = null },
					onDragCancel = { dragging = null },
				) { change, _ -> dragging = (change.position.x / size.width).coerceIn(0f, 1f) }
			},
	) {
		val count = minOf(bars.size, (size.width / 4.dp.toPx()).toInt().coerceAtLeast(20))
		val step = size.width / count
		val gap = 2.dp.toPx()
		val at = dragging ?: fraction
		for (i in 0 until count) {
			val from = i * bars.size / count
			val to = ((i + 1) * bars.size / count).coerceAtLeast(from + 1)
			val level = bars.subList(from, to.coerceAtMost(bars.size)).maxOrNull() ?: 0f
			val height = (size.height * (0.12f + 0.88f * level.coerceIn(0f, 1f)))
			drawRoundRect(
				if ((i + 0.5f) / count <= at) played else rest, Offset(i * step, (size.height - height) / 2), Size(step - gap, height), CornerRadius(2.dp.toPx()),
			)
		}
	}
}

/** Screen 4: the words, timed with the music; a tap on a line goes there */
@Composable
fun LyricsScreen(app: App, nav: Nav) {
	val shown by app.shown.collectAsState()
	val words by app.words.collectAsState()
	val tick = ticking(app.playing(shown) && words.synced, 200)
	val now = playing(app, shown, tick)
	Lyrics(app, now.title, now.sub.substringBefore(" · "), now.seed, words, if (words.synced) Lrc.index(words.lines, now.position) else -1, { nav.pop() }) { line ->
		if (words.synced && line.t >= 0) app.seek(line.t)
	}
}

/** The words of a song found, not in the library: LRCLIB through the NAS, without timing to follow */
@Composable
fun FoundWordsScreen(app: App, nav: Nav, found: Found) {
	val words by produceState(Words.Loading, found.id) { value = app.repo.wordsOf(found.title, found.artist) }
	Lyrics(app, found.title, found.artist, found.title, words, -1, { nav.pop() }) {}
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Lyrics(app: App, title: String, artist: String, seed: String, words: Words, current: Int, onBack: () -> Unit, onLine: (dev.pshell.music.data.Line) -> Unit) {
	val list = rememberLazyListState()
	val context = androidx.compose.ui.platform.LocalContext.current
	LaunchedEffect(current) { if (current >= 0) list.animateScrollToItem((current - 2).coerceAtLeast(0)) }
	Column(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to coverTint(seed), 0.7f to Theme.colors.bg)).statusBarsPadding().navigationBarsPadding()) {
		Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			IconBtn("chevron_down", onBack)
			Column(Modifier.weight(1f)) {
				Text(title, color = Theme.colors.fg, style = Theme.text(13f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
				Text(artist, color = Theme.colors.muted, style = Theme.text(13f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			}
		}
		when {
			words.state == "loading" || words.state == "" -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Theme.colors.primary) }
			!words.found -> Quiet(if (words.state == "error") "The lyrics could not be fetched" else "No lyrics for this song")
			else -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), list, contentPadding = PaddingValues(bottom = 200.dp)) {
				itemsIndexed(words.lines) { index, line ->
					val color = when {
						current < 0 -> if (words.synced) Theme.colors.faint else Theme.colors.fg
						index == current -> Theme.colors.fg
						index < current -> Theme.colors.muted.copy(alpha = 0.6f)
						else -> Theme.colors.faint
					}
					Text(
						line.text.ifEmpty { "♪" }, Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).combinedClickable(onClick = { onLine(line) }, onLongClick = { shareLine(context, line.text, title, artist) }).padding(bottom = 12.dp),
						color = color, style = Theme.text(26f, 750).copy(lineHeight = androidx.compose.ui.unit.TextUnit(1.45f, androidx.compose.ui.unit.TextUnitType.Em)),
					)
				}
			}
		}
	}
}

/** a line of the lyrics to another app, with where it is from */
private fun shareLine(context: android.content.Context, line: String, title: String, artist: String) {
	if (line.isBlank()) return
	val text = "\u201C$line\u201D\n\u2014 " + listOf(title, artist).filter { it.isNotEmpty() }.joinToString(", ")
	val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text)
	context.startActivity(android.content.Intent.createChooser(send, null).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** the lyrics' background: the song's colour faded into the page */
private fun coverTint(seed: String): Color = Color.hsv(((seed.hashCode().toLong() and 0xffffffff) % 360).toFloat(), 0.45f, 0.23f)

/** The phone's queue: tap to jump, the cross takes a song out */
@Composable
fun QueueScreen(app: App, nav: Nav) {
	val now by app.player.now.collectAsState()
	val library by app.repo.library.collectAsState()
	LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
		item {
			Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
				IconBtn("chevron_left") { nav.pop() }
				Spacer(Modifier.weight(1f))
				if (now.queue.isNotEmpty()) IconBtn("playlist_plus") { nav.sheet = Sheet.AddTo(now.queue) }
			}
			Label("Queue")
		}
		itemsIndexed(now.queue) { index, path ->
			val song = library.song(path)
			CoverRow(app, song?.let { library.albumOf(it)?.cover ?: it.path }.orEmpty(), song?.albumId ?: path,
				song?.title ?: Grouping.titleOfName(path), song?.artist.orEmpty(), onClick = { app.player.jump(index) }) {
				if (index == now.index) Glyph("volume_high", 17f, Theme.colors.primary)
				else Tap("close", 18f) { app.player.remove(index) }
			}
		}
	}
}

/** Screen 5: Play on – this phone, the PCs (on: continues at the same second; off: wake) */
@Composable
fun PlayOnSheet(app: App, nav: Nav) {
	val shown by app.shown.collectAsState()
	val phone by app.player.now.collectAsState()
	val pcs by app.core.pcs.collectAsState()
	val plays by app.repo.pcPlays.collectAsState()
	val power by app.repo.power.devices.collectAsState()
	val tick = ticking(true, 1000)
	val scope = androidx.compose.runtime.rememberCoroutineScope()
	LaunchedEffect(Unit) { app.repo.power.refresh() }
	val position = Grouping.clock(app.positionOf(shown))
	SheetFrame({ nav.sheet = null }) {
		Text("Play on", Modifier.padding(start = 6.dp, end = 6.dp, bottom = 8.dp), color = Theme.colors.fg, style = Theme.text(16f, 700))
		val onPhone = shown is Shown.Phone
		val pcSong = (shown as? Shown.Pc)?.play
		Device("cellphone", "This phone", if (onPhone) listOf(phone.title, position).filter { it.isNotEmpty() }.joinToString(" · ") else if (pcSong?.nas?.isNotEmpty() == true) "Continues at $position" else "", onPhone) {
			if (!onPhone && pcSong != null && pcSong.nas.isNotEmpty()) app.fromPc(pcSong.pc)
			nav.sheet = null
		}
		val linked = pcs.filter { it.linked }
		for (pc in linked) {
			val play = plays[pc.id]
			val here = pcSong?.pc == pc.id
			val sub = when {
				here -> listOf(pcSong.title, Grouping.clock(pcSong.positionNow(tick))).filter { it.isNotEmpty() }.joinToString(" · ")
				onPhone && phone.has -> "Continues at $position"
				play != null && play.title.isNotEmpty() -> play.title
				else -> ""
			}
			Device(if (pc.kind == "laptop") "laptop" else "monitor", pc.name, sub, here) {
				if (onPhone && phone.has) app.toPc(pc.id)
				nav.sheet = null
			}
		}
		for (pc in power.filter { off -> !off.online && linked.none { it.id == off.id } }) {
			Device(if (pc.kind == "laptop") "laptop" else "monitor", pc.name, if (pc.waking) "Waking…" else "Off", false, wake = if (pc.waking) null else ({ scope.launch { app.repo.power.wake(pc.id) } })) {}
		}
	}
}

/** `.dev` (`.dev.on` where it plays) */
@Composable
private fun Device(icon: String, name: String, sub: String, on: Boolean, wake: (() -> Unit)? = null, onClick: () -> Unit) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (on) Theme.colors.primarySoft else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Glyph(icon, 22f, if (on) Theme.colors.primary else Theme.colors.muted)
		Column(Modifier.weight(1f)) {
			Text(name, color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(14.5f, 600))
			if (sub.isNotEmpty()) Text(sub, color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		if (on) Glyph("check_circle", 22f, Theme.colors.primary)
		if (wake != null) Row(
			Modifier.height(30.dp).clip(CircleShape).background(Theme.colors.surface3).clickable(onClick = wake).padding(horizontal = 12.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
		) {
			Glyph("power", 15f, Theme.colors.fg)
			Text("Wake", color = Theme.colors.fg, style = Theme.text(12.5f, 700))
		}
	}
}
