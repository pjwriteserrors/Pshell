package dev.pshell.lib.viewer

import dev.pshell.lib.ui.tr
import android.content.res.Configuration
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient

/** A video to play: where (http(s) through the client, or a local file), what it is, its subtitles and intro. */
data class Video(
	val url: String,
	val title: String,
	val meta: String = "",
	val subtitles: List<SubtitleTrack> = emptyList(),
	/** the intro in ms (from the PC's or NAS's markers); null: no "Skip intro" */
	val intro: LongRange? = null,
	val startMs: Long = 0,
)

/** What the buttons under the video do; a null one is not shown. */
class VideoActions(
	val onPip: (() -> Unit)? = null,
	val onPc: ((positionMs: Long) -> Unit)? = null,
	val onOffline: (() -> Unit)? = null,
	val offline: Boolean = false,
	/** every few seconds, on pause and when left: where it is, how long it is */
	val onProgress: (positionMs: Long, durationMs: Long) -> Unit = { _, _ -> },
)

/**
 * The video viewer of docs/mockups/nas-app.html (screen 4): the picture, the
 * title, a seek bar with the intro, ±10 s, play, and Subtitles · Picture ·
 * On PC · Offline. In landscape and in picture-in-picture only the picture.
 * Streams through [client] (its headers, e.g. the NAS token), Range included.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoViewer(video: Video, client: OkHttpClient, pip: Boolean, actions: VideoActions) {
	val context = LocalContext.current
	val report by rememberUpdatedState(actions.onProgress)
	val player = remember(video.url) {
		val sources = DefaultMediaSourceFactory(DefaultDataSource.Factory(context, OkHttpDataSource.Factory(client)))
		val item = MediaItem.Builder().setUri(video.url).setSubtitleConfigurations(video.subtitles.mapIndexed { index, track ->
			MediaItem.SubtitleConfiguration.Builder(Uri.parse(track.url)).setMimeType(track.mime).setLabel(track.name)
				.setLanguage(Subtitles.code(track.language)).setSelectionFlags(if (index == 0) C.SELECTION_FLAG_DEFAULT else 0).build()
		}).build()
		ExoPlayer.Builder(context).setMediaSourceFactory(sources).setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000).build().apply {
			setMediaItem(item, video.startMs.coerceAtLeast(0))
			prepare()
			playWhenReady = true
		}
	}
	var position by remember { mutableLongStateOf(video.startMs) }
	var duration by remember { mutableLongStateOf(0L) }
	var playing by remember { mutableStateOf(true) }
	var hasText by remember { mutableStateOf(video.subtitles.isNotEmpty()) }
	var subtitles by remember { mutableStateOf(true) }

	DisposableEffect(player) {
		val listener = object : Player.Listener {
			override fun onTracksChanged(tracks: Tracks) {
				hasText = tracks.groups.any { it.type == C.TRACK_TYPE_TEXT }
			}

			override fun onIsPlayingChanged(isPlaying: Boolean) {
				playing = isPlaying
				if (!isPlaying && player.duration > 0) report(player.currentPosition, player.duration)
			}
		}
		player.addListener(listener)
		onDispose {
			if (player.duration > 0) report(player.currentPosition, player.duration)
			player.removeListener(listener)
			player.release()
		}
	}
	LaunchedEffect(player) {
		var told = 0L
		while (true) {
			position = player.currentPosition
			duration = player.duration.takeIf { it > 0 } ?: 0L
			val now = System.currentTimeMillis()
			if (player.isPlaying && duration > 0 && now - told > 10_000) {
				told = now
				report(position, duration)
			}
			delay(250)
		}
	}
	LaunchedEffect(subtitles) {
		player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !subtitles).build()
	}

	val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
	val inIntro = video.intro?.let { position in it.first until it.last - 1000 } == true
	if (pip || landscape) {
		Box(Modifier.fillMaxSize().background(Color.Black)) {
			Picture(player, Modifier.fillMaxSize())
			if (!pip && inIntro) SkipIntro(Modifier.align(Alignment.BottomEnd).padding(24.dp)) { player.seekTo(video.intro!!.last) }
			if (!pip) Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { if (player.isPlaying) player.pause() else player.play() })
		}
		return
	}

	Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding()) {
		// .vid
		Box(
			Modifier.padding(top = 10.dp).fillMaxWidth().aspectRatio(1.5f)
				.background(Brush.linearGradient(listOf(Color(0xFF1D3442), Color(0xFF0B1116), Color(0xFF3B2A20)))),
		) {
			Picture(player, Modifier.fillMaxSize())
			if (inIntro) SkipIntro(Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 50.dp)) { player.seekTo(video.intro!!.last) }
		}
		// .vinfo
		Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp)) {
			Text(video.title, color = Color(0xFFEEEEEE), style = Theme.text(18f, 700), maxLines = 2, overflow = TextOverflow.Ellipsis)
			if (video.meta.isNotEmpty()) Text(video.meta, Modifier.padding(top = 4.dp), color = Color(0xFFAAAAAA), style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		Seek(position, duration, video.intro) { player.seekTo(it) }
		Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), horizontalArrangement = Arrangement.SpaceBetween) {
			Text(Clock.of(position), color = Color(0xFF999999), style = Theme.text(11.5f))
			Text(Clock.left(position, duration), color = Color(0xFF999999), style = Theme.text(11.5f))
		}
		// .ctrl
		Row(Modifier.fillMaxWidth().padding(vertical = 22.dp), horizontalArrangement = Arrangement.spacedBy(34.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
			Box(Modifier.clip(CircleShape).clickable { player.seekBack() }.padding(6.dp)) { Glyph("rewind_10", 30f, Color.White) }
			Box(Modifier.size(66.dp).clip(CircleShape).background(Color.White).clickable { if (player.isPlaying) player.pause() else player.play() }, contentAlignment = Alignment.Center) {
				Glyph(if (playing) "pause" else "play", 34f, Color.Black)
			}
			Box(Modifier.clip(CircleShape).clickable { player.seekForward() }.padding(6.dp)) { Glyph("fast_forward_10", 30f, Color.White) }
		}
		// .vacts
		Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceAround) {
			if (hasText) Act("subtitles_outline", tr("Subtitles"), subtitles) { subtitles = !subtitles }
			actions.onPip?.let { Act("picture_in_picture_bottom_right", tr("Picture"), false, it) }
			actions.onPc?.let { pc -> Act("monitor", tr("On PC"), false) { player.pause(); pc(player.currentPosition) } }
			actions.onOffline?.let { Act("arrow_collapse_down", tr("Offline"), actions.offline, it) }
		}
	}
}

@OptIn(UnstableApi::class)
@Composable
private fun Picture(player: ExoPlayer, modifier: Modifier) {
	AndroidView(
		factory = { PlayerView(it).apply {
			useController = false
			resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
			setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
			this.player = player
		} },
		modifier = modifier,
		update = { it.player = player },
	)
}

/** `.vid .skip` */
@Composable
private fun SkipIntro(modifier: Modifier, onClick: () -> Unit) {
	Row(
		modifier.height(34.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.9f)).clickable(onClick = onClick).padding(horizontal = 14.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		Glyph("skip_next", 16f, Color.Black)
		Text(tr("Skip intro"), color = Color.Black, style = Theme.text(13f, 600))
	}
}

/** `.seek`: the bar with the intro as a lighter stretch; tap or drag to seek. */
@Composable
private fun Seek(position: Long, duration: Long, intro: LongRange?, onSeek: (Long) -> Unit) {
	var dragging by remember { mutableStateOf(false) }
	var dragAt by remember { mutableFloatStateOf(0f) }
	val fraction = if (dragging) dragAt else if (duration > 0) position.toFloat() / duration else 0f
	BoxWithConstraints(Modifier.padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 6.dp).fillMaxWidth().height(20.dp)) {
		val width = constraints.maxWidth.toFloat().coerceAtLeast(1f)
		val full = maxWidth
		Box(
			Modifier.fillMaxSize()
				.pointerInputSeek(width, duration, onStart = { dragging = true; dragAt = it }, onMove = { dragAt = it }, onEnd = { dragging = false; onSeek(Clock.at(dragAt, duration)) }, onTap = { onSeek(Clock.at(it, duration)) }),
			contentAlignment = Alignment.CenterStart,
		) {
			Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFF333333))) {
				if (intro != null && duration > 0) {
					val start = intro.first.toFloat() / duration
					val length = (intro.last - intro.first).toFloat() / duration
					Row(Modifier.fillMaxSize()) {
						Spacer(Modifier.fillMaxWidth(start.coerceIn(0f, 1f)))
						Box(Modifier.fillMaxHeight().width(full * length.coerceIn(0f, 1f)).background(Color.White.copy(alpha = 0.35f)))
					}
				}
				Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).clip(RoundedCornerShape(2.dp)).background(Theme.colors.primary))
			}
			Box(Modifier.offset(x = full * fraction.coerceIn(0f, 1f) - 6.dp).size(12.dp).clip(CircleShape).background(Theme.colors.primary))
		}
	}
}

private fun Modifier.pointerInputSeek(width: Float, duration: Long, onStart: (Float) -> Unit, onMove: (Float) -> Unit, onEnd: () -> Unit, onTap: (Float) -> Unit): Modifier =
	if (duration <= 0) this else this
		.pointerInput(width, duration) { detectTapGestures { onTap(it.x / width) } }
		.pointerInput(width, duration) {
			detectHorizontalDragGestures(
				onDragStart = { onStart(it.x / width) },
				onDragEnd = onEnd,
				onDragCancel = onEnd,
				onHorizontalDrag = { change, _ -> onMove((change.position.x / width).coerceIn(0f, 1f)) },
			)
		}

/** `.vacts div`: a tile with an icon and a word; `on` in the primary colour. */
@Composable
private fun Act(icon: String, label: String, on: Boolean, onClick: () -> Unit) {
	Column(Modifier.clickable(remember { MutableInteractionSource() }, null, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
		Box(Modifier.size(50.dp, 42.dp).clip(RoundedCornerShape(14.dp)).background(if (on) Theme.colors.primarySoft else Color(0xFF1B1B1B)), contentAlignment = Alignment.Center) {
			Glyph(icon, 20f, if (on) Theme.colors.primary else Color.White)
		}
		Text(label, color = Color(0xFFAAAAAA), style = Theme.text(11.5f))
	}
}
