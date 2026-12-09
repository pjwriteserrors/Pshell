package dev.pshell.music.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Bar
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.music.App
import dev.pshell.music.data.Found
import dev.pshell.music.data.Grouping
import dev.pshell.music.data.Keep
import dev.pshell.music.data.OfflineSet
import dev.pshell.music.data.Recognizer
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Screen 6: Recognize – the phone's microphone, named on the NAS; what was found here and on the PCs */
@Composable
fun RecognizeScreen(app: App, shell: Shell, nav: Nav) {
	val state by app.recognizer.state.collectAsState()
	val found by app.repo.found.collectAsState()
	val library by app.repo.library.collectAsState()
	val listening = state is Recognizer.State.Listening
	LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(top = 6.dp, bottom = MINI)) {
		item { Head("Recognize") }
		item {
			val pulse = rememberInfiniteTransition(label = "listen").animateFloat(1f, 1.06f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "pulse")
			val primary = Theme.colors.primary
			val soft = Theme.colors.primarySoft
			Box(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 16.dp), contentAlignment = Alignment.Center) {
				Box(
					Modifier.size(190.dp).scale(if (listening) pulse.value else 1f).clip(CircleShape)
						.background(Brush.radialGradient(0f to primary, 0.44f to primary, 0.45f to soft, 0.62f to soft, 0.63f to primary.copy(alpha = 0.07f), 1f to primary.copy(alpha = 0.07f)))
						.clickable { if (listening) app.recognizer.cancel() else shell.recognize() },
					contentAlignment = Alignment.Center,
				) { Glyph(if (listening) "stop" else "microphone", 60f, Theme.colors.onPrimary) }
			}
			val text = when (val s = state) {
				is Recognizer.State.Listening -> "Listening…"
				is Recognizer.State.Nothing -> if (s.silent) "Nothing to hear" else "No match"
				is Recognizer.State.Failed -> s.message
				is Recognizer.State.Found -> "${s.found.title} · ${s.found.artist}"
				Recognizer.State.Idle -> "Tap to listen"
			}
			Text(text, Modifier.fillMaxWidth().padding(bottom = 16.dp), color = Theme.colors.muted, style = Theme.text(14f), textAlign = TextAlign.Center)
		}
		if (found.isNotEmpty()) item { Label("Found") }
		items(found, key = { it.id }) { item ->
			val song = library.song(item.path) ?: library.match(item.title, item.artist)
			FoundRow(app, item, song != null, onPlay = {
				if (song != null) {
					val album = library.albumOf(song)?.songs ?: listOf(song)
					app.player.play(album.map { it.path }, album.indexOf(song).coerceAtLeast(0))
				}
			}, onWords = { nav.push(Page.FoundWords(item)) }, onForget = { app.repo.forget(item) })
		}
	}
}

/** `.found`: the cover Shazam has, title, artist and where it is (in the library) or when */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FoundRow(app: App, found: Found, inLibrary: Boolean, onPlay: () -> Unit, onWords: () -> Unit, onForget: () -> Unit) {
	var asking by remember { mutableStateOf(false) }
	Row(
		Modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface)
			.combinedClickable(onClick = { if (inLibrary) onPlay() else onWords() }, onLongClick = { asking = true }).padding(10.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Cover(app, "", Modifier.size(60.dp), 14.dp, seed = found.title, url = found.cover.takeIf { it.startsWith("http") })
		Column(Modifier.weight(1f)) {
			Text(found.title, color = Theme.colors.fg, style = Theme.text(15f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Text(listOf(found.artist, if (inLibrary) "in your library" else whenText(found.at), found.where.takeIf { it.isNotEmpty() && it != "phone" }?.let { "on $it" })
				.filterNotNull().filter { it.isNotEmpty() }.joinToString(" · "), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		if (inLibrary) IconBtn("play", onPlay) else IconBtn("text_box_outline", onWords)
	}
	if (asking) Ask("Remove from Found?", "Remove", { asking = false; onForget() }, { asking = false })
}

private fun whenText(at: Long): String {
	if (at <= 0) return ""
	val then = Calendar.getInstance().apply { timeInMillis = at }
	val today = Calendar.getInstance()
	val days = ((today.apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0) }.timeInMillis - then.apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0) }.timeInMillis) / 86_400_000L)
	return when {
		days <= 0 -> "Today"
		days == 1L -> "Yesterday"
		days < 7 -> SimpleDateFormat("EEEE", Locale.US).format(Date(at))
		else -> SimpleDateFormat("MMM d", Locale.US).format(Date(at))
	}
}

/** Screen 7: Offline – what is kept on the phone, how much, and how far */
@Composable
fun OfflineScreen(app: App, nav: Nav) {
	val keeps by app.repo.keeps.collectAsState()
	val kept by app.repo.offline.kept.collectAsState()
	val library by app.repo.library.collectAsState()
	val lists by app.repo.playlists.collectAsState()
	val context = LocalContext.current
	val free by produceState(0L, kept.size) { value = runCatching { context.filesDir.usableSpace }.getOrDefault(0L) }
	var letGo by remember { mutableStateOf<Keep?>(null) }
	LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(top = 6.dp, bottom = MINI)) {
		item { Head("Offline") }
		item {
			val used = kept.values.sumOf { it.size }
			Column(Modifier.padding(start = 2.dp, end = 2.dp, bottom = 12.dp)) {
				Row(Modifier.fillMaxWidth()) {
					Text("${Grouping.bytes(used)} on the phone", Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(12f))
					Text("${Grouping.bytes(free)} free", color = Theme.colors.muted, style = Theme.text(12f))
				}
				Bar(if (used + free > 0) used.toFloat() / (used + free) else 0f, Modifier.padding(top = 6.dp, bottom = 4.dp).fillMaxWidth())
			}
		}
		if (keeps.isEmpty()) item { Quiet("Albums and playlists kept on the phone show here") }
		else item {
			Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(6.dp)) {
				for (keep in keeps) {
					val songs = OfflineSet.songs(keep, library, lists).orEmpty()
					val (done, total) = OfflineSet.progress(songs, kept)
					val bytes = OfflineSet.bytes(songs, kept)
					val first = songs.firstOrNull()
					val cover = first?.let { library.albumOf(it)?.cover ?: it.path }.orEmpty()
					val sub = when (keep.kind) {
						Keep.Kind.Album -> "Album · $total songs" + if (done == total && total > 0) " · ${Grouping.bytes(bytes)}" else ""
						Keep.Kind.Playlist -> if (done == total) "Playlist · keeps itself up to date" else "Playlist · $done of $total"
						Keep.Kind.Own -> "Own songs · $done of $total"
					}
					CoverRow(app, cover, keep.id, keep.name, sub, onClick = {
						when (keep.kind) {
							Keep.Kind.Playlist -> nav.push(Page.Playlist(keep.id))
							else -> nav.push(Page.Album(keep.id))
						}
					}, onLong = { letGo = keep }) {
						when {
							total > 0 && done == total && keep.kind == Keep.Kind.Playlist -> Glyph("history", 20f, Theme.colors.primary)
							total > 0 && done == total -> Glyph("check_circle", 20f, Theme.colors.green)
							else -> Box(Modifier.width(40.dp)) { Bar(if (total > 0) done.toFloat() / total else 0f, Modifier.fillMaxWidth()) }
						}
					}
				}
			}
		}
	}
	letGo?.let { keep ->
		Ask("Remove ${keep.name} from the phone?", "Remove", {
			app.repo.unkeep(keep.kind, keep.id)
			letGo = null
		}, { letGo = null })
	}
}
