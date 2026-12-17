package dev.pshell.streams.ui

import dev.pshell.lib.ui.tr
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.SquircleShape
import dev.pshell.lib.ui.Theme
import dev.pshell.streams.data.Format
import dev.pshell.streams.data.Playback
import dev.pshell.streams.data.Segment

/** A stretch of the seek bar in its own colour (intro, outro, sponsor). */
data class Stretch(val start: Double, val end: Double, val color: Color)

/** What the pause menu shows and does; null actions are hidden. */
class Paused(
	val title: String,
	val subtitle: String,
	val channel: String,
	val position: Long,
	val duration: Long,
	val stretches: List<Stretch>,
	val highlights: List<Double>,
	val speed: Float,
	val sleep: Int,
	val onPlay: () -> Unit,
	val onSeek: (Long) -> Unit,
	val onStop: () -> Unit,
	val onBack: () -> Unit,
	val onSpeed: () -> Unit,
	val onSleep: () -> Unit,
	val onPrevious: (() -> Unit)?,
	val onNext: (() -> Unit)?,
	val onPc: (() -> Unit)?,
)

/** SponsorBlock's and the PC's marks as coloured stretches of the seek bar */
fun stretches(intro: ClosedFloatingPointRange<Double>?, outro: ClosedFloatingPointRange<Double>?, segments: List<Segment>): List<Stretch> {
	val green = Color(0xFF84D487)
	val amber = Color(0xFFFFC671)
	return listOfNotNull(intro?.let { Stretch(it.start, it.endInclusive, green) }, outro?.let { Stretch(it.start, it.endInclusive, green) }) +
		segments.filter { it.category in Playback.SKIPPED }.map { Stretch(it.start, it.end, amber) }
}

/**
 * The real pause menu (docs/mockups/redesign/streams.html, "Paused"): the
 * frame dimmed, title and episode, a seek bar with intro, sponsor and
 * highlights, ±10 s, play, previous and next episode, audio, subtitles,
 * speed, quality, sleep timer, Stop and play on the PC. [wide]: the
 * landscape layout.
 */
@OptIn(UnstableApi::class)
@Composable
fun PauseMenu(player: ExoPlayer, state: Paused, wide: Boolean, modifier: Modifier = Modifier) {
	Box(
		modifier.fillMaxSize()
			.background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.55f), 0.45f to Color.Black.copy(alpha = 0.72f), 1f to Color.Black.copy(alpha = 0.9f)))
			.clickable(remember { MutableInteractionSource() }, null) {},
	) {
		Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = if (wide) 28.dp else 18.dp, vertical = 10.dp)) {
			// top: back, "Paused", the PC
			Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				Round("chevron_down", 42, Color.White.copy(alpha = 0.12f), Color.White, state.onBack)
				Text(tr("Paused"), Modifier.weight(1f), color = Color.White.copy(alpha = 0.7f), style = Theme.text(13f, 600))
				if (state.onPc != null) Action(tr("Play on PC"), "monitor", Color.White.copy(alpha = 0.12f), Color.White, state.onPc)
			}
			Spacer(Modifier.weight(1f))
			// the title, big
			if (state.channel.isNotEmpty()) Text(state.channel.uppercase(), color = Theme.colors.primary, style = Theme.text(12f, 700, 0.4.sp), maxLines = 1)
			Text(state.title, Modifier.padding(top = 4.dp), color = Color.White, style = Theme.text(if (wide) 26f else 28f, 750, (-0.8).sp).copy(lineHeight = 32.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
			if (state.subtitle.isNotEmpty()) Text(state.subtitle, Modifier.padding(top = 4.dp), color = Color.White.copy(alpha = 0.7f), style = Theme.text(14.5f), maxLines = 2, overflow = TextOverflow.Ellipsis)
			Spacer(Modifier.height(if (wide) 14.dp else 22.dp))
			SeekBar(state)
			Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
				Text(Format.clock(state.position / 1000.0), color = Color.White.copy(alpha = 0.75f), style = Theme.text(12f, 600))
				Text("−" + Format.clock((state.duration - state.position).coerceAtLeast(0) / 1000.0), color = Color.White.copy(alpha = 0.75f), style = Theme.text(12f, 600))
			}
			if (wide) {
				Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
					Controls(player, state, Modifier)
					Spacer(Modifier.weight(1f))
					Chips(player, state)
					Spacer(Modifier.width(10.dp))
					Action(tr("Stop"), "stop", Theme.colors.red.copy(alpha = 0.2f), Theme.colors.red, state.onStop)
				}
			} else {
				Controls(player, state, Modifier.fillMaxWidth().padding(top = 18.dp))
				Spacer(Modifier.height(22.dp))
				Chips(player, state)
				Spacer(Modifier.weight(0.5f))
				Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					Action(tr("Stop"), "stop", Theme.colors.red.copy(alpha = 0.2f), Theme.colors.red, state.onStop, Modifier.weight(1f))
					if (state.onNext != null) Action(tr("Next episode"), "skip_next", Color.White.copy(alpha = 0.12f), Color.White, state.onNext, Modifier.weight(1f))
				}
			}
		}
	}
}

@Composable
private fun Controls(player: ExoPlayer, state: Paused, modifier: Modifier) {
	Row(modifier, horizontalArrangement = Arrangement.spacedBy(22.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
		Round("skip_previous", 46, Color.Transparent, if (state.onPrevious != null) Color.White else Color.White.copy(alpha = 0.3f)) { state.onPrevious?.invoke() }
		Round("rewind_10", 50, Color.Transparent, Color.White) { player.seekBack() }
		Box(Modifier.size(80.dp).clip(SquircleShape).background(Color.White).clickable(onClick = state.onPlay), contentAlignment = Alignment.Center) {
			Glyph("play", 40f, Color.Black)
		}
		Round("fast_forward_10", 50, Color.Transparent, Color.White) { player.seekForward() }
		Round("skip_next", 46, Color.Transparent, if (state.onNext != null) Color.White else Color.White.copy(alpha = 0.3f)) { state.onNext?.invoke() }
	}
}

/** audio, subtitles, speed, quality, sleep */
@OptIn(UnstableApi::class)
@Composable
private fun Chips(player: ExoPlayer, state: Paused) {
	Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		TrackChip(player, C.TRACK_TYPE_AUDIO, tr("Audio"), "volume_high")
		TrackChip(player, C.TRACK_TYPE_TEXT, tr("Subtitles"), "subtitles_outline")
		Chip(if (state.speed == 1f) "1×" else "${state.speed}×", "speedometer", state.speed != 1f, state.onSpeed)
		TrackChip(player, C.TRACK_TYPE_VIDEO, tr("Quality"), "high_definition_box")
		Chip(
			when (state.sleep) {
				0 -> tr("Sleep")
				Playback.END -> tr("End of episode")
				else -> tr("%d min", state.sleep)
			},
			"sleep", state.sleep != 0, state.onSleep,
		)
	}
}

/** A track kind of the player: its tracks to pick, "Auto" (and "Off" for subtitles). */
@OptIn(UnstableApi::class)
@Composable
private fun TrackChip(player: ExoPlayer, type: Int, label: String, icon: String) {
	var open by remember { mutableStateOf(false) }
	val groups = player.currentTracks.groups.filter { it.type == type && it.isSupported }
	val chosen = groups.flatMap { group -> (0 until group.length).filter { group.isTrackSelected(it) }.map { group.getTrackFormat(it) } }.firstOrNull()
	val disabled = player.trackSelectionParameters.disabledTrackTypes.contains(type)
	val shown = when {
		type == C.TRACK_TYPE_TEXT && (disabled || chosen == null) -> tr("%s off", label)
		type == C.TRACK_TYPE_VIDEO && player.trackSelectionParameters.overrides.keys.none { it.type == type } -> tr("Auto") + (chosen?.height?.takeIf { it > 0 }?.let { " · ${it}p" } ?: "")
		chosen != null -> trackName(chosen, type).ifEmpty { label }
		else -> label
	}
	Box {
		Chip(shown, icon, false) { open = groups.isNotEmpty() || type == C.TRACK_TYPE_TEXT }
		DropdownMenu(open, { open = false }, containerColor = Theme.colors.surface2) {
			if (type == C.TRACK_TYPE_VIDEO) Item(tr("Auto")) {
				player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(type).build()
				open = false
			}
			if (type == C.TRACK_TYPE_TEXT) Item(tr("Off")) {
				player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(type, true).build()
				open = false
			}
			for (group in groups) for (index in 0 until group.length) {
				if (!group.isTrackSupported(index)) continue
				val format = group.getTrackFormat(index)
				Item(trackName(format, type).ifEmpty { tr("Track %d", index + 1) }) {
					player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
						.setTrackTypeDisabled(type, false)
						.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index)).build()
					open = false
				}
			}
		}
	}
}

@OptIn(UnstableApi::class)
private fun trackName(format: androidx.media3.common.Format, type: Int): String = when (type) {
	C.TRACK_TYPE_VIDEO -> if (format.height > 0) "${format.height}p" else ""
	else -> listOfNotNull(format.label, format.language?.let { java.util.Locale.forLanguageTag(it).getDisplayLanguage(dev.pshell.lib.ui.Lang.locale).ifEmpty { it } })
		.distinct().joinToString(" · ")
}

@Composable
private fun Item(text: String, onClick: () -> Unit) {
	DropdownMenuItem({ Text(text, color = Theme.colors.fg, style = Theme.text(14f)) }, onClick)
}

@Composable
private fun Chip(text: String, icon: String, on: Boolean, onClick: () -> Unit) {
	Row(
		Modifier.height(38.dp).clip(RoundedCornerShape(13.dp)).background(if (on) Theme.colors.primary else Color.White.copy(alpha = 0.12f)).clickable(onClick = onClick).padding(horizontal = 14.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
	) {
		Glyph(icon, 17f, if (on) Theme.colors.onPrimary else Color.White)
		Text(text, color = if (on) Theme.colors.onPrimary else Color.White, style = Theme.text(13.5f, 600), maxLines = 1)
	}
}

@Composable
private fun Round(icon: String, size: Int, background: Color, color: Color, onClick: () -> Unit) {
	Box(Modifier.size(size.dp).clip(CircleShape).background(background).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
		Glyph(icon, size * 0.56f, color)
	}
}

@Composable
private fun Action(text: String, icon: String, background: Color, color: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
	Row(
		modifier.height(48.dp).clip(CircleShape).background(background).clickable(onClick = onClick).padding(horizontal = 18.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
	) {
		Glyph(icon, 19f, color)
		Text(text, color = color, style = Theme.text(14.5f, 650), maxLines = 1)
	}
}

/** The thick seek bar: stretches in their colours, highlights as ticks, a time bubble while dragging. */
@Composable
private fun SeekBar(state: Paused) {
	var dragging by remember { mutableStateOf(false) }
	var dragAt by remember { mutableFloatStateOf(0f) }
	val duration = state.duration
	val fraction = (if (dragging) dragAt else if (duration > 0) state.position.toFloat() / duration else 0f).coerceIn(0f, 1f)
	val seconds = duration / 1000.0
	BoxWithConstraints(Modifier.fillMaxWidth().height(if (dragging) 54.dp else 26.dp), contentAlignment = Alignment.BottomStart) {
		val width = constraints.maxWidth.toFloat().coerceAtLeast(1f)
		val full = maxWidth
		fun at(x: Float) = (x / width).coerceIn(0f, 1f)
		if (dragging) Text(
			Format.clock(dragAt * seconds),
			Modifier.align(Alignment.TopStart).offset(x = (full * fraction - 28.dp).coerceIn(0.dp, full - 56.dp)).width(56.dp).clip(RoundedCornerShape(10.dp)).background(Color.White).padding(vertical = 4.dp),
			color = Color.Black, style = Theme.text(12.5f, 700).copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center),
		)
		Box(
			Modifier.fillMaxWidth().height(26.dp).then(if (duration <= 0) Modifier else Modifier
				.pointerInput(width, duration) { detectTapGestures { state.onSeek((at(it.x) * duration).toLong()) } }
				.pointerInput(width, duration) {
					detectHorizontalDragGestures(
						onDragStart = { dragging = true; dragAt = at(it.x) },
						onDragEnd = { dragging = false; state.onSeek((dragAt * duration).toLong()) },
						onDragCancel = { dragging = false },
						onHorizontalDrag = { change, _ -> dragAt = at(change.position.x) },
					)
				}),
			contentAlignment = Alignment.CenterStart,
		) {
			Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color.White.copy(alpha = 0.2f))) {
				Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(Theme.colors.primary))
				if (seconds > 0) for (stretch in state.stretches) {
					val from = (stretch.start / seconds).toFloat().coerceIn(0f, 1f)
					val length = ((stretch.end - stretch.start) / seconds).toFloat().coerceIn(0f, 1f - from)
					Box(Modifier.offset(x = full * from).fillMaxHeight().width(full * length).background(stretch.color.copy(alpha = 0.85f)))
				}
			}
			if (seconds > 0) for (moment in state.highlights) {
				val x = (moment / seconds).toFloat().coerceIn(0f, 1f)
				Box(Modifier.offset(x = full * x - 2.dp).width(4.dp).height(16.dp).clip(RoundedCornerShape(2.dp)).background(Color.White))
			}
			Box(Modifier.offset(x = full * fraction - 9.dp).size(18.dp).clip(CircleShape).background(Color.White))
		}
	}
}
