package dev.pshell.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.remote.App
import dev.pshell.remote.data.Media
import dev.pshell.remote.data.Sound
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Screen 4: the player the shell picked, the volumes and where the sound goes. */
@Composable
fun MediaScreen(app: App) {
	val remote = app.remote
	val mediaJson by remember { remote.topic("media") }.collectAsState(null)
	val soundJson by remember { remote.topic("sound") }.collectAsState(null)
	val media = remember(mediaJson) { Media.of(mediaJson) }
	val sound = remember(soundJson) { Sound.of(soundJson) }
	var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
	LaunchedEffect(media) {
		while (media?.playing == true) {
			now = System.currentTimeMillis()
			delay(500)
		}
	}
	LaunchedEffect(media) { if (media != null) app.cache.media(media, app) }
	Body {
		val playing = media?.takeIf { it.has }
		BlobImage(app, playing?.art, Modifier.fillMaxWidth().height(280.dp).padding(top = 4.dp, bottom = 18.dp).clip(RoundedCornerShape(30.dp)).background(Art)) {
			if (playing == null) Glyph("music_off", 48f, Theme.colors.fg.copy(alpha = 0.5f))
		}
		Text(playing?.title?.ifEmpty { playing.player } ?: "Nothing plays", color = Theme.colors.fg, style = Theme.text(21f, 700, (-0.3).sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
		Text(listOf(playing?.artist.orEmpty(), playing?.album.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { playing?.player.orEmpty() },
			color = Theme.colors.muted, style = Theme.text(14f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		if (playing != null && playing.length > 0) {
			val at = playing.positionAt(now)
			Level(playing.progress(now), Modifier.fillMaxWidth().padding(top = 10.dp), seek = true) { ratio ->
				if (playing.canSeek) remote.fire("media", "seek", JsonObject(mapOf("position" to JsonPrimitive(ratio * playing.length))))
			}
			Row(Modifier.fillMaxWidth()) {
				Text(time(at), color = Theme.colors.muted, style = Theme.text(11.5f))
				Box(Modifier.weight(1f))
				Text(time(playing.length), color = Theme.colors.muted, style = Theme.text(11.5f))
			}
		}
		Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(30.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
			Round("skip_previous", 52, 32f, enabled = playing?.canPrevious == true) { remote.fire("media", "previous") }
			Round(if (playing?.playing == true) "pause" else "play", 70, 36f, Theme.colors.onPrimary, Theme.colors.primary, corner = 26, enabled = playing != null) { remote.fire("media", "playPause") }
			Round("skip_next", 52, 32f, enabled = playing?.canNext == true) { remote.fire("media", "next") }
		}
		if (sound != null) {
			Card(tight = true) {
				MixRow("volume_high", "System", sound.volume, sound.muted) { remote.fire("sound", "set", JsonObject(mapOf("volume" to JsonPrimitive(it)))) }
				for (stream in sound.streams) MixRow(appGlyph(stream.name), stream.name.ifEmpty { stream.title }, stream.volume, stream.muted) {
					remote.fire("sound", "stream", JsonObject(mapOf("id" to JsonPrimitive(stream.id), "volume" to JsonPrimitive(it))))
				}
			}
			Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				for (sink in sound.sinks) Pill(sink.title, sink.name == sound.sink || sink.active, sinkIcon(sink)) {
					remote.run("sound", "sink", JsonObject(mapOf("name" to JsonPrimitive(sink.name))))
				}
			}
		}
		if (media != null && media.players.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			for (player in media.players) Pill(player.name, player.current, if (player.playing) "play" else null) {
				remote.run("media", "select", JsonObject(mapOf("player" to JsonPrimitive(player.name))))
			}
		}
	}
}

private fun sinkIcon(sink: Sound.Sink): String {
	val title = sink.title.lowercase()
	return when {
		sink.headphones || "head" in title -> "headphones"
		"hdmi" in title || "tv" in title || "display" in title -> "television_play"
		else -> "speaker"
	}
}

/** `.mix .row2` */
@Composable
private fun MixRow(icon: String, name: String, volume: Double, muted: Boolean, onChange: (Float) -> Unit) {
	Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
		Glyph(if (muted) "volume_off" else icon, 19f, Theme.colors.muted, Modifier.width(22.dp))
		Text(name, Modifier.width(70.dp), color = Theme.colors.fg, style = Theme.text(13f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		Column(Modifier.weight(1f)) { Level(volume.toFloat().coerceIn(0f, 1f), Modifier.fillMaxWidth(), onChange = onChange) }
	}
}
